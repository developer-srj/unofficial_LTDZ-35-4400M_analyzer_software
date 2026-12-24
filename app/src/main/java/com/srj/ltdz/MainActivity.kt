package com.srj.ltdz

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.srj.ltdz.core.Calibration
import com.srj.ltdz.core.Field
import com.srj.ltdz.core.FreqRange
import com.srj.ltdz.core.FreqUnit
import com.srj.ltdz.core.Language
import com.srj.ltdz.core.Menu
import com.srj.ltdz.core.Panel
import com.srj.ltdz.core.Presets
import com.srj.ltdz.core.Scale
import com.srj.ltdz.core.Settings
import com.srj.ltdz.core.SimBoard
import com.srj.ltdz.core.SweepParams
import com.srj.ltdz.core.Theme
import com.srj.ltdz.core.ThemeId
import com.srj.ltdz.core.Trace
import com.srj.ltdz.core.Translator
import com.srj.ltdz.core.ViewStyle
import com.srj.ltdz.core.Worker
import com.srj.ltdz.core.WorkerEvent
import com.srj.ltdz.core.WorkerSource
import com.srj.ltdz.ui.KnobView
import com.srj.ltdz.ui.RadialDotMenuView
import com.srj.ltdz.ui.RadialOption
import com.srj.ltdz.ui.SpectrumCanvasView
import com.srj.ltdz.usb.UsbPortInfo
import com.srj.ltdz.usb.UsbSerialManager
import java.io.File
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class MainActivity : Activity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var density = 1f

    private lateinit var settings: Settings
    private lateinit var translator: Translator
    private lateinit var theme: Theme
    private lateinit var usbManager: UsbSerialManager
    private var calibration: Calibration = Calibration.standard()

    private var ports: List<UsbPortInfo> = emptyList()
    private var worker: Worker? = null
    private var workerSource: WorkerSource? = null
    private var pendingStartAfterPermission: UsbDevice? = null
    private var pendingGeneratorAfterPermission: Boolean = false

    private var running = false
    private var genOn = false
    private var genMhz = 100.0
    private var startMhz = 35.0
    private var stopMhz = 4400.0
    private var points = 438

    private var rawTrace: Trace? = null
    private var appliedParams: SweepParams? = null
    private var scale: Scale? = null
    private val readings = ArrayDeque<Int>()
    private var lastSweepDoneNs: Long? = null
    private var sweepSecs: Float? = null

    private var openTab: Menu? = null
    private var markerMhz: Double? = null

    private var statusText = ""
    private var failed = false

    private val pinchApplyRunnable = Runnable { applyChangedParams() }
    private val hideSystemBarsRunnable = Runnable { hideSystemBarsNow() }

    // Views
    private lateinit var rootFrame: FrameLayout
    private lateinit var spectrumView: SpectrumCanvasView

    private lateinit var floatingPanel: LinearLayout
    private lateinit var panelTitle: TextView
    private lateinit var panelCloseBtn: Button
    private lateinit var panelScroll: ScrollView
    private lateinit var panelBody: LinearLayout
    private lateinit var spanKnob: KnobView
    private lateinit var actionDotMenu: RadialDotMenuView
    private lateinit var tabsDotMenu: RadialDotMenuView

    private val inlineFieldInputs = HashMap<Field, EditText>()
    private var genReadingLabel: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        density = resources.displayMetrics.density

        settings = Settings.load(this)
        translator = Translator.fromAssets(this, settings.effectiveLanguage())
        theme = settings.theme.theme()
        calibration = loadCalibration()

        startMhz = settings.startHz.toDouble() / 1e6
        stopMhz = settings.stopHz.toDouble() / 1e6
        points = maxOf(settings.points, SweepParams.minPoints(settings.startHz, settings.stopHz))

        usbManager = UsbSerialManager(
            context = this,
            onDevicesChanged = { mainHandler.post { onUsbDevicesChanged() } },
            onPermissionResult = { device, granted -> mainHandler.post { onUsbPermissionResult(device, granted) } },
        )
        usbManager.register()
        refreshPorts(autoSelect = settings.port == null)

        handleUsbIntent(intent)

        statusText = tr("Ready")
        buildRootUi()
        setContentView(rootFrame)
        applySystemBars()
        rebuildAllUi()
        syncSpectrumView()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleUsbIntent(intent)
    }

    private fun handleUsbIntent(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        } ?: return
        refreshPorts(autoSelect = false)
        val match = ports.firstOrNull { it.device.deviceId == device.deviceId }
        if (match != null) {
            settings.port = match.id
            settings.save(this)
            statusText = "${tr("Auto-detected")}: ${match.displayName()}"
            failed = false
            Toast.makeText(this, statusText, Toast.LENGTH_SHORT).show()
            if (::rootFrame.isInitialized) {
                rebuildAllUi()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        scheduleHideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            scheduleHideSystemBars()
        }
    }

    override fun onPause() {
        super.onPause()
        if (genOn) {
            worker?.generatorOff()
            genOn = false
            statusText = tr("Stopped")
            updateStatusView()
            syncSpectrumView()
            rebuildFloatingPanel()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(pinchApplyRunnable)
        mainHandler.removeCallbacks(hideSystemBarsRunnable)
        usbManager.unregister()
        worker?.close()
        worker = null
        super.onDestroy()
    }

    private fun dp(v: Float): Int = (v * density).roundToInt()

    private fun tr(key: String): String = translator.tr(key)

    private fun loadCalibration(): Calibration {
        val file = File(filesDir, CALIBRATION_FILENAME)
        if (file.exists()) {
            val loaded = try {
                Calibration.fromToml(file.readText(Charsets.UTF_8))
            } catch (_: Exception) {
                null
            }
            if (loaded != null) return loaded
        }
        return Calibration.standard()
    }

    private fun scheduleHideSystemBars() {
        mainHandler.removeCallbacks(hideSystemBarsRunnable)
        mainHandler.postDelayed(hideSystemBarsRunnable, 2000L)
    }

    private fun hideSystemBarsNow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_FULLSCREEN
        }
    }

    private fun applySystemBars() {
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.TRANSPARENT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val light = theme.id == ThemeId.LIGHT
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
        }
        scheduleHideSystemBars()
    }

    private fun buildRootUi() {
        rootFrame = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            // Keep edge-to-edge full screen; system bars auto-hide after 2 seconds.
            setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    insets.isVisible(WindowInsets.Type.statusBars())
                ) {
                    scheduleHideSystemBars()
                }
                insets
            }
        }

        // Full-screen spectrum chart fills 100% of the screen.
        spectrumView = SpectrumCanvasView(this).apply {
            onPinchZoom = { scaleFactor, focusFraction -> handlePinchZoom(scaleFactor, focusFraction) }
        }
        rootFrame.addView(
            spectrumView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        // Floating settings panel at right edge.
        floatingPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dp(10f).toFloat()
            visibility = View.GONE
            isClickable = true
            isFocusable = true
        }

        val panelHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(8f), dp(8f), dp(6f))
        }
        panelTitle = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
        }
        panelHeader.addView(panelTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        panelCloseBtn = makeButton("✕", theme.keyFill(), theme.text, textSp = 15f, bold = true, minWidthDp = 38f, minHeightDp = 38f) {
            closeFloatingPanel()
        }
        panelHeader.addView(panelCloseBtn, LinearLayout.LayoutParams(dp(38f), dp(38f)))
        floatingPanel.addView(
            panelHeader,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        panelScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
        }
        panelBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(4f), dp(12f), dp(14f))
        }
        panelScroll.addView(panelBody)
        floatingPanel.addView(
            panelScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        rootFrame.addView(
            floatingPanel,
            FrameLayout.LayoutParams(dp(278f), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(32f)
                rightMargin = dp(8f)
                bottomMargin = dp(58f)
            },
        )

        // Movable floating Action Dot (hold to open half-circle: MAX, MIN, CLR, Run/Stop).
        actionDotMenu = RadialDotMenuView(this).apply {
            dotLabel = ""
            if (settings.actionDotX in 0f..1f && settings.actionDotY in 0f..1f) {
                setNormalizedPosition(settings.actionDotX, settings.actionDotY)
            } else {
                defaultFracX = 0.955f
                defaultFracY = 0.88f
            }
            onSelect = { opt ->
                when (opt.id) {
                    "max" -> {
                        settings.showMaxHold = !settings.showMaxHold
                        settings.save(this@MainActivity)
                        rebuildUpperRight()
                        if (openTab == Menu.TRACE) rebuildFloatingPanel()
                        syncSpectrumView()
                    }
                    "min" -> {
                        settings.showMinHold = !settings.showMinHold
                        settings.save(this@MainActivity)
                        rebuildUpperRight()
                        if (openTab == Menu.TRACE) rebuildFloatingPanel()
                        syncSpectrumView()
                    }
                    "clr" -> {
                        rawTrace?.clearHold()
                        syncSpectrumView()
                        Toast.makeText(this@MainActivity, tr("Clear hold"), Toast.LENGTH_SHORT).show()
                    }
                    "run" -> toggleSweep()
                }
            }
            onPositionChanged = { fx, fy ->
                settings.actionDotX = fx
                settings.actionDotY = fy
                settings.save(this@MainActivity)
            }
        }
        rootFrame.addView(
            actionDotMenu,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        // Movable floating Top Tabs Dot (hugged to far left edge; hold to fan out tabs).
        tabsDotMenu = RadialDotMenuView(this).apply {
            dotLabel = "☰"
            if (settings.tabsDotX in 0f..1f && settings.tabsDotY in 0f..1f) {
                setNormalizedPosition(settings.tabsDotX, settings.tabsDotY)
            } else {
                defaultFracX = 0.03f
                defaultFracY = 0.24f
            }
            onSelect = { opt ->
                val chosen = Menu.entries.firstOrNull { it.name == opt.id }
                if (chosen != null) {
                    toggleTab(chosen)
                }
            }
            onPositionChanged = { fx, fy ->
                settings.tabsDotX = fx
                settings.tabsDotY = fy
                settings.save(this@MainActivity)
            }
        }
        rootFrame.addView(
            tabsDotMenu,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        spanKnob = KnobView(this).apply {
            onTurn = { clicks -> adjustSpanByClicks(clicks) }
        }
    }

    private fun makeKeyDrawable(fillColor: Int, radiusDp: Float = 6f, strokeColor: Int? = null): RippleDrawable {
        val bg = GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) {
                setStroke(dp(1f), strokeColor)
            }
        }
        val rippleColor = Theme.withAlpha(Theme.contrastText(fillColor), 48)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), bg, null)
    }

    private fun makeButton(
        text: String,
        fillColor: Int,
        textColor: Int,
        textSp: Float = 12.5f,
        bold: Boolean = false,
        allCaps: Boolean = false,
        minWidthDp: Float = 0f,
        minHeightDp: Float = 40f,
        radiusDp: Float = 6f,
        onClick: () -> Unit,
    ): Button = Button(this).apply {
        this.text = text
        isAllCaps = allCaps
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
        setTextColor(textColor)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        background = makeKeyDrawable(fillColor, radiusDp)
        minWidth = dp(minWidthDp)
        minimumWidth = dp(minWidthDp)
        minHeight = dp(minHeightDp)
        minimumHeight = dp(minHeightDp)
        setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
        stateListAnimator = null
        elevation = 0f
        setOnClickListener { onClick() }
    }

    private fun hideSoftKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        currentFocus?.let { imm?.hideSoftInputFromWindow(it.windowToken, 0) }
        currentFocus?.clearFocus()
    }

    private fun toggleTab(tab: Menu) {
        if (openTab == tab) {
            closeFloatingPanel()
        } else {
            hideSoftKeyboard()
            openTab = tab
            rebuildTopBar()
            rebuildFloatingPanel()
        }
    }

    private fun closeFloatingPanel() {
        hideSoftKeyboard()
        openTab = null
        floatingPanel.visibility = View.GONE
        rebuildTopBar()
    }

    private fun rebuildAllUi() {
        rootFrame.setBackgroundColor(theme.background)
        spectrumView.setBackgroundColor(theme.background)
        spanKnob.theme = theme

        val panelBg = GradientDrawable().apply {
            setColor(Theme.withAlpha(theme.panel, 244))
            cornerRadius = dp(10f).toFloat()
            setStroke(dp(1f), theme.separator())
        }
        floatingPanel.background = panelBg

        panelTitle.setTextColor(theme.text)
        panelCloseBtn.background = makeKeyDrawable(theme.keyFill(), 8f)
        panelCloseBtn.setTextColor(theme.text)

        actionDotMenu.theme = theme
        tabsDotMenu.theme = theme

        rebuildTopBar()
        rebuildUpperRight()
        rebuildFloatingPanel()
        updateStatusView()
        syncSpectrumView()
        applySystemBars()
    }

    private fun rebuildTopBar() {
        tabsDotMenu.theme = theme
        tabsDotMenu.dotAccentColor = if (openTab != null) theme.accent else theme.textDim
        tabsDotMenu.options = Menu.entries.map { m ->
            RadialOption(
                id = m.name,
                label = if (m == Menu.SYSTEM) "SYS" else tr(m.labelKey),
                active = openTab == m,
                activeColor = theme.accent,
            )
        }
    }

    private fun rebuildUpperRight() {
        actionDotMenu.theme = theme
        actionDotMenu.dotAccentColor = if (running) Theme.STOP_RED else Theme.SWEEP_GREEN
        actionDotMenu.options = listOf(
            RadialOption(
                id = "max",
                label = "▲MAX",
                active = settings.showMaxHold,
                activeColor = theme.marker,
                badgeColor = theme.marker,
            ),
            RadialOption(
                id = "min",
                label = "▼MIN",
                active = settings.showMinHold,
                activeColor = theme.traceSecondary,
                badgeColor = theme.traceSecondary,
            ),
            RadialOption(
                id = "clr",
                label = "↺CLR",
                active = false,
            ),
            RadialOption(
                id = "run",
                label = if (running) "■Stop" else "▶Run",
                active = true,
                activeColor = if (running) Theme.STOP_RED else Theme.SWEEP_GREEN,
            ),
        )
    }

    private fun updateStatusView() {
        if (failed && statusText.isNotEmpty()) {
            Toast.makeText(this, statusText, Toast.LENGTH_LONG).show()
        }
    }

    private fun syncSpectrumView() {
        val raw = rawTrace
        val cal = calibration
        val activeScale = if (raw != null && raw.filledCount() > 0) {
            val shown = raw.mapped { v -> cal.rawToDbm(v.toDouble()).toFloat() }
            val loHi = shown.holdRange(settings.showMaxHold, settings.showMinHold) ?: (0f to 1f)
            val next = if (settings.scaleAuto) {
                scale?.follow(loHi.first, loHi.second) ?: Scale.fit(loHi.first, loHi.second, SpectrumCanvasView.ROWS)
            } else {
                Scale(settings.scaleTop, settings.scaleDiv, SpectrumCanvasView.ROWS)
            }
            scale = next
            next
        } else {
            scale
        }

        spectrumView.theme = theme
        spectrumView.style = settings.style
        spectrumView.translator = translator
        spectrumView.rawTrace = raw
        spectrumView.calibration = cal
        spectrumView.scale = activeScale
        spectrumView.showMaxHold = settings.showMaxHold
        spectrumView.showMinHold = settings.showMinHold
        spectrumView.averaging = settings.averaging
        spectrumView.sweepSecs = sweepSecs
        spectrumView.markerIndex = markerIndex()
        spectrumView.generatorOn = genOn
        spectrumView.generatorFreqMhz = genMhz
        spectrumView.readings = readings
        spectrumView.invalidate()
    }

    private fun rebuildFloatingPanel() {
        val tab = openTab
        if (tab == null) {
            floatingPanel.visibility = View.GONE
            return
        }
        floatingPanel.visibility = View.VISIBLE
        panelTitle.text = tr(tab.labelKey)
        panelBody.removeAllViews()
        inlineFieldInputs.clear()
        genReadingLabel = null

        val keyFill = theme.keyFill()

        when (tab) {
            Menu.FREQ -> {
                addInlineField(Field.CENTER)
                addInlineField(Field.START)
                addInlineField(Field.STOP)
                addPanelButton(tr("Full range"), keyFill, theme.text) {
                    setRange(FreqRange(Panel.MIN_MHZ, Panel.MAX_MHZ))
                    applyChangedParams()
                    onRangeUpdated()
                }
                addPanelButton(tr("Marker to center"), keyFill, theme.text) {
                    markerMhz?.let { m ->
                        setRange(currentRange().withCenter(m))
                        applyChangedParams()
                        onRangeUpdated()
                    }
                }
            }
            Menu.SPAN -> {
                addInlineField(Field.SPAN)

                // Dedicated Span Adjuster section (moved here as requested)
                addSectionLabel("Span Adjuster")
                val knobCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(8f), dp(10f), dp(8f), dp(10f))
                    background = GradientDrawable().apply {
                        setColor(theme.background)
                        cornerRadius = dp(8f).toFloat()
                        setStroke(dp(1f), theme.separator())
                    }
                }
                (spanKnob.parent as? ViewGroup)?.removeView(spanKnob)
                knobCard.addView(spanKnob, LinearLayout.LayoutParams(dp(92f), dp(92f)).apply { bottomMargin = dp(8f) })

                val pmRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                val minusBtn = makeButton("−", keyFill, theme.text, textSp = 18f, bold = true, minHeightDp = 42f) {
                    adjustSpanByClicks(-1)
                }
                val plusBtn = makeButton("+", keyFill, theme.text, textSp = 18f, bold = true, minHeightDp = 42f) {
                    adjustSpanByClicks(1)
                }
                pmRow.addView(minusBtn, LinearLayout.LayoutParams(0, dp(42f), 1f).apply { rightMargin = dp(8f) })
                pmRow.addView(plusBtn, LinearLayout.LayoutParams(0, dp(42f), 1f))
                knobCard.addView(pmRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                panelBody.addView(
                    knobCard,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(10f)
                    },
                )

                val zoomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val ziBtn = makeButton(tr("Zoom in"), keyFill, theme.text, textSp = 12.5f, bold = true, minHeightDp = 42f) {
                    val r = currentRange()
                    setRange(r.withSpan(r.span() / 2.0))
                    applyChangedParams()
                    onRangeUpdated()
                }
                val zoBtn = makeButton(tr("Zoom out"), keyFill, theme.text, textSp = 12.5f, bold = true, minHeightDp = 42f) {
                    val r = currentRange()
                    setRange(r.withSpan(r.span() * 2.0))
                    applyChangedParams()
                    onRangeUpdated()
                }
                zoomRow.addView(ziBtn, LinearLayout.LayoutParams(0, dp(42f), 1f).apply { rightMargin = dp(6f) })
                zoomRow.addView(zoBtn, LinearLayout.LayoutParams(0, dp(42f), 1f))
                panelBody.addView(
                    zoomRow,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8f)
                    },
                )

                addPanelButton(tr("Full range"), keyFill, theme.text) {
                    setRange(FreqRange(Panel.MIN_MHZ, Panel.MAX_MHZ))
                    applyChangedParams()
                    onRangeUpdated()
                }
            }
            Menu.AMPT -> {
                addToggleButton(tr("Auto scale"), settings.scaleAuto) {
                    settings.scaleAuto = !settings.scaleAuto
                    scale = null
                    settings.save(this)
                    rebuildFloatingPanel()
                    syncSpectrumView()
                }
                addInlineField(Field.REF_LEVEL)
                addInlineField(Field.SCALE_DIV)
            }
            Menu.SWEEP -> {
                addToggleButton(if (running) tr("Stop") else tr("Run"), running) {
                    toggleSweep()
                }
                addInlineField(Field.POINTS)
                addSectionLabel(tr("Averaging"))
                val avgRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for ((idx, n) in listOf(1, 4, 16).withIndex()) {
                    val lbl = if (n == 1) tr("Off") else n.toString()
                    val on = settings.averaging == n
                    val b = makeButton(
                        lbl,
                        if (on) theme.accent else keyFill,
                        if (on) Theme.contrastText(theme.accent) else theme.text,
                        textSp = 12.5f,
                        bold = on,
                        minHeightDp = 40f,
                    ) {
                        settings.averaging = n
                        settings.save(this)
                        rebuildFloatingPanel()
                        syncSpectrumView()
                    }
                    avgRow.addView(
                        b,
                        LinearLayout.LayoutParams(0, dp(40f), 1f).apply {
                            if (idx < 2) rightMargin = dp(6f)
                        },
                    )
                }
                panelBody.addView(avgRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            Menu.TRACE -> {
                addToggleButton("▲ ${tr("Max hold")}", settings.showMaxHold, activeColor = theme.marker) {
                    settings.showMaxHold = !settings.showMaxHold
                    settings.save(this)
                    rebuildUpperRight()
                    rebuildFloatingPanel()
                    syncSpectrumView()
                }
                addToggleButton("▼ ${tr("Min hold")}", settings.showMinHold, activeColor = theme.traceSecondary) {
                    settings.showMinHold = !settings.showMinHold
                    settings.save(this)
                    rebuildUpperRight()
                    rebuildFloatingPanel()
                    syncSpectrumView()
                }
                addPanelButton("↺ ${tr("Clear hold")}", keyFill, theme.text) {
                    rawTrace?.clearHold()
                    syncSpectrumView()
                }
            }
            Menu.MARKER -> {
                addToggleButton(tr("Marker"), markerMhz != null) {
                    if (markerMhz != null) {
                        markerMhz = null
                    } else {
                        rawTrace?.peaks(1, 5)?.firstOrNull()?.let { p ->
                            markerMhz = rawTrace!!.freqMhz[p]
                        }
                    }
                    rebuildFloatingPanel()
                    syncSpectrumView()
                }
                addPanelButton(tr("Marker to center"), keyFill, theme.text) {
                    markerMhz?.let { m ->
                        setRange(currentRange().withCenter(m))
                        applyChangedParams()
                        onRangeUpdated()
                    }
                }
                addPanelButton(tr("Marker off"), keyFill, theme.text) {
                    markerMhz = null
                    rebuildFloatingPanel()
                    syncSpectrumView()
                }
            }
            Menu.PEAK -> {
                addPanelButton(tr("Peak search"), keyFill, theme.text) {
                    rawTrace?.peaks(1, 5)?.firstOrNull()?.let { p ->
                        markerMhz = rawTrace!!.freqMhz[p]
                    }
                    syncSpectrumView()
                }
                addPanelButton(tr("Next peak"), keyFill, theme.text) {
                    rawTrace?.let { t ->
                        val peaks = t.peaks(12, 5)
                        val cur = markerIndex()
                        val pos = if (cur != null) peaks.indexOfFirst { abs(it - cur) <= 5 } else -1
                        val next = if (pos >= 0) peaks.getOrNull(pos + 1) ?: peaks.firstOrNull() else peaks.firstOrNull()
                        if (next != null) markerMhz = t.freqMhz[next]
                    }
                    syncSpectrumView()
                }
                addPanelButton(tr("Marker to center"), keyFill, theme.text) {
                    markerMhz?.let { m ->
                        setRange(currentRange().withCenter(m))
                        applyChangedParams()
                        onRangeUpdated()
                    }
                }
            }
            Menu.GEN -> {
                addInlineField(Field.GEN_FREQ)
                addToggleButton(tr("Output"), genOn) {
                    toggleGenerator()
                }
                addSectionLabel(tr("Reading"))
                val readingTv = TextView(this).apply {
                    typeface = Typeface.MONOSPACE
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    setTextColor(theme.trace)
                    text = readings.peekLast()?.toString() ?: "-"
                    setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                }
                genReadingLabel = readingTv
                panelBody.addView(readingTv)
            }
            Menu.SYSTEM -> {
                addSectionLabel(tr("Port"))
                addPanelButton(currentPortLabel(), keyFill, theme.text) {
                    showPortPickerDialog()
                }
                addPanelButton(tr("Refresh ports"), keyFill, theme.text) {
                    refreshPorts(autoSelect = settings.port == null)
                    rebuildFloatingPanel()
                    updateStatusView()
                }
                addSectionLabel(tr("Style"))
                addChipGrid(ViewStyle.entries.map { s ->
                    Triple(tr(s.labelKey), settings.style == s) {
                        settings.style = s
                        settings.save(this)
                        rebuildFloatingPanel()
                        syncSpectrumView()
                    }
                })
                addSectionLabel(tr("Theme"))
                addChipGrid(ThemeId.entries.map { t ->
                    Triple(tr(t.labelKey), settings.theme == t) {
                        settings.theme = t
                        theme = t.theme()
                        settings.save(this)
                        rebuildAllUi()
                    }
                })
                addSectionLabel(tr("Presets"))
                addChipGrid(Presets.ALL.map { p ->
                    Triple(tr(p.labelKey), settings.style == p.style && settings.theme == p.theme) {
                        settings.style = p.style
                        settings.theme = p.theme
                        theme = p.theme.theme()
                        settings.save(this)
                        rebuildAllUi()
                    }
                })
                addPanelButton(tr("About"), keyFill, theme.text) {
                    showAboutDialog()
                }
            }
        }
    }

    private fun addSectionLabel(text: String) {
        val tv = TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.textDim)
            setPadding(dp(2f), dp(4f), 0, dp(3f))
        }
        panelBody.addView(tv)
    }

    private fun addPanelButton(text: String, fill: Int, fg: Int, onClick: () -> Unit) {
        val btn = makeButton(text, fill, fg, textSp = 12.5f, bold = true, minHeightDp = 42f, onClick = onClick)
        panelBody.addView(
            btn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42f)).apply {
                bottomMargin = dp(8f)
            },
        )
    }

    private fun addToggleButton(label: String, on: Boolean, activeColor: Int = theme.accent, onClick: () -> Unit) {
        val fill = if (on) activeColor else theme.keyFill()
        val fg = if (on) Theme.contrastText(activeColor) else theme.text
        val text = "$label  ·  ${if (on) tr("On") else tr("Off")}"
        addPanelButton(text, fill, fg, onClick)
    }

    private fun addChipGrid(items: List<Triple<String, Boolean, () -> Unit>>) {
        val keyFill = theme.keyFill()
        var i = 0
        while (i < items.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until 2) {
                if (i < items.size) {
                    val (label, active, action) = items[i++]
                    val fill = if (active) theme.accent else keyFill
                    val fg = if (active) Theme.contrastText(theme.accent) else theme.text
                    val b = makeButton(label, fill, fg, textSp = 11.5f, bold = active, minHeightDp = 38f, onClick = action)
                    row.addView(
                        b,
                        LinearLayout.LayoutParams(0, dp(38f), 1f).apply {
                            if (c == 0) rightMargin = dp(6f)
                        },
                    )
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, dp(38f), 1f))
                }
            }
            panelBody.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6f)
                },
            )
        }
    }

    private fun addInlineField(field: Field) {
        val unitSuffix = if (field.isFrequency) " (MHz)" else ""
        addSectionLabel("${tr(field.labelKey)}$unitSuffix")

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val input = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(theme.text)
            setHintTextColor(theme.textDim)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_NUMBER or
                InputType.TYPE_NUMBER_FLAG_DECIMAL or
                InputType.TYPE_NUMBER_FLAG_SIGNED
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            background = GradientDrawable().apply {
                setColor(theme.background)
                cornerRadius = dp(6f).toFloat()
                setStroke(dp(1f), theme.separator())
            }
            setText(formatEditableValue(field))
            setOnEditorActionListener { _, actionId, event ->
                val isEnter = actionId == EditorInfo.IME_ACTION_DONE ||
                    actionId == EditorInfo.IME_ACTION_GO ||
                    actionId == EditorInfo.IME_ACTION_SEND ||
                    (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                if (isEnter) {
                    applyInlineField(field, this, if (field.isFrequency) FreqUnit.MHZ else FreqUnit.NONE)
                    hideSoftKeyboard()
                    true
                } else {
                    false
                }
            }
        }
        inlineFieldInputs[field] = input

        row.addView(
            input,
            LinearLayout.LayoutParams(0, dp(42f), 1f).apply { rightMargin = dp(6f) },
        )

        val applyBtn = makeButton("✓", theme.accent, Theme.contrastText(theme.accent), textSp = 15f, bold = true, minWidthDp = 42f, minHeightDp = 42f) {
            applyInlineField(field, input, if (field.isFrequency) FreqUnit.MHZ else FreqUnit.NONE)
            hideSoftKeyboard()
        }
        row.addView(applyBtn, LinearLayout.LayoutParams(dp(42f), dp(42f)))
        panelBody.addView(
            row,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = if (field.isFrequency) dp(4f) else dp(10f)
            },
        )

        if (field.isFrequency) {
            val unitRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val units = listOf("GHz" to FreqUnit.GHZ, "MHz" to FreqUnit.MHZ, "kHz" to FreqUnit.KHZ)
            for ((idx, pair) in units.withIndex()) {
                val (lbl, unit) = pair
                val ub = makeButton(lbl, theme.keyFill(), theme.text, textSp = 11f, bold = true, minHeightDp = 32f) {
                    applyInlineField(field, input, unit)
                    hideSoftKeyboard()
                }
                unitRow.addView(
                    ub,
                    LinearLayout.LayoutParams(0, dp(32f), 1f).apply {
                        if (idx < units.lastIndex) rightMargin = dp(5f)
                    },
                )
            }
            panelBody.addView(
                unitRow,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10f)
                },
            )
        }
    }

    private fun formatEditableValue(field: Field): String =
        if (field == Field.POINTS) points.toString() else Panel.formatLevel(fieldValue(field))

    private fun applyInlineField(field: Field, input: EditText, unit: FreqUnit) {
        val rawText = input.text?.toString()?.trim().orEmpty()
        val n = rawText.toDoubleOrNull()
        if (n == null) {
            input.setText(formatEditableValue(field))
            return
        }
        val v = if (field.isFrequency) {
            when (unit) {
                FreqUnit.GHZ -> n * 1000.0
                FreqUnit.KHZ -> n / 1000.0
                FreqUnit.MHZ, FreqUnit.NONE -> n
            }
        } else {
            n
        }
        setField(field, v)
        applyChangedParams()
        onRangeUpdated()
    }

    private fun syncInlineFields() {
        for ((field, input) in inlineFieldInputs) {
            if (!input.hasFocus()) {
                input.setText(formatEditableValue(field))
            }
        }
    }

    private fun onRangeUpdated() {
        rebuildUpperRight()
        syncInlineFields()
        syncSpectrumView()
    }

    private fun adjustSpanByClicks(clicks: Int) {
        val r = currentRange()
        val step = Panel.knobStep(Field.SPAN, r, maxOf(settings.scaleDiv, scale?.perDiv ?: 0f))
        setRange(r.withSpan(r.span() + step * clicks.toDouble()))
        applyChangedParams()
        onRangeUpdated()
    }

    private fun handlePinchZoom(scaleFactor: Float, focusFraction: Float) {
        val r = currentRange()
        val oldSpan = r.span()
        val newSpan = (oldSpan / scaleFactor.toDouble()).coerceIn(Panel.MIN_SPAN_MHZ, Panel.MAX_MHZ - Panel.MIN_MHZ)
        val anchorMhz = r.start + oldSpan * focusFraction.toDouble()
        var newStart = anchorMhz - newSpan * focusFraction.toDouble()
        var newStop = newStart + newSpan
        if (newStart < Panel.MIN_MHZ) {
            newStart = Panel.MIN_MHZ
            newStop = (newStart + newSpan).coerceAtMost(Panel.MAX_MHZ)
        }
        if (newStop > Panel.MAX_MHZ) {
            newStop = Panel.MAX_MHZ
            newStart = (newStop - newSpan).coerceAtLeast(Panel.MIN_MHZ)
        }
        setRange(FreqRange(newStart, newStop))
        onRangeUpdated()
        mainHandler.removeCallbacks(pinchApplyRunnable)
        mainHandler.postDelayed(pinchApplyRunnable, 80L)
    }

    private fun currentRange(): FreqRange = FreqRange(startMhz, stopMhz)

    private fun setRange(r: FreqRange) {
        startMhz = r.start
        stopMhz = r.stop
        val minPts = SweepParams.minPoints((r.start * 1e6).roundToLong(), (r.stop * 1e6).roundToLong())
        points = maxOf(points, minPts)
    }

    private fun fieldValue(f: Field): Double {
        val r = currentRange()
        return when (f) {
            Field.CENTER -> r.center()
            Field.SPAN -> r.span()
            Field.START -> r.start
            Field.STOP -> r.stop
            Field.POINTS -> points.toDouble()
            Field.GEN_FREQ -> genMhz
            Field.REF_LEVEL -> (scale?.top ?: settings.scaleTop).toDouble()
            Field.SCALE_DIV -> (scale?.perDiv ?: settings.scaleDiv).toDouble()
        }
    }

    private fun setField(f: Field, v: Double) {
        val r = currentRange()
        when (f) {
            Field.CENTER -> setRange(r.withCenter(v))
            Field.SPAN -> setRange(r.withSpan(v))
            Field.START -> setRange(r.withStart(v))
            Field.STOP -> setRange(r.withStop(v))
            Field.GEN_FREQ -> {
                genMhz = v.coerceIn(Panel.MIN_MHZ, Panel.MAX_MHZ)
                if (genOn) {
                    worker?.generatorOn((genMhz * 1e6).roundToLong())
                    readings.clear()
                }
            }
            Field.POINTS -> {
                val minPts = SweepParams.minPoints((r.start * 1e6).roundToLong(), (r.stop * 1e6).roundToLong())
                points = v.roundToInt().coerceIn(minPts, 2001)
            }
            Field.REF_LEVEL, Field.SCALE_DIV -> {
                if (settings.scaleAuto) {
                    scale?.let {
                        settings.scaleTop = it.top
                        settings.scaleDiv = it.perDiv
                    }
                    settings.scaleAuto = false
                }
                if (f == Field.REF_LEVEL) {
                    settings.scaleTop = Panel.roundLevel(v)
                } else {
                    settings.scaleDiv = Panel.roundLevel(v).coerceAtLeast(0.1f)
                }
                settings.save(this)
                if (openTab == Menu.AMPT) {
                    rebuildFloatingPanel()
                }
            }
        }
    }

    private fun markerIndex(): Int? {
        val m = markerMhz ?: return null
        val t = rawTrace ?: return null
        val count = t.filledCount()
        if (count == 0) return null
        var best = 0
        var bestDiff = abs(t.freqMhz[0] - m)
        for (i in 1 until count) {
            val d = abs(t.freqMhz[i] - m)
            if (d < bestDiff) {
                bestDiff = d
                best = i
            }
        }
        return best
    }

    private fun buildPortChoices(): List<Pair<String, String>> {
        val list = ArrayList<Pair<String, String>>()
        for (p in ports) {
            list.add(p.id to p.displayName())
        }
        list.add(Settings.SIMULATOR_ID to tr("Simulator"))
        return list
    }

    private fun currentPortLabel(): String {
        val p = settings.port ?: return tr("No port selected")
        if (p == Settings.SIMULATOR_ID) return tr("Simulator")
        return ports.firstOrNull { it.id == p }?.displayName() ?: p
    }

    private fun showPortPickerDialog() {
        refreshPorts(autoSelect = false)
        val choices = buildPortChoices()
        val labels = choices.map { it.second }.toTypedArray()
        val checked = choices.indexOfFirst { it.first == settings.port }
        AlertDialog.Builder(this)
            .setTitle(tr("Port"))
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                settings.port = choices[which].first
                settings.save(this)
                failed = false
                statusText = tr("Ready")
                dialog.dismiss()
                rebuildAllUi()
            }
            .setNeutralButton(tr("Refresh ports")) { _, _ ->
                refreshPorts(autoSelect = settings.port == null)
                showPortPickerDialog()
            }
            .setNegativeButton(tr("Cancel"), null)
            .show()
    }

    private fun refreshPorts(autoSelect: Boolean) {
        ports = usbManager.listPorts()
        if (autoSelect && settings.port == null) {
            val suggested = usbManager.suggest(ports)
            if (suggested != null) {
                settings.port = suggested.id
            }
        }
    }

    private fun onUsbDevicesChanged() {
        val prev = settings.port
        refreshPorts(autoSelect = prev == null)
        if (prev != null && prev != Settings.SIMULATOR_ID && ports.none { it.id == prev }) {
            if (running || genOn) {
                worker?.close()
                worker = null
                workerSource = null
                running = false
                genOn = false
                statusText = tr("Stopped")
            }
        }
        rebuildAllUi()
    }

    private fun onUsbPermissionResult(device: UsbDevice, granted: Boolean) {
        val pendingGen = pendingGeneratorAfterPermission
        val expected = pendingStartAfterPermission
        pendingStartAfterPermission = null
        pendingGeneratorAfterPermission = false
        if (expected == null || expected.deviceId != device.deviceId) return

        if (granted) {
            failed = false
            if (pendingGen) {
                toggleGenerator()
            } else {
                toggleSweep()
            }
        } else {
            failed = true
            statusText = "${tr("Port")}: USB permission denied"
            updateStatusView()
        }
    }

    private fun currentParams(): Result<SweepParams> =
        SweepParams.create((startMhz * 1e6).roundToLong(), (stopMhz * 1e6).roundToLong(), points)

    private fun rememberParams(params: SweepParams) {
        settings.startHz = params.startHz
        settings.stopHz = params.stopHz
        settings.points = params.points
        settings.save(this)
    }

    private fun resolveSource(): WorkerSource? {
        val p = settings.port ?: return null
        if (p == Settings.SIMULATOR_ID) return WorkerSource.Simulator
        val info = ports.firstOrNull { it.id == p }
        return WorkerSource.Serial(p, info?.displayName() ?: p)
    }

    private fun ensureUsbPermissionIfNeeded(forGenerator: Boolean): Boolean {
        val source = resolveSource() ?: return false
        if (source is WorkerSource.Serial) {
            val info = ports.firstOrNull { it.id == source.id }
            if (info != null && !usbManager.hasPermission(info.device)) {
                pendingStartAfterPermission = info.device
                pendingGeneratorAfterPermission = forGenerator
                statusText = "Requesting USB permission..."
                failed = false
                updateStatusView()
                usbManager.requestPermission(info.device)
                return false
            }
        }
        return true
    }

    private fun ensureWorker(): Boolean {
        val source = resolveSource()
        if (source == null) {
            statusText = tr("Select a port first")
            failed = true
            updateStatusView()
            return false
        }
        if (workerSource != source || worker == null) {
            worker?.close()
            worker = Worker(
                source = source,
                openTransport = { src ->
                    when (src) {
                        WorkerSource.Simulator -> SimBoard()
                        is WorkerSource.Serial -> usbManager.openPort(src.id)
                    }
                },
                onEvent = { event -> mainHandler.post { handleWorkerEvent(event) } },
            )
            workerSource = source
        }
        return true
    }

    private fun toggleSweep() {
        if (running) {
            worker?.stop()
            return
        }
        val params = currentParams().getOrElse { err ->
            statusText = err.message ?: "invalid sweep parameters"
            failed = true
            updateStatusView()
            return
        }
        if (settings.port == null) {
            statusText = tr("Select a port first")
            failed = true
            updateStatusView()
            showPortPickerDialog()
            return
        }
        if (!ensureUsbPermissionIfNeeded(forGenerator = false)) return
        if (!ensureWorker()) return

        worker?.start(params)
        genOn = false
        appliedParams = params
        rememberParams(params)
        running = true
        failed = false
        statusText = tr("Sweeping")
        rebuildUpperRight()
        if (openTab == Menu.SWEEP || openTab == Menu.GEN) rebuildFloatingPanel()
        updateStatusView()
        syncSpectrumView()
    }

    private fun toggleGenerator() {
        if (genOn) {
            worker?.generatorOff()
            genOn = false
            statusText = tr("Stopped")
            rebuildUpperRight()
            rebuildFloatingPanel()
            updateStatusView()
            syncSpectrumView()
            return
        }
        if (settings.port == null) {
            statusText = tr("Select a port first")
            failed = true
            updateStatusView()
            showPortPickerDialog()
            return
        }
        if (!ensureUsbPermissionIfNeeded(forGenerator = true)) return
        if (!ensureWorker()) return

        worker?.generatorOn((genMhz * 1e6).roundToLong())
        running = false
        genOn = true
        failed = false
        readings.clear()
        statusText = tr("Generator")
        rebuildUpperRight()
        rebuildFloatingPanel()
        updateStatusView()
        syncSpectrumView()
    }

    private fun applyChangedParams() {
        if (!running) return
        val result = currentParams()
        result.onSuccess { params ->
            if (params != appliedParams) {
                worker?.start(params)
                appliedParams = params
                rememberParams(params)
                failed = false
                statusText = tr("Sweeping")
                updateStatusView()
            }
        }.onFailure { err ->
            statusText = err.message ?: "invalid parameters"
            failed = true
            updateStatusView()
        }
    }

    private fun handleWorkerEvent(event: WorkerEvent) {
        when (event) {
            is WorkerEvent.Progress -> {
                if (event.params != appliedParams) return
                val current = rawTrace
                val trace = if (current != null && current.params == event.params) {
                    current
                } else {
                    scale = null
                    sweepSecs = null
                    lastSweepDoneNs = null
                    Trace(event.params).also { rawTrace = it }
                }
                trace.apply(event.offset, event.samples, settings.averaging)
                syncSpectrumView()
            }
            is WorkerEvent.SweepDone -> {
                val now = System.nanoTime()
                lastSweepDoneNs?.let { prev ->
                    sweepSecs = (now - prev) / 1e9f
                }
                lastSweepDoneNs = now
                syncSpectrumView()
            }
            is WorkerEvent.Reading -> {
                readings.addLast(event.value)
                while (readings.size > 300) {
                    readings.pollFirst()
                }
                genReadingLabel?.text = event.value.toString()
                syncSpectrumView()
            }
            is WorkerEvent.Failed -> {
                running = false
                genOn = false
                failed = true
                worker?.close()
                worker = null
                workerSource = null
                statusText = translator.trArgs("Sweep failed: {reason}", "reason" to event.reason) +
                    " " + tr("If the board stays mute, unplug and replug the USB cable.")
                Toast.makeText(this, statusText, Toast.LENGTH_LONG).show()
                rebuildUpperRight()
                if (openTab == Menu.SWEEP || openTab == Menu.GEN) rebuildFloatingPanel()
                updateStatusView()
                syncSpectrumView()
            }
            WorkerEvent.Stopped -> {
                running = false
                genOn = false
                statusText = tr("Stopped")
                rebuildUpperRight()
                if (openTab == Menu.SWEEP || openTab == Menu.GEN) rebuildFloatingPanel()
                updateStatusView()
                syncSpectrumView()
            }
        }
    }

    private fun showAboutDialog() {
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(12f), dp(18f), dp(8f))
        }
        fun line(text: String, bold: Boolean = false, mono: Boolean = false, spSize: Float = 13f) {
            body.addView(TextView(this).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, spSize)
                typeface = when {
                    mono -> Typeface.MONOSPACE
                    bold -> Typeface.DEFAULT_BOLD
                    else -> Typeface.DEFAULT
                }
                setPadding(0, dp(2f), 0, dp(2f))
            })
        }

        fun addGithubLinkRow(label: String, subtitle: String, url: String) {
            val linkRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                background = makeKeyDrawable(theme.keyFill(), 8f)
                setOnClickListener {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (e: Exception) {
                        Toast.makeText(this@MainActivity, url, Toast.LENGTH_LONG).show()
                    }
                }
            }
            val icon = ImageView(this).apply {
                setImageResource(R.drawable.ic_github)
                setColorFilter(theme.text)
            }
            linkRow.addView(icon, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { rightMargin = dp(10f) })
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(theme.text)
            })
            col.addView(TextView(this).apply {
                text = subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(theme.textDim)
            })
            linkRow.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(
                linkRow,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6f)
                },
            )
        }

        line("LTDZ-35-4400M", bold = true, spSize = 18f)
        line("Version ${BuildConfig.VERSION_NAME}")
        line("Control software for LTDZ 35-4400M spectrum analyzer boards")
        line("")
        line("Created by developer_srj", bold = true, spSize = 13.5f)
        addGithubLinkRow(
            "unofficial_LTDZ-35-4400M_analyzer_software",
            "github.com/developer-srj/unofficial_LTDZ-35-4400M_analyzer_software",
            "https://github.com/developer-srj/unofficial_LTDZ-35-4400M_analyzer_software",
        )
        line("")
        line("Inspired by Pakespec", bold = true, spSize = 13f)
        addGithubLinkRow(
            "Pakespec (Rodrigo Feliciano / Pakequis)",
            "github.com/Pakequis/pakespec",
            "https://github.com/Pakequis/pakespec",
        )
        line("")
        line("Included USB serial drivers: WCH CH340/CH341/CH343/CH9102, Silicon Labs CP210x, FTDI, Prolific PL2303, CDC-ACM (STM32 VCP).", spSize = 11.5f)
        line("")
        val calFile = File(filesDir, CALIBRATION_FILENAME)
        line(
            if (calFile.exists()) "Calibration: custom ($CALIBRATION_FILENAME)"
            else "Calibration: built-in reference (5.30 counts/dB, 0 dBm @ 455.67)",
            spSize = 11.5f,
        )
        val calRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8f), 0, 0)
        }
        val importBtn = makeButton("Import calibration.toml", theme.keyFill(), theme.text, textSp = 12f, minHeightDp = 38f) {
            val pickIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            @Suppress("DEPRECATION")
            startActivityForResult(pickIntent, REQ_IMPORT_CALIBRATION)
        }
        calRow.addView(importBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38f)).apply { rightMargin = dp(8f) })
        if (calFile.exists()) {
            val resetBtn = makeButton("Reset calibration", theme.keyFill(), theme.text, textSp = 12f, minHeightDp = 38f) {
                calFile.delete()
                calibration = Calibration.standard()
                scale = null
                syncSpectrumView()
                Toast.makeText(this, "Reset to built-in calibration", Toast.LENGTH_SHORT).show()
            }
            calRow.addView(resetBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38f)))
        }
        body.addView(calRow)
        scroll.addView(body)

        AlertDialog.Builder(this)
            .setTitle("About LTDZ-35-4400M")
            .setView(scroll)
            .setPositiveButton("OK", null)
            .show()
    }

    @Deprecated("Uses platform startActivityForResult to stay zero-dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_IMPORT_CALIBRATION && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: return
                val parsed = Calibration.fromToml(text)
                if (parsed != null) {
                    File(filesDir, CALIBRATION_FILENAME).writeText(parsed.toToml(), Charsets.UTF_8)
                    calibration = parsed
                    scale = null
                    syncSpectrumView()
                    Toast.makeText(this, "Loaded custom calibration.toml", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Invalid calibration.toml format", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Error reading file: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        private const val CALIBRATION_FILENAME = "calibration.toml"
        private const val REQ_IMPORT_CALIBRATION = 1001
    }
}
