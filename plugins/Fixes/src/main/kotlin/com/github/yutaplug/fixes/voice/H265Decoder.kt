package com.github.yutaplug.fixes.voice

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaCrypto
import android.media.MediaFormat
import android.view.Surface
import com.aliucord.patcher.PreHook
import com.github.yutaplug.fixes.FixPatcher
import org.webrtc.AndroidVideoDecoder
import org.webrtc.EglBase
import org.webrtc.EncodedImage
import org.webrtc.HardwareVideoDecoderFactory
import org.webrtc.MediaCodecUtils
import org.webrtc.MediaCodecVideoDecoderFactory
import org.webrtc.MediaCodecWrapper
import org.webrtc.MediaCodecWrapperFactory
import org.webrtc.MediaCodecWrapperFactoryImpl
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoCodecStatus
import org.webrtc.VideoDecoder
import java.nio.ByteBuffer

/**
 * What the voice engine gets as its H264 decoder while a stream comes in H265: takes the H265 frame out of the H264 one
 * the engine knows about (see [H265]) and gives it to the phone's H265 decoder, run by WebRTC's own [AndroidVideoDecoder].
 */
internal class H265Decoder private constructor(private val inner: VideoDecoder) : VideoDecoder by inner {
    private var width = 1280
    private var height = 720

    override fun createNativeVideoDecoder() = 0L

    override fun decode(image: EncodedImage, info: VideoDecoder.DecodeInfo?): VideoCodecStatus {
        val packed = image.buffer.duplicate()
        val bytes = ByteArray(packed.remaining())
        packed.get(bytes)
        val frame = H265.unpack(bytes) ?: return VideoCodecStatus.ERROR // the engine asks for a key frame
        if (image.frameType == EncodedImage.FrameType.VideoFrameKey) {
            H265.size(frame)?.let {
                width = it[0]
                height = it[1]
            }
        }
        val real = EncodedImage.builder()
            .setBuffer(ByteBuffer.wrap(frame), null)
            .setEncodedWidth(width)
            .setEncodedHeight(height)
            .setCaptureTimeNs(image.captureTimeNs)
            .setFrameType(image.frameType)
            .setRotation(image.rotation)
            .createEncodedImage()
        return inner.decode(real, info)
    }

    /** [AndroidVideoDecoder] only has names for the formats it knows, so the right one is put in on the way. */
    private class HevcCodec(private val codec: MediaCodecWrapper) : MediaCodecWrapper by codec {
        override fun configure(format: MediaFormat, surface: Surface?, crypto: MediaCrypto?, flags: Int) {
            format.setString(MediaFormat.KEY_MIME, HEVC)
            codec.configure(format, surface, crypto, flags)
        }
    }

    companion object {
        private const val HEVC = "video/hevc"

        /** Whether the stream that's open comes in H265, so the engine's next H264 decoder has to be this one. */
        @Volatile var wanted = false

        private val sharedContext by lazy {
            MediaCodecVideoDecoderFactory::class.java.getDeclaredField("sharedContext").apply { isAccessible = true }
        }

        /** The phone's H265 decoder, a hardware one when there is one. Null without any. */
        private val decoder: MediaCodecInfo? by lazy {
            var software: MediaCodecInfo? = null
            var hardware: MediaCodecInfo? = null
            for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (info.isEncoder || !decodesHevc(info)) continue
                if (MediaCodecUtils.isSoftwareOnly(info)) software = software ?: info else hardware = hardware ?: info
            }
            hardware ?: software
        }

        private fun decodesHevc(info: MediaCodecInfo): Boolean {
            for (type in info.supportedTypes) if (type.equals(HEVC, ignoreCase = true)) return true
            return false
        }

        val isSupported get() = decoder != null

        fun patch(patcher: FixPatcher) {
            patcher.patch(
                HardwareVideoDecoderFactory::class.java.getDeclaredMethod("createDecoder", VideoCodecInfo::class.java),
                PreHook { param ->
                    if (!wanted || (param.args[0] as VideoCodecInfo).name != Relay.H264) return@PreHook
                    try {
                        param.result = create(sharedContext.get(param.thisObject) as EglBase.Context?) ?: return@PreHook
                        VoiceGateway.logger.info("decoding H265 with ${decoder?.name}")
                    } catch (e: Throwable) {
                        VoiceGateway.logger.error("couldn't make the H265 decoder", e)
                    }
                },
            )
        }

        private fun create(context: EglBase.Context?): VideoDecoder? {
            val info = decoder ?: return null
            val color = MediaCodecUtils.selectColorFormat(
                MediaCodecUtils.DECODER_COLOR_FORMATS,
                info.getCapabilitiesForType(HEVC),
            ) ?: MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
            val codecs = MediaCodecWrapperFactoryImpl()
            val hevc = MediaCodecWrapperFactory { name -> HevcCodec(codecs.createByCodecName(name)) }
            // The type only gives the name HevcCodec replaces.
            return H265Decoder(AndroidVideoDecoder(hevc, info.name, org.webrtc.VideoCodecMimeType.H264, color, context))
        }
    }
}
