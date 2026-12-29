package com.smartphotoeditor.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartphotoeditor.AppContainer
import com.smartphotoeditor.data.AppPreferences
import com.smartphotoeditor.data.Project
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.ExportSpec
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ExportStatus {
    data object Idle : ExportStatus
    data object Working : ExportStatus
    data object Saved : ExportStatus
    data class Failed(val message: String) : ExportStatus
}

/** [context] must be the application context. */
class ExportViewModel(private val app: AppContainer, private val context: Context) : ViewModel() {
    val status = MutableStateFlow<ExportStatus>(ExportStatus.Idle)

    private val shares = Channel<Intent>(Channel.BUFFERED)
    val shareRequests = shares.receiveAsFlow()

    private var job: Job? = null

    suspend fun defaults(): AppPreferences = app.preferences.preferences.first()

    fun save(project: Project, edit: EditState, spec: ExportSpec) = run(project, edit, spec) { file ->
        app.exporter.saveToGallery(file, spec.format)
        status.value = ExportStatus.Saved
    }

    fun share(project: Project, edit: EditState, spec: ExportSpec) = run(project, edit, spec) { file ->
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(spec.format.mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(file.name, uri)
        status.value = ExportStatus.Idle
        shares.send(Intent.createChooser(send, "Share photo"))
    }

    fun cancel() {
        job?.cancel()
        status.value = ExportStatus.Idle
    }

    fun permissionDenied() {
        status.value = ExportStatus.Failed("Storage permission is needed to save on this Android version.")
    }

    private fun run(project: Project, edit: EditState, spec: ExportSpec, deliver: suspend (java.io.File) -> Unit) {
        if (status.value == ExportStatus.Working) return
        status.value = ExportStatus.Working
        job = viewModelScope.launch {
            try {
                val source = withContext(Dispatchers.IO) { PhotoSource.open(project.original) }
                deliver(app.exporter.export(source, edit, spec))
            } catch (e: IOException) {
                status.value = ExportStatus.Failed(e.message ?: "The export failed.")
            } catch (e: IllegalStateException) {
                android.util.Log.e("Export", "Rendering failed", e)
                status.value = ExportStatus.Failed("Rendering failed. Try a smaller size.")
            } catch (e: SecurityException) {
                status.value = ExportStatus.Failed("Permission to save was refused.")
            } catch (e: OutOfMemoryError) {
                status.value = ExportStatus.Failed("Not enough memory at this size. Try a smaller size.")
            }
        }
    }
}
