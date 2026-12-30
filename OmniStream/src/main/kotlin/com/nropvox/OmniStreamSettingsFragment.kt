package com.nropvox

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import com.lagradost.cloudstream3.utils.Coroutines.runOnMainThread
import okhttp3.Credentials

private const val RESOURCE_PACKAGE = "com.nropvox"

/**
 * OmniStream's settings in the style of StreamPlay's: a dark sheet of sections whose rows each open a dialog.
 * Plugin layouts inflate against the app's resources, so icons and backgrounds are set here from the plugin's own.
 */
class OmniStreamSettingsFragment(plugin: Plugin) : BottomSheetDialogFragment() {
    private val res = plugin.resources ?: throw Exception("Unable to access plugin resources")
    private lateinit var pixeldrainSummary: TextView
    private lateinit var sourcesSummary: TextView
    private lateinit var waitSummary: TextView
    private lateinit var pauseSummary: TextView
    private lateinit var filtersSummary: TextView
    private lateinit var homeSummary: TextView

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val view = inflate(inflater, "fragment_omnistream_settings", container)
        view.background = GradientDrawable().apply {
            setColor(SHEET)
            val r = dp(20f)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        view.find<View>("omniSettingsHandle").background = shape(0x33FFFFFF, 2f)

        sourcesSummary = dialogRow(view, "omniSources", "omni_ic_sources") { showSourcesDialog() }
        filtersSummary = dialogRow(view, "omniFilters", "omni_ic_filter") { showFiltersDialog() }
        homeSummary = dialogRow(view, "omniHome", "omni_ic_home") { showHomeDialog() }

        val pauseRow = view.find<View>("omniPauseRow")
        pauseRow.background = rowBackground()
        badge(view.find("omniPauseBadge"), view.find("omniPauseIcon"), "omni_ic_pause")
        pauseSummary = view.find("omniPauseSummary")
        pauseRow.setOnClickListener {
            OmniSettings.pauseFailing = !OmniSettings.pauseFailing
            refresh()
        }

        val waitRow = view.find<View>("omniWaitRow")
        waitRow.background = rowBackground()
        badge(view.find("omniWaitBadge"), view.find("omniWaitIcon"), "omni_ic_timer")
        waitSummary = view.find("omniWaitSummary")
        // Each tap moves to the next choice, so it needs no dialog.
        waitRow.setOnClickListener {
            val choices = OmniStreamParser.WAIT_SECONDS
            val next = choices[(choices.indexOf((OmniSettings.minWaitMs / 1_000).toInt()) + 1) % choices.size]
            OmniSettings.minWaitMs = next * 1_000L
            refresh()
        }

        pixeldrainSummary = dialogRow(view, "omniPixeldrain", "omni_ic_key") { showPixeldrainDialog() }
        refresh()
        return view
    }

    /** Dresses the row whose views are named [prefix]… and returns its summary line. */
    private fun dialogRow(view: View, prefix: String, iconName: String, open: () -> Unit): TextView {
        view.find<View>("${prefix}Row").apply {
            background = rowBackground()
            setOnClickListener { open() }
        }
        badge(view.find("${prefix}Badge"), view.find("${prefix}Icon"), iconName)
        view.find<ImageView>("${prefix}Chevron").setImageDrawable(icon("omni_ic_chevron", MUTED))
        return view.find("${prefix}Summary")
    }

    override fun onStart() {
        super.onStart()
        // The sheet's themed surface would show around the rounded top; open expanded so a TV shows every row.
        (view?.parent as? View)?.setBackgroundColor(Color.TRANSPARENT)
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    private fun refresh() {
        val key = OmniSettings.pixeldrainKey
        pixeldrainSummary.text = if (key.isEmpty()) "Not set · links play as an anonymous visitor" else "On · key ending ${key.takeLast(4)}"
        pixeldrainSummary.setTextColor(if (key.isEmpty()) MUTED else GREEN)
        val seconds = OmniSettings.minWaitMs / 1_000
        waitSummary.text = if (seconds * 1_000 == OmniStreamParser.MIN_MS) "$seconds seconds · finds the most links" else "$seconds seconds · starts sooner, fewer links"
        val enabled = OmniSourceList.names.count(OmniSettings::isEnabled)
        sourcesSummary.text = OmniSourceList.summary(enabled, OmniSourceList.names.size)
        sourcesSummary.setTextColor(if (enabled == 0) RED else MUTED)
        val paused = OmniSourceList.names.count(OmniSettings::isPaused)
        pauseSummary.text = when {
            !OmniSettings.pauseFailing -> "Off · every source is asked each time"
            paused > 0 -> "On · $paused paused right now, see Sources"
            else -> "On · skips one for an hour after ${OmniHealth.PAUSE_AFTER} failures in a row"
        }
        val filters = OmniSettings.filters
        filtersSummary.text = OmniLinkFilter.summary(filters)
        filtersSummary.setTextColor(if (filters.active) GREEN else MUTED)
        homeSummary.text = "${OmniHomeRows.rows.count(OmniSettings::isRowOn)} of ${OmniHomeRows.rows.size} on"
    }

    /** A row of [showListDialog]: a switch, or a value that each tap moves to its next choice. */
    private sealed interface Item {
        val label: String

        /** [detail] is the small second line, if there is anything to say. */
        class Toggle(override val label: String, val detail: String?, val isOn: () -> Boolean, val set: (Boolean) -> Unit) : Item
        class Choice(override val label: String, val value: () -> String, val next: () -> Unit) : Item
    }

    /** One switch per source, with how it has done so far. */
    private fun showSourcesDialog() {
        val health = OmniSettings.health
        val now = System.currentTimeMillis()
        showListDialog("Sources", "omni_ic_sources", OmniSourceList.groups.map { group ->
            group.title to group.sources.map { name ->
                Item.Toggle(name, OmniHealth.describe(health[name], now), { OmniSettings.isEnabled(name) }) { OmniSettings.setEnabled(listOf(name), it) }
            }
        }) { on, total -> OmniSourceList.summary(on, total) to if (on == 0) RED else MUTED }
    }

    private fun showHomeDialog() = showListDialog("Home rows", "omni_ic_home", listOf(null to OmniHomeRows.rows.map { row ->
        Item.Toggle(row.title, null, { OmniSettings.isRowOn(row) }) { OmniSettings.setRowOn(row, it) }
    })) { on, total -> (if (on == 0) "All off · ${OmniHomeRows.rows.first().title} stays" else "$on of $total on") to MUTED }

    private fun showFiltersDialog() {
        fun toggle(label: String, detail: String, isOn: (OmniLinkFilter.Rules) -> Boolean, set: OmniLinkFilter.Rules.(Boolean) -> OmniLinkFilter.Rules) =
            Item.Toggle(label, detail, { isOn(OmniSettings.filters) }) { OmniSettings.filters = OmniSettings.filters.set(it) }
        fun <T> List<T>.after(value: T) = this[(indexOf(value) + 1) % size]
        showListDialog("Link filters", "omni_ic_filter", listOf(
            "Hide" to listOf(
                toggle("CAM copies", "CAM, TS, TC and screeners", { it.hideCam }) { copy(hideCam = it) },
                toggle("AV1", "Older devices can't decode it smoothly", { it.hideAv1 }) { copy(hideAv1 = it) },
                toggle("Dolby Vision", "Can show wrong colours on screens without it", { it.hideDolbyVision }) { copy(hideDolbyVision = it) },
            ),
            "Limits" to listOf(
                Item.Choice("Highest resolution", { OmniLinkFilter.heightLabel(OmniSettings.filters.maxHeight) }) {
                    OmniSettings.filters = OmniSettings.filters.run { copy(maxHeight = OmniLinkFilter.HEIGHTS.after(maxHeight)) }
                },
                Item.Choice("Largest file", { OmniLinkFilter.sizeLabel(OmniSettings.filters.maxSizeGb) }) {
                    OmniSettings.filters = OmniSettings.filters.run { copy(maxSizeGb = OmniLinkFilter.SIZES_GB.after(maxSizeGb)) }
                },
            ),
        ), allButtons = false) { _, _ -> "Only links that say so are hidden" to MUTED }
    }

    /**
     * Rows under optional group titles, each saved as it is changed. [summary] turns the number of switches that are
     * on and their total into the line under the title; [allButtons] shows "All on" and "All off".
     */
    private fun showListDialog(
        title: String, iconName: String, groups: List<Pair<String?, List<Item>>>, allButtons: Boolean = true,
        summary: (on: Int, total: Int) -> Pair<String, Int>,
    ) {
        val context = requireContext()
        val view = inflate(LayoutInflater.from(context), "dialog_omnistream_sources", null)
        val dialog = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(view)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { if (isAdded) refresh() }
        }
        view.background = shape(DIALOG, 16f, stroke = 0x22FFFFFF)
        badge(view.find("omniSourcesDialogBadge"), view.find("omniSourcesDialogIcon"), iconName)
        view.find<TextView>("omniSourcesTitle").text = title

        val count = view.find<TextView>("omniSourcesCount")
        val list = view.find<LinearLayout>("omniSourcesList")
        val switches = LinkedHashMap<Item.Toggle, Switch>()
        fun showCount() {
            val (text, color) = summary(switches.values.count { it.isChecked }, switches.size)
            count.text = text
            count.setTextColor(color)
        }
        groups.forEach { (group, items) ->
            if (group != null) list.addView(TextView(context).apply {
                text = group
                isAllCaps = true
                letterSpacing = 0.08f
                textSize = 11f
                setTextColor(MUTED)
                setPadding(dp(8f).toInt(), dp(14f).toInt(), dp(8f).toInt(), dp(4f).toInt())
            })
            items.forEach { item ->
                val row = when (item) {
                    is Item.Toggle -> toggleRow(context, item).also { switch ->
                        switch.setOnClickListener {
                            item.set(switch.isChecked)
                            showCount()
                        }
                        switches[item] = switch
                    }
                    is Item.Choice -> choiceRow(context, item)
                }
                list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
        showCount()

        fun setAll(enabled: Boolean) {
            switches.forEach { (item, switch) ->
                item.set(enabled)
                switch.isChecked = enabled
            }
            showCount()
        }
        val allOn = view.find<TextView>("omniSourcesAllOn")
        val allOff = view.find<TextView>("omniSourcesAllOff")
        val done = view.find<TextView>("omniSourcesDone")
        listOf(allOn, allOff).forEach {
            it.visibility = if (allButtons) View.VISIBLE else View.GONE
            it.background = states(shape(Color.TRANSPARENT, 20f, stroke = INPUT_STROKE),
                pressed = shape(PRESSED, 20f, stroke = INPUT_STROKE), focused = shape(Color.TRANSPARENT, 20f, stroke = WHITE, strokeWidth = 2f))
        }
        done.background = states(shape(WHITE, 20f), pressed = shape(0xFFDDDDDD.toInt(), 20f), focused = shape(WHITE, 20f, stroke = ACCENT, strokeWidth = 3f))
        allOn.setOnClickListener { setAll(true) }
        allOff.setOnClickListener { setAll(false) }
        done.setOnClickListener { dialog.dismiss() }

        dialog.show()
        val metrics = context.resources.displayMetrics
        // The lists are longer than any screen, so they scroll between the fixed title and buttons.
        dialog.window?.setLayout(minOf(metrics.widthPixels - dp(32f).toInt(), dp(460f).toInt()), (metrics.heightPixels * 0.85f).toInt())
    }

    /** The whole row is the switch, so it is one tap target and one D-pad stop. */
    @SuppressLint("UseSwitchCompatOrMaterialCode")
    private fun toggleRow(context: Context, item: Item.Toggle) = Switch(context).apply {
        text = twoLines(item.label, item.detail)
        styleRow(this)
        val checked = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(checked, intArrayOf(BADGE_ICON, MUTED))
        trackTintList = ColorStateList(checked, intArrayOf(BADGE_ICON, MUTED))
        isChecked = item.isOn()
    }

    private fun choiceRow(context: Context, item: Item.Choice) = TextView(context).apply {
        text = twoLines(item.label, item.value())
        styleRow(this)
        isClickable = true
        setOnClickListener {
            item.next()
            text = twoLines(item.label, item.value())
        }
    }

    private fun styleRow(row: TextView) = row.apply {
        textSize = 15f
        setTextColor(WHITE)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(48f).toInt()
        setPadding(dp(8f).toInt(), dp(6f).toInt(), dp(8f).toInt(), dp(6f).toInt())
        isFocusable = true
        background = states(shape(Color.TRANSPARENT, 8f), pressed = shape(PRESSED, 8f), focused = shape(CARD, 8f, stroke = WHITE, strokeWidth = 2f))
    }

    private fun twoLines(label: String, detail: String?): CharSequence =
        if (detail == null) label
        else SpannableStringBuilder("$label\n$detail").apply {
            setSpan(RelativeSizeSpan(0.8f), label.length + 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(MUTED), label.length + 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

    private fun showPixeldrainDialog() {
        val context = requireContext()
        val view = inflate(LayoutInflater.from(context), "dialog_omnistream_pixeldrain", null)
        val dialog = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(view)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            @Suppress("DEPRECATION")
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setOnDismissListener { if (isAdded) refresh() }
        }
        view.background = shape(DIALOG, 16f, stroke = 0x22FFFFFF)
        badge(view.find("omniKeyBadge"), view.find("omniKeyIcon"), "omni_ic_key")

        val field = view.find<View>("omniKeyField")
        val input = view.find<EditText>("omniKeyInput")
        val status = view.find<TextView>("omniKeyStatus")
        val reveal = view.find<ImageView>("omniKeyReveal")
        val paste = view.find<ImageView>("omniKeyPaste")
        val remove = view.find<TextView>("omniKeyRemove")
        val check = view.find<TextView>("omniKeyCheck")
        val save = view.find<TextView>("omniKeySave")
        val link = view.find<TextView>("omniKeyLink")

        // The EditText takes focus, not the field around it, so the field outline follows it through `activated`.
        field.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_activated), shape(INPUT_FOCUSED, 8f, stroke = WHITE, strokeWidth = 2f))
            addState(intArrayOf(), shape(INPUT, 8f, stroke = INPUT_STROKE))
        }
        input.setOnFocusChangeListener { _, hasFocus -> field.isActivated = hasFocus }
        listOf(paste, reveal).forEach {
            it.background = states(shape(Color.TRANSPARENT, 20f), pressed = shape(0x22FFFFFF, 20f), focused = shape(0x33FFFFFF, 20f))
        }
        paste.setImageDrawable(icon("omni_ic_paste", MUTED))
        link.background = states(shape(Color.TRANSPARENT, 6f), pressed = shape(0x22FFFFFF, 6f), focused = shape(0x22FFFFFF, 6f))
        remove.background = states(shape(Color.TRANSPARENT, 20f), pressed = shape(0x22FF6B6B, 20f), focused = shape(0x33FF6B6B, 20f))
        check.background = states(shape(Color.TRANSPARENT, 20f, stroke = INPUT_STROKE),
            pressed = shape(PRESSED, 20f, stroke = INPUT_STROKE), focused = shape(Color.TRANSPARENT, 20f, stroke = WHITE, strokeWidth = 2f))
        save.background = states(shape(WHITE, 20f), pressed = shape(0xFFDDDDDD.toInt(), 20f), focused = shape(WHITE, 20f, stroke = ACCENT, strokeWidth = 3f))

        fun say(text: String, color: Int) {
            status.text = text
            status.setTextColor(color)
            status.visibility = View.VISIBLE
        }

        val saved = OmniSettings.pixeldrainKey
        input.setText(saved)
        input.setSelection(input.length())
        remove.visibility = if (saved.isEmpty()) View.GONE else View.VISIBLE
        input.doAfterTextChanged { status.visibility = View.GONE }

        var revealed = false
        fun showKey(show: Boolean) {
            revealed = show
            input.inputType = InputType.TYPE_CLASS_TEXT or
                if (show) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
            // Changing the input type resets the typeface.
            input.typeface = Typeface.MONOSPACE
            input.setSelection(input.length())
            reveal.setImageDrawable(icon(if (show) "omni_ic_visibility_off" else "omni_ic_visibility", MUTED))
            reveal.contentDescription = if (show) "Hide key" else "Show key"
        }
        showKey(false)
        reveal.setOnClickListener { showKey(!revealed) }

        paste.setOnClickListener {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
            if (text.isNullOrEmpty()) say("The clipboard is empty", MUTED)
            else {
                input.setText(text)
                input.setSelection(input.length())
            }
        }

        check.setOnClickListener {
            val key = input.text.toString().trim()
            if (key.isEmpty()) return@setOnClickListener say("Enter a key first", RED)
            say("Checking…", MUTED)
            check.isEnabled = false
            check.alpha = 0.5f
            ioSafe {
                val result = try {
                    val response = app.get("https://pixeldrain.com/api/user", headers = mapOf("Authorization" to Credentials.basic("", key)), timeout = 15L)
                    OmniStreamParser.pixeldrainKeyCheck(response.code, response.text)
                } catch (e: Exception) {
                    OmniStreamParser.KeyCheck(false, "Couldn't reach Pixeldrain, check your connection")
                }
                runOnMainThread {
                    check.isEnabled = true
                    check.alpha = 1f
                    // A result for a key that has since been edited would describe the wrong key.
                    if (dialog.isShowing && input.text.toString().trim() == key) say(result.message, if (result.valid) GREEN else RED)
                }
            }
        }

        link.setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://pixeldrain.com/user/api_keys")))
            } catch (e: Exception) {
                say("No browser here: open pixeldrain.com/user/api_keys on another device", MUTED)
            }
        }
        save.setOnClickListener {
            OmniSettings.pixeldrainKey = input.text.toString()
            dialog.dismiss()
        }
        remove.setOnClickListener {
            OmniSettings.pixeldrainKey = ""
            dialog.dismiss()
        }

        dialog.show()
        val width = minOf(context.resources.displayMetrics.widthPixels - dp(32f).toInt(), dp(460f).toInt())
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun badge(frame: View, icon: ImageView, name: String) {
        frame.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(BADGE)
        }
        icon.setImageDrawable(icon(name, BADGE_ICON))
    }

    @SuppressLint("DiscouragedApi")
    private fun identifier(name: String, type: String): Int =
        res.getIdentifier(name, type, RESOURCE_PACKAGE).takeIf { it != 0 } ?: throw Exception("Resource $type/$name not found")

    private fun inflate(inflater: LayoutInflater, layout: String, container: ViewGroup?): View =
        inflater.inflate(res.getLayout(identifier(layout, "layout")), container, false)

    private fun <T : View> View.find(name: String): T = findViewById(identifier(name, "id"))

    private fun icon(name: String, tint: Int): Drawable? =
        res.getDrawable(identifier(name, "drawable"), null)?.mutate()?.apply { setTint(tint) }

    private fun dp(value: Float) = value * resources.displayMetrics.density

    private fun shape(fill: Int, radius: Float, stroke: Int = 0, strokeWidth: Float = 1f) = GradientDrawable().apply {
        cornerRadius = dp(radius)
        setColor(fill)
        if (stroke != 0) setStroke(dp(strokeWidth).toInt(), stroke)
    }

    private fun rowBackground() =
        states(shape(CARD, 12f), pressed = shape(PRESSED, 12f), focused = shape(CARD, 12f, stroke = WHITE, strokeWidth = 2f))

    /** [normal], [pressed] while held and [focused] under a D-pad, like StreamPlay's rows. */
    private fun states(normal: Drawable, pressed: Drawable, focused: Drawable) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), focused)
        addState(intArrayOf(android.R.attr.state_pressed), pressed)
        addState(intArrayOf(), normal)
    }

    private companion object {
        val SHEET = 0xFF141414.toInt()
        val DIALOG = 0xFF1A1A1A.toInt()
        val CARD = 0xFF1E1E1E.toInt()
        val PRESSED = 0xFF2D2D2D.toInt()
        val INPUT = 0xFF1F1F1F.toInt()
        val INPUT_FOCUSED = 0xFF222222.toInt()
        val INPUT_STROKE = 0xFF3A3A3A.toInt()
        val WHITE = 0xFFFFFFFF.toInt()
        val MUTED = 0xFF888888.toInt()
        val GREEN = 0xFF5BC98C.toInt()
        val RED = 0xFFFF6B6B.toInt()
        val ACCENT = 0xFF7AA7FF.toInt()
        val BADGE = 0xFF164E4A.toInt()
        val BADGE_ICON = 0xFF5EEAD4.toInt()
    }
}
