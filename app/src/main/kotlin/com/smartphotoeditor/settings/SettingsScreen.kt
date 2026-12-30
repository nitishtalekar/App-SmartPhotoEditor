package com.smartphotoeditor.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartphotoeditor.BuildConfig
import com.smartphotoeditor.data.AppPreferences
import com.smartphotoeditor.data.PreferencesRepository
import com.smartphotoeditor.data.ThemeMode
import com.smartphotoeditor.export.EXPORT_SIZES
import com.smartphotoeditor.export.sizeLabel
import com.smartphotoeditor.model.ImageFormat
import com.smartphotoeditor.model.MetadataPolicy
import com.smartphotoeditor.ui.AppIconButton
import com.smartphotoeditor.ui.AppIcons
import com.smartphotoeditor.ui.AppSlider
import com.smartphotoeditor.ui.Segmented
import com.smartphotoeditor.ui.Space
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(repository: PreferencesRepository, onBack: () -> Unit) {
    val preferences by repository.preferences.collectAsStateWithLifecycle(initialValue = AppPreferences())
    val scope = rememberCoroutineScope()
    var licences by remember { mutableStateOf(false) }
    fun update(change: (AppPreferences) -> AppPreferences) {
        scope.launch { repository.update(change) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("Settings") },
                navigationIcon = { AppIconButton(AppIcons.Back, "Back", onBack) },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(Space.m),
            verticalArrangement = Arrangement.spacedBy(Space.l),
        ) {
            Group("Appearance") {
                Segmented(ThemeMode.entries, preferences.theme, { it.label }, { t -> update { it.copy(theme = t) } }, Modifier.fillMaxWidth())

            }
            Group("Export defaults") {
                Segmented(ImageFormat.entries, preferences.exportFormat, { it.label }, { f -> update { it.copy(exportFormat = f) } }, Modifier.fillMaxWidth())
                Column {
                    Text("JPEG quality ${preferences.jpegQuality}")
                    AppSlider(
                        preferences.jpegQuality.toFloat(),
                        { q -> update { it.copy(jpegQuality = q.toInt()) } },
                        valueRange = 60f..100f,
                    )
            }
            Segmented(EXPORT_SIZES, preferences.exportLongEdge, ::sizeLabel, { s -> update { it.copy(exportLongEdge = s) } }, Modifier.fillMaxWidth())
            Column {
                Text("Photo information", style = MaterialTheme.typography.labelLarge)
                MetadataPolicy.entries.forEach { policy ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(policy == preferences.metadata, role = Role.RadioButton) { update { it.copy(metadata = policy) } },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(policy == preferences.metadata, onClick = null)
                        Text(policy.label, Modifier.padding(start = Space.s))
                    }
                }
            }

            }
            Group("About") {
                Text("Photo Editor ${BuildConfig.VERSION_NAME}")
                Text(
                    "Everything happens on this device. The app has no internet permission, no accounts, no ads and no tracking.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton({ licences = true }) { Text("Open source licences") }
            }
        }
    }
    if (licences) {
        val context = LocalContext.current
        val text = remember { context.assets.open("licenses.txt").bufferedReader().use { it.readText() } }
        AlertDialog(
            onDismissRequest = { licences = false },
            title = { Text("Open source licences") },
            text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton({ licences = false }) { Text("Close") } },
        )
    }
}

/** A heading over a rounded block of related settings. */
@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Text(title, Modifier.padding(start = Space.xs).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.large).padding(Space.m),
            verticalArrangement = Arrangement.spacedBy(Space.m),
            content = content,
        )
    }
}
