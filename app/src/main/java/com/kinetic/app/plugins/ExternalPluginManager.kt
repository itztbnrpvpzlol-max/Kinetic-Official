package com.kinetic.app.plugins

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.io.ByteArrayOutputStream
import java.util.zip.ZipFile

enum class ExternalPluginType(val label: String) {
    AE_WINDOWS_NATIVE("After Effects native effect (.aex)"),
    AE_MACOS_NATIVE("After Effects native bundle (.plugin)"),
    EXTENDSCRIPT("ExtendScript script (.jsx)"),
    EXTENDSCRIPT_BINARY("Compiled ExtendScript (.jsxbin)"),
    CEP_EXTENSION("CEP panel / extension (.zxp)"),
    UXP_EXTENSION("UXP plugin (.ccx)"),
    ANIMATION_PRESET("After Effects animation preset (.ffx)"),
    UNKNOWN("Unrecognized plugin package")
}

enum class ExternalPluginStatus(val label: String, val detail: String) {
    IMPORTED_NEEDS_HOST("Imported · host adapter required", "The package is stored and identified, but its Adobe host APIs are not available in Kinetic yet."),
    NATIVE_INCOMPATIBLE("Native binary · not Android compatible", "This binary targets Windows or macOS. It needs a compatible source port and a Kinetic host adapter before it can execute."),
    SCRIPT_PARTIAL_RUNTIME("ExtendScript · partial compatibility", "Plain .jsx scripts can use Kinetic's sandboxed subset of the ExtendScript API. Adobe-only APIs and JSXBIN are not supported."),
    JSXBIN_UNSUPPORTED("Compiled ExtendScript · unsupported", "JSXBIN is a proprietary compiled format and cannot currently be executed by Kinetic."),
    CEP_PANEL_PREVIEW("CEP panel · sandbox preview", "HTML/CSS/JavaScript panel UI can be previewed locally. CEP services, Node modules and the After Effects scripting host are not fully implemented."),
    UXP_PANEL_PREVIEW("UXP panel · sandbox preview", "HTML/CSS/JavaScript panel UI can be previewed locally. UXP modules and the full After Effects DOM are not yet implemented."),
    PRESET_NEEDS_TRANSLATOR("Animation preset · translator required", "The preset is preserved. Its property and animation data must be translated into Kinetic keyframes before applying."),
    UNKNOWN_INSPECTED("Imported · format not recognized", "The original file is preserved. Kinetic could not identify a supported Adobe plugin package structure.")
}

data class ExternalPluginPackage(
    val id: String,
    val fileName: String,
    val type: ExternalPluginType,
    val status: ExternalPluginStatus,
    val sizeBytes: Long,
    val importedAt: Long,
    val packageEntries: List<String>,
    val manifestName: String?,
    val manifestVersion: String?,
    val manifestAuthor: String?,
    val originalFile: File
)

sealed class ExternalPluginImportResult {
    data class Success(val packageInfo: ExternalPluginPackage) : ExternalPluginImportResult()
    data class Failure(val message: String) : ExternalPluginImportResult()
}

/**
 * Safe intake and inventory for user-supplied Adobe plugin packages.
 *
 * This deliberately does not load native code, execute scripts, or run Adobe host APIs.
 * Importing a file is kept separate from claiming that its runtime is supported.
 */
class ExternalPluginManager(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "external-ae-plugins").apply { mkdirs() }
    private val androidPorts = AndroidPortManager(appContext)
    private val androidPortRuntime = AndroidPortRuntime()
    private val windowsPluginRuntime = WindowsPluginRuntime(appContext)

    /** Reports readiness of both ARM64 Windows-plugin execution backends. */
    fun windowsPluginBackendStatuses(): List<WindowsPluginRuntime.BackendStatus> =
        windowsPluginRuntime.backendStatuses()

    /** Creates a launch specification for the selected Windows runtime route. */
    fun createWindowsPluginLaunchSpec(
        pluginId: String,
        backend: WindowsPluginRuntime.Backend
    ): WindowsPluginRuntime.LaunchSpec {
        val plugin = installedPackages().firstOrNull { it.id == pluginId }
            ?: throw IllegalArgumentException("Imported plugin was not found.")
        require(plugin.type == ExternalPluginType.AE_WINDOWS_NATIVE) {
            "Only Windows .aex plugins can use the Windows compatibility runtime."
        }
        return windowsPluginRuntime.createLaunchSpec(backend, plugin.originalFile, plugin.id)
    }

    /** Starts the selected backend. Must be called from a worker thread. */
    fun launchWindowsPluginRuntime(spec: WindowsPluginRuntime.LaunchSpec): Process =
        windowsPluginRuntime.launch(spec)

    fun stopWindowsPluginRuntime(process: Process): Boolean =
        windowsPluginRuntime.terminate(process)

    /** Installs a Kinetic Android compatibility port from a .zip package. */
    fun installAndroidPort(uri: Uri): AndroidPortManager.InstallResult = androidPorts.install(uri)

    fun installedAndroidPorts(): List<AndroidPortManager.InstalledPort> = androidPorts.installedPorts()

    fun trustAndroidPort(portId: String, trusted: Boolean): Boolean =
        androidPorts.setTrusted(portId, trusted)

    fun trustedAndroidPortLibrary(portId: String): File? = androidPorts.trustedLibrary(portId)

    /** Loads a trusted, integrity-verified Android-native port into the in-process host. */
    fun activateAndroidPort(portId: String): AndroidPortRuntime.LoadedPort {
        val library = androidPorts.trustedLibrary(portId)
            ?: throw SecurityException("This port is not trusted or its installed library failed integrity verification.")
        return androidPortRuntime.load(portId, library)
    }

    /** Executes one declared port effect through the v1 frame ABI. Invoke from a render worker. */
    fun renderAndroidPortEffect(
        portId: String,
        effectMatchName: String,
        input: AdobePortRenderAdapter.FrameInput,
        parameterValues: Map<String, Float>
    ): ByteArray {
        val installed = androidPorts.installedPorts().firstOrNull { it.id == portId }
            ?: throw IllegalArgumentException("Android port is not installed.")
        val effect = installed.effects.firstOrNull { it.matchName == effectMatchName }
            ?: throw IllegalArgumentException("Effect '$effectMatchName' is not declared by port '$portId'.")
        val loaded = activateAndroidPort(portId)
        val packet = AdobePortRenderAdapter.createPacket(effect, input, parameterValues)
        val output = ByteArray(packet.outputCapacityBytes)
        val status = androidPortRuntime.render(loaded, packet, output)
        check(status == 0) { "Android port render failed with status $status." }
        return output
    }

    fun deactivateAndroidPort(portId: String): Boolean = androidPortRuntime.unload(portId)

    fun installedPackages(): List<ExternalPluginPackage> =
        root.listFiles { f -> f.isDirectory && File(f, "metadata.json").isFile }
            ?.mapNotNull { runCatching { readPackage(it) }.getOrNull() }
            ?.sortedByDescending { it.importedAt } ?: emptyList()

    fun import(uri: Uri): ExternalPluginImportResult {
        val id = UUID.randomUUID().toString()
        val staging = File(root, ".$id.importing")
        return try {
            staging.mkdirs()
            val displayName = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "plugin-package"
            val candidateName = displayName.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[^A-Za-z0-9._ -]"), "_").take(120)
            val safeName = candidateName.takeUnless { it == "." || it == ".." || it.equals("metadata.json", true) }
                .orEmpty().ifBlank { "plugin-package" }
            val original = File(staging, safeName)
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IllegalArgumentException("Kinetic couldn't open the selected file.")
            input.use { source ->
                original.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_FILE_BYTES) throw IllegalArgumentException("Plugin package exceeds the 256 MB import limit.")
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (!original.isFile || original.length() == 0L) throw IllegalArgumentException("The selected plugin file is empty.")
            val inspection = inspect(original)
            val pkg = ExternalPluginPackage(
                id, safeName, inspection.type, inspection.status, original.length(), System.currentTimeMillis(),
                inspection.entries, inspection.name, inspection.version, inspection.author, original
            )
            writeMetadata(staging, pkg)
            val destination = File(root, id)
            if (!staging.renameTo(destination)) throw IllegalStateException("Kinetic couldn't finish storing this plugin.")
            ExternalPluginImportResult.Success(readPackage(destination))
        } catch (error: Exception) {
            staging.deleteRecursively()
            ExternalPluginImportResult.Failure(error.message ?: "Plugin import failed.")
        }
    }

    fun remove(id: String): Boolean {
        if (!Regex("[A-Fa-f0-9-]{36}").matches(id)) return false
        return File(root, id).deleteRecursively()
    }

    private data class Inspection(
        val type: ExternalPluginType,
        val status: ExternalPluginStatus,
        val entries: List<String> = emptyList(),
        val name: String? = null,
        val version: String? = null,
        val author: String? = null
    )

    private fun inspect(file: File): Inspection {
        val ext = file.extension.lowercase()
        return when (ext) {
            "aex" -> Inspection(ExternalPluginType.AE_WINDOWS_NATIVE, ExternalPluginStatus.NATIVE_INCOMPATIBLE)
            "plugin" -> Inspection(ExternalPluginType.AE_MACOS_NATIVE, ExternalPluginStatus.NATIVE_INCOMPATIBLE)
            "jsx" -> Inspection(ExternalPluginType.EXTENDSCRIPT, ExternalPluginStatus.SCRIPT_PARTIAL_RUNTIME)
            "jsxbin" -> Inspection(ExternalPluginType.EXTENDSCRIPT_BINARY, ExternalPluginStatus.JSXBIN_UNSUPPORTED)
            "ffx" -> Inspection(ExternalPluginType.ANIMATION_PRESET, ExternalPluginStatus.PRESET_NEEDS_TRANSLATOR)
            "zxp" -> inspectArchive(file, ExternalPluginType.CEP_EXTENSION)
            "ccx" -> inspectArchive(file, ExternalPluginType.UXP_EXTENSION)
            "zip" -> inspectArchive(file, null)
            else -> Inspection(ExternalPluginType.UNKNOWN, ExternalPluginStatus.UNKNOWN_INSPECTED)
        }
    }

    private fun inspectArchive(file: File, expected: ExternalPluginType?): Inspection {
        return try {
            ZipFile(file).use { zip ->
                val names = zip.entries().asSequence().filterNot { it.isDirectory }
                    .map { it.name.replace('\\', '/') }.take(MAX_ARCHIVE_ENTRIES + 1).toList()
                if (names.size > MAX_ARCHIVE_ENTRIES) throw IllegalArgumentException("Plugin archive contains too many files.")
                if (names.any { it.startsWith("/") || it.split('/').any { part -> part == ".." } }) {
                    throw IllegalArgumentException("Plugin archive contains an unsafe path.")
                }
                val manifestPath = names.firstOrNull { it.substringAfterLast('/') == "manifest.json" }
                val uxpManifest = manifestPath?.let { path ->
                    zip.getEntry(path)?.let { entry ->
                        runCatching {
                            zip.getInputStream(entry).use { stream -> JSONObject(readLimitedText(stream, 256 * 1024)) }
                        }.getOrNull()
                    }
                }
                val uxpTargetsAfterEffects = uxpManifest?.optJSONArray("host")?.let { hosts ->
                    (0 until hosts.length()).any { hosts.optJSONObject(it)?.optString("app") == "AEFT" }
                } == true
                val type = when {
                    names.any { it.equals("CSXS/manifest.xml", true) } -> ExternalPluginType.CEP_EXTENSION
                    names.any { it.endsWith(".aex", true) } -> ExternalPluginType.AE_WINDOWS_NATIVE
                    names.any { it.endsWith(".plugin/Contents/Info.plist", true) || it.contains(".plugin/") } -> ExternalPluginType.AE_MACOS_NATIVE
                    names.any { it.endsWith(".jsxbin", true) } -> ExternalPluginType.EXTENDSCRIPT_BINARY
                    names.any { it.endsWith(".jsx", true) } -> ExternalPluginType.EXTENDSCRIPT
                    names.any { it.endsWith(".ffx", true) } -> ExternalPluginType.ANIMATION_PRESET
                    expected == ExternalPluginType.UXP_EXTENSION || uxpTargetsAfterEffects -> ExternalPluginType.UXP_EXTENSION
                    expected != null -> expected
                    else -> ExternalPluginType.UNKNOWN
                }
                var name: String? = null
                var version: String? = null
                var author: String? = null
                if (manifestPath != null && type == ExternalPluginType.UXP_EXTENSION && uxpManifest != null) {
                    name = uxpManifest.optString("name").takeIf { it.isNotBlank() }
                    version = uxpManifest.optString("version").takeIf { it.isNotBlank() }
                    author = uxpManifest.optString("author").takeIf { it.isNotBlank() }
                }
                val status = when (type) {
                    ExternalPluginType.CEP_EXTENSION -> ExternalPluginStatus.CEP_PANEL_PREVIEW
                    ExternalPluginType.UXP_EXTENSION -> ExternalPluginStatus.UXP_PANEL_PREVIEW
                    ExternalPluginType.AE_WINDOWS_NATIVE, ExternalPluginType.AE_MACOS_NATIVE -> ExternalPluginStatus.NATIVE_INCOMPATIBLE
                    ExternalPluginType.EXTENDSCRIPT -> ExternalPluginStatus.SCRIPT_PARTIAL_RUNTIME
                    ExternalPluginType.EXTENDSCRIPT_BINARY -> ExternalPluginStatus.JSXBIN_UNSUPPORTED
                    ExternalPluginType.ANIMATION_PRESET -> ExternalPluginStatus.PRESET_NEEDS_TRANSLATOR
                    else -> ExternalPluginStatus.UNKNOWN_INSPECTED
                }
                Inspection(type, status, names.take(80), name, version, author)
            }
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (_: Exception) {
            Inspection(expected ?: ExternalPluginType.UNKNOWN, ExternalPluginStatus.UNKNOWN_INSPECTED)
        }
    }

    private fun readLimitedText(input: java.io.InputStream, limit: Int): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > limit) throw IllegalArgumentException("Plugin manifest exceeds the 256 KB inspection limit.")
            output.write(buffer, 0, count)
        }
        return output.toByteArray().toString(Charsets.UTF_8)
    }

    private fun queryDisplayName(uri: Uri): String? =
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private fun writeMetadata(directory: File, pkg: ExternalPluginPackage) {
        val json = JSONObject().apply {
            put("id", pkg.id); put("fileName", pkg.fileName); put("type", pkg.type.name)
            put("status", pkg.status.name); put("sizeBytes", pkg.sizeBytes); put("importedAt", pkg.importedAt)
            put("entries", org.json.JSONArray(pkg.packageEntries))
            put("manifestName", pkg.manifestName ?: JSONObject.NULL)
            put("manifestVersion", pkg.manifestVersion ?: JSONObject.NULL)
            put("manifestAuthor", pkg.manifestAuthor ?: JSONObject.NULL)
        }
        File(directory, "metadata.json").writeText(json.toString())
    }

    private fun readPackage(directory: File): ExternalPluginPackage {
        val json = JSONObject(File(directory, "metadata.json").readText())
        val original = File(directory, json.getString("fileName"))
        require(original.isFile && original.canonicalFile.parentFile == directory.canonicalFile) { "Plugin file is missing." }
        return ExternalPluginPackage(
            json.getString("id"), json.getString("fileName"),
            ExternalPluginType.valueOf(json.getString("type")),
            runCatching { ExternalPluginStatus.valueOf(json.getString("status")) }.getOrElse {
                when (ExternalPluginType.valueOf(json.getString("type"))) {
                    ExternalPluginType.EXTENDSCRIPT -> ExternalPluginStatus.SCRIPT_PARTIAL_RUNTIME
                    ExternalPluginType.EXTENDSCRIPT_BINARY -> ExternalPluginStatus.JSXBIN_UNSUPPORTED
                    ExternalPluginType.CEP_EXTENSION -> ExternalPluginStatus.CEP_PANEL_PREVIEW
                    ExternalPluginType.UXP_EXTENSION -> ExternalPluginStatus.UXP_PANEL_PREVIEW
                    ExternalPluginType.AE_WINDOWS_NATIVE, ExternalPluginType.AE_MACOS_NATIVE -> ExternalPluginStatus.NATIVE_INCOMPATIBLE
                    ExternalPluginType.ANIMATION_PRESET -> ExternalPluginStatus.PRESET_NEEDS_TRANSLATOR
                    ExternalPluginType.UNKNOWN -> ExternalPluginStatus.UNKNOWN_INSPECTED
                }
            },
            json.getLong("sizeBytes"), json.getLong("importedAt"),
            (0 until json.optJSONArray("entries").length()).map { json.getJSONArray("entries").getString(it) },
            json.optString("manifestName").takeIf { it.isNotBlank() && it != "null" },
            json.optString("manifestVersion").takeIf { it.isNotBlank() && it != "null" },
            json.optString("manifestAuthor").takeIf { it.isNotBlank() && it != "null" },
            original
        )
    }

    companion object {
        private const val MAX_FILE_BYTES = 256L * 1024L * 1024L
        private const val MAX_ARCHIVE_ENTRIES = 4096
    }
}
