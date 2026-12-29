package com.jarvis.nativeassistant

import android.app.Activity
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.SignInButton
import androidx.credentials.exceptions.NoCredentialException
import java.util.concurrent.Executor

class JarvisGoogleLoginActivity : Activity() {
    private lateinit var statusText: TextView
    private lateinit var signInButton: SignInButton
    private lateinit var accountManager: CredentialManager
    private lateinit var firebaseAuth: FirebaseAuth
    private var signingIn = false
    private var forceLogin = false
    private var legacyFallbackStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(2, 7, 17)
        window.navigationBarColor = Color.rgb(2, 7, 17)
        window.decorView.systemUiVisibility = 0
        forceLogin = intent.getBooleanExtra(EXTRA_FORCE_LOGIN, false)
        accountManager = CredentialManager.create(this)
        firebaseAuth = FirebaseAuth.getInstance()
        if (forceLogin && JarvisAccountManager.isSignedIn(this)) {
            openMainAfterLogin()
            return
        }
        render()
        renderAccountState()
        if (forceLogin) {
            firebaseAuth.currentUser?.let { existingUser ->
                persistFirebaseSession(existingUser)
            }
        }
    }

    private fun render() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(14), dp(20), dp(22))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(1, 7, 18), Color.rgb(1, 12, 27), Color.rgb(0, 5, 15))
            )
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(root)
            setBackgroundColor(Color.rgb(1, 7, 18))
        }

        root.addView(ReactorView(this), LinearLayout.LayoutParams(-1, dp(285)).apply {
            topMargin = dp(0)
        })
        root.addView(label("J.A.R.V.I.S", 42f, Color.rgb(81, 218, 255), true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.20f
            setShadowLayer(dp(12).toFloat(), 0f, 0f, Color.rgb(0, 123, 255))
        })
        root.addView(label("Your Personal AI Assistant", 16f, Color.rgb(211, 231, 250), false).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.05f
        }, params(top = 0, bottom = 30))

        val welcome = label("Welcome to JARVIS", 29f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
        }
        root.addView(welcome, params(bottom = 9))
        root.addView(label(
            "Log in to unlock your personal AI assistant, settings, and premium features.",
            14f, Color.rgb(194, 210, 229), false
        ).apply {
            gravity = Gravity.CENTER
            maxLines = 3
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }, params(bottom = 28))

        // Use Google Play services' official sign-in button so the G mark stays crisp
        // and follows the SDK-provided branding instead of a hand-drawn approximation.
        signInButton = SignInButton(this).apply {
            setSize(SignInButton.SIZE_WIDE)
            setColorScheme(SignInButton.COLOR_LIGHT)
            setOnClickListener { beginSignIn() }
        }
        root.addView(signInButton, LinearLayout.LayoutParams(-1, dp(64)).apply {
            leftMargin = dp(7)
            rightMargin = dp(7)
        })

        statusText = label(
            "Secure Google sign-in  •  One account",
            12f, Color.rgb(183, 207, 230), false
        ).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        root.addView(statusText, params(top = 19, bottom = 10))

        root.addView(label("◇   Secure     •     Private     •     One Account", 13f,
            Color.rgb(182, 207, 232), false).apply {
            gravity = Gravity.CENTER
        }, params(top = 8, bottom = 6))

        if (!forceLogin) {
            root.addView(button("SIGN OUT", false) { signOut() }, params(top = 12, bottom = 5))
            root.addView(button("BACK TO J.A.R.V.I.S", false) { finish() }, params(top = 4))
        }
        setContentView(scroll)
    }

    private fun renderAccountState() {
        val firebaseUser = firebaseAuth.currentUser
        if (JarvisAccountManager.isSignedIn(this)) {
            val display = JarvisAccountManager.name(this).ifBlank { JarvisAccountManager.email(this) }
            statusText.text = "SIGNED IN\n" + display + "\n" + JarvisAccountManager.email(this)
        } else if (firebaseUser != null) {
            statusText.text = "Google account connected. Restoring your secure session…"
        } else {
            statusText.text = "Continue securely with your Google account"
        }
    }

    private fun beginSignIn() {
        if (signingIn) return
        firebaseAuth.currentUser?.let { existingUser ->
            persistFirebaseSession(existingUser)
            return
        }
        val resourceId = resources.getIdentifier("default_web_client_id", "string", packageName)
        if (resourceId == 0) {
            statusText.text =
                "Firebase Google Sign-in अभी पूरी तरह configure नहीं है। Firebase Console में Google provider Enable करें, Android SHA-1 जोड़ें और नया google-services.json डाउनलोड करें।"
            return
        }
        val serverClientId = getString(resourceId).trim()
        if (!serverClientId.endsWith(".apps.googleusercontent.com")) {
            statusText.text = "Firebase में Web OAuth client ID नहीं मिला। Google provider और SHA-1 configuration जाँचें।"
            return
        }
        setBusy(true)
        statusText.text = "Google account selector खुल रहा है…"
        launchGooglePicker(serverClientId)
    }

    private fun launchGooglePicker(serverClientId: String) {
        val googleIdOption = GetGoogleIdOption.Builder()
            .setServerClientId(serverClientId)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()
        statusText.text = "अपना Google account चुनें…"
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
                    if (e is NoCredentialException) {
                        statusText.text = "इस डिवाइस पर Google credential नहीं मिला। Account chooser खोल रहे हैं…"
                        launchLegacyGooglePicker(serverClientId, e.message)
                    } else {
                        fail("Credential Manager ${e.javaClass.simpleName}: ${e.message ?: "Google sign-in उपलब्ध नहीं है"}. Google Play services अपडेट करके दोबारा कोशिश करें।")
                    }
                }
            }
        )
    }


    @Suppress("DEPRECATION")
    private fun launchLegacyGooglePicker(serverClientId: String, credentialError: String?) {
        if (legacyFallbackStarted) {
            fail(credentialError?.take(180) ?: "Google account उपलब्ध नहीं है। Tablet में Google account जोड़कर फिर कोशिश करें।")
            return
        }
        legacyFallbackStarted = true
        try {
            val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestEmail()
                .requestIdToken(serverClientId)
                .build()
            val client = GoogleSignIn.getClient(this, options)
            statusText.text = "Google account chooser खुल रहा है…"
            startActivityForResult(client.signInIntent, REQUEST_GOOGLE_SIGN_IN)
        } catch (error: Exception) {
            fail("Google account chooser नहीं खुला। Tablet में Google Play services और Google account जाँचें।")
        }
    }

    @Deprecated("Deprecated Android callback; used for Google Sign-In fallback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_GOOGLE_SIGN_IN) return
        if (data == null) {
            val reason = if (resultCode == Activity.RESULT_CANCELED) {
                "Google account chooser ने कोई response नहीं दिया। Tablet Settings > Accounts में Google account जोड़ें और Google Play services अपडेट करें।"
            } else {
                "Google account chooser से response नहीं मिला (resultCode=$resultCode). Google Play services जाँचें।"
            }
            fail(reason)
            return
        }
        try {
            // Always inspect the returned intent, even when Android reports RESULT_CANCELED.
            // Google Play services can include the real ApiException status in this intent.
            val account = GoogleSignIn.getSignedInAccountFromIntent(data)
                .getResult(ApiException::class.java)
            val token = account.idToken.orEmpty()
            if (token.isBlank()) {
                fail("Google ID token नहीं मिला। Firebase Web OAuth client ID जाँचें।")
                return
            }
            statusText.text = "Firebase Authentication से account verify हो रहा है…"
            val firebaseCredential = GoogleAuthProvider.getCredential(token, null)
            firebaseAuth.signInWithCredential(firebaseCredential)
                .addOnCompleteListener(this) { task ->
                    if (isFinishing || isDestroyed) return@addOnCompleteListener
                    if (!task.isSuccessful) {
                        fail(task.exception?.localizedMessage ?: "Firebase Google Login असफल हुआ।")
                        return@addOnCompleteListener
                    }
                    val user = task.result?.user ?: firebaseAuth.currentUser
                    if (user == null) {
                        fail("Firebase ने account return नहीं किया। फिर कोशिश करें।")
                        return@addOnCompleteListener
                    }
                    persistFirebaseSession(user)
                }
        } catch (error: ApiException) {
            val reason = when (error.statusCode) {
                10 -> "OAuth DEVELOPER_ERROR (10): Firebase Android package name, SHA-1 और Web client ID का मिलान जाँचें।"
                12500 -> "Google sign-in failed (12500). Play services अपडेट करें और Google account दोबारा जोड़ें।"
                12501 -> "Google account chooser रद्द हुआ (12501). अगर आपने Cancel नहीं दबाया, तो device में Google account और Play services जाँचें।"
                12502 -> "Google sign-in पहले से चल रहा है (12502). कुछ देर बाद फिर कोशिश करें।"
                4 -> "Google account को device पर फिर से sign in करना होगा (4)."
                else -> "Google Play services error ${error.statusCode}: ${error.statusMessage ?: "अज्ञात त्रुटि"}"
            }
            fail(reason)
        } catch (error: Exception) {
            fail(error.localizedMessage ?: "Google Login असफल हुआ।")
        }
    }

    private fun handleCredential(result: GetCredentialResponse) {
        val credential = result.credential
        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            fail("Google से valid ID token नहीं मिला। फिर कोशिश करें।")
            return
        }
        val googleIdToken = try {
            GoogleIdTokenCredential.createFrom(credential.data).idToken
        } catch (error: GoogleIdTokenParsingException) {
            fail("Google Login response पढ़ा नहीं जा सका।")
            return
        }
        if (googleIdToken.isBlank()) {
            fail("Google Login response अधूरा है।")
            return
        }
        setBusy(true)
        statusText.text = "Firebase Authentication से account verify हो रहा है…"
        val credentialForFirebase = GoogleAuthProvider.getCredential(googleIdToken, null)
        firebaseAuth.signInWithCredential(credentialForFirebase)
            .addOnCompleteListener(this) { task ->
                if (isFinishing || isDestroyed) return@addOnCompleteListener
                if (!task.isSuccessful) {
                    fail(task.exception?.localizedMessage ?: "Firebase Google Login असफल हुआ।")
                    return@addOnCompleteListener
                }
                val firebaseUser = task.result?.user ?: firebaseAuth.currentUser
                if (firebaseUser == null) {
                    fail("Firebase ने account return नहीं किया। फिर कोशिश करें।")
                    return@addOnCompleteListener
                }
                persistFirebaseSession(firebaseUser)
            }
    }

    private fun persistFirebaseSession(user: FirebaseUser) {
        val email = user.email.orEmpty()
        if (email.isBlank() || !user.isEmailVerified) {
            fail("Verified Google email account से sign in करें।")
            return
        }
        if (user.providerData.none { it.providerId == "google.com" }) {
            fail("इस JARVIS account में Google sign-in provider नहीं मिला।")
            return
        }
        signingIn = true
        setBusy(true)
        statusText.text = "Firebase secure session save हो रहा है…"
        user.getIdToken(true).addOnCompleteListener(this) { task ->
            if (isFinishing || isDestroyed) return@addOnCompleteListener
            if (!task.isSuccessful) {
                fail(task.exception?.localizedMessage ?: "Firebase ID token प्राप्त नहीं हुआ।")
                return@addOnCompleteListener
            }
            val tokenResult = task.result
            val idToken = tokenResult.token.orEmpty()
            if (idToken.isBlank() || tokenResult.expirationTimestamp <= 0L) {
                fail("Firebase ने valid ID token नहीं दिया।")
                return@addOnCompleteListener
            }
            val accountResponse = JSONObject()
                .put("sessionToken", idToken)
                .put("expiresAtEpochMs", tokenResult.expirationTimestamp * 1000L)
                .put("user", JSONObject()
                    .put("id", user.uid)
                    .put("email", email)
                    .put("name", user.displayName.orEmpty())
                    .put("picture", user.photoUrl?.toString().orEmpty()))
            if (!JarvisAccountManager.saveSession(this, accountResponse)) {
                fail("Firebase login session सुरक्षित रूप से save नहीं हो पाया।")
                return@addOnCompleteListener
            }
            // Resolve this Gmail's server-side Premium plan before opening the home screen.
            // Local preferences are only a cache and may be stale.
            statusText.text = "Gmail account मिल गया। पुराना PRO plan और validity server से match हो रहे हैं…"
            Thread({
                val subscription = runCatching {
                    JarvisSubscriptionApi.status(
                        JarvisAiSettings.endpoint(this),
                        JarvisAccountManager.sessionToken(this)
                    )
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    subscription.onSuccess { status ->
                        JarvisSubscriptionManager.applyServerStatus(this, status)
                        val plan = status.optString("plan")
                        statusText.text = if (status.optBoolean("active")) {
                            "PRO Active • " + plan.uppercase() + " plan आपके Gmail से जुड़ा है।"
                        } else {
                            "Gmail verified • इस account पर अभी कोई active Premium plan नहीं है।"
                        }
                    }.onFailure {
                        // Continue sign-in, but checkout remains hidden until the server
                        // returns an authoritative subscription status.
                        statusText.text = "Gmail verified • Premium status अभी server से नहीं मिल पाया। फिर जाँच होगी।"
                    }
                    signingIn = false
                    setBusy(false)
                    Toast.makeText(this, "Firebase Google Login successful", Toast.LENGTH_LONG).show()
                    setResult(Activity.RESULT_OK)
                    if (forceLogin) openMainAfterLogin() else finish()
                }
            }, "Jarvis-Login-Premium-Match").start()
        }
    }

    private fun signOut() {
        firebaseAuth.signOut()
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

    private fun openMainAfterLogin() {
        val next = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (intent.getBooleanExtra(MainActivity.EXTRA_AUTO_START_VOICE_FROM_ALARM, false)) {
                putExtra(MainActivity.EXTRA_AUTO_START_VOICE_FROM_ALARM, true)
            }
        }
        startActivity(next)
        finish()
    }

    @Deprecated("Deprecated in Android API")
    override fun onBackPressed() {
        if (forceLogin) {
            Toast.makeText(this, "J.A.R.V.I.S खोलने के लिए पहले Google से sign in करें।", Toast.LENGTH_SHORT).show()
        } else {
            super.onBackPressed()
        }
    }

    private inner class ReactorView(context: android.content.Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height * 0.52f
            val radius = minOf(width * 0.43f, height * 0.48f)
            paint.style = Paint.Style.FILL
            paint.shader = RadialGradient(
                cx, cy, radius * 1.20f,
                intArrayOf(Color.argb(125, 0, 153, 255), Color.argb(34, 0, 92, 220), Color.TRANSPARENT),
                floatArrayOf(0f, 0.60f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius * 1.20f, paint)
            paint.shader = null

            val outer = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            for (ring in 0..5) {
                val r = radius * (0.34f + ring * 0.115f)
                paint.strokeWidth = dp(if (ring == 0) 3 else 1).toFloat()
                paint.color = Color.argb(190 - ring * 22, 20, 185, 255)
                canvas.drawCircle(cx, cy, r, paint)
            }
            paint.strokeWidth = dp(6).toFloat()
            paint.color = Color.rgb(0, 190, 255)
            canvas.drawArc(
                RectF(cx - radius * 0.72f, cy - radius * 0.72f, cx + radius * 0.72f, cy + radius * 0.72f),
                -45f, 78f, false, paint
            )
            paint.color = Color.rgb(0, 126, 255)
            canvas.drawArc(
                RectF(cx - radius * 0.72f, cy - radius * 0.72f, cx + radius * 0.72f, cy + radius * 0.72f),
                95f, 90f, false, paint
            )
            paint.color = Color.rgb(52, 225, 255)
            canvas.drawArc(
                RectF(cx - radius * 0.72f, cy - radius * 0.72f, cx + radius * 0.72f, cy + radius * 0.72f),
                220f, 72f, false, paint
            )

            paint.strokeWidth = dp(2).toFloat()
            for (i in 0 until 48) {
                val angle = Math.toRadians(i * 7.5 - 90.0)
                val inner = radius * 0.78f
                val outerR = radius * if (i % 4 == 0) 0.94f else 0.87f
                paint.color = if (i % 4 == 0) Color.rgb(56, 217, 255) else Color.argb(105, 15, 157, 245)
                canvas.drawLine(
                    cx + kotlin.math.cos(angle).toFloat() * inner,
                    cy + kotlin.math.sin(angle).toFloat() * inner,
                    cx + kotlin.math.cos(angle).toFloat() * outerR,
                    cy + kotlin.math.sin(angle).toFloat() * outerR,
                    paint
                )
            }
            paint.style = Paint.Style.FILL
            paint.shader = RadialGradient(
                cx, cy, radius * 0.34f,
                intArrayOf(Color.WHITE, Color.rgb(0, 222, 255), Color.rgb(0, 100, 220), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius * 0.34f, paint)
            paint.shader = null
            paint.color = Color.argb(180, 0, 222, 255)
            canvas.drawCircle(cx, cy, radius * 0.10f, paint)
        }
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

    companion object {
        private const val REQUEST_GOOGLE_SIGN_IN = 7401
        const val EXTRA_FORCE_LOGIN = "jarvis_force_google_login"
    }
}
