package com.kinetic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.launch
import java.security.SecureRandom
import android.util.Base64

@Composable
fun AuthScreen(
    loading: Boolean,
    error: String?,
    onSubmit: (register: Boolean, email: String, username: String, password: String) -> Unit,
    onGoogleToken: (String, String) -> Unit
) {
    var register by remember { mutableStateOf(true) }
    var googleBusy by remember { mutableStateOf(false) }
    var googleError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Box(
        modifier = Modifier.fillMaxSize().background(KColors.Bg).padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center
        ) {
            Text("KINETIC", color = KColors.Accent, fontSize = 34.sp, letterSpacing = 3.sp,
                style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(12.dp))
            Text(if (register) "Create your account" else "Welcome back",
                color = KColors.Text, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(7.dp))
            Text(if (register) "Create a Kinetic account to get started." else "Sign in to continue to Kinetic.",
                color = KColors.Dim, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(28.dp))
            OutlinedButton(
                onClick = {
                    if (googleBusy || loading) return@OutlinedButton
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
                },
                enabled = !loading && !googleBusy,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = KColors.Text)
            ) {
                if (googleBusy) CircularProgressIndicator(color = KColors.Accent, strokeWidth = 2.dp)
                else Text("Continue with Google", color = KColors.Text)
            }
            Spacer(Modifier.height(18.dp))
            Text("OR", color = KColors.Muted, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(18.dp))
            AuthField(email, { email = it }, "Email address")
            if (register) {
                Spacer(Modifier.height(12.dp))
                AuthField(username, { username = it }, "Username")
            }
            Spacer(Modifier.height(12.dp))
            AuthField(password, { password = it }, "Password", PasswordVisualTransformation())
            Spacer(Modifier.height(8.dp))
            Text(if (register) "Use at least 10 characters." else "Enter your account password.",
                color = KColors.Dim, style = MaterialTheme.typography.bodySmall)
            val visibleError = error ?: googleError
            if (!visibleError.isNullOrBlank()) {
                Spacer(Modifier.height(14.dp))
                Text(visibleError, color = KColors.Danger, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = { onSubmit(register, email, username, password) },
                enabled = !loading && email.isNotBlank() && password.isNotBlank() && (!register || username.isNotBlank()),
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = KColors.Accent)
            ) {
                if (loading) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                else Text(if (register) "Create account" else "Sign in", color = Color.White)
            }
            Spacer(Modifier.height(16.dp))
            androidx.compose.foundation.text.ClickableText(
                text = androidx.compose.ui.text.AnnotatedString(
                    if (register) "Already have an account? Sign in" else "New to Kinetic? Create an account"
                ),
                onClick = { register = !register },
                style = MaterialTheme.typography.bodyMedium.copy(color = KColors.Muted)
            )
        }
    }
}

@Composable
private fun AuthField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visualTransformation: VisualTransformation = VisualTransformation.None
) {
    OutlinedTextField(
        value = value, onValueChange = onValueChange, label = { Text(label) },
        modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = visualTransformation,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = KColors.Text, unfocusedTextColor = KColors.Text,
            focusedBorderColor = KColors.Accent, unfocusedBorderColor = KColors.Line,
            focusedLabelColor = KColors.Accent, unfocusedLabelColor = KColors.Dim,
            cursorColor = KColors.Accent
        )
    )
}