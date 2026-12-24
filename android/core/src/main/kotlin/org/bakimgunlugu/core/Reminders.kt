package org.bakimgunlugu.core

import java.time.Instant
import kotlinx.serialization.Serializable

/** Sunucunun hesapladığı bildirim. [id] aynı iş için değişmez. */
@Serializable data class Reminder(val id: String, val at: String, val title: String, val text: String)

/** Telefonda kurulu hatırlatmalar; yalnız [address] günlüğüne aittir. */
@Serializable
data class SavedReminders(val address: String, val reminders: List<Reminder>) {
    /** Zamanı gelenler ve kalanlar. */
    fun due(now: Instant) = reminders.partition { instantOf(it.at) <= now }.let { (due, rest) -> due to copy(reminders = rest) }

    val next get() = reminders.minOfOrNull { instantOf(it.at) }
}
