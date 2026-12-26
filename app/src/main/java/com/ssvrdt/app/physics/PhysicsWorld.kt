package com.ssvrdt.app.physics

import com.ssvrdt.app.model.GravityDirection
import com.ssvrdt.app.model.ShapeType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class PlaneCollider(
    val center: Vec3,
    val normal: Vec3,
    val extentX: Float,
    val extentZ: Float,
    val isVertical: Boolean
)

class PhysicsWorld {

    val bodies = mutableListOf<PhysicsBody>()
    val detectedPlanes = mutableListOf<PlaneCollider>()

    var gravityStrength: Float = 9.81f
    var gravityDirection: GravityDirection = GravityDirection.DOWN
    var isPaused: Boolean = false

    @Synchronized
    fun addBody(body: PhysicsBody) {
        bodies.add(body)
    }

    @Synchronized
    fun removeBody(id: String) {
        bodies.removeAll { it.id == id }
    }

    @Synchronized
    fun clearDynamicAndStatic() {
        bodies.clear()
    }

    @Synchronized
    fun updatePlanes(planes: List<PlaneCollider>) {
        detectedPlanes.clear()
        detectedPlanes.addAll(planes)
    }

    @Synchronized
    fun step(deltaSeconds: Float) {
        if (isPaused || bodies.isEmpty()) return
        val dt = deltaSeconds.coerceIn(0.001f, 0.04f)
        val subSteps = 3
        val subDt = dt / subSteps

        val gx = gravityDirection.vx * gravityStrength
        val gy = gravityDirection.vy * gravityStrength
        val gz = gravityDirection.vz * gravityStrength

        for (s in 0 until subSteps) {
            // 1. Integrate forces & velocities
            for (b in bodies) {
                if (b.isStatic) continue

                b.velocity.add(gx * subDt, gy * subDt, gz * subDt)

                // Air drag
                val drag = 0.996f
                b.velocity.x *= drag
                b.velocity.y *= drag
                b.velocity.z *= drag

                b.angularVelocity.x *= 0.985f
                b.angularVelocity.y *= 0.985f
                b.angularVelocity.z *= 0.985f

                b.position.add(
                    b.velocity.x * subDt,
                    b.velocity.y * subDt,
                    b.velocity.z * subDt
                )

                if (b.angularVelocity.lengthSq() > 1e-5f) {
                    b.rotation.integrateAngularVelocity(
                        b.angularVelocity.x,
                        b.angularVelocity.y,
                        b.angularVelocity.z,
                        subDt
                    )
                }

                // Safety floor if user hasn't scanned any plane yet or object falls far below
                if (b.position.y < -4.0f) {
                    b.position.y = -4.0f
                    b.velocity.y = abs(b.velocity.y) * b.restitution
                    b.velocity.x *= 0.7f
                    b.velocity.z *= 0.7f
                }
            }

            // 2. Collide with ARCore detected planes (floors, tables, walls)
            for (b in bodies) {
                if (b.isStatic) continue
                for (plane in detectedPlanes) {
                    resolvePlaneCollision(b, plane)
                }
            }

            // 3. Body-to-body collisions
            val count = bodies.size
            for (i in 0 until count) {
                for (j in i + 1 until count) {
                    val a = bodies[i]
                    val b = bodies[j]
                    if (a.isStatic && b.isStatic) continue
                    resolveBodyCollision(a, b)
                }
            }
        }
    }

    private fun resolvePlaneCollision(body: PhysicsBody, plane: PlaneCollider) {
        val n = plane.normal
        val diffX = body.position.x - plane.center.x
        val diffY = body.position.y - plane.center.y
        val diffZ = body.position.z - plane.center.z

        // Check horizontal bounds for horizontal planes (or rough bounds for vertical walls)
        if (!plane.isVertical) {
            val margin = 0.25f
            if (abs(diffX) > plane.extentX * 0.5f + margin ||
                abs(diffZ) > plane.extentZ * 0.5f + margin
            ) {
                return
            }
        } else {
            val distSq = diffX * diffX + diffY * diffY + diffZ * diffZ
            val maxR = max(plane.extentX, plane.extentZ) * 0.6f + 0.35f
            if (distSq > maxR * maxR) return
        }

        val signedDist = diffX * n.x + diffY * n.y + diffZ * n.z
        val radius = supportRadiusAlongNormal(body, n)

        if (signedDist < radius && signedDist > -radius * 1.5f) {
            val penetration = radius - signedDist
            body.position.add(n.x * penetration, n.y * penetration, n.z * penetration)

            val vn = body.velocity.dot(n)
            if (vn < 0f) {
                val bounce = if (abs(vn) > 0.35f) body.restitution else 0f
                val impulse = -(1f + bounce) * vn
                body.velocity.add(n.x * impulse, n.y * impulse, n.z * impulse)

                // Tangential friction + rolling torque
                val tx = body.velocity.x - vn * n.x
                val ty = body.velocity.y - vn * n.y
                val tz = body.velocity.z - vn * n.z
                val frictionFactor = (1f - body.friction * 0.22f).coerceIn(0.4f, 0.99f)
                body.velocity.x = tx * frictionFactor + (body.velocity.x - tx)
                body.velocity.y = ty * frictionFactor + (body.velocity.y - ty)
                body.velocity.z = tz * frictionFactor + (body.velocity.z - tz)

                if (body.shape == ShapeType.SPHERE) {
                    val invR = 1f / max(0.03f, radius)
                    // Cross product n x v_tangent
                    body.angularVelocity.x = (n.y * tz - n.z * ty) * invR
                    body.angularVelocity.y = (n.z * tx - n.x * tz) * invR
                    body.angularVelocity.z = (n.x * ty - n.y * tx) * invR
                } else {
                    body.angularVelocity.x *= 0.85f
                    body.angularVelocity.y *= 0.85f
                    body.angularVelocity.z *= 0.85f
                }
            }
        }
    }

    private fun supportRadiusAlongNormal(body: PhysicsBody, n: Vec3): Float {
        if (body.shape == ShapeType.SPHERE) {
            return max(abs(body.scale.x), max(abs(body.scale.y), abs(body.scale.z))) * 0.5f
        }
        val h = body.halfExtents()
        return abs(n.x) * h.x + abs(n.y) * h.y + abs(n.z) * h.z
    }

    private fun resolveBodyCollision(a: PhysicsBody, b: PhysicsBody) {
        if (a.shape == ShapeType.SPHERE && b.shape == ShapeType.SPHERE) {
            val dx = b.position.x - a.position.x
            val dy = b.position.y - a.position.y
            val dz = b.position.z - a.position.z
            val distSq = dx * dx + dy * dy + dz * dz
            val rA = a.halfExtents().x
            val rB = b.halfExtents().x
            val rSum = rA + rB
            if (distSq < rSum * rSum && distSq > 1e-8f) {
                val dist = sqrt(distSq)
                val nx = dx / dist
                val ny = dy / dist
                val nz = dz / dist
                applyCollisionImpulse(a, b, nx, ny, nz, rSum - dist)
            }
            return
        }

        // AABB / OBB-approx box overlap
        val ha = a.halfExtents()
        val hb = b.halfExtents()
        val dx = b.position.x - a.position.x
        val dy = b.position.y - a.position.y
        val dz = b.position.z - a.position.z

        val overlapX = (ha.x + hb.x) - abs(dx)
        val overlapY = (ha.y + hb.y) - abs(dy)
        val overlapZ = (ha.z + hb.z) - abs(dz)

        if (overlapX > 0f && overlapY > 0f && overlapZ > 0f) {
            var nx = 0f; var ny = 0f; var nz = 0f
            val penetration: Float
            if (overlapY <= overlapX && overlapY <= overlapZ) {
                penetration = overlapY
                ny = if (dy >= 0f) 1f else -1f
            } else if (overlapX <= overlapZ) {
                penetration = overlapX
                nx = if (dx >= 0f) 1f else -1f
            } else {
                penetration = overlapZ
                nz = if (dz >= 0f) 1f else -1f
            }
            applyCollisionImpulse(a, b, nx, ny, nz, penetration)
        }
    }

    private fun applyCollisionImpulse(
        a: PhysicsBody,
        b: PhysicsBody,
        nx: Float,
        ny: Float,
        nz: Float,
        penetration: Float
    ) {
        val invMassA = a.invMass
        val invMassB = b.invMass
        val invMassSum = invMassA + invMassB
        if (invMassSum <= 0f) return

        // Positional correction
        val percent = 0.75f
        val slop = 0.0015f
        val corr = max(penetration - slop, 0f) / invMassSum * percent
        if (!a.isStatic) a.position.add(-nx * corr * invMassA, -ny * corr * invMassA, -nz * corr * invMassA)
        if (!b.isStatic) b.position.add(nx * corr * invMassB, ny * corr * invMassB, nz * corr * invMassB)

        val rvx = b.velocity.x - a.velocity.x
        val rvy = b.velocity.y - a.velocity.y
        val rvz = b.velocity.z - a.velocity.z
        val velAlongNormal = rvx * nx + rvy * ny + rvz * nz
        if (velAlongNormal > 0f) return

        val e = if (abs(velAlongNormal) > 0.35f) min(a.restitution, b.restitution) else 0f
        val j = -(1f + e) * velAlongNormal / invMassSum

        val impX = j * nx
        val impY = j * ny
        val impZ = j * nz

        if (!a.isStatic) a.velocity.add(-impX * invMassA, -impY * invMassA, -impZ * invMassA)
        if (!b.isStatic) b.velocity.add(impX * invMassB, impY * invMassB, impZ * invMassB)

        // Friction impulse
        val tx = rvx - velAlongNormal * nx
        val ty = rvy - velAlongNormal * ny
        val tz = rvz - velAlongNormal * nz
        val tLen = sqrt(tx * tx + ty * ty + tz * tz)
        if (tLen > 1e-4f) {
            val ftx = tx / tLen
            val fty = ty / tLen
            val ftz = tz / tLen
            val mu = (a.friction + b.friction) * 0.5f
            val jt = (-(rvx * ftx + rvy * fty + rvz * ftz) / invMassSum).coerceIn(-j * mu, j * mu)
            if (!a.isStatic) a.velocity.add(-jt * ftx * invMassA, -jt * fty * invMassA, -jt * ftz * invMassA)
            if (!b.isStatic) b.velocity.add(jt * ftx * invMassB, jt * fty * invMassB, jt * ftz * invMassB)
        }
    }

    @Synchronized
    fun applyMagnet(target: Vec3, strength: Float = 14f, dt: Float = 0.016f) {
        for (b in bodies) {
            if (b.isStatic) continue
            val dx = target.x - b.position.x
            val dy = target.y - b.position.y
            val dz = target.z - b.position.z
            val dist = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.08f)
            if (dist < 2.8f) {
                val force = (strength / (dist + 0.35f)) * dt
                b.velocity.add((dx / dist) * force, (dy / dist) * force, (dz / dist) * force)
            }
        }
    }

    @Synchronized
    fun applyPushOrPull(origin: Vec3, direction: Vec3, isPush: Boolean, impulse: Float = 3.2f) {
        val sign = if (isPush) 1f else -1f
        val hit = raycast(origin, direction, 4.5f)
        if (hit != null && !hit.isStatic) {
            hit.velocity.add(
                direction.x * impulse * sign,
                direction.y * impulse * sign + 0.6f,
                direction.z * impulse * sign
            )
            hit.angularVelocity.add(1.5f * sign, 0.8f, -1.2f * sign)
            return
        }
        // Fallback: affect nearest body in front cone
        for (b in bodies) {
            if (b.isStatic) continue
            val toBody = b.position - origin
            val dist = toBody.length()
            if (dist in 0.1f..2.5f && toBody.normalized().dot(direction) > 0.7f) {
                b.velocity.add(
                    direction.x * impulse * sign,
                    direction.y * impulse * sign + 0.5f,
                    direction.z * impulse * sign
                )
            }
        }
    }

    @Synchronized
    fun raycast(origin: Vec3, dir: Vec3, maxDistance: Float = 6.0f): PhysicsBody? {
        val d = dir.normalized()
        var closestBody: PhysicsBody? = null
        var closestT = maxDistance

        for (b in bodies) {
            val r = b.boundingRadius() * 1.15f
            val ocX = origin.x - b.position.x
            val ocY = origin.y - b.position.y
            val ocZ = origin.z - b.position.z
            val proj = ocX * d.x + ocY * d.y + ocZ * d.z
            val c = ocX * ocX + ocY * ocY + ocZ * ocZ - r * r
            val disc = proj * proj - c
            if (disc >= 0f) {
                val t = -proj - sqrt(disc)
                if (t in 0.02f..closestT) {
                    closestT = t
                    closestBody = b
                }
            }
        }
        return closestBody
    }
}
