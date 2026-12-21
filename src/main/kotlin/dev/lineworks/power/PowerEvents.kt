package dev.lineworks.power

import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.level.ChunkWatchEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import dev.lineworks.power.network.PowerNetwork
import dev.lineworks.power.network.PowerSavedData
import dev.lineworks.power.net.SpanSync
import dev.lineworks.power.net.Meter

object PowerEvents {
    @SubscribeEvent
    fun tick(event: ServerTickEvent.Post) {
        if (!event.server.tickRateManager().runsNormally()) return
        PowerNetwork.beginTick()
        for (level in event.server.allLevels) {
            PowerNetwork.tick(level)
        }
        for (player in event.server.playerList.players) {
            if ((player.tickCount + player.id) % 10 == 0) ElectricalHazard.check(player)
            if ((player.tickCount + player.id) % PowerConfig.trackingTicks == 0) Meter.sample(player)
        }
    }

    @SubscribeEvent
    fun watch(event: ChunkWatchEvent.Sent) {
        SpanSync.sendChunk(event.player, event.pos)
    }

    @SubscribeEvent
    fun logout(event: PlayerEvent.PlayerLoggedOutEvent) {
        (event.entity as? ServerPlayer)?.let(Meter::clear)
        PowerNetwork.clearPlayer(event.entity)
    }

    @SubscribeEvent
    fun dimension(event: PlayerEvent.PlayerChangedDimensionEvent) {
        (event.entity as? ServerPlayer)?.let(Meter::clear)
        PowerNetwork.clearPlayer(event.entity)
    }

    @SubscribeEvent
    fun login(event: PlayerEvent.PlayerLoggedInEvent) {
        val player = event.entity as? ServerPlayer ?: return
        SpanSync.sendVisible(player)
    }

    @SubscribeEvent
    fun started(event: net.neoforged.neoforge.event.server.ServerStartedEvent) {
        for (level in event.server.allLevels) {
            val data = level.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("data").resolve(dev.lineworks.power.network.PowerSavedData.NAME + ".dat")
            val backup = data.resolveSibling(dev.lineworks.power.network.PowerSavedData.NAME + ".bak")
            if (java.nio.file.Files.exists(data) && !java.nio.file.Files.exists(backup)) {
                java.nio.file.Files.copy(data, backup)
            }
            PowerSavedData.get(level)
        }
    }
}
