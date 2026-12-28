package com.openair.ide.bridge

import com.intellij.ui.jcef.JBCefApp
import org.cef.CefApp
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.callback.CefCallback
import org.cef.handler.CefResourceHandler
import org.cef.handler.CefResourceHandlerAdapter
import org.cef.misc.IntRef
import org.cef.misc.StringRef
import org.cef.network.CefRequest
import org.cef.network.CefResponse
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

object LocalResourceSchemeHandler {
    const val SCHEME = "http"
    const val HOST = "openair.local"
    const val BASE_URL = "$SCHEME://$HOST/index.html"

    private val registered = AtomicBoolean(false)

    fun ensureRegistered() {
        if (!JBCefApp.isSupported()) return
        JBCefApp.getInstance()
        if (registered.compareAndSet(false, true)) {
            CefApp.getInstance().registerSchemeHandlerFactory(SCHEME, HOST) { _: CefBrowser?, _: CefFrame?, _: String?, _: CefRequest? ->
                OpenAirResourceHandler()
            }
        }
    }

    fun resolveResourcePath(url: String): String? {
        val rawPath = try {
            URI(url).path ?: ""
        } catch (_: Exception) {
            return null
        }
        val cleaned = rawPath.trimStart('/').ifEmpty { "index.html" }
        // Guard against directory traversal.
        if (cleaned.contains("..") || cleaned.contains('\\')) return null
        return "webview/$cleaned"
    }

    fun mimeTypeFor(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"
        "js", "mjs" -> "application/javascript"
        "css" -> "text/css"
        "json" -> "application/json"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "woff2" -> "font/woff2"
        "woff" -> "font/woff"
        "ttf" -> "font/ttf"
        "ico" -> "image/x-icon"
        else -> "application/octet-stream"
    }
}

private class OpenAirResourceHandler : CefResourceHandlerAdapter() {
    private var data: ByteArray = ByteArray(0)
    private var offset: Int = 0
    private var mimeType: String = "application/octet-stream"
    private var status: Int = 404

    override fun processRequest(request: CefRequest, callback: CefCallback): Boolean {
        val resourcePath = LocalResourceSchemeHandler.resolveResourcePath(request.url ?: "")
        val stream = resourcePath?.let {
            LocalResourceSchemeHandler::class.java.classLoader.getResourceAsStream(it)
        }
        if (stream != null && resourcePath != null) {
            data = stream.use { it.readBytes() }
            mimeType = LocalResourceSchemeHandler.mimeTypeFor(resourcePath)
            status = 200
        } else {
            data = "Not Found".toByteArray(Charsets.UTF_8)
            mimeType = "text/plain"
            status = 404
        }
        offset = 0
        callback.Continue()
        return true
    }

    override fun getResponseHeaders(
        response: CefResponse,
        responseLength: IntRef,
        redirectUrl: StringRef,
    ) {
        response.mimeType = mimeType
        response.status = status
        response.setHeaderByName("Cache-Control", "no-store", true)
        responseLength.set(data.size)
    }

    override fun readResponse(
        dataOut: ByteArray,
        bytesToRead: Int,
        bytesRead: IntRef,
        callback: CefCallback,
    ): Boolean {
        if (offset >= data.size) {
            bytesRead.set(0)
            return false
        }
        val count = minOf(bytesToRead, data.size - offset)
        System.arraycopy(data, offset, dataOut, 0, count)
        offset += count
        bytesRead.set(count)
        return true
    }

    override fun cancel() {
        data = ByteArray(0)
        offset = 0
    }
}
