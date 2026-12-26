package com.ssvrdt.app.ar

import android.graphics.Color
import android.opengl.GLES30
import android.opengl.Matrix
import com.ssvrdt.app.model.MaterialType
import com.ssvrdt.app.model.ShapeType
import com.ssvrdt.app.physics.PhysicsBody
import com.ssvrdt.app.physics.PlaneCollider
import com.ssvrdt.app.settings.ShadowQuality
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max

class ObjectRenderer {

    private var program: Int = 0
    private var shadowProgram: Int = 0
    private lateinit var meshes: Map<ShapeType, MeshData>

    private var posLoc = 0
    private var normLoc = 0
    private var uvLoc = 0
    private var mvpLoc = 0
    private var modelLoc = 0
    private var colorLoc = 0
    private var lightColorLoc = 0
    private var lightIntensityLoc = 0
    private var cameraPosLoc = 0
    private var matParamsLoc = 0 // x: metallic, y: roughness, z: patternType, w: selected

    private var shadowPosLoc = 0
    private var shadowMvpLoc = 0
    private var shadowAlphaLoc = 0
    private var shadowVbo = 0

    private val modelMatrix = FloatArray(16)
    private val rotMatrix = FloatArray(16)
    private val scaleMatrix = FloatArray(16)
    private val transMatrix = FloatArray(16)
    private val tempMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    fun createOnGlThread() {
        program = ShaderHelper.createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        posLoc = GLES30.glGetAttribLocation(program, "a_Position")
        normLoc = GLES30.glGetAttribLocation(program, "a_Normal")
        uvLoc = GLES30.glGetAttribLocation(program, "a_Uv")
        mvpLoc = GLES30.glGetUniformLocation(program, "u_Mvp")
        modelLoc = GLES30.glGetUniformLocation(program, "u_Model")
        colorLoc = GLES30.glGetUniformLocation(program, "u_Color")
        lightColorLoc = GLES30.glGetUniformLocation(program, "u_LightColor")
        lightIntensityLoc = GLES30.glGetUniformLocation(program, "u_LightIntensity")
        cameraPosLoc = GLES30.glGetUniformLocation(program, "u_CameraPos")
        matParamsLoc = GLES30.glGetUniformLocation(program, "u_MatParams")

        shadowProgram = ShaderHelper.createProgram(SHADOW_VS, SHADOW_FS)
        shadowPosLoc = GLES30.glGetAttribLocation(shadowProgram, "a_Position")
        shadowMvpLoc = GLES30.glGetUniformLocation(shadowProgram, "u_Mvp")
        shadowAlphaLoc = GLES30.glGetUniformLocation(shadowProgram, "u_Alpha")

        val shadowQuad = floatArrayOf(
            -0.5f, 0f, -0.5f,
            0.5f, 0f, -0.5f,
            -0.5f, 0f, 0.5f,
            0.5f, 0f, 0.5f
        )
        val sb: FloatBuffer = ByteBuffer.allocateDirect(shadowQuad.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(shadowQuad); position(0) }
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        shadowVbo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, shadowVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, shadowQuad.size * 4, sb, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        meshes = MeshFactory.buildAllMeshes()
    }

    fun drawBodies(
        bodies: List<PhysicsBody>,
        planes: List<PlaneCollider>,
        viewProjMatrix: FloatArray,
        cameraPos: FloatArray,
        lightIntensity: Float,
        colorCorrection: FloatArray,
        selectedBodyId: String?,
        shadowQuality: ShadowQuality
    ) {
        if (bodies.isEmpty()) return

        // 1. Draw ground shadows on nearest horizontal plane beneath each object
        if (shadowQuality != ShadowQuality.OFF && planes.isNotEmpty()) {
            drawGroundShadows(bodies, planes, viewProjMatrix, shadowQuality)
        }

        // 2. Draw opaque bodies first, then transparent (GLASS)
        val opaque = bodies.filter { it.material != MaterialType.GLASS }
        val transparent = bodies.filter { it.material == MaterialType.GLASS }

        GLES30.glUseProgram(program)
        GLES30.glUniform3fv(lightColorLoc, 1, colorCorrection, 0)
        GLES30.glUniform1f(lightIntensityLoc, lightIntensity.coerceIn(0.25f, 1.8f))
        GLES30.glUniform3fv(cameraPosLoc, 1, cameraPos, 0)

        for (body in opaque) {
            drawSingleBody(body, viewProjMatrix, body.id == selectedBodyId)
        }

        if (transparent.isNotEmpty()) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            for (body in transparent) {
                drawSingleBody(body, viewProjMatrix, body.id == selectedBodyId)
            }
            GLES30.glDepthMask(true)
            GLES30.glDisable(GLES30.GL_BLEND)
        }
    }

    private fun drawSingleBody(body: PhysicsBody, viewProjMatrix: FloatArray, isSelected: Boolean) {
        val mesh = meshes[body.shape] ?: return

        Matrix.setIdentityM(transMatrix, 0)
        Matrix.translateM(transMatrix, 0, body.position.x, body.position.y, body.position.z)
        body.rotation.toMatrix4x4(rotMatrix)
        Matrix.setIdentityM(scaleMatrix, 0)
        Matrix.scaleM(scaleMatrix, 0, body.scale.x, body.scale.y, body.scale.z)

        Matrix.multiplyMM(tempMatrix, 0, transMatrix, 0, rotMatrix, 0)
        Matrix.multiplyMM(modelMatrix, 0, tempMatrix, 0, scaleMatrix, 0)
        Matrix.multiplyMM(mvpMatrix, 0, viewProjMatrix, 0, modelMatrix, 0)

        GLES30.glUniformMatrix4fv(mvpLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(modelLoc, 1, false, modelMatrix, 0)

        val r = Color.red(body.colorArgb) / 255f
        val g = Color.green(body.colorArgb) / 255f
        val b = Color.blue(body.colorArgb) / 255f
        val a = body.material.alpha
        GLES30.glUniform4f(colorLoc, r, g, b, a)

        val patternType = when (body.material) {
            MaterialType.WOOD -> 1f
            MaterialType.BRICK -> 2f
            else -> 0f
        }
        val selFlag = if (isSelected || body.isGrabbed) 1f else 0f
        GLES30.glUniform4f(
            matParamsLoc,
            body.material.metallic,
            body.material.roughness,
            patternType,
            selFlag
        )

        mesh.draw(posLoc, normLoc, uvLoc)
    }

    private fun drawGroundShadows(
        bodies: List<PhysicsBody>,
        planes: List<PlaneCollider>,
        viewProjMatrix: FloatArray,
        shadowQuality: ShadowQuality
    ) {
        val horizPlanes = planes.filter { !it.isVertical }
        if (horizPlanes.isEmpty()) return

        GLES30.glUseProgram(shadowProgram)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, shadowVbo)
        GLES30.glEnableVertexAttribArray(shadowPosLoc)
        GLES30.glVertexAttribPointer(shadowPosLoc, 3, GLES30.GL_FLOAT, false, 0, 0)

        val baseAlpha = if (shadowQuality == ShadowQuality.HIGH) 0.42f else 0.28f

        for (body in bodies) {
            if (body.isStaticPlatform) continue
            var bestY = Float.NEGATIVE_INFINITY
            for (p in horizPlanes) {
                if (p.center.y <= body.position.y + 0.02f && p.center.y > bestY) {
                    bestY = p.center.y
                }
            }
            if (bestY == Float.NEGATIVE_INFINITY) continue
            val height = (body.position.y - bestY).coerceAtLeast(0f)
            if (height > 2.2f) continue

            val spread = max(body.scale.x, body.scale.z) * (1.2f + height * 0.45f)
            val alpha = baseAlpha * (1f - height / 2.2f)

            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, body.position.x, bestY + 0.002f, body.position.z)
            Matrix.scaleM(modelMatrix, 0, spread, 1f, spread)
            Matrix.multiplyMM(mvpMatrix, 0, viewProjMatrix, 0, modelMatrix, 0)

            GLES30.glUniformMatrix4fv(shadowMvpLoc, 1, false, mvpMatrix, 0)
            GLES30.glUniform1f(shadowAlphaLoc, alpha)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }

        GLES30.glDisableVertexAttribArray(shadowPosLoc)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    companion object {
        private const val VERTEX_SHADER = """
            uniform mat4 u_Mvp;
            uniform mat4 u_Model;
            attribute vec3 a_Position;
            attribute vec3 a_Normal;
            attribute vec2 a_Uv;
            varying vec3 v_WorldPos;
            varying vec3 v_Normal;
            varying vec2 v_Uv;
            void main() {
                v_WorldPos = (u_Model * vec4(a_Position, 1.0)).xyz;
                v_Normal = normalize(mat3(u_Model) * a_Normal);
                v_Uv = a_Uv;
                gl_Position = u_Mvp * vec4(a_Position, 1.0);
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec3 v_WorldPos;
            varying vec3 v_Normal;
            varying vec2 v_Uv;
            uniform vec4 u_Color;
            uniform vec3 u_LightColor;
            uniform float u_LightIntensity;
            uniform vec3 u_CameraPos;
            uniform vec4 u_MatParams; // x: metallic, y: roughness, z: pattern, w: selected

            void main() {
                vec3 N = normalize(v_Normal);
                vec3 L = normalize(vec3(0.45, 0.85, 0.35));
                vec3 V = normalize(u_CameraPos - v_WorldPos);
                vec3 H = normalize(L + V);

                vec3 baseColor = u_Color.rgb;
                if (u_MatParams.z > 0.5 && u_MatParams.z < 1.5) {
                    // Wood grain pattern
                    float grain = 0.88 + 0.12 * sin(v_Uv.x * 28.0 + sin(v_Uv.y * 8.0) * 2.0);
                    baseColor *= grain;
                } else if (u_MatParams.z >= 1.5) {
                    // Brick pattern
                    float row = floor(v_Uv.y * 6.0);
                    float offset = mod(row, 2.0) * 0.5;
                    vec2 f = fract(vec2(v_Uv.x * 4.0 + offset, v_Uv.y * 6.0));
                    float mortar = step(0.08, f.x) * step(0.10, f.y);
                    baseColor = mix(vec3(0.75, 0.74, 0.72), baseColor, mortar);
                }

                float diff = max(dot(N, L), 0.0);
                float shininess = mix(96.0, 8.0, u_MatParams.y);
                float spec = pow(max(dot(N, H), 0.0), shininess) * mix(0.25, 1.15, u_MatParams.x);

                vec3 ambient = baseColor * (0.38 * u_LightIntensity) * u_LightColor;
                vec3 diffuse = baseColor * diff * (0.78 * u_LightIntensity) * u_LightColor;
                vec3 specular = mix(vec3(1.0), baseColor, u_MatParams.x) * spec * u_LightIntensity;

                vec3 finalColor = ambient + diffuse + specular;

                if (u_MatParams.w > 0.5) {
                    float rim = pow(1.0 - max(dot(N, V), 0.0), 2.5);
                    finalColor += vec3(0.20, 0.85, 1.0) * rim * 0.95;
                }

                gl_FragColor = vec4(clamp(finalColor, 0.0, 1.0), u_Color.a);
            }
        """

        private const val SHADOW_VS = """
            uniform mat4 u_Mvp;
            attribute vec3 a_Position;
            varying vec2 v_Local;
            void main() {
                v_Local = a_Position.xz * 2.0;
                gl_Position = u_Mvp * vec4(a_Position, 1.0);
            }
        """

        private const val SHADOW_FS = """
            precision mediump float;
            varying vec2 v_Local;
            uniform float u_Alpha;
            void main() {
                float d = length(v_Local);
                float falloff = smoothstep(1.0, 0.15, d);
                gl_FragColor = vec4(0.0, 0.0, 0.0, u_Alpha * falloff);
            }
        """
    }
}
