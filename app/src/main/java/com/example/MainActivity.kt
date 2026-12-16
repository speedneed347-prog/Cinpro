package com.example

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.camera.CameraScreen
import com.example.ui.compatibility.HardwareCompatibilityScreen
import com.example.ui.gallery.MediaGalleryScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.CineProTheme
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable object CameraRoute
@Serializable object GalleryRoute
@Serializable object SettingsRoute
@Serializable object CompatibilityRoute

class MainActivity : ComponentActivity() {

    private var volumeKeyHandler: (() -> Boolean)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CineProTheme {
                val navController = rememberNavController()
                val cameraVm: CineProViewModel = viewModel()
                val galleryVm: GalleryViewModel = viewModel()
                val prefs by cameraVm.appPreferences.collectAsStateWithLifecycle()

                volumeKeyHandler = { cameraVm.handleVolumeKeyPressed() }

                val localizedConfig = remember(prefs.language) {
                    val targetLocale = Locale.forLanguageTag(prefs.language.tag)
                    Locale.setDefault(targetLocale)
                    Configuration(resources.configuration).apply {
                        setLocale(targetLocale)
                        setLayoutDirection(targetLocale)
                    }.also { cfg ->
                        @Suppress("DEPRECATION")
                        resources.updateConfiguration(cfg, resources.displayMetrics)
                    }
                }

                LaunchedEffect(prefs.keepScreenOn) {
                    if (prefs.keepScreenOn) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }

                LaunchedEffect(prefs.orientationLocked) {
                    requestedOrientation = if (prefs.orientationLocked) {
                        ActivityInfo.SCREEN_ORIENTATION_LOCKED
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }

                CompositionLocalProvider(LocalConfiguration provides localizedConfig) {
                    NavHost(
                        navController = navController,
                        startDestination = CameraRoute
                    ) {
                        composable<CameraRoute> {
                            CameraScreen(
                                viewModel = cameraVm,
                                onNavigateGallery = { navController.navigate(GalleryRoute) },
                                onNavigateSettings = { navController.navigate(SettingsRoute) },
                                onNavigateCompatibility = { navController.navigate(CompatibilityRoute) }
                            )
                        }
                        composable<GalleryRoute> {
                            MediaGalleryScreen(
                                viewModel = galleryVm,
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable<SettingsRoute> {
                            SettingsScreen(
                                viewModel = cameraVm,
                                onOpenCompatibilityReport = { navController.navigate(CompatibilityRoute) },
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable<CompatibilityRoute> {
                            HardwareCompatibilityScreen(
                                viewModel = cameraVm,
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (volumeKeyHandler?.invoke() == true) {
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}
