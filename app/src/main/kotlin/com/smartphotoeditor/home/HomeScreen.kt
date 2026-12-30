package com.smartphotoeditor.home

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartphotoeditor.data.Project
import com.smartphotoeditor.ui.AppIconButton
import com.smartphotoeditor.ui.AppIcons
import com.smartphotoeditor.ui.LocalCanvasColor
import com.smartphotoeditor.ui.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(model: HomeViewModel, onOpen: (String) -> Unit, onSettings: () -> Unit) {
    val projects by model.projects.collectAsStateWithLifecycle()
    val thumbnailVersion by model.thumbnailVersion.collectAsStateWithLifecycle()
    val importing by model.importing.collectAsStateWithLifecycle()
    val error by model.error.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Project?>(null) }
    var deleting by remember { mutableStateOf<Project?>(null) }

    LaunchedEffect(model) { model.openProject.collect(onOpen) }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(model::import)
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::import)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("Library", style = MaterialTheme.typography.headlineMedium) },
                actions = { AppIconButton(AppIcons.Settings, "Settings", onSettings) },
            )
        },
        floatingActionButton = {
            Box {
                ExtendedFloatingActionButton(
                    onClick = { menu = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = CircleShape,
                    icon = { Icon(AppIcons.Plus, "Import photo") }, // the button clears its text from semantics
                    text = { Text("Import photo") },
                )
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("From photos") }, onClick = {
                        menu = false
                        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    })
                    // The photo picker strips location data; the file browser hands over the file as it is.
                    DropdownMenuItem(text = { Text("From files (keeps location data)") }, onClick = {
                        menu = false
                        files.launch(arrayOf("image/jpeg", "image/png"))
                    })
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val list = projects
            when {
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> EmptyLibrary()
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = Space.s, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                    verticalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    items(list, key = { it.id }) { project ->
                        ProjectTile(project, thumbnailVersion, { onOpen(project.id) }, { renaming = project }, { deleting = project })
                    }
                }
            }
            if (importing) {
                Box(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.97f))
                        .clickable(enabled = false) {},
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text("Importing", Modifier.padding(top = Space.m))
                    }
                }
            }
        }
    }

    error?.let { text ->
        AlertDialog(
            onDismissRequest = { model.error.value = null },
            title = { Text("Import failed") },
            text = { Text(text) },
            confirmButton = { TextButton({ model.error.value = null }) { Text("OK") } },
        )
    }
    renaming?.let { project ->
        var name by rememberSaveable(project.id) { mutableStateOf(project.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename project") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = {
                TextButton({ model.rename(project.id, name); renaming = null }, enabled = name.isNotBlank()) { Text("Rename") }
            },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { project ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete “${project.name}”?") },
            text = { Text("This removes the project and its edits from this app. The photo in your gallery is not touched.") },
            confirmButton = {
                TextButton({ model.delete(project.id); deleting = null }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun EmptyLibrary() {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().padding(Space.xl),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(88.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(AppIcons.Photo, null, Modifier.size(36.dp), tint = colors.onPrimaryContainer)
        }
        Text("No photos yet", Modifier.padding(top = Space.l), style = MaterialTheme.typography.titleLarge)
        Text(
            "Import a JPEG or PNG you have taken to start editing. Your original is never changed.",
            Modifier.padding(top = Space.s),
            textAlign = TextAlign.Center,
            color = colors.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectTile(project: Project, thumbnailVersion: Int, onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val thumbnail by produceState<ImageBitmap?>(null, project.id, thumbnailVersion) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(project.thumbnail.path)?.asImageBitmap() }
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.small)
            .background(LocalCanvasColor.current)
            .combinedClickable(
                onClickLabel = "Edit ${project.name}",
                role = Role.Button,
                onLongClickLabel = "Options",
                onLongClick = { menu = true },
                onClick = onOpen,
            ),
    ) {
        thumbnail?.let {
            Image(it, project.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Box(Modifier.align(Alignment.TopEnd)) {
            // A dark disc keeps the dots readable over any photo.
            IconButton({ menu = true }) {
                Box(Modifier.size(28.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(AppIcons.More, "Options for ${project.name}", Modifier.size(18.dp), tint = Color.White)
                }
            }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
            }
        }
    }
}
