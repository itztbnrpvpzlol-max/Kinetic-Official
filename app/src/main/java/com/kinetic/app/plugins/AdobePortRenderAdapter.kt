package com.kinetic.app.plugins

import org.json.JSONObject

/**
 * Converts a Kinetic render request into the stable v1 native-port frame
 * contract. The renderer owns pixel buffers; this adapter never retains them.
 */
object AdobePortRenderAdapter {
    enum class PixelFormat(val code: Int, val bytesPerPixel: Int) {
        RGBA8(1, 4), RGBA16F(2, 8)
    }

    enum class ColorSpace(val code: Int) { SRGB(1), LINEAR(2) }

    data class FrameInput(
        val width: Int,
        val height: Int,
        val pixelFormat: PixelFormat,
        val colorSpace: ColorSpace,
        val compositionTimeSeconds: Double,
        val frameRate: Double,
        val frameIndex: Long,
        val inputPixels: ByteArray,
        val outputCapacityBytes: Int
    )

    data class FramePacket(
        val effectMatchName: String,
        val width: Int,
        val height: Int,
        val pixelFormatCode: Int,
        val colorSpaceCode: Int,
        val compositionTimeSeconds: Double,
        val frameRate: Double,
        val frameIndex: Long,
        val parametersJson: String,
        val inputPixels: ByteArray,
        val outputCapacityBytes: Int
    )

    fun createPacket(
        effect: AdobeCompatibilityPort.PortEffect,
        input: FrameInput,
        adobeParameterValues: Map<String, Float>
    ): FramePacket {
        require(input.width in 1..16384 && input.height in 1..16384) { "Invalid render dimensions." }
        val expectedBytes = input.width.toLong() * input.height.toLong() * input.pixelFormat.bytesPerPixel
        require(expectedBytes <= MAX_FRAME_BYTES && input.inputPixels.size.toLong() == expectedBytes) {
            "Input frame buffer size does not match dimensions and pixel format."
        }
        require(input.outputCapacityBytes.toLong() >= expectedBytes && input.outputCapacityBytes <= MAX_FRAME_BYTES) {
            "Output frame buffer is too small or exceeds the port frame limit."
        }
        require(input.compositionTimeSeconds.isFinite() && input.compositionTimeSeconds >= 0.0) {
            "Invalid composition time."
        }
        require(input.frameRate.isFinite() && input.frameRate in 0.1..1000.0 && input.frameIndex >= 0L) {
            "Invalid frame timing."
        }
        val mapped = AdobeCompatibilityPort.mapParameters(effect, adobeParameterValues)
        val values = JSONObject()
        effect.parameters.forEach { parameter ->
            val value = mapped[parameter.id] ?: parameter.defaultValue
            require(value.isFinite()) { "Invalid value for ${parameter.id}." }
            values.put(parameter.id, value.toDouble())
        }
        return FramePacket(
            effect.matchName, input.width, input.height, input.pixelFormat.code,
            input.colorSpace.code, input.compositionTimeSeconds, input.frameRate,
            input.frameIndex, values.toString(), input.inputPixels, input.outputCapacityBytes
        )
    }

    private const val MAX_FRAME_BYTES = 256L * 1024L * 1024L
}
