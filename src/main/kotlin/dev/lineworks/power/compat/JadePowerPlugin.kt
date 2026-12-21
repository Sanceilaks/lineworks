package dev.lineworks.power.compat

import net.minecraft.network.chat.Component
import net.minecraft.nbt.CompoundTag
import dev.lineworks.power.NodeKind
import dev.lineworks.power.block.PowerNodeBlockEntity
import snownee.jade.api.IServerDataProvider
import snownee.jade.api.IWailaCommonRegistration
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import snownee.jade.api.BlockAccessor
import snownee.jade.api.IBlockComponentProvider
import snownee.jade.api.ITooltip
import snownee.jade.api.IWailaClientRegistration
import snownee.jade.api.IWailaPlugin
import snownee.jade.api.WailaPlugin
import snownee.jade.api.config.IPluginConfig
import dev.lineworks.id
import dev.lineworks.power.block.PowerNodeBlock
import dev.lineworks.power.network.PowerNetwork
import dev.lineworks.power.PowerConfig
import kotlin.math.roundToInt

@WailaPlugin("lineworks")
class JadePowerPlugin : IWailaPlugin {
    override fun register(registration: IWailaCommonRegistration) {
        registration.registerBlockDataProvider(PowerJadeProvider, PowerNodeBlock::class.java)
    }

    override fun registerClient(registration: IWailaClientRegistration) {
        registration.registerBlockComponent(PowerJadeProvider, PowerNodeBlock::class.java)
    }
}

object PowerJadeProvider : IBlockComponentProvider, IServerDataProvider<BlockAccessor> {
    private const val KEY = "lineworks:power_node"

    override fun appendServerData(data: CompoundTag, accessor: BlockAccessor) {
        val level = accessor.level as? ServerLevel ?: return
        val network = PowerNetwork.data(level)
        val node = network.nodeAt(accessor.position) ?: return
        val spans = network.spansOf(node.id)
        val panel = CompoundTag()
        panel.putString("status", PowerNetwork.status(level, node).key)
        node.breaker?.let {
            panel.putInt("setting", it.setting)
            panel.putInt("heat", (100 * it.heatAt(level.gameTime)).toInt())
        }
        panel.putInt("count", spans.size)
        panel.putInt("meters", spans.sumOf { it.meters })
        val wattsPerFE = PowerConfig.wattsPerTickFE()
        for (tier in node.ports.map { it.voltage }.distinct()) {
            // В развилке суммирование входа и выходов удвоило бы показания.
            val peak = spans.filter { it.voltage == tier }.maxWithOrNull(
                compareBy({ it.amps }, { it.temperature }, { maxOf(it.voltsA, it.voltsB) })
            )
            val amps = peak?.amps ?: 0.0
            val volts = if (peak?.a == node.id) peak.voltsA else peak?.voltsB ?: 0.0
            val watts = volts * amps
            val loss = peak?.wattsLost ?: 0.0
            panel.putIntArray(tier.serializedName, intArrayOf(
                (amps * 100).roundToInt(), (tier.ratedAmps * 100).roundToInt(),
                (volts * 10).roundToInt(), watts.roundToInt(),
                (loss * 10).roundToInt(),
                (peak?.temperature ?: PowerConfig.ambientCelsius()).roundToInt(),
                spans.count { it.voltage == tier }, node.ports.count { it.voltage == tier },
                (watts / wattsPerFE).roundToInt(), (loss / wattsPerFE * 10).roundToInt()
            ))
        }
        if (node.kind == NodeKind.TERMINAL) {
            panel.putString("mode", "power.mode.${node.mode.serializedName}")
            panel.putInt("energy", (accessor.blockEntity as? PowerNodeBlockEntity)?.energy ?: 0)
        }
        if (node.kind == NodeKind.TRANSFORMER) {
            panel.putString("step", if (node.stepUp) "power.step.up" else "power.step.down")
        }
        data.put(KEY, panel)
    }

    override fun appendTooltip(tooltip: ITooltip, accessor: BlockAccessor, config: IPluginConfig) {
        if (!accessor.serverData.contains(KEY)) return
        tooltip.add(PowerPanel(accessor.serverData.getCompound(KEY), accessor.position, accessor.showDetails()))
    }

    override fun getUid(): ResourceLocation = id("power_node")
}
