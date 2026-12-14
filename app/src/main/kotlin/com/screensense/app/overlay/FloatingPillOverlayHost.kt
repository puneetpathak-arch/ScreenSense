package com.screensense.app.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.screensense.domain.action.ActionCommand
import com.screensense.domain.action.AttributedProposal
import com.screensense.ui.FloatingPillContent
import com.screensense.ui.ScreenSenseTheme

/**
 * WindowManager host for `FloatingPillContent` (ARCHITECTURE.md §4 L1).
 * Always posts mutations to the main thread and cleans up lifecycle cleanly on dismiss.
 */
class FloatingPillOverlayHost(
    private val context: Context
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentView: ComposeView? = null
    private var currentLifecycleOwner: OverlayLifecycleOwner? = null

    fun show(
        proposal: AttributedProposal,
        actions: List<ActionCommand> = emptyList(),
        showCloudFallbackPrompt: Boolean = false,
        onTryCloudClick: () -> Unit = {},
        onActionClick: (ActionCommand) -> Unit = {},
        onAddClick: () -> Unit,
        onMuteClick: () -> Unit,
        onDismissClick: () -> Unit
    ) {
        mainHandler.post {
            if (!Settings.canDrawOverlays(context)) return@post
            dismissInternal()

            val owner = OverlayLifecycleOwner().apply { onCreate() }
            val composeView = ComposeView(context).apply {
                setViewTreeLifecycleOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    ScreenSenseTheme {
                        FloatingPillContent(
                            proposal = proposal,
                            actions = actions,
                            showCloudFallbackPrompt = showCloudFallbackPrompt,
                            onTryCloudClick = {
                                dismissInternal()
                                onTryCloudClick()
                            },
                            onActionClick = { cmd ->
                                onActionClick(cmd)
                                dismissInternal()
                            },
                            onAddClick = {
                                onAddClick()
                                dismissInternal()
                            },
                            onMuteClick = {
                                dismissInternal()
                                onMuteClick()
                            },
                            onDismissClick = {
                                dismissInternal()
                                onDismissClick()
                            }
                        )
                    }
                }
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = 24
            }

            try {
                windowManager.addView(composeView, params)
                owner.onResume()
                currentView = composeView
                currentLifecycleOwner = owner
            } catch (_: Exception) {
                owner.onDestroy()
            }
        }
    }

    fun dismiss() {
        mainHandler.post { dismissInternal() }
    }

    private fun dismissInternal() {
        currentLifecycleOwner?.onDestroy()
        currentLifecycleOwner = null
        currentView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
                // Already detached
            }
        }
        currentView = null
    }

    private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)

        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry
            get() = savedStateController.savedStateRegistry

        fun onCreate() {
            savedStateController.performRestore(null)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }

        fun onResume() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun onDestroy() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
    }
}
