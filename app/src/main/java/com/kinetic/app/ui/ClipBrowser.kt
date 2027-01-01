package com.kinetic.app.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kinetic.app.data.ClipDownloader
import com.kinetic.app.data.ClipPrefs
import kotlinx.coroutines.delay

internal data class ClipSite(val name: String, val url: String, val note: String)

internal val clipSites = listOf(
    ClipSite("animeclips.online", "https://animeclips.online/clips/", "Pre-cut 1080p anime scenes, original frame rate, no logos"),
    ClipSite("Tsukyio", "https://tsukyio.com/", "Raw clips, precuts, flow clips, vocals and SFX"),
    ClipSite("Suits Scenepacks", "https://suitstmscenepacks.com/", "4K and 1080p anime, movie and series scene packs"),
    ClipSite("EditPacks", "https://editpacks.org/", "Anime, movie and show scene packs with previews"),
    ClipSite("L4PACKS", "https://l4packs.com/movies", "Movie, series and anime scene packs up to 4K")
)

internal val soundSites = listOf(
    ClipSite("Tsukyio", "https://tsukyio.com/", "Anime SFX and vocals for editors, ad-free"),
    ClipSite("L4PACKS", "https://l4packs.com/", "Over 1,000 edit SFX plus a few voice lines"),
    ClipSite("Uppbeat", "https://uppbeat.io/sfx/category/anime", "Anime combat, voices and whooshes, credit required on free plan"),
    ClipSite("ZapSplat", "https://www.zapsplat.com/sound-effect-category/anime/", "Normal and anime SFX, free account needed")
)

private const val CLIP_SCRIPT = """
(function(){
if(window.__kineticHook)return;
window.__kineticHook=1;
var blobs={},names={};
var create=URL.createObjectURL;
URL.createObjectURL=function(o){var u=create.call(URL,o);if(o instanceof Blob)blobs[u]=o;return u;};
document.addEventListener('click',function(e){var a=e.target&&e.target.closest&&e.target.closest('a[download]');if(a)names[a.href]=a.download;},true);
var click=HTMLAnchorElement.prototype.click;
HTMLAnchorElement.prototype.click=function(){if(this.download)names[this.href]=this.download;return click.call(this);};
window.__kineticName=function(u){return names[u]||'';};
window.__kineticSend=function(u,fallback){
var source=blobs[u]?Promise.resolve(blobs[u]):fetch(u).then(function(r){return r.blob();});
source.then(function(blob){
var id=kineticClips.begin(names[u]||fallback,blob.type||'');
var size=1048576,at=0;
function next(){
if(at>=blob.size){delete blobs[u];kineticClips.end(id);return;}
var reader=new FileReader();
reader.onload=function(){at+=size;kineticClips.chunk(id,reader.result.split(',')[1]||'',Math.min(1,at/blob.size));setTimeout(next,0);};
reader.onerror=function(){kineticClips.fail(id);};
reader.readAsDataURL(blob.slice(at,at+size));
}
next();
}).catch(function(){kineticClips.fail(kineticClips.begin(fallback,''));});
};
})();
"""

private class ClipBridge(private val downloader: ClipDownloader, private val view: WebView) {
    @JavascriptInterface
    fun begin(name: String, mime: String): String {
        var id = ""
        val latch = java.util.concurrent.CountDownLatch(1)
        view.post { id = downloader.beginBlob(name, mime); latch.countDown() }
        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        return id
    }
    @JavascriptInterface
    fun chunk(id: String, data: String, progress: Float) = downloader.appendBlob(id, data, progress)
    @JavascriptInterface
    fun end(id: String) { view.post { downloader.endBlob(id) } }
    @JavascriptInterface
    fun fail(id: String) { view.post { downloader.abortBlob(id) } }
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
internal fun ClipBrowser(
    downloader: ClipDownloader,
    onDismiss: () -> Unit,
    title: String = "Anime & movie clips",
    sites: List<ClipSite> = clipSites,
    initial: ClipSite? = null,
    onAutoClose: () -> Unit = onDismiss
) {
    val context = LocalContext.current
    var site by remember { mutableStateOf(initial) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(false) }
    val startCount = remember { downloader.completed }
    val busy = downloader.jobs.any { it.active }
    LaunchedEffect(Unit) { ClipPrefs.load(context) }
    LaunchedEffect(downloader.completed, busy) {
        if (ClipPrefs.autoClose && downloader.completed > startCount && !busy && downloader.jobs.none { it.failed }) {
            delay(1200)
            onAutoClose()
        }
    }
    DisposableEffect(Unit) { onDispose { downloader.abortAllBlobs() } }
    fun back() {
        val view = web
        if (site != null && view != null && view.canGoBack()) view.goBack()
        else if (site != null && initial == null) { downloader.abortAllBlobs(); site = null; web = null; loading = false }
        else onDismiss()
    }
    Dialog(onDismissRequest = { back() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler { back() }
        Column(Modifier.fillMaxSize().background(KColors.Bg)) {
            Row(
                Modifier.fillMaxWidth().background(KColors.Surface).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ClipButton(IconKind.CLOSE, onDismiss)
                if (site != null && initial == null) ClipButton(IconKind.PREV) { back() }
                Text(site?.name ?: title, color = KColors.Text, fontSize = 15.sp, maxLines = 1, modifier = Modifier.weight(1f))
                if (site != null && initial == null) ClipButton(IconKind.LIBRARY) { downloader.abortAllBlobs(); site = null; web = null; loading = false }
            }
            Row(
                Modifier.fillMaxWidth().background(KColors.Surface).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                ClipSwitch("Add all from zip", ClipPrefs.addZips) { ClipPrefs.updateZips(context, it) }
                ClipSwitch("Auto close", ClipPrefs.autoClose) { ClipPrefs.update(context, it) }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = KColors.Accent, trackColor = KColors.Surface2)
            Box(Modifier.fillMaxWidth().weight(1f)) {
                val current = site
                if (current == null) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(sites) { entry ->
                            SiteRow(entry, if (sites === soundSites) IconKind.WAVEFORM else IconKind.CLIPS) { site = entry }
                        }
                    }
                } else {
                    key(current.url) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { viewContext ->
                                WebView(viewContext).apply {
                                    layoutParams = android.view.ViewGroup.LayoutParams(
                                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                        android.view.ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    setBackgroundColor(android.graphics.Color.BLACK)
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.useWideViewPort = true
                                    settings.loadWithOverviewMode = true
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.mediaPlaybackRequiresUserGesture = false
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                    isLongClickable = false
                                    isHapticFeedbackEnabled = false
                                    setOnLongClickListener { true }
                                    addJavascriptInterface(ClipBridge(downloader, this), "kineticClips")
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                            request.url.scheme != "https"
                                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                            loading = true
                                            view.evaluateJavascript(CLIP_SCRIPT, null)
                                        }
                                        override fun onPageFinished(view: WebView, url: String?) {
                                            loading = false
                                            view.evaluateJavascript(CLIP_SCRIPT, null)
                                        }
                                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                            site = null
                                            web = null
                                            loading = false
                                            return true
                                        }
                                    }
                                    setDownloadListener { url, userAgent, disposition, mime, _ ->
                                        val guessed = URLUtil.guessFileName(url, disposition, mime)
                                        if (url.startsWith("blob:")) {
                                            val quoted = org.json.JSONObject.quote(url)
                                            val fallback = org.json.JSONObject.quote(guessed)
                                            evaluateJavascript(CLIP_SCRIPT + "window.__kineticSend($quoted,$fallback);", null)
                                        } else {
                                            val page = this.url
                                            val quoted = org.json.JSONObject.quote(url)
                                            evaluateJavascript("window.__kineticName?window.__kineticName($quoted):''") { result ->
                                                val named = runCatching { org.json.JSONArray("[$result]").getString(0) }.getOrDefault("")
                                                downloader.fetch(url, named.ifBlank { guessed }, mime.orEmpty(), userAgent, page)
                                            }
                                        }
                                    }
                                    loadUrl(current.url)
                                    web = this
                                }
                            },
                            onRelease = { it.stopLoading(); it.destroy() }
                        )
                    }
                }
            }
            if (downloader.jobs.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().background(KColors.Surface).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Downloads", color = KColors.Text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text("Clear", color = KColors.Accent, fontSize = 12.sp,
                            modifier = Modifier.clickable { downloader.clearFinished() }.padding(6.dp))
                    }
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 96.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(downloader.jobs, key = { it.id }) { job ->
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(KColors.Surface2).padding(8.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(job.name, color = KColors.Text, fontSize = 11.sp, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text(job.status, color = if (job.failed) KColors.Danger else KColors.Muted, fontSize = 11.sp, maxLines = 1)
                                }
                                if (job.active) {
                                    val amount = job.progress
                                    val bar = Modifier.fillMaxWidth().padding(top = 5.dp).height(2.dp)
                                    if (amount < 0f) LinearProgressIndicator(bar, color = KColors.Accent, trackColor = KColors.Bg)
                                    else LinearProgressIndicator(progress = { amount }, modifier = bar, color = KColors.Accent, trackColor = KColors.Bg)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipSwitch(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Text(label, color = KColors.Muted, fontSize = 11.sp)
    Switch(
        checked = on,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(checkedTrackColor = KColors.Accent, checkedThumbColor = Color.White)
    )
}

@Composable
private fun ClipButton(icon: IconKind, onClick: () -> Unit) {
    Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(KColors.Surface2)
        .border(1.dp, KColors.Line, RoundedCornerShape(10.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        KIcon(icon, KColors.Text, Modifier.size(20.dp))
    }
}

@Composable
internal fun SiteRow(entry: ClipSite, icon: IconKind, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(KColors.Surface2)
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Color.White), contentAlignment = Alignment.Center) {
            KIcon(icon, Color.Black, Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(entry.name, color = KColors.Text, fontSize = 14.sp)
            Text(entry.note, color = KColors.Dim, fontSize = 11.sp)
        }
        KIcon(IconKind.NEXT, KColors.Muted, Modifier.size(18.dp))
    }
}
