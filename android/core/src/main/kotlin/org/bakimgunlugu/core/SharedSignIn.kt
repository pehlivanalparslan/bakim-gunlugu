package org.bakimgunlugu.core

/**
 * Bir bağlantının kayıtlı şifreyle yeniden girişi. Sunucu her girişte eski oturumu geçersiz kılar; aynı anda oturumu kapanmış
 * bulan istekler ayrı ayrı girerse birbirini düşürür. Bu yüzden biri girer, diğerleri onu bekleyip yinelenir.
 */
class SharedSignIn {
    @Volatile private var renewals = 0
    /** Yanlış şifre yeniden denenirse sunucu girişi kilitler. */
    private var refused: DiaryException? = null

    /** Oturum kapandıysa ve şifre varsa bir kez yeniden giriş yapıp isteği yineler. */
    fun <T> ask(diary: Diary, password: String?, action: (Diary) -> T): T {
        val seen = renewals
        try {
            return action(diary)
        } catch (e: DiaryException) {
            if (e.problem != DiaryProblem.SIGNED_OUT || password == null) throw e
        }
        synchronized(this) { if (seen == renewals) renew(diary, password) }
        return action(diary)
    }

    private fun renew(diary: Diary, password: String) {
        refused?.let { throw it }
        try {
            diary.signIn(password)
        } catch (e: DiaryException) {
            if (e.problem == DiaryProblem.WRONG_PASSWORD) refused = e
            throw e
        }
        renewals++
    }
}
