package com.example

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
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
import java.util.function.Consumer

class MainActivity : ComponentActivity() {

    private val viewModel: SwitcherViewModel by viewModels()

    private var blurEnabledListener: Consumer<Boolean>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureRealWindowBlur()

        val preferredActivePackage = intent?.getStringExtra(EXTRA_ACTIVE_PACKAGE)
        if (savedInstanceState == null && !preferredActivePackage.isNullOrBlank()) {
            viewModel.refreshApps(preferredActivePackage)
        }

        setContent {
            TvSwitcherTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()

                LaunchedEffect(uiState.shouldFinishActivity) {
                    if (uiState.shouldFinishActivity) {
                        clearRealWindowBlur()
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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        configureRealWindowBlur()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val listener = Consumer<Boolean> { enabled ->
                    viewModel.setCrossWindowBlurEnabled(enabled)
                    if (enabled) {
                        applyWindowBlurAttributes()
                    }
                }
                blurEnabledListener = listener
                windowManager.addCrossWindowBlurEnabledListener(listener)
                val currentlyEnabled = windowManager.isCrossWindowBlurEnabled
                viewModel.setCrossWindowBlurEnabled(currentlyEnabled)
            }
        } else {
            viewModel.setCrossWindowBlurEnabled(false)
        }
    }

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            blurEnabledListener?.let { listener ->
                runCatching { windowManager.removeCrossWindowBlurEnabledListener(listener) }
            }
            blurEnabledListener = null
        }
        super.onDetachedFromWindow()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissionsAndMemory()
    }

    private fun configureRealWindowBlur() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val supported = windowManager.isCrossWindowBlurEnabled
                viewModel.setCrossWindowBlurEnabled(supported)
                applyWindowBlurAttributes()
            }
        } else {
            viewModel.setCrossWindowBlurEnabled(false)
        }
    }

    private fun applyWindowBlurAttributes() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = BLUR_RADIUS_PX
                }
                window.setBackgroundBlurRadius(BLUR_RADIUS_PX)
            }
        }
    }

    private fun clearRealWindowBlur() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = 0
                }
                window.setBackgroundBlurRadius(0)
            }
        }
    }

    companion object {
        const val EXTRA_ACTIVE_PACKAGE = "extra_active_package"
        private const val BLUR_RADIUS_PX = 40
    }
}
