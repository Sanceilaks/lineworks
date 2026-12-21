package dev.lineworks.power

import net.neoforged.api.distmarker.Dist
import net.neoforged.fml.ModList
import net.neoforged.fml.config.ModConfig
import net.neoforged.fml.loading.FMLEnvironment
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.RegisterCommandsEvent
import dev.lineworks.MOD_ID
import dev.lineworks.power.command.PowerCommands
import dev.lineworks.power.net.PowerPackets
import thedarkcolour.kotlinforforge.neoforge.forge.MOD_BUS

/** Вход модуля проводов: реестры, конфиг, сеть и команды. */
object PowerLines {
    fun register() {
        PowerRegistry.register()
        dev.lineworks.power.bench.BenchRegistry.register()
        GridSounds.registry.register(MOD_BUS)
        ModList.get().getModContainerById(MOD_ID).orElseThrow()
            .registerConfig(ModConfig.Type.SERVER, PowerConfig.SPEC)
        MOD_BUS.addListener(PowerPackets::register)
        NeoForge.EVENT_BUS.addListener(::registerCommands)
        NeoForge.EVENT_BUS.register(PowerEvents)
        if (FMLEnvironment.dist == Dist.CLIENT) {
            // Рефлексия нужна, чтобы выделенный сервер не грузил клиентские классы.
            // У Kotlin-объекта register() без @JvmStatic остаётся методом экземпляра,
            // поэтому вызов идёт через INSTANCE, а не через invoke(null).
            val client = Class.forName("dev.lineworks.power.client.PowerClient")
            client.getMethod("register").invoke(client.getField("INSTANCE").get(null))
        }
    }

    private fun registerCommands(event: RegisterCommandsEvent) {
        PowerCommands.register(event.dispatcher)
    }
}
