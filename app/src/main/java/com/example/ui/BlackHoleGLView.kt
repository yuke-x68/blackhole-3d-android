package com.example.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.Build
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.config.JetActivityMode
import com.example.config.QualityMode
import com.example.config.SimulationConfig
import com.example.config.SimulationPresetId
import com.example.core.BlackHoleRenderer
import com.example.core.BlueberryTapDetector
import com.example.core.BlueberryTapResult
import com.example.core.KidSafeCamera
import com.example.core.RenderTelemetry
import kotlin.math.hypot
import kotlin.math.min

/**
 * Dedicated OpenGL ES 3.0 EGL14 render thread attached to a TextureView's SurfaceTexture.
 *
 * Using TextureView + EGL14 instead of SurfaceView/GLSurfaceView completely avoids
 * Android 14-16 SurfaceSyncGroup 1000ms timeouts during shader compilation, immersive
 * system-bar transitions, and Compose layout passes, while preserving full GPU-accelerated
 * OpenGL ES 3.0 raymarching performance.
 */
private class EglRenderThread(
    private val surfaceTexture: SurfaceTexture,
    private val renderer: BlackHoleRenderer,
    initialWidth: Int,
    initialHeight: Int,
) : Thread("BlackHoleGLThread") {

    private val stateLock = Object()
    private var width: Int = initialWidth.coerceAtLeast(1)
    private var height: Int = initialHeight.coerceAtLeast(1)
    private var sizeChanged: Boolean = true
    private var paused: Boolean = false
    private var shouldExit: Boolean = false

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    fun onResize(newWidth: Int, newHeight: Int) {
        synchronized(stateLock) {
            width = newWidth.coerceAtLeast(1)
            height = newHeight.coerceAtLeast(1)
            sizeChanged = true
            stateLock.notifyAll()
        }
    }

    fun setPaused(isPaused: Boolean) {
        synchronized(stateLock) {
            paused = isPaused
            stateLock.notifyAll()
        }
    }

    fun requestExitAndWait() {
        synchronized(stateLock) {
            shouldExit = true
            paused = false
            stateLock.notifyAll()
        }
        try {
            join(400L)
        } catch (_: InterruptedException) {
            currentThread().interrupt()
        }
    }

    override fun run() {
        if (!initEgl()) {
            Log.e(TAG, "Failed to initialize EGL14 OpenGL ES 3.0 context.")
            releaseEgl()
            return
        }

        try {
            renderer.onSurfaceCreated(null, null)
            var nextFrameDeadlineNanos = 0L

            while (true) {
                var drawWidth = 1
                var drawHeight = 1
                var needsResize = false
                var wasPaused = false

                synchronized(stateLock) {
                    while (paused && !shouldExit) {
                        wasPaused = true
                        try {
                            stateLock.wait()
                        } catch (_: InterruptedException) {
                            shouldExit = true
                            break
                        }
                    }
                    if (shouldExit) break
                    drawWidth = width
                    drawHeight = height
                    needsResize = sizeChanged
                    sizeChanged = false
                }

                if (wasPaused || nextFrameDeadlineNanos == 0L) {
                    nextFrameDeadlineNanos = System.nanoTime() + TARGET_FRAME_NANOS
                } else {
                    val remainingNanos = nextFrameDeadlineNanos - System.nanoTime()
                    if (remainingNanos > 400_000L) {
                        val sleepMs = remainingNanos / 1_000_000L
                        val sleepNs = (remainingNanos % 1_000_000L).toInt()
                        synchronized(stateLock) {
                            if (!shouldExit && !paused) {
                                try {
                                    stateLock.wait(sleepMs, sleepNs)
                                } catch (_: InterruptedException) {
                                    shouldExit = true
                                }
                            }
                        }
                        if (shouldExit) break
                    }
                    val frameStartNanos = System.nanoTime()
                    nextFrameDeadlineNanos = if (remainingNanos > 0L) {
                        nextFrameDeadlineNanos + TARGET_FRAME_NANOS
                    } else {
                        frameStartNanos + TARGET_FRAME_NANOS
                    }
                }

                if (needsResize) {
                    renderer.onSurfaceChanged(null, drawWidth, drawHeight)
                }

                renderer.onDrawFrame(null)

                if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
                    val err = EGL14.eglGetError()
                    if (err == EGL14.EGL_CONTEXT_LOST) {
                        Log.w(TAG, "EGL context lost; stopping render loop for recreation.")
                        break
                    }
                }
            }
        } finally {
            renderer.onSurfaceDestroyed()
            releaseEgl()
        }
    }

    private fun initEgl(): Boolean {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return false

        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) return false

        val config = chooseEglConfig(EGLExt.EGL_OPENGL_ES3_BIT_KHR)
            ?: chooseEglConfig(EGL14.EGL_OPENGL_ES2_BIT)
            ?: return false

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL14.EGL_NONE,
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) return false

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, surfaceTexture, surfaceAttribs, 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE) return false

        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return false
        EGL14.eglSwapInterval(eglDisplay, 1)
        return true
    }

    private fun chooseEglConfig(renderableType: Int): EGLConfig? {
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, renderableType,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        val ok = EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, numConfigs, 0)
        return if (ok && numConfigs[0] > 0) configs[0] else null
    }

    private fun releaseEgl() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }

    companion object {
        private const val TAG = "EglRenderThread"
        private const val TARGET_FRAME_NANOS = 16_666_667L // 60.0 FPS ceiling
    }
}

/**
 * Custom TextureView implementing zero-latency kid-safe touch controls directly on MotionEvent:
 * - 1-finger drag: orbit around Black Hole
 * - 2-finger pinch: radial zoom within strict limits
 * - 3+ fingers: safe guard (ignores erratic palm slaps without camera jump)
 * - Clean transitions between 2 fingers and 1 finger (prevents sudden snapping)
 */
@SuppressLint("ViewConstructor")
private class BlackHoleTextureView(
    context: Context,
    private val camera: KidSafeCamera,
    private val renderer: BlackHoleRenderer,
    private val onBlueberryHint: (Int, Float) -> Unit,
    private val onToggleBlueberryMode: () -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {

    private var renderThread: EglRenderThread? = null
    private var isLifecyclePaused: Boolean = false

    private val blueberryTapDetector = BlueberryTapDetector()
    private val displayDensity: Float = context.resources.displayMetrics.density.coerceAtLeast(1f)

    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var lastTouchX: Float = 0f
    private var lastTouchY: Float = 0f
    private var previousPinchSpan: Float = 0f
    private var isPinching: Boolean = false
    private var isMultiTouchGuarded: Boolean = false

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun resetBlueberryTapStreak() {
        blueberryTapDetector.reset()
    }

    fun onHostPause() {
        isLifecyclePaused = true
        renderThread?.setPaused(true)
    }

    fun onHostResume() {
        isLifecyclePaused = false
        renderThread?.setPaused(false)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        renderThread?.requestExitAndWait()
        val thread = EglRenderThread(surface, renderer, width, height)
        thread.setPaused(isLifecyclePaused)
        renderThread = thread
        thread.start()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        renderThread?.onResize(width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        renderThread?.requestExitAndWait()
        renderThread = null
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pointerCount = event.pointerCount
        parent?.requestDisallowInterceptTouchEvent(true)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPinching = false
                isMultiTouchGuarded = false
                activePointerId = event.getPointerId(0)
                lastTouchX = event.x
                lastTouchY = event.y
                blueberryTapDetector.onDown(event.x, event.y, event.eventTime)
                camera.setTouchActive(true)
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                blueberryTapDetector.onMultiTouchOrCancel()
                if (pointerCount == 2) {
                    isPinching = true
                    isMultiTouchGuarded = false
                    previousPinchSpan = computePinchSpan(event)
                } else if (pointerCount >= 3) {
                    isPinching = false
                    isMultiTouchGuarded = true
                    camera.onMultiTouchGuard()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (pointerCount >= 3 || isMultiTouchGuarded) {
                    blueberryTapDetector.onMultiTouchOrCancel()
                    camera.onMultiTouchGuard()
                    return true
                }

                if (pointerCount == 2 && isPinching) {
                    blueberryTapDetector.onMultiTouchOrCancel()
                    val span = computePinchSpan(event)
                    if (previousPinchSpan > 12f && span > 12f) {
                        val scaleFactor = span / previousPinchSpan
                        camera.onPinchZoom(scaleFactor)
                    }
                    previousPinchSpan = span
                    return true
                }

                if (pointerCount == 1 && !isPinching) {
                    val index = event.findPointerIndex(activePointerId)
                    if (index != -1) {
                        val x = event.getX(index)
                        val y = event.getY(index)
                        val dx = x - lastTouchX
                        val dy = y - lastTouchY
                        lastTouchX = x
                        lastTouchY = y
                        blueberryTapDetector.onMove(x, y, displayDensity)
                        val minDim = min(width, height).toFloat().coerceAtLeast(1f)
                        camera.onOrbitDrag(dx, dy, minDim)
                    }
                    return true
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                blueberryTapDetector.onMultiTouchOrCancel()
                val remaining = pointerCount - 1
                if (remaining < 3) {
                    isMultiTouchGuarded = false
                }
                if (remaining == 1) {
                    val liftedIndex = event.actionIndex
                    val newIndex = if (liftedIndex == 0) 1 else 0
                    if (newIndex < pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                        lastTouchX = event.getX(newIndex)
                        lastTouchY = event.getY(newIndex)
                    }
                    isPinching = false
                } else if (remaining == 2) {
                    isPinching = true
                    previousPinchSpan = 0f
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!isPinching && !isMultiTouchGuarded && pointerCount == 1) {
                    when (
                        val result = blueberryTapDetector.onUp(
                            xPx = event.x,
                            yPx = event.y,
                            timestampMs = event.eventTime,
                            viewWidthPx = width,
                            viewHeightPx = height,
                            density = displayDensity,
                        )
                    ) {
                        is BlueberryTapResult.Hint -> {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onBlueberryHint(result.tapNumber, result.hintLevel)
                        }

                        BlueberryTapResult.Toggle -> {
                            val confirmHaptic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                HapticFeedbackConstants.CONFIRM
                            } else {
                                HapticFeedbackConstants.LONG_PRESS
                            }
                            performHapticFeedback(confirmHaptic)
                            onToggleBlueberryMode()
                        }

                        BlueberryTapResult.None -> Unit
                    }
                } else {
                    blueberryTapDetector.onMultiTouchOrCancel()
                }
                activePointerId = MotionEvent.INVALID_POINTER_ID
                isPinching = false
                isMultiTouchGuarded = false
                previousPinchSpan = 0f
                camera.setTouchActive(false)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                blueberryTapDetector.onMultiTouchOrCancel()
                activePointerId = MotionEvent.INVALID_POINTER_ID
                isPinching = false
                isMultiTouchGuarded = false
                previousPinchSpan = 0f
                camera.setTouchActive(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun computePinchSpan(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 0f
        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return hypot(dx.toDouble(), dy.toDouble()).toFloat()
    }
}

@Composable
fun BlackHoleGLView(
    camera: KidSafeCamera,
    uiState: SimulatorUiState,
    canvasContentDescription: String,
    onTelemetryUpdated: (RenderTelemetry) -> Unit,
    onBlueberryHint: (Int, Float) -> Unit,
    onToggleBlueberryMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val renderer = remember(context, camera) {
        BlackHoleRenderer(
            context = context.applicationContext,
            camera = camera,
            initialPreset = SimulationConfig.presetFor(uiState.activePreset),
            onTelemetryUpdate = onTelemetryUpdated,
        )
    }

    val textureView = remember(context, camera, renderer) {
        BlackHoleTextureView(
            context = context,
            camera = camera,
            renderer = renderer,
            onBlueberryHint = onBlueberryHint,
            onToggleBlueberryMode = onToggleBlueberryMode,
        )
    }

    LaunchedEffect(uiState.qualityMode) {
        renderer.setQualityMode(uiState.qualityMode)
    }

    LaunchedEffect(uiState.activePreset) {
        textureView.resetBlueberryTapStreak()
        renderer.setPreset(uiState.activePreset)
    }

    LaunchedEffect(uiState.jetActivityMode) {
        renderer.setJetActivityMode(uiState.jetActivityMode)
    }

    LaunchedEffect(uiState.companionStarType) {
        renderer.setCompanionStarType(uiState.companionStarType)
    }

    LaunchedEffect(uiState.lensBackgroundType) {
        renderer.setLensBackgroundType(uiState.lensBackgroundType)
    }

    LaunchedEffect(uiState.isGwOverlayEnabled) {
        renderer.setGwOverlayEnabled(uiState.isGwOverlayEnabled)
    }

    LaunchedEffect(uiState.binaryMode) {
        renderer.setBinaryMode(uiState.binaryMode)
    }

    LaunchedEffect(uiState.timeSpeedMode) {
        renderer.setTimeSpeedMode(uiState.timeSpeedMode)
    }

    LaunchedEffect(uiState.replayToken) {
        renderer.setReplayToken(uiState.replayToken)
    }

    LaunchedEffect(uiState.isBlueberryMode) {
        renderer.setBlueberryMode(uiState.isBlueberryMode)
    }

    var lastHandledBlueberryHintToken by remember { mutableIntStateOf(uiState.blueberryHintToken) }
    LaunchedEffect(uiState.blueberryHintToken) {
        if (uiState.blueberryHintToken > lastHandledBlueberryHintToken) {
            lastHandledBlueberryHintToken = uiState.blueberryHintToken
            renderer.triggerBlueberryHint(uiState.blueberryHintLevel)
        }
    }

    var lastHandledThrowToken by remember { mutableIntStateOf(uiState.throwStarToken) }
    LaunchedEffect(uiState.throwStarToken) {
        if (uiState.throwStarToken > lastHandledThrowToken) {
            lastHandledThrowToken = uiState.throwStarToken
            renderer.launchThrownStar()
        }
    }

    DisposableEffect(lifecycleOwner, textureView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> textureView.onHostResume()
                Lifecycle.Event.ON_PAUSE -> textureView.onHostPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            textureView.onHostPause()
        }
    }

    AndroidView(
        factory = { textureView },
        modifier = modifier
            .testTag("blackhole_gl_canvas")
            .semantics { contentDescription = canvasContentDescription },
    )
}
