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
import com.hardycheng.floatingsub.databinding.OverlaySubtitleBinding
import java.io.ByteArrayOutputStream

class OverlayService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { SubtitlePrefs(this) }
    private val bridge = MediaBridge.instance
    private lateinit var windowManager: WindowManager
    private lateinit var subtitleBinding: OverlaySubtitleBinding
    private lateinit var controlBinding: OverlayControlsBinding
    private lateinit var subtitleParams: WindowManager.LayoutParams
    private lateinit var dotParams: WindowManager.LayoutParams
    private var cues: List<SubtitleCue> = emptyList()
    private var subtitlesVisible = true
    private var tempChinese = false
    private var controlsOpen = false
    private var started = false
    private var lastTapMs = 0L
    private var userAskedPause = false

    private val uiTick = object : Runnable {
        override fun run() {
            if (!started) {
                return
            }
            render()
            handler.postDelayed(this, UI_MS)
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
        val y = prefs.verticalPx(resources.displayMetrics.density)
        subtitleBinding = OverlaySubtitleBinding.inflate(LayoutInflater.from(this))
        controlBinding = OverlayControlsBinding.inflate(LayoutInflater.from(this))
        subtitleParams = overlayParams(
            width = WindowManager.LayoutParams.MATCH_PARENT,
            gravity = Gravity.BOTTOM,
            flags = subtitleFlags(),
            y = y
        )
        dotParams = overlayParams(
            width = WindowManager.LayoutParams.WRAP_CONTENT,
            gravity = Gravity.BOTTOM or Gravity.END,
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            y = y
        )
        subtitleBinding.root.isClickable = true
        controlBinding.dot.isClickable = true
        windowManager.addView(subtitleBinding.root, subtitleParams)
        windowManager.addView(controlBinding.root, dotParams)
        attachGesture(subtitleBinding.root, allowDrag = false, onClick = { togglePlayback() })
        attachGesture(controlBinding.dot, allowDrag = true, onClick = { setControlsOpen(!controlsOpen) })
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
            controlBinding.root.post { placeControls() }
        }
        render()
        subtitleBinding.root.post { placeControls() }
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
        }
    }

    private fun attachGesture(view: View, allowDrag: Boolean, onClick: () -> Unit) {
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
        var downRawY = 0f
        var originY = 0
        var tick: Runnable? = null
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = event.rawY
                    originY = subtitleParams.y
                    gesture.onDown(event.x, event.y, event.eventTime)
                    tick?.let(target::removeCallbacks)
                    val runnable = Runnable { gesture.onTick(SystemClock.uptimeMillis()) }
                    tick = runnable
                    target.postDelayed(runnable, timeout)
                }
                MotionEvent.ACTION_MOVE -> {
                    gesture.onMove(event.x, event.y, event.eventTime)
                    if (allowDrag && gesture.isDragging) {
                        tick?.let(target::removeCallbacks)
                        val next = originY - (event.rawY - downRawY).toInt()
                        moveVertical(next)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    tick?.let(target::removeCallbacks)
                    gesture.onUp(event.x, event.y, event.eventTime)
                }
                MotionEvent.ACTION_CANCEL -> {
                    tick?.let(target::removeCallbacks)
                    gesture.cancel()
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
        val previous = if (subtitlesVisible) {
            SrtParser.fadedPreviousText(cues, timeMs, includeChinese = !prefs.englishOnly || tempChinese)
        } else {
            ""
        }
        subtitleBinding.previousText.visibility = if (previous.isNotEmpty()) View.VISIBLE else View.GONE
        if (previous.isNotEmpty()) {
            subtitleBinding.previousText.text = previous
        }
        subtitleBinding.englishText.visibility = if (showEnglish) View.VISIBLE else View.GONE
        subtitleBinding.chineseText.visibility = if (showChinese) View.VISIBLE else View.GONE
        if (showEnglish) {
            subtitleBinding.englishText.text = cue?.english
        }
        if (showChinese) {
            subtitleBinding.chineseText.text = cue?.chinese
        }
        val showBar = showEnglish || showChinese
        subtitleBinding.stateMark.visibility =
            if (showBar && userAskedPause && bridge.clock.isPaused()) View.VISIBLE else View.GONE
        subtitleBinding.subtitleRoot.minimumHeight =
            if (showBar) (64f * resources.displayMetrics.density).toInt() else 0
        subtitleBinding.subtitleRoot.background = if (showBar) {
            android.graphics.drawable.GradientDrawable().apply {
                setColor(BAR_COLOR)
                cornerRadius = 12f * resources.displayMetrics.density
            }
        } else {
            null
        }
        val endPad = (84f * resources.displayMetrics.density).toInt()
        subtitleBinding.subtitleRoot.setPadding(
            if (showBar) paddingPx else 0,
            if (showBar) paddingPx else 0,
            if (showBar) endPad else 0,
            if (showBar) paddingPx else 0
        )
        applySubtitleFlags()
        controlBinding.buttonVisibility.text = getString(
            if (subtitlesVisible) R.string.hide_subtitles else R.string.show_subtitles
        )
        controlBinding.textOffset.text = getString(R.string.offset_label, formatOffset(bridge.clock.offsetMs))
        controlBinding.buttonMode.text = getString(
            if (bridge.clock.mode == PlaybackClock.Mode.AUTO) R.string.mode_auto else R.string.mode_manual
        )
        controlBinding.buttonPlay.text = getString(
            if (bridge.clock.isPaused()) R.string.play else R.string.pause
        )
        controlBinding.buttonClickThrough.text = getString(
            if (prefs.clickThrough) R.string.click_through_on else R.string.click_through_off
        )
        controlBinding.buttonEnglish.text = getString(
            if (prefs.englishOnly) R.string.show_chinese else R.string.hide_chinese
        )
        controlBinding.dot.text = getString(if (controlsOpen) R.string.collapse else R.string.adjust)
        controlBinding.root.invalidate()
        subtitleBinding.root.invalidate()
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

    private fun moveVertical(y: Int) {
        val max = resources.displayMetrics.heightPixels
        val next = y.coerceIn(0, max)
        subtitleParams.y = next
        windowManager.updateViewLayout(subtitleBinding.root, subtitleParams)
        placeControls()
        prefs.setVerticalPx(next)
    }

    private fun placeControls() {
        if (!this::dotParams.isInitialized || !controlBinding.root.isAttachedToWindow) {
            return
        }
        val bar = subtitleBinding.root.height
        val gap = if (controlsOpen && bar > 0) bar + paddingPx else 0
        val next = subtitleParams.y + gap
        if (dotParams.y == next) {
            return
        }
        dotParams.y = next
        windowManager.updateViewLayout(controlBinding.root, dotParams)
    }

    private fun togglePlayback() {
        val pausing = !bridge.clock.isPaused()
        bridge.toggle()
        if (pausing) {
            userAskedPause = true
        }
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
        controlBinding.controlScroll.visibility = if (open) View.VISIBLE else View.GONE
        controlBinding.dot.text = getString(if (open) R.string.collapse else R.string.adjust)
        controlBinding.root.post { placeControls() }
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
        private const val BAR_COLOR = 0xFF121212.toInt()

        fun formatOffset(ms: Long): String {
            val sign = if (ms < 0) "-" else "+"
            val abs = kotlin.math.abs(ms)
            val whole = abs / 1000
            val tenth = (abs % 1000) / 100
            return "$sign$whole.${tenth}s"
        }
    }

    private val paddingPx: Int
        get() = (8f * resources.displayMetrics.density).toInt()
}
