package org.bakimgunlugu.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.bakimgunlugu.core.CallPage
import org.bakimgunlugu.core.tr

/** Görüşme, sunucunun kendi sayfasında sürer; uygulama yalnız o sayfayı açar. [onLeft] görüşme bitince ana iş parçacığında çağrılır. */
@Composable
internal fun CallScreen(page: CallPage, who: String, modifier: Modifier, onLeft: (String) -> Unit) {
    var leaving by remember { mutableStateOf(false) }
    // Yanlışlıkla geri basmak görüşmeyi kesmesin.
    BackHandler { leaving = true }
    Column(modifier.fillMaxSize()) {
        TopBar(tr("Görüntülü görüşme"), Icons.close, tr("Görüşmeden ayrıl")) { leaving = true }
        AndroidView({ callView(it, page, who, onLeft) }, Modifier.fillMaxWidth().weight(1f), onRelease = { view ->
            // Kamera ve mikrofon ekranla birlikte kapanır.
            view.loadUrl("about:blank")
            view.destroy()
        })
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text(tr("Görüşmeden ayrılınsın mı?")) },
        text = { Text(tr("Randevunun süresi dolmadıysa yeniden katılabilirsiniz.")) },
        confirmButton = { TextButton({ leaving = false; onLeft("") }) { Text(tr("Evet, ayrıl")) } },
        dismissButton = { TextButton({ leaving = false }) { Text(tr("Hayır, kalsın")) } },
    )
}

@SuppressLint("SetJavaScriptEnabled")
internal fun callView(context: Context, page: CallPage, who: String, onLeft: (String) -> Unit) = WebView(context).apply {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.mediaPlaybackRequiresUserGesture = false
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    keepScreenOn = true
    addJavascriptInterface(CallBridge { text -> post { onLeft(text) } }, "BakimUygulamasi")
    webViewClient = CallClient(page, who, onLeft)
    webChromeClient = CallPermissions(page, context)
    loadUrl(page.address)
}

/** Sayfa, kişi görüşmeden ayrılınca veya bağlantı kopunca haber verir. */
internal class CallBridge(private val onLeft: (String) -> Unit) {
    @JavascriptInterface fun ayrildi(text: String) = onLeft(text)
}

internal class CallClient(private val page: CallPage, private val who: String, private val onLeft: (String) -> Unit) : WebViewClient() {
    private var started = false

    override fun onPageFinished(view: WebView, url: String) {
        // Bilet yalnız bizim sunucunun sayfasına verilir.
        if (started || !page.owns(url)) return
        started = true
        view.evaluateJavascript(page.start(who), null)
    }

    /** Sayfadan başka adrese gidilmez; 112 bağlantısı telefonun arama ekranını açar. */
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (request.url.scheme == "tel") runCatching { view.context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", request.url.schemeSpecificPart, null))) }
        return true
    }

    /** Evdeki sunucunun sertifikasını bir kuruluş değil güvenlik kodu tanıtır. */
    @SuppressLint("WebViewClientOnReceivedSslError")
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        if (page.owns(error.url) && error.certificate.encoded()?.let(page.knows) == true) return handler.proceed()
        handler.cancel()
        if (page.owns(error.url)) onLeft(FAILED)
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) { if (request.isForMainFrame) onLeft(FAILED) }
    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) { if (request.isForMainFrame) onLeft(FAILED) }

    /** Sayfanın süreci kapanırsa uygulama kapanmaz. */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onLeft(FAILED)
        return true
    }

    private companion object { val FAILED get() = tr("Görüşmeye bağlanılamadı. Yeniden deneyin.") }
}

private fun SslCertificate.encoded(): ByteArray? = SslCertificate.saveState(this)?.getByteArray("x509-certificate")

/** Kamera ve mikrofon yalnız bu sunucunun sayfasına ve yalnız telefonun izin verdiği kadarıyla açılır. */
internal class CallPermissions(private val page: CallPage, private val context: Context) : WebChromeClient() {
    override fun onPermissionRequest(request: PermissionRequest) {
        val allowed = if (page.owns(request.origin.toString())) request.resources.filter { it in needed && given(it) } else emptyList()
        if (allowed.isEmpty()) request.deny() else request.grant(allowed.toTypedArray())
    }

    private fun given(resource: String) = context.checkSelfPermission(needed.getValue(resource)) == PackageManager.PERMISSION_GRANTED

    private companion object {
        val needed = mapOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE to Manifest.permission.CAMERA, PermissionRequest.RESOURCE_AUDIO_CAPTURE to Manifest.permission.RECORD_AUDIO)
    }
}
