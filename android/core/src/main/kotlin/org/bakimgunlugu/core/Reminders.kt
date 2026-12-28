package org.bakimgunlugu.core

import java.time.Instant
import kotlinx.serialization.Serializable

/** Sunucunun hesapladığı bildirim. [id] aynı iş için değişmez. */
@Serializable data class Reminder(val id: String, val at: String, val title: String, val text: String)

/** Telefonda kurulu hatırlatmalar; yalnız [address] günlüğüne aittir. [person]: birden çok günlük varsa kimin günlüğü olduğu. */
@Serializable
data class SavedReminders(
    val address: String, val reminders: List<Reminder>, val person: String = "",
    /** Aynı hesabın açık olmayan günlükleri. */
    val others: List<SavedReminders> = emptyList(),
) {
    /** Zamanı gelenler ve kalanlar. */
    fun due(now: Instant) = reminders.partition { instantOf(it.at) <= now }.let { (due, rest) -> due to copy(reminders = rest) }

    val next get() = reminders.minOfOrNull { instantOf(it.at) }
}
