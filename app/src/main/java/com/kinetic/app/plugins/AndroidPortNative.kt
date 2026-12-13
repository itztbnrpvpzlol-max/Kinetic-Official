package com.kinetic.app.plugins

/**
 * Loads explicitly trusted Android-native Adobe compatibility ports.
 * The desktop .aex/.plugin formats are not accepted by this loader.
 */
internal object AndroidPortNative {
    init { System.loadLibrary("kinetic_engine") }

    external fun nativeLoad(absolutePath: String): Long
    external fun nativeInfo(handle: Long): Array<String>?
    external fun nativeRender(
        handle: Long,
        effectMatchName: String,
        width: Int,
        height: Int,
        pixelFormat: Int,
        colorSpace: Int,
        compositionTimeSeconds: Double,
        frameRate: Double,
        frameIndex: Long,
        inputPixels: ByteArray,
        outputPixels: ByteArray,
        parametersJson: String
    ): Int
    external fun nativeUnload(handle: Long)
}

/** Process-local native port registry. Call render on a worker thread, never the UI thread. */
class AndroidPortRuntime {
    data class LoadedPort(val id: String, val version: String, internal val handle: Long)
    private val ports = LinkedHashMap<String, LoadedPort>()

    @Synchronized
    fun load(portId: String, verifiedLibrary: java.io.File): LoadedPort {
        require(portId.matches(Regex("[a-z0-9][a-z0-9._-]{1,79}")))
        require(verifiedLibrary.isFile && verifiedLibrary.canRead())
        ports[portId]?.let { return it }
        val handle = AndroidPortNative.nativeLoad(verifiedLibrary.absolutePath)
        require(handle != 0L) { "Native port loader returned an invalid handle." }
        val identity = AndroidPortNative.nativeInfo(handle)
        if (identity == null || identity.size < 2 || identity[0] != portId) {
            AndroidPortNative.nativeUnload(handle)
            throw IllegalStateException("Native port identity does not match its signed package manifest.")
        }
        return LoadedPort(identity[0], identity[1], handle).also { ports[portId] = it }
    }

    fun render(
        port: LoadedPort,
        packet: AdobePortRenderAdapter.FramePacket,
        outputPixels: ByteArray
    ): Int {
        require(outputPixels.size >= packet.inputPixels.size)
        return AndroidPortNative.nativeRender(
            port.handle, packet.effectMatchName, packet.width, packet.height,
            packet.pixelFormatCode, packet.colorSpaceCode, packet.compositionTimeSeconds,
            packet.frameRate, packet.frameIndex, packet.inputPixels, outputPixels,
            packet.parametersJson
        )
    }

    @Synchronized
    fun unload(portId: String): Boolean {
        val loaded = ports.remove(portId) ?: return false
        AndroidPortNative.nativeUnload(loaded.handle)
        return true
    }

    @Synchronized
    fun unloadAll() {
        ports.values.forEach { AndroidPortNative.nativeUnload(it.handle) }
        ports.clear()
    }
}
