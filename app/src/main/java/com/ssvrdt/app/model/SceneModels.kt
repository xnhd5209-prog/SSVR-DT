package com.ssvrdt.app.model

import java.util.UUID

enum class ShapeType {
    CUBE,
    SPHERE,
    CYLINDER,
    PYRAMID,
    ARCH,
    PLATFORM
}

enum class MaterialType(
    val defaultDensity: Float,
    val defaultFriction: Float,
    val defaultRestitution: Float,
    val metallic: Float,
    val roughness: Float,
    val alpha: Float
) {
    MATTE(1.0f, 0.55f, 0.25f, 0.05f, 0.85f, 1.0f),
    METALLIC(2.8f, 0.30f, 0.45f, 0.90f, 0.22f, 1.0f),
    GLASS(1.4f, 0.15f, 0.35f, 0.15f, 0.08f, 0.55f),
    WOOD(0.65f, 0.65f, 0.20f, 0.02f, 0.75f, 1.0f),
    BRICK(2.0f, 0.75f, 0.12f, 0.02f, 0.92f, 1.0f)
}

enum class GravityDirection(val vx: Float, val vy: Float, val vz: Float) {
    DOWN(0f, -1f, 0f),
    UP(0f, 1f, 0f),
    LEFT(-1f, 0f, 0f),
    RIGHT(1f, 0f, 0f),
    FORWARD(0f, 0f, -1f),
    BACKWARD(0f, 0f, 1f)
}

enum class ToolMode {
    PLACE,
    SELECT_MOVE,
    MAGNET,
    PUSH,
    PULL
}

data class Vec3Data(
    var x: Float = 0f,
    var y: Float = 0f,
    var z: Float = 0f
)

data class QuatData(
    var x: Float = 0f,
    var y: Float = 0f,
    var z: Float = 0f,
    var w: Float = 1f
)

data class SceneObjectData(
    val id: String = UUID.randomUUID().toString(),
    var shape: ShapeType = ShapeType.CUBE,
    var material: MaterialType = MaterialType.MATTE,
    var colorArgb: Int = 0xFF38BDF8.toInt(),
    var position: Vec3Data = Vec3Data(),
    var rotation: QuatData = QuatData(),
    var scale: Vec3Data = Vec3Data(0.14f, 0.14f, 0.14f),
    var mass: Float = 1.0f,
    var friction: Float = 0.55f,
    var restitution: Float = 0.25f,
    var isFrozen: Boolean = false,
    var isStaticPlatform: Boolean = false
)

data class SavedProject(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis(),
    var gravityStrength: Float = 9.81f,
    var gravityDirection: GravityDirection = GravityDirection.DOWN,
    var objects: List<SceneObjectData> = emptyList()
)
