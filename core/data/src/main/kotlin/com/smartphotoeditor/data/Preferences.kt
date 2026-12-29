package com.smartphotoeditor.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smartphotoeditor.model.ImageFormat
import com.smartphotoeditor.model.MetadataPolicy
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

/** [exportLongEdge] 0 means original resolution. */
data class AppPreferences(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val exportFormat: ImageFormat = ImageFormat.JPEG,
    val jpegQuality: Int = 92,
    val exportLongEdge: Int = 0,
    val metadata: MetadataPolicy = MetadataPolicy.KEEP_WITHOUT_LOCATION,
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("settings")

class PreferencesRepository(context: Context) {
    private val store = context.applicationContext.dataStore

    private val theme = stringPreferencesKey("theme")
    private val format = stringPreferencesKey("export_format")
    private val quality = intPreferencesKey("jpeg_quality")
    private val longEdge = intPreferencesKey("export_long_edge")
    private val metadata = stringPreferencesKey("metadata")

    val preferences: Flow<AppPreferences> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map(::read)

    suspend fun update(change: (AppPreferences) -> AppPreferences) {
        store.edit { values ->
            val next = change(read(values))
            values[theme] = next.theme.name
            values[format] = next.exportFormat.name
            values[quality] = next.jpegQuality
            values[longEdge] = next.exportLongEdge
            values[metadata] = next.metadata.name
        }
    }

    private fun read(values: Preferences): AppPreferences {
        val defaults = AppPreferences()
        return AppPreferences(
            theme = ThemeMode.entries.find { it.name == values[theme] } ?: defaults.theme,
            exportFormat = ImageFormat.entries.find { it.name == values[format] } ?: defaults.exportFormat,
            jpegQuality = values[quality]?.coerceIn(1, 100) ?: defaults.jpegQuality,
            exportLongEdge = values[longEdge] ?: defaults.exportLongEdge,
            metadata = MetadataPolicy.entries.find { it.name == values[metadata] } ?: defaults.metadata,
        )
    }
}
