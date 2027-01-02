package org.bakimgunlugu.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LoopSetupTest {
    private val view = parseLoopSetup(File("../../contract/expected/loop-setup.json").readText())

    @Test fun `ilerleme, sıradaki adım ve bitiş günü okunur`() {
        assertEquals("Loop", view.name)
        assertEquals("9/14 adım tamam", view.progress)
        assertEquals("testflight", view.next?.code)
        assertEquals("Derleme 8 Ocak gününe kadar açılır, 11 gün kaldı.", view.build?.text)
        assertEquals("Tamam, siz işaretlediniz", view.steps.first().statusText)
    }

    @Test fun `işaret eklenir ve kalkar, uygulama değişince yalnız hesaplar kalır`() {
        assertEquals(view.done + "build", view.marking("build").done)
        assertEquals(view.done - "team", view.marking("team").done)
        val next = view.copy(builtOn = "2026-12-01").choosing("trio")
        assertEquals("trio", next.app)
        assertEquals(listOf("apple"), next.done)
        assertNull(next.builtOn)
        assertEquals(view.github, next.github)
    }
}
