package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.api.OnlineTrack
import com.example.data.local.TrackEntity
import com.example.ui.viewmodel.UiLoadState
import com.example.util.QrCodeEncoder

/**
 * Crisp, Apple-styled rounded QR code rendered natively on Compose Canvas using [QrCodeEncoder].
 * Any standard phone camera recognizes the encoded `afterlife://jam/CODE` deep link.
 */
@Composable
fun AppleRoundedQrCard(
    payload: String,
    formattedCode: String,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    qrSize: Dp = 188.dp,
    modifier: Modifier = Modifier
) {
    val matrix = remember(payload) { QrCodeEncoder.encode(payload) }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color.White,
        shadowElevation = 4.dp,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.22f)),
        modifier = modifier.testTag("jam_qr_card")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Canvas(modifier = Modifier.size(qrSize)) {
                val quietModules = 2
                val totalModules = matrix.size + quietModules * 2
                val cell = size.minDimension / totalModules.toFloat()
                val ink = Color(0xFF111318)

                fun isFinderZone(x: Int, y: Int): Boolean {
                    val s = matrix.size
                    return (x < 7 && y < 7) ||
                        (x >= s - 7 && y < 7) ||
                        (x < 7 && y >= s - 7)
                }

                // Draw smooth rounded Finder Rings (top-left, top-right, bottom-left)
                val finders = listOf(0 to 0, (matrix.size - 7) to 0, 0 to (matrix.size - 7))
                finders.forEach { (fx, fy) ->
                    val left = (fx + quietModules) * cell
                    val top = (fy + quietModules) * cell
                    val outer = cell * 7f
                    drawRoundRect(
                        color = ink,
                        topLeft = Offset(left + cell * 0.5f, top + cell * 0.5f),
                        size = Size(outer - cell, outer - cell),
                        cornerRadius = CornerRadius(cell * 1.6f, cell * 1.6f),
                        style = Stroke(width = cell)
                    )
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(left + cell * 2f, top + cell * 2f),
                        size = Size(cell * 3f, cell * 3f),
                        cornerRadius = CornerRadius(cell * 0.9f, cell * 0.9f)
                    )
                }

                // Draw data modules as refined rounded dots
                val dotRadius = cell * 0.41f
                for (y in 0 until matrix.size) {
                    for (x in 0 until matrix.size) {
                        if (isFinderZone(x, y)) continue
                        if (!matrix.isDark(x, y)) continue
                        val cx = (x + quietModules + 0.5f) * cell
                        val cy = (y + quietModules + 0.5f) * cell
                        drawCircle(
                            color = ink,
                            radius = dotRadius,
                            center = Offset(cx, cy)
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = formattedCode,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF111318)
            )
            Text(
                text = "Point any phone camera to join",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF5A6070)
            )
        }
    }
}

/**
 * Compact pulsing live-Jam pill shown in Top Bars / Now Playing when a Jam session is active.
 */
@Composable
fun JamLiveBadgePill(
    listenerCount: Int,
    onClick: () -> Unit,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    dotColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "jam_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "jam_dot_alpha"
    )

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        modifier = modifier
            .height(34.dp)
            .testTag("jam_live_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor.copy(alpha = pulseAlpha))
            )
            Icon(
                imageVector = Icons.Filled.Groups,
                contentDescription = stringResource(R.string.cd_open_jam),
                tint = contentColor,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = "$listenerCount",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = contentColor
            )
        }
    }
}

/**
 * In-Jam Quick Track Picker sheet allowing both Host and Guests to search online songs
 * or pick from their local library and append directly to the shared live Jam queue.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JamAddSongSheet(
    localTracks: List<TrackEntity>,
    onlineSearchState: UiLoadState<List<OnlineTrack>>,
    isOnline: Boolean,
    onSearchOnline: (String) -> Unit,
    onAddOnlineTrack: (OnlineTrack) -> Unit,
    onAddLocalTrack: (TrackEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Online, 1 = Library
    val recentlyAddedKeys = remember { mutableStateListOf<String>() }

    LaunchedEffect(query, selectedTab) {
        if (selectedTab == 0 && query.trim().length >= 2) {
            onSearchOnline(query.trim())
        }
    }

    val filteredLocal = remember(localTracks, query) {
        val q = query.trim().lowercase()
        if (q.isBlank()) localTracks.take(40)
        else localTracks.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q)
        }.take(40)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 420.dp, max = 640.dp)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .testTag("jam_add_song_sheet")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.jam_add_songs),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_close))
                }
            }

            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = {
                    Text(
                        if (selectedTab == 0) "Search any song or artist…"
                        else "Filter your library…"
                    )
                },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("jam_song_search_input")
            )

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                JamPickerTabChip(
                    label = "Online Catalog",
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.weight(1f)
                )
                JamPickerTabChip(
                    label = "Your Library (${localTracks.size})",
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(12.dp))

            if (selectedTab == 0) {
                when {
                    !isOnline -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "You're offline. Switch to Your Library or reconnect.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    query.trim().length < 2 -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Type a song or artist to add it to everyone's queue",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    onlineSearchState is UiLoadState.Loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        }
                    }
                    onlineSearchState is UiLoadState.Error -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = onlineSearchState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    onlineSearchState is UiLoadState.Success -> {
                        val results = onlineSearchState.data
                        if (results.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "No matching songs found",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentPadding = PaddingValues(bottom = 20.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(results, key = { it.id }) { track ->
                                    val key = "online_${track.id}"
                                    val wasAdded = key in recentlyAddedKeys
                                    JamPickerTrackRow(
                                        title = track.title,
                                        artist = track.artists,
                                        coverLocalPath = null,
                                        coverRemoteUrl = track.coverUrl,
                                        seed = track.title,
                                        isAdded = wasAdded,
                                        onAdd = {
                                            if (!wasAdded) recentlyAddedKeys.add(key)
                                            onAddOnlineTrack(track)
                                        }
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        Spacer(Modifier.weight(1f))
                    }
                }
            } else {
                if (filteredLocal.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No library songs match your filter",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredLocal, key = { it.id }) { track ->
                            val key = "local_${track.id}"
                            val wasAdded = key in recentlyAddedKeys
                            JamPickerTrackRow(
                                title = track.title,
                                artist = track.artist,
                                coverLocalPath = track.coverArtPath,
                                coverRemoteUrl = null,
                                seed = track.title,
                                isAdded = wasAdded,
                                onAdd = {
                                    if (!wasAdded) recentlyAddedKeys.add(key)
                                    onAddLocalTrack(track)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JamPickerTabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = if (selected) null else BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.height(38.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun JamPickerTrackRow(
    title: String,
    artist: String,
    coverLocalPath: String?,
    coverRemoteUrl: String?,
    seed: String,
    isAdded: Boolean,
    onAdd: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onAdd)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AlbumArtwork(
            localPath = coverLocalPath,
            remoteUrl = coverRemoteUrl,
            size = 46.dp,
            cornerRadius = 10.dp,
            fallbackSeed = seed
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = artist,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            onClick = onAdd,
            shape = CircleShape,
            color = if (isAdded) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(36.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isAdded) Icons.Filled.Check else Icons.Filled.Add,
                    contentDescription = stringResource(R.string.jam_add_songs),
                    tint = if (isAdded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
