package com.smartphotoeditor

import android.app.Application
import android.util.Log
import com.smartphotoeditor.analysis.AnalysisRepository
import com.smartphotoeditor.data.PreferencesRepository
import com.smartphotoeditor.data.PresetStore
import com.smartphotoeditor.data.ProjectRepository
import com.smartphotoeditor.data.SuggestionStore
import com.smartphotoeditor.export.PhotoExporter
import com.smartphotoeditor.imaging.PhotoImporter

/** Manual dependency wiring: the graph is small enough not to need a DI framework. */
class AppContainer(application: Application) {
    val projects = ProjectRepository(application)
    val preferences = PreferencesRepository(application)
    val importer = PhotoImporter(application)
    val exporter = PhotoExporter(application)
    val suggestions = SuggestionStore()
    val saver = ProjectSaver(projects, suggestions)
    val analysis = AnalysisRepository()
    val presets = PresetStore(application)
}

class PhotoEditorApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        Log.i("PhotoEditor", "Starting")
        container = AppContainer(this)
    }
}
