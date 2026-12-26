package com.ssvrdt.app.ar

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.google.ar.core.Anchor
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.ssvrdt.app.hand.HandState
import com.ssvrdt.app.hand.HandTrackingManager
import com.ssvrdt.app.model.MaterialType
import com.ssvrdt.app.model.ShapeType
import com.ssvrdt.app.model.ToolMode
import com.ssvrdt.app.physics.PhysicsBody
import com.ssvrdt.app.physics.PhysicsWorld
import com.ssvrdt.app.physics.PlaneCollider
import com.ssvrdt.app.physics.Vec3
import com.ssvrdt.app.settings.SettingsManager
import java.util.UUID
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs

data class ArStatusSnapshot(
    val trackingState: TrackingState,
    val failureReason: TrackingFailureReason,
    val planeCount: Int,
    val objectCount: Int,
    val fps: Int,
    val selectedBodyId: String?,
    val handDetected: Boolean,
    val handPinching: Boolean
)

class ArRenderer(
    private val displayRotationHelper: DisplayRotationHelper,
    private val settings: SettingsManager,
    val physicsWorld: PhysicsWorld,
    private val videoRecorder: VideoRecorder,
    private val onStatusUpdate: (ArStatusSnapshot) -> Unit
) : GLSurfaceView.Renderer {

    @Volatile
    var session: Session? = null

    @Volatile
    var handTrackingManager: HandTrackingManager? = null

    @Volatile
    var currentToolMode: ToolMode = ToolMode.PLACE

    @Volatile
    var currentShape: ShapeType = ShapeType.CUBE

    @Volatile
    var currentMaterial: MaterialType = MaterialType.MATTE

    @Volatile
    var currentColorArgb: Int = 0xFF38BDF8.toInt()

    @Volatile
    var currentScaleUniform: Float = 0.14f

    @Volatile
    var selectedBodyId: String? = null

    private val backgroundRenderer = BackgroundRenderer()
    private val planeRenderer = PlaneRenderer()
    private val objectRenderer = ObjectRenderer()

    private val viewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)
    private val viewProjMatrix = FloatArray(16)
    private val invViewProjMatrix = FloatArray(16)
    private val cameraPos = FloatArray(3)
    private val colorCorrection = floatArrayOf(1f, 1f, 1f)

    private val anchors = mutableListOf<Anchor>()
    private var viewportWidth = 1
    private var viewportHeight = 1

    private var lastFrameTimeNs = System.nanoTime()
    private var frameCounter = 0
    private var fpsTimerNs = System.nanoTime()
    private var currentFps = 60

    // Hand tracking interaction state
    @Volatile
    private var latestHandState = HandState()
    private var wasPinching = false
    private var handGrabbedBody: PhysicsBody? = null
    private var handGrabDist = 0.85f
    private var lastHandAngle = 0f
    private var lastHandSpan = 0.1f

    // Touch magnet state
    @Volatile
    private var magnetActiveTouch = false
    @Volatile
    private var magnetScreenX = 0.5f
    @Volatile
    private var magnetScreenY = 0.5f

    // Pending GL-thread actions
    private val pendingActions = mutableListOf<(Frame) -> Unit>()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.05f, 0.07f, 0.12f, 1.0f)
        backgroundRenderer.createOnGlThread()
        planeRenderer.createOnGlThread()
        objectRenderer.createOnGlThread()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
        displayRotationHelper.onSurfaceChanged(viewportWidth, viewportHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        val nowNs = System.nanoTime()
        val dt = ((nowNs - lastFrameTimeNs) / 1_000_000_000.0f).coerceIn(0.001f, 0.05f)
        lastFrameTimeNs = nowNs

        // FPS counter
        frameCounter++
        if (nowNs - fpsTimerNs >= 1_000_000_000L) {
            currentFps = frameCounter
            frameCounter = 0
            fpsTimerNs = nowNs
        }

        // FPS throttle if 30fps / battery saver
        val targetFps = settings.effectiveFps()
        if (targetFps <= 30) {
            val frameMs = (System.nanoTime() - nowNs) / 1_000_000L
            if (frameMs < 16L) {
                try {
                    Thread.sleep(16L - frameMs)
                } catch (_: InterruptedException) {
                }
            }
        }

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val arSession = session ?: return
        displayRotationHelper.updateSessionIfNeeded(arSession)

        val frame: Frame
        try {
            arSession.setCameraTextureName(backgroundRenderer.cameraTextureId)
            frame = arSession.update()
        } catch (_: Exception) {
            return
        }

        val camera = frame.camera
        camera.getViewMatrix(viewMatrix, 0)
        camera.getProjectionMatrix(projMatrix, 0, 0.05f, 40.0f)
        Matrix.multiplyMM(viewProjMatrix, 0, projMatrix, 0, viewMatrix, 0)
        Matrix.invertM(invViewProjMatrix, 0, viewProjMatrix, 0)

        val camPose = camera.displayOrientedPose
        cameraPos[0] = camPose.tx()
        cameraPos[1] = camPose.ty()
        cameraPos[2] = camPose.tz()

        // Feed MediaPipe Hand Tracking at configured frame interval
        if (settings.handTrackingEnabled &&
            frameCounter % settings.effectiveHandTrackingIntervalFrames() == 0
        ) {
            try {
                val cpuImage = frame.acquireCameraImage()
                val camId = arSession.cameraConfig.cameraId
                val rot = displayRotationHelper.getCameraSensorToDisplayRotation(camId)
                handTrackingManager?.processArCameraImage(cpuImage, rot)
            } catch (_: Exception) {
                // Camera image not available this frame
            }
        }

        // Update detected planes in PhysicsWorld
        val allPlanes = arSession.getAllTrackables(Plane::class.java)
        val planeColliders = mutableListOf<PlaneCollider>()
        var activePlaneCount = 0
        for (plane in allPlanes) {
            if (plane.trackingState == TrackingState.TRACKING && plane.subsumedBy == null) {
                activePlaneCount++
                val pose = plane.centerPose
                val yAxis = pose.yAxis
                planeColliders.add(
                    PlaneCollider(
                        center = Vec3(pose.tx(), pose.ty(), pose.tz()),
                        normal = Vec3(yAxis[0], yAxis[1], yAxis[2]).normalized(),
                        extentX = plane.extentX,
                        extentZ = plane.extentZ,
                        isVertical = plane.type == Plane.Type.VERTICAL
                    )
                )
            }
        }
        physicsWorld.updatePlanes(planeColliders)

        // Execute pending user tap/spawn actions on GL thread with current frame
        synchronized(pendingActions) {
            if (pendingActions.isNotEmpty()) {
                val copy = pendingActions.toList()
                pendingActions.clear()
                copy.forEach { it(frame) }
            }
        }

        // Process hand-tracking interaction
        if (settings.handTrackingEnabled) {
            processHandInteraction(frame, dt)
        } else if (handGrabbedBody != null) {
            handGrabbedBody?.isGrabbed = false
            handGrabbedBody = null
            wasPinching = false
        }

        // Process touch magnet
        if (magnetActiveTouch && currentToolMode == ToolMode.MAGNET) {
            val (orig, dir) = screenNormToRay(magnetScreenX, magnetScreenY)
            val target = orig + dir * 1.1f
            physicsWorld.applyMagnet(target, 16f, dt)
        }

        // Step 3D physics
        physicsWorld.step(dt)

        // Light estimation
        var lightIntensity = 1.0f
        val le = frame.lightEstimate
        if (le.state == com.google.ar.core.LightEstimate.State.VALID) {
            lightIntensity = (le.pixelIntensity * 1.35f).coerceIn(0.35f, 1.75f)
            val rgba = FloatArray(4)
            le.getColorCorrection(rgba, 0)
            colorCorrection[0] = rgba[0].coerceIn(0.6f, 1.3f)
            colorCorrection[1] = rgba[1].coerceIn(0.6f, 1.3f)
            colorCorrection[2] = rgba[2].coerceIn(0.6f, 1.3f)
        }

        // Render main viewport
        renderScene(viewportWidth, viewportHeight, frame, allPlanes, planeColliders, lightIntensity)

        // Mirror to video recorder surface if recording
        if (videoRecorder.isRecording) {
            videoRecorder.renderToRecordSurfaceOnGlThread { recW, recH ->
                renderScene(recW, recH, frame, allPlanes, planeColliders, lightIntensity)
            }
        } else {
            videoRecorder.releaseEglOnGlThread()
        }

        if (frameCounter % 6 == 0) {
            onStatusUpdate(
                ArStatusSnapshot(
                    trackingState = camera.trackingState,
                    failureReason = camera.trackingFailureReason,
                    planeCount = activePlaneCount,
                    objectCount = physicsWorld.bodies.size,
                    fps = currentFps,
                    selectedBodyId = selectedBodyId,
                    handDetected = latestHandState.detected,
                    handPinching = latestHandState.isPinching
                )
            )
        }
    }

    private fun renderScene(
        w: Int,
        h: Int,
        frame: Frame,
        allPlanes: Collection<Plane>,
        planeColliders: List<PlaneCollider>,
        lightIntensity: Float
    ) {
        GLES30.glViewport(0, 0, w, h)
        backgroundRenderer.draw(frame)

        if (frame.camera.trackingState == TrackingState.TRACKING) {
            planeRenderer.drawPlanes(allPlanes, viewProjMatrix, settings.graphicsQuality.planeDetail)
            val bodiesSnapshot = synchronized(physicsWorld) { physicsWorld.bodies.toList() }
            objectRenderer.drawBodies(
                bodies = bodiesSnapshot,
                planes = planeColliders,
                viewProjMatrix = viewProjMatrix,
                cameraPos = cameraPos,
                lightIntensity = lightIntensity,
                colorCorrection = colorCorrection,
                selectedBodyId = selectedBodyId,
                shadowQuality = settings.shadowQuality
            )
        }
    }

    fun onHandStateUpdated(state: HandState) {
        latestHandState = state
    }

    private fun processHandInteraction(frame: Frame, dt: Float) {
        val state = latestHandState
        if (!state.detected) {
            if (handGrabbedBody != null) {
                handGrabbedBody?.isGrabbed = false
                handGrabbedBody = null
            }
            wasPinching = false
            return
        }

        val (rayOrig, rayDir) = screenNormToRay(state.pinchX, state.pinchY)

        if (currentToolMode == ToolMode.MAGNET && state.isPinching) {
            val target = rayOrig + rayDir * 0.9f
            physicsWorld.applyMagnet(target, 16f, dt)
            return
        }

        if (state.isPinching && !wasPinching) {
            // Pinch started: try grabbing an existing body first
            val hitBody = physicsWorld.raycast(rayOrig, rayDir, 4.5f)
            if (hitBody != null) {
                handGrabbedBody = hitBody
                hitBody.isGrabbed = true
                selectedBodyId = hitBody.id
                handGrabDist = (hitBody.position - rayOrig).length().coerceIn(0.35f, 2.5f)
                lastHandAngle = state.handAngleRad
                lastHandSpan = state.palmSpan
            } else if (currentToolMode == ToolMode.PLACE) {
                // Build with real hand pinch!
                val sx = state.pinchX * viewportWidth
                val sy = state.pinchY * viewportHeight
                spawnAtScreenPoint(frame, sx, sy, rayOrig + rayDir * 0.9f)
            }
        } else if (state.isPinching && handGrabbedBody != null) {
            val body = handGrabbedBody!!
            val targetPos = rayOrig + rayDir * handGrabDist
            val sens = settings.controlSensitivity
            val prevPos = Vec3(body.position.x, body.position.y, body.position.z)
            body.position.set(
                prevPos.x + (targetPos.x - prevPos.x) * 0.45f * sens,
                prevPos.y + (targetPos.y - prevPos.y) * 0.45f * sens,
                prevPos.z + (targetPos.z - prevPos.z) * 0.45f * sens
            )
            body.velocity.set(
                (body.position.x - prevPos.x) / dt.coerceAtLeast(0.01f),
                (body.position.y - prevPos.y) / dt.coerceAtLeast(0.01f),
                (body.position.z - prevPos.z) / dt.coerceAtLeast(0.01f)
            )

            // Gesture rotate
            val dAngle = state.handAngleRad - lastHandAngle
            if (abs(dAngle) in 0.01f..0.6f) {
                body.rotation.rotateAroundAxis(0f, 1f, 0f, dAngle * 1.4f * sens)
            }
            lastHandAngle = state.handAngleRad

            // Gesture scale
            val dSpan = state.palmSpan - lastHandSpan
            if (abs(dSpan) > 0.004f) {
                val factor = (1f + dSpan * 2.2f).coerceIn(0.92f, 1.08f)
                body.scale.set(
                    (body.scale.x * factor).coerceIn(0.05f, 0.8f),
                    (body.scale.y * factor).coerceIn(0.05f, 0.8f),
                    (body.scale.z * factor).coerceIn(0.05f, 0.8f)
                )
            }
            lastHandSpan = state.palmSpan
        } else if (!state.isPinching && handGrabbedBody != null) {
            handGrabbedBody?.isGrabbed = false
            handGrabbedBody = null
        }

        wasPinching = state.isPinching
    }

    fun handleTap(screenX: Float, screenY: Float) {
        val normX = (screenX / viewportWidth).coerceIn(0f, 1f)
        val normY = (screenY / viewportHeight).coerceIn(0f, 1f)

        synchronized(pendingActions) {
            pendingActions.add { frame ->
                val (rayOrig, rayDir) = screenNormToRay(normX, normY)
                when (currentToolMode) {
                    ToolMode.PLACE -> {
                        val hitBody = physicsWorld.raycast(rayOrig, rayDir, 5.0f)
                        if (hitBody != null && currentShape != ShapeType.PLATFORM) {
                            // Stack on top of existing object if tapped!
                            val stackPos = Vec3(
                                hitBody.position.x,
                                hitBody.position.y + hitBody.scale.y * 0.5f + currentScaleUniform * 0.5f + 0.005f,
                                hitBody.position.z
                            )
                            spawnBodyAt(stackPos, isPlatform = false)
                        } else {
                            spawnAtScreenPoint(frame, screenX, screenY, rayOrig + rayDir * 1.1f)
                        }
                    }
                    ToolMode.SELECT_MOVE -> {
                        val hit = physicsWorld.raycast(rayOrig, rayDir, 6.0f)
                        selectedBodyId = hit?.id
                    }
                    ToolMode.PUSH -> {
                        physicsWorld.applyPushOrPull(rayOrig, rayDir, isPush = true)
                    }
                    ToolMode.PULL -> {
                        physicsWorld.applyPushOrPull(rayOrig, rayDir, isPush = false)
                    }
                    ToolMode.MAGNET -> {
                        physicsWorld.applyMagnet(rayOrig + rayDir * 1.1f, 22f, 0.05f)
                    }
                }
            }
        }
    }

    fun handleDrag(screenX: Float, screenY: Float) {
        val normX = (screenX / viewportWidth).coerceIn(0f, 1f)
        val normY = (screenY / viewportHeight).coerceIn(0f, 1f)
        if (currentToolMode == ToolMode.MAGNET) {
            magnetActiveTouch = true
            magnetScreenX = normX
            magnetScreenY = normY
            return
        }
        val selId = selectedBodyId ?: return
        val body = physicsWorld.bodies.find { it.id == selId } ?: return
        val (rayOrig, rayDir) = screenNormToRay(normX, normY)
        val dist = (body.position - rayOrig).length().coerceIn(0.4f, 3.0f)
        val target = rayOrig + rayDir * dist
        body.position.set(target)
        body.velocity.set(0f, 0f, 0f)
    }

    fun endTouchDrag() {
        magnetActiveTouch = false
    }

    fun scaleSelectedBody(scaleFactor: Float) {
        val selId = selectedBodyId ?: return
        val body = physicsWorld.bodies.find { it.id == selId } ?: return
        body.scale.set(
            (body.scale.x * scaleFactor).coerceIn(0.05f, 1.5f),
            (body.scale.y * scaleFactor).coerceIn(0.05f, 1.5f),
            (body.scale.z * scaleFactor).coerceIn(0.05f, 1.5f)
        )
        body.recalculateMassFromMaterial()
    }

    fun rotateSelectedBody(deltaDegY: Float) {
        val selId = selectedBodyId ?: return
        val body = physicsWorld.bodies.find { it.id == selId } ?: return
        body.rotation.rotateAroundAxis(0f, 1f, 0f, Math.toRadians(deltaDegY.toDouble()).toFloat())
    }

    fun duplicateSelectedBody(): PhysicsBody? {
        val selId = selectedBodyId ?: return null
        val src = physicsWorld.bodies.find { it.id == selId } ?: return null
        val copy = PhysicsBody(
            id = UUID.randomUUID().toString(),
            shape = src.shape,
            material = src.material,
            colorArgb = src.colorArgb,
            position = Vec3(src.position.x + src.scale.x * 1.15f, src.position.y + 0.05f, src.position.z),
            rotation = src.rotation.copy(),
            scale = src.scale.copy(),
            mass = src.mass,
            friction = src.friction,
            restitution = src.restitution,
            isFrozen = src.isFrozen,
            isStaticPlatform = src.isStaticPlatform
        )
        physicsWorld.addBody(copy)
        selectedBodyId = copy.id
        return copy
    }

    fun deleteSelectedBody(): Boolean {
        val selId = selectedBodyId ?: return false
        physicsWorld.removeBody(selId)
        selectedBodyId = null
        return true
    }

    fun toggleFreezeSelectedBody(): Boolean? {
        val selId = selectedBodyId ?: return null
        val body = physicsWorld.bodies.find { it.id == selId } ?: return null
        body.isFrozen = !body.isFrozen
        body.velocity.set(0f, 0f, 0f)
        body.angularVelocity.set(0f, 0f, 0f)
        return body.isFrozen
    }

    fun applyStyleToSelected(colorArgb: Int? = null, material: MaterialType? = null) {
        val selId = selectedBodyId ?: return
        val body = physicsWorld.bodies.find { it.id == selId } ?: return
        if (colorArgb != null) body.colorArgb = colorArgb
        if (material != null) {
            body.material = material
            body.recalculateMassFromMaterial()
        }
    }

    fun resetScene() {
        physicsWorld.clearDynamicAndStatic()
        selectedBodyId = null
        anchors.forEach { try { it.detach() } catch (_: Exception) {} }
        anchors.clear()
    }

    private fun spawnAtScreenPoint(frame: Frame, screenX: Float, screenY: Float, fallbackPos: Vec3) {
        val hits = frame.hitTest(screenX, screenY)
        val planeHit = hits.firstOrNull { hit ->
            val trackable = hit.trackable
            trackable is Plane && trackable.isPoseInPolygon(hit.hitPose)
        } ?: hits.firstOrNull()

        val spawnPos = if (planeHit != null) {
            try {
                if (anchors.size < 40) {
                    anchors.add(planeHit.createAnchor())
                }
            } catch (_: Exception) {
            }
            val p = planeHit.hitPose
            val offset = if (currentShape == ShapeType.PLATFORM) 0.02f else currentScaleUniform * 0.55f
            Vec3(p.tx(), p.ty() + offset, p.tz())
        } else {
            fallbackPos
        }

        spawnBodyAt(spawnPos, isPlatform = currentShape == ShapeType.PLATFORM)
    }

    private fun spawnBodyAt(pos: Vec3, isPlatform: Boolean) {
        val scale = if (isPlatform) {
            Vec3(0.55f, 0.04f, 0.55f)
        } else {
            Vec3(currentScaleUniform, currentScaleUniform, currentScaleUniform)
        }
        val body = PhysicsBody(
            id = UUID.randomUUID().toString(),
            shape = currentShape,
            material = currentMaterial,
            colorArgb = currentColorArgb,
            position = pos,
            scale = scale,
            isStaticPlatform = isPlatform
        )
        body.recalculateMassFromMaterial()
        physicsWorld.addBody(body)
        selectedBodyId = body.id
    }

    private fun screenNormToRay(normX: Float, normY: Float): Pair<Vec3, Vec3> {
        val ndcX = normX * 2f - 1f
        val ndcY = 1f - normY * 2f

        val nearWorld = FloatArray(4)
        val farWorld = FloatArray(4)
        Matrix.multiplyMV(nearWorld, 0, invViewProjMatrix, 0, floatArrayOf(ndcX, ndcY, -1f, 1f), 0)
        Matrix.multiplyMV(farWorld, 0, invViewProjMatrix, 0, floatArrayOf(ndcX, ndcY, 1f, 1f), 0)

        for (i in 0..2) {
            if (abs(nearWorld[3]) > 1e-6f) nearWorld[i] /= nearWorld[3]
            if (abs(farWorld[3]) > 1e-6f) farWorld[i] /= farWorld[3]
        }

        val origin = Vec3(nearWorld[0], nearWorld[1], nearWorld[2])
        val dir = Vec3(
            farWorld[0] - nearWorld[0],
            farWorld[1] - nearWorld[1],
            farWorld[2] - nearWorld[2]
        ).normalized()
        return origin to dir
    }
}
