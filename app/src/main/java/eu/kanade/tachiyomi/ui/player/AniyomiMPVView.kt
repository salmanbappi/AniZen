/*
 * Copyright 2024 Abdallah Mehiz
 * https://github.com/abdallahmehiz/mpvKt
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package eu.kanade.tachiyomi.ui.player

import android.content.Context
import android.os.Build
import android.os.Environment
import android.util.AttributeSet
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.Surface
import android.view.SurfaceHolder
import animiru.feature.mpvfiles.MpvConfig
import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.ui.player.controls.components.panels.toColorHexString
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.DecoderPreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitleAssOverride
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import eu.kanade.tachiyomi.util.system.findActivity
import `is`.xyz.mpv.BaseMPVView
import `is`.xyz.mpv.KeyMapping
import `is`.xyz.mpv.MPV
import logcat.LogPriority
import logcat.logcat
import uy.kohesive.injekt.injectLazy

// ANZ -->
class AniyomiMPVView(context: Context, attributes: AttributeSet?) : BaseMPVView(context, attributes) {

    private val playerPreferences: PlayerPreferences by injectLazy()
    private val decoderPreferences: DecoderPreferences by injectLazy()
    private val subtitlePreferences: SubtitlePreferences by injectLazy()
    private val audioPreferences: AudioPreferences by injectLazy()
    private val advancedPreferences: AdvancedPlayerPreferences by injectLazy()
    private val networkPreferences: NetworkPreferences by injectLazy()

    // ANZ -->
    private var sessionController: MpvSessionController? = null
    private var localIsExiting: Boolean = false

    var isExiting: Boolean
        get() = sessionController?.isExiting ?: localIsExiting
        set(value) {
            localIsExiting = value
            sessionController?.isExiting = value
        }

    private var pendingSurfaceFrameRate: Float? = null

    fun applySurfaceFrameRate(targetFps: Float) {
        pendingSurfaceFrameRate = targetFps
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val currentSurface = holder?.surface?.takeIf { it.isValid } ?: return
        val normalized = if (targetFps > 0f) targetFps else 0f
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                currentSurface.setFrameRate(
                    normalized,
                    Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                    Surface.CHANGE_FRAME_RATE_ALWAYS,
                )
            } else {
                currentSurface.setFrameRate(
                    normalized,
                    Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                )
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val controller = sessionController
        if (controller != null) {
            controller.attachSurface(holder) { super.surfaceCreated(it) }
            pendingSurfaceFrameRate?.let { applySurfaceFrameRate(it) }
            controller.withSession(Unit) { inst ->
                syncInterpolationDisplayFps(inst, decoderPreferences, context)
            }
        } else {
            super.surfaceCreated(holder)
            pendingSurfaceFrameRate?.let { applySurfaceFrameRate(it) }
            syncInterpolationDisplayFps(mpv, decoderPreferences, context)
        }
        if (decoderPreferences.smoothMotion().get()) {
            (context.findActivity() as? PlayerActivity)?.scheduleDisplayFpsResync()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val controller = sessionController
        if (controller != null) {
            controller.resizeSurface(width, height)
        } else {
            super.surfaceChanged(holder, format, width, height)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        val controller = sessionController
        if (controller != null) {
            controller.detachSurface()
        } else {
            super.surfaceDestroyed(holder)
        }
    }
    // ANZ <--

    private val optionNameRegex = Regex("""^(?:--)?([\w-]+)(?:=|$)""", RegexOption.MULTILINE)
    private val mpvOptionNames = optionNameRegex.findAll(advancedPreferences.mpvConf().get()).map {
        it.groupValues[1].removePrefix("no-")
    }.toSet()

    // Set mpv option unless it's present in mpv.conf
    private fun setSafeOptionString(name: String, value: String) {
        if (name in mpvOptionNames) return
        mpv?.setOptionString(name, value)
    }

    val duration: Int?
        get() = mpv?.getPropertyInt("duration")

    var timePos: Int?
        get() = mpv?.getPropertyInt("time-pos")
        set(position) {
            if (position != null) mpv?.setPropertyInt("time-pos", position)
        }

    var paused: Boolean?
        get() = mpv?.getPropertyBoolean("pause")
        set(paused) {
            if (paused != null) mpv?.setPropertyBoolean("pause", paused)
        }

    val hwdecActive: String
        get() = mpv?.getPropertyString("hwdec-current") ?: "no"

    // ANZ -->
    @Volatile
    var cachedVideoHeight: Int? = null

    @Volatile
    var cachedVideoAspect: Double? = null

    @Volatile
    var cachedVideoRotate: Int = 0

    fun getCachedVideoOutAspect(): Double? {
        return cachedVideoAspect?.let {
            if (it < MIN_VIDEO_ASPECT) return 0.0
            if (cachedVideoRotate % HALF_TURN_DEGREES == RIGHT_ANGLE_DEGREES) 1.0 / it else it
        }
    }
    // ANZ <--

    /**
     * Returns the video aspect ratio. Rotation is taken into account.
     */
    fun getVideoOutAspect(): Double? {
        return mpv?.getPropertyDouble("video-params/aspect")?.let {
            if (it < 0.001) return 0.0
            if ((mpv?.getPropertyInt("video-params/rotate") ?: 0) % 180 == 90) 1.0 / it else it
        }
    }

    // ANZ -->
    fun init(controller: MpvSessionController) {
        this.sessionController = controller
        controller.isExiting = localIsExiting
        this.mpv = controller.mpv
        // ANZ <--
        setVo(if (decoderPreferences.gpuNext().get()) "gpu-next" else "gpu")
        mpv?.setPropertyBoolean("pause", true)
        setSafeOptionString("profile", "fast")
        // ANZ -->
        mpv?.setOptionString("hwdec", resolveInterpolationHwdec(decoderPreferences))
        // ANZ <--

        val isHighQuality = decoderPreferences.highQualityScaling().get()
        val scaler = if (isHighQuality) "spline36" else "bilinear"
        setSafeOptionString("scale", scaler)
        setSafeOptionString("cscale", scaler)
        setSafeOptionString("dscale", scaler)
        setSafeOptionString("dither", if (isHighQuality) "fruit" else "no")
        // ANZ -->
        // Use fast bilinear swscale when CPU format=yuv420p runs so 2x-4x speed stays in sync
        setSafeOptionString("sws-fast", "yes")
        setSafeOptionString("sws-scaler", "fast-bilinear")
        // ANZ <--

        // ANZ -->
        applyInterpolation(mpv, decoderPreferences, context, this)
        // ANZ <--
        mpv?.setOptionString("msg-level", "all=" + if (networkPreferences.verboseLogging().get()) "v" else "warn")

        mpv?.setPropertyBoolean("input-default-bindings", true)

        mpv?.setOptionString("idle", "yes")
        mpv?.setOptionString("ytdl", "no")
        setSafeOptionString("tls-verify", "yes")
        setSafeOptionString("tls-ca-file", "${context.filesDir.path}/${MpvConfig.MPV_DIR}/cacert.pem")

        // We handle selecting this in the viewmodel
        mpv?.setOptionString("sid", "no")
        mpv?.setOptionString("aid", "no")

        // Limit demuxer cache since the defaults are too high for mobile devices
        // ANZ -->
        val preloadActive = playerPreferences.preloadNextEpisode().get()
        val cacheMegs = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) 32 else 64
        setSafeOptionString("demuxer-max-bytes", "${cacheMegs * 1024 * 1024}")
        setSafeOptionString("demuxer-max-back-bytes", "${cacheMegs * 1024 * 1024}")
        if (preloadActive) {
            setSafeOptionString("prefetch-playlist", "yes")
            setSafeOptionString("keep-open", "always")
            setSafeOptionString("gapless-audio", "yes")
        }
        // ANZ <--

        val screenshotDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        screenshotDir.mkdirs()
        mpv?.setOptionString("screenshot-directory", screenshotDir.path)

        VideoFilters.entries.forEach {
            val value = it.preference(decoderPreferences).get()
            mpv?.setOptionString(it.mpvProperty, value.toString())
        }

        // ANZ -->
        mpv?.setPropertyDouble("speed", playerPreferences.playerSpeed().get().toDouble())
        // ANZ <--
        // workaround for <https://github.com/mpv-player/mpv/issues/14651>
        setSafeOptionString("vd-lavc-film-grain", "cpu")

        postInitOptions()
        setupSubtitlesOptions()
        setupAudioOptions()
        observeProperties()
    }

    fun observeProperties() {
        for ((name, format) in observedProps) mpv?.observeProperty(name, format)
    }

    fun postInitOptions() {
        when (decoderPreferences.videoDebanding().get()) {
            Debanding.None -> {}
            // ANZ -->
            Debanding.CPU -> mpv?.setPropertyString(
                "vf",
                buildVFChain(
                    decoderPreferences,
                    bypassCpuDeband = playerPreferences.playerSpeed().get() > HIGH_SPEED_THRESHOLD,
                ),
            )
            // ANZ <--
            Debanding.GPU -> mpv?.setOptionString("deband", "yes")
        }

        // ANZ -->
        advancedPreferences.playerStatisticsPage().get().let {
            if (it in 1..5) {
                mpv?.command("script-binding", "stats/display-stats-toggle")
                mpv?.command("script-binding", "stats/display-page-$it")
            }
        }
        // ANZ <--
    }

    fun onKey(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_MULTIPLE || KeyEvent.isModifierKey(event.keyCode)) {
            return false
        }

        var mapped = KeyMapping[event.keyCode]
        if (mapped == null) {
            // Fallback to produced glyph
            if (!event.isPrintingKey) {
                if (event.repeatCount == 0) {
                    logcat(LogPriority.DEBUG) { "Unmapped non-printable key ${event.keyCode}" }
                }
                return false
            }

            val ch = event.unicodeChar
            if (ch.and(KeyCharacterMap.COMBINING_ACCENT) != 0) {
                return false // dead key
            }
            mapped = ch.toChar().toString()
        }

        if (event.repeatCount > 0) {
            return true // eat event but ignore it, mpv has its own key repeat
        }

        val mod: MutableList<String> = mutableListOf()
        event.isShiftPressed && mod.add("shift")
        event.isCtrlPressed && mod.add("ctrl")
        event.isAltPressed && mod.add("alt")
        event.isMetaPressed && mod.add("meta")

        val action = if (event.action == KeyEvent.ACTION_DOWN) "keydown" else "keyup"
        mod.add(mapped)
        mpv?.command(action, mod.joinToString("+"))

        return true
    }

    private val observedProps = mapOf(
        "pause" to MPV.mpvFormat.MPV_FORMAT_FLAG,
        "video-params/aspect" to MPV.mpvFormat.MPV_FORMAT_DOUBLE,
        // ANZ -->
        "video-params/h" to MPV.mpvFormat.MPV_FORMAT_INT64,
        "video-params/rotate" to MPV.mpvFormat.MPV_FORMAT_INT64,
        // ANZ <--
        "eof-reached" to MPV.mpvFormat.MPV_FORMAT_FLAG,

        "user-data/aniyomi/show_text" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/toggle_ui" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/show_panel" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/software_keyboard" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/set_button_title" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/reset_button_title" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/toggle_button" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/switch_episode" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/pause" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_by" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_to" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_by_with_text" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_to_with_text" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/launch_int_picker" to MPV.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/show_seek_text" to MPV.mpvFormat.MPV_FORMAT_STRING,
    )

    private fun setupAudioOptions() {
        mpv?.setOptionString("alang", audioPreferences.preferredAudioLanguages().get())
        mpv?.setOptionString("audio-delay", (audioPreferences.audioDelay().get() / 1000.0).toString())
        mpv?.setOptionString("audio-pitch-correction", audioPreferences.enablePitchCorrection().get().toString())
        mpv?.setOptionString("volume-max", (audioPreferences.volumeBoostCap().get() + 100).toString())
    }

    private fun setupSubtitlesOptions() {
        mpv?.setOptionString("sub-delay", (subtitlePreferences.subtitlesDelay().get() / 1000.0).toString())
        mpv?.setOptionString("sub-speed", subtitlePreferences.subtitlesSpeed().get().toString())
        mpv?.setOptionString(
            "secondary-sub-delay",
            (subtitlePreferences.subtitlesSecondaryDelay().get() / 1000.0).toString(),
        )

        mpv?.setOptionString("sub-font", subtitlePreferences.subtitleFont().get())
        subtitlePreferences.overrideSubsASS().get().let {
            mpv?.setOptionString("sub-ass-override", it.value)
            if (it != SubtitleAssOverride.No) {
                mpv?.setOptionString("sub-ass-justify", "yes")
            }
        }
        mpv?.setOptionString("sub-font-size", subtitlePreferences.subtitleFontSize().get().toString())
        mpv?.setOptionString("sub-bold", if (subtitlePreferences.boldSubtitles().get()) "yes" else "no")
        mpv?.setOptionString("sub-italic", if (subtitlePreferences.italicSubtitles().get()) "yes" else "no")
        mpv?.setOptionString("sub-justify", subtitlePreferences.subtitleJustification().get().value)
        mpv?.setOptionString("sub-color", subtitlePreferences.textColorSubtitles().get().toColorHexString())
        mpv?.setOptionString(
            "sub-back-color",
            subtitlePreferences.backgroundColorSubtitles().get().toColorHexString(),
        )
        mpv?.setOptionString("sub-outline-color", subtitlePreferences.borderColorSubtitles().get().toColorHexString())
        mpv?.setOptionString("sub-outline-size", subtitlePreferences.subtitleBorderSize().get().toString())
        mpv?.setOptionString("sub-border-style", subtitlePreferences.borderStyleSubtitles().get().value)
        mpv?.setOptionString("sub-shadow-offset", subtitlePreferences.shadowOffsetSubtitles().get().toString())
        mpv?.setOptionString("sub-pos", subtitlePreferences.subtitlePos().get().toString())
        mpv?.setOptionString("sub-scale", subtitlePreferences.subtitleFontScale().get().toString())
    }

    // ANZ -->
    private companion object {
        const val MIN_VIDEO_ASPECT = 0.001
        const val RIGHT_ANGLE_DEGREES = 90
        const val HALF_TURN_DEGREES = 180
    }
    // ANZ <--
}
// ANZ <--
