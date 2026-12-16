package com.example.ui.gallery

import android.content.Intent
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.GalleryViewModel
import com.example.gallery.*
import com.example.ui.theme.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaGalleryScreen(
    viewModel: GalleryViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var sortExpanded by remember { mutableStateOf(false) }
    var renameDialogItem by remember { mutableStateOf<MediaGalleryItem?>(null) }
    var renameText by remember { mutableStateOf("") }
    var exportSource by remember { mutableStateOf<MediaGalleryItem?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val src = exportSource
        if (destUri != null && src != null) {
            scope.launch { viewModel.exportToUri(src, destUri) }
        }
        exportSource = null
    }

    LaunchedEffect(Unit) {
        viewModel.refreshMedia()
    }

    val detail = state.selectedDetail
    if (detail != null) {
        MediaDetailScreen(
            detail = detail,
            onBack = viewModel::closeDetail,
            onToggleFavorite = { viewModel.toggleFavorite(detail.item) },
            onShare = {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = detail.item.mimeType
                    putExtra(Intent.EXTRA_STREAM, detail.item.uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(share, "Share ${detail.item.displayName}"))
            },
            onExport = {
                exportSource = detail.item
                exportLauncher.launch(detail.item.displayName)
            },
            onRename = {
                renameDialogItem = detail.item
                renameText = detail.item.displayName
            },
            onDelete = { viewModel.deleteItem(detail.item) }
        )
    } else {
        Scaffold(
            containerColor = CinemaObsidian,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("CinePro Gallery", style = MaterialTheme.typography.titleLarge)
                            val mb = state.totalStorageUsedBytes / (1024.0 * 1024.0)
                            Text(
                                text = "${state.allItems.size} items • ${String.format("%.1f MB", mb)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MistGrey
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack, modifier = Modifier.testTag("gallery_back_btn")) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to camera")
                        }
                    },
                    actions = {
                        Box {
                            IconButton(onClick = { sortExpanded = true }) {
                                Icon(Icons.Default.Sort, contentDescription = "Sort media")
                            }
                            DropdownMenu(expanded = sortExpanded, onDismissRequest = { sortExpanded = false }) {
                                MediaSortOrder.entries.forEach { order ->
                                    DropdownMenuItem(
                                        text = { Text(order.label) },
                                        onClick = {
                                            viewModel.setSortOrder(order)
                                            sortExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = CinemaCarbon)
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::setSearchQuery,
                    placeholder = { Text("Search captures by filename...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MediaFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = state.filter == filter,
                            onClick = { viewModel.setFilter(filter) },
                            label = { Text(filter.label) }
                        )
                    }
                }

                if (state.isLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = CinemaAmber)
                    }
                } else if (state.visibleItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.PermMedia, contentDescription = null, tint = SteelMuted, modifier = Modifier.size(48.dp))
                            Text("No CinePro captures found", style = MaterialTheme.typography.titleMedium, color = MistGrey)
                            Text("Photos, RAW DNGs, videos, and audio recordings saved by CinePro appear here.", style = MaterialTheme.typography.bodySmall, color = SteelMuted)
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(130.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.visibleItems, key = { it.uri.toString() }) { item ->
                            MediaGridTile(
                                item = item,
                                onClick = { viewModel.openDetail(item) }
                            )
                        }
                    }
                }
            }
        }
    }

    renameDialogItem?.let { item ->
        AlertDialog(
            onDismissRequest = { renameDialogItem = null },
            title = { Text("Rename File") },
            text = {
                OutlinedTextField(value = renameText, onValueChange = { renameText = it }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    if (renameText.isNotBlank()) viewModel.renameItem(item, renameText.trim())
                    renameDialogItem = null
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameDialogItem = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun MediaGridTile(item: MediaGalleryItem, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(CinemaSlate)
            .border(1.dp, CinemaBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        if (item.type == MediaItemType.AUDIO) {
            Column(
                modifier = Modifier.fillMaxSize().padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Default.GraphicEq, contentDescription = "Audio file", tint = OpticalCyan, modifier = Modifier.size(36.dp))
                Spacer(Modifier.height(4.dp))
                Text(item.displayName, style = MaterialTheme.typography.labelSmall, maxLines = 2)
            }
        } else {
            AsyncImage(
                model = item.uri,
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Badge (RAW / VIDEO / AUDIO)
        Text(
            text = item.type.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (item.type == MediaItemType.RAW_DNG) CinemaAmber else TungstenWhite,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .background(Color(0xBB090B10), RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 2.dp)
        )

        if (item.isFavorite) {
            Icon(
                imageVector = Icons.Default.Favorite,
                contentDescription = "Favorite",
                tint = TallyCrimson,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(16.dp)
            )
        }

        if (item.durationMs > 0L) {
            val sec = item.durationMs / 1000L
            Text(
                text = String.format("%d:%02d", sec / 60, sec % 60),
                style = MaterialTheme.typography.labelSmall,
                color = TungstenWhite,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .background(Color(0xBB090B10), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MediaDetailScreen(
    detail: MediaDetailedInfo,
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val item = detail.item
    Scaffold(
        containerColor = CinemaObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(item.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onToggleFavorite) {
                        Icon(
                            if (item.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (item.isFavorite) TallyCrimson else TungstenWhite
                        )
                    }
                    IconButton(onClick = onShare) {
                        Icon(Icons.Default.Share, contentDescription = "Share")
                    }
                    IconButton(onClick = onExport) {
                        Icon(Icons.Default.Download, contentDescription = "Export")
                    }
                    IconButton(onClick = onRename) {
                        Icon(Icons.Default.Edit, contentDescription = "Rename")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = TallyCrimson)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CinemaCarbon)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                when (item.type) {
                    MediaItemType.VIDEO -> {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    setVideoURI(item.uri)
                                    val mc = MediaController(ctx)
                                    mc.setAnchorView(this)
                                    setMediaController(mc)
                                    start()
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    MediaItemType.AUDIO -> {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    setVideoURI(item.uri)
                                    val mc = MediaController(ctx)
                                    mc.setAnchorView(this)
                                    setMediaController(mc)
                                    start()
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(96.dp)
                        )
                    }
                    else -> {
                        AsyncImage(
                            model = item.uri,
                            contentDescription = item.displayName,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = CinemaCarbon),
                modifier = Modifier.fillMaxWidth().border(1.dp, CinemaBorder, RoundedCornerShape(12.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Capture Metadata", style = MaterialTheme.typography.titleMedium, color = CinemaAmber)
                    val rows = listOfNotNull(
                        detail.resolution?.let { "Resolution" to it },
                        detail.frameRate?.let { "Frame Rate" to it },
                        detail.shutterSpeed?.let { "Shutter Speed" to it },
                        detail.iso?.let { "ISO" to it },
                        detail.aperture?.let { "Aperture" to it },
                        detail.focalLength?.let { "Focal Length" to it },
                        detail.lensInfo?.let { "Lens" to it },
                        detail.whiteBalance?.let { "White Balance" to it },
                        detail.exposureComp?.let { "Exposure Comp" to it },
                        detail.codec?.let { "Codec / Format" to it },
                        detail.bitrate?.let { "Bitrate" to it },
                        detail.colorSpace?.let { "Color Space" to it },
                        detail.audioFormat?.let { "Audio Format" to it },
                        detail.durationMs?.takeIf { it > 0L }?.let { "Duration" to "${it / 1000.0} s" },
                        "File Size" to String.format("%.2f MB", detail.fileSizeBytes / (1024.0 * 1024.0))
                    )
                    rows.forEach { (k, v) ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(k, style = MaterialTheme.typography.bodySmall, color = MistGrey)
                            Text(v, style = MaterialTheme.typography.labelMedium, color = TungstenWhite)
                        }
                    }
                }
            }
        }
    }
}
