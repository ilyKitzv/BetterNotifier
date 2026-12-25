package com.handheldnotify.phone

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.handheldnotify.NotificationRelayService
import com.handheldnotify.ui.BoxStyle
import com.handheldnotify.ui.Palette
import com.handheldnotify.ui.PixelUi

/** The PHONE page: pair a phone, choose when it is told that the console is charged. */
internal class PhonePage(
    private val activity: Activity,
    private val ui: PixelUi,
    private val windowWidth: Int,
    private val showBanner: (String) -> Unit,
) {
    private val store = PhoneStore(activity)
    private val room = windowWidth - ui.dp(60f) // inside the panel

    private val status = ui.text("")
    private val batteryLine = ui.text("", ui.smallPx, Palette.MUTED)
    private val warning = ui.text("", ui.smallPx, Palette.BAD)
    private val pairButton = ui.button("PAIR A PHONE") {
        if (PhonePairing.link != null) PhonePairing.cancel() else startPairing()
    }
    private val pasteButton = ui.button("PASTE CODE", BoxStyle.TAB) { askForCode() }
    private val unpairButton = ui.button("UNPAIR", BoxStyle.TAB) { confirmUnpair() }
    private val testButton = ui.button("SEND TEST", BoxStyle.TAB) {
        showBanner("SENDING...")
        PhonePairing.test(activity)
    }
    private val enabledButtons = listOf(true to "ON", false to "OFF").associate { (value, label) ->
        value to ui.button(label, BoxStyle.TAB) {
            store.isEnabled = value
            store.phase = ChargePhase.IDLE
            ChargeMonitor.refresh()
            refresh()
        }
    }
    private val checkButtons = listOf(true to "ON", false to "OFF").associate { (value, label) ->
        value to ui.button(label, BoxStyle.TAB) {
            store.isCheckEnabled = value
            BatteryCheck.refresh()
            refresh()
        }
    }
    private val checkRow = row("CHECK FROM PHONE", checkButtons.values)
    private val thresholdButtons = THRESHOLDS.associateWith { value ->
        ui.button("$value%", BoxStyle.TAB) {
            ChargeMonitor.setThreshold(activity, value)
            refresh()
        }
    }
    private val settings = column()
    private val lead = ui.text("GET A MESSAGE ON YOUR PHONE WHEN THIS CONSOLE IS CHARGED.")
    /** How pairing works, shown while there is no phone to set anything for. */
    private val intro = LinearLayout(activity)
    private val qr = ImageView(activity).apply { contentDescription = "Pairing code" }
    private val steps = ui.text("", ui.smallPx, Palette.INK)
    private val timeLeft = ui.text("", ui.smallPx, Palette.MUTED)
    private val note = ui.text(
        "WORKS WITH IPHONE AND ANDROID. ONLY THE BATTERY LEVEL AND THE NAME OF THIS " +
            "CONSOLE ARE SHARED - NEVER YOUR NOTIFICATIONS.",
        ui.smallPx, Palette.MUTED
    )
    private val buttons = line(listOf(pairButton, pasteButton, testButton, unpairButton))
    private val main = column()
    private val pairing = column()
    /** Share the height that is left over when the page fills the screen. */
    private val springs = List(3) { View(activity) }
    /** All settings fit on one line: a wide, low screen, which the paired page fills. */
    private var fills = false
    private val root = LinearLayout(activity).apply { gravity = Gravity.CENTER }
    private var shownLink: String? = null

    private val tick = object : Runnable {
        override fun run() {
            if (PhonePairing.link == null) return
            val left = PhonePairing.secondsLeft
            timeLeft.text = "CODE EXPIRES IN %d:%02d".format(left / 60, left % 60)
            pairing.postDelayed(this, 1000)
        }
    }

    val view: View = build()

    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private fun row(label: String, buttons: Collection<TextView>) = column().apply {
        addView(ui.text(label), size())
        addView(line(buttons), size(8f))
    }

    private fun line(buttons: Collection<View>) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        buttons.forEach { addView(it, size()) }
        share(this, false)
    }

    /** Buttons as wide as their text; [whole]: the rest of the width is shared among them. */
    private fun share(line: LinearLayout, whole: Boolean) {
        for (index in 0 until line.childCount) {
            line.getChildAt(index).layoutParams =
                LinearLayout.LayoutParams(WRAP, WRAP, if (whole) 1f else 0f)
                    .apply { if (index > 0) marginStart = ui.unit }
        }
    }

    private fun size(top: Float = 0f, width: Int = WRAP) =
        LinearLayout.LayoutParams(width, WRAP).apply { topMargin = ui.dp(top) }

    /** Cards beside each other on a wide screen; otherwise rows, with the title before the text. */
    private fun buildIntro() {
        val gap = ui.unit * 2
        val padding = ui.unit * 4
        // Every glyph is as wide as the text size, so this is 20 characters on a line.
        val wide = (room - gap * (INTRO.size - 1)) / INTRO.size - padding * 2 >= ui.bodyPx * 20
        intro.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        INTRO.forEachIndexed { index, (name, text) ->
            val title = ui.text("${index + 1}. $name")
            val card = LinearLayout(activity).apply {
                background = ui.box(BoxStyle.FIELD)
                setPadding(padding, padding, padding, padding)
                if (wide) {
                    orientation = LinearLayout.VERTICAL
                    addView(title, size())
                    addView(ui.text(text, color = Palette.MUTED), size(12f, MATCH))
                } else {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(title, size(width = ui.bodyPx * 9))
                    addView(
                        ui.text(text, ui.smallPx, Palette.MUTED),
                        LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = padding }
                    )
                }
            }
            intro.addView(
                card,
                if (wide) LinearLayout.LayoutParams(0, MATCH, 1f).apply {
                    if (index > 0) marginStart = gap
                } else LinearLayout.LayoutParams(MATCH, 0, 1f).apply {
                    if (index > 0) topMargin = gap
                }
            )
        }
    }

    private fun build(): View {
        buildIntro()
        settings.apply {
            // Next to each other when they fit, so the page needs no scrolling on a low screen.
            val gap = ui.dp(32f)
            val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            val rows = listOf(
                row("TELL MY PHONE WHEN CHARGED", enabledButtons.values),
                checkRow,
                row("CHARGED MEANS", thresholdButtons.values)
            )
            rows.forEach { it.measure(unspecified, unspecified) }
            fills = rows.sumOf { it.measuredWidth } + gap * (rows.size - 1) <= room
            var line = LinearLayout(activity)
            var left = 0
            rows.forEach { row ->
                val width = row.measuredWidth
                if (width > left) {
                    line = LinearLayout(activity)
                    addView(line, size(16f, if (fills) MATCH else WRAP))
                    left = room
                }
                line.addView(row, size().apply {
                    if (fills) weight = 1f
                    if (line.childCount > 0) marginStart = gap
                })
                left -= width + gap
                if (fills) {
                    // Never narrower than its buttons, which then share what is added.
                    row.minimumWidth = width
                    val buttons = row.getChildAt(1) as LinearLayout
                    buttons.layoutParams = size(8f, MATCH)
                    share(buttons, true)
                }
            }
        }
        main.apply {
            addView(status, size())
            addView(batteryLine, size(8f))
            addView(warning, size(8f))
            addView(lead, size(16f, MATCH))
            // Takes the height that is left over, as the springs do when it is hidden.
            addView(intro, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = ui.dp(12f) })
            addView(springs[0], LinearLayout.LayoutParams(0, 0, 1f))
            addView(buttons, size(12f))
            addView(springs[1], LinearLayout.LayoutParams(0, 0, 1f))
            addView(steps, size(16f))
            addView(settings, size())
            addView(springs[2], LinearLayout.LayoutParams(0, 0, 1f))
            addView(note, size(16f))
        }
        pairing.apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(qr, size())
            addView(timeLeft, size(8f))
        }
        root.addView(main, size())
        root.addView(pairing, size())
        refresh()
        return root
    }

    /**
     * Puts the code beside the buttons and steps when both fit, so that nothing needed for
     * pairing is below the edge of the screen. Otherwise the code comes first, on top.
     */
    private fun arrange(codeWidth: Int) {
        val gap = ui.dp(20f)
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        buttons.measure(unspecified, unspecified)
        val beside = codeWidth > 0 && buttons.measuredWidth + gap + codeWidth <= room
        val textWidth = minOf(ui.dp(420f), if (beside) room - gap - codeWidth else room)
        val introShown = intro.visibility == View.VISIBLE
        val fill = introShown || (fills && settings.visibility == View.VISIBLE)
        listOf(warning, steps, note).forEach {
            it.layoutParams = it.layoutParams.apply { width = if (fill) MATCH else textWidth }
        }
        listOf(buttons, settings).forEach {
            it.layoutParams = it.layoutParams.apply { width = if (fill) MATCH else WRAP }
        }
        share(buttons, fill)
        springs.forEach { it.visibility = shown(fill && !introShown) }
        main.layoutParams = main.layoutParams.apply {
            width = if (fill) MATCH else WRAP
            height = if (fill) MATCH else WRAP
        }
        root.orientation = if (beside) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        pairing.layoutParams = size().apply {
            if (beside) marginStart = gap else bottomMargin = gap
        }
        // Only the code moves: the button that has the focus stays where it is.
        val place = if (beside) 1 else 0
        if (root.indexOfChild(pairing) != place) {
            root.removeView(pairing)
            root.addView(pairing, place)
        }
    }

    fun refresh() {
        val paired = store.isPaired
        val gone = store.isGone
        val link = PhonePairing.link
        status.text = when {
            gone -> "PHONE: PAIR AGAIN"
            paired -> "PHONE: PAIRED"
            else -> "PHONE: NOT PAIRED"
        }
        status.setTextColor(if (gone) Palette.BAD else if (paired) Palette.GOOD else Palette.INK)
        batteryLine.text = ChargeMonitor.current(activity)?.let {
            "BATTERY ${it.percent}%, ${if (it.full) "FULL" else if (it.plugged) "PLUGGED IN" else "ON BATTERY"}"
        }.orEmpty()
        warning.text = when {
            gone -> "THE PHONE NO LONGER ACCEPTS MESSAGES FROM THIS CONSOLE."
            paired && !NotificationRelayService.isEnabled(activity) ->
                "NEEDS NOTIFICATION ACCESS (SETUP TAB) TO WATCH THE BATTERY IN THE BACKGROUND."
            else -> ""
        }
        warning.visibility = shown(warning.text.isNotEmpty())
        pairButton.text = if (link != null) "CANCEL" else if (paired) "PAIR ANOTHER" else "PAIR A PHONE"
        // While a code is on screen, only what pairing needs.
        pasteButton.visibility = shown(link != null)
        steps.visibility = shown(link != null)
        testButton.visibility = shown(paired && !gone && link == null)
        unpairButton.visibility = shown(paired && link == null)
        settings.visibility = shown(paired && !gone && link == null)
        intro.visibility = shown((!paired || gone) && link == null)
        lead.visibility = intro.visibility
        val enabled = store.isEnabled
        enabledButtons.forEach { (value, button) -> button.isSelected = value == enabled }
        val threshold = store.threshold
        thresholdButtons.forEach { (value, button) -> button.isSelected = value == threshold }
        val check = store.isCheckEnabled
        checkButtons.forEach { (value, button) -> button.isSelected = value == check }
        checkRow.visibility = shown(store.batteryPort != 0)

        pairing.visibility = shown(link != null)
        pairing.removeCallbacks(tick)
        if (link != null) {
            if (link != shownLink) qr.setImageDrawable(draw(QrCode.encode(link)))
            steps.text = "1. SCAN WITH THE PHONE'S CAMERA AND OPEN THE PAGE.\n" +
                "2. FOLLOW THE STEPS THERE.\n" +
                if (PhonePairing.hasNetwork) "THE PHONE MUST BE ON THE SAME WI-FI."
                else "NO WI-FI HERE: COPY THE CODE ON THE PHONE AND PASTE IT HERE."
            tick.run()
        }
        shownLink = link
        arrange(if (link != null) qr.drawable.intrinsicWidth else 0)
    }

    private fun shown(yes: Boolean) = if (yes) View.VISIBLE else View.GONE

    private fun startPairing() {
        try {
            PhonePairing.start(activity)
        } catch (e: Exception) {
            android.util.Log.e(com.handheldnotify.TAG, "Pairing could not start", e)
            showBanner("COULD NOT START PAIRING")
        }
    }

    /** One bitmap pixel per module, scaled up by whole numbers so the edges stay sharp. */
    private fun draw(code: QrCode): BitmapDrawable {
        val side = code.size + QUIET * 2
        val scale = maxOf(3, minOf(ui.dp(260f), windowWidth - ui.dp(100f)) / side)
        val pixels = IntArray(side * side) { index ->
            val row = index / side - QUIET
            val col = index % side - QUIET
            val dark = row in 0 until code.size && col in 0 until code.size && code.dark[row][col]
            if (dark) Color.BLACK else Color.WHITE
        }
        val small = Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888)
        val big = Bitmap.createScaledBitmap(small, side * scale, side * scale, false)
        return BitmapDrawable(activity.resources, big).apply {
            // The bitmap is already in screen pixels.
            setTargetDensity(activity.resources.displayMetrics)
            big.density = activity.resources.displayMetrics.densityDpi
        }
    }

    private fun askForCode() {
        val field = EditText(activity).apply {
            hint = "Code from the phone"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
        }
        AlertDialog.Builder(activity)
            .setTitle("Paste the code from your phone")
            .setView(field)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Pair") { _, _ ->
                if (!PhonePairing.paste(field.text.toString())) showBanner("THAT CODE DOES NOT MATCH")
            }
            .show()
    }

    private fun confirmUnpair() {
        AlertDialog.Builder(activity)
            .setTitle("Unpair the phone?")
            .setMessage("Its address and keys are deleted from this console.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Unpair") { _, _ -> PhonePairing.unpair(activity) }
            .show()
    }

    private companion object {
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val QUIET = 4
        val THRESHOLDS = listOf(80, 90, 95, 100)
        val INTRO = listOf(
            "SCAN" to "PRESS THE BUTTON BELOW AND SCAN THE CODE WITH THE PHONE'S CAMERA.",
            "ALLOW" to "TURN ON NOTIFICATIONS ON THE PAGE. IPHONE: ADD IT TO THE HOME SCREEN FIRST.",
            "SEND" to "CHOOSE \"SEND TO THE CONSOLE\" ON THE SAME WI-FI. A TEST MESSAGE ARRIVES."
        )
    }
}
