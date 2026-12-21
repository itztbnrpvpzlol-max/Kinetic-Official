package com.kinetic.app.export

import android.app.Activity
import android.os.Bundle
import android.util.Base64
import android.util.Log
import com.kinetic.app.data.ProjectStore
import com.kinetic.app.model.CompSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Private-purpose entry point used by the VPS Android emulator worker.
 * The worker pushes a .kpkg into shared Download storage and starts this activity with
 * a job ID, project ID and serialized export settings. Rendering uses the exact same
 * ExportEngine as on-device exports.
 */
class CloudRenderActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.alpha = 0f
        val jobId = intent.getStringExtra("jobId").orEmpty()
        val projectId = intent.getStringExtra("projectId").orEmpty()
        val packageName = intent.getStringExtra("packageName").orEmpty()
        val encodedSettings = intent.getStringExtra("settings").orEmpty()
        if (!jobId.matches(Regex("[0-9a-fA-F-]{36}")) ||
            !projectId.matches(Regex("[0-9a-fA-F-]{36}")) ||
            !packageName.matches(Regex("[A-Za-z0-9._-]{1,120}")) ||
            encodedSettings.isBlank()) {
            finish(); return
        }
        scope.launch {
            val root = File(cacheDir, "cloud-renders").apply { mkdirs() }
            val progressFile = File(root, "$jobId.progress.json")
            val output = File(root, "$jobId.mp4")
            var lastProgressWrite = 0L
            try {
                output.delete()
                progressFile.writeText(JSONObject().put("status", "preparing").put("progress", 0).toString())
                withContext(Dispatchers.IO) {
                    // The worker stages the package inside this app sandbox. Do not rely
                    // on shared /sdcard storage: headless emulators may not mount it.
                    val stagedPackage = File(cacheDir, "cloud-input/$packageName")
                    val externalPackage = getExternalFilesDir(null)?.let { File(it, packageName) }
                    val packageFile = stagedPackage.takeIf { it.isFile }
                        ?: externalPackage?.takeIf { it.isFile }
                        ?: error("Uploaded project package is missing from app storage.")
                    try {
                        ProjectStore(this@CloudRenderActivity).importCloudPackage(packageFile.inputStream())
                    } finally {
                        packageFile.delete()
                    }
                    val loaded = ProjectStore(this@CloudRenderActivity).load(projectId)
                        ?: error("The uploaded project could not be opened.")
                    val settingsJson = JSONObject(String(Base64.decode(encodedSettings, Base64.DEFAULT), Charsets.UTF_8))
                    val codec = runCatching { ExportCodec.valueOf(settingsJson.optString("codec", "H264")) }.getOrDefault(ExportCodec.H264)
                    val quality = runCatching { ExportQuality.valueOf(settingsJson.optString("quality", "HIGH")) }.getOrDefault(ExportQuality.HIGH)
                    val start = settingsJson.optDouble("start", 0.0).toFloat()
                    val end = settingsJson.optDouble("end", loaded.duration.toDouble()).toFloat()
                    val width = settingsJson.optInt("width", 1920)
                    val height = settingsJson.optInt("height", 1080)
                    val fps = settingsJson.optInt("fps", 30)
                    val comp = loaded.comp ?: CompSettings(loaded.name, width, height, fps, loaded.duration, 0xFF000000L, 180f)
                    val export = ExportSettings(
                        width = width, height = height, fps = fps, codec = codec, quality = quality,
                        includeAudio = settingsJson.optBoolean("includeAudio", true),
                        audioBitrate = settingsJson.optInt("audioBitrate", 192000),
                        start = start, end = end,
                        fileName = settingsJson.optString("fileName", loaded.name)
                    )
                    ExportEngine.run(
                        this@CloudRenderActivity, loaded.layers, comp, export, output,
                        onProgress = { p ->
                            if (p.elapsedMs - lastProgressWrite >= 500L || p.fraction >= 1f) {
                                lastProgressWrite = p.elapsedMs
                                runCatching {
                                progressFile.writeText(JSONObject()
                                    .put("status", "processing")
                                    .put("progress", p.fraction)
                                    .put("phase", p.phase.name)
                                    .put("frame", p.frame)
                                    .put("totalFrames", p.totalFrames)
                                    .put("renderFps", p.renderFps)
                                    .put("etaMs", p.etaMs ?: JSONObject.NULL).toString())
                                }
                            }
                        },
                        onPreview = {},
                        wantPreviews = false,
                        preferCompatibility = true
                    )
                    require(output.isFile && output.length() > 0) { "Renderer produced an empty video." }
                    progressFile.writeText(JSONObject().put("status", "complete").put("progress", 1).put("bytes", output.length()).toString())
                }
            } catch (t: Throwable) {
                Log.e("KineticCloudRender", "Cloud render failed", t)
                runCatching { progressFile.writeText(JSONObject().put("status", "failed").put("error", t.message ?: t.javaClass.simpleName).toString()) }
            } finally {
                finish()
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
