package app.xleadfinder

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceResponse
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * One screen: a status panel on top and X itself below.
 *
 * Flow when you open the app: check you're signed in to X, search, check
 * locations, then for each lead draft a reply, open X's reply box with the
 * draft in it and wait for YOU to tap Reply. The app never taps Reply, Like,
 * Follow or Message itself.
 */
class MainActivity : Activity() {

    private enum class Result { SENT, SKIP, STOP, TIMEOUT }

    private class StopException : Exception()
    private class SkipException : Exception()

    private lateinit var store: Store
    private lateinit var web: WebView
    private lateinit var statusView: TextView
    private lateinit var leadView: TextView
    private lateinit var bannerView: TextView
    private lateinit var startButton: Button
    private lateinit var skipButton: Button
    private lateinit var stopButton: Button

    private val ui = Handler(Looper.getMainLooper())

    @Volatile private var running = false
    @Volatile private var stopRequested = false
    @Volatile private var skipRequested = false
    /** True while a lead is on screen, so Skip moves on at any moment. */
    @Volatile private var skipActive = false
    private val drafting = java.util.concurrent.Executors.newSingleThreadExecutor()
    /** When the page last asked X to create a post (you tapped Reply). */
    @Volatile private var postRequestAt = 0L
    private var autoStarted = false
    private var signInShownAt = 0L
    private var loginProblemShown = false

    // ------------------------------------------------------------------ setup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        buildLayout()
        setUpWebView()
        refreshIdleStatus("Opening X...")
        web.loadUrl(XPage.HOME)
        ui.postDelayed(signInWatch, 3_000)
    }

    override fun onResume() {
        super.onResume()
        if (!running) refreshIdleStatus(null)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()  // keep you signed in
    }

    override fun onDestroy() {
        stopRequested = true
        drafting.shutdownNow()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildLayout() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            fitsSystemWindows = true
        }

        statusView = TextView(this).apply {
            setPadding(dp(12), dp(8), dp(12), dp(4))
            textSize = 14f
            setTextColor(Color.parseColor("#0F1419"))
            setTypeface(typeface, Typeface.BOLD)
        }

        leadView = TextView(this).apply {
            setPadding(dp(12), 0, dp(12), dp(4))
            textSize = 13f
            setTextColor(Color.parseColor("#536471"))
            maxLines = 6
            movementMethod = ScrollingMovementMethod()
            visibility = View.GONE
        }

        bannerView = TextView(this).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1D9BF0"))
            setTypeface(typeface, Typeface.BOLD)
            visibility = View.GONE
        }

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), 0, dp(8), dp(4))
        }
        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        startButton = button("Start") { startRun() }
        skipButton = button("Skip") {
            skipRequested = true
            statusView.text = "Skipping..."
        }
        stopButton = button("Stop") { requestStop() }
        val settingsButton = button("Settings") {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        buttons.addView(startButton)
        buttons.addView(skipButton)
        buttons.addView(stopButton)
        buttons.addView(settingsButton)

        web = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        root.addView(statusView)
        root.addView(leadView)
        root.addView(bannerView)
        root.addView(buttons)
        root.addView(web)
        setContentView(root)
        setButtons()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setUpWebView() {
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(web, true)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(false)
            // Look like the phone's normal Chrome rather than an embedded browser.
            userAgentString = userAgentString
                .replace("; wv", "")
                .replace(Regex("""Version/\d+(\.\d+)* """), "")
        }

        // X posts a reply through its CreateTweet API. Watching for that request
        // tells the app you tapped Reply. It only watches; it never sends one.
        try {
            ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                    notePostRequest(request)
                    return null
                }
            })
        } catch (_: Exception) {
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                notePostRequest(request)
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val host = request.url.host?.lowercase() ?: return false
                val xHost = host == "x.com" || host.endsWith(".x.com") ||
                    host == "twitter.com" || host.endsWith(".twitter.com")
                if (xHost) return false
                if (host.endsWith("accounts.google.com") || host.endsWith("appleid.apple.com")) {
                    showProblem(
                        "Google and Apple sign-in don't work inside apps. " +
                            "Sign in to X with your username or email and your X password instead.",
                    )
                    return true
                }
                // Links to other sites stay closed so the app stays on X.
                return true
            }
        }
        web.webChromeClient = WebChromeClient()
    }

    private fun notePostRequest(request: WebResourceRequest) {
        val path = request.url.path ?: return
        if (request.method.equals("POST", ignoreCase = true) &&
            (path.endsWith("/CreateTweet") || path.endsWith("/CreateNoteTweet"))
        ) {
            postRequestAt = System.currentTimeMillis()
        }
    }

    // ------------------------------------------------------------------ status helpers

    private fun onUi(block: () -> Unit) = ui.post(block)

    private fun setStatus(text: String) = onUi { statusView.text = text }

    private fun counterLine() = "Sent today: ${store.sentToday()} of ${store.dailyCap}"

    private fun refreshIdleStatus(prefix: String?) {
        statusView.text = listOfNotNull(prefix, counterLine()).joinToString("\n")
    }

    private fun showLead(lead: Lead?, draft: String?) = onUi {
        if (lead == null) {
            leadView.visibility = View.GONE
            return@onUi
        }
        leadView.visibility = View.VISIBLE
        leadView.text = buildString {
            append("@").append(lead.handle)
            if (lead.location.isNotBlank()) append(" (").append(lead.location).append(")")
            append(", ").append(lead.ageMin).append(" min ago, ").append(lead.replies).append(" replies\n")
            append(lead.text)
            if (!draft.isNullOrBlank()) append("\n\nDraft: ").append(draft)
        }
        leadView.scrollTo(0, 0)
    }

    private fun showBanner(text: String?) = onUi {
        if (text == null) {
            bannerView.visibility = View.GONE
        } else {
            bannerView.text = text
            bannerView.setBackgroundColor(Color.parseColor("#1D9BF0"))
            bannerView.visibility = View.VISIBLE
        }
    }

    private fun showProblem(text: String) = onUi {
        bannerView.text = text
        bannerView.setBackgroundColor(Color.parseColor("#D0342C"))
        bannerView.visibility = View.VISIBLE
    }

    private fun setButtons() = onUi {
        startButton.isEnabled = !running
        skipButton.isEnabled = running
        stopButton.isEnabled = running
        if (running) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    @Suppress("DEPRECATION")
    private fun alert() {
        try {
            val vibrator = getSystemService(Vibrator::class.java)
            vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 250, 150, 250), -1))
        } catch (_: Exception) {
        }
        try {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
            ui.postDelayed({ tone.release() }, 600)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ sign-in

    private fun isSignedIn(): Boolean {
        val c = CookieManager.getInstance().getCookie("https://x.com") ?: return false
        return c.contains("auth_token=") || c.contains("twid=")
    }

    /** Watches for sign-in while the app is idle, and starts the run once you're in. */
    private val signInWatch = object : Runnable {
        override fun run() {
            if (running || isFinishing) return
            if (isSignedIn()) {
                showBanner(null)
                if (store.autoStart && !autoStarted) {
                    autoStarted = true
                    startRun()
                } else {
                    refreshIdleStatus("Signed in to X. Tap Start.")
                }
                return
            }
            // Open X's sign-in page once, then leave it alone while you sign in.
            // (Reloading it here would wipe what you're typing.)
            if (signInShownAt == 0L) {
                web.loadUrl(XPage.LOGIN)
                signInShownAt = System.currentTimeMillis()
                refreshIdleStatus("Sign in to X below. The app starts by itself once you're in.")
            }
            web.evaluateJavascript(XPage.BODY_TEXT) { raw ->
                val body = decode(raw).lowercase()
                val problem = XPage.LOGIN_PROBLEMS.firstOrNull { body.contains(it) }
                if (problem != null && !loginProblemShown) {
                    loginProblemShown = true
                    showProblem(
                        "X refused the sign-in inside this app (it said \"$problem\"). " +
                            "Wait a few minutes and try again with your username and password. " +
                            "If X keeps refusing, this app can't work, because it needs X open inside it.",
                    )
                }
            }
            if (signInShownAt > 0 && System.currentTimeMillis() - signInShownAt > 15 * 60_000L &&
                !loginProblemShown
            ) {
                loginProblemShown = true
                showProblem(
                    "Still not signed in after 15 minutes. If X won't let you sign in here, " +
                        "the app can't work. Tell Claude what X showed you.",
                )
            }
            ui.postDelayed(this, 3_000)
        }
    }

    // ------------------------------------------------------------------ run control

    private fun startRun() {
        if (running) return
        if (!isSignedIn()) {
            val url = web.url ?: ""
            if (!url.contains("/login") && !url.contains("/flow/")) web.loadUrl(XPage.LOGIN)
            signInShownAt = System.currentTimeMillis()
            refreshIdleStatus("Sign in to X below first.")
            ui.removeCallbacks(signInWatch)
            ui.postDelayed(signInWatch, 3_000)
            return
        }
        running = true
        stopRequested = false
        skipRequested = false
        setButtons()
        showBanner(null)
        Thread({ runSession() }, "lead-run").start()
    }

    private fun requestStop() {
        stopRequested = true
        setStatus("Stopping...")
    }

    private fun checkStop() {
        if (stopRequested) throw StopException()
    }

    private fun checkSkip() {
        if (skipActive && skipRequested) {
            skipRequested = false
            throw SkipException()
        }
    }

    /** Sleeps in small steps so Stop and Skip work right away. */
    private fun pause(ms: Long) {
        var left = ms
        while (left > 0) {
            checkStop()
            checkSkip()
            val step = minOf(250L, left)
            Thread.sleep(step)
            left -= step
        }
    }

    private fun pauseRandom(fromSec: Double, toSec: Double) =
        pause((Random.nextDouble(fromSec, toSec) * 1000).toLong())

    // ------------------------------------------------------------------ WebView bridge (worker thread only)

    private fun js(code: String, timeoutMs: Long = 6_000): String? {
        val latch = CountDownLatch(1)
        var out: String? = null
        onUi {
            web.evaluateJavascript(code) { result ->
                out = result
                latch.countDown()
            }
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return out
    }

    /** evaluateJavascript hands back a JSON value; our scripts return strings. */
    private fun decode(raw: String?): String {
        if (raw == null || raw == "null") return ""
        return try {
            JSONTokener(raw).nextValue() as? String ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun jsText(code: String) = decode(js(code))

    private fun load(url: String) {
        onUi { web.loadUrl(url) }
        pause(1_500)
    }

    // ------------------------------------------------------------------ the run

    private fun runSession() {
        var endMessage = "Done for now."
        try {
            if (store.capLeft() <= 0) {
                endMessage = "Daily cap of ${store.dailyCap} replies reached. Come back tomorrow."
                return
            }
            // Your own replies, so posts you already answered (here or anywhere) are skipped.
            val handle = findMyHandle()
            if (handle.isNotEmpty()) markMyRecentReplies(handle)

            val markers = store.excludePostMarkers
            val places = store.excludeLocations
            var leads = store.pendingLeads().filter { lead ->
                val skip = Config.locationExcluded(lead.location, places) || !Config.keep(lead, markers)
                if (skip) store.markHandled(lead)
                !skip
            }
            if (leads.isEmpty()) {
                leads = search(store.capLeft())
                store.saveLeads(leads)
            } else {
                setStatus("Picking up today's ${leads.size} leads.")
            }
            if (leads.isEmpty()) {
                endMessage = "No leads this time. Try again later, or widen the searches in Settings."
                return
            }
            endMessage = review(leads)
        } catch (_: StopException) {
            endMessage = "Stopped."
        } catch (e: DraftException) {
            endMessage = "Stopped: ${e.message}"
            showProblem(e.message ?: "Drafting failed.")
        } catch (e: Exception) {
            endMessage = "Stopped after an error: ${e.message}"
        } finally {
            running = false
            showLead(null, null)
            onUi { if (bannerView.text.startsWith("Draft") || bannerView.text.startsWith("Couldn't fill")) bannerView.visibility = View.GONE }
            setButtons()
            onUi { refreshIdleStatus(endMessage) }
        }
    }

    // ------------------------------------------------------------------ search

    private fun search(capLeft: Int): List<Lead> {
        val found = LinkedHashMap<String, Lead>()
        val queries = store.queries
        val markers = store.excludePostMarkers
        val places = store.excludeLocations
        for ((qi, query) in queries.withIndex()) {
            checkStop()
            setStatus("Searching ${qi + 1} of ${queries.size}... (${found.size} leads so far)")
            load(XPage.searchUrl(query))
            waitForSearch()
            for (scroll in 0 until Config.SCROLLS_PER_QUERY) {
                checkStop()
                var tooOld = false
                for (lead in readPosts()) {
                    if (lead.id.isEmpty() || lead.id in found || store.isHandled(lead.id)) continue
                    if (lead.ageMin > Config.MAX_AGE_MINUTES) {
                        tooOld = true  // "Latest" is newest first, so the rest are older
                        continue
                    }
                    if (Config.keep(lead, markers)) {
                        lead.query = query
                        found[lead.id] = lead
                    }
                }
                if (tooOld) break
                js(XPage.SCROLL)
                pauseRandom(2.5, 4.5)
            }
            setStatus("Searched ${qi + 1} of ${queries.size}. ${found.size} leads so far.")
            if (qi < queries.size - 1) pauseRandom(5.0, 10.0)
        }

        val sorted = found.values.sortedWith(compareBy<Lead>({ it.replies }, { it.ageMin }))
        if (!Config.CHECK_PROFILE_LOCATION) return sorted

        // Check locations only until there are enough leads for today.
        val wanted = capLeft + 5
        val kept = mutableListOf<Lead>()
        val cache = HashMap<String, String>()
        for (lead in sorted) {
            if (kept.size >= wanted) break
            checkStop()
            setStatus("Checking locations... ${kept.size} good leads so far")
            lead.location = cache.getOrPut(lead.handle.lowercase()) { profileLocation(lead.handle) }
            if (Config.locationExcluded(lead.location, places)) {
                store.markHandled(lead)  // don't check this one again
                continue
            }
            kept.add(lead)
        }
        return kept
    }

    private fun waitForSearch() {
        val deadline = System.currentTimeMillis() + 12_000
        while (System.currentTimeMillis() < deadline) {
            if (jsText(XPage.SEARCH_STATE) != "loading") break
            pause(700)
        }
        pauseRandom(1.5, 3.0)
    }

    private fun readPosts(): List<Lead> {
        val raw = jsText(XPage.READ_POSTS)
        if (raw.isBlank()) return emptyList()
        val arr = try { JSONArray(raw) } catch (_: Exception) { return emptyList() }
        val now = Instant.now()
        val out = mutableListOf<Lead>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url")
            val posted = try { Instant.parse(o.optString("dt")) } catch (_: Exception) { continue }
            out.add(
                Lead(
                    url = url,
                    id = Lead.idFromUrl(url),
                    handle = Lead.handleFromUrl(url),
                    name = o.optString("name"),
                    postedUtc = posted.toString(),
                    ageMin = Duration.between(posted, now).toMinutes(),
                    replies = Config.parseCount(o.optString("replies")),
                    reposts = Config.parseCount(o.optString("reposts")),
                    likes = Config.parseCount(o.optString("likes")),
                    text = o.optString("text").replace("\n", " "),
                ),
            )
        }
        return out
    }

    /** The location the author typed on their X profile ('' if none). */
    private fun profileLocation(handle: String): String {
        if (handle.isBlank()) return ""
        load(XPage.profileUrl(handle))
        val deadline = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < deadline) {
            val raw = jsText(XPage.PROFILE)
            val o = try { JSONObject(raw) } catch (_: Exception) { null }
            if (o != null && o.optBoolean("ready")) {
                pause(800)  // the location line can render a moment later
                val again = try { JSONObject(jsText(XPage.PROFILE)) } catch (_: Exception) { o }
                pauseRandom(1.0, 2.5)
                return again.optString("loc")
            }
            pause(700)
        }
        return ""
    }

    // ------------------------------------------------------------------ review

    private fun review(leads: List<Lead>): String {
        val drafter = Drafter(store) { setStatus(it) }
        var sent = 0
        var skipped = 0
        skipRequested = false
        skipActive = true
        try {
            for ((i, lead) in leads.withIndex()) {
                checkStop()
                if (store.capLeft() <= 0) {
                    return "Daily cap of ${store.dailyCap} reached. $sent sent this round. Come back tomorrow."
                }
                val label = "Lead ${i + 1} of ${leads.size}"

                val result = try {
                    handleLead(lead, label, drafter)
                } catch (_: SkipException) {
                    Result.SKIP
                }
                showBanner(null)
                when (result) {
                    Result.SENT -> {
                        store.recordSent(lead)
                        sent++
                    }
                    Result.SKIP -> {
                        clearReplyBox()
                        store.markHandled(lead)
                        skipped++
                    }
                    Result.STOP -> {
                        clearReplyBox()
                        return "Stopped. $sent sent, $skipped skipped. ${counterLine()}"
                    }
                    Result.TIMEOUT -> clearReplyBox()  // not counted; it comes back next time
                }

                if (i < leads.size - 1 && store.capLeft() > 0) {
                    try {
                        if (result == Result.SENT) {
                            // Pause between replies so the account doesn't post in bursts.
                            // Skip ends the wait early.
                            val waitSec = Random.nextInt(20, 46)
                            for (sec in waitSec downTo 1) {
                                showBanner("Sent. Next lead in ${sec}s (Skip to go now)")
                                setStatus("Reply sent. ${counterLine()}")
                                pause(1_000)
                            }
                        } else {
                            setStatus("Skipped. ${counterLine()}")
                            pause(1_000)
                        }
                    } catch (_: SkipException) {
                    }
                    showBanner(null)
                }
            }
        } finally {
            skipActive = false
            skipRequested = false
        }
        return "All done: $sent sent, $skipped skipped."
    }

    /** One lead: check you haven't replied, draft, fill the box, wait for your tap. */
    private fun handleLead(lead: Lead, label: String, drafter: Drafter): Result {
        val me = store.myHandle
        if (me.isNotEmpty()) {
            setStatus("$label: checking you haven't replied already...")
            showLead(lead, null)
            if (alreadyReplied(lead, me)) {
                setStatus("$label: you already replied to @${lead.handle}, skipping.")
                pause(1_500)
                return Result.SKIP
            }
        }
        if (lead.reply.isBlank()) {
            setStatus("$label: drafting a reply with ${store.provider} (${store.model(store.provider)})...")
            showLead(lead, null)
            lead.reply = draftInterruptibly(drafter, lead.text)
            store.updateLead(lead)
        }
        if (lead.reply.isBlank()) return Result.SKIP
        return assist(lead, label)
    }

    /** Drafts on a helper thread so Skip and Stop still work while waiting for the AI. */
    private fun draftInterruptibly(drafter: Drafter, text: String): String {
        val future = drafting.submit<String> { drafter.draft(text) }
        while (!future.isDone) pause(200)
        try {
            return future.get()
        } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        }
    }

    /** Empties X's reply box, so no leftover text is kept as a draft by X. */
    private fun clearReplyBox() {
        try {
            js(XPage.CLEAR_BOX)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ your own replies

    /** Your X username: from Settings, or read from X once and saved. */
    private fun findMyHandle(): String {
        store.myHandle.takeIf { it.isNotEmpty() }?.let { return it }
        setStatus("Finding your X username...")
        for (url in listOf(XPage.HOME, XPage.SCREEN_NAME_SETTINGS)) {
            load(url)
            val deadline = System.currentTimeMillis() + 8_000
            while (System.currentTimeMillis() < deadline) {
                val h = jsText(XPage.MY_HANDLE).trim()
                if (Regex("""^\w{1,15}$""").matches(h) && h.lowercase() !in setOf("home", "i", "settings")) {
                    store.myHandle = h
                    return h
                }
                pause(700)
            }
        }
        return ""  // the per-post check is skipped; set it in Settings
    }

    /** Marks every post on your Replies tab as handled, covering replies made outside the app. */
    private fun markMyRecentReplies(handle: String) {
        setStatus("Checking posts you already replied to...")
        load(XPage.withRepliesUrl(handle))
        waitForSearch()
        val ids = HashSet<String>()
        for (i in 0 until 6) {
            checkStop()
            val raw = jsText(XPage.POST_IDS)
            try {
                val arr = JSONArray(raw)
                for (j in 0 until arr.length()) ids.add(arr.getString(j))
            } catch (_: Exception) {
            }
            js(XPage.SCROLL)
            pauseRandom(2.0, 3.5)
        }
        store.markHandledIds(ids)
    }

    /** Opens the post and looks for a reply from you under it. */
    private fun alreadyReplied(lead: Lead, handle: String): Boolean {
        load(lead.url)
        val deadline = System.currentTimeMillis() + 9_000
        while (System.currentTimeMillis() < deadline) {
            val o = try { JSONObject(jsText(XPage.myReplyOnPost(lead.id, handle))) } catch (_: Exception) { null }
            if (o != null && o.optBoolean("mine")) return true
            if (o != null && o.optInt("count") > 0) {
                // Replies load a moment after the post; look once more after a scroll.
                pause(1_500)
                js(XPage.SCROLL)
                pause(2_000)
                val again = try { JSONObject(jsText(XPage.myReplyOnPost(lead.id, handle))) } catch (_: Exception) { null }
                return again?.optBoolean("mine") == true
            }
            pause(700)
        }
        return false
    }

    /** Opens X's reply box with the draft in it and waits for you to tap Reply. */
    private fun assist(lead: Lead, label: String): Result {
        postRequestAt = 0L
        setStatus("$label. ${counterLine()}")
        showLead(lead, lead.reply)

        load(XPage.replyIntentUrl(lead.id, lead.reply))
        val filled = waitForBox(12_000) && putDraftInCleanBox(lead.reply)

        val onPostPage: Boolean
        if (filled) {
            onPostPage = false
            showBanner("Draft ready, tap Reply")
        } else {
            onPostPage = true
            copyToClipboard(lead.reply)
            load(lead.url)
            showBanner("Couldn't fill the reply box. The draft is copied: tap reply under the post, paste it, then tap Reply.")
        }
        alert()
        return waitForSend(lead, onPostPage)
    }

    private fun norm(t: String) = t.replace(Regex("""\s+"""), " ").trim()

    /**
     * Makes sure the box holds exactly the draft: if X left older text in it,
     * the box is emptied and the draft typed in again. Never presses Reply.
     */
    private fun putDraftInCleanBox(draft: String): Boolean {
        pause(800)  // let X finish filling the box from the link
        for (attempt in 0 until 3) {
            val current = composerState()?.optString("text") ?: ""
            if (norm(current) == norm(draft)) return true
            js(XPage.setBoxText(draft))
            pause(700)
        }
        return norm(composerState()?.optString("text") ?: "") == norm(draft)
    }

    private fun waitForBox(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (composerState()?.optBoolean("box") == true) return true
            pause(600)
        }
        return false
    }

    private fun composerState(): JSONObject? =
        try { JSONObject(jsText(XPage.COMPOSER_STATE)) } catch (_: Exception) { null }

    private fun waitForSend(lead: Lead, onPostPage: Boolean): Result {
        val deadline = System.currentTimeMillis() + Config.SEND_TIMEOUT_MINUTES * 60_000L
        var lastText = if (onPostPage) "" else lead.reply
        var sawText = !onPostPage
        js(XPage.WATCH_SEND)
        while (System.currentTimeMillis() < deadline) {
            if (stopRequested) return Result.STOP
            if (skipRequested) {
                skipRequested = false
                return Result.SKIP
            }
            Thread.sleep(700)
            js(XPage.WATCH_SEND)  // re-arm after X changes page
            val s = composerState() ?: continue
            val url = s.optString("url")
            val box = s.optBoolean("box")
            val text = s.optString("text")
            val toast = s.optString("toast").lowercase()
            val sendStatus = s.optInt("sendStatus", 0)

            if (text.isNotBlank()) {
                lastText = text
                sawText = true
            }

            // 1. The page saw X accept the post.
            if (sendStatus in 200..299) return Result.SENT
            if (sendStatus >= 400) {
                js("window.__xlfSendStatus = 0; 'ok'")  // ready for another try
                postRequestAt = 0L
                showProblem("X didn't accept that reply (error $sendStatus). You can tap Reply again, or Skip.")
                continue
            }
            // 2. X's "Your post was sent" message.
            if (toast.contains("sent") || toast.contains("posted")) return Result.SENT
            // 3. You tapped Reply and X got the request, with no error after a few seconds.
            val since = System.currentTimeMillis() - postRequestAt
            if (postRequestAt > 0 && since > 3_500 &&
                !toast.contains("wrong") && !toast.contains("already said")
            ) {
                return Result.SENT
            }
            if (postRequestAt > 0) continue  // wait for the answer

            // 4. The composer closed without any of the above: look for your reply on the post.
            val leftComposer = !url.contains("/intent/") && !url.contains("/compose/")
            if (!onPostPage && sawText && leftComposer) {
                return if (replyIsOnPost(lead, lastText)) Result.SENT else notSent()
            }
            if (onPostPage && sawText && box && text.isBlank()) {
                pause(2_000)
                return if (replyIsOnPost(lead, lastText)) Result.SENT else notSent()
            }
        }
        return Result.TIMEOUT
    }

    private fun notSent(): Result {
        setStatus("That reply doesn't seem to have been posted, so it isn't counted. Moving on.")
        pause(2_500)
        return Result.SKIP
    }

    private fun replyIsOnPost(lead: Lead, text: String): Boolean {
        val snippet = text.replace(Regex("""\s+"""), " ").trim().take(40)
        if (snippet.length < 10) return false
        setStatus("Checking your reply went out...")
        load(lead.url)
        repeat(3) {
            pause(2_500)
            if (jsText(XPage.pageHasText(snippet)) == "yes") return true
        }
        return false
    }

    private fun copyToClipboard(text: String) = onUi {
        val cm = getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("Draft reply", text))
    }
}
