package com.hardycheng.floatingsub

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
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
import android.view.WindowManager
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
    private var chromePosted = false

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
        bridge.clock.offsetMs = prefs.offsetMs
        bridge.onUncontrollable = { toast(getString(R.string.cannot_control_player)) }
        windowManager = getSystemService(WindowManager::class.java)
        addWindows()
        if (!bridge.hasMedia()) {
            bridge.clock.seekPaused(0L, SystemClock.elapsedRealtime())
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
        started = false
        running = false
        sendBroadcast(Intent(ACTION_CHANGED).setPackage(packageName))
        handler.removeCallbacks(uiTick)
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
        val inset = (12f * density).toInt()
        val barW = (screenW - inset * 2).coerceAtMost((560f * density).toInt()).coerceAtLeast(1)
        val panelW = (360f * density).toInt().coerceAtMost(screenW - inset * 2).coerceAtLeast(1)
        val y = prefs.verticalPx(density)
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
        controlBinding.buttonVisibility.setOnClickListener {
            subtitlesVisible = !subtitlesVisible
            render()
        }
        controlBinding.buttonMinusHalf.setOnClickListener { changeOffset(-OFFSET_HALF_MS) }
        controlBinding.buttonMinusTenth.setOnClickListener { changeOffset(-OFFSET_TENTH_MS) }
        controlBinding.buttonPlusTenth.setOnClickListener { changeOffset(OFFSET_TENTH_MS) }
        controlBinding.buttonPlusHalf.setOnClickListener { changeOffset(OFFSET_HALF_MS) }
        controlBinding.buttonPrev.setOnClickListener { alignCue(next = false) }
        controlBinding.buttonNext.setOnClickListener { alignCue(next = true) }
        controlBinding.buttonMode.setOnClickListener { toggleMode() }
        controlBinding.buttonPlay.setOnClickListener { togglePlayback() }
        controlBinding.buttonClickThrough.setOnClickListener { toggleClickThrough() }
        controlBinding.buttonEnglish.setOnClickListener { toggleEnglishOnly() }
        controlBinding.buttonClose.setOnClickListener { stopSelf() }
        controlBinding.buttonCollapse.setOnClickListener { setControlsOpen(false) }
        controlBinding.buttonMore.setOnClickListener {
            val show = controlBinding.moreGroup.visibility != View.VISIBLE
            controlBinding.moreGroup.visibility = if (show) View.VISIBLE else View.GONE
            controlBinding.buttonMore.text = getString(if (show) R.string.less else R.string.more)
            requestChrome()
        }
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
        val timeout = ViewConfiguration.getLongPressTimeout().toLong()
        val gesture = HoldGesture(
            touchSlopPx = slop,
            longPressTimeoutMs = timeout,
            commands = object : HoldGesture.Commands {
                override fun pause() = onHoldStart()
                override fun resume() = onHoldEnd()
                override fun toggle() = onClick()
                override fun drag() = Unit
            }
        )
        var tick: Runnable? = null
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    target.isPressed = true
                    gesture.onDown(event.x, event.y, event.eventTime)
                    tick?.let(target::removeCallbacks)
                    val runnable = Runnable { gesture.onTick(SystemClock.uptimeMillis()) }
                    tick = runnable
                    target.postDelayed(runnable, timeout)
                }
                MotionEvent.ACTION_MOVE -> {
                    gesture.onMove(event.x, event.y, event.eventTime)
                }
                MotionEvent.ACTION_UP -> {
                    tick?.let(target::removeCallbacks)
                    target.isPressed = false
                    gesture.onUp(event.x, event.y, event.eventTime)
                }
                MotionEvent.ACTION_CANCEL -> {
                    tick?.let(target::removeCallbacks)
                    target.isPressed = false
                    gesture.cancel()
                }
            }
            true
        }
    }

    private fun attachDrag(view: View) {
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        var downRawY = 0f
        var originY = 0
        var dragging = false
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = event.rawY
                    originY = subtitleParams.y
                    dragging = false
                    handleBinding.handleLabel.isPressed = true
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta = downRawY - event.rawY
                    if (!dragging && abs(delta) > slop) {
                        dragging = true
                    }
                    if (dragging) {
                        moveVertical(originY + delta.toInt(), save = false)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handleBinding.handleLabel.isPressed = false
                    if (dragging) {
                        prefs.setVerticalPx(subtitleParams.y)
                    } else {
                        setControlsOpen(!controlsOpen)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    handleBinding.handleLabel.isPressed = false
                    if (dragging) {
                        prefs.setVerticalPx(subtitleParams.y)
                    }
                }
            }
            true
        }
    }

    private fun onHoldStart() {
        val cue = currentCue()
        tempChinese = prefs.englishOnly && cue?.hasChinese() == true
        render()
        bridge.requestPause()
    }

    private fun onHoldEnd() {
        tempChinese = false
        render()
        bridge.requestPlay(fromLongPress = true)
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
        val previous = if (subtitlesVisible) previousLines(timeMs) else ""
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
        if (signature == rendered) {
            scheduleTick()
            return
        }
        rendered = signature
        val showBar = showEnglish || showChinese
        setText(subtitleBinding.previousText, previous)
        subtitleBinding.previousText.visibility = if (showBar) View.VISIBLE else View.GONE
        subtitleBinding.englishText.visibility = if (showEnglish) View.VISIBLE else View.GONE
        subtitleBinding.chineseText.visibility = if (showChinese) View.VISIBLE else View.GONE
        if (showEnglish) {
            setText(subtitleBinding.englishText, cue?.english ?: "")
        }
        if (showChinese) {
            setText(subtitleBinding.chineseText, cue?.chinese ?: "")
        }
        subtitleBinding.stateMark.visibility = when {
            !showBar -> View.GONE
            paused -> View.VISIBLE
            else -> View.INVISIBLE
        }
        if (showBar && subtitleBinding.subtitleRoot.background == null) {
            subtitleBinding.subtitleRoot.setBackgroundResource(R.drawable.bar_bg)
        }
        if (!showBar) {
            subtitleBinding.subtitleRoot.background = null
        }
        applySubtitleFlags()
        setText(
            controlBinding.buttonVisibility,
            getString(if (subtitlesVisible) R.string.hide_subtitles else R.string.show_subtitles)
        )
        setText(controlBinding.textOffset, getString(R.string.offset_label, formatOffset(bridge.clock.offsetMs)))
        setText(controlBinding.buttonMode, getString(if (auto) R.string.mode_auto else R.string.mode_manual))
        setText(
            controlBinding.textModeCaption,
            getString(if (auto) R.string.mode_auto_caption else R.string.mode_manual_caption)
        )
        controlBinding.buttonMode.isSelected = auto
        setText(controlBinding.buttonPlay, getString(if (paused) R.string.play else R.string.pause))
        setText(
            controlBinding.buttonClickThrough,
            getString(if (prefs.clickThrough) R.string.click_through_on else R.string.click_through_off)
        )
        controlBinding.buttonClickThrough.isSelected = prefs.clickThrough
        setText(
            controlBinding.buttonEnglish,
            getString(if (prefs.englishOnly) R.string.english_only_state else R.string.bilingual)
        )
        controlBinding.buttonEnglish.isSelected = prefs.englishOnly
        scheduleTick()
    }

    private fun previousLines(timeMs: Long): String {
        val raw = SrtParser.fadedPreviousText(
            cues,
            timeMs,
            includeChinese = !prefs.englishOnly || tempChinese
        )
        return raw.split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("\n")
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
        val max = resources.displayMetrics.heightPixels
        val next = y.coerceIn(0, max)
        if (subtitleParams.y == next) {
            return
        }
        subtitleParams.y = next
        windowManager.updateViewLayout(subtitleBinding.root, subtitleParams)
        layoutChrome()
        if (save) {
            prefs.setVerticalPx(next)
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
        val inset = (12f * density).toInt()
        val barW = (screenW - inset * 2).coerceAtMost((560f * density).toInt()).coerceAtLeast(1)
        if (subtitleParams.width != barW) {
            subtitleParams.width = barW
            windowManager.updateViewLayout(subtitleBinding.root, subtitleParams)
        }
        val barH = subtitleBinding.root.height
        val handleH = handleBinding.root.height
        if (barH == 0 || handleH == 0) {
            return
        }
        val side = (screenW - barW) / 2
        val handleY = subtitleParams.y + ((barH - handleH) / 2).coerceAtLeast(0)
        val handleX = side + (8f * density).toInt()
        if (handleParams.x != handleX || handleParams.y != handleY) {
            handleParams.x = handleX
            handleParams.y = handleY
            windowManager.updateViewLayout(handleBinding.root, handleParams)
        }
        val endPad = handleBinding.root.width + (20f * density).toInt()
        val root = subtitleBinding.subtitleRoot
        if (root.paddingEnd != endPad) {
            root.setPadding(
                (16f * density).toInt(),
                (14f * density).toInt(),
                endPad,
                (14f * density).toInt()
            )
        }
        val panelW = (360f * density).toInt().coerceAtMost(screenW - inset * 2)
        val scroll = controlBinding.controlScroll
        val landscape = screenW > screenH
        val cap = if (landscape) (screenH * 0.5f).toInt() else android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        if (scroll.layoutParams.height != cap) {
            scroll.layoutParams.height = cap
            scroll.requestLayout()
        }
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
        val gap = (12f * density).toInt()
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

        fun formatOffset(ms: Long): String {
            val sign = if (ms < 0) "-" else "+"
            val abs = kotlin.math.abs(ms)
            val whole = abs / 1000
            val tenth = (abs % 1000) / 100
            return "$sign$whole.${tenth}s"
        }
    }
}
