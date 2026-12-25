package org.bakimgunlugu.core

import java.time.Instant

/** Söylenenle formu doldurur; kaydı kişi ekranda onaylar. Emin olunmayan veya gelecekte kalan alan boş kalır. */
fun EntryDraft.fill(said: Command.Entry, now: Instant): EntryDraft {
    val amount = said.amount?.let(::formatNumber).orEmpty()
    val (date, time) = said.at(now)
    return copy(
        type = said.type, date = date, time = time, mealName = said.name.orEmpty(), estimate = null, testEstimate = false,
        carbs = amount.takeIf { said.type == EntryType.MEAL }.orEmpty(), glucose = amount.takeIf { said.type == EntryType.FINGERSTICK }.orEmpty(),
        units = amount.takeIf { said.type == EntryType.INSULIN }.orEmpty(),
        // Formda önceden seçili kalan tür söylenen doza geçmez.
        longActing = said.longActing == true,
    )
}

private fun Command.Entry.at(now: Instant): Pair<String, String?> {
    val today = turkeyDay(now)
    val ago = minutesAgo
    if (Unsure.TIME in unsure) return today to null
    if (ago != null) return now.minusSeconds(ago * 60).let { turkeyDay(it) to formatTime(it.toString()) }
    val time = time ?: return today to formatTime(now.toString())
    return today to time.takeIf { instantOf("${today}T$it:00+03:00") <= now }
}

/** Ekranda gösterilen ve istenirse okunan geri bildirim. Kaydın henüz yapılmadığı her zaman söylenir. */
fun readBack(said: Command.Entry, now: Instant): String {
    val time = said.at(now).second
    val what = when (said.type) {
        EntryType.INSULIN -> if (said.longActing == true) tr("Uzun etkili insülin") else tr("Hızlı etkili insülin")
        EntryType.FINGERSTICK -> tr("Parmak ucu şekeri")
        EntryType.MEAL -> listOfNotNull(tr("Öğün"), said.name).joinToString()
    }
    val much = said.amount?.let {
        when (said.type) {
            EntryType.INSULIN -> formatUnits(it)
            EntryType.FINGERSTICK -> "${formatNumber(it)} mg/dL"
            EntryType.MEAL -> tr("{0} gram karbonhidrat", formatNumber(it))
        }
    }
    val untold = tr("Türü söylenmedi, hızlı etkili seçildi. Uzun etkiliyse değiştirin.").takeIf { said.type == EntryType.INSULIN && said.longActing == null }
    val notes = listOfNotNull(untold) + said.unsure.map {
        when (it) {
            Unsure.AMOUNT -> tr("Miktardan emin olunamadı, boş bırakıldı.")
            Unsure.TIME -> tr("Saat anlaşılamadı, boş bırakıldı.")
            Unsure.WEIGHT -> tr("Söylenen gram yiyeceğin ağırlığı olabilir, karbonhidrat boş bırakıldı.")
        }
    } + listOfNotNull(tr("Söylenen saat henüz gelmedi, boş bırakıldı.").takeIf { time == null && Unsure.TIME !in said.unsure })
    val understood = tr("Anlaşılan: {0}.", listOfNotNull(what, much, time?.let { tr("saat {0}", it) }).joinToString())
    return (listOf(understood) + notes + tr("Henüz kaydedilmedi. Kontrol edip Kaydet'e basın.")).joinToString(" ")
}

fun notUnderstood() = tr("Bu komut anlaşılamadı. Örneklere bakıp yeniden deneyin.")

fun refusalText(why: Refusal) = when (why) {
    Refusal.TWO -> tr("Birden çok kayıt söylendi. Her kaydı ayrı ayrı söyleyin.")
    Refusal.NOT_DONE -> tr("Yapılmamış veya iptal edilmiş bir iş söylendi, kayıt açılmadı.")
    Refusal.PUMP -> tr("Pompanın verdiği doz elle kaydedilmez; iki kez sayılabilir.")
}

private fun aged(text: String, minutes: Long) = if (minutes > 15) "$text ${tr("Güncel değil.")}" else text

/** Canlı kaynağın son ölçümü; yaşı her zaman söylenir. */
fun liveAnswer(last: GlucoseReading, now: Instant): String = last.ageMinutes(now).let {
    aged(tr("Son şeker {0}, sensör, saat {1}, {2}.", last.valueText, formatClock(last.time), formatAge(it)), it)
}

/** Sorunun günlükteki yanıtı. Yorum ve doz önerisi içermez. */
fun answer(what: Asked, view: DayView): String {
    if (what == Asked.GLUCOSE) {
        if ("glucose" in view.hidden) return notShared()
        val last = view.events.lastOrNull { it.isGlucose } ?: return tr("Bugün şeker ölçümü yok.")
        val age = ageMinutes(last.effectiveAt, view.now)
        val value = glucoseText(last)
        val time = formatTime(last.effectiveAt)
        return aged(
            if (last.type == "sensor") tr("Son şeker {0}, sensör, saat {1}, {2}.", value, time, formatAge(age))
            else tr("Son şeker {0}, parmak ucu, saat {1}, {2}.", value, time, formatAge(age)), age,
        )
    }
    if (what == Asked.INSULIN) {
        if ("insulin" in view.hidden) return notShared()
        val last = view.events.firstOrNull { it.id == view.summary.lastBolusId }
        return listOfNotNull(
            if (last == null) tr("Bugün teyitli bolus yok.") else tr("Son teyitli bolus saat {0}, {1}.", formatTime(last.effectiveAt), formatUnits(last.countedUnits)),
            view.summary.total?.let { tr("Bugünkü teyitli insülin {0}.", formatUnits(it)) },
            tr("Toplamda eksik var; ayrıntısı günlükte.").takeIf { view.summary.gaps.isNotEmpty() },
        ).joinToString(" ")
    }
    if ("meals" in view.hidden) return notShared()
    val meals = view.overview?.meals ?: 0
    if (meals == 0) return tr("Bugün öğün kaydı yok. Bu, öğün yenmediği anlamına gelmez.")
    val missing = view.overview?.mealsWithoutCarbs ?: 0
    return listOfNotNull(
        tr("Bugün {0} öğün kaydı var.", meals),
        if (missing == meals) tr("Hiçbirinin karbonhidratı yazılmadı.") else tr("Yazılan karbonhidrat {0} gram.", formatNumber(view.overview?.carbsG ?: 0.0)),
        tr("{0} öğünün miktarı yazılmadı.", missing).takeIf { missing in 1..<meals },
    ).joinToString(" ")
}

fun notShared() = tr("Bu bilgi sizinle paylaşılmadı.")
