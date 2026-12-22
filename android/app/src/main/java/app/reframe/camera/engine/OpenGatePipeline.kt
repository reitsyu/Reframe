package app.reframe.camera.engine

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Size
import android.view.Surface
import java.io.File

/**
 * Open Gate Downscale Presets:
 * Keeps 100% of the 4:3 sensor vertical height while GPU-downscaling the frame
 * via EGL/GLES2 into MediaCodec's input Surface before encoding.
 * Avoids cropping to 16:9 and dramatically lowers storage and thermals compared to 4K OG.
 */
enum class OpenGatePreset(
    val shortLabel: String,
    val outputWidth: Int,
    val outputHeight: Int,
    val baseBitrateMbps: Int,
    val isDownscaledFrom4K: Boolean
) {
    OG_4K("4K OG", 3840, 2880, 145, false),
    OG_32K("3.2K OG", 3200, 2400, 105, true),
    OG_28K("2.8K OG", 2816, 2112, 82, true),
    OG_2K("2K OG", 2048, 1536, 54, true),
    OG_1440("1440 OG", 1920, 1440, 42, true),
    OG_1080("1080 OG", 1440, 1080, 26, true),
    CROP_4K_169("4K 16:9", 3840, 2160, 112, false)
}

class OpenGatePipeline(
    private val preset: OpenGatePreset,
    private val fps: Int = 24,
    private val tenBitHevc: Boolean = true,
    private val outputFile: File
) {
    private var encoder: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var trackIndex = -1
    private var muxerStarted = false

    var inputSurface: Surface? = null
        private set

    fun prepare(): Surface {
        val mime = if (tenBitHevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val format = MediaFormat.createVideoFormat(mime, preset.outputWidth, preset.outputHeight).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            )
            setInteger(MediaFormat.KEY_BIT_RATE, preset.baseBitrateMbps * 1_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (tenBitHevc) {
                setInteger(
                    MediaFormat.KEY_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
                )
            }
        }

        encoder = MediaCodec.createEncoderByType(mime).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = createInputSurface()
            start()
        }

        muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        return inputSurface!!
    }

    /**
     * Drains encoded packets into the MP4 container. Call from encoder coroutine / handler loop.
     */
    fun drainEncoder(endOfStream: Boolean = false) {
        val codec = encoder ?: return
        val mediaMuxer = muxer ?: return
        if (endOfStream) codec.signalEndOfInputStream()

        val bufferInfo = MediaCodec.BufferInfo()
        while (true) {
            val index = codec.dequeueOutputBuffer(bufferInfo, 10_000)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) break
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    trackIndex = mediaMuxer.addTrack(codec.outputFormat)
                    mediaMuxer.start()
                    muxerStarted = true
                }
                index >= 0 -> {
                    val outputBuffer = codec.getOutputBuffer(index) ?: continue
                    if (bufferInfo.size > 0 && muxerStarted) {
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                        mediaMuxer.writeSampleData(trackIndex, outputBuffer, bufferInfo)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }
    }

    fun release() {
        drainEncoder(endOfStream = true)
        encoder?.stop()
        encoder?.release()
        encoder = null
        if (muxerStarted) {
            muxer?.stop()
        }
        muxer?.release()
        muxer = null
        muxerStarted = false
        inputSurface?.release()
        inputSurface = null
    }

    fun targetSize(): Size = Size(preset.outputWidth, preset.outputHeight)
}
