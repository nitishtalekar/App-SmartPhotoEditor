package com.smartphotoeditor.export

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartphotoeditor.data.Project
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.ExportSpec
import com.smartphotoeditor.model.ImageFormat
import com.smartphotoeditor.model.MetadataPolicy
import com.smartphotoeditor.model.PixelSize
import com.smartphotoeditor.ui.Segmented
import com.smartphotoeditor.ui.Space

/** 0 stands for original resolution. */
val EXPORT_SIZES = listOf(0, 4096, 2048, 1080)

fun sizeLabel(longEdge: Int) = if (longEdge == 0) "Original" else "$longEdge px"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(model: ExportViewModel, project: Project, edit: EditState, upright: PixelSize, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val status by model.status.collectAsStateWithLifecycle()
    var spec by remember { mutableStateOf<ExportSpec?>(null) }

    LaunchedEffect(Unit) {
        val d = model.defaults()
        spec = ExportSpec(
            d.exportFormat, d.jpegQuality, d.exportLongEdge.takeIf { it > 0 }, d.metadata, "${project.name}-edited",
        )
    }
    LaunchedEffect(model) { model.shareRequests.collect { context.startActivity(it) } }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val current = spec
        if (granted && current != null) model.save(project, edit, current) else model.permissionDenied()
    }

    val close = {
        model.cancel()
        onDismiss()
    }

    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val current = spec ?: return@ModalBottomSheet
        val working = status == ExportStatus.Working
        val full = edit.geometry.outputSize(upright)
        val size = current.longEdge?.let(full::fitLongEdge) ?: full
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding()
                .padding(start = Space.l, end = Space.l, bottom = Space.l),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Text("Export", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                current.fileName, { spec = current.copy(fileName = it) },
                Modifier.fillMaxWidth(), label = { Text("File name") }, singleLine = true,
                suffix = { Text(".${current.format.extension}") },
            )
            Segmented(ImageFormat.entries, current.format, { it.label }, { spec = current.copy(format = it) }, Modifier.fillMaxWidth())
            if (current.format == ImageFormat.JPEG) {
                Column {
                    Text("Quality ${current.jpegQuality}", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        current.jpegQuality.toFloat(), { spec = current.copy(jpegQuality = it.toInt()) }, valueRange = 60f..100f,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Segmented(EXPORT_SIZES, current.longEdge ?: 0, ::sizeLabel, { spec = current.copy(longEdge = it.takeIf { v -> v > 0 }) }, Modifier.fillMaxWidth())
                Text(
                    "${size.width} × ${size.height} pixels",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column {
                Text("Photo information", style = MaterialTheme.typography.titleMedium)
                MetadataPolicy.entries.forEach { policy ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(policy == current.metadata, role = Role.RadioButton) { spec = current.copy(metadata = policy) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(policy == current.metadata, onClick = null)
                        Text(policy.label, Modifier.padding(start = Space.s))
                    }
                }
            }
            when (val s = status) {
                is ExportStatus.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error)
                ExportStatus.Saved -> Text("Saved to Pictures/${PhotoExporter.ALBUM}.", color = MaterialTheme.colorScheme.primary)
                ExportStatus.Working -> Column {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    TextButton(model::cancel) { Text("Cancel export") }
                }
                ExportStatus.Idle -> Unit
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                OutlinedButton(
                    { model.share(project, edit, current) }, Modifier.weight(1f), enabled = !working,
                    shape = MaterialTheme.shapes.medium,
                ) { Text("Share") }
                Button(
                    {
                        val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                            PackageManager.PERMISSION_GRANTED
                        if (needsPermission) permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        else model.save(project, edit, current)
                    },
                    Modifier.weight(1f), enabled = !working, shape = MaterialTheme.shapes.medium,
                ) { Text("Save to device") }
            }
        }
    }
}
