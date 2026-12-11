@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package ro.personalmedia.pms.player

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.Display
import android.view.WindowManager
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.audio.AudioCapabilities
import ro.personalmedia.pms.data.Capabilities

/**
 * What this device can really decode, read from the platform codec list, in the notation of the server
 * (`codec[:profile[:max level]]`, levels in tenths). Nothing is claimed that no decoder reports.
 */
object DeviceCapabilities {
    private fun decoders(mime: String): List<MediaCodecInfo> =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }

    private fun levels(mime: String, profile: Int): List<Int> =
        decoders(mime).flatMap { info ->
            runCatching { info.getCapabilitiesForType(mime).profileLevels.filter { it.profile == profile }.map { it.level } }.getOrDefault(emptyList())
        }

    private fun avcTenths(level: Int): Int = when {
        level >= CodecProfileLevel.AVCLevel62 -> 62
        level >= CodecProfileLevel.AVCLevel61 -> 61
        level >= CodecProfileLevel.AVCLevel6 -> 60
        level >= CodecProfileLevel.AVCLevel52 -> 52
        level >= CodecProfileLevel.AVCLevel51 -> 51
        level >= CodecProfileLevel.AVCLevel5 -> 50
        level >= CodecProfileLevel.AVCLevel42 -> 42
        level >= CodecProfileLevel.AVCLevel41 -> 41
        level >= CodecProfileLevel.AVCLevel4 -> 40
        level >= CodecProfileLevel.AVCLevel32 -> 32
        level >= CodecProfileLevel.AVCLevel31 -> 31
        level >= CodecProfileLevel.AVCLevel3 -> 30
        else -> 0
    }

    private val hevcSteps = listOf(
        CodecProfileLevel.HEVCMainTierLevel62 to 62, CodecProfileLevel.HEVCMainTierLevel61 to 61,
        CodecProfileLevel.HEVCMainTierLevel6 to 60, CodecProfileLevel.HEVCMainTierLevel52 to 52,
        CodecProfileLevel.HEVCMainTierLevel51 to 51, CodecProfileLevel.HEVCMainTierLevel5 to 50,
        CodecProfileLevel.HEVCMainTierLevel41 to 41, CodecProfileLevel.HEVCMainTierLevel4 to 40,
        CodecProfileLevel.HEVCMainTierLevel31 to 31, CodecProfileLevel.HEVCMainTierLevel3 to 30,
    )

    private fun hevcTenths(level: Int): Int {
        // A bit set per level; main and high tier bits sit next to each other, so test both.
        for ((main, tenths) in hevcSteps) if (level and (main or (main shl 1)) != 0) return tenths
        return 0
    }

    private fun topLevel(levels: List<Int>, tenths: (Int) -> Int): Int = levels.maxOfOrNull(tenths) ?: 0

    fun maxHeight(): Int {
        var best = 0
        for (mime in listOf(MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_VP9)) {
            for (info in decoders(mime)) {
                val vc = runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull() ?: continue
                when {
                    vc.isSizeSupported(3840, 2160) -> best = maxOf(best, 2160)
                    vc.isSizeSupported(1920, 1080) -> best = maxOf(best, 1080)
                    vc.isSizeSupported(1280, 720) -> best = maxOf(best, 720)
                }
            }
        }
        return if (best == 0) 720 else best
    }

    @Suppress("DEPRECATION")
    private fun displayHdr(context: Context): Boolean = try {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val d: Display = wm.defaultDisplay
        val types = if (Build.VERSION.SDK_INT >= 34) d.mode.supportedHdrTypes else d.hdrCapabilities?.supportedHdrTypes ?: IntArray(0)
        types.any { it == Display.HdrCapabilities.HDR_TYPE_HDR10 || it == Display.HdrCapabilities.HDR_TYPE_HLG }
    } catch (_: Exception) {
        false
    }

    private fun has(mime: String) = decoders(mime).isNotEmpty()

    fun build(context: Context, isTv: Boolean): Capabilities {
        val video = mutableListOf<String>()
        if (has(MediaFormat.MIMETYPE_VIDEO_AVC)) {
            val lv = topLevel(levels(MediaFormat.MIMETYPE_VIDEO_AVC, CodecProfileLevel.AVCProfileHigh), ::avcTenths)
            video += if (lv > 0) "h264:high:${lv / 10}.${lv % 10}" else "h264"
        }
        if (has(MediaFormat.MIMETYPE_VIDEO_HEVC)) {
            val main10 = levels(MediaFormat.MIMETYPE_VIDEO_HEVC, CodecProfileLevel.HEVCProfileMain10)
            val profile = if (main10.isNotEmpty()) "main10" else "main"
            val lv = topLevel(if (main10.isNotEmpty()) main10 else levels(MediaFormat.MIMETYPE_VIDEO_HEVC, CodecProfileLevel.HEVCProfileMain), ::hevcTenths)
            video += if (lv > 0) "hevc:$profile:${lv / 10}.${lv % 10}" else "hevc:$profile"
        }
        if (has(MediaFormat.MIMETYPE_VIDEO_VP9)) video += "vp9"
        if (has(MediaFormat.MIMETYPE_VIDEO_AV1)) video += "av1"

        val audio = mutableListOf<String>()
        val passthrough = runCatching { AudioCapabilities.getCapabilities(context, AudioAttributes.DEFAULT, null) }.getOrNull()
        fun pass(enc: Int) = passthrough?.supportsEncoding(enc) == true
        audio += "aac"
        if (has(MediaFormat.MIMETYPE_AUDIO_MPEG)) audio += "mp3"
        if (has(MediaFormat.MIMETYPE_AUDIO_AC3) || pass(C.ENCODING_AC3)) audio += "ac3"
        if (has(MediaFormat.MIMETYPE_AUDIO_EAC3) || pass(C.ENCODING_E_AC3)) audio += "eac3"
        if (has(MediaFormat.MIMETYPE_AUDIO_OPUS)) audio += "opus"
        if (has(MediaFormat.MIMETYPE_AUDIO_FLAC)) audio += "flac"
        if (has(MediaFormat.MIMETYPE_AUDIO_VORBIS)) audio += "vorbis"

        val channels = if (isTv) (passthrough?.maxChannelCount?.coerceIn(2, 8) ?: 2).let { if (it >= 6) 6 else 2 } else 2
        val hdr = displayHdr(context) && video.any { it.startsWith("hevc:main10") }
        return Capabilities(
            containers = listOf("mp4", "mkv", "webm", "mpegts"),
            video = video,
            audio = audio,
            maxHeight = maxHeight(),
            maxAudioChannels = channels,
            hdr = hdr,
            audioTrackSwitching = false,
            nativeHls = true,
        )
    }
}
