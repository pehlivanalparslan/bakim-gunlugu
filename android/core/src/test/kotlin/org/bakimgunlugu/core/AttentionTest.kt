package org.bakimgunlugu.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AttentionTest {
    private val at = Instant.parse("2026-12-26T01:00:00Z")
    private fun view(kind: AttentionKind, mine: Boolean = false) =
        AttentionView("2026-12-26T04:01:00+03:00", AttentionView.Signal("a", kind, "Teyze", mine, "2026-12-26T04:00:00+03:00", "2026-12-26T04:30:00+03:00"))

    @Test fun `yalnız başkasının yeni ve geçerli haberi bildirilir`() {
        val view = view(AttentionKind.HANDLING)
        assertNotNull(view.news(null, at))
        assertNull(view.news("a", at))
        assertNull(view(AttentionKind.HANDLING, mine = true).news(null, at))
        assertNull(view.news(null, at.plusSeconds(30 * 60)))
        assertNull(AttentionView("2026-12-26T04:01:00+03:00").news(null, at))
        assertEquals("Teyze ilgileniyor", view.signal!!.title)
        assertEquals("Teyze bakmanızı istiyor", view(AttentionKind.HELP).signal!!.title)
        assertEquals("Yardım istediniz", view(AttentionKind.HELP, mine = true).signal!!.title)
    }

    @Test fun `kilit ekranında eski IOB ve COB yazılmaz`() {
        fun status(insulin: Long?, carbs: Long?) = LoopStatus(at, false, insulin?.let { LoopStatus.Reported(1.25, at.minusSeconds(it * 60)) },
            carbs?.let { LoopStatus.Reported(20.0, at.minusSeconds(it * 60)) }, null, null)
        assertEquals("IOB 1,25 ünite · COB 20 g", status(5, 5).line(at))
        assertEquals("COB 20 g", status(16, 5).line(at))
        assertNull(status(16, null).line(at))
    }
}
