package com.kinetic.app.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.appupdate
import com.kinetic.app.data.apprelease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.kinetic.app.BuildConfig
import com.kinetic.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Home banner: slide 1 is a looping intro, slide 2 lists this build's changes. */
@Composable
fun HomeHero(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val changes = remember {
        runCatching {
            context.assets.open("whats-new.txt").bufferedReader().use { it.readLines() }
        }.getOrDefault(emptyList()).map { it.trim() }.filter { it.isNotEmpty() }
    }
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    var showAll by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<apprelease?>(null) }
    var status by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val found = withContext(Dispatchers.IO) { runCatching { appupdate.latest() }.getOrNull() }
        if (found != null && found.versioncode > BuildConfig.VERSION_CODE) {
            update = found
            pager.animateScrollToPage(1)
        }
    }

    fun install(release: apprelease) {
        if (downloading) return
        downloading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { appupdate.download(context.applicationContext, release) { status = "Downloading ${(it * 100).toInt()}%" } }
            }
            downloading = false
            status = result.fold({ file -> runCatching { appupdate.install(context.applicationContext, file) }.fold({ "" }, { it.message.orEmpty() }) }, { it.message.orEmpty() })
        }
    }

    LaunchedEffect(pager.settledPage, dragged, showAll) {
        if (!dragged && !showAll) {
            delay(6000)
            pager.animateScrollToPage((pager.settledPage + 1) % 2)
        }
    }

    Box(modifier.clip(RoundedCornerShape(21.dp)).background(KColors.Surface)) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
            if (page == 0) IntroSlide { scope.launch { pager.animateScrollToPage(1) } }
            else WhatsNewSlide(
                update?.notes?.lines()?.filter { it.isNotBlank() } ?: changes,
                update?.let { "Update ${it.versionname} available" } ?: "What's new",
                update?.let { "Tap to update" } ?: "Version ${BuildConfig.VERSION_NAME}"
            ) { showAll = true }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            repeat(2) {
                Box(
                    Modifier.size(width = if (pager.currentPage == it) 16.dp else 6.dp, height = 6.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = if (pager.currentPage == it) 1f else .4f))
                )
            }
        }
    }

    val release = update
    if (showAll) AlertDialog(
        onDismissRequest = { showAll = false },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("What's new in ${release?.versionname ?: BuildConfig.VERSION_NAME}", color = Color.White, modifier = Modifier.weight(1f, fill = false))
                betabadge(Modifier.padding(start = 8.dp))
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                (release?.notes?.lines()?.filter { it.isNotBlank() } ?: changes)
                    .forEach { Text("•  $it", color = Color(0xFFCBD0D8), modifier = Modifier.padding(bottom = 8.dp)) }
                if (status.isNotBlank()) Text(status, color = Color.White)
            }
        },
        confirmButton = {
            if (release != null) TextButton(enabled = !downloading, onClick = { install(release) }) { Text("Update now") }
        },
        dismissButton = { TextButton(onClick = { showAll = false }) { Text("Close") } },
        containerColor = Color(0xFF111827)
    )
}

@Composable
private fun IntroSlide(onWhatsNew: () -> Unit) {
    val t by rememberInfiniteTransition(label = "hero").animateFloat(
        0f, 1f, infiniteRepeatable(tween(8000, easing = LinearEasing)), label = "t"
    )
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.linearGradient(listOf(Color(0xFF06142E), Color(0xFF0A3D91))))
            val a = t * 2f * PI.toFloat()
            fun glow(color: Color, x: Float, y: Float, r: Float) =
                drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), Offset(x, y), r), r, Offset(x, y))
            glow(Color(0xCC347FF0), size.width * (.3f + .2f * cos(a)), size.height * (.4f + .3f * sin(a)), size.height)
            glow(Color(0x9900C2FF), size.width * (.75f - .15f * sin(a)), size.height * (.6f + .3f * cos(a)), size.height * .9f)
            // Orbit streaks that echo the K in the wordmark.
            val oval = Size(size.width * .82f, size.height * .5f)
            val corner = Offset((size.width - oval.width) / 2f, (size.height - oval.height) / 2f - 8.dp.toPx())
            rotate(-14f, Offset(size.width / 2f, size.height / 2f)) {
                for (i in 0..1) drawArc(
                    Color.White.copy(alpha = .35f), t * 360f + i * 180f, 70f, false,
                    corner, oval, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
        Image(
            painterResource(R.drawable.kinetic_wordmark), "Kinetic",
            Modifier.align(Alignment.Center).offset(y = (-8).dp).width(190.dp).height(52.dp)
        )
        betabadge(Modifier.align(Alignment.TopEnd).padding(12.dp))
        Text(
            "What's new  ›", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.BottomStart).padding(12.dp).clip(CircleShape)
                .background(Color.Black.copy(alpha = .35f)).clickable(onClick = onWhatsNew)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun WhatsNewSlide(changes: List<String>, title: String, subtitle: String, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF151A24), Color(0xFF10294F))))
            .clickable(onClick = onOpen).padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            betabadge(Modifier.padding(start = 8.dp))
        }
        Text(subtitle, color = Color(0xFF7FB0FF), fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        changes.take(3).forEach {
            Text("•  $it", color = Color(0xFFCBD0D8), fontSize = 13.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp))
        }
    }
}
