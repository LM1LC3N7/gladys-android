package co.milcent.gladys

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.method.PasswordTransformationMethod
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.autofill.AutofillManager
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Executors

/**
 * The whole app: the first launch questions, then Gladys in the system WebView, from
 * home or through Gladys Plus depending on what answers.
 */
class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var network: NetworkWatcher
    private lateinit var web: WebView
    private lateinit var snapshot: ImageView
    private lateinit var panel: View
    private lateinit var panelTitle: TextView
    private lateinit var panelText: TextView
    private lateinit var panelHint: TextView
    private lateinit var panelInput: EditText
    private lateinit var panelPrimary: Button
    private lateinit var panelSecondary: Button
    private lateinit var panelBack: Button
    private lateinit var panelStep: TextView
    private lateinit var panelInputLabel: TextView
    private lateinit var placeholder: View
    private lateinit var accountBanner: View
    private lateinit var accountTitle: TextView
    private lateinit var accountText: TextView
    private lateinit var accountAction: Button
    private lateinit var loginSlot: ViewGroup

    // The native login form exists only while shown (see layout/login_fields.xml).
    private var loginEmail: EditText? = null
    private var loginPassword: EditText? = null

    /** The user chose to type in the page: no native form until the next login page. */
    private var loginDismissed = false
    private lateinit var chip: View
    private lateinit var chipSpinner: ProgressBar
    private lateinit var chipText: TextView

    private val main = Handler(Looper.getMainLooper())
    private val io: ExecutorService = Executors.newSingleThreadExecutor()

    private var config: Config? = null

    /** The target the WebView shows or is loading; null before the first load. */
    private var current: Target? = null

    /** Each resolution gets a number: the answer of an older one is ignored. */
    private var generation = 0
    private var loadFailed = false
    private var failures = 0
    private var pageShown = false
    private var setupBack: (() -> Unit)? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    private val retry = Runnable { resolve() }

    /** The WebView was destroyed after a renderer crash; the activity is being relaunched. */
    private var webGone = false

    /** After two renderer crashes in a row, nothing loads until the user asks. */
    private var holdAfterCrash = false

    /** Gladys Plus is shown on purpose, for its login right after the one at home. */
    private var pairing = false

    /** The "ready" message is shown once the page after pairing is drawn. */
    private var readyPending = false

    /** Origin of the last login page seen: leaving it for a page of Gladys is a login. */
    private var authOrigin: String? = null

    /** Page of Gladys waiting to prove a session by staying on screen. */
    private var sessionUrl: String? = null

    // The Gladys front sends a visitor without a session to its login page right after
    // loading: a page of Gladys still shown a moment later means a session.
    private val sessionCheck =
        Runnable {
            val url = sessionUrl
            val target = current
            if (url != null && target != null && web.url == url && isPageOf(target, url)) onSession(target)
        }
    private val hideReady = Runnable { hideChip() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bindViews()
        drawBehindSystemBars()
        store = Store(this)
        network = NetworkWatcher(this) { onNetworkChanged() }
        setUpWebView()
        listenToBack()

        config = store.load()
        if (config == null) askLocal() else showSnapshot()
        if (config != null && recoveringFromCrash) afterRendererCrash()
    }

    override fun onStart() {
        super.onStart()
        web.onResume()
        web.resumeTimers()
        network.start()
        web.setNetworkAvailable(network.isConnected())
        // Back on screen: the network may have changed while away (home -> street).
        if (config != null) resolve()
    }

    override fun onPause() {
        super.onPause()
        // After a renderer crash the WebView is destroyed and the activity relaunched:
        // nothing to save from it.
        if (pageShown && !webGone) {
            // Reopening on the login page after logging in would be wrong: "/" chooses.
            store.lastPage = if (Urls.isEntryPage(web.url)) "/" else Urls.pageOf(web.url)
            captureSnapshot()
        }
        CookieManager.getInstance().flush()
    }

    override fun onStop() {
        super.onStop()
        network.stop()
        main.removeCallbacks(retry)
        main.removeCallbacks(sessionCheck)
        // The page is told that it is hidden (visibilitychange): Gladys checks its
        // connection by itself when it is visible again, before sending any command.
        if (!webGone) {
            web.onPause()
            web.pauseTimers()
        }
    }

    override fun onDestroy() {
        io.shutdown()
        if (!webGone) web.destroy()
        super.onDestroy()
    }

    /** Says what happened after the page renderer crashed, and stops a crash loop. */
    private fun afterRendererCrash() {
        recoveringFromCrash = false
        if (!renderCrashLoop) {
            showChip(getString(R.string.status_renderer_restart), spinner = true)
            return
        }
        holdAfterCrash = true
        showPanel(
            title = getString(R.string.renderer_loop_title),
            text = getString(R.string.renderer_loop_text),
            hint = null,
            primary =
                getString(R.string.retry) to {
                    holdAfterCrash = false
                    renderCrashLoop = false
                    hidePanel()
                    resolve()
                },
        )
    }

    // ---------------------------------------------------------------- first launch

    private fun askLocal() {
        showPanel(
            step = 1,
            title = getString(R.string.setup_welcome),
            text = getString(R.string.setup_local_question),
            hint = getString(R.string.setup_local_hint),
            primary = getString(R.string.yes) to { askAddress() },
            secondary = getString(R.string.no) to { askPlus(null) },
        )
        setupBack = null
    }

    private fun askAddress() {
        showPanel(
            step = 1,
            title = getString(R.string.setup_address_title),
            text = null,
            hint = getString(R.string.setup_address_hint),
            primary = getString(R.string.next) to { submitAddress() },
            back = getString(R.string.back) to { askLocal() },
        )
        panelInputLabel.visibility = View.VISIBLE
        panelInput.visibility = View.VISIBLE
        if (panelInput.text.isEmpty()) panelInput.setText(Config.DEFAULT_LOCAL)
        panelInput.setSelection(panelInput.text.length)
        panelInput.setOnEditorActionListener { _, _, _ ->
            submitAddress()
            true
        }
        panelInput.requestFocus()
        setupBack = { askLocal() }
    }

    private fun submitAddress() {
        val origin = Urls.normalizeLocal(panelInput.text.toString())
        if (origin == null) {
            panelInput.error = getString(R.string.setup_address_invalid)
            return
        }
        hideKeyboard()
        askPlus(origin)
    }

    private fun askPlus(localOrigin: String?) {
        showPanel(
            step = 2,
            title = getString(R.string.setup_plus_question),
            text = getString(R.string.setup_plus_hint),
            hint = getString(R.string.setup_answers_final),
            primary = getString(R.string.yes) to { finishSetup(Config(localOrigin, hasPlus = true)) },
            secondary =
                getString(R.string.no) to {
                    if (localOrigin != null) finishSetup(Config(localOrigin, hasPlus = false)) else showPlusNeeded()
                },
            back = getString(R.string.back) to { if (localOrigin != null) askAddress() else askLocal() },
        )
        setupBack = { if (localOrigin != null) askAddress() else askLocal() }
    }

    private fun showPlusNeeded() {
        // Nothing is saved: once subscribed, the user opens the app again and says yes.
        showPanel(
            title = getString(R.string.setup_plus_needed_title),
            text = getString(R.string.setup_plus_needed_text),
            hint = null,
            primary = getString(R.string.discover_plus) to { openPlusOffer() },
            back = getString(R.string.back) to { askLocal() },
        )
        setupBack = { askLocal() }
    }

    private fun finishSetup(answers: Config) {
        store.save(answers)
        config = answers
        setupBack = null
        hidePanel()
        if (!answers.hasPlus) Toast.makeText(this, R.string.setup_local_only_note, Toast.LENGTH_LONG).show()
        resolve()
    }

    // ---------------------------------------------------------------- where to open Gladys

    private fun onNetworkChanged() {
        web.setNetworkAvailable(network.isConnected())
        if (config != null) resolve()
    }

    /** Finds where Gladys answers now, then shows it there. */
    private fun resolve() {
        if (holdAfterCrash || webGone) return
        val answers = config ?: return
        val run = ++generation
        main.removeCallbacks(retry)
        if (!network.isConnected()) {
            showChip(getString(R.string.status_offline), spinner = false)
            return
        }
        if (pairing) {
            open(Target.PLUS)
            return
        }
        val localOrigin = answers.localOrigin
        if (localOrigin == null || !network.mayReachHome()) {
            open(answers.decide(localAnswers = false))
            return
        }
        if (current == null) showChip(getString(R.string.status_looking_home), spinner = true)
        val onNetwork = network.activeNetwork()
        var done = false
        val conclude = { localAnswers: Boolean ->
            if (run == generation && !done) {
                done = true
                open(answers.decide(localAnswers))
            }
        }
        // Never wait longer than the deadline, whatever the DNS of the network does.
        main.postDelayed({ conclude(false) }, Timing.PROBE_DEADLINE_MS)
        Thread {
            val answered = Probe.gladysAnswers(localOrigin, onNetwork)
            main.post { conclude(answered) }
        }.start()
    }

    private fun open(target: Target) {
        val answers = config ?: return
        if (target == Target.UNREACHABLE) {
            current = target
            showAway()
            return
        }
        if (panel.visibility == View.VISIBLE) hidePanel()
        if (target == current && !loadFailed) {
            if (pageShown) hideChip()
            return
        }
        val switching = current != null && current != Target.UNREACHABLE && current != target && pageShown
        val status =
            when {
                pairing -> R.string.status_pairing
                switching && target == Target.LOCAL -> R.string.status_switch_home
                switching -> R.string.status_switch_plus
                target == Target.LOCAL -> R.string.status_loading_home
                else -> R.string.status_loading_plus
            }
        showChip(getString(status), spinner = true)
        val page = if (web.url != null) Urls.pageOf(web.url) else store.lastPage
        if (current != target) failures = 0
        current = target
        loadFailed = false
        web.loadUrl(answers.originOf(target) + page)
    }

    private fun onLoadFailed(reason: String) {
        loadFailed = true
        failures += 1
        if (!network.isConnected()) {
            showChip(getString(R.string.status_offline), spinner = false)
            return
        }
        if (pageShown || snapshot.visibility == View.VISIBLE) {
            // The last page stays on screen, the chip says what is going on.
            web.visibility = View.INVISIBLE
            placeholder.visibility = View.VISIBLE
            showSnapshotIfAny()
            showChip(getString(R.string.status_error), spinner = true)
        } else {
            hideChip()
            showPanel(
                title = getString(R.string.error_title),
                text = getString(R.string.error_text, reason),
                hint = null,
                primary = getString(R.string.retry) to { resolve() },
            )
        }
        pageShown = false
        main.postDelayed(retry, Timing.retryDelay(failures))
    }

    private fun showAway() {
        hideChip()
        showPanel(
            title = getString(R.string.away_title),
            text = getString(R.string.away_text),
            hint = null,
            primary = getString(R.string.retry) to { resolve() },
            secondary = getString(R.string.discover_plus) to { openPlusOffer() },
        )
    }

    // ---------------------------------------------------------------- WebView

    // Gladys is a JavaScript application; only its two origins are ever loaded here,
    // every other link opens in the browser.
    @SuppressLint("SetJavaScriptEnabled")
    private fun setUpWebView() {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true // the sessions of Gladys and Gladys Plus
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT // the HTTP cache keeps the interface on the phone
            // Tells Gladys (logs, sessions list) that this app is the client: "GladysAndroid/1.2.3".
            userAgentString = "$userAgentString GladysAndroid/${appVersion()}"
        }
        WebView.setWebContentsDebuggingEnabled(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        // Password managers (1Password, Bitwarden, ...) fill the login forms of the page
        // through the autofill service of Android, which the WebView feeds with the fields
        // and the web domain (plus.gladysassistant.com, gladys.local).
        web.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
        web.webViewClient = Client()
        web.webChromeClient = Chrome()
        web.setDownloadListener { url, _, _, _, _ -> openExternally(Uri.parse(url)) }
    }

    private fun appVersion(): String = packageManager.getPackageInfo(packageName, 0).versionName ?: "0"

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val origin = Urls.originOf(request.url.toString())
            val allowed = current?.let { config?.originOf(it) }
            if (origin != null && origin == allowed) return false
            openExternally(request.url)
            return true
        }

        // Called for every navigation, the in-page ones of the Gladys front included.
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            showAccountBanner(url)
            watchSession(url)
            offerLocalLogin(url)
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (loadFailed) return
            failures = 0
            web.visibility = View.VISIBLE
            // Show the page once it is drawn, not before: the last page stays until then.
            web.postVisualStateCallback(
                0,
                object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        if (!loadFailed) revealPage()
                    }
                },
            )
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) onLoadFailed(error.description.toString())
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame && response.statusCode >= SERVER_ERROR) onLoadFailed("HTTP ${response.statusCode}")
        }

        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            // The page renderer crashed or was killed: start again with a fresh WebView.
            // Twice within a minute, wait for the user instead of looping.
            val now = SystemClock.elapsedRealtime()
            renderCrashLoop = lastRenderCrashAt != 0L && now - lastRenderCrashAt < Timing.RENDER_CRASH_LOOP_MS
            lastRenderCrashAt = now
            recoveringFromCrash = true
            webGone = true
            pageShown = false
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            recreate()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowFileChooser(
            view: WebView,
            callback: ValueCallback<Array<Uri>>,
            params: FileChooserParams,
        ): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = callback
            return try {
                startActivityForResult(params.createIntent(), REQUEST_FILE)
                true
            } catch (_: ActivityNotFoundException) {
                fileCallback = null
                false
            }
        }
    }

    @Deprecated("Platform Activity callback, the only one without AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_FILE) {
            fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCallback = null
        }
    }

    /** Notes when the user has a session on the target shown, at once after a login. */
    private fun watchSession(url: String) {
        main.removeCallbacks(sessionCheck)
        val target = current ?: return
        if (Urls.isAuthPage(url)) {
            authOrigin = Urls.originOf(url)
            return
        }
        if (!isPageOf(target, url)) return
        if (authOrigin == Urls.originOf(url)) {
            authOrigin = null
            onSession(target)
        } else {
            sessionUrl = url
            main.postDelayed(sessionCheck, Timing.SESSION_STABLE_MS)
        }
    }

    /** Whether [url] is a page of Gladys itself (not the root nor a login page) on [target]. */
    private fun isPageOf(target: Target, url: String): Boolean =
        Urls.originOf(url) == config?.originOf(target) && !Urls.isEntryPage(url)

    private fun onSession(target: Target) {
        val answers = config ?: return
        if (!store.hasSession(target)) store.markSession(target)
        if (pairing && target == Target.PLUS) {
            readyPending = true
            endPairing()
        } else if (answers.shouldPairPlus(target, store.hasSession(Target.PLUS), store.pairingDone)) {
            pairing = true
            open(Target.PLUS)
        }
    }

    /** Back to the automatic choice: after the Gladys Plus login, or when put off. */
    private fun endPairing() {
        pairing = false
        store.pairingDone = true
        accountAction.visibility = View.GONE
        resolve()
    }

    /** On a login page, says which Gladys it is: the accounts of home and Gladys Plus differ. */
    private fun showAccountBanner(url: String?) {
        val target = current
        if (!Urls.isAuthPage(url) || (target != Target.LOCAL && target != Target.PLUS)) {
            accountBanner.visibility = View.GONE
            return
        }
        val pairingLogin = pairing && target == Target.PLUS
        val nativeLogin = target == Target.LOCAL && config?.localOrigin?.startsWith("http:") == true
        accountAction.visibility = if (pairingLogin || nativeLogin) View.VISIBLE else View.GONE
        if (pairingLogin) {
            accountAction.text = getString(R.string.later)
            accountAction.setOnClickListener { endPairing() }
        } else if (nativeLogin) {
            accountAction.text = getString(R.string.login_fill)
            accountAction.setOnClickListener { askLocalLogin() }
        }
        if (pairingLogin) {
            accountTitle.text = getString(R.string.account_pairing_title)
            accountText.text = getString(R.string.account_pairing_text)
        } else if (target == Target.PLUS) {
            accountTitle.text = getString(R.string.account_plus_title)
            accountText.text = getString(R.string.account_plus_text)
        } else {
            val host = config?.localOrigin?.substringAfter("://") ?: ""
            accountTitle.text = getString(R.string.account_local_title, host)
            accountText.text = getString(R.string.account_local_text)
        }
        accountBanner.visibility = View.VISIBLE
    }

    /** The native login form, for the password manager, put into the page on submit. */
    private fun askLocalLogin() {
        val host = config?.localOrigin?.substringAfter("://") ?: return
        showPanel(
            title = getString(R.string.login_title),
            text = getString(R.string.login_text, host),
            hint = null,
            primary = getString(R.string.login_submit) to { submitLocalLogin() },
            back =
                getString(R.string.login_type_in_page) to {
                    loginDismissed = true
                    closeLocalLogin()
                },
        )
        layoutInflater.inflate(R.layout.login_fields, loginSlot, true)
        val email = loginSlot.findViewById<EditText>(R.id.login_email)
        val password = loginSlot.findViewById<EditText>(R.id.login_password)
        password.setOnEditorActionListener { _, _, _ ->
            submitLocalLogin()
            true
        }
        val toggle = loginSlot.findViewById<ImageButton>(R.id.login_show_password)
        toggle.setOnClickListener {
            val shown = password.transformationMethod == null
            password.transformationMethod = if (shown) PasswordTransformationMethod.getInstance() else null
            password.setSelection(password.text.length)
            toggle.contentDescription =
                getString(if (shown) R.string.login_show_password else R.string.login_hide_password)
            toggle.alpha = if (shown) 1f else ICON_ACTIVE_ALPHA
        }
        loginEmail = email
        loginPassword = password
        email.requestFocus()
        setupBack = {
            loginDismissed = true
            closeLocalLogin()
        }
    }

    private fun submitLocalLogin() {
        val email = loginEmail?.text?.toString()?.trim().orEmpty()
        val password = loginPassword?.text?.toString().orEmpty()
        if (email.isEmpty() || password.isEmpty()) return
        val origin = config?.localOrigin
        // Only into the login page of the configured Gladys at home, nowhere else.
        if (current != Target.LOCAL || Urls.originOf(web.url ?: "") != origin || !Urls.isAuthPage(web.url)) {
            closeLocalLogin()
            return
        }
        // The password manager offers to save what was typed by hand.
        getSystemService(AutofillManager::class.java)?.commit()
        hideKeyboard()
        showLoginBusy(true)
        web.evaluateJavascript(LoginScript.fill(email, password)) { result ->
            if (result?.contains(LoginScript.NO_FIELDS) == true) {
                Toast.makeText(this, R.string.login_no_fields, Toast.LENGTH_LONG).show()
                loginDismissed = true
                closeLocalLogin()
            }
        }
        // The form stays over the page until Gladys answers: leaving the login page closes
        // it (offerLocalLogin), staying there means a refusal.
        main.postDelayed(loginOutcome, Timing.LOGIN_ANSWER_MS)
    }

    private val loginOutcome =
        Runnable {
            if (loginEmail == null || !Urls.isLoginPage(web.url)) return@Runnable
            showLoginBusy(false)
            loginPassword?.text?.clear()
            loginSlot.findViewById<TextView>(R.id.login_error)?.let {
                it.text = getString(R.string.login_refused)
                it.visibility = View.VISIBLE
            }
            loginPassword?.requestFocus()
        }

    private fun showLoginBusy(busy: Boolean) {
        panelPrimary.isEnabled = !busy
        panelPrimary.text = getString(if (busy) R.string.login_busy else R.string.login_submit)
        loginEmail?.isEnabled = !busy
        loginPassword?.isEnabled = !busy
        if (busy) loginSlot.findViewById<View>(R.id.login_error)?.visibility = View.GONE
    }

    private fun closeLocalLogin() {
        main.removeCallbacks(loginOutcome)
        panelPrimary.isEnabled = true
        removeLoginForm()
        setupBack = null
        hidePanel()
    }

    private fun removeLoginForm() {
        loginEmail?.text?.clear()
        loginPassword?.text?.clear()
        loginEmail = null
        loginPassword = null
        loginSlot.removeAllViews()
    }

    /** The native form at once on the login page of the Gladys at home in HTTP. */
    private fun offerLocalLogin(url: String) {
        if (!Urls.isAuthPage(url)) {
            loginDismissed = false
            // Logged in: the page of Gladys replaces the form.
            if (loginEmail != null) closeLocalLogin()
        }
        val http = config?.localOrigin?.startsWith("http:") == true
        if (current != Target.LOCAL || !http || !Urls.isLoginPage(url) || loginDismissed) return
        if (panel.visibility == View.VISIBLE || loginEmail != null) return
        askLocalLogin()
    }

    private fun revealPage() {
        pageShown = true
        hideChip()
        if (readyPending && current == Target.LOCAL) {
            readyPending = false
            showChip(getString(R.string.status_ready), spinner = false)
            main.postDelayed(hideReady, Timing.READY_MESSAGE_MS)
        }
        placeholder.visibility = View.GONE
        if (snapshot.visibility == View.VISIBLE) {
            snapshot
                .animate()
                .alpha(0f)
                .setDuration(FADE_MS)
                .withEndAction {
                    snapshot.visibility = View.GONE
                    snapshot.setImageDrawable(null)
                    snapshot.alpha = 1f
                }
        }
    }

    // ---------------------------------------------------------------- last page snapshot

    /** Runs [task] on the IO thread, unless the activity is already destroyed. */
    private fun runIo(task: () -> Unit) {
        if (io.isShutdown) return
        try {
            io.execute(task)
        } catch (_: RejectedExecutionException) {
            // shut down between the check and the call: the task is not needed any more
        }
    }

    private fun showSnapshot() {
        val file = store.snapshotFile
        runIo {
            val bitmap = if (file.exists()) BitmapFactory.decodeFile(file.path) else null
            if (bitmap != null) {
                main.post {
                    if (!pageShown) {
                        snapshot.setImageBitmap(bitmap)
                        snapshot.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun showSnapshotIfAny() {
        if (snapshot.visibility != View.VISIBLE) showSnapshot()
    }

    /** Copies what the WebView shows, at half size, with the GPU: no redraw of the page. */
    private fun captureSnapshot() {
        val width = web.width / 2
        val height = web.height / 2
        if (width <= 0 || height <= 0) return
        val location = IntArray(2)
        web.getLocationInWindow(location)
        val area = Rect(location[0], location[1], location[0] + web.width, location[1] + web.height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val file = store.snapshotFile
        try {
            PixelCopy.request(window, area, bitmap, { result ->
                if (result != PixelCopy.SUCCESS) return@request
                runIo {
                    try {
                        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
                    } catch (_: IOException) {
                        file.delete()
                    }
                }
            }, main)
        } catch (_: IllegalArgumentException) {
            // the window has no surface any more: keep the previous snapshot
        }
    }

    // ---------------------------------------------------------------- views

    private fun bindViews() {
        web = findViewById(R.id.web)
        snapshot = findViewById(R.id.snapshot)
        panel = findViewById(R.id.panel)
        panelTitle = findViewById(R.id.panel_title)
        panelText = findViewById(R.id.panel_text)
        panelHint = findViewById(R.id.panel_hint)
        panelInput = findViewById(R.id.panel_input)
        panelPrimary = findViewById(R.id.panel_primary)
        panelSecondary = findViewById(R.id.panel_secondary)
        panelBack = findViewById(R.id.panel_back)
        panelStep = findViewById(R.id.panel_step)
        panelInputLabel = findViewById(R.id.panel_input_label)
        placeholder = findViewById(R.id.placeholder)
        accountBanner = findViewById(R.id.account_banner)
        accountTitle = findViewById(R.id.account_title)
        accountText = findViewById(R.id.account_text)
        accountAction = findViewById(R.id.account_action)
        loginSlot = findViewById(R.id.login_slot)
        chip = findViewById(R.id.chip)
        chipSpinner = findViewById(R.id.chip_spinner)
        chipText = findViewById(R.id.chip_text)
    }

    /**
     * Shows a full screen panel: a filled [primary] button, an optional tonal [secondary]
     * one and an optional text [back] one, the Material 3 order of emphasis.
     */
    private fun showPanel(
        title: String,
        text: String?,
        hint: String?,
        primary: Pair<String, () -> Unit>,
        secondary: Pair<String, () -> Unit>? = null,
        back: Pair<String, () -> Unit>? = null,
        step: Int? = null,
    ) {
        panelStep.setTextOrHide(step?.let { getString(R.string.setup_step, it, SETUP_STEPS) })
        panelTitle.text = title
        panelText.setTextOrHide(text)
        panelHint.setTextOrHide(hint)
        panelInputLabel.visibility = View.GONE
        panelInput.visibility = View.GONE
        removeLoginForm()
        panelInput.error = null
        panelPrimary.bind(primary)
        panelSecondary.bind(secondary)
        panelBack.bind(back)
        panel.visibility = View.VISIBLE
        panel.scrollTo(0, 0)
    }

    private fun Button.bind(action: Pair<String, () -> Unit>?) {
        if (action == null) {
            visibility = View.GONE
            return
        }
        visibility = View.VISIBLE
        text = action.first
        setOnClickListener { action.second() }
    }

    private fun hidePanel() {
        panel.visibility = View.GONE
        hideKeyboard()
    }

    private fun TextView.setTextOrHide(value: String?) {
        text = value
        visibility = if (value.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun showChip(text: String, spinner: Boolean) {
        main.removeCallbacks(hideReady)
        chipText.text = text
        chipSpinner.visibility = if (spinner) View.VISIBLE else View.GONE
        chip.visibility = View.VISIBLE
    }

    private fun hideChip() {
        chip.visibility = View.GONE
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(panel.windowToken, 0)
    }

    /** Edge to edge on every version, the content kept out of the system bars and keyboard. */
    private fun drawBehindSystemBars() {
        val root = findViewById<View>(R.id.root)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            drawBehindSystemBarsR()
            // Dark icons on the light theme: the theme attribute alone is not always applied.
            val light = resources.getBoolean(R.bool.light_bars)
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars =
                    insets.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
                    )
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                WindowInsets.CONSUMED
            }
        } else {
            drawBehindSystemBarsQ(root)
        }
    }

    // Android 11 to 14: Android 15 draws edge to edge by itself and deprecates this call.
    @Suppress("DEPRECATION")
    private fun drawBehindSystemBarsR() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.setDecorFitsSystemWindows(false)
        }
    }

    // Android 10 only: the API that replaced these flags arrived with Android 11.
    @Suppress("DEPRECATION")
    private fun drawBehindSystemBarsQ(root: View) {
        root.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        root.setOnApplyWindowInsetsListener { view, insets ->
            view.setPadding(
                insets.systemWindowInsetLeft,
                insets.systemWindowInsetTop,
                insets.systemWindowInsetRight,
                insets.systemWindowInsetBottom,
            )
            insets.consumeSystemWindowInsets()
        }
    }

    // ---------------------------------------------------------------- back and links

    private fun listenToBack() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { goBack() }
        }
    }

    // Only called up to Android 12: from Android 13 the OnBackInvokedCallback above takes
    // every back, gestures included (predictive back), without AndroidX.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Android 12 and older; Android 13+ uses the OnBackInvokedCallback")
    override fun onBackPressed() {
        goBack()
    }

    private fun goBack() {
        val back = setupBack
        when {
            back != null && panel.visibility == View.VISIBLE -> back()
            panel.visibility != View.VISIBLE && canGoBackInGladys() -> web.goBack()
            // Keep the activity and its WebView alive: the next opening is immediate.
            else -> moveTaskToBack(true)
        }
    }

    /**
     * Back stays in Gladys only towards a real page of it: never from or to a login page,
     * nor to "/", which only redirects (back from the login page to "/" showed an empty
     * dashboard without a session).
     */
    private fun canGoBackInGladys(): Boolean {
        if (!web.canGoBack() || Urls.isEntryPage(web.url)) return false
        val history = web.copyBackForwardList()
        val previous = history.getItemAtIndex(history.currentIndex - 1) ?: return false
        return !Urls.isEntryPage(previous.url)
    }

    private fun openPlusOffer() = openExternally(Uri.parse(getString(R.string.url_plus_offer)))

    private fun openExternally(uri: Uri) {
        if (uri.scheme?.lowercase() !in EXTERNAL_SCHEMES) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_app_for_link, Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        // Kept across the relaunch that follows a renderer crash (same process).
        var lastRenderCrashAt = 0L
        var renderCrashLoop = false
        var recoveringFromCrash = false

        const val REQUEST_FILE = 1
        const val SETUP_STEPS = 2
        const val ICON_ACTIVE_ALPHA = 0.6f
        const val SERVER_ERROR = 500
        const val FADE_MS = 150L
        const val JPEG_QUALITY = 80
        val EXTERNAL_SCHEMES = setOf("http", "https", "mailto", "tel")
    }
}
