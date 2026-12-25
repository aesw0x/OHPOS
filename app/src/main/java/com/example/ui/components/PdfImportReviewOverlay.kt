package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.MenuItem
import com.example.ui.theme.AppTheme

@Composable
fun PdfImportReviewOverlay(
    isVisible: Boolean,
    parsedItems: List<MenuItem>,
    existingItems: List<MenuItem>,
    onDismissRequest: () -> Unit,
    onItemChange: (Int, MenuItem) -> Unit,
    onImportConfirmed: (List<ImportAction>) -> Unit
) {
    val host = LocalFullScreenOverlayHost.current
    val overlayKey = remember { Any() }
    val currentParsed by rememberUpdatedState(parsedItems)
    val currentExisting by rememberUpdatedState(existingItems)
    val currentDismiss by rememberUpdatedState(onDismissRequest)
    val currentItemChange by rememberUpdatedState(onItemChange)
    val currentImportConfirmed by rememberUpdatedState(onImportConfirmed)

    if (host != null) {
        DisposableEffect(isVisible, host) {
            if (isVisible) {
                host.setOverlay(overlayKey) {
                    PdfImportReviewHostedContent(
                        parsedItems = currentParsed,
                        existingItems = currentExisting,
                        onDismissRequest = currentDismiss,
                        onItemChange = currentItemChange,
                        onImportConfirmed = currentImportConfirmed
                    )
                }
            } else {
                host.setOverlay(overlayKey, null)
            }
            onDispose {
                host.setOverlay(overlayKey, null)
            }
        }
        return
    }

    if (isVisible) {
        PdfImportReviewHostedContent(
            parsedItems = parsedItems,
            existingItems = existingItems,
            onDismissRequest = onDismissRequest,
            onItemChange = onItemChange,
            onImportConfirmed = onImportConfirmed
        )
    }
}

@Composable
private fun PdfImportReviewHostedContent(
    parsedItems: List<MenuItem>,
    existingItems: List<MenuItem>,
    onDismissRequest: () -> Unit,
    onItemChange: (Int, MenuItem) -> Unit,
    onImportConfirmed: (List<ImportAction>) -> Unit
) {
    BackHandler {
        onDismissRequest()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.background)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {}
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .imePadding()
                .padding(AppTheme.spacing.lg)
        ) {
            Text(
                text = "Review Import",
                style = AppTheme.typography.titleLarge,
                color = AppTheme.colors.textPrimary
            )
            Text(
                text = "Edit detected items before importing",
                style = AppTheme.typography.bodyMedium,
                color = AppTheme.colors.textSecondary,
                modifier = Modifier.padding(bottom = AppTheme.spacing.lg)
            )

            val actionMap = remember(parsedItems) { mutableStateMapOf<Int, ImportActionType>() }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)
            ) {
                itemsIndexed(parsedItems) { index, item ->
                    val isDuplicate = existingItems.any { it.name.equals(item.name, ignoreCase = true) }
                    PdfReviewItemCard(
                        item = item,
                        isDuplicate = isDuplicate,
                        chosenAction = actionMap[index] ?: (if (isDuplicate) ImportActionType.SKIP else ImportActionType.IMPORT),
                        onActionChanged = { actionMap[index] = it },
                        onItemChange = { onItemChange(index, it) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(AppTheme.spacing.lg))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)
            ) {
                Button(
                    onClick = onDismissRequest,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    shape = AppTheme.radius.full,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.colors.surface)
                ) {
                    Text(
                        text = "Cancel",
                        color = AppTheme.colors.textPrimary,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Button(
                    onClick = {
                        val actions = parsedItems.mapIndexed { index, item ->
                            val isDuplicate = existingItems.any { it.name.equals(item.name, ignoreCase = true) }
                            val actionType = actionMap[index] ?: (if (isDuplicate) ImportActionType.SKIP else ImportActionType.IMPORT)
                            val existingId = if (isDuplicate) existingItems.first { it.name.equals(item.name, ignoreCase = true) }.id else 0
                            ImportAction(item, actionType, existingId)
                        }
                        onImportConfirmed(actions)
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    shape = AppTheme.radius.full,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.colors.accent)
                ) {
                    Text(
                        text = "Import",
                        color = AppTheme.colors.background,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

enum class ImportActionType { SKIP, REPLACE, IMPORT }

data class ImportAction(
    val item: MenuItem,
    val type: ImportActionType,
    val existingId: Int = 0
)

@Composable
fun PdfReviewItemCard(
    item: MenuItem,
    isDuplicate: Boolean,
    chosenAction: ImportActionType,
    onActionChanged: (ImportActionType) -> Unit,
    onItemChange: (MenuItem) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppTheme.radius.lg)
            .background(AppTheme.colors.surface)
            .border(1.dp, Color.White.copy(alpha = 0.05f), AppTheme.radius.lg)
            .padding(AppTheme.spacing.md)
    ) {
        if (isDuplicate) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = AppTheme.spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(AppTheme.radius.full)
                        .background(Color(0xFFE5A443).copy(alpha = 0.15f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = Color(0xFFE5A443),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Already Exists",
                        style = AppTheme.typography.labelMedium.copy(fontSize = 11.sp),
                        color = Color(0xFFE5A443)
                    )
                }
                
                var expanded by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { expanded = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(28.dp)) {
                        Text(chosenAction.name, style = AppTheme.typography.labelMedium, color = AppTheme.colors.accent)
                    }
                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                        modifier = Modifier.background(AppTheme.colors.surface)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Skip", color = AppTheme.colors.textPrimary) },
                            onClick = { onActionChanged(ImportActionType.SKIP); expanded = false }
                        )
                        DropdownMenuItem(
                            text = { Text("Replace Existing", color = AppTheme.colors.textPrimary) },
                            onClick = { onActionChanged(ImportActionType.REPLACE); expanded = false }
                        )
                        DropdownMenuItem(
                            text = { Text("Import Anyway", color = AppTheme.colors.textPrimary) },
                            onClick = { onActionChanged(ImportActionType.IMPORT); expanded = false }
                        )
                    }
                }
            }
        }
        
        Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Name", style = AppTheme.typography.labelMedium, color = AppTheme.colors.textSecondary)
                EditableField(value = item.name, onValueChange = { onItemChange(item.copy(name = it)) })
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Category", style = AppTheme.typography.labelMedium, color = AppTheme.colors.textSecondary)
                EditableField(value = item.category, onValueChange = { onItemChange(item.copy(category = it)) })
            }
        }
        
        Spacer(modifier = Modifier.height(AppTheme.spacing.sm))
        
        Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Restaurant Price", style = AppTheme.typography.labelMedium, color = AppTheme.colors.textSecondary)
                EditableField(
                    value = if (item.price == 0.0) "" else if (item.price % 1.0 == 0.0) item.price.toLong().toString() else item.price.toString(),
                    onValueChange = { onItemChange(item.copy(price = it.toDoubleOrNull() ?: 0.0)) },
                    keyboardType = KeyboardType.Number
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Online Price (Optional)", style = AppTheme.typography.labelMedium, color = AppTheme.colors.textSecondary)
                EditableField(
                    value = item.deliveryPrice?.let { if (it == 0.0) "" else if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "",
                    onValueChange = { onItemChange(item.copy(deliveryPrice = it.toDoubleOrNull())) },
                    keyboardType = KeyboardType.Number
                )
            }
        }
    }
}

@Composable
fun EditableField(
    value: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        textStyle = AppTheme.typography.bodyMedium.copy(color = AppTheme.colors.textPrimary),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        cursorBrush = SolidColor(AppTheme.colors.accent),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(Color.White.copy(alpha = 0.05f), AppTheme.radius.sm)
            .border(1.dp, Color.White.copy(alpha = 0.1f), AppTheme.radius.sm)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    )
}
