package com.ssvrdt.app.ar

import android.opengl.GLES30
import com.ssvrdt.app.model.ShapeType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class MeshData(
    vertices: FloatArray // interleaved: x, y, z, nx, ny, nz, u, v (8 floats per vertex)
) {
    val vertexCount: Int = vertices.size / 8
    private val vboId: Int

    init {
        val buffer: FloatBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(vertices)
                position(0)
            }
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        vboId = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, buffer, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    fun draw(posLoc: Int, normLoc: Int, uvLoc: Int) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        val stride = 8 * 4
        GLES30.glEnableVertexAttribArray(posLoc)
        GLES30.glVertexAttribPointer(posLoc, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(normLoc)
        GLES30.glVertexAttribPointer(normLoc, 3, GLES30.GL_FLOAT, false, stride, 3 * 4)
        GLES30.glEnableVertexAttribArray(uvLoc)
        GLES30.glVertexAttribPointer(uvLoc, 2, GLES30.GL_FLOAT, false, stride, 6 * 4)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, vertexCount)

        GLES30.glDisableVertexAttribArray(posLoc)
        GLES30.glDisableVertexAttribArray(normLoc)
        GLES30.glDisableVertexAttribArray(uvLoc)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }
}

object MeshFactory {

    fun buildAllMeshes(): Map<ShapeType, MeshData> = mapOf(
        ShapeType.CUBE to createBox(1f, 1f, 1f),
        ShapeType.PLATFORM to createBox(1f, 1f, 1f),
        ShapeType.SPHERE to createSphere(20, 28),
        ShapeType.CYLINDER to createCylinder(28),
        ShapeType.PYRAMID to createPyramid(),
        ShapeType.ARCH to createArch()
    )

    private fun addTri(
        list: MutableList<Float>,
        ax: Float, ay: Float, az: Float, au: Float, av: Float,
        bx: Float, by: Float, bz: Float, bu: Float, bv: Float,
        cx: Float, cy: Float, cz: Float, cu: Float, cv: Float
    ) {
        val ux = bx - ax; val uy = by - ay; val uz = bz - az
        val vx = cx - ax; val vy = cy - ay; val vz = cz - az
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        nx /= len; ny /= len; nz /= len

        list.addAll(listOf(ax, ay, az, nx, ny, nz, au, av))
        list.addAll(listOf(bx, by, bz, nx, ny, nz, bu, bv))
        list.addAll(listOf(cx, cy, cz, nx, ny, nz, cu, cv))
    }

    private fun addQuad(
        list: MutableList<Float>,
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float,
        dx: Float, dy: Float, dz: Float
    ) {
        addTri(list, ax, ay, az, 0f, 0f, bx, by, bz, 1f, 0f, cx, cy, cz, 1f, 1f)
        addTri(list, ax, ay, az, 0f, 0f, cx, cy, cz, 1f, 1f, dx, dy, dz, 0f, 1f)
    }

    private fun createBox(sx: Float, sy: Float, sz: Float, list: MutableList<Float> = mutableListOf(), ox: Float = 0f, oy: Float = 0f, oz: Float = 0f): MeshData {
        val x = sx * 0.5f; val y = sy * 0.5f; val z = sz * 0.5f
        // Front (+Z)
        addQuad(list, ox - x, oy - y, oz + z, ox + x, oy - y, oz + z, ox + x, oy + y, oz + z, ox - x, oy + y, oz + z)
        // Back (-Z)
        addQuad(list, ox + x, oy - y, oz - z, ox - x, oy - y, oz - z, ox - x, oy + y, oz - z, ox + x, oy + y, oz - z)
        // Top (+Y)
        addQuad(list, ox - x, oy + y, oz + z, ox + x, oy + y, oz + z, ox + x, oy + y, oz - z, ox - x, oy + y, oz - z)
        // Bottom (-Y)
        addQuad(list, ox - x, oy - y, oz - z, ox + x, oy - y, oz - z, ox + x, oy - y, oz + z, ox - x, oy - y, oz + z)
        // Right (+X)
        addQuad(list, ox + x, oy - y, oz + z, ox + x, oy - y, oz - z, ox + x, oy + y, oz - z, ox + x, oy + y, oz + z)
        // Left (-X)
        addQuad(list, ox - x, oy - y, oz - z, ox - x, oy - y, oz + z, ox - x, oy + y, oz + z, ox - x, oy + y, oz - z)
        return MeshData(list.toFloatArray())
    }

    private fun createSphere(stacks: Int, slices: Int): MeshData {
        val list = mutableListOf<Float>()
        val r = 0.5f
        for (i in 0 until stacks) {
            val phi1 = PI * i / stacks
            val phi2 = PI * (i + 1) / stacks
            for (j in 0 until slices) {
                val th1 = 2.0 * PI * j / slices
                val th2 = 2.0 * PI * (j + 1) / slices

                val p1 = spherePt(r, phi1, th1)
                val p2 = spherePt(r, phi2, th1)
                val p3 = spherePt(r, phi2, th2)
                val p4 = spherePt(r, phi1, th2)

                val u1 = j.toFloat() / slices
                val u2 = (j + 1).toFloat() / slices
                val v1 = i.toFloat() / stacks
                val v2 = (i + 1).toFloat() / stacks

                addSphereVert(list, p1, u1, v1)
                addSphereVert(list, p2, u1, v2)
                addSphereVert(list, p3, u2, v2)

                addSphereVert(list, p1, u1, v1)
                addSphereVert(list, p3, u2, v2)
                addSphereVert(list, p4, u2, v1)
            }
        }
        return MeshData(list.toFloatArray())
    }

    private fun spherePt(r: Float, phi: Double, th: Double): FloatArray {
        val x = (r * sin(phi) * cos(th)).toFloat()
        val y = (r * cos(phi)).toFloat()
        val z = (r * sin(phi) * sin(th)).toFloat()
        return floatArrayOf(x, y, z)
    }

    private fun addSphereVert(list: MutableList<Float>, p: FloatArray, u: Float, v: Float) {
        val len = sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]).coerceAtLeast(1e-6f)
        list.addAll(listOf(p[0], p[1], p[2], p[0] / len, p[1] / len, p[2] / len, u, v))
    }

    private fun createCylinder(slices: Int): MeshData {
        val list = mutableListOf<Float>()
        val r = 0.5f
        val h = 0.5f
        for (j in 0 until slices) {
            val th1 = (2.0 * PI * j / slices).toFloat()
            val th2 = (2.0 * PI * (j + 1) / slices).toFloat()
            val x1 = r * cos(th1); val z1 = r * sin(th1)
            val x2 = r * cos(th2); val z2 = r * sin(th2)

            // Side
            addQuad(list, x1, -h, z1, x2, -h, z2, x2, h, z2, x1, h, z1)
            // Top cap
            addTri(list, 0f, h, 0f, 0.5f, 0.5f, x2, h, z2, 1f, 0f, x1, h, z1, 0f, 0f)
            // Bottom cap
            addTri(list, 0f, -h, 0f, 0.5f, 0.5f, x1, -h, z1, 0f, 0f, x2, -h, z2, 1f, 0f)
        }
        return MeshData(list.toFloatArray())
    }

    private fun createPyramid(): MeshData {
        val list = mutableListOf<Float>()
        val h = 0.5f
        // Base
        addQuad(list, -h, -h, -h, h, -h, -h, h, -h, h, -h, -h, h)
        // 4 sides
        addTri(list, -h, -h, h, 0f, 0f, h, -h, h, 1f, 0f, 0f, h, 0f, 0.5f, 1f)
        addTri(list, h, -h, h, 0f, 0f, h, -h, -h, 1f, 0f, 0f, h, 0f, 0.5f, 1f)
        addTri(list, h, -h, -h, 0f, 0f, -h, -h, -h, 1f, 0f, 0f, h, 0f, 0.5f, 1f)
        addTri(list, -h, -h, -h, 0f, 0f, -h, -h, h, 1f, 0f, 0f, h, 0f, 0.5f, 1f)
        return MeshData(list.toFloatArray())
    }

    private fun createArch(): MeshData {
        val list = mutableListOf<Float>()
        // Left pillar + Right pillar + Top lintel
        createBox(0.28f, 0.72f, 0.55f, list, -0.36f, -0.14f, 0f)
        createBox(0.28f, 0.72f, 0.55f, list, 0.36f, -0.14f, 0f)
        createBox(1.0f, 0.28f, 0.55f, list, 0f, 0.36f, 0f)
        return MeshData(list.toFloatArray())
    }
}
