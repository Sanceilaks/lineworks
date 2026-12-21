package dev.lineworks.power

import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.neoforged.neoforge.registries.DeferredRegister
import dev.lineworks.MOD_ID
import dev.lineworks.id
import java.util.function.Supplier

object GridSounds {
    val registry = DeferredRegister.create(Registries.SOUND_EVENT, MOD_ID)
    private fun sound(name: String) = registry.register(name, Supplier { SoundEvent.createVariableRangeEvent(id(name)) })

    val close = sound("knife_close")
    val open = sound("knife_open")
    val breaker = sound("breaker")
    val attach = sound("attach")
    val snip = sound("snip")
    val overload = sound("overload")
    val flashover = sound("flashover")
    val transformer = sound("transformer")
    val corona = sound("corona")

    fun play(level: ServerLevel, pos: BlockPos, sound: Supplier<SoundEvent>, volume: Float = .7f, pitch: Float = 1f) {
        level.playSound(null, pos, sound.get(), SoundSource.BLOCKS, volume, pitch)
    }
}
