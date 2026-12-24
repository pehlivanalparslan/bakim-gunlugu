package org.bakimgunlugu.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class SharingTest {
    private fun info(code: String, vararg needs: String) = PermissionInfo(code, code, "", false, needs.toList())
    private val all = listOf(info("glucose"), info("insulin"), info("dose", "glucose", "insulin"), info("card"))
    private val school = RoleInfo("school", "Okul", 120, 366, listOf("card", "tasks"))
    private val view = MembersView("2027-03-05T09:30:00+03:00", "Anne", listOf(school), all, emptyList())
    private val task = CareTask("t", 4, "insulin", "Öğle dozu", createdBy = "Anne", audience = listOf("Anne"), status = "taken", statusText = "", stages = emptyList())
    private val now = Instant.parse("2027-03-05T06:30:00Z")

    @Test fun `izin, gerektirdikleriyle açılır ve bağlı olanlarla kapanır`() {
        val on = MemberDraft.new().with(all[2], true, all)
        assertEquals(listOf("dose", "glucose", "insulin"), on.permissions)
        assertEquals(listOf("insulin"), on.with(all[0], false, all).permissions)
    }

    @Test fun `rol yalnız verilebilecek izinleri ve süreyi doldurur`() {
        val draft = MemberDraft.new().withRole(school, view)
        assertFailsWith<InvalidEntry> { draft.toInput() }
        assertEquals(MemberInput("Öğretmen", "school", listOf("card"), "2027-07-03T09:30:00+03:00"), draft.copy(name = " Öğretmen ").toInput())
        assertFailsWith<InvalidEntry> { draft.copy(name = "Öğretmen", permissions = emptyList()).toInput() }
    }

    @Test fun `bilinmeyen miktar sıfır olmaz`() {
        val report = ReportDraft.new(task, now)
        assertFailsWith<InvalidEntry> { report.toAction() }
        val partial = report.copy(outcome = Outcome.PARTIAL).toAction()
        assertEquals("partial", partial.outcome)
        assertNull(partial.units)
        assertEquals("2027-03-05T09:30:00+03:00", partial.givenAt)
        assertEquals(1.5, report.copy(outcome = Outcome.PARTIAL, units = "1,5").toAction().units)
        assertFailsWith<InvalidEntry> { report.copy(outcome = Outcome.DONE, units = "çok").toAction() }
        // Yapılmadıysa daha önce yazılan miktar ve saat gönderilmez.
        assertEquals(TaskAction("report", 4, "notDone"), report.copy(outcome = Outcome.NOT_DONE, units = "3").toAction())
    }

    @Test fun `düzeltme neden ister`() {
        val report = ReportDraft.new(task.copy(status = "review"), now).copy(outcome = Outcome.DONE)
        assertFailsWith<InvalidEntry> { report.toAction() }
        assertEquals("Yanlış yazdım", report.copy(reason = "Yanlış yazdım").toAction().reason)
    }

    @Test fun `aynı işlem aynı kimlikle, değişen işlem yeni kimlikle gider`() {
        val ids = RequestIds()
        val take = TaskAction("take", 1)
        val first = ids.of("t", take)
        assertEquals(first, ids.of("t", take.copy()))
        assertNotEquals(first, ids.of("t", take.copy(version = 2)))
        assertNotEquals(ids.of("t", take), ids.of("u", take))
    }

    @Test fun `eski kayıttaki ad günlük sahibidir`() {
        val old = kotlinx.serialization.json.Json.decodeFromString(DiaryLogin.serializer(), """{"address":"a:1","code":"K"}""")
        assertEquals("", old.name)
    }
}
