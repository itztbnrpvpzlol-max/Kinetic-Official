package com.kinetic.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.kinetic.app.R
import kotlin.math.cos
import kotlin.math.sin

/**
 * Kinetic's compact outline icon set. The matching SVG source sprite lives in
 * app/src/main/assets/icons/kinetic-icons.svg; these Compose paths keep the
 * editor's frequently redrawn controls native and allocation-light.
 */
enum class IconKind {
    UNCOMP, LOOKS, CUBE, POLYGON, NOISE, GAUGE, DISTORT, EXTRACT, SHIELD, HISTORY, LIBRARY, NEW_LAYER,
    EYE, EYE_OFF, HANDLE, PLAY, PAUSE, UNDO, REDO, DIAMOND, DIAMOND_FILLED, STOPWATCH,
    SELECT, SHAPES, STAR, LAYERS, SLIDERS, PREV, NEXT, CHEVRON_DOWN, CHEVRON_UP, MENU, PLUS,
    IMAGE, MUSIC, VIDEO, NULL, ADJ, TEXT, PARENT,
    LOCK, UNLOCK, SETTINGS, EXPORT, IMPORT, DELETE, CUT, SPLIT, CROP, ROTATE, FLIP,
    COPY, DUPLICATE, TRIM_START, TRIM_END, BRING_TO_PLAYHEAD, BRING_TO_PLAYHEAD_LEFT, EXTEND_TO_PLAYHEAD, EXTEND_TO_PLAYHEAD_LEFT, MORE, ZOOM_IN, ZOOM_OUT, EFFECTS, FILTER, MASK, BLEND, WAVEFORM, SEARCH,
    BACK, FRAME_BACK, FRAME_FORWARD, SKIP_START, SKIP_END, CLOSE, CHECK, SHARE, FOLDER, HOME, MIC, MUTE, VOLUME, GRID, ALIGN, FIT,
    FULLSCREEN, DOWNLOAD, UPLOAD, INFO, GRAPH, MOTION, MORE_V, PASTE, SOLID, CAMERA, VECTOR, EDIT, MOTION_BLUR, THREE_D, ALIGN_L, ALIGN_C, ALIGN_R, CLOCK, CLIPS
}

private fun importedIcon(kind: IconKind): Int? = when (kind) {
    IconKind.SKIP_START -> R.drawable.ic_k_skip_start
    IconKind.SKIP_END -> R.drawable.ic_k_skip_end
    IconKind.FRAME_BACK -> R.drawable.ic_k_frame_prev
    IconKind.FRAME_FORWARD -> R.drawable.ic_k_frame_next
    IconKind.SEARCH -> R.drawable.ic_k_search
    IconKind.EXPORT -> R.drawable.ic_k_export
    IconKind.CLOCK -> R.drawable.ic_k_clock
    IconKind.NEXT, IconKind.CHEVRON_DOWN, IconKind.CHEVRON_UP -> R.drawable.ic_k_chevron_right
    IconKind.PREV, IconKind.BACK -> R.drawable.ic_k_chevron_left
    IconKind.CLOSE -> R.drawable.ic_k_close
    IconKind.EYE, IconKind.EYE_OFF -> R.drawable.ic_k_eye
    IconKind.SETTINGS -> R.drawable.ic_k_settings
    IconKind.FOLDER -> R.drawable.ic_k_folder
    IconKind.DELETE -> R.drawable.ic_k_trash
    IconKind.MUSIC -> R.drawable.ic_k_audio_list
    IconKind.HOME -> R.drawable.ic_k_home
    IconKind.UNLOCK -> R.drawable.ic_k_unlock
    IconKind.SLIDERS -> R.drawable.ic_k_switches
    IconKind.CAMERA -> R.drawable.ic_k_camera
    IconKind.DUPLICATE -> R.drawable.ic_k_duplicate
    IconKind.GRID -> R.drawable.ic_k_grid
    else -> null
}

@Composable
fun KIcon(kind: IconKind, tint: Color, modifier: Modifier = Modifier.size(22.dp)) {
    val res = importedIcon(kind)
    if (res != null) {
        Box(modifier) {
            val turn = when (kind) { IconKind.CHEVRON_DOWN -> 90f; IconKind.CHEVRON_UP -> -90f; else -> 0f }
            Image(painterResource(res), null, Modifier.fillMaxSize().rotate(turn), colorFilter = ColorFilter.tint(tint))
            if (kind == IconKind.EYE_OFF) Canvas(Modifier.fillMaxSize()) {
                drawLine(tint, Offset(size.width * .16f, size.height * .84f), Offset(size.width * .84f, size.height * .16f), strokeWidth = size.width * .09f, cap = StrokeCap.Round)
            }
        }
        return
    }
    KIconCanvas(kind, tint, modifier)
}

@Composable
private fun KIconCanvas(kind: IconKind, tint: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val sw = w * 0.09f
        val st = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun pt(x: Float, y: Float) = Offset(w * x, h * y)
        fun poly(closed: Boolean, vararg pts: Any): Path = Path().apply {
            moveTo((pts[0] as Offset).x, (pts[0] as Offset).y)
            for (i in 1 until pts.size) lineTo((pts[i] as Offset).x, (pts[i] as Offset).y)
            if (closed) close()
        }
        fun line(a: Offset, b: Offset) = drawLine(tint, a, b, strokeWidth = sw, cap = StrokeCap.Round)
        fun outlinedCircle(cx: Float, cy: Float, r: Float) = drawCircle(tint, w * r, pt(cx, cy), style = st)
        fun filledCircle(cx: Float, cy: Float, r: Float) = drawCircle(tint, w * r, pt(cx, cy))
        fun rect(x: Float, y: Float, rw: Float, rh: Float, radius: Float = .06f) =
            drawRoundRect(tint, pt(x, y), Size(w * rw, h * rh), CornerRadius(w * radius), style = st)

        when (kind) {
            IconKind.UNCOMP -> { rect(.1f,.1f,.34f,.34f); rect(.56f,.56f,.34f,.34f); line(pt(.56f,.44f),pt(.86f,.14f)); line(pt(.66f,.14f),pt(.86f,.14f)); line(pt(.86f,.14f),pt(.86f,.34f)) }
            IconKind.LOOKS -> { outlinedCircle(.38f,.38f,.24f); outlinedCircle(.62f,.38f,.24f); outlinedCircle(.5f,.62f,.24f) }
            IconKind.CUBE -> { drawPath(poly(true,pt(.5f,.08f),pt(.88f,.29f),pt(.88f,.71f),pt(.5f,.92f),pt(.12f,.71f),pt(.12f,.29f)),tint,style=st); line(pt(.12f,.29f),pt(.5f,.5f)); line(pt(.88f,.29f),pt(.5f,.5f)); line(pt(.5f,.5f),pt(.5f,.92f)) }
            IconKind.POLYGON -> drawPath(poly(true,pt(.5f,.1f),pt(.9f,.4f),pt(.75f,.87f),pt(.25f,.87f),pt(.1f,.4f)),tint,style=st)
            IconKind.NOISE -> { for(x in 0..3) for(y in 0..3) filledCircle(.2f+x*.2f,.2f+y*.2f,if((x*3+y*5)%4<2) .075f else .035f) }
            IconKind.GAUGE -> { drawArc(tint,160f,220f,false,pt(.12f,.18f),Size(w*.76f,h*.76f),style=st); line(pt(.5f,.58f),pt(.7f,.36f)); filledCircle(.5f,.58f,.07f) }
            IconKind.DISTORT -> { for(y in 0..2) { val top=.22f+y*.28f; val wave=Path().apply { moveTo(w*.1f,h*top); cubicTo(w*.35f,h*(top-.2f),w*.65f,h*(top+.2f),w*.9f,h*top) }; drawPath(wave,tint,style=st) } }
            IconKind.EXTRACT -> { line(pt(.12f,.4f),pt(.12f,.6f)); line(pt(.27f,.24f),pt(.27f,.76f)); line(pt(.42f,.36f),pt(.42f,.64f)); line(pt(.54f,.5f),pt(.9f,.5f)); line(pt(.76f,.36f),pt(.9f,.5f)); line(pt(.76f,.64f),pt(.9f,.5f)) }
            IconKind.SHIELD -> { drawPath(poly(true,pt(.5f,.08f),pt(.86f,.22f),pt(.8f,.66f),pt(.5f,.92f),pt(.2f,.66f),pt(.14f,.22f)),tint,style=st); line(pt(.34f,.5f),pt(.46f,.62f)); line(pt(.46f,.62f),pt(.68f,.36f)) }
            IconKind.HISTORY -> { drawArc(tint,-140f,310f,false,pt(.14f,.14f),Size(w*.72f,h*.72f),style=st); line(pt(.22f,.12f),pt(.22f,.3f)); line(pt(.22f,.3f),pt(.4f,.3f)); line(pt(.5f,.3f),pt(.5f,.52f)); line(pt(.5f,.52f),pt(.66f,.62f)) }
            IconKind.LIBRARY -> { rect(.26f,.26f,.62f,.62f); line(pt(.12f,.12f),pt(.72f,.12f)); line(pt(.12f,.12f),pt(.12f,.72f)); line(pt(.32f,.76f),pt(.5f,.54f)); line(pt(.5f,.54f),pt(.8f,.76f)) }
            IconKind.NEW_LAYER -> { drawPath(poly(true,pt(.42f,.14f),pt(.76f,.32f),pt(.42f,.5f),pt(.08f,.32f)),tint,style=st); drawPath(poly(false,pt(.08f,.52f),pt(.42f,.7f),pt(.6f,.6f)),tint,style=st); line(pt(.76f,.58f),pt(.76f,.9f)); line(pt(.6f,.74f),pt(.92f,.74f)) }
            IconKind.CLOCK -> { outlinedCircle(.5f,.5f,.36f); line(pt(.5f,.28f),pt(.5f,.52f)); line(pt(.5f,.52f),pt(.68f,.52f)) }
            IconKind.EYE, IconKind.EYE_OFF -> {
                val p = Path().apply {
                    moveTo(w * .08f, h * .5f)
                    cubicTo(w * .25f, h * .2f, w * .75f, h * .2f, w * .92f, h * .5f)
                    cubicTo(w * .75f, h * .8f, w * .25f, h * .8f, w * .08f, h * .5f)
                    close()
                }
                drawPath(p, tint, style = st); filledCircle(.5f, .5f, .14f)
                if (kind == IconKind.EYE_OFF) line(pt(.15f, .85f), pt(.85f, .15f))
            }
            IconKind.HANDLE -> { line(pt(.18f,.3f),pt(.82f,.3f)); line(pt(.18f,.5f),pt(.82f,.5f)); line(pt(.18f,.7f),pt(.82f,.7f)) }
            IconKind.PARENT -> { outlinedCircle(.5f,.2f,.16f); outlinedCircle(.5f,.8f,.16f); line(pt(.5f,.36f),pt(.5f,.64f)) }
            IconKind.PLAY -> drawPath(poly(true,pt(.3f,.15f),pt(.85f,.5f),pt(.3f,.85f)),tint)
            IconKind.PAUSE -> { drawRect(tint,pt(.22f,.15f),Size(w*.2f,h*.7f)); drawRect(tint,pt(.58f,.15f),Size(w*.2f,h*.7f)) }
            IconKind.UNDO, IconKind.REDO -> {
                val flip = if (kind == IconKind.REDO) -1f else 1f
                scale(flip,1f,pivot=Offset(w/2f,h/2f)) {
                    val p=Path().apply { moveTo(w*.82f,h*.78f); cubicTo(w*.92f,h*.45f,w*.6f,h*.32f,w*.28f,h*.42f) }
                    drawPath(p,tint,style=st); drawPath(poly(false,pt(.4f,.22f),pt(.22f,.43f),pt(.44f,.6f)),tint,style=st)
                }
            }
            IconKind.DIAMOND, IconKind.DIAMOND_FILLED -> {
                val d=poly(true,pt(.5f,.12f),pt(.88f,.5f),pt(.5f,.88f),pt(.12f,.5f))
                if(kind==IconKind.DIAMOND_FILLED) drawPath(d,tint) else drawPath(d,tint,style=st)
            }
            IconKind.STOPWATCH -> { outlinedCircle(.5f,.58f,.32f); line(pt(.5f,.58f),pt(.5f,.4f)); line(pt(.38f,.1f),pt(.62f,.1f)); line(pt(.5f,.1f),pt(.5f,.24f)) }
            IconKind.SELECT -> drawPath(poly(true,pt(.28f,.12f),pt(.28f,.78f),pt(.44f,.62f),pt(.56f,.9f),pt(.67f,.84f),pt(.55f,.58f),pt(.78f,.58f)),tint,style=st)
            IconKind.SHAPES -> {
                // Shape layer: outlined circle above/overlapping an outlined triangle.
                outlinedCircle(.36f,.32f,.19f)
                drawPath(poly(true,pt(.43f,.46f),pt(.88f,.88f),pt(.18f,.88f)),tint,style=st)
            }
            IconKind.STAR -> {
                val star=Path()
                for(i in 0 until 10){ val r=if(i%2==0).42f else .18f; val a=-Math.PI/2+i*Math.PI/5; val x=w*(.5f+r*cos(a).toFloat()); val y=h*(.5f+r*sin(a).toFloat()); if(i==0)star.moveTo(x,y) else star.lineTo(x,y) }
                star.close(); drawPath(star,tint,style=st)
            }
            IconKind.EFFECTS -> {
                // One large four-point sparkle with two smaller companion sparkles.
                fun sparkle(cx: Float, cy: Float, rx: Float, ry: Float) {
                    val p = Path().apply {
                        moveTo(w * cx, h * (cy - ry))
                        cubicTo(w * (cx + rx * .16f), h * (cy - ry * .16f), w * (cx + rx * .16f), h * (cy - ry * .16f), w * (cx + rx), h * cy)
                        cubicTo(w * (cx + rx * .16f), h * (cy + ry * .16f), w * (cx + rx * .16f), h * (cy + ry * .16f), w * cx, h * (cy + ry))
                        cubicTo(w * (cx - rx * .16f), h * (cy + ry * .16f), w * (cx - rx * .16f), h * (cy + ry * .16f), w * (cx - rx), h * cy)
                        cubicTo(w * (cx - rx * .16f), h * (cy - ry * .16f), w * (cx - rx * .16f), h * (cy - ry * .16f), w * cx, h * (cy - ry))
                        close()
                    }
                    drawPath(p, tint)
                }
                sparkle(.43f,.52f,.27f,.39f)
                sparkle(.79f,.23f,.105f,.15f)
                sparkle(.78f,.78f,.105f,.15f)
            }
            IconKind.MOTION_BLUR -> {
                line(pt(.12f,.3f),pt(.62f,.3f)); line(pt(.22f,.5f),pt(.82f,.5f)); line(pt(.12f,.7f),pt(.62f,.7f))
                drawPath(poly(true,pt(.68f,.2f),pt(.9f,.5f),pt(.68f,.8f)),tint)
            }
            IconKind.THREE_D -> {
                val p=Path().apply{moveTo(w*.5f,h*.08f);lineTo(w*.9f,h*.3f);lineTo(w*.9f,h*.7f);lineTo(w*.5f,h*.92f);lineTo(w*.1f,h*.7f);lineTo(w*.1f,h*.3f);close()}
                drawPath(p,tint,style=st); line(pt(.5f,.08f),pt(.5f,.5f)); line(pt(.1f,.3f),pt(.5f,.5f)); line(pt(.9f,.3f),pt(.5f,.5f)); line(pt(.5f,.5f),pt(.5f,.92f))
            }
            IconKind.LAYERS -> { drawPath(poly(true,pt(.1f,.38f),pt(.5f,.18f),pt(.9f,.38f),pt(.5f,.58f)),tint,style=st); drawPath(poly(false,pt(.1f,.54f),pt(.5f,.74f),pt(.9f,.54f)),tint,style=st); drawPath(poly(false,pt(.1f,.7f),pt(.5f,.9f),pt(.9f,.7f)),tint,style=st) }
            IconKind.SLIDERS -> { line(pt(.12f,.25f),pt(.88f,.25f)); line(pt(.12f,.5f),pt(.88f,.5f)); line(pt(.12f,.75f),pt(.88f,.75f)); filledCircle(.35f,.25f,.09f); filledCircle(.65f,.5f,.09f); filledCircle(.45f,.75f,.09f) }
            IconKind.PREV, IconKind.BACK, IconKind.FRAME_BACK -> { line(pt(.34f,.18f),pt(.34f,.82f)); drawPath(poly(false,pt(.68f,.2f),pt(.32f,.5f),pt(.68f,.8f)),tint,style=st) }
            IconKind.NEXT, IconKind.FRAME_FORWARD -> { line(pt(.66f,.18f),pt(.66f,.82f)); drawPath(poly(false,pt(.32f,.2f),pt(.68f,.5f),pt(.32f,.8f)),tint,style=st) }
            IconKind.SKIP_START -> { line(pt(.18f,.16f),pt(.18f,.84f)); drawPath(poly(true,pt(.76f,.2f),pt(.42f,.5f),pt(.76f,.8f)),tint); drawPath(poly(true,pt(.48f,.2f),pt(.14f,.5f),pt(.48f,.8f)),tint) }
            IconKind.SKIP_END -> { line(pt(.82f,.16f),pt(.82f,.84f)); drawPath(poly(true,pt(.24f,.2f),pt(.58f,.5f),pt(.24f,.8f)),tint); drawPath(poly(true,pt(.52f,.2f),pt(.86f,.5f),pt(.52f,.8f)),tint) }
            IconKind.CHEVRON_DOWN -> drawPath(poly(false,pt(.25f,.38f),pt(.5f,.64f),pt(.75f,.38f)),tint,style=st)
            IconKind.CHEVRON_UP -> drawPath(poly(false,pt(.25f,.62f),pt(.5f,.36f),pt(.75f,.62f)),tint,style=st)
            IconKind.MENU -> { line(pt(.18f,.28f),pt(.82f,.28f)); line(pt(.18f,.5f),pt(.82f,.5f)); line(pt(.18f,.72f),pt(.82f,.72f)) }
            IconKind.PLUS, IconKind.ZOOM_IN -> { line(pt(.5f,.2f),pt(.5f,.8f)); line(pt(.2f,.5f),pt(.8f,.5f)); if(kind==IconKind.ZOOM_IN){ outlinedCircle(.42f,.42f,.27f); line(pt(.62f,.62f),pt(.88f,.88f)) } }
            IconKind.IMAGE -> { rect(.12f,.16f,.76f,.68f,.08f); filledCircle(.34f,.36f,.07f); drawPath(poly(false,pt(.16f,.78f),pt(.42f,.52f),pt(.6f,.68f),pt(.72f,.56f),pt(.86f,.72f)),tint,style=st) }
            IconKind.MUSIC, IconKind.MIC -> {
                if(kind==IconKind.MUSIC){ filledCircle(.32f,.76f,.12f); line(pt(.44f,.76f),pt(.44f,.2f)); line(pt(.44f,.2f),pt(.78f,.3f)) }
                else { rect(.38f,.12f,.24f,.5f,.12f); drawArc(tint,0f,180f,true,pt(.22f,.28f),Size(w*.56f,h*.56f),style=st); line(pt(.5f,.84f),pt(.5f,.96f)); line(pt(.32f,.96f),pt(.68f,.96f)) }
            }
            IconKind.VIDEO -> { rect(.1f,.18f,.8f,.64f,.08f); drawPath(poly(true,pt(.42f,.36f),pt(.62f,.5f),pt(.42f,.64f)),tint) }
            IconKind.NULL -> {
                // Null layer: four corner brackets surrounding a plus sign.
                val corners = listOf(
                    pt(.28f,.12f) to pt(.12f,.12f), pt(.12f,.12f) to pt(.12f,.28f),
                    pt(.72f,.12f) to pt(.88f,.12f), pt(.88f,.12f) to pt(.88f,.28f),
                    pt(.12f,.72f) to pt(.12f,.88f), pt(.12f,.88f) to pt(.28f,.88f),
                    pt(.88f,.72f) to pt(.88f,.88f), pt(.72f,.88f) to pt(.88f,.88f)
                )
                corners.forEach { (a,b) -> line(a,b) }
                line(pt(.5f,.34f),pt(.5f,.66f))
                line(pt(.34f,.5f),pt(.66f,.5f))
            }
            IconKind.ADJ -> {
                // Adjustment layer: split circular disc with four crosshair ticks.
                drawArc(tint, -90f, 180f, true, pt(.18f,.18f), Size(w*.64f,h*.64f))
                outlinedCircle(.5f,.5f,.34f)
                line(pt(.5f,.02f),pt(.5f,.18f))
                line(pt(.5f,.82f),pt(.5f,.98f))
                line(pt(.02f,.5f),pt(.18f,.5f))
                line(pt(.82f,.5f),pt(.98f,.5f))
            }
            IconKind.TEXT -> {
                // Text layer: three short leading lines and a prominent serif-free T.
                line(pt(.12f,.3f),pt(.25f,.3f))
                line(pt(.12f,.5f),pt(.25f,.5f))
                line(pt(.12f,.7f),pt(.25f,.7f))
                line(pt(.34f,.18f),pt(.88f,.18f))
                line(pt(.61f,.18f),pt(.61f,.82f))
                line(pt(.43f,.82f),pt(.79f,.82f))
            }
            IconKind.EDIT -> { line(pt(.2f,.82f),pt(.28f,.56f)); line(pt(.28f,.56f),pt(.66f,.18f)); line(pt(.66f,.18f),pt(.82f,.34f)); line(pt(.82f,.34f),pt(.44f,.72f)); line(pt(.44f,.72f),pt(.2f,.82f)) }
            IconKind.ALIGN_L -> { line(pt(.18f,.24f),pt(.82f,.24f)); line(pt(.18f,.42f),pt(.6f,.42f)); line(pt(.18f,.6f),pt(.82f,.6f)); line(pt(.18f,.78f),pt(.55f,.78f)) }
            IconKind.ALIGN_C -> { line(pt(.18f,.24f),pt(.82f,.24f)); line(pt(.28f,.42f),pt(.72f,.42f)); line(pt(.18f,.6f),pt(.82f,.6f)); line(pt(.3f,.78f),pt(.7f,.78f)) }
            IconKind.ALIGN_R -> { line(pt(.18f,.24f),pt(.82f,.24f)); line(pt(.4f,.42f),pt(.82f,.42f)); line(pt(.18f,.6f),pt(.82f,.6f)); line(pt(.45f,.78f),pt(.82f,.78f)) }
            IconKind.SOLID -> {
                // Solid layer: seven clean, evenly spaced diagonal hatch strokes.
                // Each segment is independently bounded to the square so strokes
                // never overlap or merge into a filled wedge at small UI sizes.
                val hatch = arrayOf(
                    pt(.18f,.22f) to pt(.28f,.12f),
                    pt(.14f,.48f) to pt(.50f,.12f),
                    pt(.14f,.72f) to pt(.74f,.12f),
                    pt(.14f,.88f) to pt(.88f,.14f),
                    pt(.36f,.88f) to pt(.88f,.36f),
                    pt(.58f,.88f) to pt(.88f,.58f),
                    pt(.78f,.88f) to pt(.88f,.78f)
                )
                hatch.forEach { (start, end) ->
                    drawLine(tint, start, end, strokeWidth = sw * 1.12f, cap = StrokeCap.Round)
                }
            }
            IconKind.CAMERA -> { rect(.08f,.28f,.56f,.44f,.06f); drawPath(poly(true,pt(.66f,.5f),pt(.92f,.3f),pt(.92f,.7f)),tint,style=st) }
            IconKind.VECTOR -> {
                // Vector layer: diagonal pencil with a pointed nib.
                drawPath(poly(true,pt(.16f,.82f),pt(.28f,.56f),pt(.68f,.12f),pt(.9f,.34f),pt(.5f,.78f)),tint,style=st)
                line(pt(.28f,.56f),pt(.5f,.78f))
                line(pt(.16f,.82f),pt(.5f,.78f))
                line(pt(.68f,.12f),pt(.9f,.34f))
            }
            IconKind.LOCK, IconKind.UNLOCK -> {
                rect(.2f,.43f,.6f,.46f,.08f)
                val shackle=Path().apply { moveTo(w*.32f,h*.44f); lineTo(w*.32f,h*.32f); cubicTo(w*.32f,h*.08f,w*.68f,h*.08f,w*.68f,h*.32f); if(kind==IconKind.LOCK) lineTo(w*.68f,h*.44f) else lineTo(w*.58f,h*.44f) }
                drawPath(shackle,tint,style=st)
            }
            IconKind.SETTINGS -> { outlinedCircle(.5f,.5f,.32f); outlinedCircle(.5f,.5f,.11f); for(i in 0 until 8){ val a=i*Math.PI/4; line(pt(.5f+.34f*cos(a).toFloat(),.5f+.34f*sin(a).toFloat()),pt(.5f+.44f*cos(a).toFloat(),.5f+.44f*sin(a).toFloat())) } }
            IconKind.EXPORT -> {
                rect(.08f,.28f,.56f,.58f,.06f)
                line(pt(.38f,.62f),pt(.84f,.16f))
                line(pt(.58f,.16f),pt(.84f,.16f))
                line(pt(.84f,.16f),pt(.84f,.42f))
            }
            IconKind.UPLOAD -> { line(pt(.5f,.68f),pt(.5f,.14f)); drawPath(poly(false,pt(.28f,.36f),pt(.5f,.14f),pt(.72f,.36f)),tint,style=st); line(pt(.18f,.72f),pt(.18f,.88f)); line(pt(.18f,.88f),pt(.82f,.88f)); line(pt(.82f,.88f),pt(.82f,.72f)) }
            IconKind.CLIPS -> {
                drawPath(poly(false,pt(.52f,.38f),pt(.1f,.38f),pt(.1f,.86f),pt(.86f,.86f),pt(.86f,.58f)),tint,style=st)
                drawPath(poly(true,pt(.1f,.38f),pt(.08f,.22f),pt(.52f,.12f),pt(.55f,.28f)),tint,style=st)
                line(pt(.22f,.19f),pt(.32f,.33f))
                line(pt(.38f,.15f),pt(.47f,.3f))
                drawPath(poly(true,pt(.36f,.5f),pt(.56f,.62f),pt(.36f,.74f)),tint)
                drawPath(poly(true,pt(.78f,.08f),pt(.83f,.25f),pt(.98f,.3f),pt(.83f,.35f),pt(.78f,.52f),pt(.73f,.35f),pt(.58f,.3f),pt(.73f,.25f)),tint)
            }
            IconKind.IMPORT, IconKind.DOWNLOAD -> { line(pt(.5f,.14f),pt(.5f,.68f)); drawPath(poly(false,pt(.28f,.46f),pt(.5f,.68f),pt(.72f,.46f)),tint,style=st); line(pt(.18f,.72f),pt(.18f,.88f)); line(pt(.18f,.88f),pt(.82f,.88f)); line(pt(.82f,.88f),pt(.82f,.72f)) }
            IconKind.DELETE -> { rect(.24f,.28f,.52f,.62f,.04f); line(pt(.16f,.22f),pt(.84f,.22f)); line(pt(.38f,.12f),pt(.62f,.12f)); line(pt(.42f,.4f),pt(.42f,.78f)); line(pt(.58f,.4f),pt(.58f,.78f)) }
            IconKind.CUT -> { outlinedCircle(.28f,.25f,.13f); outlinedCircle(.28f,.75f,.13f); line(pt(.38f,.32f),pt(.84f,.82f)); line(pt(.38f,.68f),pt(.84f,.18f)) }
            IconKind.SPLIT -> {
                rect(.08f,.3f,.34f,.4f,.04f)
                rect(.58f,.3f,.34f,.4f,.04f)
                line(pt(.5f,.08f),pt(.5f,.92f))
                drawPath(poly(true,pt(.39f,.16f),pt(.5f,.28f),pt(.61f,.16f)),tint)
            }
            IconKind.CROP -> { line(pt(.22f,.08f),pt(.22f,.78f)); line(pt(.22f,.78f),pt(.92f,.78f)); line(pt(.08f,.22f),pt(.78f,.22f)); line(pt(.78f,.22f),pt(.78f,.92f)) }
            IconKind.ROTATE -> { drawArc(tint,-35f,285f,true,pt(.12f,.12f),Size(w*.76f,h*.76f),style=st); drawPath(poly(true,pt(.72f,.08f),pt(.9f,.28f),pt(.66f,.3f)),tint) }
            IconKind.FLIP -> { line(pt(.5f,.12f),pt(.5f,.88f)); drawPath(poly(true,pt(.12f,.3f),pt(.42f,.5f),pt(.12f,.7f)),tint,style=st); drawPath(poly(true,pt(.88f,.3f),pt(.58f,.5f),pt(.88f,.7f)),tint,style=st) }
            IconKind.PASTE -> { rect(.18f,.2f,.64f,.72f); rect(.36f,.08f,.28f,.2f); line(pt(.32f,.5f),pt(.68f,.5f)); line(pt(.32f,.68f),pt(.6f,.68f)) }
            IconKind.COPY -> { rect(.3f,.12f,.56f,.62f); rect(.14f,.28f,.56f,.62f) }
            IconKind.DUPLICATE -> {
                rect(.34f,.1f,.52f,.58f)
                rect(.14f,.3f,.52f,.58f)
                line(pt(.4f,.58f),pt(.4f,.82f))
                line(pt(.28f,.7f),pt(.52f,.7f))
            }
            IconKind.TRIM_START -> {
                rect(.3f,.3f,.62f,.4f)
                line(pt(.3f,.12f),pt(.3f,.88f))
                line(pt(.08f,.5f),pt(.24f,.5f))
                drawPath(poly(false,pt(.17f,.4f),pt(.27f,.5f),pt(.17f,.6f)),tint,style=st)
            }
            IconKind.TRIM_END -> {
                rect(.08f,.3f,.62f,.4f)
                line(pt(.7f,.12f),pt(.7f,.88f))
                line(pt(.76f,.5f),pt(.92f,.5f))
                drawPath(poly(false,pt(.83f,.4f),pt(.73f,.5f),pt(.83f,.6f)),tint,style=st)
            }
            IconKind.BRING_TO_PLAYHEAD, IconKind.BRING_TO_PLAYHEAD_LEFT -> {
                val direction = if (kind == IconKind.BRING_TO_PLAYHEAD_LEFT) -1f else 1f
                scale(direction, 1f, pivot = Offset(w / 2f, h / 2f)) {
                    // A short layer segment slides until its leading edge meets the playhead.
                    rect(.12f,.32f,.38f,.36f,.04f)
                    line(pt(.72f,.1f),pt(.72f,.9f))
                    line(pt(.52f,.5f),pt(.68f,.5f))
                    drawPath(poly(false,pt(.61f,.35f),pt(.72f,.5f),pt(.61f,.65f)),tint,style=st)
                }
            }
            IconKind.EXTEND_TO_PLAYHEAD, IconKind.EXTEND_TO_PLAYHEAD_LEFT -> {
                val direction = if (kind == IconKind.EXTEND_TO_PLAYHEAD_LEFT) -1f else 1f
                scale(direction, 1f, pivot = Offset(w / 2f, h / 2f)) {
                    // The layer edge grows outward to the playhead.
                    line(pt(.16f,.1f),pt(.16f,.9f))
                    rect(.2f,.34f,.3f,.32f,.04f)
                    line(pt(.52f,.5f),pt(.76f,.5f))
                    line(pt(.76f,.18f),pt(.76f,.82f))
                    drawPath(poly(false,pt(.66f,.35f),pt(.77f,.5f),pt(.66f,.65f)),tint,style=st)
                }
            }
            IconKind.MORE_V -> { filledCircle(.5f,.2f,.07f); filledCircle(.5f,.5f,.07f); filledCircle(.5f,.8f,.07f) }
            IconKind.MORE -> { filledCircle(.2f,.5f,.07f); filledCircle(.5f,.5f,.07f); filledCircle(.8f,.5f,.07f) }
            IconKind.ZOOM_OUT -> { outlinedCircle(.42f,.42f,.27f); line(pt(.62f,.62f),pt(.88f,.88f)); line(pt(.29f,.42f),pt(.55f,.42f)) }
            IconKind.FILTER -> { drawPath(poly(true,pt(.12f,.18f),pt(.88f,.18f),pt(.58f,.52f),pt(.58f,.84f),pt(.42f,.92f),pt(.42f,.52f)),tint,style=st) }
            IconKind.MASK -> { val p=Path().apply{moveTo(w*.12f,h*.5f); cubicTo(w*.28f,h*.12f,w*.72f,h*.12f,w*.88f,h*.5f); cubicTo(w*.72f,h*.88f,w*.28f,h*.88f,w*.12f,h*.5f)}; drawPath(p,tint,style=st); line(pt(.5f,.18f),pt(.5f,.82f)) }
            IconKind.BLEND -> { outlinedCircle(.4f,.5f,.28f); outlinedCircle(.6f,.5f,.28f) }
            IconKind.WAVEFORM -> { val xs=floatArrayOf(.16f,.28f,.4f,.52f,.64f,.76f,.88f); val hs=floatArrayOf(.22f,.46f,.3f,.72f,.5f,.36f,.62f); for(i in xs.indices) line(pt(xs[i],.5f-hs[i]/2f),pt(xs[i],.5f+hs[i]/2f)) }
            IconKind.SEARCH -> { outlinedCircle(.42f,.42f,.27f); line(pt(.62f,.62f),pt(.88f,.88f)) }
            IconKind.CLOSE -> { line(pt(.22f,.22f),pt(.78f,.78f)); line(pt(.78f,.22f),pt(.22f,.78f)) }
            IconKind.CHECK -> drawPath(poly(false,pt(.16f,.52f),pt(.4f,.76f),pt(.86f,.24f)),tint,style=st)
            IconKind.SHARE -> { filledCircle(.22f,.5f,.1f); filledCircle(.78f,.22f,.1f); filledCircle(.78f,.78f,.1f); line(pt(.31f,.45f),pt(.68f,.27f)); line(pt(.31f,.55f),pt(.68f,.73f)) }
            IconKind.FOLDER -> { val p=Path().apply{moveTo(w*.1f,h*.28f); lineTo(w*.42f,h*.28f); lineTo(w*.52f,h*.4f); lineTo(w*.9f,h*.4f); lineTo(w*.86f,h*.84f); lineTo(w*.14f,h*.84f); close()}; drawPath(p,tint,style=st) }
            IconKind.HOME -> { drawPath(poly(false,pt(.1f,.46f),pt(.5f,.12f),pt(.9f,.46f)),tint,style=st); rect(.22f,.44f,.56f,.44f); line(pt(.44f,.88f),pt(.44f,.62f)); line(pt(.56f,.88f),pt(.56f,.62f)) }
            IconKind.MUTE -> { drawPath(poly(true,pt(.12f,.4f),pt(.32f,.4f),pt(.56f,.2f),pt(.56f,.8f),pt(.32f,.6f),pt(.12f,.6f)),tint,style=st); line(pt(.68f,.34f),pt(.9f,.66f)); line(pt(.9f,.34f),pt(.68f,.66f)) }
            IconKind.VOLUME -> { drawPath(poly(true,pt(.12f,.4f),pt(.32f,.4f),pt(.56f,.2f),pt(.56f,.8f),pt(.32f,.6f),pt(.12f,.6f)),tint,style=st); drawArc(tint,-55f,110f,false,pt(.42f,.25f),Size(w*.48f,h*.5f),style=st) }
            IconKind.GRID -> { for(x in 0..2) for(y in 0..2) rect(.14f+x*.25f,.14f+y*.25f,.16f,.16f,.02f) }
            IconKind.ALIGN -> { line(pt(.2f,.2f),pt(.8f,.2f)); line(pt(.2f,.5f),pt(.65f,.5f)); line(pt(.2f,.8f),pt(.72f,.8f)); line(pt(.2f,.1f),pt(.2f,.9f)) }
            IconKind.FIT, IconKind.FULLSCREEN -> { line(pt(.12f,.34f),pt(.12f,.12f)); line(pt(.12f,.12f),pt(.34f,.12f)); line(pt(.66f,.12f),pt(.88f,.12f)); line(pt(.88f,.12f),pt(.88f,.34f)); line(pt(.12f,.66f),pt(.12f,.88f)); line(pt(.12f,.88f),pt(.34f,.88f)); line(pt(.66f,.88f),pt(.88f,.88f)); line(pt(.88f,.88f),pt(.88f,.66f)) }
            IconKind.INFO -> { outlinedCircle(.5f,.5f,.38f); filledCircle(.5f,.32f,.045f); line(pt(.5f,.46f),pt(.5f,.72f)) }
            IconKind.MOTION -> {
                val wave = Path().apply {
                    moveTo(w * .08f, h * .58f)
                    cubicTo(w * .25f, h * .08f, w * .42f, h * .92f, w * .58f, h * .5f)
                    cubicTo(w * .7f, h * .18f, w * .78f, h * .28f, w * .9f, h * .22f)
                }
                drawPath(wave, tint, style = st)
                line(pt(.78f,.12f), pt(.9f,.22f))
                line(pt(.78f,.32f), pt(.9f,.22f))
            }
            IconKind.GRAPH -> {
                line(pt(.12f,.12f), pt(.12f,.88f))
                line(pt(.12f,.88f), pt(.9f,.88f))
                val curve = Path().apply {
                    moveTo(w * .18f, h * .76f)
                    cubicTo(w * .34f, h * .76f, w * .34f, h * .2f, w * .52f, h * .2f)
                    cubicTo(w * .7f, h * .2f, w * .68f, h * .7f, w * .86f, h * .7f)
                }
                drawPath(curve, tint, style = st)
                filledCircle(.18f,.76f,.055f)
                filledCircle(.52f,.2f,.055f)
                filledCircle(.86f,.7f,.055f)
            }
        }
    }
}
