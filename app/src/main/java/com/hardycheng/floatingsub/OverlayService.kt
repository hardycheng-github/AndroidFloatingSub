package com.hardycheng.floatingsub

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentCallbacks
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.hardycheng.floatingsub.databinding.OverlayControlsBinding
import com.hardycheng.floatingsub.databinding.OverlayHandleBinding
import com.hardycheng.floatingsub.databinding.OverlaySubtitleBinding
import kotlin.math.abs
import java.io.ByteArrayOutputStream

class OverlayService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { SubtitlePrefs(this) }
    private val bridge = MediaBridge.instance
    private lateinit var windowManager: WindowManager
    private lateinit var subtitleBinding: OverlaySubtitleBinding
    private lateinit var controlBinding: OverlayControlsBinding
    private lateinit var handleBinding: OverlayHandleBinding
    private lateinit var subtitleParams: WindowManager.LayoutParams
    private lateinit var panelParams: WindowManager.LayoutParams
    private lateinit var handleParams: WindowManager.LayoutParams
    private var cues: List<SubtitleCue> = emptyList()
    private var subtitlesVisible = true
    private var tempChinese = false
    private var controlsOpen = false
    private var started = false
    private var lastTapMs = 0L
    private var rendered = ""
    private var remainBucket = -1
    private var pausedBeforePress = false
    private var chromePosted = false
    private var preferredY = 0

    private val screenCallback = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            if (!this@OverlayService::subtitleBinding.isInitialized) {
                return
            }
            subtitleBinding.root.post { layoutChrome() }
        }

        override fun onLowMemory() = Unit
    }

    private val uiTick = object : Runnable {
        override fun run() {
            if (!started) {
                return
            }
            render()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        registerComponentCallbacks(screenCallback)
        startInForeground()
        val uriText = prefs.uri
        if (uriText.isNullOrBlank()) {
            stopSelf()
            return
        }
        try {
            cues = SrtParser.parse(readBytes(Uri.parse(uriText)))
        } catch (error: Exception) {
            Log.e(TAG, error.message ?: "load failed")
            toast(messageFor(error))
            stopSelf()
            return
        }
        preferredY = prefs.verticalPx(resources.displayMetrics.density)
        bridge.clock.offsetMs = prefs.offsetMs
        bridge.onUncontrollable = { toast(getString(R.string.cannot_control_player)) }
        windowManager = getSystemService(WindowManager::class.java)
        addWindows()
        if (!bridge.hasMedia()) {
            bridge.clock.userPlay(SystemClock.elapsedRealtime())
        }
        running = true
        sendBroadcast(Intent(ACTION_CHANGED).setPackage(packageName))
        started = true
        handler.post(uiTick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterComponentCallbacks(screenCallback)
        started = false
        running = false
        sendBroadcast(Intent(ACTION_CHANGED).setPackage(packageName))
        handler.removeCallbacks(uiTick)
        handler.removeCallbacks(clearTip)
        removeTip()
        if (bridge.onUncontrollable != null) {
            bridge.onUncontrollable = null
        }
        removeWindow(subtitleBindingOrNull())
        removeWindow(controlBindingOrNull())
        removeWindow(handleBindingOrNull())
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_sub)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_text))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun addWindows() {
        val density = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        val barW = barWidthPx(screenW, density)
        val panelW = panelWidthPx(screenW, density)
        val y = preferredY
        val inflater = LayoutInflater.from(this)
        subtitleBinding = OverlaySubtitleBinding.inflate(inflater)
        controlBinding = OverlayControlsBinding.inflate(inflater)
        handleBinding = OverlayHandleBinding.inflate(inflater)
        subtitleParams = overlayParams(
            width = barW,
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            flags = subtitleFlags(),
            y = y
        )
        panelParams = overlayParams(
            width = panelW,
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            y = y
        )
        handleParams = overlayParams(
            width = WindowManager.LayoutParams.WRAP_CONTENT,
            gravity = Gravity.BOTTOM or Gravity.END,
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            y = y
        )
        subtitleBinding.root.isClickable = true
        handleBinding.root.isClickable = true
        controlBinding.root.visibility = View.GONE
        windowManager.addView(subtitleBinding.root, subtitleParams)
        windowManager.addView(controlBinding.root, panelParams)
        windowManager.addView(handleBinding.root, handleParams)
        attachGesture(subtitleBinding.root, onClick = { togglePlayback() })
        attachDrag(handleBinding.root)
        subtitleBinding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> requestChrome() }
        controlBinding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> requestChrome() }
        bindAction(controlBinding.buttonVisibility, { getString(if (subtitlesVisible) R.string.state_subtitles_on else R.string.state_subtitles_off) }) {
            subtitlesVisible = !subtitlesVisible
            render()
        }
        bindAction(controlBinding.buttonMinusHalf, { getString(R.string.hint_offset_minus_half) }) {
            changeOffset(-OFFSET_HALF_MS)
        }
        bindAction(controlBinding.buttonMinusTenth, { getString(R.string.hint_offset_minus_tenth) }) {
            changeOffset(-OFFSET_TENTH_MS)
        }
        bindAction(controlBinding.buttonPlusTenth, { getString(R.string.hint_offset_plus_tenth) }) {
            changeOffset(OFFSET_TENTH_MS)
        }
        bindAction(controlBinding.buttonPlusHalf, { getString(R.string.hint_offset_plus_half) }) {
            changeOffset(OFFSET_HALF_MS)
        }
        bindAction(controlBinding.buttonPrev, { getString(R.string.align_prev) }) { alignCue(next = false) }
        bindAction(controlBinding.buttonNext, { getString(R.string.align_next) }) { alignCue(next = true) }
        bindAction(controlBinding.buttonMode, { getString(if (bridge.clock.mode == PlaybackClock.Mode.AUTO) R.string.mode_auto else R.string.mode_manual) }) {
            toggleMode()
        }
        bindAction(controlBinding.buttonPlay, { getString(if (bridge.clock.isPaused()) R.string.play else R.string.pause) }) {
            togglePlayback()
        }
        bindAction(controlBinding.buttonClickThrough, { getString(if (prefs.clickThrough) R.string.click_through_on else R.string.click_through_off) }) {
            toggleClickThrough()
        }
        bindAction(controlBinding.buttonEnglish, { getString(if (prefs.englishOnly) R.string.english_only_state else R.string.bilingual) }) {
            toggleEnglishOnly()
        }
        bindAction(controlBinding.buttonClose, { getString(R.string.hint_close) }) { stopSelf() }
        render()
        requestChrome()
    }

    private fun overlayParams(width: Int, gravity: Int, flags: Int, y: Int): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.gravity = gravity
            this.y = y
            alpha = 1f
        }
    }

    private fun attachGesture(view: View, onClick: () -> Unit) {
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        val gesture = HoldGesture(
            touchSlopPx = slop,
            tapTimeoutMs = TAP_MS,
            commands = object : HoldGesture.Commands {
                override fun press() = onFingerDown()
                override fun tap() = onFingerTap(onClick)
                override fun holdRelease() = onFingerHoldRelease()
            }
        )
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    target.isPressed = true
                    gesture.onDown(event.x, event.y, event.eventTime)
                }
                MotionEvent.ACTION_MOVE -> {
                    gesture.onMove(event.x, event.y)
                }
                MotionEvent.ACTION_UP -> {
                    target.isPressed = false
                    gesture.onUp(event.x, event.y, event.eventTime)
                }
                MotionEvent.ACTION_CANCEL -> {
                    target.isPressed = false
                    gesture.cancel()
                }
            }
            true
        }
    }

    private fun attachDrag(view: View) {
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        val timeout = ViewConfiguration.getLongPressTimeout().toLong()
        var downRawY = 0f
        var originY = 0
        var dragging = false
        var explained = false
        var hint: Runnable? = null
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = event.rawY
                    originY = subtitleParams.y
                    dragging = false
                    explained = false
                    handleBinding.handleIcon.isPressed = true
                    hint?.let(target::removeCallbacks)
                    val runnable = Runnable {
                        if (!dragging) {
                            explained = true
                            val message = if (controlsOpen) R.string.collapse else R.string.hint_adjust
                            showHint(getString(message), handleBinding.handleIcon)
                        }
                    }
                    hint = runnable
                    target.postDelayed(runnable, timeout)
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta = downRawY - event.rawY
                    if (!dragging && abs(delta) > slop) {
                        dragging = true
                        hint?.let(target::removeCallbacks)
                    }
                    if (dragging) {
                        moveVertical(originY + delta.toInt(), save = false)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    hint?.let(target::removeCallbacks)
                    handleBinding.handleIcon.isPressed = false
                    if (dragging) {
                        prefs.setVerticalPx(subtitleParams.y)
                    } else if (!explained) {
                        setControlsOpen(!controlsOpen)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    hint?.let(target::removeCallbacks)
                    handleBinding.handleIcon.isPressed = false
                    if (dragging) {
                        prefs.setVerticalPx(subtitleParams.y)
                    }
                }
            }
            true
        }
    }

    private fun bindAction(view: View, hint: () -> String, click: () -> Unit) {
        val timeout = ViewConfiguration.getLongPressTimeout().toLong()
        var downAt = 0L
        var explained = false
        var pending: Runnable? = null
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downAt = event.eventTime
                    explained = false
                    target.isPressed = true
                    pending?.let(target::removeCallbacks)
                    val runnable = Runnable {
                        explained = true
                        showHint(hint(), target)
                    }
                    pending = runnable
                    target.postDelayed(runnable, timeout)
                }
                MotionEvent.ACTION_UP -> {
                    pending?.let(target::removeCallbacks)
                    target.isPressed = false
                    val held = event.eventTime - downAt >= timeout
                    if (held && !explained) {
                        explained = true
                        showHint(hint(), target)
                    }
                    if (!explained) {
                        click()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    pending?.let(target::removeCallbacks)
                    target.isPressed = false
                    if (event.eventTime - downAt >= timeout && !explained) {
                        showHint(hint(), target)
                    }
                }
            }
            true
        }
    }

    private fun onFingerDown() {
        pausedBeforePress = bridge.clock.isPaused()
        val cue = currentCue()
        tempChinese = prefs.englishOnly && cue?.hasChinese() == true
        render()
        bridge.requestPause()
    }

    private fun onFingerTap(toggle: () -> Unit) {
        tempChinese = false
        if (pausedBeforePress) {
            toggle()
        } else {
            render()
        }
    }

    private fun onFingerHoldRelease() {
        tempChinese = false
        bridge.requestPlay(fromLongPress = true)
        render()
    }

    private fun currentCue(): SubtitleCue? {
        return SrtParser.findCue(cues, effectiveTimeMs())
    }

    private fun effectiveTimeMs(): Long {
        val now = SystemClock.elapsedRealtime()
        val mediaMs = if (bridge.clock.mode == PlaybackClock.Mode.AUTO) {
            bridge.estimatedPositionMs(now)
        } else {
            bridge.clock.rawPositionMs(now)
        }
        return mediaMs + bridge.clock.offsetMs
    }

    private fun render() {
        if (!this::subtitleBinding.isInitialized) {
            return
        }
        val timeMs = effectiveTimeMs()
        val cue = if (subtitlesVisible) SrtParser.findCue(cues, timeMs) else null
        val showEnglish = subtitlesVisible && cue != null && cue.english.isNotEmpty()
        val showChinese = subtitlesVisible && cue != null &&
            if (prefs.englishOnly) tempChinese && cue.hasChinese() else cue.hasChinese()
        val (previousEnglish, previousChinese) = previousPair(timeMs)
        val previous = previousEnglish + "\n" + previousChinese
        val paused = bridge.clock.isPaused()
        val auto = bridge.clock.mode == PlaybackClock.Mode.AUTO
        val signature = listOf(
            showEnglish,
            showChinese,
            cue?.english,
            cue?.chinese,
            previous,
            paused,
            subtitlesVisible,
            bridge.clock.offsetMs,
            auto,
            prefs.clickThrough,
            prefs.englishOnly,
            controlsOpen
        ).joinToString("|")
        updateCueLine(cue, timeMs, paused)
        if (signature == rendered) {
            scheduleTick()
            return
        }
        rendered = signature
        val swapToChinese = prefs.englishOnly && tempChinese && cue?.hasChinese() == true
        val showChineseLine = showChinese && !swapToChinese
        val showBar = showEnglish || showChinese || swapToChinese
        setText(subtitleBinding.previousEnglish, previousEnglish)
        setText(subtitleBinding.previousChinese, previousChinese)
        applyStableLine(subtitleBinding.previousEnglish, prefs.englishOnly)
        applyStableLine(subtitleBinding.englishText, prefs.englishOnly)
        subtitleBinding.englishText.minHeight = if (prefs.englishOnly) {
            (28f * resources.displayMetrics.density).toInt()
        } else {
            0
        }
        val showPrevious = showBar && (previousEnglish.isNotEmpty() || previousChinese.isNotEmpty())
        subtitleBinding.previousEnglish.visibility =
            if (showBar && previousEnglish.isNotEmpty()) View.VISIBLE else View.GONE
        subtitleBinding.previousChinese.visibility =
            if (showBar && previousChinese.isNotEmpty()) View.VISIBLE else View.GONE
        val gap = if (showPrevious) (10f * resources.displayMetrics.density).toInt() else 0
        val blockParams = subtitleBinding.currentBlock.layoutParams
        if (blockParams is ViewGroup.MarginLayoutParams && blockParams.topMargin != gap) {
            blockParams.topMargin = gap
            subtitleBinding.currentBlock.layoutParams = blockParams
        }
        subtitleBinding.englishText.visibility = if (showEnglish || swapToChinese) View.VISIBLE else View.GONE
        subtitleBinding.chineseText.visibility = if (showChineseLine) View.VISIBLE else View.GONE
        if (showEnglish || swapToChinese) {
            val primary = if (swapToChinese) cue?.chinese.orEmpty() else cue?.english.orEmpty()
            setText(subtitleBinding.englishText, primary)
        }
        if (showChineseLine) {
            setText(subtitleBinding.chineseText, cue?.chinese.orEmpty())
        }
        subtitleBinding.pauseMark.visibility = if (showBar && paused) View.VISIBLE else View.GONE
        if (showBar && paused) {
            subtitleBinding.currentBlock.post { placePauseMark() }
        }
        if (showBar && subtitleBinding.subtitleRoot.background == null) {
            subtitleBinding.subtitleRoot.setBackgroundResource(R.drawable.bar_bg)
        }
        if (!showBar) {
            subtitleBinding.subtitleRoot.background = null
        }
        applySubtitleFlags()
        setText(controlBinding.textOffset, formatOffset(bridge.clock.offsetMs))
        controlBinding.buttonVisibility.setImageResource(
            if (subtitlesVisible) R.drawable.ic_visibility else R.drawable.ic_visibility_off
        )
        controlBinding.buttonVisibility.isSelected = subtitlesVisible
        tintToggle(controlBinding.buttonVisibility, subtitlesVisible)
        controlBinding.buttonMode.setImageResource(if (auto) R.drawable.ic_sync else R.drawable.ic_timer)
        controlBinding.buttonMode.isSelected = auto
        tintToggle(controlBinding.buttonMode, auto)
        controlBinding.buttonPlay.setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
        controlBinding.buttonPrev.alpha = if (SrtParser.previousIndex(cues, timeMs) >= 0) 1f else 0.35f
        controlBinding.buttonNext.alpha = if (SrtParser.nextIndex(cues, timeMs) >= 0) 1f else 0.35f
        controlBinding.buttonClickThrough.isSelected = prefs.clickThrough
        tintToggle(controlBinding.buttonClickThrough, prefs.clickThrough)
        val chineseOn = !prefs.englishOnly
        controlBinding.buttonEnglish.isSelected = chineseOn
        tintToggle(controlBinding.buttonEnglish, chineseOn)
        handleBinding.handleIcon.setImageResource(
            if (controlsOpen) R.drawable.ic_expand_more else R.drawable.ic_settings
        )
        handleBinding.handleIcon.contentDescription = getString(
            if (controlsOpen) R.string.collapse else R.string.adjust
        )
        scheduleTick()
    }

    private fun updateCueLine(cue: SubtitleCue?, timeMs: Long, paused: Boolean) {
        val track = subtitleBinding.cueTrack
        val fill = subtitleBinding.cueRemain
        val active = cue?.takeIf { subtitlesVisible && it.endMs > it.startMs }
        if (active == null) {
            if (track.visibility != View.INVISIBLE) {
                track.visibility = View.INVISIBLE
            }
            if (fill.visibility != View.INVISIBLE) {
                fill.visibility = View.INVISIBLE
            }
            remainBucket = -1
            return
        }
        val bucket = CueRemain.bucket(CueRemain.fraction(timeMs, active.startMs, active.endMs))
        val visibility = if (bucket > 0) View.VISIBLE else View.INVISIBLE
        if (track.visibility != visibility) {
            track.visibility = visibility
        }
        if (fill.visibility != visibility) {
            fill.visibility = visibility
        }
        if (bucket == 0) {
            remainBucket = 0
            return
        }
        val color = if (paused) getColor(R.color.pause) else getColor(R.color.text)
        if (fill.tag != color) {
            fill.setBackgroundColor(color)
            fill.tag = color
        }
        if (bucket == remainBucket) {
            return
        }
        remainBucket = bucket
        fill.pivotX = 0f
        fill.scaleX = bucket.toFloat() / CueRemain.STEPS
    }

    private fun previousPair(timeMs: Long): Pair<String, String> {
        if (!subtitlesVisible) {
            return "" to ""
        }
        val index = SrtParser.currentIndex(cues, timeMs)
        if (index <= 0) {
            return "" to ""
        }
        val cue = cues[index - 1]
        val swapToChinese = prefs.englishOnly && tempChinese && cue.hasChinese()
        val english = oneLine(if (swapToChinese) cue.chinese else cue.english)
        val chinese = if (prefs.englishOnly) "" else oneLine(cue.chinese)
        return english to chinese
    }

    private fun oneLine(value: String): String {
        return value.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
    }

    private fun placePauseMark() {
        val block = subtitleBinding.currentBlock
        val mark = subtitleBinding.pauseMark
        if (block.height == 0 || mark.height == 0) {
            return
        }
        val top = subtitleBinding.subtitleBody.top + block.top + (block.height - mark.height) / 2
        val params = mark.layoutParams
        if (params is android.widget.FrameLayout.LayoutParams && params.topMargin != top) {
            params.topMargin = top.coerceAtLeast(0)
            mark.layoutParams = params
        }
    }

    private fun applyStableLine(view: TextView, cjk: Boolean) {
        if (view.isElegantTextHeight != cjk) {
            view.setElegantTextHeight(cjk)
        }
        if (view.isFallbackLineSpacing == cjk) {
            view.setFallbackLineSpacing(!cjk)
        }
    }

    private fun tintToggle(view: android.widget.ImageView, on: Boolean) {
        val color = if (on) R.color.text else R.color.icon_off
        view.imageTintList = ColorStateList.valueOf(getColor(color))
    }

    private fun setText(view: android.widget.TextView, value: String) {
        if (view.text?.toString() != value) {
            view.text = value
        }
    }

    private fun scheduleTick() {
        handler.removeCallbacks(uiTick)
        if (!started || bridge.clock.isPaused()) {
            return
        }
        handler.postDelayed(uiTick, UI_MS)
    }

    private fun applySubtitleFlags() {
        if (!this::subtitleParams.isInitialized) {
            return
        }
        val flags = subtitleFlags()
        if (subtitleParams.flags == flags) {
            return
        }
        subtitleParams.flags = flags
        windowManager.updateViewLayout(subtitleBinding.root, subtitleParams)
    }

    private fun subtitleFlags(): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (prefs.clickThrough || !subtitlesVisible) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return flags
    }

    private fun moveVertical(y: Int, save: Boolean) {
        val next = y.coerceAtLeast(0)
        if (preferredY == next) {
            return
        }
        preferredY = next
        layoutChrome()
        if (save) {
            prefs.setVerticalPx(preferredY)
        }
    }

    private fun requestChrome() {
        if (chromePosted || !this::subtitleBinding.isInitialized) {
            return
        }
        chromePosted = true
        subtitleBinding.root.post {
            chromePosted = false
            layoutChrome()
        }
    }

    private fun layoutChrome() {
        if (!this::handleParams.isInitialized || !subtitleBinding.root.isAttachedToWindow) {
            return
        }
        if (!handleBinding.root.isAttachedToWindow || !controlBinding.root.isAttachedToWindow) {
            return
        }
        val density = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val barW = barWidthPx(screenW, density)
        val widthChanged = subtitleParams.width != barW
        if (widthChanged) {
            subtitleParams.width = barW
            windowManager.updateViewLayout(subtitleBinding.root, subtitleParams)
            subtitleBinding.root.post { render() }
        }
        val barH = subtitleBinding.root.height
        val handleH = handleBinding.root.height
        if (barH == 0 || handleH == 0) {
            return
        }
        val margin = (24f * density).toInt()
        val panelExtra = if (controlsOpen && controlBinding.root.height > 0) {
            controlBinding.root.height + (8f * density).toInt()
        } else {
            0
        }
        val fittedY = clampedOffsetFromBottom(preferredY, screenH, barH + panelExtra, margin)
        if (subtitleParams.y != fittedY) {
            subtitleParams.y = fittedY
            windowManager.updateViewLayout(subtitleBinding.root, subtitleParams)
        }
        val side = (screenW - barW) / 2
        val handleY = subtitleParams.y + ((barH - handleH) / 2).coerceAtLeast(0)
        val handleX = side + (8f * density).toInt()
        if (handleParams.x != handleX || handleParams.y != handleY) {
            handleParams.x = handleX
            handleParams.y = handleY
            windowManager.updateViewLayout(handleBinding.root, handleParams)
        }
        val endPad = handleBinding.root.width + (12f * density).toInt()
        val topPad = (12f * density).toInt()
        val bottomPad = (4f * density).toInt()
        val root = subtitleBinding.subtitleBody
        if (root.paddingStart != endPad || root.paddingEnd != endPad || root.paddingTop != topPad) {
            root.setPadding(endPad, topPad, endPad, bottomPad)
        }
        val panelW = panelWidthPx(screenW, density)
        if (!controlsOpen) {
            if (controlBinding.root.visibility != View.GONE) {
                controlBinding.root.visibility = View.GONE
            }
            val hidden = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            if (panelParams.flags != hidden) {
                panelParams.flags = hidden
                windowManager.updateViewLayout(controlBinding.root, panelParams)
            }
            return
        }
        if (controlBinding.root.visibility != View.VISIBLE) {
            controlBinding.root.visibility = View.VISIBLE
        }
        val panelH = controlBinding.root.height
        val gap = (8f * density).toInt()
        val spaceAbove = screenH - (subtitleParams.y + barH)
        val panelY = if (panelH == 0 || spaceAbove >= panelH + gap) {
            subtitleParams.y + barH + gap
        } else {
            (subtitleParams.y - panelH - gap).coerceAtLeast(0)
        }
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (panelParams.y != panelY || panelParams.width != panelW || panelParams.flags != flags || panelParams.alpha != 1f) {
            panelParams.y = panelY
            panelParams.width = panelW
            panelParams.flags = flags
            panelParams.alpha = 1f
            windowManager.updateViewLayout(controlBinding.root, panelParams)
        }
    }

    private fun togglePlayback() {
        bridge.toggle()
        render()
    }

    private fun changeOffset(delta: Long) {
        if (!acceptTap()) {
            return
        }
        setOffset(bridge.clock.offsetMs + delta)
    }

    private fun alignCue(next: Boolean) {
        if (!acceptTap()) {
            return
        }
        val now = SystemClock.elapsedRealtime()
        val estimated = bridge.estimatedPositionMs(now)
        val effective = estimated + bridge.clock.offsetMs
        val targetIndex = if (next) {
            SrtParser.nextIndex(cues, effective)
        } else {
            SrtParser.previousIndex(cues, effective)
        }
        if (targetIndex < 0) {
            return
        }
        val targetStart = cues[targetIndex].startMs
        if (bridge.hasMedia()) {
            setOffset(SrtParser.offsetToAlign(targetStart, estimated))
        } else {
            bridge.clock.seekPaused(targetStart - bridge.clock.offsetMs, now)
            render()
        }
    }

    private fun acceptTap(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - lastTapMs < TAP_GAP_MS) {
            return false
        }
        lastTapMs = now
        return true
    }

    private fun setOffset(offsetMs: Long) {
        bridge.clock.offsetMs = offsetMs
        prefs.offsetMs = offsetMs
        render()
    }

    private fun toggleMode() {
        val now = SystemClock.elapsedRealtime()
        if (bridge.clock.mode == PlaybackClock.Mode.AUTO) {
            bridge.clock.switchToManual(now)
        } else {
            bridge.clock.switchToAuto(now)
        }
        render()
    }

    private fun toggleClickThrough() {
        prefs.clickThrough = !prefs.clickThrough
        render()
    }

    private fun toggleEnglishOnly() {
        prefs.englishOnly = !prefs.englishOnly
        if (!prefs.englishOnly) {
            tempChinese = false
        }
        render()
    }

    private fun setControlsOpen(open: Boolean) {
        controlsOpen = open
        rendered = ""
        render()
        requestChrome()
    }

    private fun readBytes(uri: Uri): ByteArray {
        contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
            val length = descriptor.length
            if (length > SrtParser.MAX_BYTES) {
                throw SrtTooLargeException("file too large")
            }
        }
        val input = contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("unreadable subtitle")
        return input.use { stream ->
            val output = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(chunk)
                if (count < 0) {
                    break
                }
                total += count
                if (total > SrtParser.MAX_BYTES) {
                    throw SrtTooLargeException("file too large")
                }
                output.write(chunk, 0, count)
            }
            output.toByteArray()
        }
    }

    private fun messageFor(error: Exception): String {
        return if (error is SrtTooLargeException) {
            getString(R.string.error_too_large)
        } else {
            getString(R.string.error_parse)
        }
    }

    private var tipView: android.widget.TextView? = null

    private val clearTip = Runnable { removeTip() }

    private fun showHint(message: String, anchor: View? = null) {
        if (!this::windowManager.isInitialized) {
            return
        }
        removeTip()
        val pad = (12f * resources.displayMetrics.density).toInt()
        val tip = android.widget.TextView(this).apply {
            text = message
            setTextColor(0xFFF2F2F2.toInt())
            textSize = 14f
            setPadding(pad, pad / 2, pad, pad / 2)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF1C1C1E.toInt())
                cornerRadius = 16f * resources.displayMetrics.density
                setStroke((1f * resources.displayMetrics.density).toInt(), 0xFF3A3A3C.toInt())
            }
        }
        val gap = (8f * resources.displayMetrics.density).toInt()
        val aboveTool = if (controlsOpen && controlBinding.root.height > 0) {
            panelParams.y + controlBinding.root.height + gap
        } else {
            subtitleParams.y + subtitleBinding.root.height + gap
        }
        val params = overlayParams(
            width = WindowManager.LayoutParams.WRAP_CONTENT,
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            y = aboveTool
        )
        windowManager.addView(tip, params)
        tipView = tip
        tip.post {
            if (tipView !== tip) {
                return@post
            }
            val place = anchor ?: return@post
            val loc = IntArray(2)
            place.getLocationOnScreen(loc)
            val screenW = resources.displayMetrics.widthPixels
            val margin = (8f * resources.displayMetrics.density).toInt()
            val limit = IntArray(2)
            val limitView = if (controlsOpen && controlBinding.root.width > 0) {
                controlBinding.root
            } else {
                subtitleBinding.root
            }
            limitView.getLocationOnScreen(limit)
            val clampLeft = limit[0].coerceAtLeast(margin)
            val clampRight = (limit[0] + limitView.width).coerceAtMost(screenW - margin)
            var right = (loc[0] + place.width).coerceAtMost(clampRight)
            var left = right - tip.width
            if (left < clampLeft) {
                left = clampLeft
                right = (left + tip.width).coerceAtMost(clampRight)
                left = right - tip.width
            }
            params.x = left + tip.width / 2 - screenW / 2
            try {
                windowManager.updateViewLayout(tip, params)
            } catch (error: Exception) {
                Log.e(TAG, error.message ?: "move tip failed")
            }
        }
        handler.postDelayed(clearTip, 1600L)
    }

    private fun removeTip() {
        val tip = tipView ?: return
        tipView = null
        try {
            windowManager.removeView(tip)
        } catch (error: Exception) {
            Log.e(TAG, error.message ?: "remove tip failed")
        }
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun subtitleBindingOrNull(): View? {
        return if (this::subtitleBinding.isInitialized) subtitleBinding.root else null
    }

    private fun controlBindingOrNull(): View? {
        return if (this::controlBinding.isInitialized) controlBinding.root else null
    }

    private fun handleBindingOrNull(): View? {
        return if (this::handleBinding.isInitialized) handleBinding.root else null
    }

    private fun removeWindow(view: View?) {
        if (view == null || !this::windowManager.isInitialized) {
            return
        }
        try {
            windowManager.removeView(view)
        } catch (error: Exception) {
            Log.e(TAG, error.message ?: "remove view failed")
        }
    }

    companion object {
        const val ACTION_CHANGED = "com.hardycheng.floatingsub.OVERLAY_CHANGED"

        @Volatile
        var running: Boolean = false

        private val TAG = OverlayService::class.java.simpleName
        private const val CHANNEL_ID = "floatingsub"
        private const val NOTIFICATION_ID = 1
        private const val UI_MS = 100L
        private const val OFFSET_HALF_MS = 500L
        private const val OFFSET_TENTH_MS = 100L
        private const val TAP_GAP_MS = 280L
        private const val TAP_MS = 200L

        fun formatOffset(ms: Long): String {
            val sign = if (ms < 0) "-" else "+"
            val abs = kotlin.math.abs(ms)
            val whole = abs / 1000
            val tenth = (abs % 1000) / 100
            return "$sign$whole.${tenth}s"
        }
    }
}
