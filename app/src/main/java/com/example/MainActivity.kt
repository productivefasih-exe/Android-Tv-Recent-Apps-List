package com.example

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.SwitcherScreen
import com.example.ui.SwitcherViewModel
import com.example.ui.theme.TvSwitcherTheme

class MainActivity : ComponentActivity() {

    private val viewModel: SwitcherViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureStaticWindowBlur()

        val preferredActivePackage = intent?.getStringExtra(EXTRA_ACTIVE_PACKAGE)
        if (savedInstanceState == null && !preferredActivePackage.isNullOrBlank()) {
            viewModel.refreshApps(preferredActivePackage)
        }

        setContent {
            TvSwitcherTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()

                LaunchedEffect(uiState.shouldFinishActivity) {
                    if (uiState.shouldFinishActivity) {
                        clearStaticWindowBlur()
                        finish()
                        @Suppress("DEPRECATION")
                        overridePendingTransition(0, 0)
                    }
                }

                SwitcherScreen(
                    uiState = uiState,
                    physics = viewModel.physics,
                    onDpadLeft = viewModel::onDpadLeft,
                    onDpadRight = viewModel::onDpadRight,
                    onDpadUp = viewModel::onDpadUp,
                    onDpadDown = viewModel::onDpadDown,
                    onSelectDown = viewModel::onSelectDown,
                    onSelectUp = viewModel::onSelectUp,
                    onBack = viewModel::onBackPressed,
                    onCardClick = viewModel::onCardClicked,
                    onTrashClick = viewModel::onTrashClicked
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissionsAndMemory()
    }

    private fun configureStaticWindowBlur() {
        // On API 31+ (Android TV 12–14), apply a one-shot static cross-window blur
        // when supported by SurfaceFlinger; zero per-frame blur updates.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                if (windowManager.isCrossWindowBlurEnabled) {
                    window.setBackgroundBlurRadius(48)
                }
            }
        }
    }

    private fun clearStaticWindowBlur() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                window.setBackgroundBlurRadius(0)
            }
        }
    }

    companion object {
        const val EXTRA_ACTIVE_PACKAGE = "extra_active_package"
    }
}
