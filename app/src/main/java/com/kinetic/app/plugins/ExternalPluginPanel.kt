package com.kinetic.app.plugins

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.kinetic.app.model.EditorState
import com.kinetic.app.model.PropId
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

data class ExternalPluginPanelEntry(val packageInfo: ExternalPluginPackage, val directory: File, val entryFile: File)

class ExternalPluginPanelLoader(private val context: Context) {
    fun prepare(pkg: ExternalPluginPackage): ExternalPluginPanelEntry? {
        if (pkg.type != ExternalPluginType.CEP_EXTENSION && pkg.type != ExternalPluginType.UXP_EXTENSION) return null
        val destination = File(context.cacheDir, "ae-plugin-panels/${pkg.id}").canonicalFile
        val entry = File(destination, ".entry").takeIf { destination.isDirectory && it.isFile }
            ?.readText()?.let { File(destination, it).canonicalFile }
        if (entry != null && entry.isFile && entry.path.startsWith(destination.path + File.separator)) {
            return ExternalPluginPanelEntry(pkg, destination, entry)
        }
        destination.deleteRecursively()
        destination.mkdirs()
        var mainPath: String? = null
        ZipFile(pkg.originalFile).use { zip ->
            val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
            require(entries.size <= MAX_ENTRIES) { "Plugin panel contains too many files." }
            var total = 0L
            entries.forEach { item ->
                val normalized = item.name.replace('\\\\', '/')
                require(!normalized.startsWith("/") && normalized.split('/').none { it == ".." }) {
                    "Plugin panel contains an unsafe path."
                }
                if (normalized.equals("CSXS/manifest.xml", true)) {
                    val xml = zip.getInputStream(item).bufferedReader().use { it.readText().take(256 * 1024) }
                    mainPath = Regex("<MainPath>\\s*(.*?)\\s*</MainPath>", RegexOption.IGNORE_CASE)
                        .find(xml)?.groupValues?.getOrNull(1)?.trim()?.removePrefix("./")
                }
                if (normalized.substringAfterLast('/') == "manifest.json") {
                    val json = runCatching {
                        zip.getInputStream(item).bufferedReader().use { JSONObject(it.readText().take(256 * 1024)) }
                    }.getOrNull()
                    val entrypoints = json?.optJSONArray("entrypoints")
                    if (entrypoints != null && entrypoints.length() > 0) {
                        val first = entrypoints.optJSONObject(0)
                        mainPath = first?.optString("main")?.takeIf { it.isNotBlank() } ?: mainPath
                    }
                    if (mainPath == null) mainPath = json?.optString("main")?.takeIf { it.isNotBlank() }
                }
            }
            entries.forEach { item ->
                val normalized = item.name.replace('\\\\', '/')
                if (normalized.endsWith("/")) return@forEach
                val target = File(destination, normalized).canonicalFile
                require(target.path.startsWith(destination.path + File.separator)) { "Unsafe plugin file path." }
                target.parentFile?.mkdirs()
                zip.getInputStream(item).use { input ->
                    target.outputStream().buffered().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= MAX_UNPACKED_BYTES) { "Plugin panel exceeds the 64 MB unpacked limit." }
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
        }
        val relative = mainPath?.replace('\\\\', '/')?.removePrefix("./")
        val declaredMain = relative?.let { File(destination, it).canonicalFile }
            ?.takeIf { it.path.startsWith(destination.path + File.separator) && it.isFile }
        val selected = when {
            pkg.type == ExternalPluginType.UXP_EXTENSION && declaredMain != null &&
                declaredMain.extension.lowercase() in setOf("js", "mjs") -> {
                val scriptPath = declaredMain.relativeTo(destination).invariantSeparatorsPath
                val scriptType = if (declaredMain.extension.equals("mjs", true)) " type=\"module\"" else ""
                File(destination, "kinetic-uxp-host.html").apply {
                    writeText("<!doctype html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"></head>" +
                        "<body style=\"margin:0;background:#171717;color:#eee;font-family:sans-serif\"><div id=\"kinetic-plugin-root\"></div>" +
                        "<script" + scriptType + " src=\"" + scriptPath + "\"></script></body></html>")
                }
            }
            declaredMain != null && declaredMain.extension.equals("html", true) -> declaredMain
            else -> listOf("index.html", "panel.html", "index.htm").map { File(destination, it) }.firstOrNull { it.isFile }
                ?: destination.walkTopDown().maxDepth(5).firstOrNull { it.isFile && it.name.equals("index.html", true) }
        } ?: return null
        File(destination, ".entry").writeText(selected.relativeTo(destination).invariantSeparatorsPath)
        return ExternalPluginPanelEntry(pkg, destination, selected)
    }

    companion object {
        private const val MAX_ENTRIES = 2048
        private const val MAX_UNPACKED_BYTES = 64L * 1024L * 1024L
    }
}

private class KineticPanelBridge(
    private val packageInfo: ExternalPluginPackage,
    private val editor: EditorState?,
    private val onMessage: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun <T> onMain(fallback: T, block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return runCatching(block).getOrDefault(fallback)
        val task = FutureTask<T> { block() }
        mainHandler.post(task)
        return runCatching { task.get(3, TimeUnit.SECONDS) }.getOrDefault(fallback)
    }

    @JavascriptInterface
    fun getHostInfo(): String = JSONObject().apply {
        put("name", "Kinetic")
        put("version", "0.3")
        put("platform", "android")
        put("pluginType", packageInfo.type.name)
        put("capabilities", org.json.JSONArray(listOf("panel-ui", "host-info", "notifications", "composition-read", "layer-create", "property-write", "effect-apply", "extendscript-subset")))
    }.toString()

    @JavascriptInterface
    fun getPluginInfo(): String = JSONObject().apply {
        put("id", packageInfo.id)
        put("name", packageInfo.manifestName ?: packageInfo.fileName)
        put("version", packageInfo.manifestVersion ?: JSONObject.NULL)
        put("author", packageInfo.manifestAuthor ?: JSONObject.NULL)
    }.toString()

    @JavascriptInterface
    fun getCompositionInfo(): String = onMain("{}") {
        val e = editor ?: return@onMain "{}"
        JSONObject().apply {
            put("name", e.projectName); put("width", e.compSettings.width); put("height", e.compSettings.height)
            put("frameRate", e.fps); put("duration", e.duration); put("time", e.time); put("numLayers", e.layers.size)
        }.toString()
    }

    @JavascriptInterface
    fun listLayers(): String = onMain("[]") {
        val e = editor ?: return@onMain "[]"
        org.json.JSONArray().apply {
            e.layers.forEach { layer ->
                put(JSONObject().apply {
                    put("id", layer.id); put("name", layer.name); put("type", layer.type.name)
                    put("startTime", layer.start); put("outPoint", layer.end); put("enabled", layer.visible)
                })
            }
        }.toString()
    }

    @JavascriptInterface
    fun addLayer(type: String, name: String): String = onMain("{}") {
        val e = editor ?: return@onMain "{}"
        when (type.lowercase()) {
            "null" -> e.addNull()
            "text" -> e.addText()
            "solid" -> e.addSolid()
            "adjustment", "adjustmentlayer" -> e.addAdjustment()
            "camera" -> e.addCamera(true)
            "shape" -> e.addShape()
            else -> return@onMain JSONObject().put("error", "Unsupported layer type: $type").toString()
        }
        val layer = e.selected ?: return@onMain "{}"
        if (name.isNotBlank()) e.updateLayer(layer.id) { it.copy(name = name.take(120)) }
        JSONObject().put("id", layer.id).put("name", e.selected?.name ?: layer.name).toString()
    }

    @JavascriptInterface
    fun setProperty(layerId: String, property: String, value: Double): Boolean = onMain(false) {
        val e = editor ?: return@onMain false
        val prop = runCatching { PropId.valueOf(property) }.getOrNull() ?: return@onMain false
        if (!value.isFinite() || e.layers.none { it.id == layerId }) return@onMain false
        e.setPropValue(layerId, prop, value.toFloat())
        true
    }

    @JavascriptInterface
    fun applyEffect(layerId: String, effectId: String): Boolean = onMain(false) {
        val e = editor ?: return@onMain false
        if (e.layers.none { it.id == layerId }) return@onMain false
        e.addEffect(layerId, effectId)
    }

    @JavascriptInterface
    fun selectLayer(layerId: String): Boolean = onMain(false) {
        val e = editor ?: return@onMain false
        if (e.layers.none { it.id == layerId }) return@onMain false
        e.select(layerId)
        true
    }

    @JavascriptInterface
    fun evalScript(script: String): String = onMain("ERROR: No composition is open.") {
        val e = editor ?: return@onMain "ERROR: No composition is open."
        ExtendScriptRuntime().execute(script, e).fold({ it }, { "ERROR: ${it.message ?: "Script failed."}" })
    }

    @JavascriptInterface
    fun notify(message: String) {
        mainHandler.post { onMessage(message.take(500)) }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ExternalPluginPanelDialog(
    entry: ExternalPluginPanelEntry,
    editor: EditorState?,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit
) {
    val webViewState = remember { mutableStateOf<WebView?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.packageInfo.manifestName ?: entry.packageInfo.fileName) },
        text = {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(420.dp),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        settings.setSupportMultipleWindows(false)
                        webChromeClient = WebChromeClient()
                        addJavascriptInterface(KineticPanelBridge(entry.packageInfo, editor, onMessage), "KineticHost")
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                return request.url.scheme != "https" || request.url.host != PLUGIN_HOST
                            }
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                val url = request.url
                                if (url.scheme != "https" || url.host != PLUGIN_HOST) {
                                    return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(),
                                        ByteArrayInputStream("External network access is disabled for plugin panels.".toByteArray()))
                                }
                                val relative = url.path.orEmpty().removePrefix("/").substringAfter('/', "")
                                val file = File(entry.directory, relative).canonicalFile
                                if (!file.path.startsWith(entry.directory.canonicalPath + File.separator) || !file.isFile) {
                                    return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(),
                                        ByteArrayInputStream(ByteArray(0)))
                                }
                                val mime = when (file.extension.lowercase()) {
                                    "html", "htm" -> "text/html"
                                    "js", "jsx" -> "application/javascript"
                                    "css" -> "text/css"
                                    "json" -> "application/json"
                                    "svg" -> "image/svg+xml"
                                    "png" -> "image/png"
                                    "jpg", "jpeg" -> "image/jpeg"
                                    "gif" -> "image/gif"
                                    "woff", "woff2" -> "font/woff2"
                                    else -> "application/octet-stream"
                                }
                                if (mime == "text/html") {
                                    val html = file.readText()
                                    val shim = """
                                        <script>
                                        (function(){
                                          if (!window.CSInterface) {
                                            function CSInterface() {}
                                            CSInterface.prototype.getHostEnvironment = function() {
                                              return { appName: "Kinetic", appVersion: "0.3", appId: "KINETIC", appLocale: "en_US", isAutoUpdate: false };
                                            };
                                            CSInterface.prototype.evalScript = function(script, callback) {
                                              var result = window.KineticHost ? KineticHost.evalScript(String(script)) : "ERROR: Kinetic bridge unavailable.";
                                              if (typeof callback === "function") callback(result);
                                            };
                                            CSInterface.prototype.addEventListener = function(){};
                                            CSInterface.prototype.removeEventListener = function(){};
                                            CSInterface.prototype.dispatchEvent = function(){};
                                            CSInterface.prototype.getSystemPath = function(){ return ""; };
                                            CSInterface.prototype.openURLInDefaultBrowser = function(){ return false; };
                                            window.CSInterface = CSInterface;
                                          }
                                          window.__adobe_cep__ = window.__adobe_cep__ || {
                                            getHostEnvironment: function(){ return JSON.stringify(window.KineticHost ? JSON.parse(KineticHost.getHostInfo()) : {}); },
                                            getExtensionId: function(){ return "kinetic-plugin"; },
                                            addEventListener: function(){}, removeEventListener: function(){},
                                            dispatchEvent: function(){}, closeExtension: function(){}
                                          };
                                          if (!window.require) window.require = function(moduleName) {
                                            if (moduleName === "aftereffects") {
                                              function wrapLayer(raw) {
                                                if (!raw) return null;
                                                var layer = typeof raw === "string" ? JSON.parse(raw) : raw;
                                                layer.setValue = function(property, value) { return KineticHost.setProperty(layer.id, String(property), Number(value)); };
                                                layer.applyEffect = function(effectId) { return KineticHost.applyEffect(layer.id, String(effectId)); };
                                                layer.select = function() { return KineticHost.selectLayer(layer.id); };
                                                return layer;
                                              }
                                              var layers = {
                                                get length() { return JSON.parse(KineticHost.listLayers()).length; },
                                                item: function(index) { var all = JSON.parse(KineticHost.listLayers()); return wrapLayer(all[Number(index)-1]); },
                                                addNull: function() { return wrapLayer(KineticHost.addLayer("null", "Null")); },
                                                addText: function(text) { return wrapLayer(KineticHost.addLayer("text", String(text || "Text"))); },
                                                addSolid: function(color, name) { return wrapLayer(KineticHost.addLayer("solid", String(name || "Solid"))); },
                                                addShape: function(name) { return wrapLayer(KineticHost.addLayer("shape", String(name || "Rectangle"))); },
                                                addCamera: function(name) { return wrapLayer(KineticHost.addLayer("camera", String(name || "Camera"))); },
                                                addAdjustmentLayer: function() { return wrapLayer(KineticHost.addLayer("adjustment", "Adjustment Layer")); }
                                              };
                                              var comp = {};
                                              Object.defineProperties(comp, {
                                                name: { get: function(){ return JSON.parse(KineticHost.getCompositionInfo()).name; } },
                                                width: { get: function(){ return JSON.parse(KineticHost.getCompositionInfo()).width; } },
                                                height: { get: function(){ return JSON.parse(KineticHost.getCompositionInfo()).height; } },
                                                duration: { get: function(){ return JSON.parse(KineticHost.getCompositionInfo()).duration; } },
                                                frameRate: { get: function(){ return JSON.parse(KineticHost.getCompositionInfo()).frameRate; } },
                                                time: { get: function(){ return JSON.parse(KineticHost.getCompositionInfo()).time; } },
                                                numLayers: { get: function(){ return layers.length; } },
                                                layers: { get: function(){ return layers; } }
                                              });
                                              var app = { project: { get activeItem(){ return comp; }, numItems: 1 },
                                                beginUndoGroup: function(){}, endUndoGroup: function(){} };
                                              return { app: app };
                                            }
                                            if (moduleName === "uxp") return {
                                              host: { name: "Kinetic", version: "0.3" },
                                              storage: { localFileSystem: { getPluginFolder: function(){ return Promise.resolve({ nativePath: "" }); } } },
                                              entrypoints: { setup: function(config){ window.__kineticUxpEntrypoints = config || {}; } }
                                            };
                                            throw new Error("Kinetic does not provide UXP module: " + moduleName);
                                          };
                                        })();
                                        </script>
                                    """.trimIndent()
                                    val injected = if (html.contains("</head>", true)) {
                                        val at = html.indexOf("</head>", ignoreCase = true)
                                        html.substring(0, at) + shim + html.substring(at)
                                    } else shim + html
                                    return WebResourceResponse(mime, "UTF-8", ByteArrayInputStream(injected.toByteArray(Charsets.UTF_8)))
                                }
                                return WebResourceResponse(mime, "UTF-8", file.inputStream())
                            }
                        }
                        loadUrl("https://$PLUGIN_HOST/${entry.packageInfo.id}/${entry.entryFile.relativeTo(entry.directory).invariantSeparatorsPath}")
                        webViewState.value = this
                    }
                },
                update = {}
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
    DisposableEffect(Unit) {
        onDispose {
            webViewState.value?.apply {
                stopLoading()
                removeJavascriptInterface("KineticHost")
                destroy()
            }
            webViewState.value = null
        }
    }
}

private const val PLUGIN_HOST = "kinetic-plugin.local"
