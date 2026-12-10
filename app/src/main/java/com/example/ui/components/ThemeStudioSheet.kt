package com.example.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.CustomThemePreset
import com.example.data.local.ThemeBaseCanvas
import com.example.ui.theme.AlabasterCanvas
import com.example.ui.theme.AmoledCanvas
import com.example.ui.theme.MidnightSlateCanvas
import com.example.ui.theme.MonoNumericStyle
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ThemeStudioSwatches
import com.example.ui.theme.WarmPaperCanvas
import com.example.ui.theme.buildCustomColorScheme
import com.example.ui.theme.contrastRatingLabel
import com.example.ui.theme.contrastRatio
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeStudioBottomSheet(
    editingTheme: CustomThemePreset? = null,
    onSaveTheme: (CustomThemePreset) -> Unit,
    onDeleteTheme: ((String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val initialColor = remember(editingTheme) {
        editingTheme?.let { Color(it.accentArgb.toInt()).copy(alpha = 1f) }
            ?: ThemeStudioSwatches.first()
    }
    val initialHsv = remember(initialColor) { colorToHsv(initialColor) }

    var themeName by remember(editingTheme) {
        mutableStateOf(editingTheme?.name ?: "Midnight Emerald")
    }
    var baseCanvas by remember(editingTheme) {
        mutableStateOf(editingTheme?.baseCanvas ?: ThemeBaseCanvas.DARK)
    }
    var hue by remember(editingTheme) { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember(editingTheme) { mutableFloatStateOf(initialHsv[1]) }
    var value by remember(editingTheme) { mutableFloatStateOf(initialHsv[2]) }
    var tintStrength by remember(editingTheme) {
        mutableFloatStateOf(editingTheme?.surfaceTintStrength ?: 0.28f)
    }
    var hexInput by remember(editingTheme) {
        mutableStateOf(colorToHex(initialColor))
    }

    val currentColor = remember(hue, saturation, value) {
        hsvToColor(hue, saturation, value)
    }
    val draftPreset = remember(editingTheme, themeName, baseCanvas, currentColor, tintStrength) {
        CustomThemePreset(
            id = editingTheme?.id ?: UUID.randomUUID().toString(),
            name = themeName.trim().ifBlank { "Custom Theme" },
            baseCanvas = baseCanvas,
            accentArgb = currentColor.toArgb().toLong() and 0xFFFFFFFFL,
            surfaceTintStrength = tintStrength,
            createdAtMs = editingTheme?.createdAtMs ?: System.currentTimeMillis()
        )
    }
    val previewScheme = remember(draftPreset) { buildCustomColorScheme(draftPreset) }
    val accentContrast = remember(previewScheme) {
        contrastRatio(previewScheme.onPrimary, previewScheme.primary)
    }
    val contrastLabel = remember(accentContrast) { contrastRatingLabel(accentContrast) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = { WindowInsets(0) }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.Palette,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = if (editingTheme == null) "Theme Studio" else "Edit Theme",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Craft a bespoke palette with live preview",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                val resetColor = ThemeStudioSwatches.first()
                                val hsv = colorToHsv(resetColor)
                                hue = hsv[0]
                                saturation = hsv[1]
                                value = hsv[2]
                                tintStrength = 0.26f
                                hexInput = colorToHex(resetColor)
                                baseCanvas = ThemeBaseCanvas.DARK
                            },
                            modifier = Modifier.testTag("theme_studio_reset_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.RestartAlt,
                                contentDescription = "Reset theme draft",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (editingTheme != null && onDeleteTheme != null) {
                            IconButton(
                                onClick = {
                                    onDeleteTheme(editingTheme.id)
                                    onDismiss()
                                },
                                modifier = Modifier.testTag("theme_studio_delete_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = "Delete custom theme",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }

                // Live Miniature App Preview
                MaterialTheme(colorScheme = previewScheme) {
                    ThemeLivePreviewCard(
                        themeLabel = draftPreset.name,
                        modifier = Modifier.testTag("theme_studio_live_preview")
                    )
                }

                // Theme Name Input
                OutlinedTextField(
                    value = themeName,
                    onValueChange = { if (it.length <= 28) themeName = it },
                    label = { Text("Theme Name") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("theme_studio_name_input")
                )

                // Base Canvas Selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "BASE CANVAS",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ThemeBaseCanvas.entries.forEach { canvas ->
                            val selected = baseCanvas == canvas
                            val previewDot = when (canvas) {
                                ThemeBaseCanvas.LIGHT -> AlabasterCanvas
                                ThemeBaseCanvas.WARM_PAPER -> WarmPaperCanvas
                                ThemeBaseCanvas.DARK -> ObsidianCanvas
                                ThemeBaseCanvas.MIDNIGHT_SLATE -> MidnightSlateCanvas
                                ThemeBaseCanvas.AMOLED -> AmoledCanvas
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 0.75.dp,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    }
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        baseCanvas = canvas
                                    }
                                    .testTag("theme_canvas_${canvas.id}")
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(previewDot)
                                            .border(
                                                0.75.dp,
                                                MaterialTheme.colorScheme.outline,
                                                CircleShape
                                            )
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = canvas.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // Accent Color Picker (2D SV Pad + Hue Bar + Swatches + Hex)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ACCENT COLOR",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = CircleShape,
                            color = previewScheme.primaryContainer
                        ) {
                            Text(
                                text = "Contrast: $contrastLabel",
                                style = MonoNumericStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = previewScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // 2D Saturation / Value Canvas Pad
                    SaturationValuePad(
                        hue = hue,
                        saturation = saturation,
                        value = value,
                        onChange = { s, v ->
                            saturation = s
                            value = v
                            hexInput = colorToHex(hsvToColor(hue, s, v))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .testTag("theme_studio_sv_pad")
                    )

                    // Hue Spectrum Bar
                    HueSpectrumBar(
                        hue = hue,
                        onHueChange = { nextHue ->
                            hue = nextHue
                            hexInput = colorToHex(hsvToColor(nextHue, saturation, value))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(32.dp)
                            .testTag("theme_studio_hue_bar")
                    )

                    // Curated Swatches + Hex Input Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ThemeStudioSwatches.forEachIndexed { idx, swatch ->
                                val isMatch = swatch.toArgb() == currentColor.toArgb()
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                        .border(
                                            width = if (isMatch) 2.dp else 1.dp,
                                            color = if (isMatch) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.outlineVariant
                                            },
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            val hsv = colorToHsv(swatch)
                                            hue = hsv[0]
                                            saturation = hsv[1]
                                            value = hsv[2]
                                            hexInput = colorToHex(swatch)
                                        }
                                        .testTag("theme_swatch_$idx"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isMatch) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = previewScheme.onPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = hexInput,
                            onValueChange = { raw ->
                                val cleaned = raw.uppercase(Locale.US)
                                    .filter { it == '#' || it in '0'..'9' || it in 'A'..'F' }
                                    .take(7)
                                hexInput = cleaned
                                parseHexColor(cleaned)?.let { parsed ->
                                    val hsv = colorToHsv(parsed)
                                    hue = hsv[0]
                                    saturation = hsv[1]
                                    value = hsv[2]
                                }
                            },
                            singleLine = true,
                            textStyle = MonoNumericStyle.copy(fontWeight = FontWeight.SemiBold),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .width(106.dp)
                                .testTag("theme_studio_hex_input")
                        )
                    }
                }

                // Surface Tint Intensity
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "SURFACE TINT INTENSITY",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${(tintStrength * 100f).roundToInt()}%",
                            style = MonoNumericStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = tintStrength,
                        onValueChange = { tintStrength = it.coerceIn(0f, 1f) },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = previewScheme.primary,
                            activeTrackColor = previewScheme.primary,
                            inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("theme_studio_tint_slider")
                    )
                }

                // Save & Apply CTA
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSaveTheme(draftPreset)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = previewScheme.primary,
                        contentColor = previewScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("theme_studio_save_btn")
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (editingTheme == null) "Save & Apply Theme" else "Update & Apply Theme",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeLivePreviewCard(
    themeLabel: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = themeLabel.ifBlank { "Custom Theme" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = "Live Preview",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Mini Now Playing row preview
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.primaryContainer
                                    )
                                )
                            )
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Midnight Drive",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "AfterLife Session · 3:42",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SaturationValuePad(
    hue: Float,
    saturation: Float,
    value: Float,
    onChange: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val hueColor = remember(hue) { hsvToColor(hue, 1f, 1f) }
    val ringOutline = MaterialTheme.colorScheme.onSurface
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .pointerInput(hue) {
                detectTapGestures { offset ->
                    val s = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val v = (1f - offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onChange(s, v)
                }
            }
            .pointerInput(hue) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val pos = change.position
                    val s = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val v = (1f - pos.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onChange(s, v)
                }
            }
    ) {
        drawRoundRect(
            brush = Brush.horizontalGradient(listOf(Color.White, hueColor)),
            cornerRadius = CornerRadius(16.dp.toPx())
        )
        drawRoundRect(
            brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)),
            cornerRadius = CornerRadius(16.dp.toPx())
        )
        val cx = saturation.coerceIn(0f, 1f) * size.width
        val cy = (1f - value.coerceIn(0f, 1f)) * size.height
        val radius = 10.dp.toPx()
        drawCircle(
            color = hsvToColor(hue, saturation, value),
            radius = radius,
            center = Offset(cx, cy)
        )
        drawCircle(
            color = Color.White,
            radius = radius,
            center = Offset(cx, cy),
            style = Stroke(width = 2.5.dp.toPx())
        )
        drawCircle(
            color = ringOutline.copy(alpha = 0.35f),
            radius = radius + 2.dp.toPx(),
            center = Offset(cx, cy),
            style = Stroke(width = 1.dp.toPx())
        )
    }
}

@Composable
private fun HueSpectrumBar(
    hue: Float,
    onHueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val spectrumColors = remember {
        listOf(
            Color.Red,
            Color.Yellow,
            Color.Green,
            Color.Cyan,
            Color.Blue,
            Color.Magenta,
            Color.Red
        )
    }
    Canvas(
        modifier = modifier
            .clip(CircleShape)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val nextHue = ((offset.x / size.width.coerceAtLeast(1)) * 360f).coerceIn(0f, 360f)
                    onHueChange(nextHue)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val nextHue = ((change.position.x / size.width.coerceAtLeast(1)) * 360f).coerceIn(0f, 360f)
                    onHueChange(nextHue)
                }
            }
    ) {
        val barHeight = 14.dp.toPx()
        val topOffset = (size.height - barHeight) / 2f
        drawRoundRect(
            brush = Brush.horizontalGradient(spectrumColors),
            topLeft = Offset(0f, topOffset),
            size = androidx.compose.ui.geometry.Size(size.width, barHeight),
            cornerRadius = CornerRadius(barHeight / 2f)
        )
        val thumbX = (hue.coerceIn(0f, 360f) / 360f) * size.width
        val thumbCenter = Offset(thumbX.coerceIn(12.dp.toPx(), size.width - 12.dp.toPx()), size.height / 2f)
        drawCircle(
            color = hsvToColor(hue, 1f, 1f),
            radius = 11.dp.toPx(),
            center = thumbCenter
        )
        drawCircle(
            color = Color.White,
            radius = 11.dp.toPx(),
            center = thumbCenter,
            style = Stroke(width = 2.5.dp.toPx())
        )
    }
}

private fun colorToHsv(color: Color): FloatArray {
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(color.toArgb(), hsv)
    return hsv
}

private fun hsvToColor(h: Float, s: Float, v: Float): Color {
    val argb = AndroidColor.HSVToColor(floatArrayOf(h.coerceIn(0f, 360f), s.coerceIn(0f, 1f), v.coerceIn(0f, 1f)))
    return Color(argb)
}

private fun colorToHex(color: Color): String {
    val rgb = color.toArgb() and 0x00FFFFFF
    return String.format(Locale.US, "#%06X", rgb)
}

private fun parseHexColor(raw: String): Color? {
    val cleaned = raw.removePrefix("#").trim()
    if (cleaned.length != 6) return null
    val rgb = cleaned.toLongOrNull(16) ?: return null
    return Color((0xFF000000L or rgb).toInt())
}
