package com.lazydevs.agate.ui.config

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import co.touchlab.kermit.Logger

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal actual fun ConfigWebView(url: String, bridge: ConfigPageBridge, onPageClosed: (String) -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true // config pages are web apps
                settings.domStorageEnabled = true
                addJavascriptInterface(NativeConfigBridge(bridge), CONFIG_NATIVE_NAMESPACE)
                bridge.attach { js -> post { evaluateJavascript(js, null) } }
                // Before the page's own <script>, which may call Pebble.* at the top level.
                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    WebViewCompat.addDocumentStartJavaScript(this, CONFIG_PAGE_SHIM_JS, setOf("*"))
                } else {
                    Logger.withTag("ConfigWebView").w { "WebView has no DOCUMENT_START_SCRIPT; pages using Pebble.sendMessage won't work" }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val target = request.url
                        if (target.scheme == "pebblejs" && target.host == "close") {
                            // Convention from the Pebble SDK: the page returns its settings in the fragment.
                            onPageClosed(target.encodedFragment.orEmpty())
                            return true
                        }
                        return false
                    }
                }
                loadUrl(url)
            }
        },
        onRelease = { it.destroy() },
    )
}

/** `_PebbleConfigNative.call(json)` on the page side. */
private class NativeConfigBridge(private val bridge: ConfigPageBridge) {
    @JavascriptInterface
    fun call(json: String) = bridge.onCall(json)
}
