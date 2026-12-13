package com.kinetic.app.plugins

import android.content.Context
import android.os.Build
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Dual ARM64 Windows-plugin execution bootstrap.
 *
 * Runtime bundles are installed under filesDir/windows-plugin-runtime:
 *
 *   proot
 *   hangover/rootfs/usr/bin/wine
 *   hangover/rootfs/usr/lib/... (Hangover + FEX runtime)
 *   box64/rootfs/usr/bin/box64
 *   box64/rootfs/usr/bin/wine
 *   box64/rootfs/usr/lib/... (Box64 + x86_64 Wine runtime)
 *
 * Both backends run the same AEXLO Windows bridge. The bridge is responsible for
 * the Adobe PF host; this class only provides the Windows execution environment.
 */
class WindowsPluginRuntime(context: Context) {
    enum class Backend(val id: String) {
        HANGOVER_FEX("hangover-fex"),
        WINE_BOX64("wine-box64")
    }

    data class BackendStatus(
        val backend: Backend,
        val available: Boolean,
        val detail: String
    )

    data class LaunchSpec(
        val backend: Backend,
        val command: List<String>,
        val workingDirectory: File,
        val winePrefix: File,
        val pluginGuestPath: String,
        val bridgeGuestPath: String
    )

    private val app = context.applicationContext
    private val root = File(app.filesDir, "windows-plugin-runtime")
    private val proot = File(root, "proot")
    private val bridge = File(root, "aexlo-bridge.exe")
    private val hangoverRoot = File(root, "hangover/rootfs")
    private val box64Root = File(root, "box64/rootfs")

    fun backendStatuses(): List<BackendStatus> {
        if (Build.SUPPORTED_ABIS.none { it == "arm64-v8a" }) {
            return listOf(
                BackendStatus(Backend.HANGOVER_FEX, false, "Requires Android ARM64."),
                BackendStatus(Backend.WINE_BOX64, false, "Requires Android ARM64.")
            )
        }
        return listOf(
            status(Backend.HANGOVER_FEX, hangoverRoot, listOf(
                "usr/bin/wine",
                "usr/lib/wine/aarch64-windows/libarm64ecfex.dll"
            )),
            status(Backend.WINE_BOX64, box64Root, listOf(
                "usr/bin/box64",
                "usr/bin/wine"
            ))
        )
    }

    private fun status(backend: Backend, rootfs: File, required: List<String>): BackendStatus {
        val missing = buildList {
            if (!proot.isFile || !proot.canExecute()) add("Android PRoot executable")
            if (!bridge.isFile) add("AEXLO bridge executable")
            if (!rootfs.isDirectory) add("Linux root filesystem")
            required.forEach { if (!File(rootfs, it).isFile) add(it) }
        }
        return BackendStatus(
            backend,
            missing.isEmpty(),
            if (missing.isEmpty()) "Runtime files detected; plugin host handshake still required."
            else "Missing: ${missing.joinToString()}"
        )
    }

    /** Builds a PRoot command for either route without silently substituting one backend. */
    fun createLaunchSpec(
        backend: Backend,
        pluginFile: File,
        pluginId: String
    ): LaunchSpec {
        require(Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }) {
            "Windows x86-64 plugins require an ARM64 execution backend on this device."
        }
        require(pluginFile.isFile && pluginFile.canRead()) { "The imported .aex file is unavailable." }
        require(pluginFile.extension.equals("aex", ignoreCase = true)) { "Only Windows .aex plugins use this runtime." }
        require(pluginId.matches(Regex("[A-Fa-f0-9-]{36}"))) { "Invalid plugin identifier." }
        val rootfs = when (backend) {
            Backend.HANGOVER_FEX -> hangoverRoot
            Backend.WINE_BOX64 -> box64Root
        }
        val required = backendStatuses().first { it.backend == backend }
        check(required.available) { required.detail }
        check(bridge.isFile) { "AEXLO Windows bridge has not been installed." }

        val stagedPlugin = File(root, "plugins/$pluginId/${pluginFile.name}")
        stagedPlugin.parentFile?.mkdirs()
        if (stagedPlugin.canonicalFile != pluginFile.canonicalFile) {
            pluginFile.copyTo(stagedPlugin, overwrite = true)
        }
        val guestPlugin = "/kinetic/plugins/$pluginId/${pluginFile.name}"
        val guestBridge = "/kinetic/aexlo-bridge.exe"
        val prefix = File(root, "prefixes/$pluginId/${backend.id}").apply { mkdirs() }
        val base = mutableListOf(
            proot.absolutePath, "-0", "-r", rootfs.absolutePath,
            "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-b", "${root.absolutePath}:/kinetic",
            "-w", "/kinetic"
        )
        when (backend) {
            Backend.HANGOVER_FEX -> {
                base += listOf(
                    "/usr/bin/env",
                    "WINEPREFIX=/kinetic/prefixes/$pluginId/${backend.id}",
                    "HODLL64=libarm64ecfex.dll",
                    "/usr/bin/wine", guestBridge, "--plugin", guestPlugin
                )
            }
            Backend.WINE_BOX64 -> {
                base += listOf(
                    "/usr/bin/env",
                    "WINEPREFIX=/kinetic/prefixes/$pluginId/${backend.id}",
                    "/usr/bin/box64", "/usr/bin/wine", guestBridge,
                    "--plugin", guestPlugin
                )
            }
        }
        return LaunchSpec(backend, base, root, prefix, guestPlugin, guestBridge)
    }

    /**
     * Starts the selected backend. Caller must run this off the UI thread and must
     * supervise the process, enforce a timeout, and validate the AEXLO host handshake.
     */
    fun launch(spec: LaunchSpec): Process {
        check(spec.command.isNotEmpty())
        return ProcessBuilder(spec.command)
            .directory(spec.workingDirectory)
            .redirectErrorStream(true)
            .start()
    }

    fun terminate(process: Process, timeoutMs: Long = 1500L): Boolean {
        process.destroy()
        if (process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) return true
        process.destroyForcibly()
        return process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
    }
}
