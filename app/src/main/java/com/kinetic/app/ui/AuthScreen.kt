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
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AuthScreen(
    loading: Boolean,
    error: String?,
    onSubmit: (register: Boolean, email: String, username: String, password: String) -> Unit
) {
    var register by remember { mutableStateOf(true) }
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
            if (!error.isNullOrBlank()) {
                Spacer(Modifier.height(14.dp))
                Text(error, color = KColors.Danger, style = MaterialTheme.typography.bodySmall)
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