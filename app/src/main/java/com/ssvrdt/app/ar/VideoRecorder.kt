package com.ssvrdt.app.ar

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class VideoRecorder(private val context: Context) {

    private var mediaRecorder: MediaRecorder? = null
    private var inputSurface: Surface? = null
    private var eglRecordSurface: EGLSurface? = null
    private var currentUri: Uri? = null
    private var currentPfd: ParcelFileDescriptor? = null
    private var fallbackFile: File? = null

    @Volatile
    var isRecording: Boolean = false
        private set

    var videoWidth: Int = 720
        private set
    var videoHeight: Int = 1280
        private set

    fun start(surfaceWidth: Int, surfaceHeight: Int): Boolean {
        if (isRecording) return false
        return try {
            // Ensure even dimensions for H.264 encoder
            videoWidth = (surfaceWidth.coerceAtMost(1080) / 2) * 2
            videoHeight = (surfaceHeight.coerceAtMost(1920) / 2) * 2
            if (videoWidth < 360) videoWidth = 720
            if (videoHeight < 360) videoHeight = 1280

            val hasAudio = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            if (hasAudio) {
                recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            }
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)

            val fileName = "SSVR_DT_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.mp4"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SSVR-DT")
                }
                val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                currentUri = uri
                if (uri != null) {
                    currentPfd = context.contentResolver.openFileDescriptor(uri, "w")
                    currentPfd?.fileDescriptor?.let { recorder.setOutputFile(it) }
                }
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "SSVR-DT").apply { mkdirs() }
                fallbackFile = File(dir, fileName)
                recorder.setOutputFile(fallbackFile!!.absolutePath)
            }

            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (hasAudio) {
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            }
            recorder.setVideoEncodingBitRate(6_000_000)
            recorder.setVideoFrameRate(30)
            recorder.setVideoSize(videoWidth, videoHeight)
            recorder.prepare()

            inputSurface = recorder.surface
            recorder.start()
            mediaRecorder = recorder
            isRecording = true
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start MediaRecorder", e)
            cleanupRecorder()
            false
        }
    }

    fun prepareEglSurfaceOnGlThread() {
        val surf = inputSurface ?: return
        if (eglRecordSurface != null) return
        val display = EGL14.eglGetCurrentDisplay()
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val numConfigs = IntArray(1)
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )
        EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, numConfigs, 0)
        val config = configs[0] ?: return
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglRecordSurface = EGL14.eglCreateWindowSurface(display, config, surf, surfaceAttribs, 0)
    }

    fun renderToRecordSurfaceOnGlThread(drawScene: (Int, Int) -> Unit) {
        if (!isRecording) return
        prepareEglSurfaceOnGlThread()
        val recordSurf = eglRecordSurface ?: return
        val display = EGL14.eglGetCurrentDisplay()
        val currentContext = EGL14.eglGetCurrentContext()
        val prevDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val prevRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)

        if (EGL14.eglMakeCurrent(display, recordSurf, recordSurf, currentContext)) {
            drawScene(videoWidth, videoHeight)
            EGLExt.eglPresentationTimeANDROID(display, recordSurf, System.nanoTime())
            EGL14.eglSwapBuffers(display, recordSurf)
            EGL14.eglMakeCurrent(display, prevDraw, prevRead, currentContext)
        }
    }

    fun stop(): String? {
        if (!isRecording) return null
        isRecording = false
        val savedPath = currentUri?.toString() ?: fallbackFile?.absolutePath
        cleanupRecorder()
        return savedPath
    }

    fun releaseEglOnGlThread() {
        eglRecordSurface?.let {
            EGL14.eglDestroySurface(EGL14.eglGetCurrentDisplay(), it)
            eglRecordSurface = null
        }
    }

    private fun cleanupRecorder() {
        try {
            mediaRecorder?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (_: Exception) {
        }
        mediaRecorder = null
        inputSurface?.release()
        inputSurface = null
        try {
            currentPfd?.close()
        } catch (_: Exception) {
        }
        currentPfd = null
    }

    companion object {
        private const val TAG = "VideoRecorder"
    }
}
