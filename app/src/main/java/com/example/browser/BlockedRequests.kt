package com.example.browser

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.example.engine.AdBlockShieldEngine
import com.example.engine.RequestFilter
import com.example.ui.StreamShieldViewModel

/**
 * What every page's WebViewClient answers in `shouldInterceptRequest` (WebView's IO thread): for a
 * blocked subresource a stand-in script or an empty answer, counted with
 * [StreamShieldViewModel.onRequestBlocked]; null lets the request go ahead. Ad blocking is read
 * live from the preferences.
 */
internal fun blockedRequestResponse(request: WebResourceRequest?, viewModel: StreamShieldViewModel): WebResourceResponse? {
    if (request == null || request.isForMainFrame) return null
    val adBlock = viewModel.preferences.value.adBlockEnabled
    val url = request.url.toString()
    RequestFilter.surrogateFor(url, adBlock)?.let { script ->
        viewModel.onRequestBlocked(url)
        return AdBlockShieldEngine.createScriptResponse(script)
    }
    RequestFilter.evaluate(url, adBlock) ?: return null
    viewModel.onRequestBlocked(url)
    return AdBlockShieldEngine.createEmptyResponse()
}
