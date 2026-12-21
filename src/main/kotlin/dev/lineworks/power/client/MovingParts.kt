package dev.lineworks.power.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer
import net.minecraft.client.resources.model.ModelResourceLocation
import net.minecraft.core.Direction
import net.neoforged.neoforge.client.event.EntityRenderersEvent
import net.neoforged.neoforge.client.event.ModelEvent
import dev.lineworks.id
import dev.lineworks.power.NodeKind
import dev.lineworks.power.PowerRegistry
import dev.lineworks.power.block.PowerNodeBlock
import dev.lineworks.power.block.PowerNodeBlockEntity
import thedarkcolour.kotlinforforge.neoforge.forge.MOD_BUS
import java.util.WeakHashMap
import kotlin.math.exp

/** Корпус остаётся в геометрии чанка. В каждом кадре двигаются только детали на осях. */
internal object MovingParts : BlockEntityRenderer<PowerNodeBlockEntity> {
    private val models = mapOf(
        NodeKind.DISCONNECT to "disconnect",
        NodeKind.BREAKER to "breaker",
        NodeKind.TRANSFORMER to "fan"
    ).mapValues { ModelResourceLocation.standalone(id("block/moving/${it.value}")) }

    fun register() {
        MOD_BUS.addListener(::registerModels)
        MOD_BUS.addListener(::registerRenderer)
    }

    private fun registerModels(event: ModelEvent.RegisterAdditional) {
        models.values.forEach(event::register)
    }

    private fun registerRenderer(event: EntityRenderersEvent.RegisterRenderers) {
        event.registerBlockEntityRenderer(PowerRegistry.NODE_BE.get()) { this }
    }

    private class Motion(var time: Double, var angle: Double) {
        var speed = 0.0
    }

    private val motion = WeakHashMap<PowerNodeBlockEntity, Motion>()

    override fun render(be: PowerNodeBlockEntity, partial: Float, pose: PoseStack, buffers: MultiBufferSource,
                        light: Int, overlay: Int) {
        val kind = be.kind()
        val model = models[kind] ?: return
        val level = be.level ?: return
        val state = be.blockState
        val mast = state.getValue(PowerNodeBlock.MAST)
        val facing = if (mast == 0) state.getValue(PowerNodeBlock.FACING)
            else Direction.from2DDataValue(mast - 1).opposite
        val open = state.getValue(PowerNodeBlock.OPEN)
        val target = when (kind) {
            NodeKind.DISCONNECT -> if (open) -65.0 else 0.0
            NodeKind.BREAKER -> if (open) -35.0 else 35.0
            else -> 0.0
        }
        val now = level.gameTime.toDouble() + partial
        val part = motion.getOrPut(be) { Motion(now, target) }
        val dt = (now - part.time).coerceIn(0.0, 10.0)
        part.time = now
        if (kind == NodeKind.TRANSFORMER) {
            val degreesPerTick = if (now < be.fanUntil) 6.0 + 0.19 * be.fanLoad else 0.0
            part.speed += (degreesPerTick - part.speed) * (1 - exp(-dt / if (degreesPerTick > 0) 5.0 else 12.0))
            part.angle = (part.angle + dt * part.speed) % 360
        } else {
            // Пружина с затуханием: при быстром повторном нажатии сохраняется скорость рукоятки.
            val offset = part.angle - target
            val decay = exp(-.72 * dt)
            val c = kotlin.math.cos(.75 * dt)
            val s = kotlin.math.sin(.75 * dt)
            val v = (part.speed + .72 * offset) / .75
            val next = decay * (offset * c + v * s)
            part.speed = decay * .75 * (v * c - offset * s) - .72 * next
            part.angle = target + next
        }
        pose.pushPose()
        pose.translate(.5, .5, .5)
        pose.mulPose(Axis.YP.rotationDegrees(when (facing) {
            Direction.EAST -> -90f
            Direction.SOUTH -> 180f
            Direction.WEST -> 90f
            else -> 0f
        }))
        pose.translate(-.5, -.5, -.5)
        val pivotY = if (kind == NodeKind.BREAKER) 8 else 5
        val pivotZ = when (kind) {
            NodeKind.BREAKER -> 3
            NodeKind.DISCONNECT -> 2
            else -> 1
        }
        val axis = if (kind == NodeKind.TRANSFORMER) Axis.ZP else Axis.XP
        pose.rotateAround(axis.rotationDegrees(part.angle.toFloat()), .5f, pivotY / 16f, pivotZ / 16f)
        val mc = Minecraft.getInstance()
        mc.blockRenderer.modelRenderer.renderModel(pose.last(), buffers.getBuffer(RenderType.solid()), state,
            mc.modelManager.getModel(model), 1f, 1f, 1f, light, overlay)
        pose.popPose()
    }
}
