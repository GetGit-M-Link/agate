package com.lazydevs.agate.ui.config

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cValue
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.darwin.NSObject

/** Catches the Pebble SDK's close URL; the page returns its settings in the fragment. */
private class CloseCatcher(private val onPageClosed: (String) -> Unit) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) {
        val target = decidePolicyForNavigationAction.request.URL
        if (target?.scheme == "pebblejs" && target.host == "close") {
            onPageClosed(target.fragment.orEmpty())
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        } else {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
        }
    }
}

/** `_PebbleConfigNative.call(json)` on the page side; WebKit posts it here. */
private class NativeConfigBridge(private val bridge: ConfigPageBridge) : NSObject(), WKScriptMessageHandlerProtocol {
    override fun userContentController(userContentController: WKUserContentController, didReceiveScriptMessage: WKScriptMessage) {
        (didReceiveScriptMessage.body as? String)?.let { bridge.onCall(it) }
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun ConfigWebView(url: String, bridge: ConfigPageBridge, onPageClosed: (String) -> Unit) {
    // WKWebView holds its delegate weakly, so the composition keeps it alive.
    val delegate = remember { CloseCatcher(onPageClosed) }
    UIKitView(
        factory = {
            val configuration = WKWebViewConfiguration().apply {
                // Before the page's own <script>, which may call Pebble.* at the top level.
                userContentController.addUserScript(
                    WKUserScript(
                        source = CONFIG_PAGE_SHIM_JS,
                        injectionTime = WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                        forMainFrameOnly = true,
                    ),
                )
                userContentController.addScriptMessageHandler(NativeConfigBridge(bridge), CONFIG_NATIVE_NAMESPACE)
            }
            WKWebView(frame = cValue { }, configuration = configuration).apply {
                navigationDelegate = delegate
                bridge.attach { js -> evaluateJavaScript(js, null) }
                NSURL.URLWithString(url)?.let { loadRequest(NSURLRequest.requestWithURL(it)) }
            }
        },
        modifier = Modifier.fillMaxSize(),
        // The content controller retains its handler, which holds the bridge.
        onRelease = { it.configuration.userContentController.removeScriptMessageHandlerForName(CONFIG_NATIVE_NAMESPACE) },
    )
}
