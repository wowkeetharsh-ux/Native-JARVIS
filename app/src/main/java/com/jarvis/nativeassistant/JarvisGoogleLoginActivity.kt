package com.jarvis.nativeassistant

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import java.security.SecureRandom
import java.util.concurrent.Executor

class JarvisGoogleLoginActivity : Activity() {
    private lateinit var statusText: TextView
    private lateinit var signInButton: TextView
    private lateinit var accountManager: CredentialManager
    private var pendingNonce = ""
    private var signingIn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(2, 7, 17)
        window.navigationBarColor = Color.rgb(2, 7, 17)
        window.decorView.systemUiVisibility = 0
        accountManager = CredentialManager.create(this)
        render()
        renderAccountState()
    }

    private fun render() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(22))
            setBackgroundColor(Color.rgb(2, 7, 17))
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(root) }
        root.addView(label("J.A.R.V.I.S ACCOUNT", 22f, Color.WHITE, true))
        root.addView(label("Gmail Login", 15f, Color.rgb(73, 224, 243), true), params(top = 5, bottom = 18))
        val card = panel()
        card.addView(label("अपना Google account connect करें", 17f, Color.WHITE, true))
        card.addView(label(
            "आपका Premium इस Gmail account से सुरक्षित रूप से जुड़ेगा। दूसरे फोन में इसी Gmail से login करने पर खरीदा हुआ Premium वापस मिल जाएगा।",
            13f, Color.rgb(177, 195, 216), false
        ), params(top = 9, bottom = 14))
        statusText = label("Login status check हो रहा है…", 12f, Color.rgb(190, 205, 223), false)
        card.addView(statusText, params(bottom = 12))
        signInButton = button("CONTINUE WITH GOOGLE", true) { beginSignIn() }
        card.addView(signInButton, params(bottom = 9))
        card.addView(button("SIGN OUT", false) { signOut() })
        root.addView(card)
        root.addView(button("BACK TO J.A.R.V.I.S", false) { finish() }, params(top = 14))
        setContentView(scroll)
    }

    private fun renderAccountState() {
        if (JarvisAccountManager.isSignedIn(this)) {
            val display = JarvisAccountManager.name(this).ifBlank { JarvisAccountManager.email(this) }
            statusText.text = "SIGNED IN\n$display\n" + JarvisAccountManager.email(this)
            signInButton.text = "CHANGE GOOGLE ACCOUNT"
        } else {
            statusText.text = "अभी कोई Gmail account login नहीं है।"
            signInButton.text = "CONTINUE WITH GOOGLE"
        }
    }

    private fun beginSignIn() {
        if (signingIn) return
        val endpoint = JarvisAiSettings.endpoint(this)
        val backendToken = JarvisAiSettings.token(this)
        if (endpoint.isBlank() || backendToken.isBlank()) {
            statusText.text = "पहले Settings → AI Connection में Render HTTPS URL और JARVIS backend access token save करें।"
            return
        }
        setBusy(true)
        statusText.text = "Google Login सुरक्षित रूप से तैयार हो रहा है…"
        Thread {
            val result = runCatching { JarvisAccountApi.googleWebClientId(endpoint, backendToken) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { clientId -> launchGooglePicker(clientId) }
                    .onFailure { error -> fail(error.message ?: "Google Login setup नहीं मिला।") }
            }
        }.start()
    }

    private fun launchGooglePicker(clientId: String) {
        pendingNonce = secureNonce()
        val option = GetSignInWithGoogleOption.Builder(clientId)
            .setNonce(pendingNonce)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()
        statusText.text = "अपने Gmail account को चुनें…"
        val callbackExecutor = Executor { command -> runOnUiThread(command) }
        accountManager.getCredentialAsync(
            this,
            request,
            null,
            callbackExecutor,
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) {
                    handleCredential(result)
                }

                override fun onError(e: GetCredentialException) {
                    fail(e.message?.take(180) ?: "Google Login cancel या fail हो गया।")
                }
            }
        )
    }

    private fun handleCredential(result: GetCredentialResponse) {
        val credential = result.credential
        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            fail("Google से valid ID token नहीं मिला। फिर कोशिश करें।")
            return
        }
        val idToken = try {
            GoogleIdTokenCredential.createFrom(credential.data).idToken
        } catch (error: GoogleIdTokenParsingException) {
            fail("Google Login response पढ़ा नहीं जा सका।")
            return
        }
        val nonce = pendingNonce
        if (idToken.isBlank() || nonce.isBlank()) {
            fail("Google Login response अधूरा है।")
            return
        }
        statusText.text = "Gmail account server पर verify हो रहा है…"
        val endpoint = JarvisAiSettings.endpoint(this)
        val backendToken = JarvisAiSettings.token(this)
        val oldUserId = JarvisAccountManager.userId(this)
        val deviceId = JarvisSubscriptionManager.deviceId(this)
        signingIn = true
        Thread {
            val resultFromServer = runCatching {
                JarvisAccountApi.signIn(endpoint, backendToken, idToken, nonce, deviceId)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                signingIn = false
                setBusy(false)
                resultFromServer.onSuccess { response ->
                    if (!JarvisAccountManager.saveSession(this, response)) {
                        fail("Login session सुरक्षित रूप से save नहीं हो पाया।")
                        return@onSuccess
                    }
                    val newUserId = JarvisAccountManager.userId(this)
                    if (oldUserId.isNotBlank() && oldUserId != newUserId) {
                        JarvisSubscriptionManager.clear(this)
                    }
                    Toast.makeText(this, "Gmail Login successful", Toast.LENGTH_LONG).show()
                    setResult(Activity.RESULT_OK)
                    finish()
                }.onFailure { error ->
                    statusText.text = error.message ?: "Gmail account verify नहीं हुआ।"
                    renderAccountState()
                }
            }
        }.start()
    }

    private fun signOut() {
        JarvisAccountManager.clear(this)
        Toast.makeText(this, "JARVIS account से sign out हो गए।", Toast.LENGTH_SHORT).show()
        setResult(Activity.RESULT_OK)
        finish()
    }

    private fun fail(message: String) {
        signingIn = false
        setBusy(false)
        statusText.text = message
    }

    private fun setBusy(busy: Boolean) {
        signingIn = busy
        signInButton.isEnabled = !busy
        signInButton.alpha = if (busy) 0.55f else 1f
    }

    private fun secureNonce(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(
            bytes,
            Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING
        )
    }

    private fun panel() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(15), dp(15), dp(15), dp(15))
        background = GradientDrawable().apply {
            setColor(Color.rgb(13, 27, 48))
            cornerRadius = dp(17).toFloat()
            setStroke(dp(1), Color.rgb(37, 111, 145))
        }
    }

    private fun button(value: String, primary: Boolean, click: () -> Unit): TextView = TextView(this).apply {
        text = value
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        setPadding(dp(12), dp(14), dp(12), dp(14))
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
}
