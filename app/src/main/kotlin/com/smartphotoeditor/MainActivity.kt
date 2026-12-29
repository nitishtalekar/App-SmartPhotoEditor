package com.smartphotoeditor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.smartphotoeditor.data.ThemeMode
import com.smartphotoeditor.editor.EditorScreen
import com.smartphotoeditor.editor.EditorViewModel
import com.smartphotoeditor.export.ExportViewModel
import com.smartphotoeditor.home.HomeScreen
import com.smartphotoeditor.home.HomeViewModel
import com.smartphotoeditor.settings.SettingsScreen
import com.smartphotoeditor.ui.PhotoEditorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as PhotoEditorApp).container
        setContent {
            val preferences by container.preferences.preferences.collectAsStateWithLifecycle(initialValue = null)
            val current = preferences ?: return@setContent
            val dark = when (current.theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            DisposableEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            PhotoEditorTheme(dark) {
                Surface(color = MaterialTheme.colorScheme.background) { AppNavigation(container) }
            }
        }
    }
}

@Composable
private fun AppNavigation(container: AppContainer) {
    val navigation = rememberNavController()
    val context = LocalContext.current.applicationContext
    NavHost(navigation, startDestination = "home") {
        composable("home") {
            val model = viewModel<HomeViewModel>(factory = remember {
                viewModelFactory { initializer { HomeViewModel(container) } }
            })
            HomeScreen(
                model,
                onOpen = { navigation.navigate("editor/$it") { launchSingleTop = true } },
                onSettings = { navigation.navigate("settings") { launchSingleTop = true } },
            )
        }
        composable("editor/{id}") { entry ->
            val id = requireNotNull(entry.arguments?.getString("id"))
            val model = viewModel<EditorViewModel>(factory = remember {
                viewModelFactory { initializer { EditorViewModel(id, container) } }
            })
            val export = viewModel<ExportViewModel>(factory = remember {
                viewModelFactory { initializer { ExportViewModel(container, context) } }
            })
            EditorScreen(model, export, onBack = { navigation.popBackStack("home", inclusive = false) })
        }
        composable("settings") {
            SettingsScreen(container.preferences, onBack = { navigation.popBackStack("home", inclusive = false) })
        }
    }
}
