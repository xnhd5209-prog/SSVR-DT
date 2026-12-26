package com.ssvrdt.app.physics

import com.ssvrdt.app.model.MaterialType
import com.ssvrdt.app.model.QuatData
import com.ssvrdt.app.model.SceneObjectData
import com.ssvrdt.app.model.ShapeType
import com.ssvrdt.app.model.Vec3Data
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

data class Vec3(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f) {
    fun set(nx: Float, ny: Float, nz: Float) {
        x = nx; y = ny; z = nz
    }

    fun set(other: Vec3) {
        x = other.x; y = other.y; z = other.z
    }

    fun add(ox: Float, oy: Float, oz: Float) {
        x += ox; y += oy; z += oz
    }

    fun length(): Float = sqrt(x * x + y * y + z * z)

    fun lengthSq(): Float = x * x + y * y + z * z

    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-6f) Vec3(x / len, y / len, z / len) else Vec3(0f, 1f, 0f)
    }

    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
}

data class Quat(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f, var w: Float = 1f) {
    fun normalize() {
        val len = sqrt(x * x + y * y + z * z + w * w)
        if (len > 1e-6f) {
            x /= len; y /= len; z /= len; w /= len
        } else {
            x = 0f; y = 0f; z = 0f; w = 1f
        }
    }

    fun integrateAngularVelocity(wx: Float, wy: Float, wz: Float, dt: Float) {
        val halfDt = 0.5f * dt
        val qx = x
        val qy = y
        val qz = z
        val qw = w
        x += (wx * qw + wy * qz - wz * qy) * halfDt
        y += (wy * qw + wz * qx - wx * qz) * halfDt
        z += (wz * qw + wx * qy - wy * qx) * halfDt
        w += (-wx * qx - wy * qy - wz * qz) * halfDt
        normalize()
    }

    fun rotateAroundAxis(ax: Float, ay: Float, az: Float, angleRad: Float) {
        val half = angleRad * 0.5f
        val s = kotlin.math.sin(half)
        val c = kotlin.math.cos(half)
        val rx = ax * s
        val ry = ay * s
        val rz = az * s
        val rw = c
        // q' = r * q
        val nx = rw * x + rx * w + ry * z - rz * y
        val ny = rw * y - rx * z + ry * w + rz * x
        val nz = rw * z + rx * y - ry * x + rz * w
        val nw = rw * w - rx * x - ry * y - rz * z
        x = nx; y = ny; z = nz; w = nw
        normalize()
    }

    fun toMatrix4x4(out: FloatArray) {
        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z

        out[0] = 1f - 2f * (yy + zz)
        out[1] = 2f * (xy + wz)
        out[2] = 2f * (xz - wy)
        out[3] = 0f

        out[4] = 2f * (xy - wz)
        out[5] = 1f - 2f * (xx + zz)
        out[6] = 2f * (yz + wx)
        out[7] = 0f

        out[8] = 2f * (xz + wy)
        out[9] = 2f * (yz - wx)
        out[10] = 1f - 2f * (xx + yy)
        out[11] = 0f

        out[12] = 0f; out[13] = 0f; out[14] = 0f; out[15] = 1f
    }
}

class PhysicsBody(
    val id: String,
    var shape: ShapeType,
    var material: MaterialType,
    var colorArgb: Int,
    val position: Vec3 = Vec3(),
    val rotation: Quat = Quat(),
    val scale: Vec3 = Vec3(0.14f, 0.14f, 0.14f),
    var mass: Float = 1.0f,
    var friction: Float = 0.55f,
    var restitution: Float = 0.25f,
    var isFrozen: Boolean = false,
    var isStaticPlatform: Boolean = false
) {
    val velocity = Vec3()
    val angularVelocity = Vec3()
    var isGrabbed: Boolean = false
    var sleepTimer: Float = 0f

    val isStatic: Boolean
        get() = isFrozen || isStaticPlatform || isGrabbed || mass <= 0f

    val invMass: Float
        get() = if (isStatic) 0f else 1f / max(0.05f, mass)

    fun halfExtents(): Vec3 = Vec3(
        abs(scale.x) * 0.5f,
        abs(scale.y) * 0.5f,
        abs(scale.z) * 0.5f
    )

    fun boundingRadius(): Float = when (shape) {
        ShapeType.SPHERE -> max(abs(scale.x), max(abs(scale.y), abs(scale.z))) * 0.5f
        else -> {
            val h = halfExtents()
            sqrt(h.x * h.x + h.y * h.y + h.z * h.z)
        }
    }

    fun recalculateMassFromMaterial() {
        val vol = abs(scale.x * scale.y * scale.z) * 1000f // liters-ish scale
        mass = max(0.15f, vol * material.defaultDensity)
        friction = material.defaultFriction
        restitution = material.defaultRestitution
    }

    fun toSceneObjectData(): SceneObjectData = SceneObjectData(
        id = id,
        shape = shape,
        material = material,
        colorArgb = colorArgb,
        position = Vec3Data(position.x, position.y, position.z),
        rotation = QuatData(rotation.x, rotation.y, rotation.z, rotation.w),
        scale = Vec3Data(scale.x, scale.y, scale.z),
        mass = mass,
        friction = friction,
        restitution = restitution,
        isFrozen = isFrozen,
        isStaticPlatform = isStaticPlatform
    )

    companion object {
        fun fromSceneObjectData(data: SceneObjectData): PhysicsBody = PhysicsBody(
            id = data.id,
            shape = data.shape,
            material = data.material,
            colorArgb = data.colorArgb,
            position = Vec3(data.position.x, data.position.y, data.position.z),
            rotation = Quat(data.rotation.x, data.rotation.y, data.rotation.z, data.rotation.w),
            scale = Vec3(data.scale.x, data.scale.y, data.scale.z),
            mass = data.mass,
            friction = data.friction,
            restitution = data.restitution,
            isFrozen = data.isFrozen,
            isStaticPlatform = data.isStaticPlatform
        )
    }
}
