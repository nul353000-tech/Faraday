package com.battlesbudz.jarvis.v2.actions

/**
 * Scheduling bridge behind the `create_reminder` / `show_schedule` tools.
 * The executor calls this; the runtime implements it over the M2
 * [WorkflowLedger]. Keeping the interface narrow lets JVM and release
 * journeys drive the real coordinator against a scratch store.
 */
interface ReminderScheduling {
    fun createReminder(message: String, atMs: Long): ExecutionResult
    fun describeSchedule(): ExecutionResult
}

/**
 * Real schedule creation through the M2 workflow engine: the reminder becomes
 * a versioned definition with a `post_notification` step and a Reminder
 * trigger, saved as a draft and immediately enabled (the user's explicit
 * "rappelle-moi" is the enable authority for a one-shot reminder, not a
 * reusable routine). The first scheduled occurrence gets an Android alarm
 * via [alarmScheduler].
 *
 * Receipt-gated replies: every path returns an [ExecutionResult] whose
 * message describes exactly what happened. Success is reported only when
 * the ledger write and the occurrence both exist; every failure says plainly
 * that nothing was set. The deterministic turn path finishes with the
 * outcome message, so the assistant can never claim "rappel programmé" on a
 * failed write.
 */
class ReminderCoordinator(
    private val ledger: WorkflowLedger,
    private val alarmScheduler: (WorkflowOccurrence) -> WorkflowAlarmScheduler.Scheduled,
    private val now: () -> Long = { System.currentTimeMillis() }
) : ReminderScheduling {

    override fun createReminder(message: String, atMs: Long): ExecutionResult {
        val at = now()
        val clean = message.trim()
        if (clean.isEmpty() || clean.length > MAX_REMINDER_MESSAGE) {
            return ExecutionResult(false, "Je n’ai pas pu programmer ce rappel : le message est vide ou trop long.")
        }
        if (atMs <= at) {
            return ExecutionResult(false, "Cette heure est déjà passée ; je n’ai donc pas programmé le rappel.")
        }
        val definition = try {
            buildReminderWorkflow(clean, atMs, at)
        } catch (e: IllegalArgumentException) {
            return ExecutionResult(false, "Je n’ai pas pu programmer ce rappel : ${e.message}")
        }
        return try {
            val saved = ledger.saveDraft(definition)
            val occurrence = ledger.enable(saved.id).firstOrNull()
                ?: return ExecutionResult(false, "Je n’ai pas pu programmer ce rappel ; aucun rappel n’a été créé.")
            val scheduled = try {
                alarmScheduler(occurrence)
            } catch (e: Exception) {
                return ExecutionResult(false,
                    "J’ai enregistré le rappel, mais je n’ai pas pu activer son alarme ; il risque donc de ne pas se déclencher : ${e.message}")
            }
            val note = scheduled.honestNote?.let { " $it" }.orEmpty()
            ExecutionResult(true, "Rappel programmé pour le ${formatReminderTime(atMs, at)} : $clean.$note")
        } catch (_: ToolTaskStorageException) {
            ExecutionResult(false, "Je n’ai pas pu enregistrer ce rappel ; rien n’a été programmé.")
        }
    }

    override fun describeSchedule(): ExecutionResult {
        return try {
            val definitions = ledger.list().associateBy { it.id }
            val upcoming = definitions.keys
                .flatMap { ledger.occurrencesFor(it) }
                .filter { it.state in WorkflowLedger.UNFINISHED_OCCURRENCE_STATES }
                .sortedBy { it.scheduledForMs }
            ExecutionResult(true, renderSchedule(upcoming, definitions, now()))
        } catch (_: ToolTaskStorageException) {
            ExecutionResult(false, "Je n’ai pas pu consulter le planning pour le moment.")
        }
    }
}
