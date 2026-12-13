package com.kinetic.app.plugins

import android.content.Context
import android.net.Uri
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Installs and verifies Android-native compatibility ports.
 * Installation never executes code. Trust is an explicit user opt-in; trusted
 * native libraries execute with app privileges and are not sandboxed.
 */
class AndroidPortManager(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "android-adobe-ports").apply { mkdirs() }
    private val prefs = app.getSharedPreferences("android_adobe_port_trust", Context.MODE_PRIVATE)

    data class InstalledPort(
        val id: String, val name: String, val version: String, val sdkVersion: Int,
        val effects: List<AdobeCompatibilityPort.PortEffect>, val library: File,
        val sha256: String, val trusted: Boolean
    )

    sealed class InstallResult {
        data class Success(val port: InstalledPort, val replaced: Boolean) : InstallResult()
        data class Failure(val reason: String) : InstallResult()
    }

    fun installedPorts(): List<InstalledPort> =
        root.listFiles { f -> f.isDirectory && File(f, AdobeCompatibilityPort.MANIFEST_FILE).isFile }
            ?.mapNotNull { runCatching { readInstalled(it) }.getOrNull() }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()

    fun install(uri: Uri): InstallResult {
        val staging = File(root, ".installing-${System.nanoTime()}")
        return try {
            staging.mkdirs()
            val entries = LinkedHashMap<String, ByteArray>()
            var total = 0L
            val input = app.contentResolver.openInputStream(uri)
                ?: return InstallResult.Failure("Cannot open selected port package.")
            input.use { raw ->
                ZipInputStream(raw).use { zip ->
                    var count = 0
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.isDirectory) continue
                        count++
                        require(count <= MAX_ENTRIES) { "Port archive contains too many files." }
                        val name = entry.name.replace('\\\\', '/')
                        require(!name.startsWith("/") && name.split('/').none { it == ".." || it.isBlank() }) {
                            "Unsafe path in port archive."
                        }
                        require(name.length <= 240 && !name.contains(':')) { "Invalid archive path." }
                        val buffer = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(8192)
                        while (true) {
                            val n = zip.read(chunk)
                            if (n < 0) break
                            total += n
                            require(total <= MAX_UNCOMPRESSED_BYTES) { "Port expands beyond the 64 MB safety limit." }
                            buffer.write(chunk, 0, n)
                        }
                        require(entries.put(name, buffer.toByteArray()) == null) { "Duplicate archive entry: $name" }
                    }
                }
            }
            val manifestBytes = entries[AdobeCompatibilityPort.MANIFEST_FILE]
                ?: throw IllegalArgumentException("Missing ${AdobeCompatibilityPort.MANIFEST_FILE}.")
            val manifest = AdobeCompatibilityPort.parsePortManifest(manifestBytes.toString(Charsets.UTF_8))
            val abi = Build.SUPPORTED_ABIS.firstOrNull { it in manifest.abis }
                ?: throw IllegalArgumentException("No library for this device ABI (${Build.SUPPORTED_ABIS.joinToString()}).")
            val libraryName = manifest.libraryByAbi[abi]
                ?: throw IllegalArgumentException("No native library declared for $abi.")
            val libraryPath = "jni/$abi/$libraryName"
            val libraryBytes = entries[libraryPath]
                ?: throw IllegalArgumentException("Missing native library: $libraryPath")
            require(libraryBytes.size in 1..MAX_LIBRARY_BYTES) { "Native library size is invalid." }

            val packageDir = File(staging, manifest.id).apply { mkdirs() }
            entries.forEach { (name, bytes) ->
                val target = File(packageDir, name)
                require(target.canonicalPath.startsWith(packageDir.canonicalPath + File.separator)) { "Unsafe package path." }
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
            }
            val installedLibrary = File(packageDir, libraryPath)
            val digest = sha256(installedLibrary)
            File(packageDir, "install.json").writeText(JSONObject().apply {
                put("abi", abi); put("library", libraryPath); put("sha256", digest)
                put("installedAt", System.currentTimeMillis())
            }.toString())

            val destination = File(root, manifest.id)
            val backup = File(root, ".${manifest.id}.previous")
            backup.deleteRecursively()
            val replaced = destination.exists()
            if (replaced && !destination.renameTo(backup)) throw IllegalStateException("Couldn't safely replace existing port.")
            if (!packageDir.renameTo(destination)) {
                if (backup.exists()) backup.renameTo(destination)
                throw IllegalStateException("Couldn't activate installed port files.")
            }
            backup.deleteRecursively()
            staging.deleteRecursively()
            InstallResult.Success(readInstalled(destination), replaced)
        } catch (error: Exception) {
            staging.deleteRecursively()
            InstallResult.Failure(error.message ?: "Port installation failed.")
        }
    }

    /** Explicit opt-in. Trust is revoked automatically if the library hash changes. */
    fun setTrusted(portId: String, trusted: Boolean): Boolean {
        if (!PORT_ID.matches(portId)) return false
        val port = runCatching { readInstalled(File(root, portId)) }.getOrNull() ?: return false
        prefs.edit().apply {
            if (trusted) putString(portId, port.sha256) else remove(portId)
        }.apply()
        return true
    }

    /** Returns a verified file only after explicit trust; it does not load native code. */
    fun trustedLibrary(portId: String): File? {
        if (!PORT_ID.matches(portId)) return null
        val port = runCatching { readInstalled(File(root, portId)) }.getOrNull() ?: return null
        return port.library.takeIf { port.trusted && it.isFile && sha256(it) == port.sha256 }
    }

    fun remove(portId: String): Boolean {
        if (!PORT_ID.matches(portId)) return false
        prefs.edit().remove(portId).apply()
        return File(root, portId).deleteRecursively()
    }

    private fun readInstalled(directory: File): InstalledPort {
        val manifest = AdobeCompatibilityPort.parsePortManifest(
            File(directory, AdobeCompatibilityPort.MANIFEST_FILE).readText()
        )
        require(directory.name == manifest.id) { "Port directory identity mismatch." }
        val install = JSONObject(File(directory, "install.json").readText())
        val abi = install.getString("abi")
        require(abi in Build.SUPPORTED_ABIS && abi in manifest.abis) { "Installed port ABI is incompatible." }
        val libraryPath = install.getString("library")
        require(libraryPath == "jni/$abi/${manifest.libraryByAbi[abi]}") { "Library path does not match manifest." }
        val library = File(directory, libraryPath)
        require(library.canonicalPath.startsWith(directory.canonicalPath + File.separator) && library.isFile) {
            "Installed native library is missing or outside the port directory."
        }
        val digest = sha256(library)
        require(digest.equals(install.getString("sha256"), true)) { "Native library integrity check failed." }
        return InstalledPort(manifest.id, manifest.name, manifest.version, manifest.sdkVersion,
            manifest.effects, library, digest, prefs.getString(manifest.id, null) == digest)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MAX_ENTRIES = 512
        private const val MAX_UNCOMPRESSED_BYTES = 64L * 1024L * 1024L
        private const val MAX_LIBRARY_BYTES = 48 * 1024 * 1024
        private val PORT_ID = Regex("[a-z0-9][a-z0-9._-]{1,79}")
    }
}
