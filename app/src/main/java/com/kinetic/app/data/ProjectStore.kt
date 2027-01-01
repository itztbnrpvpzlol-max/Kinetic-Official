package com.kinetic.app.data

import android.content.Context
import com.kinetic.app.model.toJson
import com.kinetic.app.model.CompSettings
import com.kinetic.app.model.EditorState
import com.kinetic.app.model.EffectInstance
import com.kinetic.app.model.createEffect
import com.kinetic.app.model.KeyType
import com.kinetic.app.model.Keyframe
import com.kinetic.app.model.Layer
import com.kinetic.app.model.LayerMask
import com.kinetic.app.model.MaskStroke
import com.kinetic.app.model.LayerType
import com.kinetic.app.model.Prop
import com.kinetic.app.model.PropId
import com.kinetic.app.model.ParticleSettings
import com.kinetic.app.model.VectorPoint
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Small, versioned project store. Project writes are atomic so a crash cannot leave half a JSON file. */
class ProjectStore(context: Context) {
    private val filesRoot = context.applicationContext.filesDir
    private val root = File(filesRoot, "projects").apply { mkdirs() }

    /** Exports project JSON and imported source media so a reinstall can restore the workspace. */
    fun exportBackup(output: OutputStream): Int {
        val projects = root.listFiles { file -> file.isFile && file.extension == "kinetic" }?.toList().orEmpty()
        val backupFolders = listOf("media-cache", "effect-plugins", "covers")
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("backup-version.txt"))
            zip.write("kinetic-backup-v1".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            projects.forEach { file ->
                zip.putNextEntry(ZipEntry("projects/${file.name}"))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            backupFolders.forEach { folder ->
                val folderRoot = File(filesRoot, folder)
                if (folderRoot.isDirectory) {
                    folderRoot.walkTopDown().filter { it.isFile }.forEach { file ->
                        val relative = file.relativeTo(folderRoot).invariantSeparatorsPath
                        zip.putNextEntry(ZipEntry("$folder/$relative"))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
        }
        return projects.size
    }

    /** Restores only Kinetic project and media-cache entries; unrelated archive paths are ignored. */
    fun importBackup(input: InputStream): Int {
        val staging = File(filesRoot, ".kinetic-restore-${UUID.randomUUID()}")
            .apply { mkdirs() }
        var restoredProjects = 0
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory) {
                        val normalized = entry.name.replace('\\', '/')
                        val destinationRoot = when {
                            normalized.startsWith("projects/") -> File(staging, "projects")
                            normalized.startsWith("media-cache/") -> File(staging, "media-cache")
                            normalized.startsWith("effect-plugins/") -> File(staging, "effect-plugins")
                            normalized.startsWith("covers/") -> File(staging, "covers")
                            else -> null
                        }
                        if (destinationRoot != null) {
                            val relative = normalized.substringAfter('/')
                            if (relative.isNotBlank() && relative.split('/').none { it == ".." || it.isBlank() }) {
                                val target = File(destinationRoot, relative)
                                val canonicalRoot = destinationRoot.canonicalFile
                                val canonicalTarget = target.canonicalFile
                                if (canonicalTarget.path.startsWith(canonicalRoot.path + File.separator)) {
                                    target.parentFile?.mkdirs()
                                    target.outputStream().use { zip.copyTo(it) }
                                    if (normalized.startsWith("projects/") && target.extension == "kinetic") restoredProjects++
                                }
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            listOf("projects", "media-cache", "effect-plugins", "covers").forEach { folder ->
                val source = File(staging, folder)
                if (source.isDirectory) source.walkTopDown().filter { it.isFile }.forEach { staged ->
                    val relative = staged.relativeTo(source)
                    val destination = File(File(filesRoot, folder), relative.path)
                    destination.parentFile?.mkdirs()
                    val temporary = File(destination.parentFile, ".${destination.name}-${UUID.randomUUID()}.restore-tmp")
                    try {
                        staged.copyTo(temporary, overwrite = true)
                        // Keep the old file intact if the replacement cannot be committed.
                        if (!temporary.renameTo(destination)) {
                            throw java.io.IOException("Couldn't safely restore ${destination.name}.")
                        }
                    } finally {
                        if (temporary.exists()) temporary.delete()
                    }
                }
            }
            return restoredProjects
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Restores a cloud project package and its imported source media into this device workspace. */
    fun importCloudPackage(input: InputStream): Int = importBackup(input)

    data class ProjectInfo(val id: String, val name: String, val updatedAt: Long, val layerCount: Int)
    data class LoadedProject(val id: String, val name: String, val duration: Float, val resolution: Int, val time: Float, val layers: List<Layer>, val comp: CompSettings? = null, val beatMarkers: List<Float> = emptyList(), val beatNames: Map<Float, String> = emptyMap())

    fun list(): List<ProjectInfo> = root.listFiles { f -> f.isFile && f.extension == "kinetic" }
        ?.mapNotNull { file ->
            try {
                val json = JSONObject(file.readText())
                ProjectInfo(json.optString("id", file.nameWithoutExtension), json.optString("name", "Untitled"),
                    json.optLong("updatedAt", file.lastModified()), json.optJSONArray("layers")?.length() ?: 0)
            } catch (_: Exception) { null }
        }?.sortedByDescending { it.updatedAt } ?: emptyList()

    private fun validProjectId(id: String): Boolean =
        id.length in 1..80 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    @Synchronized
    fun save(editor: EditorState) {
        require(validProjectId(editor.projectId)) { "Invalid project ID." }
        val layers = JSONArray()
        editor.projectLayers.forEach { layer -> layers.put(layerToJson(layer)) }
        val json = JSONObject()
            .put("version", 3)
            .put("id", editor.projectId)
            .put("name", editor.projectName)
            .put("updatedAt", System.currentTimeMillis())
            .put("duration", editor.duration.toDouble())
            .put("resolution", editor.resolution)
            .put("comp", JSONObject().put("w", editor.compSettings.width).put("h", editor.compSettings.height)
                .put("fps", editor.compSettings.fps).put("bg", editor.compSettings.background)
                .put("shutterAngle", editor.compSettings.shutterAngle))
            .put("time", editor.time.toDouble())
            .put("beatMarkers", JSONArray().also { markers -> editor.beatMarkers.forEach { markers.put(it.toDouble()) } })
            .put("beatNames", JSONArray().also { names -> editor.beatNames.forEach { (t, name) -> names.put(JSONObject().put("t", t.toDouble()).put("name", name)) } })
            .put("layers", layers)
        val target = File(root, "${editor.projectId}.kinetic")
        // Unique temp files prevent overlapping autosaves from clobbering each other.
        val temp = File(root, ".${editor.projectId}-${UUID.randomUUID()}.tmp")
        try {
            temp.writeText(json.toString())
            // Never fall back to overwriting the live project: a failed rename must
            // leave the previous valid project untouched.
            if (!temp.renameTo(target)) {
                throw java.io.IOException("Couldn't atomically save project.")
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    fun load(id: String): LoadedProject? = if (!validProjectId(id)) null else try {
        val json = JSONObject(File(root, "$id.kinetic").readText())
        val layersJson = json.optJSONArray("layers") ?: JSONArray()
        val layers = (0 until layersJson.length()).mapNotNull { i ->
            try {
                val layerJson = layersJson.getJSONObject(i)
                layerFromJson(layerJson)
            } catch (_: Exception) { null }
        }
        val savedName = json.optString("name", "Untitled")
        val savedDuration = json.optDouble("duration", 5.0).toFloat().coerceAtLeast(0.1f)
        val comp = json.optJSONObject("comp")?.let {
            CompSettings(savedName, it.optInt("w", 1920), it.optInt("h", 1080), it.optInt("fps", 30),
                savedDuration, it.optLong("bg", 0xFF000000L), it.optDouble("shutterAngle", 180.0).toFloat()).sanitized()
        }
        val beatMarkers = (json.optJSONArray("beatMarkers") ?: JSONArray()).let { markers ->
            (0 until markers.length()).mapNotNull { index ->
                markers.optDouble(index).toFloat().takeIf { it.isFinite() && it >= 0f }
            }.distinct().sorted()
        }
        val beatNames = (json.optJSONArray("beatNames") ?: JSONArray()).let { names ->
            (0 until names.length()).mapNotNull { index ->
                names.optJSONObject(index)?.let { it.optDouble("t").toFloat() to it.optString("name") }
            }.toMap()
        }
        LoadedProject(json.optString("id", id), savedName, savedDuration,
            json.optInt("resolution", 1), json.optDouble("time", 0.0).toFloat(), layers, comp, beatMarkers, beatNames)
    } catch (_: Exception) { null }

    fun delete(id: String) { if (validProjectId(id)) File(root, "$id.kinetic").delete() }

    /** Creates a cloud package containing this project and the shared imported-media cache. */
    @Synchronized
    fun exportCloudPackage(id: String, output: OutputStream) {
        require(validProjectId(id)) { "Invalid project ID." }
        val source = File(root, "$id.kinetic")
        require(source.isFile) { "Project file no longer exists." }
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("package-version.txt"))
            zip.write("kinetic-cloud-v1".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("projects/$id.kinetic"))
            source.inputStream().buffered().use { it.copyTo(zip) }
            zip.closeEntry()
            File(File(filesRoot, "covers"), "$id.jpg").takeIf { it.isFile }?.let { cover ->
                zip.putNextEntry(ZipEntry("covers/$id.jpg"))
                cover.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            listOf("media-cache", "effect-plugins").forEach { folder ->
                val folderRoot = File(filesRoot, folder)
                if (folderRoot.isDirectory) folderRoot.walkTopDown().filter { it.isFile }.forEach { file ->
                    val relative = file.relativeTo(folderRoot).invariantSeparatorsPath
                    zip.putNextEntry(ZipEntry("$folder/$relative"))
                    file.inputStream().buffered().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    /** Writes one native .kinetic project file without bundling the whole workspace backup. */
    fun exportProjectFile(id: String, output: OutputStream) {
        require(validProjectId(id)) { "Invalid project ID." }
        val source = File(root, "$id.kinetic")
        require(source.isFile) { "Project file no longer exists." }
        source.inputStream().buffered().use { it.copyTo(output) }
        output.flush()
    }

    private fun layerToJson(l: Layer): JSONObject {
        val props = JSONObject()
        l.props.forEach { (id, p) ->
            val keys = JSONArray()
            p.keys.forEach { k -> keys.put(JSONObject().put("t", k.t.toDouble()).put("v", k.v.toDouble())
                .put("type", k.type.name).put("x1", k.x1.toDouble()).put("y1", k.y1.toDouble())
                .put("x2", k.x2.toDouble()).put("y2", k.y2.toDouble())
                .put("p1", k.p1.toDouble()).put("p2", k.p2.toDouble())) }
            val pj = JSONObject().put("base", p.base.toDouble()).put("keys", keys)
            p.expression?.let { pj.put("expression", it) }
            props.put(id.name, pj)
        }
        val maskJson: Any = l.maskPath?.let { mask ->
            val points = JSONArray().also { array ->
                mask.points.forEach { p -> array.put(JSONObject().put("x", p.x.toDouble()).put("y", p.y.toDouble())) }
            }
            val strokes = JSONArray().also { array ->
                mask.strokes.forEach { stroke ->
                    val strokePoints = JSONArray().also { ps ->
                        stroke.points.forEach { p -> ps.put(JSONObject().put("x", p.x.toDouble()).put("y", p.y.toDouble())) }
                    }
                    array.put(JSONObject().put("points", strokePoints).put("width", stroke.width.toDouble())
                        .put("foreground", stroke.foreground))
                }
            }
            JSONObject().put("kind", mask.kind).put("points", points).put("closed", mask.closed)
                .put("inverted", mask.inverted).put("mode", mask.mode).put("opacity", mask.opacity.toDouble())
                .put("feather", mask.feather.toDouble()).put("expansion", mask.expansion.toDouble())
                .put("brushSize", mask.brushSize.toDouble()).put("strokes", strokes).put("frozen", mask.frozen)
        } ?: JSONObject.NULL
        return JSONObject().put("id", l.id).put("type", l.type.name).put("name", l.name)
            .put("uri", l.uri).put("start", l.start.toDouble()).put("duration", l.duration.toDouble())
            .put("srcOffset", l.srcOffset.toDouble()).put("srcLength", if (l.srcLength.isFinite()) l.srcLength.toDouble() else -1.0)
            .put("width", l.width.toDouble()).put("height", l.height.toDouble()).put("visible", l.visible)
            .put("cameraTwoNode", l.cameraTwoNode).put("is3D", l.is3D).put("motionBlur", l.motionBlur)
            .put("parentId", l.parentId).put("linkedLayerId", l.linkedLayerId).put("scaleLinked", l.scaleLinked).put("text", l.text)
            .put("textStyle", l.textStyle.toJson()).put("textAnimators", l.textAnimators.toJson())
            .put("color", l.color).put("label", l.label).put("props", props)
            .put("effects", JSONArray(l.effects))
            .put("effectStack", JSONArray().also { array ->
                l.effectStack.forEach { effect ->
                    val parameters = JSONObject()
                    effect.parameters.forEach { (key, value) -> parameters.put(key, value.toDouble()) }
                    val parameterKeys = JSONObject()
                    effect.parameterKeys.forEach { (parameter, keys) ->
                        parameterKeys.put(parameter, JSONArray().also { keyArray ->
                            keys.forEach { key ->
                                keyArray.put(JSONObject().put("t", key.t.toDouble()).put("v", key.v.toDouble())
                                    .put("type", key.type.name).put("x1", key.x1.toDouble()).put("y1", key.y1.toDouble())
                                    .put("x2", key.x2.toDouble()).put("y2", key.y2.toDouble())
                                    .put("p1", key.p1.toDouble()).put("p2", key.p2.toDouble()))
                            }
                        })
                    }
                    val texts = JSONObject()
                    effect.texts.forEach { (key, value) -> texts.put(key, value) }
                    array.put(JSONObject().put("id", effect.id).put("name", effect.name)
                        .put("effectId", effect.effectId)
                        .put("enabled", effect.enabled).put("parameters", parameters)
                        .put("parameterKeys", parameterKeys).put("texts", texts))
                }
            })
            .put("speed", l.p(PropId.SPEED).base.toDouble()).put("reverse", l.reverse).put("volume", l.p(PropId.VOLUME).base.toDouble())
            .put("maskEnabled", l.maskEnabled).put("blendMode", l.blendMode)
            .put("shapeKind", l.shapeKind)
            .put("particleSettings", l.particleSettings?.let { particle ->
                JSONObject().put("preset", particle.preset).put("color", particle.color)
                    .put("endColor", particle.endColor).put("shape", particle.shape)
                    .put("additive", particle.additive).put("sphereEmitter", particle.sphereEmitter)
                    .put("emitterMotion", particle.emitterMotion).put("velocityFromMotion", particle.velocityFromMotion)
                    .put("spriteLayerId", particle.spriteLayerId).put("spriteTint", particle.spriteTint)
                    .put("orientToMotion", particle.orientToMotion).put("tailEnabled", particle.tailEnabled)
                    .put("showLayer", particle.showLayer).put("particleType", particle.particleType)
            } ?: JSONObject.NULL)
            .put("vectorPoints", JSONArray().also { points -> l.vectorPoints.forEach { point -> points.put(JSONObject().put("x", point.x.toDouble()).put("y", point.y.toDouble())) } })
            .put("vectorSmooth", JSONArray().also { a -> l.vectorSmooth.forEach { a.put(it) } })
            .put("vectorClosed", l.vectorClosed)
            .put("maskPath", maskJson)
            .put("precompLayers", JSONArray().also { children -> l.precompLayers.forEach { children.put(layerToJson(it)) } })
    }

    private fun layerFromJson(j: JSONObject): Layer {
        val propsJson = j.optJSONObject("props") ?: JSONObject()
        val props = PropId.values().associateWith { id ->
            val p = propsJson.optJSONObject(id.name) ?: JSONObject().put("base", when (id) {
                PropId.ANCHOR_X, PropId.ANCHOR_Y -> 0.0
                PropId.POS_X -> 960.0; PropId.POS_Y -> 540.0
                PropId.SCALE_X, PropId.SCALE_Y, PropId.OPACITY -> 100.0
                PropId.CAM_ZOOM, PropId.CAM_FOCUS -> com.kinetic.app.model.CAMERA_DEFAULT_ZOOM.toDouble()
                PropId.CAM_POI_X -> 960.0; PropId.CAM_POI_Y -> 540.0
                PropId.CAM_BLUR -> 100.0
                PropId.PARTICLE_RATE -> 60.0
                PropId.PARTICLE_PREROLL -> 1000.0
                PropId.PARTICLE_LIFETIME -> 2.0
                PropId.PARTICLE_LIFE_RANDOM -> 20.0
                PropId.PARTICLE_VELOCITY -> 80.0
                PropId.PARTICLE_VELOCITY_RANDOM -> 20.0
                PropId.PARTICLE_SPREAD -> 28.0
                PropId.PARTICLE_SIZE -> 6.0
                PropId.PARTICLE_SIZE_RANDOM -> 30.0
                PropId.PARTICLE_OPACITY -> 100.0
                PropId.PARTICLE_TURBULENCE_SPEED -> 1.0
                PropId.PARTICLE_TAIL_SEGMENTS -> 8.0
                PropId.PARTICLE_TAIL_WIDTH, PropId.PARTICLE_TAIL_OPACITY -> 100.0
                PropId.SPEED -> j.optDouble("speed", 1.0)
                PropId.VOLUME -> j.optDouble("volume", 1.0)
                else -> com.kinetic.app.model.taDefault(id)?.toDouble() ?: if (id.isVectorPoint) {
                    val point = j.optJSONArray("vectorPoints")?.optJSONObject(id.vectorPointIndex)
                    point?.optDouble(if (id.vectorPointAxis == 'X') "x" else "y", 0.5) ?: 0.5
                } else 0.0
            })
            val arr = p.optJSONArray("keys") ?: JSONArray()
            val keys = (0 until arr.length()).mapNotNull { i ->
                val k = arr.optJSONObject(i) ?: return@mapNotNull null
                Keyframe(k.optDouble("t").toFloat(), k.optDouble("v").toFloat(),
                    runCatching { KeyType.valueOf(k.optString("type", "LINEAR")) }.getOrDefault(KeyType.LINEAR),
                    k.optDouble("x1", 0.42).toFloat(), k.optDouble("y1", 0.0).toFloat(),
                    k.optDouble("x2", 0.58).toFloat(), k.optDouble("y2", 1.0).toFloat(),
                    k.optDouble("p1", 0.0).toFloat(), k.optDouble("p2", 0.0).toFloat())
            }
            Prop(p.optDouble("base", 0.0).toFloat(), keys, p.optString("expression").takeIf { it.isNotBlank() })
        }
        val maskPath = j.optJSONObject("maskPath")?.let { mask ->
            val pointsJson = mask.optJSONArray("points") ?: JSONArray()
            val points = (0 until pointsJson.length()).mapNotNull { index ->
                pointsJson.optJSONObject(index)?.let { p ->
                    VectorPoint(p.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
                        p.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f))
                }
            }
            val strokesJson = mask.optJSONArray("strokes") ?: JSONArray()
            val strokes = (0 until strokesJson.length()).mapNotNull { index ->
                strokesJson.optJSONObject(index)?.let { stroke ->
                    val strokePointsJson = stroke.optJSONArray("points") ?: JSONArray()
                    val strokePoints = (0 until strokePointsJson.length()).mapNotNull { pointIndex ->
                        strokePointsJson.optJSONObject(pointIndex)?.let { p ->
                            VectorPoint(p.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
                                p.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f))
                        }
                    }
                    MaskStroke(strokePoints, stroke.optDouble("width", 0.045).toFloat().coerceIn(0.002f, 0.5f),
                        stroke.optBoolean("foreground", true))
                }
            }
            LayerMask(
                kind = mask.optString("kind", "Pen"), points = points,
                closed = mask.optBoolean("closed", false), inverted = mask.optBoolean("inverted", false),
                mode = mask.optString("mode", "Add"), opacity = mask.optDouble("opacity", 100.0).toFloat().coerceIn(0f, 100f),
                feather = mask.optDouble("feather", 0.0).toFloat().coerceIn(0f, 200f),
                expansion = mask.optDouble("expansion", 0.0).toFloat().coerceIn(-200f, 200f),
                brushSize = mask.optDouble("brushSize", 0.045).toFloat().coerceIn(0.002f, 0.5f),
                strokes = strokes, frozen = mask.optBoolean("frozen", false)
            )
        }
        val particleJson = j.optJSONObject("particleSettings")
        val particleSettings = particleJson?.let { particle ->
            ParticleSettings(
                preset = particle.optString("preset", "Sparks"),
                color = particle.optInt("color", 0xFFFFFFFF.toInt()),
                endColor = particle.optInt("endColor", 0x00FFFFFF),
                shape = particle.optString("shape", "Circle"),
                additive = particle.optBoolean("additive", true),
                sphereEmitter = particle.optBoolean("sphereEmitter", false),
                emitterMotion = particle.optString("emitterMotion", "Leave Trail"),
                velocityFromMotion = particle.optBoolean("velocityFromMotion", false),
                spriteLayerId = particle.optString("spriteLayerId").takeIf { it.isNotBlank() && it != "null" },
                spriteTint = particle.optBoolean("spriteTint", true),
                orientToMotion = particle.optBoolean("orientToMotion", false),
                tailEnabled = particle.optBoolean("tailEnabled", false),
                showLayer = particle.optBoolean("showLayer", true),
                particleType = particle.optString("particleType", "Sphere")
            )
        }
        val srcLength = j.optDouble("srcLength", -1.0).toFloat().let { if (it < 0f) Float.POSITIVE_INFINITY else it }
        return Layer(id = j.optString("id", UUID.randomUUID().toString()),
            type = runCatching { LayerType.valueOf(j.optString("type", "SHAPE")) }.getOrDefault(LayerType.SHAPE),
            name = j.optString("name", "Layer"), uri = j.optString("uri").takeIf { it.isNotBlank() && it != "null" },
            start = j.optDouble("start", 0.0).toFloat(), duration = j.optDouble("duration", 5.0).toFloat(),
            srcOffset = j.optDouble("srcOffset", 0.0).toFloat(), srcLength = srcLength,
            width = j.optDouble("width", 100.0).toFloat(), height = j.optDouble("height", 100.0).toFloat(),
            visible = j.optBoolean("visible", true),
            is3D = j.optBoolean("is3D", false) ||
                j.optString("type") == "PARTICULAR" || j.optString("type") == "CAMERA",
            cameraTwoNode = j.optBoolean("cameraTwoNode", true), motionBlur = j.optBoolean("motionBlur", false),
            parentId = j.optString("parentId").takeIf { it.isNotBlank() && it != "null" },
            linkedLayerId = j.optString("linkedLayerId").takeIf { it.isNotBlank() && it != "null" },
            scaleLinked = j.optBoolean("scaleLinked", false), text = j.optString("text", "Text"),
            textStyle = com.kinetic.app.model.textStyleFromJson(j.optJSONObject("textStyle")),
            textAnimators = com.kinetic.app.model.textAnimatorsFromJson(j.optJSONArray("textAnimators")),
            color = j.optInt("color", 0xFF8D8BA3.toInt()), particleSettings = particleSettings, props = props,
            effects = (j.optJSONArray("effects") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optString(it) } },
            effectStack = (j.optJSONArray("effectStack") ?: JSONArray()).let { array ->
                (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    // Effects saved before the EffectCraft engine have no effect id. They were
                    // Kinetic's built-in effects, which no longer exist, so they are not loaded.
                    val savedId = item.optString("effectId")
                    if (savedId.isBlank()) return@mapNotNull null
                    val replaced = savedId == "ec.stylize.glow"
                    val effectId = if (replaced) "kinetic.glow" else savedId
                    val template = createEffect(effectId) ?: return@mapNotNull null
                    val name = template.name
                    val defaults = template.parameters
                    val jsonParameters = item.optJSONObject("parameters").takeUnless { replaced } ?: JSONObject()
                    val parameters = defaults.toMutableMap()
                    val iterator = jsonParameters.keys()
                    while (iterator.hasNext()) {
                        val key = iterator.next()
                        parameters[key] = jsonParameters.optDouble(key, parameters[key]?.toDouble() ?: 0.0).toFloat()
                    }
                    val keyJson = item.optJSONObject("parameterKeys").takeUnless { replaced } ?: JSONObject()
                    val parameterKeys = mutableMapOf<String, List<Keyframe>>()
                    val keyNames = keyJson.keys()
                    while (keyNames.hasNext()) {
                        val parameter = keyNames.next()
                        val keyArray = keyJson.optJSONArray(parameter) ?: JSONArray()
                        val keys = (0 until keyArray.length()).mapNotNull { keyIndex ->
                            val key = keyArray.optJSONObject(keyIndex) ?: return@mapNotNull null
                            Keyframe(key.optDouble("t").toFloat(), key.optDouble("v").toFloat(),
                                runCatching { KeyType.valueOf(key.optString("type", "LINEAR")) }.getOrDefault(KeyType.LINEAR),
                                key.optDouble("x1", 0.42).toFloat(), key.optDouble("y1", 0.0).toFloat(),
                                key.optDouble("x2", 0.58).toFloat(), key.optDouble("y2", 1.0).toFloat(),
                                key.optDouble("p1", 0.0).toFloat(), key.optDouble("p2", 0.0).toFloat())
                        }.sortedBy { it.t }
                        if (keys.isNotEmpty()) parameterKeys[parameter] = keys
                    }
                    val textJson = item.optJSONObject("texts") ?: JSONObject()
                    val texts = template.texts.toMutableMap()
                    textJson.keys().forEach { key -> texts[key] = textJson.optString(key) }
                    EffectInstance(item.optString("id", UUID.randomUUID().toString()), name,
                        item.optBoolean("enabled", true), parameters, parameterKeys, effectId, texts)
                }
            },
            speed = j.optDouble("speed", 1.0).toFloat().coerceIn(0.01f, 1000f),
            reverse = j.optBoolean("reverse", false),
            volume = j.optDouble("volume", 1.0).toFloat().coerceIn(0f, 2f),
            label = j.optInt("label", 0),
            maskEnabled = j.optBoolean("maskEnabled", false), blendMode = j.optString("blendMode", "Normal"),
            shapeKind = j.optString("shapeKind", "Rectangle"),
            vectorPoints = (j.optJSONArray("vectorPoints") ?: JSONArray()).let { points -> (0 until points.length()).mapNotNull { index -> points.optJSONObject(index)?.let { point -> VectorPoint(point.optDouble("x", 0.5).toFloat(), point.optDouble("y", 0.5).toFloat()) } } },
            vectorSmooth = (j.optJSONArray("vectorSmooth") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optBoolean(it, false) } },
            vectorClosed = j.optBoolean("vectorClosed", true),
            maskPath = maskPath,
            precompLayers = (j.optJSONArray("precompLayers") ?: JSONArray()).let { children ->
                (0 until children.length()).mapNotNull { index ->
                    children.optJSONObject(index)?.let { child -> runCatching { layerFromJson(child) }.getOrNull() }
                }
            })
    }
}
