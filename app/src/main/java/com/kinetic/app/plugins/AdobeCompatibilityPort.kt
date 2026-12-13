package com.kinetic.app.plugins

import org.json.JSONArray
import org.json.JSONObject

/**
 * Versioned Adobe-to-Kinetic compatibility contract.
 *
 * Desktop Adobe binaries are never loaded by this class. A port is either a
 * validated data-only KPlug effect or an Android library built against the
 * Kinetic Port SDK. Native libraries must be supplied per Android ABI and
 * explicitly trusted by the user before a future loader can activate them.
 */
object AdobeCompatibilityPort {
    const val SDK_ID = "kinetic-adobe-port"
    const val SDK_VERSION = 1
    const val MANIFEST_FILE = "kinetic-port.json"

    enum class SourceFormat {
        AE_NATIVE_WINDOWS, AE_NATIVE_MACOS, ANDROID_NATIVE_PORT,
        EXTENDSCRIPT, EXTENDSCRIPT_COMPILED, CEP, UXP, AE_PRESET, KPLUG, UNKNOWN
    }

    enum class ExecutionPath {
        KPLUG_GLSL, ANDROID_JNI_PORT, EXTENDSCRIPT_SANDBOX,
        CEP_PANEL_BRIDGE, UXP_PANEL_BRIDGE, PRESET_TRANSLATOR,
        NEEDS_SOURCE_PORT, UNSUPPORTED
    }

    data class PortManifest(
        val id: String,
        val name: String,
        val version: String,
        val sdkVersion: Int,
        val adobeApi: String,
        val sourceFormat: String,
        val minHostVersion: Int,
        val abis: Set<String>,
        val libraryByAbi: Map<String, String>,
        val effects: List<PortEffect>
    )

    data class PortEffect(
        val matchName: String,
        val displayName: String,
        val category: String,
        val parameters: List<PluginParameter>,
        val parameterAliases: Map<String, String>
    )

    data class ParameterValue(val id: String, val value: Float)

    data class CompatibilityReport(
        val format: SourceFormat,
        val path: ExecutionPath,
        val executableNow: Boolean,
        val explanation: String,
        val requiredAction: String
    )

    private val safeId = Regex("[a-z0-9][a-z0-9._-]{1,79}")
    private val safeSymbol = Regex("[A-Za-z][A-Za-z0-9_]{0,63}")
    private val safeLibrary = Regex("lib[A-Za-z0-9_-]+\\.so")
    private val supportedAbis = setOf("arm64-v8a", "armeabi-v7a", "x86_64")

    fun classify(fileName: String, archiveEntries: List<String> = emptyList()): CompatibilityReport {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val entries = archiveEntries.map { it.lowercase() }
        return when {
            ext == "kplug" -> report(SourceFormat.KPLUG, ExecutionPath.KPLUG_GLSL, true,
                "KPlug is Kinetic's supported data-only effect format.", "Install through the effect pack importer.")
            ext == "aex" || entries.any { it.endsWith(".aex") } ->
                report(SourceFormat.AE_NATIVE_WINDOWS, ExecutionPath.NEEDS_SOURCE_PORT, false,
                    "A Windows After Effects binary cannot execute in Android's process or ABI environment.",
                    "Obtain source code and rebuild the effect against the Kinetic Android Port SDK.")
            ext == "plugin" || entries.any { it.contains(".plugin/") } ->
                report(SourceFormat.AE_NATIVE_MACOS, ExecutionPath.NEEDS_SOURCE_PORT, false,
                    "A macOS bundle uses incompatible executable formats and host APIs.",
                    "Port the effect source to Android JNI or KPlug GLSL.")
            ext == "jsx" -> report(SourceFormat.EXTENDSCRIPT, ExecutionPath.EXTENDSCRIPT_SANDBOX, true,
                "Plain ExtendScript can run only through Kinetic's sandboxed compatibility subset.",
                "Unsupported Adobe APIs must be replaced with Kinetic bridge calls.")
            ext == "jsxbin" -> report(SourceFormat.EXTENDSCRIPT_COMPILED, ExecutionPath.UNSUPPORTED, false,
                "JSXBIN is a proprietary compiled format without a supported compatible runtime.",
                "Request the original .jsx source and adapt it to the Kinetic scripting API.")
            ext == "zxp" || entries.any { it.endsWith("csxs/manifest.xml") } ->
                report(SourceFormat.CEP, ExecutionPath.CEP_PANEL_BRIDGE, false,
                    "CEP panel content can be bridged, but CEP services and the complete AE host are not emulated.",
                    "Adapt panel calls to KineticPanelBridge; unsupported CEP services need shims.")
            ext == "ccx" -> report(SourceFormat.UXP, ExecutionPath.UXP_PANEL_BRIDGE, false,
                "UXP panels require UXP module and host API compatibility beyond panel rendering.",
                "Port UXP modules and host calls to the Kinetic panel bridge.")
            ext == "ffx" || entries.any { it.endsWith(".ffx") } ->
                report(SourceFormat.AE_PRESET, ExecutionPath.PRESET_TRANSLATOR, false,
                    "An After Effects preset needs its property and animation records translated.",
                    "Translate recognized properties/keyframes; unknown binary chunks must be preserved.")
            else -> report(SourceFormat.UNKNOWN, ExecutionPath.UNSUPPORTED, false,
                "The package format is not recognized.", "Inspect its manifest and provide a supported source or port.")
        }
    }

    /** Parse and validate a Kinetic Android port manifest. No library is loaded here. */
    fun parsePortManifest(jsonText: String): PortManifest {
        require(jsonText.length <= 512 * 1024) { "Port manifest exceeds 512 KB." }
        val json = JSONObject(jsonText)
        require(json.optString("sdk") == SDK_ID) { "This is not a Kinetic Adobe port manifest." }
        val sdkVersion = json.optInt("sdkVersion", -1)
        require(sdkVersion == SDK_VERSION) { "Unsupported Kinetic Port SDK version: $sdkVersion." }
        val id = json.getString("id")
        require(safeId.matches(id)) { "Invalid port id." }
        val abisJson = json.optJSONArray("abis") ?: JSONArray()
        val abis = (0 until abisJson.length()).map { abisJson.getString(it) }.toSet()
        require(abis.isNotEmpty() && abis.all { it in supportedAbis }) { "Port declares an unsupported or empty Android ABI list." }

        val libsJson = json.optJSONObject("libraries") ?: JSONObject()
        val libraries = LinkedHashMap<String, String>()
        val keys = libsJson.keys()
        while (keys.hasNext()) {
            val abi = keys.next()
            val library = libsJson.getString(abi)
            require(abi in supportedAbis && abi in abis && safeLibrary.matches(library)) {
                "Invalid native library mapping for ABI $abi."
            }
            libraries[abi] = library
        }
        require(libraries.keys.containsAll(abis)) { "Every declared ABI must have a native library." }

        val effectsJson = json.optJSONArray("effects") ?: JSONArray()
        require(effectsJson.length() in 1..256) { "A port must declare between 1 and 256 effects." }
        val effects = (0 until effectsJson.length()).map { index ->
            val effect = effectsJson.getJSONObject(index)
            val matchName = effect.getString("matchName")
            require(safeSymbol.matches(matchName)) { "Invalid Adobe effect matchName." }
            val paramsJson = effect.optJSONArray("parameters") ?: JSONArray()
            require(paramsJson.length() <= 64) { "Effect has too many parameters." }
            val params = (0 until paramsJson.length()).flatMap { pIndex ->
                val p = paramsJson.getJSONObject(pIndex)
                val paramId = p.getString("id")
                require(safeSymbol.matches(paramId)) { "Invalid port parameter id." }
                val kind = p.optString("type", "slider").lowercase()
                val label = p.optString("label", paramId)
                val min = p.optDouble("min", 0.0).toFloat()
                val max = p.optDouble("max", 1.0).toFloat()
                val default = p.optDouble("default", min.toDouble()).toFloat()
                require(min.isFinite() && max.isFinite() && default.isFinite() && min <= max && default in min..max) {
                    "Invalid range for $paramId."
                }
                when (kind) {
                    "slider", "float", "angle" -> listOf(PluginParameter(
                        paramId, label, "scalar", default, min, max,
                        if (kind == "angle") 1f else p.optDouble("displayScale", 1.0).toFloat().coerceAtLeast(0.0001f),
                        p.optInt("decimals", if (kind == "angle") 1 else 2).coerceIn(0, 5),
                        p.optString("group").takeIf { it.isNotBlank() }
                    ))
                    "checkbox", "bool" -> listOf(PluginParameter(paramId, label, "bool",
                        if (default >= 0.5f) 1f else 0f, 0f, 1f))
                    "popup", "choice" -> {
                        val optionsJson = p.optJSONArray("options") ?: JSONArray()
                        val options = (0 until optionsJson.length()).map { optionsJson.getString(it) }
                        require(options.size >= 2 && default % 1f == 0f && default.toInt() in options.indices) {
                            "Invalid popup options/default for $paramId."
                        }
                        listOf(PluginParameter(paramId, label, "choice", default, 0f,
                            (options.size - 1).toFloat(), options = options))
                    }
                    "point", "point3d", "color" -> {
                        val components = if (kind == "point") listOf("X", "Y")
                            else if (kind == "point3d") listOf("X", "Y", "Z") else listOf("R", "G", "B", "A")
                        val componentDefaults = p.optJSONArray("defaults")
                        components.mapIndexed { componentIndex, component ->
                            val componentId = paramId + component
                            val componentDefault = componentDefaults?.optDouble(componentIndex, default.toDouble())?.toFloat() ?: default
                            require(componentDefault.isFinite() && componentDefault in min..max) {
                                "Invalid $component component for $paramId."
                            }
                            PluginParameter(componentId, "$label $component", "scalar", componentDefault, min, max,
                                1f, 3, label)
                        }
                    }
                    else -> throw IllegalArgumentException("Unsupported Adobe parameter type '$kind' for $paramId.")
                }
            }
            val aliases = effect.optJSONObject("parameterAliases")?.let { aliasJson ->
                val map = LinkedHashMap<String, String>()
                val aliasKeys = aliasJson.keys()
                while (aliasKeys.hasNext()) {
                    val key = aliasKeys.next()
                    val value = aliasJson.getString(key)
                    require(safeSymbol.matches(key) && params.any { it.id == value }) { "Invalid parameter alias $key." }
                    map[key] = value
                }
                map
            } ?: emptyMap()
            PortEffect(matchName, effect.optString("name", matchName),
                effect.optString("category", "Imported"), params, aliases)
        }
        return PortManifest(id, json.optString("name", id), json.optString("version", "1.0.0"),
            sdkVersion, json.optString("adobeApi", "After Effects SDK"), json.optString("sourceFormat", "native"),
            json.optInt("minHostVersion", 1), abis, libraries, effects)
    }

    /** Map Adobe-style parameter names to Kinetic port parameter ids. */
    fun mapParameters(effect: PortEffect, adobeValues: Map<String, Float>): Map<String, Float> {
        val ids = effect.parameters.associateBy { it.id }
        val mapped = LinkedHashMap<String, Float>()
        adobeValues.forEach { (sourceId, raw) ->
            require(raw.isFinite()) { "Non-finite value for $sourceId." }
            val targetId = effect.parameterAliases[sourceId] ?: sourceId
            val target = ids[targetId] ?: throw IllegalArgumentException("No Kinetic parameter mapping for Adobe parameter '$sourceId'.")
            mapped[targetId] = raw.coerceIn(target.minimum, target.maximum)
        }
        return mapped
    }

    private fun report(
        format: SourceFormat,
        path: ExecutionPath,
        executable: Boolean,
        explanation: String,
        action: String
    ) = CompatibilityReport(format, path, executable, explanation, action)
}
