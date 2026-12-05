package com.bambusnaptap

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.bambusnaptap.ui.BambuSnapTapApp
import com.bambusnaptap.ui.theme.BambuSnapTapTheme

class MainActivity : ComponentActivity() {

    private lateinit var appContainer: AppContainer
    private var hasCameraPermission by mutableStateOf(false)
    private var isCameraPermissionPermanentlyDenied by mutableStateOf(false)
    private var hasPromptedCameraPermission = false

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        hasPromptedCameraPermission = true
        isCameraPermissionPermanentlyDenied = !granted &&
            !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )

        // Bug #1 Fix: Use process-wide singleton AppContainer from BambuSnapTapApplication
        appContainer = (application as BambuSnapTapApplication).appContainer
        hasCameraPermission = checkCameraPermission()
        hasPromptedCameraPermission = savedInstanceState?.getBoolean(KEY_PROMPTED_CAMERA, false) ?: false
        isCameraPermissionPermanentlyDenied = savedInstanceState?.getBoolean(KEY_PERM_DENIED, false) ?: false

        // Bug #1 Fix: Only auto-prompt camera permission on fresh launch, not on configuration change
        if (savedInstanceState == null && !hasCameraPermission) {
            hasPromptedCameraPermission = true
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }

        setContent {
            val isSystemDark = isSystemInDarkTheme()
            var isImmersiveDarkChrome by remember { mutableStateOf(true) }

            // Bug #6 Fix: Sync status/navigation bar icon polarity dynamically across
            // full-bleed dark camera ("一拍") and Light/Dark HarmonyOS pages.
            LaunchedEffect(isSystemDark, isImmersiveDarkChrome) {
                val useDarkIconsOnLightBar = !isSystemDark && !isImmersiveDarkChrome
                val statusStyle = if (useDarkIconsOnLightBar) {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                } else {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                }
                val navStyle = if (useDarkIconsOnLightBar) {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                } else {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = statusStyle,
                    navigationBarStyle = navStyle,
                )
            }

            BambuSnapTapTheme(darkTheme = isSystemDark) {
                BambuSnapTapApp(
                    container = appContainer,
                    activity = this,
                    hasCameraPermission = hasCameraPermission,
                    isCameraPermissionPermanentlyDenied = isCameraPermissionPermanentlyDenied,
                    onRequestCameraPermission = {
                        hasPromptedCameraPermission = true
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    },
                    onOpenAppSettings = ::openAppSettings,
                    onImmersiveDarkChromeChanged = { darkChrome ->
                        isImmersiveDarkChrome = darkChrome
                    },
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_PROMPTED_CAMERA, hasPromptedCameraPermission)
        outState.putBoolean(KEY_PERM_DENIED, isCameraPermissionPermanentlyDenied)
    }

    override fun onResume() {
        super.onResume()
        hasCameraPermission = checkCameraPermission()
        if (hasCameraPermission) {
            isCameraPermissionPermanentlyDenied = false
        } else if (hasPromptedCameraPermission) {
            isCameraPermissionPermanentlyDenied =
                !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA)
        }
    }

    private fun checkCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun openAppSettings() {
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null),
                ),
            )
        }
    }

    companion object {
        private const val KEY_PROMPTED_CAMERA = "prompted_camera_perm"
        private const val KEY_PERM_DENIED = "perm_denied_camera"
    }
}
