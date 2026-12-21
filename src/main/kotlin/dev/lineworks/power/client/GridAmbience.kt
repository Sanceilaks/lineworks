package dev.lineworks.power.client

import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.phys.Vec3
import dev.lineworks.power.GridSounds
import dev.lineworks.power.PowerCurve
import dev.lineworks.power.Voltage
import dev.lineworks.power.block.PowerNodeBlockEntity
import java.util.WeakHashMap
import java.util.UUID

/** Один источник каждого тембра на всю слышимую зону, чтобы гул подстанций не суммировался. */
internal object GridAmbience {
    private const val RANGE = 6.0
    private val activeUntil = mutableMapOf<UUID, Long>()

    fun activity(span: UUID) {
        val level = Minecraft.getInstance().level ?: return
        // Сервер подтверждает передачу каждые четыре тика. Два тика запаса сглаживают задержку пакетов.
        activeUntil[span] = level.gameTime + 6
    }

    private fun falloff(distance: Double): Float {
        val t = ((RANGE - distance) / (RANGE - 1)).coerceIn(0.0, 1.0)
        return (t * t).toFloat()
    }

    private val transformers = WeakHashMap<PowerNodeBlockEntity, Unit>()
    private var hum: Loop? = null
    private var corona: Loop? = null

    fun track(be: PowerNodeBlockEntity) {
        if (be.level === Minecraft.getInstance().level) transformers[be] = Unit
    }

    fun clear() {
        transformers.clear()
        activeUntil.clear()
        hum?.finish()
        corona?.finish()
        hum = null
        corona = null
    }

    fun update() {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        if (mc.isPaused) return
        val ear = mc.gameRenderer.mainCamera.position
        var source: Vec3? = null
        var gain = 0f
        var load = 0f
        transformers.keys.removeIf { it.isRemoved || it.level !== level }
        for (be in transformers.keys) {
            val pos = be.blockPos.center
            val distance = ear.distanceTo(pos)
            if (distance >= RANGE || be.fanUntil <= level.gameTime || be.fanLoad <= 0) continue
            val power = .28f + .72f * be.fanLoad / 100f
            val volume = (.075f + .34f * power) * falloff(distance)
            if (volume > gain) {
                source = pos
                gain = volume
                load = power
            }
        }
        hum = mix(hum, GridSounds.transformer.get(), source, gain, .96f + .1f * load)
        var radius = RANGE * RANGE
        activeUntil.values.removeIf { it <= level.gameTime }
        for (id in activeUntil.keys) {
            val span = ClientPowerCache.spans[id] ?: continue
            if (span.open || span.voltage < Voltage.HV) continue
            if (ear.x !in (minOf(span.ax, span.bx) + .5 - RANGE)..(maxOf(span.ax, span.bx) + .5 + RANGE) ||
                ear.z !in (minOf(span.az, span.bz) + .5 - RANGE)..(maxOf(span.az, span.bz) + .5 + RANGE)) continue
            val a = Vec3(span.ax + .5, span.ay + 1.3, span.az + .5)
            val b = Vec3(span.bx + .5, span.by + 1.3, span.bz + .5)
            val axis = b.subtract(a)
            val t = (ear.subtract(a).dot(axis) / axis.lengthSqr().coerceAtLeast(.001)).coerceIn(0.0, 1.0)
            val point = PowerCurve.point(a, b, t)
            val distance = point.distanceToSqr(ear)
            radius = minOf(radius, distance)
        }
        // Протяжённая линия звучит по центру, расстояние до провода определяет только громкость.
        corona = mix(corona, GridSounds.corona.get(), Vec3.ZERO, .046f * falloff(kotlin.math.sqrt(radius)), 1f)
    }

    private fun mix(old: Loop?, event: SoundEvent, pos: Vec3?, volume: Float, pitch: Float): Loop? {
        val manager = Minecraft.getInstance().soundManager
        if (pos == null || volume < .001f) {
            old?.gain = 0f
            return old?.takeUnless { it.isStopped }
        }
        val loop = old?.takeIf { !it.isStopped && manager.isActive(it) }
            ?: Loop(event, pos, volume).also { manager.play(it) }
        loop.target = pos
        loop.gain = volume
        loop.tuning = pitch
        return loop
    }

    private class Loop(event: SoundEvent, var target: Vec3, var gain: Float) :
        AbstractTickableSoundInstance(event, SoundSource.BLOCKS, SoundInstance.createUnseededRandom()) {
        var tuning = 1f

        init {
            looping = true
            relative = event == GridSounds.corona.get()
            attenuation = SoundInstance.Attenuation.NONE
            volume = minOf(gain, .01f)
            x = target.x
            y = target.y
            z = target.z
        }

        override fun tick() {
            x += (target.x - x) * .4
            y += (target.y - y) * .4
            z += (target.z - z) * .4
            volume += (gain - volume) * if (gain < volume) .65f else .25f
            pitch += (tuning - pitch) * .12f
            if (gain == 0f && volume < .002f) stop()
        }

        fun finish() = stop()
    }
}
