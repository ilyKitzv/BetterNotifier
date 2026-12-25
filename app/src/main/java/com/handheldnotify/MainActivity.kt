package com.handheldnotify

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.handheldnotify.phone.PhonePage
import com.handheldnotify.phone.PhonePairing
import com.handheldnotify.ui.BoxColors
import com.handheldnotify.ui.BoxStyle
import com.handheldnotify.ui.CheckBoxDrawable
import com.handheldnotify.ui.CheckerDrawable
import com.handheldnotify.ui.Palette
import com.handheldnotify.ui.PixelUi
import com.handheldnotify.ui.pixelate
import kotlin.math.min

/**
 * BetterNotifier setup screen, styled like a handheld RPG menu.
 *
 * Pages: SETUP (permissions, service, test toasts), APPS (which apps' notifications become
 * toasts), STYLE and PLACE (look and position of the toast), REPLY, PHONE (tell a phone when
 * the console is charged) and ABOUT.
 * L1 / R1 switch pages; D-pad and A work through normal view focus.
 */
class MainActivity : Activity() {

    private lateinit var ui: PixelUi
    private lateinit var field: CheckerDrawable
    private var fieldAnimator: ValueAnimator? = null

    private val tabs = ArrayList<TextView>()
    private val pages = ArrayList<View>()
    private var currentPage = 0

    private lateinit var permissionValue: TextView
    private lateinit var accessValue: TextView
    private lateinit var shortcutServiceValue: TextView
    private lateinit var testButtons: LinearLayout
    private lateinit var setupMessage: TextView
    private lateinit var displayInfo: TextView

    private lateinit var appsCount: TextView
    private lateinit var appsList: LinearLayout
    private var appsLoaded = false
    private val selectedApps = HashSet<String>()

    private val styleButtons = HashMap<ToastStyle, TextView>()
    private val opacityButtons = HashMap<Boolean, TextView>()
    private val iconButtons = HashMap<ToastIcon, TextView>()
    private val themeButtons = HashMap<ToastTheme, TextView>()
    private val previewHolders = HashMap<ToastStyle, FrameLayout>()
    private var previewWidth = 0
    private lateinit var styleNote: TextView
    private val cornerButtons = HashMap<ToastCorner, TextView>()
    private val swipeButtons = HashMap<Boolean, TextView>()
    private val screenButtons = HashMap<ToastScreen, TextView>()
    private val replySplitButtons = HashMap<Boolean, TextView>()
    private val replySolidButtons = HashMap<Boolean, TextView>()
    private val replyFillButtons = HashMap<Boolean, TextView>()
    private val replyClearButtons = HashMap<Boolean, TextView>()
    private lateinit var replyNote: TextView
    private lateinit var shortcutValue: TextView
    private lateinit var shortcutSet: TextView
    private lateinit var shortcutStatus: TextView
    private lateinit var shortcutEnable: TextView
    private var recordingShortcut = false
    private val recordedKeys = ArrayList<Int>()
    private val recordHeld = HashSet<Int>()
    private lateinit var placeNote: TextView
    private lateinit var phonePage: PhonePage

    /** Width of the window this activity is actually shown in, whichever screen that is. */
    private val windowWidthPx: Int
        get() = if (laidOutWidthPx > 0) {
            laidOutWidthPx
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.width()
        } else {
            resources.displayMetrics.widthPixels
        }

    private val wide get() = windowWidthPx >= ui.dp(720f)

    /**
     * Width the layout really got, once known. Moving the running app to the other screen
     * can leave the window metrics reporting the old screen, so the layout itself is trusted.
     */
    private var laidOutWidthPx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingApk = savedInstanceState?.getString("pendingApk")
        window.statusBarColor = Palette.INK_DARK
        window.navigationBarColor = Palette.INK_DARK
        selectedApps.addAll(AppSelection.load(this))
        buildUi(savedInstanceState?.getInt(STATE_PAGE) ?: 0)
    }

    private lateinit var banner: TextView
    private val hideBanner = Runnable {
        banner.animate().translationY(-banner.height * 1.5f).setDuration(200)
            .withEndAction { banner.visibility = View.GONE }.start()
    }

    /** A short message that drops in at the top of the window and leaves on its own. */
    private fun showBanner(message: String) {
        banner.removeCallbacks(hideBanner)
        banner.animate().cancel()
        banner.text = message
        banner.visibility = View.VISIBLE
        banner.translationY = -ui.dp(80f).toFloat()
        banner.animate().translationY(0f).setDuration(200).start()
        banner.postDelayed(hideBanner, 2500)
    }

    /** Builds the whole screen for the current window width. Safe to call again. */
    private fun buildUi(page: Int) {
        ui = PixelUi(this)
        tabs.clear()
        pages.clear()
        appsLoaded = false
        if (!::field.isInitialized) field = CheckerDrawable(ui.unit * 8)
        val outer = ui.dp(12f)
        val builtFor = windowWidthPx

        val content = FrameLayout(this).apply {
            background = ui.box(BoxStyle.PANEL)
            val pad = ui.unit * 2 + ui.dp(10f)
            setPadding(pad, pad, pad, pad)
        }
        pages += page(buildSetupPage())
        pages += page(buildAppsPage())
        pages += page(buildStylePage())
        pages += page(buildPlacePage())
        pages += page(buildReplyPage())
        phonePage = PhonePage(this, ui, builtFor, ::showBanner)
        pages += page(phonePage.view)
        pages += page(buildAboutPage())
        pages.forEach { content.addView(it, MATCH, MATCH) }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(outer, outer, outer, outer)
            addView(buildHeader(), LinearLayout.LayoutParams(MATCH, WRAP))
            addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = outer })
        }

        setContentView(FrameLayout(this).apply {
            background = field
            fitsSystemWindows = true
            addView(column, MATCH, MATCH)
            banner = ui.text("", ui.bodyPx, Palette.CREAM_LIGHT).apply {
                background = ui.box(BoxStyle.TAG)
                gravity = Gravity.CENTER
                // Tall enough to cover the tab row it drops over.
                minimumHeight = ui.dp(60f)
                setPadding(ui.unit * 6, ui.unit * 4, ui.unit * 6, ui.unit * 4)
                visibility = View.GONE
            }
            addView(
                banner,
                FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                    topMargin = outer
                }
            )
            // The sizes above were chosen for one width. If the window turns out to have
            // another (the app was moved to the other screen), build again for that width.
            addOnLayoutChangeListener { view, left, _, right, _, _, _, _, _ ->
                val width = right - left
                if (width > 0 && width != builtFor && width != laidOutWidthPx) {
                    Log.i(TAG, "Window is ${width}px wide, layout was built for ${builtFor}px; rebuilding")
                    laidOutWidthPx = width
                    view.post {
                        buildUi(currentPage)
                        refreshSetup()
                    }
                }
            }
        })

        selectPage(page)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pendingApk", pendingApk)
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_PAGE, currentPage)
    }

    override fun onResume() {
        super.onResume()
        refreshSetup()
        refreshReply()
        phonePage.refresh()
        PhonePairing.onChange = { message ->
            phonePage.refresh()
            message?.let(::showBanner)
        }
        startField()
    }

    override fun onPause() {
        stopRecordingShortcut(save = false)
        PhonePairing.onChange = null
        fieldAnimator?.cancel()
        fieldAnimator = null
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (recordingShortcut) return recordShortcutKey(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_L1 -> {
                    selectPage((currentPage + pages.size - 1) % pages.size)
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_R1 -> {
                    selectPage((currentPage + 1) % pages.size)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * Recording a shortcut: every button pressed until all are released again becomes part
     * of it (at most [ReplyShortcut.MAX_KEYS]). BACK cancels.
     */
    private fun recordShortcutKey(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (event.action == KeyEvent.ACTION_UP) stopRecordingShortcut(save = false)
            return true
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                recordHeld.add(code)
                if (code !in recordedKeys && recordedKeys.size < ReplyShortcut.MAX_KEYS) {
                    recordedKeys.add(code)
                }
                shortcutValue.text = ReplyShortcut.label(recordedKeys)
            }
            KeyEvent.ACTION_UP -> {
                recordHeld.remove(code)
                if (recordHeld.isEmpty() && recordedKeys.isNotEmpty()) stopRecordingShortcut(save = true)
            }
        }
        return true
    }

    private fun startRecordingShortcut() {
        recordedKeys.clear()
        recordHeld.clear()
        recordingShortcut = true
        ShortcutService.recording = true
        currentFocus?.clearFocus()
        refreshReply()
    }

    private fun stopRecordingShortcut(save: Boolean) {
        if (!recordingShortcut) return
        recordingShortcut = false
        ShortcutService.recording = false
        if (save && recordedKeys.isNotEmpty()) {
            ReplyShortcut.save(this, recordedKeys)
            Log.i(TAG, "Reply shortcut set (${recordedKeys.size} buttons)")
        }
        refreshReply()
    }

    // ---------------------------------------------------------------- chrome

    /** The one bit of motion: the background field drifts slowly, like an idle game menu. */
    private fun startField() {
        if (!ValueAnimator.areAnimatorsEnabled() || fieldAnimator != null) return
        val period = ui.unit * 16f
        fieldAnimator = ValueAnimator.ofFloat(0f, period).apply {
            duration = 6000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { field.offset = it.animatedValue as Float }
            start()
        }
    }

    private fun buildHeader(): View {
        val title = ui.text("BETTER NOTIFIER", ui.titlePx, Palette.CREAM_LIGHT).apply {
            setShadowLayer(0.01f, ui.unit.toFloat(), ui.unit.toFloat(), Palette.INK_DARK)
            maxLines = 1
            // Room for the hard shadow, which is drawn outside the glyph box.
            setPadding(0, 0, ui.unit, ui.unit)
        }

        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val gap = ui.unit
            addView(ui.tag("L1"), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = gap * 2 })
            listOf("SETUP", "APPS", "STYLE", "PLACE", "REPLY", "PHONE", "ABOUT").forEachIndexed { index, label ->
                val tab = ui.button(label, BoxStyle.TAB) { selectPage(index) }
                tabs += tab
                addView(tab, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = gap })
            }
            addView(ui.tag("R1"), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = gap })
        }

        // Title and tabs share one line only when both fit; otherwise they stack.
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        title.measure(unspecified, unspecified)
        tabRow.measure(unspecified, unspecified)
        val oneLine =
            title.measuredWidth + tabRow.measuredWidth + ui.dp(12f) * 3 <= windowWidthPx

        return LinearLayout(this).apply {
            if (oneLine) {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(tabRow, LinearLayout.LayoutParams(WRAP, WRAP))
            } else {
                orientation = LinearLayout.VERTICAL
                addView(title, LinearLayout.LayoutParams(WRAP, WRAP))
                // On a narrow window the row can be wider than the screen; then it scrolls.
                addView(
                    HorizontalScrollView(context).apply {
                        isHorizontalScrollBarEnabled = false
                        addView(tabRow, ViewGroup.LayoutParams(WRAP, WRAP))
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(8f) }
                )
            }
        }
    }

    private fun page(body: View) = ScrollView(this).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(body, ViewGroup.LayoutParams(MATCH, WRAP))
    }

    /**
     * For "LABEL [A] [B]" rows stacked under each other: gives every label the width of the
     * widest one, so the buttons of all rows start on the same line.
     */
    private fun alignLabels(rows: List<LinearLayout>) {
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        val labels = rows.mapNotNull { it.getChildAt(0) }
        val widest = labels.maxOfOrNull {
            it.measure(unspecified, unspecified)
            it.measuredWidth
        } ?: return
        labels.forEach { it.layoutParams = it.layoutParams.apply { width = widest } }
    }

    // ----------------------------------------------------------- PLACE page

    private fun buildPlacePage(): View {
        val message = ui.text("", color = Palette.BAD).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        placeNote = ui.text("", ui.smallPx, Palette.MUTED).apply { gravity = Gravity.CENTER }

        // A miniature screen: tap the corner the toast should use.
        val corner = ui.dp(48f)
        val screen = FrameLayout(this).apply {
            background = ui.box(
                BoxStyle(BoxColors(Palette.SKY, Palette.INK, Palette.SKY_LIGHT, Palette.SKY_SHADE))
            )
            val pad = ui.unit * 3
            setPadding(pad, pad, pad, pad)
            addView(
                ui.text("TOAST CORNER", ui.smallPx, Palette.INK),
                FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER)
            )
            ToastCorner.entries.forEach { value ->
                val pick = ui.button("", BoxStyle.TAB) { chooseCorner(value) }
                pick.contentDescription = value.label
                cornerButtons[value] = pick
                val gravity = (if (value.top) Gravity.TOP else Gravity.BOTTOM) or
                    (if (value.left) Gravity.LEFT else Gravity.RIGHT)
                addView(pick, FrameLayout.LayoutParams(corner, corner, gravity))
            }
        }

        val swipe = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                ui.text("SWIPE TO HIDE"),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ui.unit * 3 }
            )
            listOf(true to "ON", false to "OFF").forEach { (value, label) ->
                val pick = ui.button(label, BoxStyle.TAB) { chooseSwipe(value) }
                swipeButtons[value] = pick
                addView(pick, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ui.unit })
            }
        }

        val whichScreen = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                ui.text("SCREEN"),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ui.unit * 3 }
            )
            listOf(ToastScreen.TOP to "TOP", ToastScreen.BOTTOM to "BOTTOM").forEach { (value, label) ->
                val pick = ui.button(label, BoxStyle.TAB) { chooseScreen(value) }
                screenButtons[value] = pick
                addView(pick, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ui.unit })
            }
        }

        // SCREEN and SWIPE share a line when the window is wide enough for both.
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        whichScreen.measure(unspecified, unspecified)
        swipe.measure(unspecified, unspecified)
        val gap = ui.dp(32f)
        val oneLine =
            whichScreen.measuredWidth + gap + swipe.measuredWidth <= windowWidthPx - ui.dp(80f)
        val options = LinearLayout(this).apply {
            orientation = if (oneLine) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (oneLine) gravity = Gravity.CENTER else alignLabels(listOf(whichScreen, swipe))
            addView(whichScreen, LinearLayout.LayoutParams(WRAP, WRAP))
            addView(
                swipe,
                LinearLayout.LayoutParams(WRAP, WRAP).apply {
                    if (oneLine) marginStart = gap else topMargin = ui.dp(12f)
                }
            )
        }

        // The test toast goes where real ones will: the screen picked above.
        val test = ui.button("SHOW TEST TOAST") {
            if (!Settings.canDrawOverlays(this)) {
                message.text = "GRANT THE OVERLAY PERMISSION ON THE SETUP TAB FIRST."
                message.visibility = View.VISIBLE
            } else {
                message.visibility = View.GONE
                OverlayController.show(this)
            }
        }

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(
                screen,
                LinearLayout.LayoutParams(
                    min(ui.dp(300f), windowWidthPx - ui.dp(80f)), ui.dp(128f)
                )
            )
            addView(options, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(14f) })
            addView(placeNote, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(10f) })
            addView(test, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(14f) })
            addView(message, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(10f) })
        }
        refreshPlace()
        return page
    }

    // ----------------------------------------------------------- ABOUT page

    /** App name, version (from the installed package), the current year and the author. */
    private var checking = false
    private var updateDialog: AlertDialog? = null
    private var pendingApk: String? = null
    private val storageRequest = 101

    private fun checkRelease(version: String) {
        if (checking || pendingApk != null || updateDialog?.isShowing == true) return
        checking = true
        showBanner("CHECKING GITHUB...")
        Thread {
            val result = runCatching { latestRelease().takeIf { isNewerRelease(version, it.tag) } }
            runOnUiThread {
                checking = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                val release = result.getOrNull()
                when {
                    result.isFailure -> showBanner("COULD NOT CHECK GITHUB")
                    release == null -> showBanner("VERSION $version IS UP TO DATE")
                    release.apkUrl == null -> showBanner("UPDATE ${release.tag}: NO MATCHING APK")
                    else -> confirmDownload(version, release.tag, release.apkUrl)
                }
            }
        }.start()
    }

    private fun confirmDownload(version: String, tag: String, url: String) {
        updateDialog = AlertDialog.Builder(this)
            .setTitle("Update available")
            .setMessage("You have version $version. Download Better Notifier $tag to Downloads?")
            .setNegativeButton("Later", null)
            .setPositiveButton("Download") { _, _ ->
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                    checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                ) {
                    pendingApk = url
                    requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), storageRequest)
                } else {
                    downloadApk(url)
                }
            }
            .setOnDismissListener { updateDialog = null }
            .show()
    }

    override fun onDestroy() {
        updateDialog?.dismiss()
        if (isFinishing) PhonePairing.cancel()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != storageRequest) return
        val url = pendingApk ?: return
        pendingApk = null
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) downloadApk(url)
        else showBanner("DOWNLOAD CANCELLED")
    }

    private fun downloadApk(url: String) {
        runCatching {
            val name = url.substringAfterLast('/')
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(name)
                .setMimeType("application/vnd.android.package-archive")
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            getSystemService(DownloadManager::class.java)!!.enqueue(request)
        }.onSuccess { showBanner("DOWNLOAD QUEUED IN DOWNLOADS") }
            .onFailure { showBanner("COULD NOT START DOWNLOAD") }
    }

    private fun buildAboutPage(): View {
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (e: Exception) {
            "?"
        }
        val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        fun row(label: String, value: String) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(44f)
            addView(ui.text(label, ui.bodyPx, Palette.MUTED), LinearLayout.LayoutParams(ui.dp(130f), WRAP))
            addView(ui.text(value), LinearLayout.LayoutParams(WRAP, WRAP))
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        ui.text("BETTER NOTIFIER", ui.titlePx, Palette.INK),
                        LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = ui.dp(16f) }
                    )
                    addView(row("VERSION", version).apply {
                        addView(
                            ui.button("CHECK") { checkRelease(version) },
                            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ui.dp(20f) }
                        )
                    })
                    addView(row("YEAR", year.toString()))
                    addView(row("AUTHOR", "ilyKitzv"))
                    // The limit that matters most, said where people look for it.
                    addView(
                        ui.text("GOOD TO KNOW", ui.bodyPx, Palette.MUTED),
                        LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(20f) }
                    )
                    addView(
                        ui.text(
                            "BETTER NOTIFIER ONLY SEES NOTIFICATIONS. A CHAT CAN BE OPENED AND " +
                                "ANSWERED ONLY AFTER IT HAS SENT A NOTIFICATION SINCE THE APP " +
                                "LAST STARTED, AND ITS HISTORY IS WHAT ARRIVED THAT WAY - NOT " +
                                "THE WHOLE CHAT.",
                            ui.smallPx, Palette.INK
                        ),
                        LinearLayout.LayoutParams(min(ui.dp(420f), windowWidthPx - ui.dp(80f)), WRAP)
                            .apply { topMargin = ui.dp(8f) }
                    )
                },
                LinearLayout.LayoutParams(WRAP, WRAP)
            )
        }
    }

    // ----------------------------------------------------------- REPLY page

    /**
     * Five slots for the quick replies offered when a toast is tapped (saved as you type),
     * and how the reply view is shown: on one screen or split over both, and its opacity.
     */
    private fun buildReplyPage(): View {
        val saved = QuickReplies.load(this)
        val fields = ArrayList<android.widget.EditText>()
        fun save() = QuickReplies.save(this, fields.map { it.text.toString() })
        val fieldWidth = min(ui.dp(380f), windowWidthPx - ui.dp(140f))

        val replies = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(ui.text("QUICK REPLIES"), LinearLayout.LayoutParams(WRAP, WRAP))
            repeat(QuickReplies.MAX) { index ->
                val field = android.widget.EditText(context).apply {
                    setText(saved.getOrNull(index).orEmpty())
                    typeface = ui.font
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.bodyPx.toFloat())
                    setTextColor(Palette.INK)
                    setHintTextColor(Palette.CREAM_SHADE)
                    hint = "EMPTY"
                    includeFontPadding = false
                    isSingleLine = true
                    filters = arrayOf(android.text.InputFilter.LengthFilter(QuickReplies.MAX_LENGTH))
                    inputType = android.text.InputType.TYPE_CLASS_TEXT
                    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or
                        android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    background = ui.box(BoxStyle.FIELD)
                    minimumHeight = ui.dp(36f)
                    setPadding(ui.unit * 3, 0, ui.unit * 3, 0)
                    defaultFocusHighlightEnabled = false
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun afterTextChanged(s: android.text.Editable?) = save()
                    })
                }
                fields += field
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            ui.text("${index + 1}"),
                            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ui.unit * 3 }
                        )
                        addView(field, LinearLayout.LayoutParams(fieldWidth, WRAP))
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(6f) }
                )
            }
        }

        fun option(label: String, values: List<Pair<Boolean, String>>, into: MutableMap<Boolean, TextView>, onPick: (Boolean) -> Unit) =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(ui.text(label), LinearLayout.LayoutParams(WRAP, WRAP))
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        values.forEach { (value, name) ->
                            val pick = ui.button(name, BoxStyle.TAB) { onPick(value) }
                            into[value] = pick
                            addView(pick, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ui.unit })
                        }
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(8f) }
                )
            }

        // First on the page, so it is seen without scrolling.
        val shortcut = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // The button shortcut that opens the last conversation without a toast to tap.
            shortcutValue = ui.text("", ui.bodyPx, Palette.INK)
            shortcutSet = ui.button("SET", BoxStyle.TAB) {
                if (recordingShortcut) stopRecordingShortcut(save = false) else startRecordingShortcut()
            }
            shortcutStatus = ui.text("", ui.smallPx, Palette.MUTED)
            shortcutEnable = ui.button("OPEN SETTINGS", BoxStyle.TAB) { openAccessibilitySettings() }
            addView(ui.text("SHORTCUT TO LAST CHAT"), LinearLayout.LayoutParams(WRAP, WRAP))
            addView(shortcutValue, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(8f) })
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(shortcutSet, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ui.unit })
                    addView(
                        ui.button("CLEAR", BoxStyle.TAB) {
                            stopRecordingShortcut(save = false)
                            ReplyShortcut.save(context, emptyList())
                            Log.i(TAG, "Reply shortcut cleared")
                            refreshReply()
                        },
                        LinearLayout.LayoutParams(WRAP, WRAP)
                    )
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(8f) }
            )
            addView(shortcutStatus, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(12f) })
            addView(shortcutEnable, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(8f) })
        }

        replyNote = ui.text("", ui.smallPx, Palette.MUTED)
        val view = option("REPLY VIEW", listOf(false to "ONE SCREEN", true to "SPLIT"), replySplitButtons) {
            ReplySettings.setSplit(this, it)
            Log.i(TAG, "Reply view split set to $it")
            refreshReply()
        }
        val size = option("SIZE", listOf(false to "PANEL", true to "FULL SCREEN"), replyFillButtons) {
            ReplySettings.setFill(this, it)
            Log.i(TAG, "Reply view fills the screen set to $it")
            refreshReply()
        }
        val opacity = option("OPACITY", listOf(false to "80%", true to "100%"), replySolidButtons) {
            ReplySettings.setSolid(this, it)
            Log.i(TAG, "Reply view opacity set to ${if (it) "100%" else "80%"}")
            refreshReply()
        }
        val afterReply = option("READ NOTIFICATION", listOf(true to "CLEAR", false to "KEEP"), replyClearButtons) {
            ReplySettings.setClearAfterReply(this, it)
            Log.i(TAG, "Clear answered notification set to $it")
            refreshReply()
        }
        // SIZE on the left, OPACITY on the right, in the room under the quick replies.
        val look = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(size, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(opacity, LinearLayout.LayoutParams(WRAP, WRAP))
        }

        // Replies beside the other options when the window is wide enough, else stacked.
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        replies.measure(unspecified, unspecified)
        val gap = ui.dp(32f)
        val optionsWidth = ui.dp(300f)
        val width = replies.measuredWidth
        val sideBySide = width + gap + optionsWidth <= windowWidthPx - ui.dp(80f)
        fun below() = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ui.dp(12f) }
        val page = LinearLayout(this).apply {
            orientation = if (sideBySide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            // Both columns start at the top; stacked, the blocks are equally wide and share
            // an edge.
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            if (sideBySide) {
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(replies, LinearLayout.LayoutParams(MATCH, WRAP))
                        addView(look, below())
                    },
                    LinearLayout.LayoutParams(width, WRAP)
                )
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(shortcut, LinearLayout.LayoutParams(MATCH, WRAP))
                        addView(view, below())
                        addView(afterReply, below())
                    },
                    LinearLayout.LayoutParams(optionsWidth, WRAP).apply { marginStart = gap }
                )
            } else {
                addView(shortcut, LinearLayout.LayoutParams(width, WRAP))
                listOf(replies, view, look, afterReply).forEach {
                    addView(it, LinearLayout.LayoutParams(width, WRAP).apply { topMargin = ui.dp(20f) })
                }
            }
        }
        refreshReply()
        return page
    }

    private fun refreshReply() {
        if (!::shortcutValue.isInitialized) return
        val shortcut = ReplyShortcut.load(this)
        val serviceOn = ShortcutService.isEnabled(this)
        shortcutSet.isSelected = recordingShortcut
        shortcutSet.text = if (recordingShortcut) "CANCEL" else "SET"
        if (!recordingShortcut) shortcutValue.text = ReplyShortcut.label(shortcut)
        shortcutStatus.text = when {
            recordingShortcut ->
                "HOLD 1-${ReplyShortcut.MAX_KEYS} BUTTONS TOGETHER, THEN LET GO. BACK CANCELS."
            serviceOn ->
                "OPENS THE LAST CONVERSATION FROM ANYWHERE. PRESS AGAIN TO CLOSE IT.\n\nSHORTCUT SERVICE: ON"
            else ->
                "OPENS THE LAST CONVERSATION FROM ANYWHERE.\n\nSHORTCUT SERVICE: OFF. SWITCH ON " +
                    "\"BETTER NOTIFIER SHORTCUT\" IN ACCESSIBILITY SETTINGS."
        }
        shortcutEnable.visibility = if (serviceOn || recordingShortcut) View.GONE else View.VISIBLE
        val split = ReplySettings.isSplit(this)
        val solid = ReplySettings.isSolid(this)
        replySplitButtons.forEach { (value, button) -> button.isSelected = value == split }
        replySolidButtons.forEach { (value, button) -> button.isSelected = value == solid }
        val fill = ReplySettings.isFill(this)
        replyFillButtons.forEach { (value, button) -> button.isSelected = value == fill }
        val clear = ReplySettings.isClearAfterReply(this)
        replyClearButtons.forEach { (value, button) -> button.isSelected = value == clear }
        replyNote.text =
            "TAP A TOAST THAT SAYS \"TAP TO REPLY\" TO ANSWER IT.\n\n" +
            (if (split) "SPLIT: MESSAGES ON THE TOP SCREEN, KEYBOARD ON THE BOTTOM ONE."
            else "ONE SCREEN: EVERYTHING ON THE SCREEN THE TOAST IS ON.")
    }

    private fun chooseCorner(corner: ToastCorner) {
        ToastCorner.save(this, corner)
        Log.i(TAG, "Toast corner set to $corner")
        refreshPlace()
    }

    private fun chooseScreen(screen: ToastScreen) {
        ToastScreen.save(this, screen)
        Log.i(TAG, "Toast screen set to $screen")
        refreshPlace()
    }

    private fun chooseSwipe(enabled: Boolean) {
        ToastStyle.setSwipeEnabled(this, enabled)
        Log.i(TAG, "Swipe to hide set to $enabled")
        refreshPlace()
    }

    private fun refreshPlace() {
        val corner = ToastCorner.load(this)
        val swipe = ToastStyle.isSwipeEnabled(this)
        cornerButtons.forEach { (value, button) -> button.isSelected = value == corner }
        swipeButtons.forEach { (value, button) -> button.isSelected = value == swipe }
        val screen = ToastScreen.load(this)
        screenButtons.forEach { (value, button) -> button.isSelected = value == screen }
        val edge = if (corner.left) "LEFT" else "RIGHT"
        placeNote.text = when {
            swipe -> "DRAG THE TOAST TO THE $edge EDGE TO HIDE IT EARLY.\n" +
                "TAPS ON THE TOAST DO NOT REACH THE GAME."
            ToastStyle.isSolid(this) -> "NO SWIPE. TAPS ON THE TOAST STILL DO NOT REACH THE GAME,\n" +
                "BECAUSE OPACITY IS SET TO 100% ON THE STYLE TAB."
            else -> "NO SWIPE. TAPS PASS THROUGH THE TOAST TO THE GAME."
        }
    }

    private fun selectPage(index: Int) {
        if (index == PAGE_PLACE) refreshPlace()
        if (index == PAGE_PHONE) phonePage.refresh()
        currentPage = index
        pages.forEachIndexed { i, page -> page.visibility = if (i == index) View.VISIBLE else View.GONE }
        tabs.forEachIndexed { i, tab -> tab.isSelected = i == index }
        tabs[index].run {
            // Once laid out: bring the tab into view when the row scrolls.
            post { requestRectangleOnScreen(android.graphics.Rect(0, 0, width, height)) }
        }
        if (index == PAGE_APPS && !appsLoaded) loadApps()
    }

    // ----------------------------------------------------------- SETUP page

    private fun buildSetupPage(): View {
        permissionValue = ui.text("")
        accessValue = ui.text("")
        shortcutServiceValue = ui.text("")
        testButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        setupMessage = ui.text("", color = Palette.BAD).apply { visibility = View.GONE }
        displayInfo = ui.text("", ui.smallPx, Palette.MUTED)

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                statusRow("OVERLAY PERMISSION", permissionValue,
                    ui.button("OPEN SETTINGS") { openOverlaySettings() })
            )
            addView(
                statusRow("NOTIFICATION ACCESS", accessValue,
                    ui.button("OPEN SETTINGS") { openNotificationAccessSettings() })
            )
            addView(
                statusRow("SHORTCUT SERVICE (OPTIONAL)", shortcutServiceValue,
                    ui.button("OPEN SETTINGS") { openAccessibilitySettings() })
            )
            addView(rule())
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = ui.dp(56f)
                addView(ui.text("TEST TOAST ON"), LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(testButtons, LinearLayout.LayoutParams(WRAP, WRAP))
            })
            addView(setupMessage, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ui.dp(8f) })
            addView(displayInfo, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ui.dp(12f) })
        }
    }

    private fun statusRow(label: String, value: TextView, action: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = ui.dp(56f)
        addView(ui.text(label), LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(value, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ui.unit * 4 })
        addView(action, LinearLayout.LayoutParams(setupActionWidth(), WRAP))
    }

    /** Every button on SETUP is as wide as the widest one, so the column lines up. */
    private fun setupActionWidth(): Int {
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        return listOf("OPEN SETTINGS", "BOTTOM SCREEN").maxOf { label ->
            ui.button(label) {}.run {
                measure(unspecified, unspecified)
                measuredWidth
            }
        }
    }

    private fun rule() = View(this).apply {
        setBackgroundColor(Palette.CREAM_SHADE)
        layoutParams = LinearLayout.LayoutParams(MATCH, ui.unit).apply {
            topMargin = ui.dp(8f)
            bottomMargin = ui.dp(8f)
        }
    }

    private fun refreshSetup() {
        val granted = Settings.canDrawOverlays(this)
        Log.i(TAG, "Setup resumed. Overlay permission granted=$granted")

        permissionValue.text = if (granted) "GRANTED" else "MISSING"
        permissionValue.setTextColor(if (granted) Palette.GOOD else Palette.BAD)
        val access = NotificationRelayService.isEnabled(this)
        accessValue.text = if (access) "GRANTED" else "MISSING"
        accessValue.setTextColor(if (access) Palette.GOOD else Palette.BAD)
        // Only needed for the button shortcut set on the REPLY page.
        val shortcutOn = ShortcutService.isEnabled(this)
        shortcutServiceValue.text = if (shortcutOn) "ON" else "OFF"
        shortcutServiceValue.setTextColor(if (shortcutOn) Palette.GOOD else Palette.MUTED)
        if (granted) showSetupMessage(null)

        val displays = OverlayController.displays(this)
        testButtons.removeAllViews()
        displays.forEach { display ->
            val id = display.displayId
            testButtons.addView(
                ui.button(OverlayController.screenLabel(this, display)) {
                    if (!Settings.canDrawOverlays(this)) {
                        Log.w(TAG, "Local test pressed without overlay permission")
                        showSetupMessage("GRANT THE OVERLAY PERMISSION FIRST.")
                    } else {
                        Log.i(TAG, "Local test trigger (display $id)")
                        OverlayController.show(this, id)
                    }
                },
                LinearLayout.LayoutParams(setupActionWidth(), WRAP).apply { marginStart = ui.unit }
            )
        }
        displayInfo.text = displays.joinToString("\n") { display ->
            val mode = display.mode
            val sideways =
                display.rotation == Surface.ROTATION_90 || display.rotation == Surface.ROTATION_270
            val w = if (sideways) mode.physicalHeight else mode.physicalWidth
            val h = if (sideways) mode.physicalWidth else mode.physicalHeight
            "${OverlayController.screenLabel(this, display)}  ID ${display.displayId}  ${w}x$h"
        }
    }

    /** Where "Better Notifier shortcut" is switched on; the system offers no deeper link. */
    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: Exception) {
            Log.w(TAG, "Accessibility settings could not be opened", e)
        }
    }

    private fun showSetupMessage(message: String?) {
        setupMessage.text = message.orEmpty()
        setupMessage.visibility = if (message == null) View.GONE else View.VISIBLE
    }

    private fun openOverlaySettings() {
        val direct = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")
        )
        try {
            startActivity(direct)
        } catch (e: Exception) {
            Log.w(TAG, "Per-app overlay settings unavailable, opening the generic list", e)
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (e2: Exception) {
                Log.e(TAG, "Could not open overlay permission settings", e2)
                showSetupMessage("COULD NOT OPEN SETTINGS. ENABLE \"DISPLAY OVER OTHER APPS\" BY HAND.")
            }
        }
    }

    private fun openNotificationAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            Log.e(TAG, "Could not open notification access settings", e)
            showSetupMessage("COULD NOT OPEN SETTINGS. ENABLE NOTIFICATION ACCESS BY HAND.")
        }
    }

    // ------------------------------------------------------------ APPS page

    private class AppEntry(val packageName: String, val label: String, val icon: Drawable)

    private fun buildAppsPage(): View {
        appsCount = ui.text("", color = Palette.MUTED)
        appsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.text("SHOW TOASTS FROM"), LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(appsCount)
            })
            addView(
                ui.text(
                    "ONLY PICKED APPS SHOW TOASTS. NEEDS NOTIFICATION ACCESS (SETUP TAB).",
                    ui.smallPx, Palette.MUTED
                ),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ui.dp(8f) }
            )
            addView(rule())
            addView(appsList)
        }
    }

    private fun loadApps() {
        appsLoaded = true
        appsList.addView(ui.text("LOADING...", color = Palette.MUTED))
        updateAppsCount()
        Thread {
            val pm = packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val entries = pm.queryIntentActivities(launcher, 0)
                .asSequence()
                .map { it.activityInfo }
                .filter { it.packageName != packageName }
                .distinctBy { it.packageName }
                .map {
                    AppEntry(
                        it.packageName,
                        it.applicationInfo.loadLabel(pm).toString(),
                        pixelate(resources, it.applicationInfo.loadIcon(pm), ICON_GRID)
                    )
                }
                .sortedBy { it.label.lowercase() }
                .toList()
            runOnUiThread { if (!isDestroyed) showApps(entries) }
        }.start()
    }

    private fun showApps(entries: List<AppEntry>) {
        appsList.removeAllViews()
        if (entries.isEmpty()) {
            appsList.addView(ui.text("NO APPS FOUND.", color = Palette.MUTED))
            return
        }
        val columns = if (wide) 2 else 1
        entries.chunked(columns).forEach { chunk ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { line.addView(appRow(it), LinearLayout.LayoutParams(0, WRAP, 1f)) }
            repeat(columns - chunk.size) {
                line.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
            }
            appsList.addView(line)
        }
    }

    private fun appRow(entry: AppEntry): View {
        val box = CheckBoxDrawable(ui.unit).apply { checked = entry.packageName in selectedApps }
        val iconSize = ICON_GRID * (ui.dp(36f) / ICON_GRID).coerceAtLeast(1)
        val gap = ui.unit * 2

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.box(BoxStyle.ROW)
            minimumHeight = ui.dp(52f)
            setPadding(gap, gap, gap, gap)
            isFocusable = true
            isClickable = true
            defaultFocusHighlightEnabled = false
            addView(ImageView(context).apply { setImageDrawable(box) })
            addView(
                ImageView(context).apply { setImageDrawable(entry.icon) },
                LinearLayout.LayoutParams(iconSize, iconSize).apply { marginStart = gap }
            )
            addView(
                ui.text(entry.label).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = gap }
            )
            setOnClickListener {
                box.checked = !box.checked
                if (box.checked) selectedApps += entry.packageName else selectedApps -= entry.packageName
                AppSelection.save(this@MainActivity, selectedApps)
                updateAppsCount()
            }
        }
    }

    private fun updateAppsCount() {
        appsCount.text = "${selectedApps.size} PICKED"
    }

    // ----------------------------------------------------------- STYLE page

    private fun buildStylePage(): View {
        previewWidth = min(ui.dp(280f), windowWidthPx - ui.dp(80f))
        val sideBySide = previewWidth * 2 + ui.dp(120f) <= windowWidthPx
        val message = ui.text("", color = Palette.BAD).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        styleNote = ui.text("", ui.smallPx, Palette.MUTED).apply { gravity = Gravity.CENTER }

        // Each option holds the real toast card, so the picker shows exactly what will appear.
        fun option(style: ToastStyle, label: String) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val holder = FrameLayout(context)
            previewHolders[style] = holder
            addView(holder, LinearLayout.LayoutParams(previewWidth, WRAP))
            val pick = ui.button(label, BoxStyle.TAB) { chooseStyle(style) }
            styleButtons[style] = pick
            addView(pick, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(12f) })
        }

        fun <T> choice(label: String, values: List<Pair<T, String>>, into: MutableMap<T, TextView>, onPick: (T) -> Unit) =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.text(label), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ui.unit * 3 })
                values.forEach { (value, name) ->
                    val pick = ui.button(name, BoxStyle.TAB) { onPick(value) }
                    into[value] = pick
                    addView(pick, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ui.unit })
                }
            }

        fun row(vararg items: View, labelled: Boolean = false) = LinearLayout(this).apply {
            orientation = if (sideBySide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (labelled && !sideBySide) {
                alignLabels(items.filterIsInstance<LinearLayout>())
            } else {
                gravity = Gravity.CENTER
            }
            items.forEachIndexed { index, item ->
                addView(
                    item,
                    LinearLayout.LayoutParams(WRAP, WRAP).apply {
                        if (index == 0) return@apply
                        if (sideBySide) marginStart = ui.dp(32f) else topMargin = ui.dp(12f)
                    }
                )
            }
        }

        val icon = choice(
            "ICON",
            listOf(ToastIcon.BUBBLE to "BUBBLE", ToastIcon.APP to "APP", ToastIcon.SENDER to "SENDER"),
            iconButtons
        ) { chooseIcon(it) }
        val opacity = choice("OPACITY", listOf(false to "80%", true to "100%"), opacityButtons) {
            chooseSolid(it)
        }

        val theme = choice(
            "THEME",
            listOf(ToastTheme.DARK to "DARK", ToastTheme.LIGHT to "LIGHT"),
            themeButtons
        ) { chooseTheme(it) }

        val test = ui.button("SHOW TEST TOAST") {
            if (!Settings.canDrawOverlays(this)) {
                message.text = "GRANT THE OVERLAY PERMISSION ON THE SETUP TAB FIRST."
                message.visibility = View.VISIBLE
            } else {
                message.visibility = View.GONE
                OverlayController.show(this)
            }
        }

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(
                row(option(ToastStyle.MODERN, "MODERN"), option(ToastStyle.RETRO, "RETRO")),
                LinearLayout.LayoutParams(WRAP, WRAP)
            )
            addView(row(theme, icon, opacity, labelled = true), LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(14f) })
            addView(styleNote, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(10f) })
            addView(test, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(14f) })
            addView(message, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(10f) })
        }
        refreshStyle()
        return page
    }

    private fun chooseStyle(style: ToastStyle) {
        ToastStyle.save(this, style)
        Log.i(TAG, "Toast style set to $style")
        refreshStyle()
    }

    private fun chooseSolid(solid: Boolean) {
        ToastStyle.setSolid(this, solid)
        Log.i(TAG, "Toast opacity set to ${if (solid) "100%" else "80%"}")
        refreshStyle()
    }

    private fun chooseTheme(theme: ToastTheme) {
        ToastTheme.save(this, theme)
        Log.i(TAG, "Toast theme set to $theme")
        refreshStyle()
    }

    private fun chooseIcon(icon: ToastIcon) {
        ToastIcon.save(this, icon)
        Log.i(TAG, "Toast icon set to $icon")
        refreshStyle()
    }

    private fun refreshStyle() {
        val current = ToastStyle.load(this)
        val solid = ToastStyle.isSolid(this)
        val icon = ToastIcon.load(this)
        styleButtons.forEach { (style, button) -> button.isSelected = style == current }
        opacityButtons.forEach { (value, button) -> button.isSelected = value == solid }
        iconButtons.forEach { (value, button) -> button.isSelected = value == icon }
        val theme = ToastTheme.load(this)
        themeButtons.forEach { (value, button) -> button.isSelected = value == theme }

        // Rebuild the previews so they show the chosen icon.
        previewHolders.forEach { (style, holder) ->
            holder.removeAllViews()
            val preview = OverlayController.buildCard(this, style)
            preview.setOnClickListener { chooseStyle(style) }
            holder.addView(preview, FrameLayout.LayoutParams(previewWidth, WRAP))
        }

        val iconLine = when (icon) {
            ToastIcon.BUBBLE -> "ICON: ALWAYS THE CHAT BUBBLE."
            ToastIcon.APP -> "ICON: THE APP THAT SENT THE NOTIFICATION."
            ToastIcon.SENDER -> "ICON: AVATAR OR SERVER PICTURE WHEN THE APP SENDS ONE, ELSE THE APP."
        }
        val opacityLine = if (solid) {
"100%: SOLID TOAST. TAPS ON IT NEVER REACH THE GAME."
        } else {
"80%: SLIGHTLY SEE-THROUGH."
        }
        styleNote.text = "THEME: SHARED BY MODERN AND RETRO.\n$iconLine\n$opacityLine"
    }

    @Suppress("DEPRECATION")
    private fun currentDisplayId(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.displayId ?: Display.DEFAULT_DISPLAY
        } else {
            windowManager.defaultDisplay.displayId
        }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val PAGE_APPS = 1
        const val PAGE_PLACE = 3
        const val PAGE_PHONE = 5
        const val ICON_GRID = 16
        const val STATE_PAGE = "page"
    }
}
