package com.aussie.tv.screensaver

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.dreams.DreamService
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.aussie.tv.data.Forecast
import com.aussie.tv.data.MediaSessionBridge
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.data.WeatherRepository
import com.aussie.tv.data.clockLabel
import com.aussie.tv.data.weatherText
import com.aussie.tv.ui.ThemePreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Android TV system screensaver ([DreamService]).
 *
 * Reuses AUSSIE's seasonal photography (or an optional Media3 video stream URL
 * set in Appearance), [WeatherRepository] live forecast, 24/12-hour clock,
 * active [MediaSessionBridge.nowPlaying] card, and gentle OLED pixel drift.
 */
class AussieDreamService : DreamService() {

    private var controller: DreamBackdropController? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true
        isFullscreen = true
        isScreenBright = true
        val root = FrameLayout(this)
        setContentView(root)
        controller = DreamBackdropController(this, root) { finish() }.also { it.start() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (controller?.handleKey(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onDetachedFromWindow() {
        controller?.stop()
        controller = null
        super.onDetachedFromWindow()
    }

    companion object {
        fun openDreamSettings(context: Context): Boolean {
            val intent = Intent(Settings.ACTION_DREAM_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching { context.startActivity(intent); true }.getOrDefault(false)
        }
    }
}

/**
 * Shared view controller used by [AussieDreamService] so the DreamService stays
 * lightweight (no Compose ViewTreeLifecycle hacks needed inside DreamService).
 */
internal class DreamBackdropController(
    private val context: Context,
    private val container: FrameLayout,
    private val onWake: () -> Unit,
) {
    private val store = SettingsStore(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    private val slides = ThemePreset.entries
    private var slideIndex = 0
    private var driftStep = 0
    private var exo: ExoPlayer? = null
    private var forecast: Forecast? = null

    private lateinit var photoView: ImageView
    private lateinit var playerView: PlayerView
    private lateinit var hudColumn: LinearLayout
    private lateinit var clockText: TextView
    private lateinit var dateText: TextView
    private lateinit var sceneText: TextView
    private lateinit var weatherTextView: TextView
    private lateinit var nowPlayingBox: LinearLayout
    private lateinit var nowPlayingTitle: TextView
    private lateinit var nowPlayingSub: TextView

    private val tickRunnable = object : Runnable {
        override fun run() {
            updateClockAndNowPlaying()
            handler.postDelayed(this, 5_000L)
        }
    }

    private val slideRunnable = object : Runnable {
        override fun run() {
            advanceSlide(1)
            handler.postDelayed(this, SLIDE_INTERVAL_MS)
        }
    }

    private val driftRunnable = object : Runnable {
        override fun run() {
            applyOledDrift()
            handler.postDelayed(this, DRIFT_INTERVAL_MS)
        }
    }

    @OptIn(UnstableApi::class)
    fun start() {
        container.removeAllViews()
        container.setBackgroundColor(Color.BLACK)

        photoView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        container.addView(photoView)

        playerView = PlayerView(context).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        container.addView(playerView)

        // Subtle vignette so the clock and weather stay crisp over bright photos.
        val scrim = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x33000000, 0x1A000000, 0xCC06080C.toInt()),
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        container.addView(scrim)

        hudColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM or Gravity.START
            val padH = dp(64)
            val padV = dp(48)
            setPadding(padH, padV, padH, padV)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START,
            )
        }

        nowPlayingBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(0x9912161E.toInt())
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), 0x44FFFFFF)
            }
            val p = dp(16)
            setPadding(dp(20), p, dp(20), p)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(18) }
        }
        nowPlayingTitle = makeText(18f, Color.WHITE, bold = true)
        nowPlayingSub = makeText(13f, 0xCCFFFFFF.toInt(), bold = false)
        nowPlayingBox.addView(nowPlayingTitle)
        nowPlayingBox.addView(nowPlayingSub)
        hudColumn.addView(nowPlayingBox)

        clockText = makeText(74f, Color.WHITE, bold = false).apply {
            letterSpacing = 0.02f
            setShadowLayer(12f, 0f, 3f, 0x99000000.toInt())
        }
        hudColumn.addView(clockText)

        dateText = makeText(22f, 0xE6FFFFFF.toInt(), bold = false).apply {
            setShadowLayer(8f, 0f, 2f, 0x88000000.toInt())
        }
        hudColumn.addView(dateText)

        weatherTextView = makeText(18f, 0xDDFFFFFF.toInt(), bold = false).apply {
            setPadding(0, dp(8), 0, 0)
            setShadowLayer(8f, 0f, 2f, 0x88000000.toInt())
        }
        hudColumn.addView(weatherTextView)

        sceneText = makeText(13f, 0x99FFFFFF.toInt(), bold = false).apply {
            setPadding(0, dp(6), 0, 0)
        }
        hudColumn.addView(sceneText)

        container.addView(hudColumn)

        val currentTheme = store.current.theme
        slideIndex = slides.indexOfFirst { it.key == currentTheme }.takeIf { it >= 0 } ?: 0
        showSlide(slideIndex)

        val videoUrl = store.current.screensaverVideoUrl.trim()
        if (videoUrl.isNotBlank()) {
            startVideoBackdrop(videoUrl)
        } else {
            handler.postDelayed(slideRunnable, SLIDE_INTERVAL_MS)
        }

        updateClockAndNowPlaying()
        handler.postDelayed(tickRunnable, 5_000L)
        handler.postDelayed(driftRunnable, DRIFT_INTERVAL_MS)

        scope.launch {
            val prefs = store.current
            val loaded = runCatching { withContext(Dispatchers.IO) { WeatherRepository.forecast(prefs) } }.getOrNull()
            if (loaded != null) {
                forecast = loaded
                renderWeather(loaded)
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun startVideoBackdrop(url: String) {
        runCatching {
            val player = ExoPlayer.Builder(context).build().apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                setMediaItem(MediaItem.fromUri(url))
                addListener(
                    object : Player.Listener {
                        override fun onRenderedFirstFrame() {
                            playerView.visibility = View.VISIBLE
                        }

                        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                            playerView.visibility = View.GONE
                            handler.removeCallbacks(slideRunnable)
                            handler.postDelayed(slideRunnable, SLIDE_INTERVAL_MS)
                        }
                    },
                )
                prepare()
                playWhenReady = true
            }
            exo = player
            playerView.player = player
        }
    }

    private fun showSlide(index: Int) {
        val preset = slides[index % slides.size]
        photoView.animate().alpha(0.35f).setDuration(250L).withEndAction {
            photoView.setImageResource(preset.art)
            sceneText.text = preset.scene
            photoView.animate().alpha(1f).setDuration(500L).start()
        }.start()
    }

    private fun advanceSlide(delta: Int) {
        slideIndex = (slideIndex + delta + slides.size) % slides.size
        showSlide(slideIndex)
    }

    private fun updateClockAndNowPlaying() {
        val prefs = store.current
        clockText.text = clockLabel(prefs.clock24)
        val formatter = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault())
        dateText.text = LocalDate.now().format(formatter)

        val np = MediaSessionBridge.nowPlaying.value
        if (np != null) {
            nowPlayingBox.visibility = View.VISIBLE
            val status = if (np.isPlaying) "NOW PLAYING" else "PAUSED"
            nowPlayingTitle.text = "$status  ·  ${np.title}"
            nowPlayingSub.text = np.subtitle.ifBlank { if (np.isLive) "Live TV" else "AUSSIE" }
        } else {
            nowPlayingBox.visibility = View.GONE
        }
    }

    private fun renderWeather(w: Forecast) {
        val cond = weatherText(w.code)
        val sun = listOfNotNull(
            w.sunrise.takeIf { it.isNotBlank() }?.let { "Sunrise $it" },
            w.sunset.takeIf { it.isNotBlank() }?.let { "Sunset $it" },
        ).joinToString("  ·  ")
        val place = w.place.ifBlank { "Local" }
        weatherTextView.text = buildString {
            append("$place  ·  ${w.temp}°C  ·  $cond")
            if (sun.isNotBlank()) append("  ·  $sun")
        }
    }

    private fun applyOledDrift() {
        driftStep = (driftStep + 1) % DRIFT_OFFSETS.size
        val (dx, dy) = DRIFT_OFFSETS[driftStep]
        hudColumn.animate()
            .translationX(dp(dx).toFloat())
            .translationY(dp(dy).toFloat())
            .setDuration(1_200L)
            .start()
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                advanceSlide(1)
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                advanceSlide(-1)
                true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                MediaSessionBridge.togglePlayPause()
                handler.postDelayed({ updateClockAndNowPlaying() }, 200L)
                true
            }
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> false
            else -> {
                onWake()
                true
            }
        }
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        playerView.player = null
        runCatching { exo?.release() }
        exo = null
    }

    private fun makeText(sp: Float, color: Int, bold: Boolean): TextView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = Typeface.create("sans-serif-light", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), context.resources.displayMetrics).toInt()

    companion object {
        private const val SLIDE_INTERVAL_MS = 25_000L
        private const val DRIFT_INTERVAL_MS = 45_000L
        private val DRIFT_OFFSETS = listOf(0 to 0, 14 to -8, -10 to -14, 12 to -4, -14 to -10)
    }
}
