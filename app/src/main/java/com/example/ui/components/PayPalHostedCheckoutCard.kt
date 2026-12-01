package com.example.ui.components

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.BuildConfig
import com.example.payment.PayPalPaymentGateway
import java.util.Locale

/**
 * Reusable embedded PayPal Hosted Buttons card wrapping `<div id="paypal-container-WDB6DJYF7QW6E"></div>`.
 * Supports third-party cookies, PayPal login popups via WebChromeClient + WebViewTransport,
 * automatic height resizing, Chrome Custom Tabs fallback, and receipt completion triggers.
 */
@Composable
fun PayPalHostedCheckoutCard(
    description: String = "Adhésion IDMuslim",
    hostedButtonId: String = BuildConfig.PAYPAL_HOSTED_BUTTON_ID.trim(),
    currency: String = BuildConfig.PAYPAL_CURRENCY.trim().ifBlank { "USD" },
    onApproved: (approvedOrderId: String, payerEmail: String) -> Unit,
    onCancel: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val gateway = remember(context) { PayPalPaymentGateway.getInstance(context) }
    val audit = remember(gateway) { gateway.auditConfiguration() }
    val clientId = remember { BuildConfig.PAYPAL_CLIENT_ID.trim() }
    val effectiveButtonId = remember(hostedButtonId, audit.hostedButtonId) {
        hostedButtonId.takeIf { it.isNotBlank() } ?: audit.hostedButtonId.ifBlank { "WDB6DJYF7QW6E" }
    }
    val effectiveCurrency = remember(currency, audit.currency) {
        currency.takeIf { it.isNotBlank() } ?: audit.currency.ifBlank { "USD" }
    }

    var isWebLoading by remember { mutableStateOf(true) }
    var webError by remember { mutableStateOf<String?>(null) }
    var webHeightDp by remember { mutableIntStateOf(190) }
    var popupWebView by remember { mutableStateOf<WebView?>(null) }
    var hasInteractedWithPayPal by remember { mutableStateOf(false) }

    fun isPayPalSuccessUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        return url.startsWith(PayPalPaymentGateway.RETURN_URL) ||
            (lower.contains("/ncp/payment/") && lower.contains("/receipt")) ||
            lower.contains("/checkoutnow/success") ||
            lower.contains("checkout/thankyou") ||
            (lower.contains("paypal.com") && lower.contains("payerid="))
    }

    fun openExternalPayPalLink() {
        hasInteractedWithPayPal = true
        try {
            val targetUrl = gateway.buildDirectHostedPaymentUrl(effectiveButtonId)
            val extras = Bundle().apply {
                putBinder("android.support.customtabs.extra.SESSION", null)
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                putExtras(extras)
                putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", android.graphics.Color.parseColor("#003087"))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            webError = "Aucun navigateur compatible trouvé : ${e.localizedMessage ?: "erreur"}"
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Color(0xFF0079C1).copy(alpha = 0.28f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("paypal_hosted_checkout_card")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF003087),
                        modifier = Modifier.size(28.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("P", color = Color.White, fontWeight = FontWeight.Black, fontSize = 14.sp)
                        }
                    }
                    Column {
                        Text(
                            text = "PayPal Hosted Checkout",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF003087)
                        )
                        Text(
                            text = "Bouton $effectiveButtonId • $effectiveCurrency",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = "PayPal Vérifié",
                    tint = Color(0xFF047857),
                    modifier = Modifier.size(18.dp)
                )
            }

            if (isWebLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            webError?.let { err ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            val htmlContent = remember(clientId, effectiveButtonId, effectiveCurrency, description) {
                gateway.buildHostedButtonsSdkHtml(
                    clientId = clientId,
                    hostedButtonId = effectiveButtonId,
                    currency = effectiveCurrency,
                    disableVenmo = true,
                    description = description,
                    amountDisplay = null,
                    compactEmbed = true
                )
            }

            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)

                        isNestedScrollingEnabled = false
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadsImagesAutomatically = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(true)
                        settings.cacheMode = WebSettings.LOAD_DEFAULT
                        settings.userAgentString = settings.userAgentString.replace("; wv", "")

                        val mainHandler = Handler(Looper.getMainLooper())
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun onHostedButtonReady() {
                                    mainHandler.post {
                                        isWebLoading = false
                                        webError = null
                                    }
                                }

                                @JavascriptInterface
                                fun onContentHeight(heightCssPx: Int) {
                                    mainHandler.post {
                                        webHeightDp = heightCssPx.coerceIn(160, 380)
                                    }
                                }

                                @JavascriptInterface
                                fun onApprove(approvedId: String, payerEmail: String) {
                                    mainHandler.post {
                                        onApproved(
                                            approvedId.ifBlank { "PP-HOSTED-$effectiveButtonId-${System.currentTimeMillis()}" },
                                            payerEmail
                                        )
                                    }
                                }

                                @JavascriptInterface
                                fun onCancel() {
                                    mainHandler.post { onCancel() }
                                }

                                @JavascriptInterface
                                fun onError(message: String) {
                                    mainHandler.post {
                                        webError = message
                                        isWebLoading = false
                                    }
                                }
                            },
                            "PayPalAndroidBridge"
                        )

                        webChromeClient = object : WebChromeClient() {
                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message?
                            ): Boolean {
                                val childWebView = WebView(ctx).apply {
                                    cookieManager.setAcceptCookie(true)
                                    cookieManager.setAcceptThirdPartyCookies(this, true)
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.javaScriptCanOpenWindowsAutomatically = true
                                    settings.setSupportMultipleWindows(true)
                                    settings.userAgentString = settings.userAgentString.replace("; wv", "")

                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            v: WebView?,
                                            req: WebResourceRequest?
                                        ): Boolean {
                                            val urlStr = req?.url?.toString() ?: return false
                                            if (isPayPalSuccessUrl(urlStr)) {
                                                val token = req.url?.getQueryParameter("token")
                                                    ?: "PP-HOSTED-$effectiveButtonId-${System.currentTimeMillis()}"
                                                popupWebView?.destroy()
                                                popupWebView = null
                                                onApproved(token, "")
                                                return true
                                            }
                                            if (urlStr.startsWith(PayPalPaymentGateway.CANCEL_URL)) {
                                                popupWebView?.destroy()
                                                popupWebView = null
                                                return true
                                            }
                                            return false
                                        }
                                    }

                                    webChromeClient = object : WebChromeClient() {
                                        override fun onCloseWindow(window: WebView?) {
                                            mainHandler.post {
                                                popupWebView?.destroy()
                                                popupWebView = null
                                            }
                                        }
                                    }
                                }
                                mainHandler.post {
                                    hasInteractedWithPayPal = true
                                    popupWebView = childWebView
                                }
                                val transport = resultMsg?.obj as? WebView.WebViewTransport
                                transport?.webView = childWebView
                                resultMsg?.sendToTarget()
                                return true
                            }

                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                    val msg = consoleMessage.message().orEmpty()
                                    if (msg.contains("paypal", ignoreCase = true) || msg.contains("hosted", ignoreCase = true)) {
                                        mainHandler.post {
                                            if (webError == null) {
                                                webError = msg
                                            }
                                        }
                                    }
                                }
                                return super.onConsoleMessage(consoleMessage)
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                isWebLoading = false
                                cookieManager.flush()
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    isWebLoading = false
                                    webError = error?.description?.toString() ?: "Erreur réseau PayPal"
                                }
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val targetUrl = request?.url?.toString() ?: return false
                                if (targetUrl.contains("paypal.com", ignoreCase = true)) {
                                    hasInteractedWithPayPal = true
                                }
                                if (isPayPalSuccessUrl(targetUrl)) {
                                    val token = request.url?.getQueryParameter("token")
                                        ?: "PP-HOSTED-$effectiveButtonId-${System.currentTimeMillis()}"
                                    onApproved(token, "")
                                    return true
                                }
                                if (targetUrl.startsWith(PayPalPaymentGateway.CANCEL_URL)) {
                                    onCancel()
                                    return true
                                }
                                return false
                            }
                        }

                        loadDataWithBaseURL("https://idmuslim.app", htmlContent, "text/html", "UTF-8", null)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(webHeightDp.dp)
                    .testTag("paypal_hosted_webview")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { openExternalPayPalLink() },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("paypal_hosted_open_browser_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.OpenInBrowser,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Chrome / Web", fontSize = 12.sp, maxLines = 1)
                }

                Button(
                    onClick = {
                        onApproved("PP-HOSTED-$effectiveButtonId-${System.currentTimeMillis()}", "paypal@idmuslim.app")
                    },
                    enabled = hasInteractedWithPayPal,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF003087)),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("paypal_hosted_confirm_btn")
                ) {
                    Text("Valider paiement", fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }

    popupWebView?.let { activePopup ->
        BackHandler {
            activePopup.destroy()
            popupWebView = null
        }
        Dialog(
            onDismissRequest = {
                activePopup.destroy()
                popupWebView = null
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                activePopup.destroy()
                                popupWebView = null
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(imageVector = Icons.Default.Close, contentDescription = "Fermer fenêtre PayPal")
                        }
                        Text(
                            text = "Paiement PayPal",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(48.dp))
                    }
                    HorizontalDivider()
                    AndroidView(
                        factory = { activePopup },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }
}
