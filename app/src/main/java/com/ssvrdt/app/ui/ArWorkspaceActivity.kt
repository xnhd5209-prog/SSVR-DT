package com.ssvrdt.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.ssvrdt.app.R
import com.ssvrdt.app.ar.ArRenderer
import com.ssvrdt.app.ar.ArStatusSnapshot
import com.ssvrdt.app.ar.DisplayRotationHelper
import com.ssvrdt.app.ar.VideoRecorder
import com.ssvrdt.app.databinding.ActivityArWorkspaceBinding
import com.ssvrdt.app.hand.HandTrackingManager
import com.ssvrdt.app.model.GravityDirection
import com.ssvrdt.app.model.MaterialType
import com.ssvrdt.app.model.SavedProject
import com.ssvrdt.app.model.ShapeType
import com.ssvrdt.app.model.ToolMode
import com.ssvrdt.app.physics.PhysicsBody
import com.ssvrdt.app.physics.PhysicsWorld
import com.ssvrdt.app.settings.SettingsManager
import com.ssvrdt.app.storage.ProjectStorage

class ArWorkspaceActivity : AppCompatActivity() {

    private lateinit var binding: ActivityArWorkspaceBinding
    private lateinit var settings: SettingsManager
    private lateinit var storage: ProjectStorage
    private lateinit var displayRotationHelper: DisplayRotationHelper
    private lateinit var videoRecorder: VideoRecorder
    private lateinit var physicsWorld: PhysicsWorld
    private lateinit var renderer: ArRenderer
    private var handTrackingManager: HandTrackingManager? = null

    private var arSession: Session? = null
    private var installRequested = false
    private var isDragging = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val camGranted = grants[Manifest.permission.CAMERA] == true
        if (camGranted) {
            setupArSessionIfNeeded()
        } else {
            Toast.makeText(this, R.string.camera_permission_needed, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityArWorkspaceBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settings = SettingsManager(this)
        storage = ProjectStorage(this)
        displayRotationHelper = DisplayRotationHelper(this)
        videoRecorder = VideoRecorder(this)
        physicsWorld = PhysicsWorld()

        renderer = ArRenderer(
            displayRotationHelper = displayRotationHelper,
            settings = settings,
            physicsWorld = physicsWorld,
            videoRecorder = videoRecorder,
            onStatusUpdate = { snapshot -> runOnUiThread { updateHud(snapshot) } }
        )

        setupGlSurface()
        setupTouchControls()
        setupUiControls()
        loadProjectIfRequested()
    }

    private fun setupGlSurface() {
        binding.glSurfaceView.preserveEGLContextOnPause = true
        binding.glSurfaceView.setEGLContextClientVersion(3)
        binding.glSurfaceView.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        binding.glSurfaceView.setRenderer(renderer)
        binding.glSurfaceView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTouchControls() {
        val tapDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                renderer.handleTap(e.x, e.y)
                return true
            }
        })

        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    renderer.scaleSelectedBody(detector.scaleFactor)
                    return true
                }
            }
        )

        binding.glSurfaceView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            tapDetector.onTouchEvent(event)

            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount == 1 && !scaleDetector.isInProgress) {
                        isDragging = true
                        renderer.handleDrag(event.x, event.y)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDragging) {
                        isDragging = false
                        renderer.endTouchDrag()
                    }
                }
            }
            true
        }
    }

    private fun setupUiControls() {
        binding.btnBackAr.setOnClickListener { finish() }

        binding.btnPhysicsToggle.setOnClickListener {
            physicsWorld.isPaused = !physicsWorld.isPaused
            binding.btnPhysicsToggle.setText(
                if (physicsWorld.isPaused) R.string.physics_play else R.string.physics_pause
            )
        }

        binding.btnGravity.setOnClickListener { showGravityDialog() }
        binding.btnSaveProject.setOnClickListener { showSaveDialog() }
        binding.btnResetScene.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setMessage(R.string.confirm_reset)
                .setPositiveButton(R.string.yes) { _, _ -> renderer.resetScene() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        binding.btnRecordVideo.setOnClickListener { toggleVideoRecording() }

        // Selected Object Actions
        binding.btnObjCopy.setOnClickListener { renderer.duplicateSelectedBody() }
        binding.btnObjDelete.setOnClickListener { renderer.deleteSelectedBody() }
        binding.btnObjRotate.setOnClickListener { renderer.rotateSelectedBody(25f) }
        binding.btnObjSizeUp.setOnClickListener { renderer.scaleSelectedBody(1.18f) }
        binding.btnObjSizeDown.setOnClickListener { renderer.scaleSelectedBody(0.84f) }
        binding.btnObjFreeze.setOnClickListener {
            val frozen = renderer.toggleFreezeSelectedBody()
            if (frozen != null) {
                binding.btnObjFreeze.setText(if (frozen) R.string.btn_unfreeze else R.string.btn_freeze)
            }
        }

        // Tools
        binding.chipGroupTools.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            renderer.currentToolMode = when (id) {
                R.id.chipToolSelect -> ToolMode.SELECT_MOVE
                R.id.chipToolMagnet -> ToolMode.MAGNET
                R.id.chipToolPush -> ToolMode.PUSH
                R.id.chipToolPull -> ToolMode.PULL
                else -> ToolMode.PLACE
            }
        }

        // Shapes
        binding.chipGroupShapes.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            renderer.currentShape = when (id) {
                R.id.chipShapeSphere -> ShapeType.SPHERE
                R.id.chipShapeCylinder -> ShapeType.CYLINDER
                R.id.chipShapePyramid -> ShapeType.PYRAMID
                R.id.chipShapeArch -> ShapeType.ARCH
                R.id.chipShapePlatform -> ShapeType.PLATFORM
                else -> ShapeType.CUBE
            }
        }

        // Materials
        binding.chipGroupMaterials.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val mat = when (id) {
                R.id.chipMatMetal -> MaterialType.METALLIC
                R.id.chipMatGlass -> MaterialType.GLASS
                R.id.chipMatWood -> MaterialType.WOOD
                R.id.chipMatBrick -> MaterialType.BRICK
                else -> MaterialType.MATTE
            }
            renderer.currentMaterial = mat
            renderer.applyStyleToSelected(material = mat)
        }

        // Colors
        val swatches = listOf(
            binding.colorCyan to 0xFF38BDF8.toInt(),
            binding.colorEmerald to 0xFF10B981.toInt(),
            binding.colorAmber to 0xFFF59E0B.toInt(),
            binding.colorRose to 0xFFF43F5E.toInt(),
            binding.colorPurple to 0xFFA855F7.toInt(),
            binding.colorWhite to 0xFFF8FAFC.toInt()
        )
        for ((view, color) in swatches) {
            view.setOnClickListener {
                renderer.currentColorArgb = color
                renderer.applyStyleToSelected(colorArgb = color)
            }
        }
    }

    private fun toggleVideoRecording() {
        if (videoRecorder.isRecording) {
            val saved = videoRecorder.stop()
            binding.btnRecordVideo.setText(R.string.btn_record)
            if (saved != null) {
                Toast.makeText(this, R.string.recording_saved, Toast.LENGTH_LONG).show()
            }
        } else {
            val started = videoRecorder.start(binding.glSurfaceView.width, binding.glSurfaceView.height)
            if (started) {
                binding.btnRecordVideo.setText(R.string.btn_stop_record)
                Toast.makeText(this, R.string.recording_started, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, R.string.recording_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showGravityDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val label = TextView(this).apply {
            text = "${getString(R.string.gravity_strength)}: ${String.format("%.1f m/s²", physicsWorld.gravityStrength)}"
        }
        val seekBar = SeekBar(this).apply {
            max = 200
            progress = (physicsWorld.gravityStrength * 10f).toInt().coerceIn(0, 200)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val valG = p / 10f
                    physicsWorld.gravityStrength = valG
                    label.text = "${getString(R.string.gravity_strength)}: ${String.format("%.1f m/s²", valG)}"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(label)
        container.addView(seekBar)

        val dirs = GravityDirection.entries.toTypedArray()
        val dirLabels = arrayOf(
            getString(R.string.gravity_dir_down),
            getString(R.string.gravity_dir_up),
            getString(R.string.gravity_dir_left),
            getString(R.string.gravity_dir_right),
            getString(R.string.gravity_dir_forward),
            getString(R.string.gravity_dir_back)
        )
        val currentIdx = dirs.indexOf(physicsWorld.gravityDirection).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.gravity_settings)
            .setView(container)
            .setSingleChoiceItems(dirLabels, currentIdx) { _, which ->
                physicsWorld.gravityDirection = dirs[which]
            }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showSaveDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.project_name_hint)
            setText("SSVR Project ${storage.listProjects().size + 1}")
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.save_project_title)
            .setView(input)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "SSVR Project" }
                val objs = synchronized(physicsWorld) {
                    physicsWorld.bodies.map { it.toSceneObjectData() }
                }
                val proj = SavedProject(
                    name = name,
                    gravityStrength = physicsWorld.gravityStrength,
                    gravityDirection = physicsWorld.gravityDirection,
                    objects = objs
                )
                if (storage.saveProject(proj)) {
                    Toast.makeText(this, R.string.project_saved, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun loadProjectIfRequested() {
        val projId = intent.getStringExtra(EXTRA_PROJECT_ID) ?: return
        val proj = storage.loadProject(projId) ?: return
        physicsWorld.gravityStrength = proj.gravityStrength
        physicsWorld.gravityDirection = proj.gravityDirection
        physicsWorld.clearDynamicAndStatic()
        proj.objects.forEach { physicsWorld.addBody(PhysicsBody.fromSceneObjectData(it)) }
        Toast.makeText(this, R.string.project_loaded, Toast.LENGTH_SHORT).show()
    }

    private fun updateHud(snapshot: ArStatusSnapshot) {
        if (snapshot.trackingState == TrackingState.TRACKING && snapshot.planeCount > 0) {
            binding.tvHudStatus.text = getString(
                R.string.status_tracking,
                snapshot.planeCount,
                snapshot.objectCount,
                snapshot.fps
            )
        } else {
            binding.tvHudStatus.setText(R.string.status_scanning)
        }

        binding.layoutSelectedBar.visibility =
            if (snapshot.selectedBodyId != null) View.VISIBLE else View.GONE

        if (settings.handTrackingEnabled && snapshot.handDetected) {
            binding.tvHandBadge.visibility = View.VISIBLE
            binding.tvHandBadge.setText(
                if (snapshot.handPinching) R.string.status_hand_pinch else R.string.status_hand_on
            )
        } else {
            binding.tvHandBadge.visibility = View.GONE
        }
    }

    override fun onResume() {
        super.onResume()
        val hasCamera = ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasCamera) {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            )
            return
        }

        setupArSessionIfNeeded()

        if (settings.handTrackingEnabled && handTrackingManager == null) {
            handTrackingManager = HandTrackingManager(this) { handState ->
                renderer.onHandStateUpdated(handState)
                binding.handOverlay.updateHandState(handState)
            }
            renderer.handTrackingManager = handTrackingManager
        }

        try {
            arSession?.resume()
        } catch (e: Exception) {
            Toast.makeText(this, e.localizedMessage ?: "ARCore error", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        binding.glSurfaceView.onResume()
        displayRotationHelper.onResume()
    }

    private fun setupArSessionIfNeeded() {
        if (arSession != null) return
        try {
            when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                    installRequested = true
                    return
                }
                ArCoreApk.InstallStatus.INSTALLED -> Unit
            }

            val session = Session(this)
            val config = Config(session).apply {
                planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                lightEstimationMode = if (settings.depthEnabled) {
                    Config.LightEstimationMode.AMBIENT_INTENSITY
                } else {
                    Config.LightEstimationMode.DISABLED
                }
                focusMode = if (settings.autoFocus) {
                    Config.FocusMode.AUTO
                } else {
                    Config.FocusMode.FIXED
                }
                depthMode = if (settings.depthEnabled &&
                    session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
                ) {
                    Config.DepthMode.AUTOMATIC
                } else {
                    Config.DepthMode.DISABLED
                }
                updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
            }
            session.configure(config)
            arSession = session
            renderer.session = session
        } catch (_: UnavailableDeviceNotCompatibleException) {
            Toast.makeText(this, R.string.arcore_unsupported, Toast.LENGTH_LONG).show()
            finish()
        } catch (e: Exception) {
            Toast.makeText(this, e.localizedMessage ?: "ARCore unavailable", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onPause() {
        super.onPause()
        if (videoRecorder.isRecording) {
            videoRecorder.stop()
            binding.btnRecordVideo.setText(R.string.btn_record)
        }
        displayRotationHelper.onPause()
        binding.glSurfaceView.onPause()
        arSession?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        handTrackingManager?.close()
        handTrackingManager = null
        arSession?.close()
        arSession = null
    }

    companion object {
        const val EXTRA_PROJECT_ID = "extra_project_id"
    }
}
