package com.smartnotes.tablet.ui.library

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartnotes.engine.color.ColorMath
import com.smartnotes.tablet.R
import com.smartnotes.tablet.data.local.DocumentEntity
import com.smartnotes.tablet.data.local.FolderEntity
import com.smartnotes.tablet.ui.theme.DeepCharcoalBg
import com.smartnotes.tablet.ui.theme.ElectricViolet
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LibraryScreen(
    activeDocuments: List<DocumentEntity>,
    trashedDocuments: List<DocumentEntity>,
    folders: List<FolderEntity>,
    selectedSection: LibrarySection,
    selectedFolderId: String?,
    searchQuery: String,
    sortOrder: LibrarySortOrder,
    isGridView: Boolean,
    isDarkMode: Boolean,
    onSelectSection: (LibrarySection, String?) -> Unit,
    onSearchChange: (String) -> Unit,
    onSortChange: (LibrarySortOrder) -> Unit,
    onToggleGridView: () -> Unit,
    onOpenDocument: (String) -> Unit,
    onCreateDocument: (NewDocumentSpec) -> Unit,
    onCreateFolder: (String) -> Unit,
    onLaunchImportPicker: () -> Unit,
    onRenameDocument: (String, String) -> Unit,
    onToggleFavorite: (String, Boolean) -> Unit,
    onDuplicateDocument: (String) -> Unit,
    onMoveToFolder: (String, String?) -> Unit,
    onUpdateTags: (String, String) -> Unit,
    onMoveToTrash: (String) -> Unit,
    onRestoreFromTrash: (String) -> Unit,
    onDeleteForever: (String) -> Unit,
    onEmptyTrash: () -> Unit,
    onOpenSettings: () -> Unit,
    onTextInputFocusChanged: (Boolean) -> Unit = {},
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<DocumentEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    var tagsTarget by remember { mutableStateOf<DocumentEntity?>(null) }
    var tagsText by remember { mutableStateOf("") }
    var moveFolderTarget by remember { mutableStateOf<DocumentEntity?>(null) }

    val filteredDocs = remember(
        activeDocuments,
        trashedDocuments,
        selectedSection,
        selectedFolderId,
        searchQuery,
        sortOrder,
    ) {
        val base = when (selectedSection) {
            LibrarySection.TRASH -> trashedDocuments
            LibrarySection.ALL, LibrarySection.RECENT -> activeDocuments
            LibrarySection.FAVORITES -> activeDocuments.filter { it.isFavorite }
            LibrarySection.NOTEBOOKS -> activeDocuments.filter { it.mode == "notebook" && !it.isImported }
            LibrarySection.SKETCHES -> activeDocuments.filter { it.mode == "sketch" }
            LibrarySection.DRAWINGS -> activeDocuments.filter { it.mode == "drawing" }
            LibrarySection.IMPORTED -> activeDocuments.filter { it.isImported }
            LibrarySection.FOLDERS -> if (selectedFolderId != null) {
                activeDocuments.filter { it.folderId == selectedFolderId }
            } else {
                activeDocuments
            }
        }
        val q = searchQuery.trim().lowercase()
        val searched = if (q.isEmpty()) base else base.filter {
            it.title.lowercase().contains(q) ||
                it.tagsCsv.lowercase().contains(q) ||
                it.ocrSearchText.lowercase().contains(q)
        }
        when (sortOrder) {
            LibrarySortOrder.UPDATED_DESC -> searched.sortedByDescending { it.lastOpenedAt }
            LibrarySortOrder.TITLE_ASC -> searched.sortedBy { it.title.lowercase() }
            LibrarySortOrder.TYPE_ASC -> searched.sortedBy { it.mode }
        }
    }

    val bg = if (isDarkMode) DeepCharcoalBg else Color(0xFFF8FAFC)
    val railBg = if (isDarkMode) Color(0xFF13151E) else Color(0xFFE2E8F0)
    val primaryText = if (isDarkMode) Color(0xFFF8FAFC) else Color(0xFF0F172A)

    // Keep local TextFieldValue so virtual/physical Backspace and IME composition never race with StateFlow
    var searchFieldValue by remember {
        mutableStateOf(TextFieldValue(text = searchQuery, selection = TextRange(searchQuery.length)))
    }
    LaunchedEffect(searchQuery) {
        if (searchFieldValue.text != searchQuery) {
            searchFieldValue = TextFieldValue(text = searchQuery, selection = TextRange(searchQuery.length))
        }
    }
    DisposableEffect(Unit) {
        onDispose { onTextInputFocusChanged(false) }
    }

    Scaffold(
        containerColor = bg,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(bg),
        ) {
        // --- Left Navigation Rail / Sidebar ---
        Column(
            modifier = Modifier
                .width(220.dp)
                .fillMaxHeight()
                .background(railBg)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(bottom = 10.dp, start = 4.dp),
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_brand_logo),
                    contentDescription = "Smart Notes Logo",
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
                Column {
                    Text(
                        text = "Smart Notes",
                        color = ElectricViolet,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "v${com.smartnotes.tablet.BuildConfig.VERSION_NAME}",
                        color = Color(0xFF94A3B8),
                        fontSize = 10.sp,
                    )
                }
            }

            Button(
                onClick = { showCreateDialog = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
            ) {
                Text("+ ${stringResource(R.string.new_document)}", fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(8.dp))

            val navItems = listOf(
                Triple(LibrarySection.ALL, "📚", stringResource(R.string.nav_all)),
                Triple(LibrarySection.RECENT, "🕒", stringResource(R.string.nav_recent)),
                Triple(LibrarySection.FAVORITES, "★", stringResource(R.string.nav_favorites)),
                Triple(LibrarySection.NOTEBOOKS, "📓", stringResource(R.string.nav_notebooks)),
                Triple(LibrarySection.SKETCHES, "📐", stringResource(R.string.nav_sketches)),
                Triple(LibrarySection.DRAWINGS, "🎨", stringResource(R.string.nav_drawings)),
                Triple(LibrarySection.IMPORTED, "📄", stringResource(R.string.nav_imported)),
                Triple(LibrarySection.TRASH, "🗑", stringResource(R.string.nav_trash)),
            )

            navItems.forEach { (section, icon, label) ->
                val selected = selectedSection == section && selectedFolderId == null
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) ElectricViolet.copy(alpha = 0.22f) else Color.Transparent)
                        .clickable { onSelectSection(section, null) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(icon, fontSize = 14.sp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = label,
                        color = if (selected) ElectricViolet else primaryText,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.nav_folders),
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 6.dp),
                )
                TextButton(onClick = { showNewFolderDialog = true }) {
                    Text("+ Folder", fontSize = 11.sp, color = ElectricViolet)
                }
            }

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(folders, key = { it.id }) { folder ->
                    val selected = selectedSection == LibrarySection.FOLDERS && selectedFolderId == folder.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) ElectricViolet.copy(alpha = 0.2f) else Color.Transparent)
                            .clickable { onSelectSection(LibrarySection.FOLDERS, folder.id) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("📁", fontSize = 13.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = folder.name,
                            color = if (selected) ElectricViolet else primaryText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onOpenSettings() }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("⚙", fontSize = 15.sp, color = primaryText)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.nav_settings), color = primaryText, fontSize = 13.sp)
            }
        }

        // --- Main Library Workspace Pane ---
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(20.dp),
        ) {
            // Top search, sort, and Grid/List toggle bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = searchFieldValue,
                    onValueChange = { next ->
                        searchFieldValue = next
                        if (next.text != searchQuery) {
                            onSearchChange(next.text)
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { onTextInputFocusChanged(it.isFocused) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    placeholder = { Text(stringResource(R.string.search_placeholder), fontSize = 13.sp) },
                    trailingIcon = if (searchFieldValue.text.isNotEmpty()) {
                        {
                            TextButton(
                                onClick = {
                                    searchFieldValue = TextFieldValue("")
                                    onSearchChange("")
                                },
                            ) {
                                Text(
                                    text = "✕",
                                    color = primaryText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    } else {
                        null
                    },
                )

                FilterChip(
                    selected = sortOrder == LibrarySortOrder.UPDATED_DESC,
                    onClick = {
                        val next = LibrarySortOrder.entries[(sortOrder.ordinal + 1) % LibrarySortOrder.entries.size]
                        onSortChange(next)
                    },
                    label = {
                        Text(
                            when (sortOrder) {
                                LibrarySortOrder.UPDATED_DESC -> "Sort: Dată"
                                LibrarySortOrder.TITLE_ASC -> "Sort: A-Z"
                                LibrarySortOrder.TYPE_ASC -> "Sort: Tip"
                            },
                            fontSize = 11.sp,
                        )
                    },
                )

                FilterChip(
                    selected = isGridView,
                    onClick = onToggleGridView,
                    label = { Text(if (isGridView) "Grid" else "Listă", fontSize = 11.sp) },
                )

                if (selectedSection == LibrarySection.TRASH && trashedDocuments.isNotEmpty()) {
                    TextButton(onClick = onEmptyTrash) {
                        Text(stringResource(R.string.empty_trash), color = Color(0xFFF87171), fontSize = 12.sp)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            if (filteredDocs.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.empty_library_hint),
                        color = Color(0xFF94A3B8),
                        fontSize = 14.sp,
                    )
                }
            } else if (isGridView) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 230.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(filteredDocs, key = { it.id }) { doc ->
                        DocumentGridCard(
                            doc = doc,
                            isTrashMode = selectedSection == LibrarySection.TRASH,
                            isDarkMode = isDarkMode,
                            onOpen = { onOpenDocument(doc.id) },
                            onToggleFavorite = { onToggleFavorite(doc.id, !doc.isFavorite) },
                            onRename = {
                                renameTarget = doc
                                renameText = doc.title
                            },
                            onDuplicate = { onDuplicateDocument(doc.id) },
                            onMoveFolder = { moveFolderTarget = doc },
                            onEditTags = {
                                tagsTarget = doc
                                tagsText = doc.tagsCsv
                            },
                            onTrash = { onMoveToTrash(doc.id) },
                            onRestore = { onRestoreFromTrash(doc.id) },
                            onDeleteForever = { onDeleteForever(doc.id) },
                        )
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filteredDocs, key = { it.id }) { doc ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { if (!doc.isTrashed) onOpenDocument(doc.id) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isDarkMode) Color(0xFF181A24) else Color.White,
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(doc.title, color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    Text(
                                        "${doc.mode.uppercase()} • ${formatDate(doc.updatedAt)}",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 11.sp,
                                    )
                                }
                                if (doc.isTrashed) {
                                    TextButton(onClick = { onRestoreFromTrash(doc.id) }) {
                                        Text(stringResource(R.string.action_restore))
                                    }
                                } else {
                                    TextButton(onClick = { onToggleFavorite(doc.id, !doc.isFavorite) }) {
                                        Text(if (doc.isFavorite) "★" else "☆", color = Color(0xFFFBBF24), fontSize = 16.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    if (showCreateDialog) {
        CreateDocumentDialog(
            initialFolderId = selectedFolderId,
            onDismiss = { showCreateDialog = false },
            onCreate = onCreateDocument,
            onLaunchImportPicker = onLaunchImportPicker,
        )
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text(stringResource(R.string.new_folder)) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    singleLine = true,
                    placeholder = { Text("Ex: Facultate / Proiecte") },
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (newFolderName.isNotBlank()) onCreateFolder(newFolderName.trim())
                    newFolderName = ""
                    showNewFolderDialog = false
                }) { Text("Creează") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Anulează") }
            },
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.action_rename)) },
            text = {
                OutlinedTextField(value = renameText, onValueChange = { renameText = it }, singleLine = true)
            },
            confirmButton = {
                Button(onClick = {
                    if (renameText.isNotBlank()) onRenameDocument(target.id, renameText.trim())
                    renameTarget = null
                }) { Text("Salvează") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Anulează") }
            },
        )
    }

    tagsTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { tagsTarget = null },
            title = { Text(stringResource(R.string.action_tags)) },
            text = {
                OutlinedTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    singleLine = true,
                    placeholder = { Text("fizica, curs, urgent") },
                )
            },
            confirmButton = {
                Button(onClick = {
                    onUpdateTags(target.id, tagsText.trim())
                    tagsTarget = null
                }) { Text("Salvează") }
            },
            dismissButton = {
                TextButton(onClick = { tagsTarget = null }) { Text("Anulează") }
            },
        )
    }

    moveFolderTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { moveFolderTarget = null },
            title = { Text(stringResource(R.string.action_move_folder)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        onMoveToFolder(target.id, null)
                        moveFolderTarget = null
                    }) { Text("Fără folder (Root)") }
                    folders.forEach { f ->
                        TextButton(onClick = {
                            onMoveToFolder(target.id, f.id)
                            moveFolderTarget = null
                        }) { Text("📁 ${f.name}") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { moveFolderTarget = null }) { Text("Închide") }
            },
        )
    }
}

@Composable
private fun DocumentGridCard(
    doc: DocumentEntity,
    isTrashMode: Boolean,
    isDarkMode: Boolean,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onMoveFolder: () -> Unit,
    onEditTags: () -> Unit,
    onTrash: () -> Unit,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val thumbBitmap = remember(doc.thumbnailPath, doc.updatedAt) {
        doc.thumbnailPath?.let { path ->
            val file = File(path)
            if (file.exists()) BitmapFactory.decodeFile(path)?.asImageBitmap() else null
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(16.dp))
            .clickable { if (!isTrashMode) onOpen() },
        shape = RoundedCornerShape(16.dp),
        color = if (isDarkMode) Color(0xFF181A24) else Color.White,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .background(Color(0xFF12141C)),
            ) {
                if (thumbBitmap != null) {
                    Image(
                        bitmap = thumbBitmap,
                        contentDescription = doc.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(ColorMath.hexToArgbInt(doc.coverColorHex)).copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = when (doc.mode) {
                                "notebook" -> "📓"
                                "sketch" -> "📐"
                                else -> "🎨"
                            },
                            fontSize = 36.sp,
                        )
                    }
                }

                // Mode badge
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xCC0D0E12))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = if (doc.isImported) "PDF/DOC" else doc.mode.uppercase(),
                        color = ElectricViolet,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                // Favorite star
                if (!isTrashMode) {
                    Text(
                        text = if (doc.isFavorite) "★" else "☆",
                        color = if (doc.isFavorite) Color(0xFFFBBF24) else Color.White.copy(alpha = 0.7f),
                        fontSize = 18.sp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .clickable { onToggleFavorite() },
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = doc.title,
                        color = if (isDarkMode) Color.White else Color(0xFF0F172A),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(formatDate(doc.updatedAt))
                            if (doc.tagsCsv.isNotBlank()) append(" • #${doc.tagsCsv}")
                        },
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box {
                    Text(
                        text = "⋮",
                        color = Color(0xFF94A3B8),
                        fontSize = 18.sp,
                        modifier = Modifier
                            .clickable { menuExpanded = true }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        if (isTrashMode) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_restore)) },
                                onClick = { menuExpanded = false; onRestore() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_delete_forever), color = Color(0xFFF87171)) },
                                onClick = { menuExpanded = false; onDeleteForever() },
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_rename)) },
                                onClick = { menuExpanded = false; onRename() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_duplicate)) },
                                onClick = { menuExpanded = false; onDuplicate() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_move_folder)) },
                                onClick = { menuExpanded = false; onMoveFolder() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_tags)) },
                                onClick = { menuExpanded = false; onEditTags() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_trash), color = Color(0xFFF87171)) },
                                onClick = { menuExpanded = false; onTrash() },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatDate(epochMs: Long): String =
    SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(epochMs))
