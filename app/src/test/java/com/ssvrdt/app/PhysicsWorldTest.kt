package com.ssvrdt.app

import com.ssvrdt.app.model.GravityDirection
import com.ssvrdt.app.model.MaterialType
import com.ssvrdt.app.model.ShapeType
import com.ssvrdt.app.physics.PhysicsBody
import com.ssvrdt.app.physics.PhysicsWorld
import com.ssvrdt.app.physics.PlaneCollider
import com.ssvrdt.app.physics.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicsWorldTest {

    @Test
    fun cubeFallsOntoDetectedFloorAndStops() {
        val world = PhysicsWorld()
        world.updatePlanes(
            listOf(
                PlaneCollider(
                    center = Vec3(0f, 0f, 0f),
                    normal = Vec3(0f, 1f, 0f),
                    extentX = 4f,
                    extentZ = 4f,
                    isVertical = false
                )
            )
        )

        val cube = PhysicsBody(
            id = "c1",
            shape = ShapeType.CUBE,
            material = MaterialType.MATTE,
            colorArgb = 0xFF38BDF8.toInt(),
            position = Vec3(0f, 1.0f, 0f),
            scale = Vec3(0.2f, 0.2f, 0.2f)
        )
        world.addBody(cube)

        repeat(120) { world.step(1f / 60f) }

        // Cube center should rest near half-extent (0.1m) above floor y=0
        assertTrue("Expected cube to rest on floor, y=${cube.position.y}", cube.position.y in 0.08f..0.15f)
    }

    @Test
    fun gravityDirectionCanBeReversed() {
        val world = PhysicsWorld()
        world.gravityDirection = GravityDirection.UP
        val sphere = PhysicsBody(
            id = "s1",
            shape = ShapeType.SPHERE,
            material = MaterialType.METALLIC,
            colorArgb = 0xFFFFFFFF.toInt(),
            position = Vec3(0f, 0f, 0f)
        )
        world.addBody(sphere)

        repeat(30) { world.step(1f / 60f) }
        assertTrue("Expected upward motion, y=${sphere.position.y}", sphere.position.y > 0.5f)
    }

    @Test
    fun raycastHitsTargetBody() {
        val world = PhysicsWorld()
        val cube = PhysicsBody(
            id = "target",
            shape = ShapeType.CUBE,
            material = MaterialType.WOOD,
            colorArgb = 0xFFFFFFFF.toInt(),
            position = Vec3(0f, 0f, -1.5f),
            scale = Vec3(0.25f, 0.25f, 0.25f)
        )
        world.addBody(cube)

        val hit = world.raycast(Vec3(0f, 0f, 0f), Vec3(0f, 0f, -1f))
        assertNotNull(hit)
        assertEquals("target", hit?.id)
    }
}
