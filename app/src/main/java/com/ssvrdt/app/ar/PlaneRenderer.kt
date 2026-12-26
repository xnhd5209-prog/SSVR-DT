package com.ssvrdt.app.ar

import android.opengl.GLES30
import android.opengl.Matrix
import com.google.ar.core.Plane
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

class PlaneRenderer {

    private var program: Int = 0
    private var posLoc: Int = 0
    private var mvpLoc: Int = 0
    private var modelLoc: Int = 0
    private var colorLoc: Int = 0

    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    fun createOnGlThread() {
        program = ShaderHelper.createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        posLoc = GLES30.glGetAttribLocation(program, "a_Position")
        mvpLoc = GLES30.glGetUniformLocation(program, "u_Mvp")
        modelLoc = GLES30.glGetUniformLocation(program, "u_Model")
        colorLoc = GLES30.glGetUniformLocation(program, "u_Color")
    }

    fun drawPlanes(planes: Collection<Plane>, viewProjMatrix: FloatArray, detailLevel: Int) {
        if (detailLevel <= 0) return

        GLES30.glUseProgram(program)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)

        for (plane in planes) {
            if (plane.trackingState != TrackingState.TRACKING || plane.subsumedBy != null) continue
            val poly = plane.polygon ?: continue
            val count = poly.limit() / 2
            if (count < 3) continue

            plane.centerPose.toMatrix(modelMatrix, 0)
            Matrix.multiplyMM(mvpMatrix, 0, viewProjMatrix, 0, modelMatrix, 0)

            // Build triangle fan around center (0, 0, 0)
            val verts = FloatArray((count + 2) * 3)
            verts[0] = 0f; verts[1] = 0f; verts[2] = 0f
            poly.rewind()
            for (i in 0 until count) {
                val x = poly.get()
                val z = poly.get()
                val idx = (i + 1) * 3
                verts[idx] = x
                verts[idx + 1] = 0f
                verts[idx + 2] = z
            }
            // Close fan
            verts[(count + 1) * 3] = verts[3]
            verts[(count + 1) * 3 + 1] = 0f
            verts[(count + 1) * 3 + 2] = verts[5]

            val fb: FloatBuffer = ByteBuffer.allocateDirect(verts.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(verts)
                    position(0)
                }

            GLES30.glUniformMatrix4fv(mvpLoc, 1, false, mvpMatrix, 0)
            GLES30.glUniformMatrix4fv(modelLoc, 1, false, modelMatrix, 0)

            when (plane.type) {
                Plane.Type.VERTICAL -> GLES30.glUniform4f(colorLoc, 0.10f, 0.85f, 0.55f, 0.22f)
                Plane.Type.HORIZONTAL_DOWNWARD_FACING -> GLES30.glUniform4f(colorLoc, 0.65f, 0.35f, 0.95f, 0.18f)
                else -> GLES30.glUniform4f(colorLoc, 0.15f, 0.75f, 0.98f, 0.22f)
            }

            GLES30.glEnableVertexAttribArray(posLoc)
            GLES30.glVertexAttribPointer(posLoc, 3, GLES30.GL_FLOAT, false, 0, fb)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_FAN, 0, count + 2)
            GLES30.glDisableVertexAttribArray(posLoc)
        }

        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    companion object {
        private const val VERTEX_SHADER = """
            uniform mat4 u_Mvp;
            uniform mat4 u_Model;
            attribute vec3 a_Position;
            varying vec3 v_WorldPos;
            void main() {
                v_WorldPos = (u_Model * vec4(a_Position, 1.0)).xyz;
                gl_Position = u_Mvp * vec4(a_Position, 1.0);
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec3 v_WorldPos;
            uniform vec4 u_Color;
            void main() {
                vec2 grid = abs(fract(v_WorldPos.xz * 6.0 - 0.5) - 0.5) / 0.08;
                float line = 1.0 - min(min(grid.x, grid.y), 1.0);
                float alpha = u_Color.a * (0.30 + 0.70 * line);
                gl_FragColor = vec4(u_Color.rgb, alpha);
            }
        """
    }
}
