package com.github.epsilon.kernel.gameplay.entity

import com.github.epsilon.assets.i18n.EpsilonTranslateComponent
import com.github.epsilon.assets.i18n.I18NJson
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.PearlChaser
import com.github.epsilon.modules.impl.combat.PearlIntercept
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.impl.EnumSetting
import com.google.gson.JsonParser
import net.minecraft.world.phys.Vec3
import java.io.InputStreamReader
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PearlChaserSolverTest {

    @Test
    fun `closed form pearl trajectory matches tick by tick vanilla physics`() {
        val origin = Vec3(10.0, 64.0, -5.0)
        val yaw = 37.5f
        val pitch = -22.0f
        val type = ProjectileIntersectionSolver.ENDER_PEARL
        val initialVelocity = ProjectileIntersectionSolver.initialVelocity(yaw, pitch, type)

        var pos = origin
        var vel = initialVelocity

        for (tick in 1..120) {
            // Vanilla 26.4.1 ThrowableProjectile: gravity -> drag -> move
            vel = Vec3(vel.x, vel.y - type.gravity, vel.z).scale(type.airDrag.toDouble())
            pos = pos.add(vel)

            val closedForm = ProjectileIntersectionSolver.positionAtTick(origin, initialVelocity, type, tick)
            assertEquals(pos.x, closedForm.x, 1e-6, "x mismatch at tick $tick")
            assertEquals(pos.y, closedForm.y, 1e-6, "y mismatch at tick $tick")
            assertEquals(pos.z, closedForm.z, 1e-6, "z mismatch at tick $tick")
        }
    }

    @Test
    fun `precise aim solver finds accurate intercept for stationary target`() {
        val origin = Vec3(0.0, 65.5, 0.0)
        val target = Vec3(24.0, 64.0, 18.0)
        val shooterVel = Vec3(0.15, 0.0, -0.08)

        val result = ProjectileIntersectionSolver.solvePreciseAimAtEntity(
            projectileOrigin = origin,
            projectileType = ProjectileIntersectionSolver.ENDER_PEARL,
            shooterVelocity = shooterVel,
            shooterOnGround = true,
            entityCenter = target,
            entityVelocity = Vec3.ZERO,
            entityOnGround = true,
            maxTimeTicks = 400.0,
        )

        assertNotNull(result, "Expected a valid ballistic solution")
        assertTrue(result.missDist < 1e-3, "Expected miss distance < 1e-3, got ${result.missDist}")
        assertTrue(result.hitTime > 0.0 && result.hitTime < 400.0)
        assertTrue(abs(result.angle.pitch) <= 90f)
    }

    @Test
    fun `mixed wind charge intercept solver hits thrown pearl mid-air`() {
        val result = ProjectileIntersectionSolver.solvePreciseInterceptMixed(
            yaw1Deg = 25.0f,
            pitch1Deg = -35.0f,
            type1 = ProjectileIntersectionSolver.ENDER_PEARL,
            type2 = ProjectileIntersectionSolver.WIND_CHARGE,
            shooterVelocity = Vec3.ZERO,
            shooterOnGround = true,
            delayTicks = 1.0,
            maxTimeTicks = 80.0,
        )

        assertNotNull(result, "Expected a valid mid-air wind charge intercept solution")
        assertTrue(result.missDist < 0.05, "Expected intercept miss < 0.05, got ${result.missDist}")
        assertTrue(result.hitTime > 1.0 && result.hitTime <= 80.0)
        assertTrue(abs(result.angle.pitch) <= 90f)
    }

    @Test
    fun `pearl intercept shell segment solver finds exact sphere intersection`() {
        val center = Vec3(0.0, 0.0, 0.0)
        val radius = 6.0
        val segStart = Vec3(4.0, 0.0, 0.0)
        val segEnd = Vec3(8.0, 0.0, 0.0)

        val targets = PearlIntercept.solveShellSegment(
            a = segStart,
            b = segEnd,
            center = center,
            radius = radius,
            minS = 0.0,
            maxS = 1.0,
            fallbackTol = 0.16,
        )

        assertEquals(1, targets.size)
        assertEquals(6.0, targets[0].x, 1e-6)
        assertEquals(0.0, targets[0].y, 1e-6)
        assertEquals(0.0, targets[0].z, 1e-6)
    }

    @Test
    fun `pearl modules translations exist and are non blank in en_us and zh_cn`() {
        val modules = listOf<Module>(PearlChaser, PearlIntercept)
        val expectedKeys = LinkedHashSet<String>()

        fun collectGroup(group: SettingGroup) {
            group.translateComponent?.let { expectedKeys.add(it.getFullKey()) }
            group.children.forEach(::collectGroup)
        }

        for (module in modules) {
            module.initI18n(EpsilonTranslateComponent.create("modules", module.name.lowercase()))
            expectedKeys.add(module.translateComponent!!.getFullKey())
            module.settingGroups.forEach(::collectGroup)
            for (setting in module.settings) {
                val comp = setting.translateComponent ?: continue
                val key = comp.getFullKey()
                expectedKeys.add(key)
                if (setting is EnumSetting<*>) {
                    for (mode in setting.modes) {
                        expectedKeys.add("$key.${mode.toString().lowercase()}")
                    }
                }
            }
        }

        for (lang in listOf("en_us", "zh_cn")) {
            val stream = javaClass.classLoader.getResourceAsStream("assets/epsilon/i18n/$lang.json")
            assertNotNull(stream, "Missing i18n resource for $lang")
            val flat = stream.use { input ->
                val json = JsonParser.parseReader(InputStreamReader(input, Charsets.UTF_8)).asJsonObject
                val map = LinkedHashMap<String, String>()
                I18NJson.read(json) { key, element -> map[key] = element.asString }
                map
            }
            for (key in expectedKeys) {
                val translated = flat[key]
                assertTrue(
                    !translated.isNullOrBlank(),
                    "Missing or blank translation for '$key' in $lang.json",
                )
            }
        }
    }
}
