package com.kinetic.app.ui

import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.animation.core.animateFloatAsState
import android.util.Base64
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.kinetic.app.R
import java.security.SecureRandom
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun AuthScreen(
    loading: Boolean,
    error: String?,
    onSubmit: (register: Boolean, email: String, username: String, password: String) -> Unit,
    onGoogleToken: (String, String) -> Unit
) {
    var register by rememberSaveable { mutableStateOf(false) }
    var googleBusy by remember { mutableStateOf(false) }
    var googleError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    var reveal by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val fly = localfly.current
    val fade by animateFloatAsState(if (fly.leaving) 0f else 1f, tween(240), label = "fade")
    val ready = !loading && !googleBusy && email.isNotBlank() && password.isNotBlank() && (!register || username.isNotBlank())

    var played by rememberSaveable { mutableStateOf(false) }
    val intro = remember { Animatable(if (played) 1f else 0f) }
    val form = remember { Animatable(if (played) 1f else 0f) }
    LaunchedEffect(Unit) {
        delay(150)
        launch {
            form.animateTo(1f, tween(850, easing = FastOutSlowInEasing))
        }
        intro.animateTo(1f, tween(650, easing = CubicBezierEasing(0f, 1f, 0.47f, 1f)))
        played = true
    }

    fun submit() {
        if (!ready) return
        focus.clearFocus()
        onSubmit(register, email, username, password)
    }

    fun google() {
        if (googleBusy || loading || form.value < 1f) return
        if (com.kinetic.app.BuildConfig.GOOGLE_WEB_CLIENT_ID.isBlank()) {
            googleError = "Google sign-in is not configured for this build yet."
        } else {
            googleBusy = true
            googleError = null
            scope.launch {
                try {
                    val nonceBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
                    val nonce = Base64.encodeToString(nonceBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                    val option = GetSignInWithGoogleOption.Builder(com.kinetic.app.BuildConfig.GOOGLE_WEB_CLIENT_ID)
                        .setNonce(nonce)
                        .build()
                    val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
                    val response = CredentialManager.create(context).getCredential(context, request)
                    val credential = response.credential
                    if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                        val google = GoogleIdTokenCredential.createFrom(credential.data)
                        googleBusy = false
                        onGoogleToken(google.idToken, nonce)
                    } else {
                        googleError = "Google did not return a valid sign-in credential."
                        googleBusy = false
                    }
                } catch (e: GetCredentialException) {
                    googleError = e.message?.takeIf { it.isNotBlank() } ?: "Google sign-in was cancelled or unavailable."
                    googleBusy = false
                } catch (e: Exception) {
                    googleError = e.message?.takeIf { it.isNotBlank() } ?: "Google sign-in failed. Try again."
                    googleBusy = false
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(KColors.Bg).systemBarsPadding().imePadding()) {
        val travel = maxHeight
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SlashMark(
                Modifier.onGloballyPositioned { fly.start = it.boundsInRoot().center }
                    .fillMaxWidth().height(176.dp).graphicsLayer {
                        translationY = (travel.toPx() / 2f - 88.dp.toPx()) * (1f - intro.value)
                }
            ) { intro.value }
            Column(
                modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 24.dp)
                    .graphicsLayer { alpha = form.value * fade },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("kinetic", color = Color.White, fontSize = 40.sp, lineHeight = 46.sp,
                    fontWeight = FontWeight.Black, letterSpacing = (-1.8).sp)
                Spacer(Modifier.height(18.dp))
                Text(if (register) "Create your account" else "Sign in to your account",
                    color = KColors.Text, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text("While you're signed in, your projects sync to Kinetic Cloud.",
                    color = KColors.Dim, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(26.dp))
                AuthField(email, { email = it }, "Email", KeyboardType.Email, ImeAction.Next,
                    { focus.moveFocus(FocusDirection.Down) })
                if (register) {
                    Spacer(Modifier.height(14.dp))
                    AuthField(username, { username = it }, "Username", KeyboardType.Ascii, ImeAction.Next,
                        { focus.moveFocus(FocusDirection.Down) })
                }
                Spacer(Modifier.height(14.dp))
                AuthField(password, { password = it }, "Password", KeyboardType.Password, ImeAction.Done, { submit() },
                    hidden = !reveal) {
                    Text(if (reveal) "Hide" else "Show", color = Color.White, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { reveal = !reveal }
                            .padding(horizontal = 10.dp, vertical = 8.dp))
                }
                if (register) {
                    Text("At least 10 characters", color = KColors.Dim, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp))
                }
                val visibleError = error ?: googleError
                if (!visibleError.isNullOrBlank()) {
                    Text(visibleError, color = KColors.Danger, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(top = 14.dp)
                            .clip(RoundedCornerShape(12.dp)).background(KColors.Surface).padding(14.dp))
                }
                Spacer(Modifier.height(22.dp))
                SlashButton(if (register) "Create account" else "Sign in", ready, loading) { submit() }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f).height(1.dp).background(KColors.Surface2))
                    Text("or", color = KColors.Dim, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 14.dp))
                    Box(Modifier.weight(1f).height(1.dp).background(KColors.Surface2))
                }
                Row(
                    modifier = Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .clickable(enabled = !loading && !googleBusy) { google() },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (googleBusy) {
                        CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                    } else {
                        Image(painterResource(R.drawable.ic_google), null, Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("Continue with Google", color = Color(0xFF1F1F1F), style = MaterialTheme.typography.titleLarge)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !loading) { register = !register; googleError = null }
                        .padding(horizontal = 12.dp, vertical = 14.dp)
                ) {
                    Text(if (register) "Have an account? " else "No account yet? ",
                        color = KColors.Dim, style = MaterialTheme.typography.bodyMedium)
                    Text(if (register) "Sign in" else "Create one",
                        color = Color.White, style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun SlashMark(modifier: Modifier, progress: () -> Float) {
    Canvas(modifier) {
        val s = 104.dp.toPx() / 552f
        val ox = (size.width - 552f * s) / 2f - 256f * s
        val oy = (size.height - 434f * s) / 2f - 307f * s
        fun at(x: Float, y: Float) = Offset(ox + x * s, oy + y * s)
        fun shape(vararg v: Float) = Path().apply {
            val first = at(v[0], v[1])
            moveTo(first.x, first.y)
            for (i in 2 until v.size step 2) {
                val p = at(v[i], v[i + 1])
                lineTo(p.x, p.y)
            }
            close()
        }
        val away = (size.width / 2f + 60.dp.toPx()) * (1f - progress())
        translate(left = away) {
            drawPath(shape(290f, 307f, 417f, 307f, 417f, 456f, 616f, 307f, 793f, 307f, 291f, 671f), Color.White)
        }
        translate(left = -away) {
            drawPath(shape(256f, 740f, 614f, 486f, 808f, 671f, 618f, 671f, 542f, 601f, 357f, 740f), Color.White)
        }
    }
}

@Composable
private fun SlashButton(label: String, enabled: Boolean, loading: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val tint = if (enabled || loading) Color.White else KColors.Dim
    Box(
        modifier = Modifier.fillMaxWidth().height(56.dp).clip(shape).background(KColors.Surface)
            .border(1.5.dp, if (enabled || loading) Color.White else KColors.Surface2, shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.matchParentSize()) {
            val edge = size.width - 68.dp.toPx()
            val slant = size.height * 0.7f
            drawPath(Path().apply {
                moveTo(edge + slant, 0f)
                lineTo(size.width, 0f)
                lineTo(size.width, size.height)
                lineTo(edge, size.height)
                close()
            }, tint)
            val cx = size.width - 22.dp.toPx()
            val cy = size.height / 2f
            val w = 2.dp.toPx()
            drawLine(Color.Black, Offset(cx - 14.dp.toPx(), cy), Offset(cx, cy), w)
            drawLine(Color.Black, Offset(cx - 6.dp.toPx(), cy - 6.dp.toPx()), Offset(cx, cy), w)
            drawLine(Color.Black, Offset(cx - 6.dp.toPx(), cy + 6.dp.toPx()), Offset(cx, cy), w)
        }
        if (loading) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        else Text(label, color = tint, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun AuthField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboard: KeyboardType,
    action: ImeAction,
    onAction: () -> Unit,
    hidden: Boolean = false,
    trailing: @Composable () -> Unit = {}
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = if (focused) Color.White else KColors.Dim,
            style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 4.dp, bottom = 7.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = KColors.Text),
            cursorBrush = SolidColor(Color.White),
            visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = action, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onNext = { onAction() }, onDone = { onAction() }),
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            decorationBox = { field ->
                Row(
                    modifier = Modifier.fillMaxWidth().height(56.dp).clip(shape).background(KColors.Surface)
                        .border(1.5.dp, if (focused) Color.White else Color.Transparent, shape)
                        .padding(start = 18.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f)) { field() }
                    trailing()
                }
            }
        )
    }
}
