package com.jarvis.nativeassistant

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.razorpay.Checkout
import com.razorpay.PaymentData
import com.razorpay.PaymentResultWithDataListener
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class JarvisSubscriptionActivity : Activity(), PaymentResultWithDataListener {
    private lateinit var statusText: TextView
    private lateinit var accountButton: TextView
    private lateinit var monthButton: TextView
    private lateinit var yearButton: TextView
    private lateinit var lifetimeButton: TextView
    private var pendingOrderId = ""
    private var pendingPlan = ""
    private var lockedPlayer: MediaPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(2, 7, 17)
        window.navigationBarColor = Color.rgb(2, 7, 17)
        window.decorView.systemUiVisibility = 0
        Checkout.preload(applicationContext)
        render()
        playLockedVoice()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun render() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(20))
            setBackgroundColor(Color.rgb(2, 7, 17))
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(root) }
        root.addView(label("J.A.R.V.I.S • PREMIUM", 23f, Color.WHITE, true))
        root.addView(label("Unlock Your Power, Boss", 14f, Color.rgb(73, 224, 243), true), params(top = 4, bottom = 14))

        val intro = panel()
        intro.addView(label(
            "एक बार payment करें। 1 Month और 1 Year plans अपने-आप renew नहीं होंगे। Lifetime plan हमेशा के लिए रहेगा।",
            13f, Color.rgb(190, 205, 223), false
        ))
        root.addView(intro, params(bottom = 12))

        val accountPanel = panel()
        accountPanel.addView(label("GOOGLE ACCOUNT", 11f, Color.rgb(73, 224, 243), true), params(bottom = 8))
        accountButton = button("CONTINUE WITH GOOGLE", true) { openGoogleLogin() }
        accountPanel.addView(accountButton, params(bottom = 6))
        accountPanel.addView(label("Premium खरीद और restore आपके Gmail account से जुड़े रहेंगे।", 11f, Color.rgb(158, 177, 200), false))
        root.addView(accountPanel, params(bottom = 12))

        val plans = panel()
        plans.addView(label("CHOOSE YOUR PLAN", 11f, Color.rgb(73, 224, 243), true), params(bottom = 9))
        monthButton = planButton("1 MONTH  •  ₹21", "30 days", "month")
        yearButton = planButton("1 YEAR  •  ₹49", "365 days", "year")
        lifetimeButton = planButton("LIFETIME  •  ₹99", "One-time payment", "lifetime")
        plans.addView(monthButton, params(bottom = 8))
        plans.addView(yearButton, params(bottom = 8))
        plans.addView(lifetimeButton)
        root.addView(plans, params(bottom = 12))

        val status = panel()
        statusText = label("Subscription status जाँचा जा रहा है…", 12f, Color.rgb(190, 205, 223), false)
        status.addView(statusText)
        root.addView(status, params(bottom = 12))

        root.addView(button("RESTORE / CHECK PREMIUM", false) { refreshStatus() }, params(bottom = 8))
        root.addView(button("BACK TO J.A.R.V.I.S", false) { finish() })
        root.addView(label(
            "Payment Razorpay Checkout से होगा। Premium केवल server पर captured payment verify होने के बाद खुलेगा। Backend configure नहीं है तो payment शुरू नहीं होगी।",
            10f, Color.rgb(138, 159, 184), false
        ), params(top = 14))
        setContentView(scroll)
    }

    private fun openGoogleLogin() {
        startActivity(Intent(this, JarvisGoogleLoginActivity::class.java))
    }

    private fun refreshStatus() {
        val sessionToken = JarvisAccountManager.sessionToken(this)
        accountButton.text = if (sessionToken.isBlank()) "CONTINUE WITH GOOGLE" else
            "SIGNED IN • " + JarvisAccountManager.email(this)
        if (sessionToken.isBlank()) {
            JarvisSubscriptionManager.clear(this)
            statusText.text = "Premium देखने, खरीदने या restore करने के लिए पहले Gmail से login करें।"
            disablePlans(true)
            return
        }
        setBusy(true)
        val endpoint = JarvisAiSettings.endpoint(this)
        if (endpoint.isBlank()) {
            setBusy(false)
            statusText.text = "Settings → AI Connection में Render HTTPS Backend URL save करें।"
            return
        }
        Thread {
            val result = runCatching {
                JarvisSubscriptionApi.status(endpoint, sessionToken)
            }
            runOnUiThread {
                setBusy(false)
                result.onSuccess { json ->
                    JarvisSubscriptionManager.applyServerStatus(this, json)
                    if (JarvisSubscriptionManager.isPremium(this)) {
                        val planName = when (JarvisSubscriptionManager.plan(this)) {
                            "month" -> "1 Month"
                            "year" -> "1 Year"
                            "lifetime" -> "Lifetime"
                            else -> "Premium"
                        }
                        val expiry = JarvisSubscriptionManager.expiresAt(this)
                        statusText.text = if (expiry == 0L) "PREMIUM ACTIVE • $planName • No expiry"
                            else "PREMIUM ACTIVE • $planName • Expires " +
                                SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(expiry))
                        disablePlans(true)
                    } else {
                        statusText.text = "PREMIUM LOCKED • कोई active subscription नहीं मिला।"
                        disablePlans(false)
                    }
                }.onFailure { error ->
                    statusText.text = error.message ?: "Subscription status check नहीं हो पाया।"
                }
            }
        }.start()
    }

    private fun buy(plan: String) {
        val sessionToken = JarvisAccountManager.sessionToken(this)
        if (sessionToken.isBlank()) {
            statusText.text = "Payment से पहले Gmail login करें।"
            openGoogleLogin()
            return
        }
        val endpoint = JarvisAiSettings.endpoint(this)
        if (endpoint.isBlank()) {
            statusText.text = "पहले Settings → AI Connection में Render HTTPS Backend URL save करें।"
            return
        }
        if (JarvisSubscriptionManager.isPremium(this) && JarvisSubscriptionManager.plan(this) == "lifetime") {
            statusText.text = "Lifetime Premium पहले से active है।"
            return
        }
        pendingPlan = plan
        setBusy(true)
        statusText.text = "Secure payment order बनाया जा रहा है…"
        Thread {
            val result = runCatching {
                JarvisSubscriptionApi.createOrder(endpoint, sessionToken, plan)
            }
            runOnUiThread {
                setBusy(false)
                result.onSuccess { order ->
                    pendingOrderId = order.optString("orderId")
                    val keyId = order.optString("keyId")
                    val amount = order.optInt("amount")
                    val mode = order.optString("mode").lowercase()
                    val expectedKeyPrefix = when (mode) {
                        "test" -> "rzp_test_"
                        "live" -> "rzp_live_"
                        else -> ""
                    }
                    if (pendingOrderId.isBlank() || keyId.isBlank() || amount <= 0 ||
                        expectedKeyPrefix.isBlank() || !keyId.startsWith(expectedKeyPrefix)) {
                        statusText.text = "Razorpay mode और API key match नहीं हुए। Test/Live backend settings जाँचें।"
                        return@onSuccess
                    }
                    statusText.text = if (mode == "test") {
                        "TEST MODE • कोई असली पैसा charge नहीं होगा। Checkout खोल रहे हैं…"
                    } else {
                        "LIVE MODE • असली payment checkout खोल रहे हैं…"
                    }
                    try {
                        val checkout = Checkout()
                        checkout.setKeyID(keyId)
                        val options = JSONObject()
                            .put("name", "J.A.R.V.I.S")
                            .put("description", (if (mode == "test") "[TEST] " else "") + "J.A.R.V.I.S Premium • " + order.optString("planName"))
                            .put("currency", "INR")
                            .put("amount", amount)
                            .put("order_id", pendingOrderId)
                            .put("theme", JSONObject().put("color", "#11CDEB"))
                        checkout.open(this, options)
                    } catch (error: Exception) {
                        statusText.text = "Razorpay Checkout नहीं खुला: " + (error.message ?: "Unknown error")
                    }
                }.onFailure { error ->
                    statusText.text = error.message ?: "Payment order नहीं बन पाया।"
                }
            }
        }.start()
    }

    override fun onPaymentSuccess(razorpayPaymentId: String?, paymentData: PaymentData?) {
        val callbackData = paymentData?.data
        val paymentId = callbackData?.optString("razorpay_payment_id").orEmpty()
            .ifBlank { razorpayPaymentId.orEmpty() }
        val orderId = callbackData?.optString("razorpay_order_id").orEmpty()
            .ifBlank { pendingOrderId }
        val signature = callbackData?.optString("razorpay_signature").orEmpty()

        if (paymentId.isBlank() || orderId.isBlank() || signature.isBlank()) {
            statusText.text = "Razorpay का order/payment/signature response अधूरा है। Premium locked रहेगा। Restore / Check Premium दबाएँ।"
            return
        }
        if (pendingOrderId.isNotBlank() && orderId != pendingOrderId) {
            statusText.text = "Payment order mismatch मिला। Premium locked रहेगा।"
            return
        }
        setBusy(true)
        statusText.text = "Payment मिल गया। Server से signature और captured status verify हो रहा है…"
        Thread {
            val result = runCatching {
                JarvisSubscriptionApi.verifyPayment(
                    JarvisAiSettings.endpoint(this), JarvisAccountManager.sessionToken(this),
                    orderId, paymentId, signature
                )
            }
            runOnUiThread {
                setBusy(false)
                result.onSuccess { json ->
                    JarvisSubscriptionManager.applyServerStatus(this, json)
                    if (JarvisSubscriptionManager.isPremium(this)) {
                        Toast.makeText(this, "Premium successfully unlocked!", Toast.LENGTH_LONG).show()
                        finish()
                    } else {
                        statusText.text = "Payment verify हुआ लेकिन subscription active नहीं है। Restore / Check Premium दबाएँ।"
                    }
                }.onFailure { error ->
                    statusText.text = "Payment verify नहीं हुआ: " + (error.message ?: "Server error") + "। Premium locked रहेगा।"
                }
            }
        }.start()
    }

    override fun onPaymentError(code: Int, response: String?, paymentData: PaymentData?) {
        statusText.text = "Payment cancel/failed (code $code). Premium locked है। " + response.orEmpty().take(160)
        Toast.makeText(this, "Payment पूरा नहीं हुआ।", Toast.LENGTH_LONG).show()
    }

    private fun playLockedVoice() {
        val audioResource = resources.getIdentifier("jarvis_premium_locked", "raw", packageName)
        if (audioResource == 0) return
        val player = runCatching { MediaPlayer.create(this, audioResource) }.getOrNull() ?: return
        lockedPlayer = player
        player.setOnCompletionListener { completed ->
            runCatching { completed.release() }
            if (lockedPlayer === completed) lockedPlayer = null
        }
        player.start()
    }

    private fun setBusy(busy: Boolean) {
        val enabled = !busy && JarvisAccountManager.isSignedIn(this)
        monthButton.isEnabled = enabled
        yearButton.isEnabled = enabled
        lifetimeButton.isEnabled = enabled && JarvisSubscriptionManager.plan(this) != "lifetime"
        monthButton.alpha = if (monthButton.isEnabled) 1f else 0.45f
        yearButton.alpha = if (yearButton.isEnabled) 1f else 0.45f
        lifetimeButton.alpha = if (lifetimeButton.isEnabled) 1f else 0.45f
    }

    private fun disablePlans(disabled: Boolean) {
        val signedIn = JarvisAccountManager.isSignedIn(this)
        monthButton.isEnabled = !disabled && signedIn
        yearButton.isEnabled = !disabled && signedIn
        lifetimeButton.isEnabled = !disabled && signedIn && JarvisSubscriptionManager.plan(this) != "lifetime"
        monthButton.alpha = if (monthButton.isEnabled) 1f else 0.45f
        yearButton.alpha = if (yearButton.isEnabled) 1f else 0.45f
        lifetimeButton.alpha = if (lifetimeButton.isEnabled) 1f else 0.45f
    }

    private fun panel() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(13), dp(14), dp(13))
        background = GradientDrawable().apply {
            setColor(Color.rgb(13, 27, 48)); cornerRadius = dp(16).toFloat()
            setStroke(dp(1), Color.rgb(37, 111, 145))
        }
    }

    private fun planButton(title: String, subtitle: String, plan: String): TextView =
        button(title + "\n" + subtitle, true) { buy(plan) }

    private fun button(value: String, primary: Boolean, click: () -> Unit): TextView = TextView(this).apply {
        text = value
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        setPadding(dp(12), dp(13), dp(12), dp(13))
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            if (primary) intArrayOf(Color.rgb(0, 195, 220), Color.rgb(0, 109, 165))
            else intArrayOf(Color.rgb(16, 34, 58), Color.rgb(12, 28, 48))
        ).apply {
            cornerRadius = dp(13).toFloat()
            setStroke(dp(1), if (primary) Color.rgb(34, 218, 245) else Color.rgb(45, 102, 135))
        }
        isClickable = true
        setOnClickListener { click() }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }

    private fun params(bottom: Int = 0, top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply {
        if (bottom > 0) bottomMargin = dp(bottom)
        if (top > 0) topMargin = dp(top)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        lockedPlayer?.let { runCatching { it.release() } }
        lockedPlayer = null
        super.onDestroy()
    }
}
