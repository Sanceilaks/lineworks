package dev.lineworks.power.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.arguments.coordinates.BlockPosArgument
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import dev.lineworks.power.TerminalMode
import dev.lineworks.power.Voltage
import dev.lineworks.power.net.GridDebug
import dev.lineworks.power.network.PowerNetwork
import dev.lineworks.power.network.PowerSavedData
import java.nio.file.Files
import java.util.UUID

/** Команды оператора для просмотра и ремонта реестра сети. */
object PowerCommands {
    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("lineworks").requires { it.hasPermission(2) }
                .then(Commands.literal("debug")
                    .then(Commands.literal("dump").executes { GridDump.run(it.source) })
                    .then(Commands.literal("visualize").executes {
                        val enabled = GridDebug.toggle(it.source.playerOrException)
                        val key = if (enabled) "power.debug.on" else "power.debug.off"
                        it.source.sendSuccess({ Component.translatable(key) }, false)
                        1
                    })
                    .then(Commands.literal("performance").executes {
                        val metrics = PowerNetwork.data(it.source.level).performance()
                        it.source.sendSuccess({ metrics }, false)
                        1
                    }))
                .then(Commands.literal("node").then(Commands.argument("pos", BlockPosArgument.blockPos()).executes {
                    showNode(it.source, BlockPosArgument.getLoadedBlockPos(it, "pos"))
                }))
                .then(Commands.literal("trace").then(Commands.argument("pos", BlockPosArgument.blockPos()).executes {
                    trace(it.source, BlockPosArgument.getLoadedBlockPos(it, "pos"))
                }))
                .then(Commands.literal("check").executes { check(it.source, false) })
                .then(Commands.literal("contact").then(Commands.argument("pos", BlockPosArgument.blockPos()).executes {
                    val text = PowerNetwork.operatorContact(it.source.level, BlockPosArgument.getLoadedBlockPos(it, "pos"))
                    it.source.sendSuccess({ text }, false)
                    1
                }))
                .then(
                    Commands.literal("link")
                        .then(
                            Commands.argument("from", BlockPosArgument.blockPos())
                                .then(
                                    Commands.argument("to", BlockPosArgument.blockPos())
                                        .executes {
                                            link(
                                                it.source,
                                                BlockPosArgument.getLoadedBlockPos(it, "from"),
                                                BlockPosArgument.getLoadedBlockPos(it, "to"),
                                                null
                                            )
                                        }
                                        .then(
                                            Commands.argument("voltage", StringArgumentType.word()).executes {
                                                val raw = StringArgumentType.getString(it, "voltage")
                                                val voltage = Voltage.entries.firstOrNull { entry -> entry.serializedName == raw }
                                                if (voltage == null) {
                                                    it.source.sendFailure(Component.translatable("power.cmd.choose", "lv | mv | hv | ehv"))
                                                    0
                                                } else {
                                                    link(
                                                        it.source,
                                                        BlockPosArgument.getLoadedBlockPos(it, "from"),
                                                        BlockPosArgument.getLoadedBlockPos(it, "to"),
                                                        voltage
                                                    )
                                                }
                                            }
                                        )
                                )
                        )
                )
                .then(
                    Commands.literal("mode")
                        .then(
                            Commands.argument("pos", BlockPosArgument.blockPos())
                                .then(
                                    Commands.argument("mode", StringArgumentType.word()).executes {
                                        val raw = StringArgumentType.getString(it, "mode")
                                        val mode = TerminalMode.entries.firstOrNull { entry -> entry.serializedName == raw }
                                        if (mode == null) {
                                            it.source.sendFailure(Component.translatable("power.cmd.choose", "from_machine | to_machine | both | off"))
                                            0
                                        } else {
                                            report(it.source, PowerNetwork.operatorMode(it.source.level, BlockPosArgument.getLoadedBlockPos(it, "pos"), mode))
                                        }
                                    }
                                )
                        )
                )
                .then(
                    Commands.literal("switch")
                        .then(
                            Commands.argument("pos", BlockPosArgument.blockPos())
                                .then(
                                    Commands.argument("state", StringArgumentType.word()).executes {
                                        val raw = StringArgumentType.getString(it, "state")
                                        if (raw != "open" && raw != "closed") {
                                            it.source.sendFailure(Component.translatable("power.cmd.choose", "open | closed"))
                                            0
                                        } else {
                                            report(
                                                it.source,
                                                PowerNetwork.operatorSwitch(
                                                    it.source.level,
                                                    BlockPosArgument.getLoadedBlockPos(it, "pos"),
                                                    raw == "closed"
                                                )
                                            )
                                        }
                                    }
                                )
                        )
                )
                .then(
                    Commands.literal("step")
                        .then(
                            Commands.argument("pos", BlockPosArgument.blockPos())
                                .then(
                                    Commands.argument("dir", StringArgumentType.word()).executes {
                                        val raw = StringArgumentType.getString(it, "dir")
                                        if (raw != "up" && raw != "down") {
                                            it.source.sendFailure(Component.translatable("power.cmd.choose", "up | down"))
                                            0
                                        } else {
                                            report(
                                                it.source,
                                                PowerNetwork.operatorStep(
                                                    it.source.level,
                                                    BlockPosArgument.getLoadedBlockPos(it, "pos"),
                                                    raw == "up"
                                                )
                                            )
                                        }
                                    }
                                )
                        )
                )
                .then(Commands.literal("export").executes { export(it.source) })
                .then(Commands.literal("restore").executes { restore(it.source) })
                .then(
                    Commands.literal("forget").then(Commands.argument("x", IntegerArgumentType.integer())
                        .then(Commands.argument("y", IntegerArgumentType.integer())
                            .then(Commands.argument("z", IntegerArgumentType.integer())
                                .executes {
                                    forget(
                                        it.source,
                                        BlockPos(
                                            IntegerArgumentType.getInteger(it, "x"),
                                            IntegerArgumentType.getInteger(it, "y"),
                                            IntegerArgumentType.getInteger(it, "z")
                                        ),
                                        false
                                    )
                                }
                                .then(Commands.literal("confirm").executes {
                                    forget(
                                        it.source,
                                        BlockPos(
                                            IntegerArgumentType.getInteger(it, "x"),
                                            IntegerArgumentType.getInteger(it, "y"),
                                            IntegerArgumentType.getInteger(it, "z")
                                        ),
                                        true
                                    )
                                }))))
                )
        )
    }

    private fun link(source: CommandSourceStack, from: BlockPos, to: BlockPos, voltage: Voltage?): Int {
        return report(source, PowerNetwork.operatorLink(source.level, from, to, voltage))
    }

    private fun report(source: CommandSourceStack, result: PowerNetwork.Result): Int {
        if (!result.success) {
            source.sendFailure(result.message)
            return 0
        }
        source.sendSuccess({ result.message }, true)
        return 1
    }

    private fun showNode(source: CommandSourceStack, pos: BlockPos): Int {
        val level = source.level
        val data = PowerSavedData.get(level)
        val node = data.nodeAt(pos)
        if (node == null) {
            source.sendFailure(Component.translatable("power.msg.no_node"))
            return 0
        }
        source.sendSuccess({
            Component.translatable("power.cmd.node", node.id.toString(), level.getBlockState(pos).block.name,
                Component.translatable("power.panel.ports", data.spansOf(node.id).size, node.ports.size),
                Component.translatable(PowerNetwork.status(level, node).key))
        }, false)
        if (node.kind == dev.lineworks.power.NodeKind.TERMINAL) {
            source.sendSuccess({ Component.translatable("power.mode.${node.mode.serializedName}") }, false)
        }
        data.spansOf(node.id).forEach { span ->
            val volts = if (span.a == node.id) span.voltsA else span.voltsB
            fun format(value: Double, digits: Int) = String.format(java.util.Locale.ROOT, "%.${digits}f", value)
            source.sendSuccess({ Component.translatable("power.cmd.span",
                span.id.toString(), span.meters, format(volts, 2), format(span.amps, 3), span.voltage.ratedAmps.toInt(),
                format(volts * span.amps, 2), format(span.wattsLost, 3), format(span.ohms, 4),
                format(span.temperature, 1), span.overloadTicks) }, false)
        }
        return 1
    }

    private fun trace(source: CommandSourceStack, pos: BlockPos): Int {
        PowerNetwork.describe(source.level, pos).forEach { source.sendSuccess({ it }, false) }
        return 1
    }

    private fun check(source: CommandSourceStack, unused: Boolean): Int {
        val data = PowerSavedData.get(source.level)
        var issues = 0
        val positions = HashSet<BlockPos>()
        for (node in data.nodes.values) {
            if (!positions.add(node.pos)) {
                issues++
                source.sendSuccess({ Component.translatable("power.cmd.duplicate", node.pos.toShortString()) }, false)
            }
        }
        for (span in data.spans.values) {
            if (span.a !in data.nodes || span.b !in data.nodes) {
                issues++
                source.sendSuccess({ Component.translatable("power.cmd.orphan", span.id.toString()) }, false)
            }
        }
        data.diagnostics.forEach { source.sendSuccess({ Component.literal(it) }, false) }
        source.sendSuccess({ Component.translatable("power.cmd.check", data.nodes.size, data.spans.size, issues) }, false)
        return 1
    }

    private fun export(source: CommandSourceStack): Int {
        val level = source.level
        val data = PowerSavedData.get(level)
        val dir = level.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("lineworks-power")
        Files.createDirectories(dir)
        val file = dir.resolve("export-${level.dimension().location().path}-${System.currentTimeMillis()}.txt")
        val text = buildString {
            appendLine("revision ${data.revision}")
            data.nodes.values.forEach { appendLine("node ${it.id} ${it.pos} ${it.kind}") }
            data.spans.values.forEach { appendLine("span ${it.id} ${it.a} ${it.b} ${it.meters}") }
            data.diagnostics.forEach { appendLine("diag $it") }
        }
        Files.writeString(file, text)
        source.sendSuccess({ Component.translatable("power.cmd.export", file.toString()) }, true)
        return 1
    }

    private fun restore(source: CommandSourceStack): Int {
        val level = source.level
        val file = level.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
            .resolve("data").resolve(PowerSavedData.NAME + ".dat")
        val backup = file.resolveSibling(PowerSavedData.NAME + ".bak")
        if (!Files.exists(backup)) {
            source.sendFailure(Component.translatable("power.cmd.no_backup"))
            return 0
        }
        Files.copy(backup, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        source.sendSuccess({ Component.translatable("power.cmd.restored") }, true)
        return 1
    }

    private fun forget(source: CommandSourceStack, pos: BlockPos, confirm: Boolean): Int {
        val data = PowerSavedData.get(source.level)
        val node = data.nodeAt(pos)
        if (node == null) {
            source.sendFailure(Component.translatable("power.msg.no_node"))
            return 0
        }
        val be = source.level.getBlockEntity(pos)
        if (be != null) {
            source.sendFailure(Component.translatable("power.cmd.present"))
            return 0
        }
        if (!confirm) {
            source.sendSuccess({ Component.translatable("power.cmd.confirm", node.id.toString(),
                "/lineworks forget ${pos.x} ${pos.y} ${pos.z} confirm") }, false)
            return 1
        }
        PowerNetwork.destroyNode(source.level, pos)
        source.sendSuccess({ Component.translatable("power.cmd.removed", node.id.toString()) }, true)
        return 1
    }
}
