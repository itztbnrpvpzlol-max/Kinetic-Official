package com.kinetic.app.ui

import androidx.compose.material3.AlertDialog as MaterialAlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape

@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null, icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null, text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape, containerColor: Color = KColors.Surface
) = MaterialAlertDialog(
    onDismissRequest = onDismissRequest, confirmButton = confirmButton, modifier = modifier.entrance(),
    dismissButton = dismissButton, icon = icon, title = title, text = text, shape = shape,
    containerColor = containerColor
)
