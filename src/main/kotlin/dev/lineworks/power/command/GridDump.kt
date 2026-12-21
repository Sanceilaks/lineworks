package dev.lineworks.power.command

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import net.minecraft.Util
import net.minecraft.commands.CommandSourceStack
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.storage.LevelResource
import dev.lineworks.power.NodeKind
import dev.lineworks.power.net.StationInfo
import dev.lineworks.power.network.GridPlan
import dev.lineworks.power.network.PowerNetwork
import dev.lineworks.power.network.PowerSavedData
import dev.lineworks.power.network.PowerSpan
import java.nio.file.Files
import java.util.concurrent.CompletableFuture

/** Снимок на серверном потоке. На запись уходят только копии значений, без ссылок на мир. */
internal object GridDump {
    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun run(source: CommandSourceStack): Int {
        val server = source.server
        val directory = server.getWorldPath(LevelResource.ROOT).resolve("lineworks-power")
        val snapshot = JsonObject().apply {
            addProperty("schema", 1)
            addProperty("serverTick", server.tickCount)
            add("dimensions", JsonObject().apply {
                for (level in server.allLevels) add(level.dimension().location().toString(), dimension(level))
            })
        }
        CompletableFuture.supplyAsync({
            Files.createDirectories(directory)
            val file = Files.createTempFile(directory, "dump-${System.currentTimeMillis()}-", ".json")
            Files.newBufferedWriter(file).use { gson.toJson(snapshot, it) }
            file
        }, Util.ioPool()).whenCompleteAsync({ file, error ->
            if (error == null) {
                source.sendSuccess({ Component.translatable("power.cmd.export", file.toString()) }, false)
            } else {
                source.sendFailure(Component.translatable("power.cmd.dump_error", error.cause?.message ?: error.message))
            }
        }, server)
        return 1
    }

    private fun dimension(level: ServerLevel) = JsonObject().apply {
        val data = PowerSavedData.get(level)
        val grid = data.grid
        val now = level.gameTime
        addProperty("gameTime", now)
        addProperty("revision", data.revision)
        addProperty("incompatible", data.incompatible)
        addProperty("rebuilt", grid?.rebuilt ?: 0L)
        add("diagnostics", JsonArray().apply { data.diagnostics.forEach { add(it) } })
        add("branches", JsonArray().apply {
            grid?.components?.forEach { add(branch(it, now)) }
        })
        add("nodes", JsonArray().apply {
            for (node in data.nodes.values) add(JsonObject().apply {
                val be = PowerNetwork.loadedNode(level, node.id)
                addProperty("id", node.id.toString())
                addProperty("kind", node.kind.name)
                addProperty("x", node.pos.x)
                addProperty("y", node.pos.y)
                addProperty("z", node.pos.z)
                addProperty("facing", node.facing)
                addProperty("loaded", be != null)
                addProperty("status", PowerNetwork.status(level, node).name)
                addProperty("conflict", node.conflict)
                addProperty("lastFlowFE", node.lastFlow)
                addProperty("lastFlowTick", node.lastTick)
                if (be != null) {
                    addProperty("energyFE", be.energy)
                    addProperty("energyHighFE", be.energyHigh)
                }
                when (node.kind) {
                    NodeKind.STATION_INPUT, NodeKind.STATION_OUTPUT -> {
                        val info = be?.let { StationInfo.read(it, data) }
                        addProperty("assembled", info != null)
                        if (info != null) {
                            addProperty("inputId", info.input.nodeId.toString())
                            addProperty("outputId", info.output.nodeId.toString())
                            addProperty("upstream", info.upstream?.ledger?.id?.toString())
                            addProperty("local", info.local?.ledger?.id?.toString())
                            addProperty("requestFE", info.control.request)
                            addProperty("receivedFE", info.control.actual)
                            addProperty("suppliedFE", info.control.draw)
                            addProperty("bufferFE", info.input.energy)
                            addProperty("capacityFE", info.control.capacity)
                            addProperty("orderChanges200t", info.control.updates)
                        }
                    }
                    NodeKind.TERMINAL -> {
                        addProperty("mode", node.mode.name)
                        addProperty("contact", be?.contact?.state?.name)
                    }
                    NodeKind.TRANSFORMER -> {
                        addProperty("stepUp", node.stepUp)
                        addProperty("conversionRemainder", node.conversionRemainder)
                    }
                    NodeKind.BREAKER, NodeKind.DISCONNECT -> {
                        addProperty("closed", node.closed)
                        addProperty("tripped", node.tripped)
                        node.breaker?.let {
                            if (be?.isFeeder() == true) {
                                addProperty("feeder", true)
                                addProperty("backupDelayTicks", it.delayTicks)
                            }
                            addProperty("breakerAmps", it.setting)
                            addProperty("breakerHeat", it.heatAt(now))
                        }
                    }
                    else -> Unit
                }
            })
        })
        add("spans", JsonArray().apply { data.spans.values.forEach { add(span(it)) } })
    }

    fun branch(branch: GridPlan.Branch, now: Long) = JsonObject().apply {
        val circuit = branch.circuit
        val calls = circuit.solves + circuit.cacheHits
        addProperty("id", branch.ledger.id.toString())
        addProperty("voltage", branch.voltage.name)
        addProperty("builtAt", branch.builtAt)
        addProperty("solveTicks200t", branch.solveTicks(now))
        addProperty("buildNs", branch.buildNanos)
        addProperty("sleeping", branch.sleeping)
        addProperty("energized", branch.energized)
        addProperty("skipped", branch.skipped)
        addProperty("pending", circuit.pending)
        addProperty("deferred", branch.dispatch.deferred)
        addProperty("updates", branch.updates)
        addProperty("updatesIn20Ticks", branch.updatesIn20Ticks(now))
        addProperty("lastProcessed", branch.lastProcessed.takeUnless { it == Long.MIN_VALUE })
        addProperty("lastUpdateNs", branch.lastNanos)
        addProperty("lastDeliveredFE", branch.lastDelivered)
        addProperty("solves", circuit.solves)
        addProperty("cacheHits", circuit.cacheHits)
        if (calls > 0) addProperty("cacheHitRatio", circuit.cacheHits.toDouble() / calls)
        addProperty("iterations", circuit.iterations)
        add("nodes", JsonArray().apply {
            branch.nodes.forEachIndexed { index, node ->
                add(JsonObject().apply {
                    addProperty("id", node.id.toString())
                    addProperty("limitFE", branch.dispatch.limits[index])
                })
            }
        })
        add("spans", JsonArray().apply { branch.spans.forEach { add(it.id.toString()) } })
    }

    fun span(span: PowerSpan) = JsonObject().apply {
        addProperty("id", span.id.toString())
        addProperty("a", span.a.toString())
        addProperty("aPort", span.aPort)
        addProperty("b", span.b.toString())
        addProperty("bPort", span.bPort)
        addProperty("voltage", span.voltage.name)
        addProperty("meters", span.meters)
        addProperty("ohms", span.ohms)
        addProperty("amps", span.amps)
        addProperty("voltsA", span.voltsA)
        addProperty("voltsB", span.voltsB)
        addProperty("wattsLost", span.wattsLost)
        addProperty("temperatureC", span.temperature)
        addProperty("overloadTicks", span.overloadTicks)
        addProperty("lossRemainder", span.lossRemainder)
    }
}
