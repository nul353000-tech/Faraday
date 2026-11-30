package com.battlesbudz.jarvis.v2.actions

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * One-shot reminder plumbing on top of the M2 workflow engine (D01, D32, D34).
 *
 * The deterministic front door ([ActionRequestText.reminderRequest]) parses
 * bounded "remind me" phrasings into a [ReminderSpec]; [buildReminderWorkflow]
 * turns the spec into a versioned [WorkflowDefinition] with a single
 * `post_notification` step and a [WorkflowTrigger.Reminder]. Scheduling the
 * reminder is a ledger write plus an alarm arm ([ReminderCoordinator]); the
 * assistant's reply is composed from the resulting receipt, so it can claim
 * "reminder set" only when the write actually succeeded.
 *
 * All time handling here is JVM-pure (java.time, system zone) so the parser
 * and the renderer are unit-testable without Android.
 */

/** A parsed one-shot reminder: what to say, and the absolute trigger time. */
data class ReminderSpec(val message: String, val atMs: Long)

/** Maximum reminder message length, enforced by the parser, validator and coordinator alike. */
const val MAX_REMINDER_MESSAGE = 256

private val REMIND_LEAD = Regex("""(?i)^(?:remind\s+me(?:\s+to|\s+about)?|rappelle[- ]moi(?:\s+(?:de|pour|d\x27))?)\s+""")
private val AT_TIME = Regex("""(?i)(?:^|\s)(?:(tomorrow|today)\s+)?at\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?\s*$""")
private val IN_DURATION = Regex("""(?i)\bin\s+(\d{1,3})\s+(minutes?|hours?)\s*$""")
private val IN_DURATION_FR = Regex("""(?i)\bdans\s+(\d{1,3})\s+(minutes?|min|heures?|h)\s*$""")
private val AT_TIME_FR = Regex("""(?i)(?:^|\s)(?:(demain|aujourd[\x27’]hui)\s+)?(?:à\s*)?(\d{1,2})(?:(?:h|:)(\d{2})?)?\s*$""")

private data class ParsedTime(val atMs: Long, val matchStart: Int)

/**
 * Bounded natural-language forms for one-shot reminders. Returns the message
 * and absolute trigger time, or null when the clause is not a recognizable
 * reminder request. A time phrase is required: "remind me to call mom" with
 * no time stays null so the turn falls through instead of inventing a time.
 */
fun parseReminderRequest(clause: String, nowMs: Long): ReminderSpec? {
    val text = clause.trim()
    val body = REMIND_LEAD.replaceFirst(text, "")
    if (body == text) return null
    val time = parseReminderTimeAtEnd(body, nowMs) ?: return null
    val message = body.substring(0, time.matchStart).trim().trimEnd(',', ';', ':').trim()
    if (message.isEmpty() || message.length > MAX_REMINDER_MESSAGE) return null
    if ('?' in message) return null
    return ReminderSpec(message, time.atMs)
}

private fun parseReminderTimeAtEnd(body: String, nowMs: Long): ParsedTime? {
    (IN_DURATION.find(body) ?: IN_DURATION_FR.find(body))?.let { match ->
        val amount = match.groupValues[1].toLongOrNull() ?: return null
        val unit = match.groupValues[2].lowercase(Locale.ROOT)
        val unitMs = if (unit.startsWith("hour") || unit.startsWith("heure") || unit == "h") 3_600_000L else 60_000L
        val durationMs = try { Math.multiplyExact(amount, unitMs) } catch (_: ArithmeticException) { return null }
        if (durationMs !in 60_000L..86_400_000L) return null
        return ParsedTime(nowMs + durationMs, match.range.first)
    }
    AT_TIME_FR.find(body)?.let { match ->
        // Do not mistake a trailing quantity ("buy 2 apples") for a clock time.
        val hasFrenchTimeMarker = match.groupValues[1].isNotEmpty() ||
            match.value.contains("à", ignoreCase = true) ||
            match.value.contains("h", ignoreCase = true) || ":" in match.value
        if (!hasFrenchTimeMarker) return null
        val atMs = resolveClockTime(match.groupValues[1], match.groupValues[2], match.groupValues[3], "", nowMs)
            ?: return null
        return ParsedTime(atMs, match.range.first)
    }
    AT_TIME.find(body)?.let { match ->
        val atMs = resolveClockTime(
            match.groupValues[1], match.groupValues[2], match.groupValues[3], match.groupValues[4], nowMs
        ) ?: return null
        return ParsedTime(atMs, match.range.first)
    }
    return null
}

/**
 * Resolve a clock-time phrase to an absolute trigger time.
 *
 * AM/PM convention: there is no AM/PM rule in
 * docs/plans/tools-interview-decisions.md, so a bare hour with no meridiem
 * takes the plain PM reading ("tomorrow at 4" is next-day 16:00; "at 12"
 * is noon). An explicit am/pm wins; 13-23 is read as 24-hour time. A time
 * with no day that already passed today rolls to the next occurrence of
 * that clock time, and the receipt always states the exact scheduled time
 * so a misread is immediately visible and correctable.
 */
private fun resolveClockTime(
    day: String, hourText: String, minuteText: String, meridiemText: String, nowMs: Long
): Long? {
    val hour = hourText.toIntOrNull() ?: return null
    val minute = minuteText.toIntOrNull() ?: 0
    if (hour !in 1..23 || minute !in 0..59) return null
    val meridiem = meridiemText.lowercase().replace(".", "")
    val hour24 = when {
        meridiem == "am" -> hour % 12
        meridiem == "pm" -> hour % 12 + 12
        hour >= 13 -> hour
        else -> if (hour == 12) 12 else hour + 12
    }
    val zone = ZoneId.systemDefault()
    // Anchor "today" to the caller's clock, not the wall clock: nowMs is the
    // deterministic reference for both parsing and tests.
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val date = if (day.equals("tomorrow", ignoreCase = true) || day.equals("demain", ignoreCase = true)) today.plusDays(1) else today
    fun at(date: LocalDate): Long =
        ZonedDateTime.of(date, LocalTime.of(hour24, minute), zone).toInstant().toEpochMilli()
    var fireAt = at(date)
    if (fireAt <= nowMs) {
        fireAt = at(date.plusDays(1))
        if (fireAt <= nowMs) return null
    }
    return fireAt
}

/** Build the one-shot reminder definition: one notification step, one Reminder trigger. */
fun buildReminderWorkflow(message: String, atMs: Long, nowMs: Long): WorkflowDefinition {
    val clean = message.trim()
    require(clean.isNotEmpty() && clean.length <= MAX_REMINDER_MESSAGE) {
        "Le texte du rappel doit contenir entre 1 et $MAX_REMINDER_MESSAGE caractères."
    }
    require(atMs > nowMs) { "L’heure du rappel doit être dans le futur." }
    val stepId = UUID.randomUUID().toString()
    return WorkflowDefinition(
        id = UUID.randomUUID().toString(),
        name = "Rappel : ${clean.take(64)}",
        description = "Rappel ponctuel : ${formatReminderTime(atMs, nowMs)}.",
        steps = listOf(
            WorkflowStep.Tool(
                stepId,
                ActionRequest("post_notification", mapOf("title" to "Rappel", "text" to clean))
            )
        ),
        triggers = listOf(WorkflowTrigger.Reminder(atMs)),
        origin = WorkflowOrigin.CONVERSATION,
        createdAtMs = nowMs,
        updatedAtMs = nowMs
    )
}

/** Plain-language time for receipts: "tomorrow at 4:00 PM". */
fun formatReminderTime(atMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val zone = ZoneId.systemDefault()
    val at = Instant.ofEpochMilli(atMs).atZone(zone)
    val today = LocalDate.now(zone)
    val label = when (at.toLocalDate()) {
        today -> "aujourd’hui"
        today.plusDays(1) -> "demain"
        else -> at.format(DateTimeFormatter.ofPattern("d MMM", Locale.FRANCE))
    }
    return "$label à ${at.format(DateTimeFormatter.ofPattern("HH:mm", Locale.FRANCE))}"
}

/**
 * Render unfinished occurrences for the schedule view. The empty state is
 * honest: "Nothing is scheduled right now." Never invents entries.
 */
fun renderSchedule(
    occurrences: List<WorkflowOccurrence>,
    definitions: Map<String, WorkflowDefinition>,
    nowMs: Long = System.currentTimeMillis()
): String {
    if (occurrences.isEmpty()) return "Aucun rappel ni aucune routine n’est prévu pour le moment."
    val shown = occurrences.take(10)
    val lines = shown.map { occurrence ->
        val name = definitions[occurrence.workflowId]?.name ?: "une routine"
        "${formatReminderTime(occurrence.scheduledForMs, nowMs)} — $name"
    }
    val more = if (occurrences.size > shown.size) "\n… et ${occurrences.size - shown.size} autre(s)." else ""
    return "Voici ce qui est programmé :\n" + lines.joinToString("\n") + more
}
