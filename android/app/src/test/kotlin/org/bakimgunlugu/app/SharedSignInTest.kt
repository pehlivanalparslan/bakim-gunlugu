package org.bakimgunlugu.app

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.SharedSignIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SharedSignInTest {
    /** Gerçek sunucu gibi her girişte eski oturumu geçersiz kılar. */
    private class Changing(private val password: String = "x") : FakeDiary() {
        @Volatile var tries = 0
        @Volatile private var valid = 0

        override fun signIn(password: String) {
            tries++
            if (password != this.password) throw DiaryException(DiaryProblem.WRONG_PASSWORD, "Şifre yanlış.")
            Thread.sleep(20)
            valid = tries
        }

        fun ask(wait: Long, started: CountDownLatch) {
            val token = valid
            started.countDown()
            started.await()
            Thread.sleep(wait)
            if (token == 0 || token != valid) throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.")
        }
    }

    @Test fun `aynı andaki istekler bir kez giriş yapar`() {
        val diary = Changing()
        val shared = SharedSignIn()
        val pool = Executors.newFixedThreadPool(6)
        val started = CountDownLatch(6)
        try {
            pool.invokeAll((0L..5L).map { step -> Callable { shared.ask(diary, "x") { diary.ask(step * 8, started) } } }).forEach { it.get() }
        } finally {
            pool.shutdown()
        }
        assertEquals(1, diary.tries)
    }

    @Test fun `yanlış şifre bir kez denenir`() {
        val diary = Changing("dogru")
        val shared = SharedSignIn()
        repeat(3) { assertThrows(DiaryException::class.java) { shared.ask(diary, "yanlis") { throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.") } } }
        assertEquals(1, diary.tries)
    }
}
