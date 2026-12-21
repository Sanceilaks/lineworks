package dev.lineworks.power.client

import net.minecraft.client.Minecraft
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.RenderGuiEvent
import net.neoforged.neoforge.client.event.RenderLevelStageEvent
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.network.PacketDistributor
import dev.lineworks.power.PowerCurve
import dev.lineworks.power.net.ClientHooks
import dev.lineworks.power.net.SelectPayload
import dev.lineworks.power.net.SnapshotPayload
import dev.lineworks.power.net.SnapshotRequestPayload
import dev.lineworks.power.net.SpanPayload

object PowerClient {
    @JvmStatic
    fun register() {
        MovingParts.register()
        MeterScreen.register()
        dev.lineworks.power.bench.BenchScreen.register()
        if (net.neoforged.fml.ModList.get().isLoaded("ponder")) {
            PowerPonder.register()
        }
        ClientHooks.info = GridOverlay::info
        ClientHooks.pulse = GridOverlay::pulse
        ClientHooks.span = ::onSpan
        ClientHooks.transformer = GridAmbience::track
        ClientHooks.activity = GridAmbience::activity
        ClientHooks.snapshot = ::onSnapshot
        ClientHooks.select = ::onSelect
        NeoForge.EVENT_BUS.register(this)
    }

    @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        MeterScreen.checkDimension()
        GridAmbience.update()
        GridOverlay.update()
    }

    @SubscribeEvent
    fun renderLevel(event: RenderLevelStageEvent) = WireRenderer.render(event)

    @SubscribeEvent
    fun renderGui(event: RenderGuiEvent.Post) {
        GridOverlay.render(event.guiGraphics)
        val select = ClientPowerCache.select ?: return
        if (!select.active) return
        val player = Minecraft.getInstance().player ?: return
        val hit = Minecraft.getInstance().hitResult ?: return
        val start = net.minecraft.core.BlockPos(select.x, select.y, select.z)
        val end = net.minecraft.core.BlockPos.containing(hit.location)
        val meters = PowerCurve.lengthMeters(start, end)
        val text = net.minecraft.network.chat.Component.translatable("power.hud.preview", meters, select.meters)
        event.guiGraphics.drawString(Minecraft.getInstance().font, text, 8, 8, 0xFFFFFF)
        player.level()
    }

    @SubscribeEvent
    fun logout(event: ClientPlayerNetworkEvent.LoggingOut) {
        MeterScreen.clear()
        GridAmbience.clear()
        GridOverlay.clear()
        ClientPowerCache.clear()
    }

    @SubscribeEvent
    fun clone(event: ClientPlayerNetworkEvent.Clone) {
        MeterScreen.clear()
        GridAmbience.clear()
        GridOverlay.clear()
        ClientPowerCache.clear()
    }

    private fun onSpan(payload: SpanPayload) {
        if (!ClientPowerCache.applyDelta(payload.revision, payload.add, payload.span)) {
            PacketDistributor.sendToServer(SnapshotRequestPayload(ClientPowerCache.revision))
        }
    }

    private fun onSnapshot(payload: SnapshotPayload) {
        ClientPowerCache.applySnapshot(payload.revision, payload.spans, payload.replace)
    }

    private fun onSelect(payload: SelectPayload) {
        ClientPowerCache.select = payload.takeIf { it.active }
    }

}
