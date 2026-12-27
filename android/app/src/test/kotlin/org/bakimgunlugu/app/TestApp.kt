package org.bakimgunlugu.app

import android.content.Context
import androidx.core.content.edit

/** Testler `-Pdesign=kadran` ile verilen tasarımda açılır; verilmediyse varsayılan Ufuk'tur. */
class TestApp : BakimApp() {
    override fun onCreate() {
        getSharedPreferences("design", Context.MODE_PRIVATE).edit { putString("name", System.getProperty("design")) }
        super.onCreate()
    }
}
