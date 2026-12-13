package com.kinetic.app.plugins

import com.kinetic.app.model.EditorState
import com.kinetic.app.model.Layer
import com.kinetic.app.model.PropId
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.EvaluatorException
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject

/**
 * Sandboxed ExtendScript-compatible JavaScript subset for user-authored .jsx scripts.
 * It intentionally exposes Kinetic composition operations, never Android/Java classes,
 * files, processes, reflection, sockets, or arbitrary host objects.
 */
class ExtendScriptRuntime(private val executionLimitMs: Long = 2_000L) {
    private val deadline = ThreadLocal<Long>()
    private var currentEditor: EditorState? = null

    private val factory = object : ContextFactory() {
        override fun makeContext(): Context = super.makeContext().apply {
            optimizationLevel = -1
            languageVersion = Context.VERSION_ES6
            instructionObserverThreshold = 10_000
            setClassShutter(org.mozilla.javascript.ClassShutter { false })
        }

        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            if (System.nanoTime() > (deadline.get() ?: Long.MAX_VALUE)) {
                throw EvaluatorException("Script stopped: execution time limit exceeded.")
            }
        }
    }

    fun execute(source: String, editor: EditorState): Result<String> = runCatching {
        currentEditor = editor
        require(source.length <= MAX_SCRIPT_CHARS) { "Script exceeds the 1 MB source limit." }
        factory.call { cx ->
            deadline.set(System.nanoTime() + executionLimitMs * 1_000_000L)
            try {
                val scope = cx.initSafeStandardObjects(null, true)
                installHostApi(scope, editor)
                val result = cx.evaluateString(scope, source, "user-plugin.jsx", 1, null)
                Context.toString(result).take(MAX_RESULT_CHARS)
            } finally {
                deadline.remove()
                currentEditor = null
            }
        }
    }

    private fun installHostApi(scope: Scriptable, editor: EditorState) {
        val app = NativeObjectFactory.objectIn(scope)
        val project = NativeObjectFactory.objectIn(scope)
        val comp = NativeObjectFactory.objectIn(scope)
        val layers = NativeObjectFactory.objectIn(scope)

        NativeObjectFactory.value(comp, "name") { editor.projectName }
        NativeObjectFactory.value(comp, "duration") { editor.duration.toDouble() }
        NativeObjectFactory.value(comp, "frameRate") { editor.fps }
        NativeObjectFactory.value(comp, "width") { editor.compSettings.width }
        NativeObjectFactory.value(comp, "height") { editor.compSettings.height }
        NativeObjectFactory.value(comp, "numLayers") { editor.layers.size }
        NativeObjectFactory.value(comp, "time") { editor.time.toDouble() }
        NativeObjectFactory.value(project, "activeItem") { comp }
        NativeObjectFactory.value(project, "numItems") { 1 }
        NativeObjectFactory.value(app, "project") { project }
        NativeObjectFactory.function(app, "beginUndoGroup") { _ -> org.mozilla.javascript.Undefined.instance }
        NativeObjectFactory.function(app, "endUndoGroup") { _ -> org.mozilla.javascript.Undefined.instance }
        NativeObjectFactory.value(comp, "layers") { layers }
        NativeObjectFactory.value(layers, "length") { editor.layers.size }

        NativeObjectFactory.function(layers, "addNull") { args ->
            editor.addNull()
            layerObject(scope, editor.selected)
        }
        NativeObjectFactory.function(layers, "addText") { args ->
            editor.addText()
            args.firstOrNull()?.toString()?.takeIf { it.isNotBlank() }?.let { editor.selected?.let { l -> editor.setText(l.id, it) } }
            layerObject(scope, editor.selected)
        }
        NativeObjectFactory.function(layers, "addSolid") { args ->
            val color = (args.getOrNull(0) as? Scriptable)?.let { colorArray ->
                val r = ScriptableObject.getProperty(colorArray, 0).numberOr(1.0)
                val g = ScriptableObject.getProperty(colorArray, 1).numberOr(1.0)
                val b = ScriptableObject.getProperty(colorArray, 2).numberOr(1.0)
                (0xFF shl 24) or ((r * 255).toInt().coerceIn(0, 255) shl 16) or
                    ((g * 255).toInt().coerceIn(0, 255) shl 8) or (b * 255).toInt().coerceIn(0, 255)
            } ?: -1
            editor.addSolid(color)
            layerObject(scope, editor.selected)
        }
        NativeObjectFactory.function(layers, "addAdjustmentLayer") { _ ->
            editor.addAdjustment()
            layerObject(scope, editor.selected)
        }
        NativeObjectFactory.function(layers, "addCamera") { args ->
            val name = args.getOrNull(0)?.toString()?.takeIf { it.isNotBlank() } ?: "Camera"
            val twoNode = args.getOrNull(1)?.toString()?.equals("false", true) != true
            editor.addCamera(twoNode)
            editor.selected?.let { layer -> editor.updateLayer(layer.id) { it.copy(name = name) } }
            layerObject(scope, editor.selected)
        }
        NativeObjectFactory.function(layers, "addShape") { args ->
            val shape = args.getOrNull(0)?.toString()?.takeIf { it.isNotBlank() } ?: "Rectangle"
            editor.addShape(shape)
            layerObject(scope, editor.selected)
        }
        NativeObjectFactory.function(layers, "item") { args ->
            val index = args.firstOrNull().numberOr(1.0).toInt() - 1
            layerObject(scope, editor.layers.getOrNull(index))
        }
        NativeObjectFactory.function(layers, "add") { _ ->
            throw EvaluatorException("Use addNull(), addText(), addSolid(), addCamera(), or addShape() in Kinetic.")
        }
        ScriptableObject.putProperty(scope, "app", app)
        ScriptableObject.putProperty(scope, "Kinetic", app)
    }

    private fun layerObject(scope: Scriptable, layer: Layer?): Any {
        if (layer == null) return org.mozilla.javascript.Undefined.instance
        val result = NativeObjectFactory.objectIn(scope)
        NativeObjectFactory.value(result, "id") { layer.id }
        NativeObjectFactory.value(result, "name") { layer.name }
        NativeObjectFactory.value(result, "index") { currentEditor?.layers?.indexOfFirst { it.id == layer.id }?.plus(1) ?: 0 }
        NativeObjectFactory.value(result, "enabled") { layer.visible }
        NativeObjectFactory.value(result, "startTime") { layer.start.toDouble() }
        NativeObjectFactory.value(result, "outPoint") { layer.end.toDouble() }
        NativeObjectFactory.function(result, "setValue") { args ->
            val property = args.getOrNull(0)?.toString()?.let { runCatching { PropId.valueOf(it) }.getOrNull() }
                ?: throw EvaluatorException("Unknown Kinetic property. Use a PropId name such as POS_X or OPACITY.")
            val value = args.getOrNull(1).numberOr(Double.NaN)
            require(value.isFinite()) { "Property value must be a finite number." }
            currentEditor?.setPropValue(layer.id, property, value.toFloat())
            org.mozilla.javascript.Undefined.instance
        }
        NativeObjectFactory.function(result, "applyEffect") { args ->
            val effectId = args.firstOrNull()?.toString()?.takeIf { it.isNotBlank() }
                ?: throw EvaluatorException("An effect ID is required.")
            val applied = currentEditor?.addEffect(layer.id, effectId) == true
            applied
        }
        NativeObjectFactory.function(result, "setEnabled") { args ->
            val enabled = args.firstOrNull()?.toString()?.equals("false", true) != true
            currentEditor?.updateLayer(layer.id) { it.copy(visible = enabled) }
            org.mozilla.javascript.Undefined.instance
        }
        NativeObjectFactory.function(result, "setName") { args ->
            val name = args.firstOrNull()?.toString()?.takeIf { it.isNotBlank() }
                ?: throw EvaluatorException("Layer name cannot be empty.")
            currentEditor?.updateLayer(layer.id) { it.copy(name = name) }
            org.mozilla.javascript.Undefined.instance
        }
        return result
    }

    private object NativeObjectFactory {
        fun objectIn(parent: Scriptable): ScriptableObject =
            ScriptableObject.getTopLevelScope(parent).let { NativeObject().apply { parentScope = it; prototype = ScriptableObject.getObjectPrototype(it) } }

        fun value(target: ScriptableObject, name: String, getter: () -> Any?) {
            ScriptableObject.putProperty(target, name, Context.javaToJS(getter(), target))
        }

        fun function(target: ScriptableObject, name: String, callback: (Array<out Any>) -> Any?) {
            define(target, name, object : BaseFunction() {
                override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable, args: Array<out Any>): Any =
                    Context.javaToJS(callback(args), scope)
            })
        }

        private fun define(target: ScriptableObject, name: String, function: BaseFunction) {
            function.parentScope = target
            function.prototype = ScriptableObject.getFunctionPrototype(target)
            target.defineProperty(name, function, ScriptableObject.DONTENUM)
        }
    }

    private fun Any?.numberOr(fallback: Double): Double = (this as? Number)?.toDouble() ?: fallback

    companion object {
        private const val MAX_SCRIPT_CHARS = 1_000_000
        private const val MAX_RESULT_CHARS = 16_000
    }
}
