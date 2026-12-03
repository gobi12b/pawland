package com.turfraiders.game

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import kotlin.math.max

class MainActivity : Activity() {
    private val dp by lazy { resources.displayMetrics.density }
    private val prefs by lazy { getSharedPreferences("heartland", MODE_PRIVATE) }

    private var gameView: GameView? = null
    private var session: GameSession? = null

    private var host: LanHost? = null
    private var hostLobbyList: LinearLayout? = null
    private var hostBots = 3
    private var hostLevel = 0

    private var client: LanClient? = null
    private var clientLobbyList: LinearLayout? = null
    private var discovery: LanDiscovery? = null
    private var lastLobby = Triple(emptyList<LobbyEntry>(), 0, 0)

    /** What to do once the local-network permission is granted. */
    private var afterNetPermission: (() -> Unit)? = null
    /** A pawland://join link that arrived before we could act on it. */
    private var pendingJoin: Pair<String, Int>? = null

    private var screen = "menu"

    /** Your name (asked on first launch, editable in ⚙ / Friends); never blank, never "You". */
    private val playerName: String get() = prefs.getString("name", null)?.takeIf { it.isNotBlank() && it != "You" } ?: defaultName()

    /** A cute default like "Bunny42", picked once and remembered. */
    private fun defaultName(): String {
        prefs.getString("defaultName", null)?.let { return it }
        val n = Characters.names[playerChar.coerceIn(0, Characters.names.size - 1)] + (10 + java.util.Random().nextInt(90))
        prefs.edit().putString("defaultName", n).apply()
        return n
    }

    /** Saves a typed name; a blank box keeps the current one. */
    private fun saveName(typed: String) {
        val t = typed.trim()
        if (t.isNotEmpty() && t != "You") prefs.edit().putString("name", t).apply()
    }
    private val playerChar: Int get() = prefs.getInt("char", 0).coerceIn(0, Characters.emoji.size - 1)
    private val unlocked: Int get() = prefs.getInt("unlocked", 0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Audio.musicOn = prefs.getBoolean("music", true)
        Audio.sfxOn = prefs.getBoolean("sfx", true)
        Difficulty.current = Difficulty.of(prefs.getString("difficulty", null))
        Audio.init()
        if (prefs.getInt("roster", 1) < 2) {
            // the roster shrank from 14 to 8 pets: keep everyone on their nearest pet
            prefs.edit().putInt("char", Characters.migrate(prefs.getInt("char", 0))).putInt("roster", 2).apply()
        }
        repairProgress()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }
        pendingJoin = joinTarget(intent)
        // First launch drops straight into the guided first area; the menu is one tap away after.
        Comfort.load(this)
        Bot.log = { android.util.Log.d("PawlandAI", it) }
        applyRefreshRate()
        // first launch: the photosensitivity warning comes first, then straight into the tutorial
        if (!prefs.getBoolean("pseWarningAck", false)) showPseWarning { firstScreen() } else firstScreen()
        hideSystemBars()
    }

    @Deprecated("Pre-API 33 back handling")
    override fun onBackPressed() = handleBack()

    private fun handleBack() {
        when (screen) {
            "menu" -> finish()
            // on-brand pause card instead of a system dialog; after the round, back goes to the menu
            "game" -> gameView?.let { if (it.session.engine.over) leaveGame() else it.togglePause() } ?: leaveGame()
            "levels", "howto", "pets" -> showMenu()
            "pse" -> { prefs.edit().putBoolean("pseWarningAck", true).apply(); firstScreen() }
            else -> { closeNetwork(); showMenu() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Updater.ACTION_STATUS) { Updater.onStatus(this, intent)?.let { toast(it) }; return }
        val target = joinTarget(intent) ?: return
        when (screen) {
            "pse" -> pendingJoin = target
            "game" -> toast("Finish this round first, then scan the party code again")
            else -> joinLink(target)
        }
    }

    /** Only private (LAN) addresses are accepted from a link, so a link can't point us at the internet. */
    private fun joinTarget(intent: Intent?): Pair<String, Int>? {
        if (intent?.action != Intent.ACTION_VIEW) return null
        val t = NetUtil.parseJoin(intent.dataString ?: return null) ?: return null
        return t.takeIf { NetUtil.isPrivate(it.first) }
    }

    private fun joinLink(target: Pair<String, Int>) {
        closeNetwork()
        session = null
        withLocalNetwork { connectTo(target.first, target.second) }
    }

    override fun onResume() {
        super.onResume()
        // back from Settings with the permission switched on
        if (screen == "netPermission" && LocalNet.granted(this)) runAfterNetPermission()
        hideSystemBars()
        Audio.resume()
        gameView?.resume()
    }

    override fun onPause() {
        super.onPause()
        Audio.pause()
        gameView?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        closeNetwork()
    }

    private fun hideSystemBars() {
        if (window.peekDecorView() == null) return
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
    }

    /**
     * Ask for the display's fastest mode at the current resolution ("Smooth 120 Hz", default on),
     * or 60 Hz to save battery. The game surface also asks via Surface.setFrameRate.
     */
    private fun applyRefreshRate() {
        val want = if (prefs.getBoolean("hz120", true)) 120f else 60f
        try {
            @Suppress("DEPRECATION") val d = windowManager.defaultDisplay
            val cur = d.mode
            val best = d.supportedModes
                .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight && it.refreshRate <= want + 1f }
                .maxByOrNull { it.refreshRate }
            val lp = window.attributes
            if (best != null) lp.preferredDisplayModeId = best.modeId
            lp.preferredRefreshRate = best?.refreshRate ?: want
            window.attributes = lp
        } catch (_: Exception) {}
    }

    private fun firstScreen() {
        val join = pendingJoin
        pendingJoin = null
        when {
            join != null -> joinLink(join)
            !prefs.getBoolean("nameAsked", false) -> askName { firstScreen() }
            !prefs.getBoolean("tutorialDone", false) && unlocked == 0 -> startLevel(0)
            else -> showMenu()
        }
    }

    /** First launch: what should we call you? (Friends see it in parties.) */
    private fun askName(then: () -> Unit) {
        screen = "name"
        page {
            label("🐾", 48f, topDp = 40)
            label("What's your name?", 28f, Look.CREAM, bold = true, topDp = 8)
            label("Friends will see it when you play together", 14f, Look.MINT)
            val box = input(playerName, playerName).apply { filters = arrayOf(InputFilter.LengthFilter(12)); selectAll() }
            button("Continue", Look.SUN) {
                saveName(box.text.toString())
                prefs.edit().putBoolean("nameAsked", true).apply()
                Audio.play(Sfx.CLICK)
                hideKeyboard(box)
                then()
            }
        }
    }

    private fun hideKeyboard(v: View) {
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
    }

    /** Static (no animation) photosensitivity warning; shown once, and from ⚙ → Health & safety. */
    private fun showPseWarning(then: () -> Unit) {
        screen = "pse"
        page {
            label("Photosensitivity warning", 26f, Look.CREAM, bold = true, topDp = 8)
            label(
                "A very small percentage of people may experience a seizure when exposed to certain visual images, " +
                    "including flashing lights or patterns that may appear in video games. Even people with no history of " +
                    "seizures or epilepsy may have an undiagnosed condition that can cause these \u201Cphotosensitive " +
                    "epileptic seizures\u201D while watching video games.\n\n" +
                    "If you or anyone in your family has an epileptic condition or has had seizures of any kind, consult " +
                    "your doctor before playing.\n\n" +
                    "Stop playing immediately and consult a doctor if you experience lightheadedness, altered vision, eye " +
                    "or face twitching, jerking or shaking of arms or legs, disorientation, confusion, or momentary loss " +
                    "of awareness.\n\n" +
                    "Play in a well-lit room, keep the screen at arm\u2019s length, and take a 10\u201315 minute break every hour. " +
                    "Pawland calms its motion automatically when Android's \u201cRemove animations\u201d setting is on, and you can " +
                    "come back to this screen any time from \u2699 Settings \u2192 Health & safety.",
                15f, Look.CREAM, topDp = 16,
            ).gravity = Gravity.START
            button("Turn on Reduce motion & flashes", Look.SKY) {
                prefs.edit().putBoolean("reduceMotion", true).putBoolean("pseWarningAck", true).apply()
                Comfort.reduce = true
                then()
            }
            button("Continue", Look.SUN) {
                prefs.edit().putBoolean("pseWarningAck", true).apply()
                then()
            }
        }
    }

    // ------------------------------------------------------------ UI helpers

    private fun page(build: LinearLayout.() -> Unit): ScrollView {
        gameView?.pause()
        gameView = null
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((22 * dp).toInt(), (52 * dp).toInt(), (22 * dp).toInt(), (40 * dp).toInt())
            clipChildren = false // let breathing/bobbing views grow past their slot
            clipToPadding = false
            build()
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            background = Look.Backdrop(dp)
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        setContentView(scroll)
        return scroll
    }

    /** Gentle endless "breathing" scale. */
    private fun View.breathe(to: Float, periodMs: Long) {
        ObjectAnimator.ofPropertyValuesHolder(this,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, to), PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, to)).apply {
            duration = periodMs / 2
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    private fun stars(id: Int) = prefs.getInt("stars_$id", 0)

    private fun starText(n: Int, unearned: Int = 0x55FFFFFF): CharSequence {
        val sb = SpannableStringBuilder()
        for (k in 0 until 3) {
            val st = sb.length
            sb.append("★")
            sb.setSpan(ForegroundColorSpan(if (k < n) Look.SUN else unearned), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun isLight(c: Int) = Look.isLight(c)

    /** Hard-shadow press: the slab sinks onto its shadow while held. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun View.pressable(onDown: (Boolean) -> Unit) {
        setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> onDown(true)
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> onDown(false)
            }
            false
        }
    }

    private fun LinearLayout.label(s: String, size: Float = 16f, color: Int = Look.CREAM, bold: Boolean = false, topDp: Int = 8): TextView {
        val tv = TextView(context).apply {
            text = s
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (topDp * dp).toInt() })
        return tv
    }

    private fun LinearLayout.button(s: String, color: Int, height: Int = 56, onClick: () -> Unit): Button {
        val b = Button(context).apply {
            text = s
            isAllCaps = false
            textSize = 18f
            setTextColor(if (Color.alpha(color) == 255 && isLight(color)) Look.DEEP else Look.CREAM)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            val slab = Look.Slab(color, 16 * dp, 5 * dp)
            background = slab
            setPadding(paddingLeft, 0, paddingRight, (5 * dp).toInt())
            pressable { slab.pressed = it }
            stateListAnimator = null
            setOnClickListener { Audio.play(Sfx.CLICK); onClick() }
        }
        addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (height * dp).toInt()).apply { topMargin = (12 * dp).toInt() })
        return b
    }

    private fun LinearLayout.input(hint: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText {
        val e = EditText(context).apply {
            this.hint = hint
            setText(value)
            inputType = type
            setSingleLine()
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Look.DEEP)
            setHintTextColor(0x880B4A42.toInt())
            background = GradientDrawable().apply { cornerRadius = 14 * dp; setColor(Look.CREAM); setStroke((2 * dp).toInt(), Look.DEEP) }
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
        }
        addView(e, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (8 * dp).toInt() })
        return e
    }

    private fun LinearLayout.stepper(title: String, get: () -> String, minus: () -> Unit, plus: () -> Unit) {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val value = TextView(context).apply {
            textSize = 17f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        fun refresh() { value.text = "$title: ${get()}" }
        fun small(s: String, act: () -> Unit) = Button(context).apply {
            text = s; textSize = 22f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = 24 * dp; setColor(0x33FFFFFF) }
            setOnClickListener { Audio.play(Sfx.CLICK); act(); refresh() }
        }
        val sz = (48 * dp).toInt()
        row.addView(small("−", minus), LinearLayout.LayoutParams(sz, sz))
        row.addView(value, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(small("+", plus), LinearLayout.LayoutParams(sz, sz))
        refresh()
        addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (12 * dp).toInt() })
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ------------------------------------------------------------ self-update (GitHub releases, betas included)

    private var updatePill: View? = null
    private var pendingRelease: Updater.Release? = null
    private var checkedThisRun = false

    /** Manual: always asks GitHub. Automatic (each visit to the main screen): at most every 15 minutes, quietly. */
    private fun checkUpdates(manual: Boolean) {
        val now = System.currentTimeMillis()
        // a fresh launch always looks once, so the main screen shows a pending update right away
        if (!manual && (pendingRelease != null || (checkedThisRun && now - prefs.getLong("updateCheckedAt", 0L) < UPDATE_EVERY_MS))) return
        checkedThisRun = true
        if (manual) toast("Checking for updates…")
        val current = Updater.currentVersion(this)
        Thread({
            val r = try {
                Updater.latestNewer(current)
            } catch (e: Exception) {
                if (manual) runOnUiThread { toast("Couldn't reach GitHub — check your internet") }
                return@Thread
            }
            prefs.edit().putLong("updateCheckedAt", now).apply()
            runOnUiThread {
                pendingRelease = r
                when {
                    r == null -> if (manual) toast("You're on the latest version (v$current) 🐾")
                    manual -> confirmUpdate(r)
                    else -> showUpdatePill(r)
                }
            }
        }, "update-check").start()
    }

    private fun showUpdatePill(r: Updater.Release) {
        updatePill?.apply {
            contentDescription = "Update available: ${r.tag}. Tap to update."
            visibility = View.VISIBLE
        }
    }

    private fun confirmUpdate(r: Updater.Release) {
        val kb = (r.size + 1023) / 1024
        AlertDialog.Builder(this)
            .setTitle("Update to ${r.tag}?")
            .setMessage("${r.name}\n\nDownload: $kb KB from GitHub. Your pets, stars and settings are kept.")
            .setPositiveButton("Update") { _, _ -> startUpdate(r) }
            .setNegativeButton("Later", null)
            .setOnDismissListener { hideSystemBars() }
            .show()
    }

    private fun startUpdate(r: Updater.Release) {
        if (!Updater.canInstall(this)) {
            toast("Allow Pawland to install updates, then tap Update again")
            Updater.openInstallPermission(this)
            return
        }
        val status = TextView(this).apply {
            textSize = 16f; setTextColor(Look.CREAM); gravity = Gravity.CENTER
            setPadding((24 * dp).toInt(), (24 * dp).toInt(), (24 * dp).toInt(), (24 * dp).toInt())
            background = GradientDrawable().apply { setColor(Look.TEAL); cornerRadius = 20 * dp }
            text = "Downloading ${r.tag}…"
        }
        val dlg = AlertDialog.Builder(this).setView(status).setCancelable(false).show()
        Thread({
            try {
                val apk = Updater.download(this, r) { p -> runOnUiThread { status.text = "Downloading ${r.tag}… $p%" } }
                runOnUiThread {
                    status.text = "Installing…"
                    try { Updater.install(this, apk) } catch (e: Exception) { toast("Couldn't start the installer: ${e.message}") }
                    dlg.dismiss()
                }
            } catch (e: Exception) {
                runOnUiThread { dlg.dismiss(); toast("Download failed: ${e.message}") }
            }
        }, "update-download").start()
    }

    // ------------------------------------------------------------ menu

    /** The lowest area you haven't cleared yet (areas clear strictly in order). */
    private val nextArea: Int get() = unlocked.coerceAtMost(Levels.all.size - 1)

    /**
     * Keeps clearing order consistent: an area with stars means every earlier one is
     * cleared, and every cleared area shows at least one star.
     */
    private fun repairProgress() {
        val ed = prefs.edit()
        var unl = unlocked
        for (lv in Levels.all) if (stars(lv.id) > 0) unl = max(unl, lv.id + 1)
        unl = unl.coerceAtMost(Levels.all.size)
        if (unl != unlocked) ed.putInt("unlocked", unl)
        for (id in 0 until unl.coerceAtMost(Levels.all.size)) if (stars(id) == 0) ed.putInt("stars_$id", 1)
        ed.apply()
    }

    /** Title row with a ✕ that closes the dialog. */
    private fun LinearLayout.dialogHeader(title: String, close: () -> Unit) {
        val row = FrameLayout(context)
        row.addView(TextView(context).apply {
            text = title; textSize = 22f; setTextColor(Look.CREAM); gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        row.addView(TextView(context).apply {
            text = "✕"; textSize = 20f; setTextColor(Look.CREAM); gravity = Gravity.CENTER
            contentDescription = "Close"
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x26FFFFFF) }
            setOnClickListener { Audio.play(Sfx.CLICK); close() }
        }, FrameLayout.LayoutParams((40 * dp).toInt(), (40 * dp).toInt(), Gravity.END or Gravity.CENTER_VERTICAL))
        addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun showMenu() = HomeMenu().show()

    /** Builds the home screen: top bar, your pet on its island, and the Play dock. */
    private inner class HomeMenu {
        var area = nextArea
        /** The area whose unlock is being shown (-1: none). */
        var revealing = -1
        lateinit var island: Home.Island
        lateinit var hero: PetView
        lateinit var bubble: Home.AreaBubble
        lateinit var trail: Home.Trail
        lateinit var petName: Home.Outlined
        lateinit var prevArrow: View
        lateinit var nextArrow: View

        fun show() {
            screen = "menu"
            session = null
            Audio.music(0)
            gameView?.pause()
            gameView = null

            val root = FrameLayout(this@MainActivity).apply { background = Home.Backdrop(); clipChildren = false }
            val column = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                setPadding(0, px(18), 0, 0)
            }
            root.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

            val face = topBar(column)
            val middle = FrameLayout(this@MainActivity).apply { clipChildren = false }
            column.addView(middle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            stage(middle, face)
            val bottom = FrameLayout(this@MainActivity).apply { clipChildren = false }
            column.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(210)))
            bottom(bottom)
            setContentView(root)

            // first visit after clearing an area: show the next one unlocking
            val seen = prefs.getInt("seenUnlocked", -1)
            if (seen != unlocked) prefs.edit().putInt("seenUnlocked", unlocked).apply()
            if (seen in 0 until unlocked && unlocked < Levels.all.size && !Comfort.reduce) revealUnlock(unlocked)
        }

        fun px(v: Int) = (v * dp).toInt()

        /** You, your stars, your name and settings; returns the little avatar pet. */
        fun topBar(column: LinearLayout): PetView {
            val total = Levels.all.sumOf { stars(it.id) }
            val top = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(px(12), 0, px(12), 0)
            }
            column.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(60)))
            val avatar = FrameLayout(this@MainActivity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    colors = intArrayOf(0xFF6FB6FF.toInt(), 0xFF2F6FE0.toInt())
                    setStroke(px(3), Color.WHITE)
                }
                contentDescription = "Your pet: ${Characters.names[playerChar]}. Tap to change."
                setOnClickListener { Audio.play(Sfx.CLICK); showPets() }
            }
            val face = PetView(this@MainActivity).apply { kind = playerChar; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            avatar.addView(face, FrameLayout.LayoutParams(px(50), px(50), Gravity.CENTER))
            top.addView(avatar, LinearLayout.LayoutParams(px(54), px(54)))
            fun pill(icon: String, value: String, desc: String, act: () -> Unit) = FrameLayout(this@MainActivity).apply {
                contentDescription = desc
                setOnClickListener { Audio.play(Sfx.CLICK); act() }
                addView(TextView(context).apply {
                    text = value; textSize = 17f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                    typeface = Home.chunky; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    background = GradientDrawable().apply { cornerRadius = 18 * dp; setColor(Home.NAVY) }
                    setPadding(px(30), 0, px(10), 0)
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(34), Gravity.CENTER_VERTICAL).apply { marginStart = px(16) })
                addView(TextView(context).apply {
                    text = icon; textSize = 20f; gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        colors = intArrayOf(0xFFFFF08A.toInt(), Home.GOLD, 0xFFF0A500.toInt())
                        setStroke(px(2), Color.WHITE)
                    }
                }, FrameLayout.LayoutParams(px(42), px(42), Gravity.START or Gravity.CENTER_VERTICAL))
            }
            top.addView(pill("⭐", "$total", "$total stars. Open the Pet World.") { showLevels() },
                LinearLayout.LayoutParams(0, px(48), 1f).apply { marginStart = px(10) })
            top.addView(pill("🐾", playerName, "Your name: $playerName. Open settings.") { showSettings() },
                LinearLayout.LayoutParams(0, px(48), 1.4f).apply { marginStart = px(10) })
            top.addView(TextView(this@MainActivity).apply {
                text = "⚙"; textSize = 30f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                contentDescription = "Settings"
                setShadowLayer(0.01f, 0f, 3 * dp, Home.INK)
                setOnClickListener { Audio.play(Sfx.CLICK); showSettings() }
            }, LinearLayout.LayoutParams(px(50), px(50)).apply { marginStart = px(6) })

            return face
        }

        /** Your pet on a floating chunk of the next area, under its progress bubble. */
        fun stage(middle: FrameLayout, face: PetView) {
            // update bubble, floating top right like a notification
            updatePill = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                visibility = View.GONE
                setOnClickListener { Audio.play(Sfx.CLICK); pendingRelease?.let { startUpdate(it) } }
                addView(TextView(context).apply {
                    text = "⬆️"; textSize = 26f; gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        colors = intArrayOf(0xFF8DF29A.toInt(), 0xFF2DBE6C.toInt())
                        setStroke(px(3), Color.WHITE)
                    }
                }, LinearLayout.LayoutParams(px(62), px(62)))
                addView(TextView(context).apply {
                    text = "UPDATE"; textSize = 12f; setTextColor(Home.INK); gravity = Gravity.CENTER
                    typeface = Home.chunky
                    background = GradientDrawable().apply { cornerRadius = 10 * dp; setColor(Color.WHITE); setStroke(px(2), Home.INK) }
                    setPadding(px(8), px(2), px(8), px(2))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = -px(10) })
            }
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            middle.addView(updatePill, FrameLayout.LayoutParams(wrap, wrap, Gravity.END or Gravity.TOP).apply { topMargin = px(14); marginEnd = px(14) })
            pendingRelease?.let { showUpdatePill(it) }
            checkUpdates(manual = false)

            val stage = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; clipChildren = false }
            middle.addView(stage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap, Gravity.CENTER).apply { topMargin = px(10) })
            bubble = Home.AreaBubble(this@MainActivity).apply { setOnClickListener { Audio.play(Sfx.CLICK); showLevels() } }
            stage.addView(bubble)

            // the island sits in a box so the arrows stay put while maps slide past
            val box = FrameLayout(this@MainActivity).apply { clipChildren = false }
            island = Home.Island(this@MainActivity).apply { calm = Comfort.reduce }
            box.addView(island, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            hero = PetView(this@MainActivity).apply {
                kind = playerChar
                setOnClickListener { cycle(1, face) }
            }
            island.addView(hero, FrameLayout.LayoutParams(px(184), px(184), Gravity.CENTER_HORIZONTAL or Gravity.TOP))
            fun chevron(t: String, desc: String, d: Int, g: Int) = TextView(this@MainActivity).apply {
                text = t; textSize = 30f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setPadding(0, 0, 0, px(4))
                contentDescription = desc
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x44FFFFFF); setStroke(px(2), 0x88FFFFFF.toInt()) }
                setOnClickListener { Audio.play(Sfx.CLICK); goTo(area + d) }
                box.addView(this, FrameLayout.LayoutParams(px(44), px(44), g or Gravity.TOP).apply { topMargin = px(130) })
            }
            prevArrow = chevron("‹", "Previous area", -1, Gravity.START)
            nextArrow = chevron("›", "Next area", 1, Gravity.END)
            stage.addView(box, LinearLayout.LayoutParams(px(350), px(260)).apply { topMargin = -px(4) })
            petName = Home.Outlined(this@MainActivity, Characters.names[playerChar], 20f)
            stage.addView(petName, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(2) })
            trail = Home.Trail(this@MainActivity).apply {
                stars = { this@MainActivity.stars(it) }
                onPick = { if (it != area) { Audio.play(Sfx.CLICK); goTo(it) } }
                contentDescription = "Pet World road: ${unlocked.coerceAtMost(Levels.all.size)} of ${Levels.all.size} areas cleared"
            }
            stage.addView(trail, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = px(6); marginStart = px(18); marginEnd = px(18)
            })
            paintArea()

            // a gentle wiggle every few seconds says "tap me" (≤1 Hz; off with reduced motion)
            if (!Comfort.reduce) {
                val wiggle = object : Runnable {
                    override fun run() {
                        if (screen != "menu") return
                        hero.animate().rotation(5f).setDuration(220).withEndAction {
                            hero.animate().rotation(-5f).setDuration(440).withEndAction { hero.animate().rotation(0f).setDuration(220).start() }.start()
                        }.start()
                        hero.postDelayed(this, 5000)
                    }
                }
                hero.postDelayed(wiggle, 2500)
            }
        }

        /** Tap the pet: the next one hops on. */
        fun cycle(d: Int, face: PetView) {
            val k = Math.floorMod(playerChar + d, Characters.emoji.size)
            prefs.edit().putInt("char", k).apply()
            hero.kind = k
            face.kind = k
            Audio.play(Sfx.PET + k, 0.8f)
            hero.celebrate()
            paintArea()
        }

        /** Areas you may play; one that's mid-reveal still counts as locked. */
        fun isOpen(id: Int) = id <= unlocked && id != revealing

        /** Show [area] everywhere: bubble, island, arrows and the road. */
        fun paintArea() {
            val lv = Levels.get(area)
            val n = Levels.all.size
            val cleared = unlocked.coerceIn(0, n)
            val open = isOpen(area)
            val s = stars(area)
            bubble.title = lv.name
            bubble.progress = cleared / n.toFloat()
            bubble.barText = when {
                !open -> "Locked"
                s > 0 -> "★".repeat(s) + "☆".repeat(3 - s)
                else -> "Area ${area + 1}/$n"
            }
            bubble.badge = if (open) lv.emoji else "🔒"
            bubble.contentDescription = "${lv.name}: ${if (open) "area ${area + 1} of $n, $s stars" else "locked"}. $cleared of $n areas cleared."
            island.level = lv
            island.locked = if (open) 0f else 1f
            hero.visibility = if (open) View.VISIBLE else View.INVISIBLE
            hero.contentDescription = "Your pet: ${Characters.names[playerChar]}. Tap to swap pets."
            petName.set(if (open) Characters.names[playerChar] else "Clear ${Levels.get(area - 1).name} first")
            prevArrow.visibility = if (area > 0) View.VISIBLE else View.INVISIBLE
            nextArrow.visibility = if (area < n - 1) View.VISIBLE else View.INVISIBLE
            trail.open = if (revealing >= 0) revealing - 1 else unlocked
            trail.selected = area
        }

        /** Slide the current island away and the next one in. */
        fun goTo(id: Int, then: (() -> Unit)? = null) {
            if (id == area || id !in Levels.all.indices) return
            val dir = if (id > area) 1 else -1
            if (Comfort.reduce) { area = id; paintArea(); then?.invoke(); return }
            Audio.play(Sfx.WHOOSH, 0.4f)
            val dist = island.width * 1.15f
            island.animate().cancel()
            island.animate().translationX(-dir * dist).alpha(0f).setDuration(170).withEndAction {
                area = id
                paintArea()
                island.translationX = dir * dist
                island.animate().translationX(0f).alpha(1f).setDuration(280).setInterpolator(OvershootInterpolator(1.2f))
                    .withEndAction { then?.invoke() }.start()
            }.start()
        }

        /**
         * You just cleared an area: start on it, glide along the road to the newly opened one,
         * then shake its padlock off and let your pet hop on.
         */
        fun revealUnlock(fresh: Int) {
            revealing = fresh
            area = fresh - 1
            paintArea()
            island.postDelayed({
                goTo(fresh) {
                    island.postDelayed({
                        Audio.play(Sfx.GOLD)
                        island.unlock {
                            revealing = -1
                            paintArea()
                            trail.pop(fresh)
                            hero.celebrate()
                            Audio.play(Sfx.STAR)
                        }
                    }, 350)
                }
            }, 900)
        }

        /** Difficulty and Pet World panels, the dock, and the big Play ball over them. */
        fun bottom(bottom: FrameLayout) {
            val total = Levels.all.sumOf { stars(it.id) }
            val navH = 80

            fun panel(leftSide: Boolean, colors: Pair<Int, Int>, shade: Int, desc: String, act: () -> Unit): LinearLayout {
                val bg = Home.SidePanel(dp, colors.first, colors.second, shade, leftSide)
                val v = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    background = bg
                    contentDescription = desc
                    if (leftSide) setPadding(px(6), 0, px(34), px(8)) else setPadding(px(34), 0, px(6), px(8))
                    pressable { bg.pressed = it }
                    setOnClickListener { Audio.play(Sfx.CLICK); act() }
                }
                bottom.addView(v, FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.43f).toInt(), px(116),
                    Gravity.BOTTOM or (if (leftSide) Gravity.START else Gravity.END)).apply { bottomMargin = px(navH - 6) })
                return v
            }
            // left: difficulty, tap to cycle
            val diffEmoji = TextView(this@MainActivity).apply { textSize = 30f; gravity = Gravity.CENTER }
            val diffName = Home.Outlined(this@MainActivity, "", 18f)
            val diff = panel(true, Home.ICE to 0xFF7FBFF5.toInt(), Home.ICE_DARK, "") {}
            fun paintDiff() {
                diffEmoji.text = Difficulty.current.emoji
                diffName.set(Difficulty.current.label.uppercase())
                diff.contentDescription = "Difficulty ${Difficulty.current.label}. Tap to change."
            }
            diff.setOnClickListener {
                val all = Difficulty.values()
                Difficulty.current = all[(Difficulty.current.ordinal + 1) % all.size]
                prefs.edit().putString("difficulty", Difficulty.current.name).apply()
                Audio.play(Sfx.CLICK)
                paintDiff()
                diffEmoji.animate().scaleX(1.3f).scaleY(1.3f).setDuration(110).withEndAction { diffEmoji.animate().scaleX(1f).scaleY(1f).setDuration(160).start() }.start()
            }
            diff.addView(diffEmoji)
            diff.addView(diffName)
            diff.addView(TextView(this@MainActivity).apply {
                text = "Difficulty"; textSize = 12f; setTextColor(Home.INK); gravity = Gravity.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            })
            paintDiff()

            // right: the Pet World map with your star count
            val world = panel(false, Home.LEAF to 0xFF5FCF4F.toInt(), Home.LEAF_DARK, "Pet World: $total stars. Open the map.") { showLevels() }
            world.addView(TextView(this@MainActivity).apply { text = "🗺️"; textSize = 30f; gravity = Gravity.CENTER })
            world.addView(Home.Outlined(this@MainActivity, "PET WORLD", 17f))
            world.addView(TextView(this@MainActivity).apply {
                text = "⭐ $total / ${Levels.all.size * 3}"; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                typeface = Home.chunky
                background = GradientDrawable().apply { cornerRadius = 10 * dp; setColor(Home.INK) }
                setPadding(px(10), px(1), px(10), px(1))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(2) })

            // the dock
            val dock = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFF4F8FF.toInt(), 0xFFD6E6FF.toInt()))
            }
            bottom.addView(View(this@MainActivity).apply { setBackgroundColor(0xFF2A5BC8.toInt()) },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(4), Gravity.BOTTOM).apply { bottomMargin = px(navH) })
            bottom.addView(dock, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(navH), Gravity.BOTTOM))
            fun dockItem(icon: String, label: String, act: () -> Unit) {
                dock.addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    contentDescription = label
                    setOnClickListener { Audio.play(Sfx.CLICK); act() }
                    addView(TextView(context).apply { text = icon; textSize = 28f; gravity = Gravity.CENTER })
                    addView(TextView(context).apply {
                        text = label; textSize = 11f; setTextColor(Home.INK); gravity = Gravity.CENTER
                        typeface = Home.chunky
                    })
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
            dockItem("🐾", "Pets") { showPets() }
            dockItem("🗺️", "World") { showLevels() }
            dock.addView(View(this@MainActivity), LinearLayout.LayoutParams(px(130), ViewGroup.LayoutParams.MATCH_PARENT))
            dockItem("👫", "Friends") { showFriends() }
            dockItem("❓", "How to") { showHowTo() }

            // the one big action: straight into your next area
            val ball = Home.PlayBall(dp)
            val play = View(this@MainActivity).apply {
                background = ball
                contentDescription = "Play"
                pressable { ball.pressed = it }
                setOnClickListener {
                    Audio.play(Sfx.CLICK)
                    if (isOpen(area)) startLevel(area)
                    else if (revealing < 0) {
                        Audio.play(Sfx.BOOP)
                        island.shakeLock()
                        island.postDelayed({ goTo(nextArea) }, 550)
                    }
                }
            }
            bottom.addView(play, FrameLayout.LayoutParams(px(140), px(140), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(8) })
            if (!Comfort.reduce) play.breathe(1.04f, 1600)

        }
    }

    /** Choose your pet: a grid of all of them; the chosen one is ringed and gives a little bounce. */
    private fun showPets() {
        screen = "pets"
        page {
            label("Choose your pet", 36f, Look.CREAM).apply { typeface = Look.script }
            val tiles = ArrayList<PetView>()
            fun paint() {
                tiles.forEachIndexed { k, v ->
                    val dome = GradientDrawable().apply {
                        cornerRadius = 22 * dp
                        gradientType = GradientDrawable.RADIAL_GRADIENT
                        gradientRadius = 120 * dp
                        setGradientCenter(0.35f, 0.3f)
                        colors = if (k == playerChar) intArrayOf(Color.WHITE, Look.CREAM, 0xFFE9DDBF.toInt())
                            else intArrayOf(0x40FFFFFF, 0x22FFFFFF, 0x10FFFFFF)
                        if (k == playerChar) setStroke((3 * dp).toInt(), Look.SUN)
                    }
                    v.background = dome
                }
            }
            var row: LinearLayout? = null
            Characters.emoji.indices.forEach { k ->
                if (k % 2 == 0) {
                    row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                    addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (12 * dp).toInt() })
                }
                val cell = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                val tile = PetView(context).apply {
                    kind = k
                    contentDescription = Characters.names[k]
                    setOnClickListener {
                        prefs.edit().putInt("char", k).apply()
                        Audio.play(Sfx.PET + k, 0.9f) // its own voice
                        paint()
                        celebrate()                   // jump, spin and sparkles
                    }
                }
                tiles.add(tile)
                cell.addView(tile, LinearLayout.LayoutParams((140 * dp).toInt(), (140 * dp).toInt()))
                cell.addView(TextView(context).apply {
                    text = Characters.names[k]; textSize = 16f; setTextColor(Look.CREAM); gravity = Gravity.CENTER
                    typeface = Look.engrave
                })
                row!!.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            paint()
            button("Done", Look.SUN) { showMenu() }
        }
    }

    /** Name, music and sound live behind the ⚙ button. */
    private fun showSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (18 * dp).toInt(), (20 * dp).toInt(), (18 * dp).toInt())
            background = GradientDrawable().apply { setColor(Look.TEAL); cornerRadius = 20 * dp }
        }
        var dlg: AlertDialog? = null
        box.dialogHeader("⚙ Settings") { dlg?.dismiss() }
        box.label("Your name", 13f, Look.MINT, topDp = 12)
        val name = box.input(playerName, playerName).apply { filters = arrayOf(InputFilter.LengthFilter(12)) }
        fun toggle(label: String, key: String, def: Boolean = true, apply: (Boolean) -> Unit) {
            box.button("", 0x33FFFFFF, 48) {}.apply {
                fun refresh() { text = "$label: ${if (prefs.getBoolean(key, def)) "on" else "off"}" }
                setOnClickListener {
                    val v = !prefs.getBoolean(key, def)
                    prefs.edit().putBoolean(key, v).apply()
                    apply(v); refresh(); Audio.play(Sfx.CLICK)
                }
                refresh()
            }
        }
        toggle("🎵 Music", "music") { Audio.musicOn = it }
        toggle("🔔 Sounds", "sfx") { Audio.sfxOn = it }
        toggle("⚡ Smooth 120 Hz", "hz120") { applyRefreshRate() }
        box.button("🩺 Health & safety", 0x33FFFFFF, 48) { dlg?.dismiss(); showPseWarning { showMenu() } }
        box.button("⬆️ Check for updates · v${Updater.currentVersion(this)}", 0x33FFFFFF, 48) { checkUpdates(manual = true) }
        dlg = AlertDialog.Builder(this).setView(box)
            .setOnDismissListener { saveName(name.text.toString()); hideSystemBars() }
            .show()
    }

    /** Host or join a Wi-Fi party; asks for a name first so friends know who's who. */
    private fun showFriends() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (18 * dp).toInt(), (20 * dp).toInt(), (18 * dp).toInt())
            background = GradientDrawable().apply { setColor(Look.TEAL); cornerRadius = 20 * dp }
        }
        var dlg: AlertDialog? = null
        box.dialogHeader("🐾 Play with friends") { dlg?.dismiss() }
        box.label("Everyone on the same Wi-Fi (or your hotspot)", 13f, Look.MINT)
        box.label("Your name", 13f, Look.MINT, topDp = 12)
        val name = box.input(playerName, playerName).apply { filters = arrayOf(InputFilter.LengthFilter(12)) }
        fun go(act: () -> Unit) {
            saveName(name.text.toString())
            dlg?.dismiss()
            act()
        }
        box.button("🏠  Host a party", Look.SUN) { go { withLocalNetwork { showHostLobby() } } }
        box.button("🔎  Join a party", Look.SKY) { go { withLocalNetwork { showJoin() } } }
        dlg = AlertDialog.Builder(this).setView(box).setOnDismissListener { hideSystemBars() }.show()
    }

    private fun showHowTo() {
        screen = "howto"
        page {
            label("How to play", 40f, Look.CREAM).apply { typeface = Look.script }
            val body = """
                🕹 Hold anywhere and drag: a joystick appears under your finger. Steer any way you like, curves welcome; push it all the way for a little extra speed. Nothing moves until your first touch.

                ✋ Your pet only moves while you hold: let go and it stops right there (your trail stays out, so be careful). After being caught you come back shielded and wait for your touch.

                🐾 Leave your yard to draw a trail, then loop back home to claim everything inside, even rivals' yards.

                🏃 Touch a rival's trail to catch them: their yard and their trail become yours. If anyone touches YOUR trail while you're out of your yard, you're caught and lose a life (❤️). Early areas give you a few; lose the last one and you're out.

                🧱 Edges are friendly: slide along them for a speed boost. You can cross your own trail.

                ⭐ Pet World: claim the WHOLE area to complete it and unlock the next. There's no clock: you're only out when your last life is gone. Stars: ★ complete, ★★ beat the par time, ★★★ never get caught. Caught rivals come back only while there's room (and only a few times on the first areas).

                📶 Play with friends: everyone on the same Wi-Fi (or the host's hotspot, no internet needed). One phone hosts, the others join.
            """.trimIndent()
            label(body, 15f, Look.CREAM, topDp = 16).gravity = Gravity.START
            button("Back", 0x33FFFFFF) { showMenu() }
        }
    }

    // ------------------------------------------------------------ dream journey

    private fun showLevels() {
        screen = "levels"
        var current: View? = null
        val scroll = page {
            label("Pet World", 44f, Look.CREAM).apply { typeface = Look.script }
            val total = Levels.all.sumOf { stars(it.id) }
            label("⭐ $total of ${Levels.all.size * 3} stars. Claim a whole area to open the next.", 14f, Look.MINT)
            for (lv in Levels.all) {
                val locked = lv.id > unlocked
                val isCurrent = lv.id == nextArea
                // dark text on light skies, white on dark ones
                val light = !locked && isLight(GameView.mix(lv.skyTop, lv.skyBottom, 0.5f))
                val ink = if (light) Look.DEEP else Look.CREAM
                val shadow = 0
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (17 * dp).toInt())
                    // the area's own sky as a tag with a hard shadow; locked areas are just a faint outline
                    val face = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                        if (locked) intArrayOf(0x1AFFFFFF, 0x1AFFFFFF) else intArrayOf(lv.skyTop, lv.skyBottom)).apply {
                        cornerRadius = 18 * dp
                        if (isCurrent) setStroke((3 * dp).toInt(), Look.SUN)
                        if (locked) setStroke((2 * dp).toInt(), 0x40FFFFFF)
                    }
                    background = if (locked) face else android.graphics.drawable.LayerDrawable(arrayOf(
                        GradientDrawable().apply { cornerRadius = 18 * dp; setColor(Look.DEEP) }, face,
                    )).apply {
                        setLayerInset(0, 0, (5 * dp).toInt(), 0, 0)
                        setLayerInset(1, 0, 0, 0, (5 * dp).toInt())
                    }
                    alpha = if (locked) 0.75f else 1f
                    setOnClickListener {
                        if (locked) { Audio.play(Sfx.KO, 0.5f); toast("Clear ${Levels.get(lv.id - 1).name} first 💤") }
                        else { Audio.play(Sfx.CLICK); startLevel(lv.id) }
                    }
                }
                card.addView(TextView(context).apply { text = if (locked) "🔒" else lv.emoji; textSize = 34f },
                    LinearLayout.LayoutParams((58 * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
                val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(context).apply {
                    text = "${lv.id + 1}. ${lv.name}"
                    textSize = 17f; setTextColor(ink); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setShadowLayer(6f, 0f, 2f, shadow)
                })
                col.addView(TextView(context).apply {
                    text = "Claim the whole yard   ${"❤️".repeat(lv.lives)}"
                    textSize = 13f; setTextColor(ink); alpha = 0.85f
                })
                if (!locked) col.addView(TextView(context).apply {
                    text = starText(stars(lv.id), if (light) 0x550B4A42 else 0x55FFFFFF)
                    textSize = 18f
                    val best = prefs.getFloat("best_${lv.id}", 0f)
                    if (best > 0f) append(SpannableStringBuilder("   best %.1f%%".format(best)).apply {
                        setSpan(ForegroundColorSpan(ink), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(android.text.style.RelativeSizeSpan(0.75f), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    })
                })
                card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (isCurrent) {
                    card.addView(TextView(context).apply {
                        text = "Play"; textSize = 15f; setTextColor(Look.DEEP)
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                        background = GradientDrawable().apply { cornerRadius = 14 * dp; setColor(Look.SUN); setStroke((2 * dp).toInt(), Look.DEEP) }
                    })
                    if (!Comfort.reduce) ObjectAnimator.ofFloat(card, View.TRANSLATION_Y, 0f, -4 * dp).apply {
                        duration = 1200; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; start()
                    }
                    current = card
                }
                addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (12 * dp).toInt() })
            }
            button("Back", 0x33FFFFFF) { showMenu() }
        }
        scroll.post { current?.let { scroll.smoothScrollTo(0, (it.top - scroll.height / 3).coerceAtLeast(0)) } }
    }

    private fun startLevel(id: Int) {
        showGame(LocalSession(Levels.get(id), playerName, playerChar))
    }

    private fun showGame(s: GameSession) {
        screen = "game"
        hostLobbyList = null
        clientLobbyList = null
        gameView?.pause()
        session = s
        Audio.music(s.engine.level.id + 1)
        val gv = GameView(this, s, object : GameView.Listener {
            override fun onAction(action: String) {
                when (action) {
                    "menu" -> leaveGame()
                    "retry" -> (s as? LocalSession)?.let { startLevel(it.level.id) }
                    "next" -> (s as? LocalSession)?.let { startLevel(it.level.id + 1) }
                    "rematch" -> hostStartMatch()
                    "lobby" -> { host?.broadcast(Msg.frame(Msg.TO_LOBBY)); showHostLobby() }
                }
            }
        })
        if (s is LocalSession) {
            // unlock the next area as soon as this one is cleared
            gv.post(object : Runnable {
                override fun run() {
                    if (session !== s) return
                    val e = s.engine
                    if (e.over && e.winnerId == s.myId) {
                        if (s.level.id + 1 > unlocked) prefs.edit().putInt("unlocked", s.level.id + 1).apply()
                    } else gv.postDelayed(this, 300)
                }
            })
        }
        gameView = gv
        setContentView(FrameLayout(this).apply { addView(gv) })
        hideSystemBars()
    }

    private fun leaveGame() {
        val s = session
        session = null
        gameView?.pause()
        gameView = null
        if (s is HostSession || s is ClientSession) closeNetwork()
        showMenu()
    }

    // ------------------------------------------------------------ hosting

    private val hostEvents = object : LanHost.Events {
        override fun onLobbyChanged() = runOnUiThread { refreshHostLobby() }
        override fun onDir(id: Int, angle: Float, boost: Boolean) { (session as? HostSession)?.remoteSteer(id, angle, boost) }
        override fun onLeft(id: Int) { (session as? HostSession)?.remoteLeft(id) }
    }

    private fun showHostLobby() {
        screen = "hostLobby"
        session = null
        Audio.music(0)
        if (host == null) {
            val h = LanHost(this, playerName, hostEvents)
            if (!h.start()) {
                toast("Couldn't open a network port")
                showMenu()
                return
            }
            host = h
        }
        val h = host!!
        val addrs = LocalNet.partyAddresses()
        val best = addrs.firstOrNull()
        val portSuffix = if (h.port != Msg.PORT) ":${h.port}" else ""
        page {
            label("Pet party", 40f, Look.CREAM).apply { typeface = Look.script }
            if (best != null) {
                label("Friends join with this address", 14f, Look.MINT, topDp = 10)
                label(best.ip + portSuffix, 38f, Color.WHITE, bold = true, topDp = 2).apply {
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    setTextIsSelectable(true)
                }
                val others = addrs.drop(1)
                if (others.isNotEmpty()) {
                    label("Also try: " + others.joinToString { it.ip + portSuffix }, 13f, 0xCCFFFFFF.toInt(), topDp = 2)
                }
                Qr.encode(NetUtil.joinLink(best.ip, h.port))?.let { m ->
                    val side = (196 * dp).toInt()
                    addView(QrView(context, m), LinearLayout.LayoutParams(side, side).apply {
                        topMargin = (12 * dp).toInt()
                        gravity = Gravity.CENTER_HORIZONTAL
                    })
                    label("…or scan this with a friend's camera", 13f, Look.MINT, topDp = 6)
                }
            } else {
                label(
                    "Not on Wi-Fi! Connect to Wi-Fi or turn on your Hotspot, then tap Refresh.",
                    16f, 0xFFFFC2C2.toInt(), bold = true, topDp = 14,
                )
            }
            button("↻  Refresh address", 0x33FFFFFF, height = 44) { showHostLobby() }
            label("Players", 13f, Look.MINT, topDp = 20)
            hostLobbyList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(hostLobbyList)
            stepper("Area", { "${Levels.get(hostLevel).emoji} ${Levels.get(hostLevel).name}" },
                { hostLevel = (hostLevel + Levels.all.size - 1) % Levels.all.size; broadcastLobby() },
                { hostLevel = (hostLevel + 1) % Levels.all.size; broadcastLobby() })
            stepper("Bots", { hostBots.toString() },
                { hostBots = (hostBots - 1).coerceAtLeast(0); broadcastLobby() },
                { hostBots = (hostBots + 1).coerceAtMost(10); broadcastLobby() })
            button("🐾  Start", Look.SUN) { hostStartMatch() }
            button("Close party", 0x33FFFFFF) { closeNetwork(); showMenu() }
            label(
                "Friend can't connect? Some Wi-Fi routers keep phones apart. Turn on your Hotspot, " +
                    "have your friend join it, then tap Refresh: no internet needed.",
                12f, 0xAAFFFFFF.toInt(), topDp = 18,
            )
        }
        refreshHostLobby()
    }

    private fun lobbyEntries(): List<LobbyEntry> {
        val h = host ?: return emptyList()
        val out = arrayListOf(LobbyEntry("$playerName (host)", petColor(playerChar, emptyList()), playerChar))
        for (c in h.readyConns()) out.add(LobbyEntry(c.name, petColor(c.char, out.map { it.color }), c.char))
        return out
    }

    private fun refreshHostLobby() {
        val list = hostLobbyList ?: return
        list.removeAllViews()
        val entries = lobbyEntries()
        for (en in entries) list.lobbyRow(en)
        if (entries.size == 1) list.label("Waiting for friends to join…", 14f, 0xAAFFFFFF.toInt())
        broadcastLobby()
    }

    private fun LinearLayout.lobbyRow(en: LobbyEntry) {
        val tv = TextView(context).apply {
            text = "${Characters.emoji(en.char)}  ${en.name}"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply { cornerRadius = 14 * dp; setColor((en.color and 0xFFFFFF) or 0x99000000.toInt()) }
        }
        addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (6 * dp).toInt() })
    }

    private fun broadcastLobby() {
        val h = host ?: return
        val entries = lobbyEntries()
        h.broadcast(Msg.frame(Msg.LOBBY) { o ->
            o.writeByte(entries.size)
            for (en in entries) { o.writeUTF(en.name); o.writeInt(en.color); o.writeByte(en.char) }
            o.writeByte(hostBots)
            o.writeByte(hostLevel)
        })
    }

    private fun hostStartMatch() {
        val h = host ?: return
        val bots = if (h.readyConns().isEmpty()) hostBots.coerceAtLeast(1) else hostBots
        val e = HostSession.buildEngine(playerName, playerChar, h, Levels.get(hostLevel), bots)
        h.broadcast(Msg.frame(Msg.START) { o ->
            o.writeByte(hostLevel)
            Wire.write(e, o, true)
        })
        e.clearDirty()
        showGame(HostSession(e, h))
    }

    // ------------------------------------------------------------ joining

    private fun showJoin() {
        screen = "join"
        Audio.music(0)
        val mine = LocalNet.partyAddresses()
        var listBox: LinearLayout? = null
        page {
            label("Join a party", 40f, Look.CREAM).apply { typeface = Look.script }
            if (mine.isEmpty()) {
                label("You're not on Wi-Fi. Join the host's Wi-Fi or hotspot first.", 14f, 0xFFFFC2C2.toInt(), bold = true)
            } else {
                label("Be on the same Wi-Fi as the host (or the host's hotspot). You're ${mine.first().ip}.", 13f, Look.MINT)
            }
            label("Parties nearby", 13f, Look.MINT, topDp = 20)
            listBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(listBox)
            listBox!!.label("Searching… 🔍", 15f, 0xAAFFFFFF.toInt())
            label("…or type the address from the host's screen", 13f, Look.MINT, topDp = 24)
            val ip = input("e.g. 192.168.1.20", prefs.getString("lastIp", "") ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
            val err = label("Type the numbers shown on the host's screen, like 192.168.1.20", 13f, 0xFFFFC2C2.toInt())
            err.visibility = View.GONE
            button("Connect", Look.SUN) {
                val raw = ip.text.toString().trim()
                val target = NetUtil.parseJoin(raw)
                if (target == null) {
                    err.visibility = View.VISIBLE
                    return@button
                }
                prefs.edit().putString("lastIp", raw).apply()
                connectTo(target.first, target.second)
            }
            button("Back", 0x33FFFFFF) { closeNetwork(); showMenu() }
        }
        discovery?.stop()
        var anyFound = false
        discovery = LanDiscovery(this) { found ->
            val box = listBox ?: return@LanDiscovery
            if (screen != "join") return@LanDiscovery
            anyFound = anyFound || found.isNotEmpty()
            box.removeAllViews()
            if (found.isEmpty()) box.label("Searching… 🔍", 15f, 0xAAFFFFFF.toInt())
            for (f in found) box.button("🐾  ${f.name}'s party", Look.SUN) { connectTo(f.host, f.port) }
        }.also { it.start() }
        listBox?.postDelayed({
            val box = listBox ?: return@postDelayed
            if (screen != "join" || anyFound) return@postDelayed
            box.removeAllViews()
            box.label("Nothing found yet. Type the address shown on the host's screen below.", 14f, 0xCCFFFFFF.toInt())
        }, SEARCH_HINT_MS)
    }

    private fun connectTo(addr: String, port: Int) {
        discovery?.stop()
        discovery = null
        client?.close()
        client = null
        screen = "clientLobby"
        page {
            label("Connecting… 💫", 26f, Look.CREAM, bold = true)
            label("$addr:$port", 14f, Look.MINT)
            button("Cancel", 0x33FFFFFF) { closeNetwork(); showMenu() }
        }
        val events = object : LanClient.Events {
            override fun onFailed(error: Exception) {
                if (client == null) return
                client = null
                showJoinFailed(addr, port, error)
            }
            override fun onConnected(myId: Int) { if (screen == "clientLobby") showClientLobby() }
            override fun onLobby(players: List<LobbyEntry>, bots: Int, level: Int) {
                lastLobby = Triple(players, bots, level)
                if (screen != "game") showClientLobby()
            }
            override fun onStart(engine: Engine) {
                val cl = client ?: return
                showGame(ClientSession(engine, cl))
            }
            override fun onToLobby() { showClientLobby() }
            override fun onClosed(reason: String) {
                if (client == null) return
                client = null
                session = null
                toast(reason)
                showMenu()
            }
        }
        val c = LanClient(addr, port, playerName, playerChar, events, LocalNet.binderFor(this, addr))
        client = c
        c.connect()
    }

    /** Explains why joining failed in plain words, with the most likely fix. */
    private fun showJoinFailed(addr: String, port: Int, error: Exception) {
        screen = "joinFailed"
        val mine = LocalNet.partyAddresses()
        val problem = NetUtil.diagnose(error, LocalNet.granted(this), mine, addr)
        val (title, body) = NetUtil.advice(problem, addr, mine)
        android.util.Log.i("Pawland", "join $addr:$port failed: $problem ($error)")
        page {
            label(title, 26f, Look.CREAM, bold = true, topDp = 8)
            label(body, 15f, Look.CREAM, topDp = 16).gravity = Gravity.START
            if (problem == JoinProblem.PERMISSION && !LocalNet.granted(this@MainActivity)) {
                button("Allow nearby devices", Look.SUN) {
                    afterNetPermission = { connectTo(addr, port) }
                    showNetPermission(prefs.getBoolean("netAsked", false))
                }
            }
            button("Try again", Look.SUN) { connectTo(addr, port) }
            button("Use another address", Look.SKY) { showJoin() }
            button("Back to menu", 0x33FFFFFF) { closeNetwork(); showMenu() }
        }
    }

    // ------------------------------------------------------------ local network permission

    /** Runs [then] once Android lets us talk to phones on the Wi-Fi (Android 17+ asks the user first). */
    private fun withLocalNetwork(then: () -> Unit) {
        if (LocalNet.granted(this)) {
            then()
            return
        }
        afterNetPermission = then
        showNetPermission(prefs.getBoolean("netAsked", false))
    }

    private fun runAfterNetPermission() {
        val then = afterNetPermission ?: return
        afterNetPermission = null
        then()
    }

    private fun showNetPermission(askedBefore: Boolean) {
        screen = "netPermission"
        Audio.music(0)
        // after a second "Don't allow" Android stops showing the dialog: only Settings can turn it on
        val blocked = askedBefore && !shouldShowRequestPermissionRationale(LocalNet.PERMISSION)
        page {
            label("📶", 48f, topDp = 8)
            label("Let Pawland find your friends", 26f, Look.CREAM, bold = true, topDp = 8)
            label(
                "To play together, Android needs your OK for Pawland to talk to the other phones on your Wi-Fi " +
                    "(the “Nearby devices” permission). Pawland only connects to the phones in your party.",
                15f, Look.CREAM, topDp = 16,
            )
            if (blocked) {
                label(
                    "It's switched off. In Settings tap Permissions → Nearby devices → Allow, then come back.",
                    15f, Look.SUN, bold = true, topDp = 16,
                )
                button("Open Settings", Look.SUN) { openAppSettings() }
            } else {
                if (askedBefore) label("Without it, phones can't see each other.", 14f, Look.SUN, topDp = 16)
                button("Allow", Look.SUN) {
                    prefs.edit().putBoolean("netAsked", true).apply()
                    requestPermissions(arrayOf(LocalNet.PERMISSION), REQ_LOCAL_NETWORK)
                }
            }
            button("Not now", 0x33FFFFFF) {
                afterNetPermission = null
                showMenu()
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_LOCAL_NETWORK) return
        if (LocalNet.granted(this)) runAfterNetPermission() else if (afterNetPermission != null) showNetPermission(true)
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } catch (_: Exception) {
            toast("Open Settings → Apps → Pawland → Permissions → Nearby devices")
        }
    }

    private fun showClientLobby() {
        if (screen != "clientLobbyShown" || clientLobbyList == null) {
            screen = "clientLobbyShown"
            session = null
            Audio.music(0)
            page {
                label("You're in!", 40f, Look.CREAM).apply { typeface = Look.script }
                label("Waiting for the host to start…", 15f, Look.MINT)
                clientLobbyList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                addView(clientLobbyList, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (16 * dp).toInt() })
                button("Leave", 0x33FFFFFF) { closeNetwork(); showMenu() }
            }
        }
        val list = clientLobbyList ?: return
        list.removeAllViews()
        val (players, bots, level) = lastLobby
        val lv = Levels.get(level)
        list.label("${lv.emoji} ${lv.name}", 17f, bold = true, topDp = 0)
        for (en in players) list.lobbyRow(en)
        if (bots > 0) list.label("+ $bots bots", 14f, 0xAAFFFFFF.toInt())
    }

    private fun closeNetwork() {
        discovery?.stop(); discovery = null
        host?.close(); host = null
        client?.close(); client = null
        hostLobbyList = null
        clientLobbyList = null
    }

    private companion object {
        private const val UPDATE_EVERY_MS = 15L * 60 * 1000
        const val REQ_LOCAL_NETWORK = 7
        const val SEARCH_HINT_MS = 8000L
    }
}
