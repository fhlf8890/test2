package com.example

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.example.service.SamsungRpcTileService
import com.example.ui.SamRpcScreen
import com.example.ui.SamRpcViewModel
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {

    private val viewModel: SamRpcViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            viewModel.showFeedback(getString(R.string.notification_permission_hint))
        }
        viewModel.onTogglePower()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            MyApplicationTheme {
                SamRpcScreen(
                    viewModel = viewModel,
                    onRequestPowerToggle = ::handlePowerToggleRequest,
                    onRequestAddTile = ::requestAddQuickSettingsTile,
                    onRequestUsageAccess = ::openUsageAccessSettings,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshUsageAccess()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_SETTINGS, false) == true) {
            viewModel.openTokenSheet()
            intent.removeExtra(EXTRA_OPEN_SETTINGS)
        }
    }

    private fun handlePowerToggleRequest() {
        val isRunning = viewModel.runtimeState.value.isRunningOrConnecting
        val hasToken = viewModel.config.value.hasToken

        if (!isRunning && hasToken && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        viewModel.onTogglePower()
    }

    private fun openUsageAccessSettings() {
        val specificIntent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        val fallbackIntent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        try {
            startActivity(specificIntent)
        } catch (_: Exception) {
            try {
                startActivity(fallbackIntent)
            } catch (_: Exception) {
                viewModel.showFeedback(getString(R.string.game_detect_permission_hint))
            }
        }
    }

    private fun requestAddQuickSettingsTile() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val statusBarManager = getSystemService(StatusBarManager::class.java)
            if (statusBarManager != null) {
                statusBarManager.requestAddTileService(
                    ComponentName(this, SamsungRpcTileService::class.java),
                    getString(R.string.qs_tile_label),
                    Icon.createWithResource(this, R.drawable.ic_tile_rpc),
                    mainExecutor,
                ) { resultCode ->
                    val message = when (resultCode) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                            getString(R.string.qs_added_message)
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                            getString(R.string.qs_already_added_message)
                        else -> getString(R.string.qs_add_manual_hint)
                    }
                    viewModel.showFeedback(message)
                }
                return
            }
        }
        viewModel.showFeedback(getString(R.string.qs_add_manual_hint))
    }

    companion object {
        const val EXTRA_OPEN_SETTINGS = "extra_open_settings"
    }
}
