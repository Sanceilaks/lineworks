package dev.lineworks.power.network

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.ItemInteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.PacketDistributor
import dev.lineworks.power.ContactState
import dev.lineworks.power.GridSounds
import dev.lineworks.power.machine.LineDemand
import dev.lineworks.power.NodeKind
import dev.lineworks.power.PowerCurve
import dev.lineworks.power.PowerConfig
import dev.lineworks.power.PowerRegistry
import dev.lineworks.power.StopReason
import dev.lineworks.power.TerminalMode
import dev.lineworks.power.Voltage
import dev.lineworks.power.WireSpool
import dev.lineworks.power.block.PowerNodeBlock
import dev.lineworks.power.block.PowerNodeBlockEntity
import dev.lineworks.power.item.SpoolItem
import dev.lineworks.power.machine.MachineContact
import net.minecraft.ChatFormatting
import dev.lineworks.power.net.SelectPayload
import dev.lineworks.power.net.SpanSync
import java.util.UUID
import kotlin.math.max

/** Серверные операции сети: загрузка узлов, монтаж, тик передачи и возврат провода. */
object PowerNetwork {
    private val loaded = HashMap<ServerLevel, MutableMap<UUID, PowerNodeBlockEntity>>()
    private val selections = HashMap<UUID, Selection>()
    private val cutterPick = HashMap<UUID, UUID>()
    var accepted = 0L
    var delivered = 0L
    var lost = 0L
    private val budget = dev.lineworks.power.physics.SolverBudget()
    private var scheduleTick = Long.MIN_VALUE

    fun beginTick() = budget.begin(System.nanoTime(), PowerConfig.budgetNanos())

    data class Selection(
        val dimension: String,
        val node: UUID,
        val port: Int,
        val voltage: Voltage,
        val until: Long,
        val hand: InteractionHand
    )

    fun data(level: ServerLevel) = PowerSavedData.get(level)

    private fun live(level: ServerLevel) = loaded.getOrPut(level) { HashMap() }
    internal fun loadedNode(level: ServerLevel, id: UUID) = loaded[level]?.get(id)

    fun onNodeLoaded(level: ServerLevel, be: PowerNodeBlockEntity) {
        val data = data(level)
        if (data.incompatible) {
            be.conflict = true
            return
        }
        val existing = data.nodes[be.nodeId]
        val atPos = data.nodeAt(be.blockPos)
        when {
            existing != null && existing.pos != be.blockPos -> {
                be.conflict = true
                data.isolate("uuid mismatch ${be.nodeId} at ${be.blockPos}")
                return
            }
            atPos != null && atPos.id != be.nodeId -> {
                be.conflict = true
                data.isolate("position conflict ${be.blockPos}")
                atPos.conflict = "replaced"
                return
            }
            existing == null -> {
                val block = be.blockState.block as PowerNodeBlock
                val node = PowerNode(
                    id = be.nodeId,
                    pos = be.blockPos,
                    kind = block.kind,
                    facing = be.blockState.getValue(PowerNodeBlock.FACING).serializedName,
                    ports = defaultPorts(block).toMutableList()
                )
                if (block.kind == NodeKind.TERMINAL) {
                    node.mode = be.blockState.getValue(PowerNodeBlock.MODE)
                }
                if (block.kind == NodeKind.TRANSFORMER) node.stepUp = be.blockState.getValue(PowerNodeBlock.STEP_UP)
                if (block.kind == NodeKind.BREAKER || block.kind == NodeKind.DISCONNECT) {
                    node.closed = !be.blockState.getValue(PowerNodeBlock.OPEN)
                }
                data.addNode(node)
            }
            else -> existing.pos = be.blockPos
        }
        live(level)[be.nodeId] = be
        if (be.kind() == NodeKind.STATION_INPUT) data.loadedInputs.add(be.nodeId)
        data.invalidateGrid(be.nodeId)
        if (existing == null && be.kind() == NodeKind.TERMINAL && be.blockState.getValue(PowerNodeBlock.MODE) == TerminalMode.OFF) {
            suggestMode(level, be)
        }
        // Старые миры хранят направление только в данных сети. Без этой записи
        // клиент оставит модель повышения, даже если трансформатор уже понижает.
        if (be.kind() == NodeKind.TRANSFORMER) {
            data.nodes[be.nodeId]?.let { updateTransformerState(level, be.blockPos, it) }
        }
        data.nodes[be.nodeId]?.let { reseatNode(level, it) }
        SpanSync.broadcastNode(level, be.blockPos)
    }

    fun onNodeUnloaded(level: ServerLevel, be: PowerNodeBlockEntity) {
        if (live(level).remove(be.nodeId, be)) data(level).loadedInputs.remove(be.nodeId)
        data(level).invalidateGrid(be.nodeId)
        be.contact.cache = null
        be.contact.state = ContactState.WAITING
    }

    private fun invalidateMasts(level: ServerLevel, span: PowerSpan) {
        if (span.voltage < Voltage.HV) return
        live(level)[span.a]?.mastDirty = true
        live(level)[span.b]?.mastDirty = true
    }

    fun destroyNode(level: ServerLevel, pos: BlockPos) {
        val data = data(level)
        val node = data.nodeAt(pos) ?: return
        val be = live(level)[node.id]
        val stored = (be?.energy ?: 0) + (be?.energyHigh ?: 0)
        // Координаты снимаем до удаления узла: иначе клиенту некуда отправить снятие провода.
        val attached = data.spansOf(node.id).mapNotNull { span -> data.view(span)?.let { span to it } }
        val spans = data.removeNode(node.id)
        live(level).remove(node.id)
        data.loadedInputs.remove(node.id)
        for (span in spans) {
            invalidateMasts(level, span)
            refund(level, pos, span, null)
        }
        for ((_, view) in attached) SpanSync.broadcastRemove(level, view)
        if (stored > 0) {
            data.isolate("removed charge $stored at $pos")
        }
    }

    fun useSpool(level: ServerLevel, player: Player, hand: InteractionHand, pos: BlockPos, hit: net.minecraft.world.phys.BlockHitResult): ItemInteractionResult {
        val stack = player.getItemInHand(hand)
        val spool = stack.item as? SpoolItem ?: return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION
        if (!player.canInteractWithBlock(pos, 0.0) || !level.mayInteract(player, pos) || !player.mayUseItemAt(pos, hit.direction, stack)) {
            return ItemInteractionResult.FAIL
        }
        val data = data(level)
        val node = data.nodeAt(pos) ?: return ItemInteractionResult.FAIL
        val current = selections[player.uuid]
        if (current == null || level.gameTime > current.until) {
            // Первый клик ещё не знает второй конец: клемма и коробка берут гнездо под прицелом,
            // остальные узлы — свободный шпиль ближе к точке клика.
            val port = pickPort(level, data, node, spool.voltage, hit.location, click = true)
            if (port == null) {
                val key = if (node.ports.none { it.voltage == spool.voltage }) "power.msg.class" else "power.msg.no_port"
                player.displayClientMessage(Component.translatable(key), true)
                return ItemInteractionResult.FAIL
            }
            selections[player.uuid] = Selection(level.dimension().location().toString(), node.id, port, spool.voltage, level.gameTime + PowerConfig.selectionSeconds * 20, hand)
            if (player is ServerPlayer) PacketDistributor.sendToPlayer(player, SelectPayload(true, pos.x, pos.y, pos.z, spool.voltage.serializedName, SpoolItem.meters(stack), port))
            player.displayClientMessage(Component.translatable("power.msg.select"), true)
            return ItemInteractionResult.SUCCESS
        }
        return finishInstall(level, player, hand, stack, spool, node, hit, current)
    }

    private fun finishInstall(
        level: ServerLevel, player: Player, hand: InteractionHand, stack: ItemStack, spool: SpoolItem,
        node: PowerNode, hit: net.minecraft.world.phys.BlockHitResult, current: Selection
    ): ItemInteractionResult {
        if (current.dimension != level.dimension().location().toString() || current.voltage != spool.voltage) {
            player.displayClientMessage(Component.translatable("power.msg.class"), true)
            return ItemInteractionResult.FAIL
        }
        val data = data(level)
        val start = data.nodes[current.node] ?: return ItemInteractionResult.FAIL
        if (start.conflict != null || node.conflict != null) {
            return ItemInteractionResult.FAIL
        }
        if (start.id == node.id) {
            player.displayClientMessage(Component.translatable("power.msg.self"), true)
            return ItemInteractionResult.FAIL
        }
        // На втором клике оба конца известны: шпиль садится ближе к другому узлу.
        // Клемма и коробка сохраняют гнездо, которое игрок указал кликом.
        val startPort = if (clickSocket(start, spool.voltage)) current.port
            else pickPort(level, data, start, spool.voltage, PowerCurve.anchor(node.pos), click = false)
        val port = pickPort(level, data, node, spool.voltage, PowerCurve.anchor(start.pos), click = true, hit = hit.location)
        if (startPort == null || data.portBusy(start.id, startPort)) {
            return ItemInteractionResult.FAIL
        }
        if (data.duplicate(start.id, startPort, node.id, port ?: -1)) {
            player.displayClientMessage(Component.translatable("power.msg.duplicate"), true)
            return ItemInteractionResult.FAIL
        }
        val meters = PowerCurve.lengthMeters(start.pos, node.pos)
        if (meters > spool.voltage.maxSpan()) {
            player.displayClientMessage(Component.translatable("power.msg.too_long", meters, spool.voltage.maxSpan()), true)
            return ItemInteractionResult.FAIL
        }
        if (!player.isCreative && SpoolItem.meters(stack) < meters) {
            player.displayClientMessage(Component.translatable("power.msg.short", SpoolItem.meters(stack), meters), true)
            return ItemInteractionResult.FAIL
        }
        when (trace(level, start.pos, node.pos)) {
            Trace.UNLOADED -> {
                player.displayClientMessage(Component.translatable("power.msg.unloaded"), true)
                return ItemInteractionResult.FAIL
            }
            Trace.BLOCKED -> {
                player.displayClientMessage(Component.translatable("power.msg.blocked"), true)
                return ItemInteractionResult.FAIL
            }
            Trace.CLEAR -> {}
        }
        if (port == null) {
            // Занятое гнездо и неподключённая катушка не создают перенапряжения.
            val overvoltage = node.ports.isNotEmpty() && node.ports.all { it.voltage.volts < spool.voltage.volts }
            if (overvoltage && PowerConfig.explosionsEnabled() && !data.incompatible &&
                current.hand == hand && start.ports.getOrNull(startPort)?.voltage == spool.voltage &&
                live(level)[node.id]?.blockPos == node.pos && conducts(level, start) &&
                live(level).values.any { source ->
                    !source.conflict && sourceEnergy(data, source, spool.voltage) > 0 &&
                        findPath(level, data, source.nodeId, start.id, spool.voltage) != null
                }) {
                cancelSelect(player)
                if (!player.isCreative) SpoolItem.setMeters(stack, SpoolItem.meters(stack) - meters)
                if (level.destroyBlock(node.pos, false, player)) flashover(level, node.pos.center)
                player.displayClientMessage(Component.translatable("power.msg.overvoltage").withStyle(ChatFormatting.RED), true)
                return ItemInteractionResult.SUCCESS
            }
            val key = if (node.ports.none { it.voltage == spool.voltage }) "power.msg.class" else "power.msg.no_port"
            player.displayClientMessage(Component.translatable(key), true)
            return ItemInteractionResult.FAIL
        }
        data.journal += "install ${player.uuid} ${start.id} ${node.id} $meters"
        val span = PowerSpan(UUID.randomUUID(), start.id, startPort, node.id, port, spool.voltage, meters, !player.isCreative)
        data.addSpan(span)
        invalidateMasts(level, span)
        if (!player.isCreative) SpoolItem.setMeters(stack, SpoolItem.meters(stack) - meters)
        selections.remove(player.uuid)
        if (player is ServerPlayer) PacketDistributor.sendToPlayer(player, SelectPayload(false, 0, 0, 0, spool.voltage.serializedName, SpoolItem.meters(stack)))
        SpanSync.broadcastAdd(level, span)
        GridSounds.play(level, node.pos, GridSounds.attach, pitch = 1.1f - .16f * spool.voltage.ordinal)
        player.displayClientMessage(Component.translatable("power.msg.linked", meters), true)
        data.journal.removeLastOrNull()
        return ItemInteractionResult.SUCCESS
    }

    /**
     * Соединяет два уже поставленных узла без игрока и без списания катушки.
     * Нужна оператору и демонстрационному стенду: обычный монтаж требует ПКМ катушкой.
     */
    data class Result(val success: Boolean, val message: Component)
    private fun error(key: String, vararg args: Any) = Result(false, Component.translatable(key, *args))

    fun operatorLink(level: ServerLevel, from: BlockPos, to: BlockPos, requested: Voltage?): Result {
        val data = data(level)
        val start = data.nodeAt(from) ?: return error("power.msg.no_node")
        val end = data.nodeAt(to) ?: return error("power.msg.no_node")
        if (start.id == end.id) return error("power.msg.self")
        val voltage = requested ?: sharedVoltage(data, start, end) ?: return error("power.msg.no_port")
        val startPort = pickPort(level, data, start, voltage, PowerCurve.anchor(end.pos), click = false)
            ?: return error("power.msg.no_port")
        val endPort = pickPort(level, data, end, voltage, PowerCurve.anchor(start.pos), click = false)
            ?: return error("power.msg.no_port")
        if (data.duplicate(start.id, startPort, end.id, endPort)) return error("power.msg.duplicate")
        val meters = PowerCurve.lengthMeters(start.pos, end.pos)
        if (meters > voltage.maxSpan()) return error("power.msg.too_long", meters, voltage.maxSpan())
        when (trace(level, start.pos, end.pos)) {
            Trace.UNLOADED -> return error("power.msg.unloaded")
            Trace.BLOCKED -> return error("power.msg.blocked")
            Trace.CLEAR -> {}
        }
        val span = PowerSpan(UUID.randomUUID(), start.id, startPort, end.id, endPort, voltage, meters, false)
        data.addSpan(span)
        invalidateMasts(level, span)
        SpanSync.broadcastAdd(level, span)
        return Result(true, Component.translatable("power.msg.linked", meters))
    }

    fun operatorMode(level: ServerLevel, pos: BlockPos, mode: TerminalMode): Result {
        val data = data(level)
        val node = data.nodeAt(pos) ?: return error("power.msg.no_node")
        if (node.kind != NodeKind.TERMINAL) return error("power.cmd.not_terminal")
        node.mode = mode
        data.invalidateGrid(node.id)
        node.stop = StopReason.NONE
        live(level)[node.id]?.let { be ->
            be.requestStorage(level.gameTime, 0)
            be.invalidateContact()
            level.setBlock(pos, be.blockState.setValue(PowerNodeBlock.MODE, mode), 2)
        }
        level.invalidateCapabilities(pos)
        data.setDirty()
        SpanSync.broadcastNode(level, pos)
        return Result(true, Component.translatable("power.mode.${mode.serializedName}"))
    }

    fun operatorContact(level: ServerLevel, pos: BlockPos): Component {
        val data = data(level)
        val node = data.nodeAt(pos) ?: return Component.translatable("power.msg.no_node")
        val be = live(level)[node.id] ?: return Component.translatable(StopReason.END_UNLOADED.key)
        val storage = be.contact.storage()
        fun flag(value: Boolean?) = Component.translatable(if (value == true) "gui.yes" else "gui.no")
        return Component.translatable("power.cmd.contact", Component.translatable("power.contact.${be.contact.state.name.lowercase()}"),
            be.energy, storage?.energyStored?.toString() ?: "—", flag(storage?.canExtract()), flag(storage?.canReceive()))
    }

    fun operatorSwitch(level: ServerLevel, pos: BlockPos, closed: Boolean): Result {
        val data = data(level)
        val node = data.nodeAt(pos) ?: return error("power.msg.no_node")
        if (node.kind != NodeKind.DISCONNECT && node.kind != NodeKind.BREAKER) return error("power.cmd.not_switch")
        node.closed = closed
        data.invalidateGrid(node.id)
        if (closed) node.tripped = false
        updateSwitchState(level, pos, node)
        data.setDirty()
        SpanSync.broadcastNode(level, pos)
        return Result(true, Component.translatable(if (closed) "power.cmd.closed" else "power.cmd.open"))
    }

    fun operatorStep(level: ServerLevel, pos: BlockPos, stepUp: Boolean): Result {
        val data = data(level)
        val node = data.nodeAt(pos) ?: return error("power.msg.no_node")
        if (node.kind != NodeKind.TRANSFORMER) return error("power.cmd.not_transformer")
        val be = live(level)[node.id]
        if (be != null && (be.energy > 0 || be.energyHigh > 0)) return error("power.msg.drain")
        node.stepUp = stepUp
        updateTransformerState(level, pos, node)
        data.setDirty()
        SpanSync.broadcastNode(level, pos)
        return Result(true, Component.translatable(if (stepUp) "power.msg.step_up" else "power.msg.step_down"))
    }

    private fun sharedVoltage(data: PowerSavedData, start: PowerNode, end: PowerNode): Voltage? {
        return Voltage.entries.firstOrNull { voltage ->
            freePort(data, start, voltage) != null && freePort(data, end, voltage) != null
        }
    }

    fun cancelSelect(player: Player) {
        selections.remove(player.uuid)
        cutterPick.remove(player.uuid)
        if (player is ServerPlayer) PacketDistributor.sendToPlayer(player, SelectPayload(false, 0, 0, 0, "lv", 0))
        player.displayClientMessage(Component.translatable("power.msg.cancel"), true)
    }

    fun clearPlayer(player: Player) {
        selections.remove(player.uuid)
        cutterPick.remove(player.uuid)
    }

    fun useCutters(level: ServerLevel, player: Player, pos: BlockPos, hit: Vec3): ItemInteractionResult {
        val data = data(level)
        val node = data.nodeAt(pos) ?: return ItemInteractionResult.FAIL
        val spans = data.spansOf(node.id)
        if (spans.isEmpty()) return ItemInteractionResult.FAIL
        val previous = cutterPick[player.uuid]
        // Кусачки снимают провод с того шпиля, на который смотрит игрок.
        val score = if (node.kind == NodeKind.TRANSFORMER) {
            val facing = level.getBlockState(pos).getValue(PowerNodeBlock.FACING)
            spans.sumOf { span ->
                val other = data.nodes[if (span.a == node.id) span.b else span.a] ?: return@sumOf 0.0
                PowerCurve.swapScore(pos, facing, span.voltage, PowerCurve.anchor(other.pos))
            }
        } else 0.0
        val nearest = spans.minOf { spanPinDistance(level, node, it, hit, score) }
        val candidates = spans.filter { spanPinDistance(level, node, it, hit, score) <= nearest + 1e-8 }
        val chosen = candidates.firstOrNull { it.id == previous } ?: candidates.minBy { it.id }
        if (previous != chosen.id) {
            cutterPick[player.uuid] = chosen.id
            player.displayClientMessage(Component.translatable("power.msg.cut_confirm", chosen.meters), true)
            return ItemInteractionResult.SUCCESS
        }
        cutterPick.remove(player.uuid)
        data.removeSpan(chosen.id)
        invalidateMasts(level, chosen)
        refund(level, pos, chosen, player)
        SpanSync.broadcastRemove(level, chosen)
        data.nodes[chosen.a]?.let { reseatNode(level, it) }
        data.nodes[chosen.b]?.let { reseatNode(level, it) }
        GridSounds.play(level, pos, GridSounds.snip, pitch = 1.1f - .16f * chosen.voltage.ordinal)
        player.displayClientMessage(Component.translatable("power.msg.cut"), true)
        return ItemInteractionResult.SUCCESS
    }

    fun useWrench(level: ServerLevel, player: Player, pos: BlockPos) {
        val data = data(level)
        val node = data.nodeAt(pos) ?: return
        when (node.kind) {
            NodeKind.TERMINAL -> {
                operatorMode(level, pos, node.mode.next())
                player.displayClientMessage(Component.translatable("power.mode.${node.mode.serializedName}"), true)
                return
            }
            NodeKind.TRANSFORMER -> {
                val be = live(level)[node.id]
                if (be != null && (be.energy > 0 || be.energyHigh > 0)) {
                    player.displayClientMessage(Component.translatable("power.msg.drain"), true)
                    return
                }
                node.stepUp = !node.stepUp
                updateTransformerState(level, pos, node)
                player.displayClientMessage(Component.translatable(if (node.stepUp) "power.msg.step_up" else "power.msg.step_down"), true)
            }
            NodeKind.BREAKER -> {
                if (node.tripped) {
                    node.tripped = false
                    node.closed = true
                    data.invalidateGrid(node.id)
                    updateSwitchState(level, pos, node)
                    player.displayClientMessage(Component.translatable("power.msg.reset"), true)
                }
            }
            else -> {}
        }
        data.setDirty()
        SpanSync.broadcastNode(level, pos)
    }

    fun toggleSwitch(level: ServerLevel, player: Player, pos: BlockPos) {
        val node = data(level).nodeAt(pos) ?: return
        if (node.tripped) {
            player.displayClientMessage(Component.translatable("power.msg.tripped"), true)
            return
        }
        node.closed = !node.closed
        data(level).invalidateGrid(node.id)
        updateSwitchState(level, pos, node)
        data(level).setDirty()
        SpanSync.broadcastNode(level, pos)
    }

    fun readRedstone(level: ServerLevel, pos: BlockPos) {
        val node = data(level).nodeAt(pos) ?: return
        val powered = level.hasNeighborSignal(pos)
        val state = level.getBlockState(pos)
        if (state.getValue(PowerNodeBlock.POWERED) != powered) {
            level.setBlock(pos, state.setValue(PowerNodeBlock.POWERED, powered), 3)
        }
        if (powered) {
            node.closed = false
            data(level).invalidateGrid(node.id)
            updateSwitchState(level, pos, node)
            data(level).setDirty()
        }
    }

    fun tick(level: ServerLevel) {
        val data = data(level)
        if (data.incompatible) return
        val started = System.nanoTime()
        expireSelections(level)
        if (data.nodes.isNotEmpty()) {
            if (data.spans.isNotEmpty() || data.loadedInputs.isNotEmpty()) transfer(level, data)
            convert(level, data)
            protect(level, data)
        }
        data.recordTick(System.nanoTime() - started)
    }

    private fun expireSelections(level: ServerLevel) {
        val iterator = selections.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (level.gameTime > entry.value.until) iterator.remove()
        }
    }

    private fun transfer(level: ServerLevel, data: PowerSavedData) {
        val grid = data.grid ?: GridPlan(level, data).also { data.grid = it }
        grid.refresh(level, data)
        val machines = live(level)
        for (id in data.loadedInputs) {
            val input = machines[id] ?: continue
            val output = input.stationPeer()
            val voltage = input.voltage()
            // A bypass wire must not turn a station into its own customer.
            val upstream = grid.branch(input.nodeId, voltage)
            val bypass = output != null && voltage == output.voltage() && upstream != null &&
                upstream === grid.branch(output.nodeId, voltage)
            val rate = if (output != null && !bypass && machines[output.nodeId] === output)
                minOf(voltage.rate(), output.voltage().rate(),
                    if (output.lineLimit > 0) output.lineLimit + output.lineLimit / 8 else Int.MAX_VALUE) else 0
            input.station.begin(level.gameTime, input.energy, rate, voltage != output?.voltage())
        }
        val watts = PowerConfig.wattsPerTickFE()
        val ambient = PowerConfig.ambientCelsius()
        for (branch in grid.components) {
            val voltage = branch.voltage
            val dispatch = branch.dispatch
            var powered = false
            var balance = 0L
            var hasStorage = false
            for (i in branch.ports) {
                val be = machines[branch.nodes[i].id]
                dispatch.limits[i] = 0
                if (be == null || be.conflict || be.isRemoved || !be.assembled(level)) continue
                if (branch.nodes[i].mode == TerminalMode.BOTH) {
                    hasStorage = true
                    continue
                }
                val available = sourceEnergy(data, be, voltage)
                if (available > 0) {
                    powered = true
                    dispatch.limits[i] = -available
                } else {
                    dispatch.limits[i] = sinkSpace(data, be, voltage, level.gameTime)
                }
                balance -= dispatch.limits[i]
            }
            if (hasStorage) {
                // Сначала обслуживаем обычные машины. Все накопители одной сети получают
                // одно направление: они не могут гонять энергию друг через друга.
                for (i in branch.ports) {
                    val node = branch.nodes[i]
                    if (node.mode != TerminalMode.BOTH) continue
                    val be = machines[node.id] ?: continue
                    if (be.conflict || be.isRemoved) continue
                    node.stop = StopReason.NONE
                    if (balance < 0) {
                        val need = minOf(-balance, voltage.bufferSize().toLong()).toInt()
                        val available = minOf(be.energy, need)
                        dispatch.limits[i] = -available
                        balance += available
                        if (available > 0) powered = true
                        be.requestStorage(level.gameTime, need)
                    } else {
                        val room = be.lineDemand(voltage.rate(), level.gameTime)
                        val charge = minOf(balance, room.toLong()).toInt()
                        dispatch.limits[i] = charge
                        balance -= charge
                        be.requestStorage(level.gameTime, -voltage.bufferSize())
                    }
                }
            }
            val same = branch.seen?.contentEquals(dispatch.limits) == true
            if (branch.seen == null || branch.seen!!.size != dispatch.limits.size) branch.seen = dispatch.limits.copyOf()
            else dispatch.limits.copyInto(branch.seen!!)
            if (same && branch.sleeping && !branch.circuit.pending && !dispatch.deferred) continue
            branch.sleeping = false
            if (!powered && !branch.energized) {
                branch.sleeping = true
                continue
            }
            val now = System.nanoTime()
            if (!budget.admit(now)) {
                hold(branch, level.gameTime)
                continue
            }
            branch.circuit.deadlineNanos = if (now >= budget.deadline) now + PowerConfig.budgetNanos() else budget.deadline
            branch.energized = powered
            dispatch.remainder = branch.ledger.lossRemainder
            val solves = branch.circuit.solves
            val solved = powered && dispatch.calculate(watts)
            if (branch.circuit.solves != solves) branch.recordSolve(level.gameTime)
            if (!solved && (dispatch.deferred || branch.circuit.pending)) {
                hold(branch, level.gameTime)
                continue
            }
            branch.skipped = false
            if (solved && dispatch.spent > 0) {
                // Все порты принадлежат нашим буферам. Внешние механизмы не вызываются между чтением и записью.
                for (i in branch.ports) {
                    val amount = dispatch.transfer[i]
                    if (amount == 0) continue
                    val node = branch.nodes[i]
                    val be = machines.getValue(node.id)
                    if (amount < 0) takeEnergy(be, voltage, -amount)
                    else giveEnergy(be, voltage, amount, node, dispatch.allocated[i])
                    be.setChanged()
                    node.lastFlow = kotlin.math.abs(amount.toLong())
                    node.lastTick = level.gameTime
                }
                branch.ledger.lossRemainder = dispatch.remainder
                accepted += dispatch.spent
                delivered += dispatch.received
                lost += dispatch.spent - dispatch.received
                data.setDirty()
            }
            for (i in branch.spans.indices) {
                val span = branch.spans[i]
                span.amps = if (solved) kotlin.math.abs(branch.circuit.amperes(i)) else 0.0
                span.voltsA = if (solved) branch.circuit.volts(branch.a[i]) else 0.0
                span.voltsB = if (solved) branch.circuit.volts(branch.b[i]) else 0.0
                if (span.amps != 0.0 || span.temperature != ambient || span.overloadTicks > 0) data.hot.add(span)
                if (voltage >= Voltage.HV && span.amps > 1e-7 && level.gameTime >= span.nextActivityTick) {
                    span.nextActivityTick = level.gameTime + 4
                    SpanSync.activity(level, data, span)
                }
            }
            branch.lastSpent = if (solved) dispatch.spent else 0L
            branch.lastLoss = if (solved) (branch.circuit.wattsLost + dispatch.regulatorWatts) / watts else 0.0
            branch.recordUpdate(level.gameTime, System.nanoTime() - now, if (solved) dispatch.received else 0L)
            branch.sleeping = (!powered || (solved && dispatch.spent == 0L)) && branch.spans.all {
                it.amps == 0.0 && it.temperature == ambient && it.overloadTicks == 0
            }
        }
    }

    /** Расчёт не подтверждён. Прежние токи оставляем, нагрев на этом тике не двигаем. */
    private fun hold(branch: GridPlan.Branch, tick: Long) {
        branch.skipped = true
        branch.sleeping = false
        for (span in branch.spans) span.deferredHeatTick = tick
    }

    internal fun sourceEnergy(data: PowerSavedData, be: PowerNodeBlockEntity, voltage: Voltage): Int {
        val node = data.nodes[be.nodeId] ?: return 0
        return when {
            be.kind() == NodeKind.STATION_OUTPUT && voltage == be.voltage() ->
                be.stationPeer()?.takeIf { it.nodeId in data.loadedInputs }?.let {
                    minOf(it.energy, it.station.available, if (be.lineLimit > 0) be.lineLimit else Int.MAX_VALUE)
                } ?: 0
            be.kind() == NodeKind.TERMINAL && voltage == be.voltage() && node.mode == TerminalMode.FROM_MACHINE -> be.energy
            be.kind() == NodeKind.TRANSFORMER -> {
                val output = if (node.stepUp) be.voltage().higher() else be.voltage()
                if (output != voltage) 0 else minOf(be.voltage().higher().rate(),
                    if (node.stepUp) be.energyHigh else be.energy)
            }
            else -> 0
        }
    }

    private fun sinkSpace(data: PowerSavedData, be: PowerNodeBlockEntity, voltage: Voltage, time: Long): Int {
        val node = data.nodes[be.nodeId] ?: return 0
        return when {
            be.kind() == NodeKind.STATION_INPUT && voltage == be.voltage() -> be.station.request
            be.kind() == NodeKind.TERMINAL && voltage == be.voltage() && node.mode == TerminalMode.TO_MACHINE ->
                be.lineDemand(voltage.rate(), time)
            be.kind() == NodeKind.TRANSFORMER -> {
                val input = if (node.stepUp) be.voltage() else be.voltage().higher()
                if (input != voltage) 0
                else {
                    val stored = if (node.stepUp) be.energy else be.energyHigh
                    // Ввод объединяет все линии нижней стороны. Лимит общий для трансформатора.
                    val high = be.voltage().higher()
                    LineDemand.transformer(high.bufferSize() - stored, voltage.rate(), high.rate(), be.previousDraw)
                }
            }
            else -> 0
        }
    }

    private fun takeEnergy(be: PowerNodeBlockEntity, voltage: Voltage, amount: Int) {
        if (be.kind() == NodeKind.STATION_OUTPUT) {
            val input = checkNotNull(be.stationPeer())
            input.energy -= amount
            input.station.draw = amount
            input.setChanged()
            return
        }
        if (be.kind() == NodeKind.TRANSFORMER) be.transformerDraw = amount
        if (voltage == be.voltage()) be.energy -= amount else be.energyHigh -= amount
    }

    private fun giveEnergy(be: PowerNodeBlockEntity, voltage: Voltage, amount: Int, node: PowerNode, allocated: Int) {
        if (be.kind() == NodeKind.STATION_INPUT) {
            be.station.receive(allocated, amount)
            val converting = be.stationPeer()?.voltage() != voltage
            val total = node.conversionRemainder + if (converting) amount * PowerConfig.conversionLossPercent else 0
            node.conversionRemainder = total % 100
            be.energy += amount - total / 100
            lost += total / 100
            return
        }
        if (voltage == be.voltage()) be.energy += amount else be.energyHigh += amount
    }

    private fun convert(level: ServerLevel, data: PowerSavedData) {
        for (be in live(level).values) {
            if (be.kind() != NodeKind.TRANSFORMER) continue
            be.previousDraw = be.transformerDraw
            be.transformerDraw = 0
            if (be.conflict || !be.assembled(level)) continue
            val node = data.nodes[be.nodeId] ?: continue
            if (node.conflict != null) continue
            val high = be.voltage().higher()
            val input = if (node.stepUp) be.energy else be.energyHigh
            val output = if (node.stepUp) be.energyHigh else be.energy
            val moved = minOf(input, high.rate(), high.bufferSize() - output)
            if (moved <= 0) continue
            be.driveFan(level, moved, high.rate())
            val total = moved.toLong() * PowerConfig.conversionLossPercent + node.conversionRemainder
            val produced = moved - (total / 100).toInt()
            node.conversionRemainder = (total % 100).toInt()
            if (node.stepUp) {
                be.energy -= moved
                be.energyHigh += produced
            } else {
                be.energyHigh -= moved
                be.energy += produced
            }
            be.setChanged()
            data.setDirty()
            lost += (moved - produced)
        }
    }

    // Несколько пролётов одной линии могут нагреться одновременно.
    private val lastWarning = java.util.WeakHashMap<ServerPlayer, Int>()

    private fun protect(level: ServerLevel, data: PowerSavedData) {
        val ambient = PowerConfig.ambientCelsius()
        if (!data.heatReady) {
            for (span in data.spans.values) {
                if (span.temperature != ambient || span.overloadTicks > 0 || span.amps != 0.0) data.hot.add(span)
            }
            data.heatReady = true
        }
        var failure: PowerSpan? = null
        var tripped = false
        val heated = data.hot.toList()
        for (span in heated) {
            if (span.removed) {
                data.hot.remove(span)
                continue
            }
            if (span.updateHeat(ambient, level.gameTime)) data.setDirty()
            else if (span.deferredHeatTick == level.gameTime) continue
            if (span.amps > 0 && PowerConfig.breakerEnabled()) {
                for (end in 0..1) {
                    val id = if (end == 0) span.a else span.b
                    val node = data.nodes[id] ?: continue
                    val breaker = node.breaker ?: continue
                    if (!node.closed || node.tripped || !breaker.sample(span.amps, level.gameTime, live(level)[id]?.isFeeder() == true)) continue
                    tripped = true
                    node.tripped = true
                    node.closed = false
                    data.invalidateGrid(node.id)
                    node.stop = StopReason.OVERLOAD
                    updateSwitchState(level, node.pos, node)
                    SpanSync.broadcastNode(level, node.pos)
                    data.setDirty()
                }
            }
            val warn = span.startHeatWarning(level.gameTime)
            if (!span.overloaded) {
                if (span.overloadTicks > 0) {
                    span.overloadTicks = 0
                    data.setDirty()
                }
                if (span.amps == 0.0 && span.temperature == ambient && span.overloadTicks == 0) data.hot.remove(span)
                continue
            }
            span.overloadTicks = minOf(2400, span.overloadTicks + 1)
            val pos = live(level)[span.a]?.blockPos ?: live(level)[span.b]?.blockPos
            if (warn && pos != null) {
                for (player in level.players()) {
                    if (player.distanceToSqr(pos.center) > PowerConfig.warningRadius * PowerConfig.warningRadius) continue
                    val last = lastWarning[player]
                    if (last != null && player.tickCount - last < PowerConfig.warningCooldownTicks) continue
                    lastWarning[player] = player.tickCount
                    if (PowerConfig.playWarnings) player.playNotifySound(GridSounds.overload.get(), net.minecraft.sounds.SoundSource.BLOCKS, .32f, 1f)
                    if (PowerConfig.showWarnings) player.displayClientMessage(Component.translatable("power.msg.hot_wire",
                        (span.loadRatio * 100).toInt()).withStyle(ChatFormatting.RED), true)
                }
            }
            if (pos == null) continue
            if (span.temperature < PowerSpan.FAILURE_C) {
                val emergency = span.loadRatio >= PowerSpan.EMERGENCY
                if (span.sparking && level.gameTime % (if (emergency) PowerConfig.emergencyIntervalTicks else PowerConfig.sparkIntervalTicks) == 0L) {
                    if (PowerConfig.playSparks) GridSounds.play(level, pos, GridSounds.overload, if (emergency) .35f else .18f, 1.2f)
                    if (PowerConfig.showSparks) level.sendParticles(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK,
                        pos.x + .5, pos.y + .8, pos.z + .5, PowerConfig.sparkCount, .25, .25, .25, .08)
                }
                continue
            }
            if (failure == null || span.temperature > failure.temperature) failure = span
        }
        // После разрыва пути остальные токи нужно вычислить заново.
        if (!tripped && failure != null && PowerConfig.explosionsEnabled()) {
            val span = failure
            val pos = live(level)[span.a]?.blockPos ?: live(level)[span.b]?.blockPos ?: return
            data.removeSpan(span.id) ?: return
            invalidateMasts(level, span)
            SpanSync.broadcastRemove(level, span)
            data.nodes[span.a]?.let { reseatNode(level, it) }
            data.nodes[span.b]?.let { reseatNode(level, it) }
            flashover(level, pos.center)
        }
    }

    private fun flashover(level: ServerLevel, pos: Vec3) {
        GridSounds.play(level, BlockPos.containing(pos), GridSounds.flashover, 1.6f)
        level.sendParticles(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK,
            pos.x, pos.y, pos.z, PowerConfig.flashParticles, .35, .35, .35, .28)
        level.explode(null, pos.x, pos.y, pos.z, PowerConfig.explosionStrength.toFloat(), net.minecraft.world.level.Level.ExplosionInteraction.NONE)
    }

    private fun findPath(level: ServerLevel, data: PowerSavedData, from: UUID, to: UUID, voltage: Voltage): List<PowerSpan>? {
        val plan = data.routes ?: RoutePlan(data).also { data.routes = it }
        return plan.find(level, from, to, voltage)
    }

    internal fun conducts(level: ServerLevel, node: PowerNode): Boolean {
        if (node.conflict != null) return false
        if (PowerSavedData.isOpen(node)) return false
        if (node.kind.needsLoad || node.ports.any { it.voltage >= Voltage.HV }) {
            val be = live(level)[node.id] ?: return false
            if (!be.assembled(level)) return false
        }
        if ((node.kind == NodeKind.DISCONNECT || node.kind == NodeKind.BREAKER) &&
            live(level)[node.id]?.blockState?.getValue(PowerNodeBlock.POWERED) == true
        ) return false
        return true
    }

    private fun defaultPorts(block: PowerNodeBlock) =
        PowerCurve.nodePorts(block.kind, block.voltage).map { (index, tier) -> PortState(index, tier) }

    private fun freePort(data: PowerSavedData, node: PowerNode, voltage: Voltage): Int? {
        return node.ports.firstOrNull { it.voltage == voltage && !data.portBusy(node.id, it.index) }?.index
    }

    private fun clickSocket(node: PowerNode, voltage: Voltage) =
        node.ports.firstOrNull()?.voltage == voltage && (node.kind == NodeKind.TERMINAL || node.kind == NodeKind.JUNCTION || node.kind.station)

    private fun occupiedMask(data: PowerSavedData, node: PowerNode): Int {
        var used = 0
        for (socket in node.ports) if (data.portBusy(node.id, socket.index)) used = used or (1 shl socket.index)
        return used
    }

    private fun mount(level: ServerLevel, node: PowerNode): Triple<Direction, Int, Voltage>? {
        val state = level.getBlockState(node.pos)
        val block = state.block as? PowerNodeBlock ?: return null
        return Triple(state.getValue(PowerNodeBlock.FACING), state.getValue(PowerNodeBlock.MAST), block.voltage)
    }

    /**
     * Выбирает порт монтажа. Клемма и коробка любого класса слушают клик.
     * Остальные узлы берут свободный шпиль нужного напряжения ближе к цели.
     */
    private fun pickPort(
        level: ServerLevel, data: PowerSavedData, node: PowerNode, voltage: Voltage,
        target: Vec3, click: Boolean, hit: Vec3 = target
    ): Int? {
        if (click && clickSocket(node, voltage)) {
            val facing = level.getBlockState(node.pos).getValue(PowerNodeBlock.FACING)
            val x = PowerCurve.socketPosition(node.pos, facing, hit)
            return PowerCurve.nearestSocket(node.ports.size, x, occupiedMask(data, node))
        }
        val mount = mount(level, node) ?: return freePort(data, node, voltage)
        return PowerCurve.closestFreePort(
            node.pos, node.kind, mount.third, mount.first, mount.second,
            node.ports.map { it.index to it.voltage }, voltage, occupiedMask(data, node), target
        )
    }

    private fun spanPinDistance(level: ServerLevel, node: PowerNode, span: PowerSpan, hit: Vec3, score: Double): Double {
        val port = if (span.a == node.id) span.aPort else span.bPort
        val mount = mount(level, node) ?: return PowerCurve.anchor(node.pos).distanceToSqr(hit)
        val physical = if (node.kind == NodeKind.TRANSFORMER && mount.third == Voltage.LV)
            PowerCurve.transformerPin(port, score) else port
        return PowerCurve.pinWorld(node.pos, node.kind, mount.third, physical, mount.first, mount.second).distanceToSqr(hit)
    }

    /**
     * Уже стоящий пролёт переезжает на ближний свободный шпиль того же напряжения.
     * Клемму и коробку не трогаем: там гнездо выбрал игрок. Занятый ближний шпиль не отбираем.
     */
    private fun reseatNode(level: ServerLevel, node: PowerNode) {
        if (node.kind == NodeKind.TERMINAL || node.kind == NodeKind.JUNCTION || node.kind.station) return
        val data = data(level)
        val mount = mount(level, node) ?: return
        for (span in data.spansOf(node.id).sortedBy { it.id }) {
            val other = data.nodes[if (span.a == node.id) span.b else span.a] ?: continue
            val current = if (span.a == node.id) span.aPort else span.bPort
            val occupied = occupiedMask(data, node)
            val best = PowerCurve.closestFreePort(
                node.pos, node.kind, mount.third, mount.first, mount.second,
                node.ports.map { it.index to it.voltage }, span.voltage, occupied,
                PowerCurve.anchor(other.pos), keep = current
            ) ?: continue
            if (best == current) continue
            val currentDist = PowerCurve.pinWorld(node.pos, node.kind, mount.third, current, mount.first, mount.second)
                .distanceToSqr(PowerCurve.anchor(other.pos))
            val bestDist = PowerCurve.pinWorld(node.pos, node.kind, mount.third, best, mount.first, mount.second)
                .distanceToSqr(PowerCurve.anchor(other.pos))
            if (bestDist + 1e-12 >= currentDist) continue
            if (data.reseat(span, node.id, best)) SpanSync.broadcastAdd(level, span)
        }
    }

    private enum class Trace { CLEAR, BLOCKED, UNLOADED }

    private fun trace(level: ServerLevel, a: BlockPos, b: BlockPos): Trace {
        val start = PowerCurve.anchor(a)
        val end = PowerCurve.anchor(b)
        val points = PowerCurve.samples(start, end, max(4, PowerCurve.lengthMeters(a, b) * 2))
        for (point in points.drop(1).dropLast(1)) {
            val pos = BlockPos.containing(point)
            if (pos == a || pos == b) continue
            if (!level.hasChunkAt(pos)) return Trace.UNLOADED
            val state = level.getBlockState(pos)
            if (!state.isAir && state.isCollisionShapeFullBlock(level, pos)) return Trace.BLOCKED
            val hit = level.clip(ClipContext(point, point.add(0.0, 0.01, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, net.minecraft.world.phys.shapes.CollisionContext.empty()))
            if (hit.type == HitResult.Type.BLOCK && hit.blockPos != a && hit.blockPos != b && !level.getBlockState(hit.blockPos).getCollisionShape(level, hit.blockPos).isEmpty) {
                return Trace.BLOCKED
            }
        }
        return Trace.CLEAR
    }

    private fun refund(level: ServerLevel, pos: BlockPos, span: PowerSpan, player: Player?) {
        if (!span.paid) return
        var left = span.meters
        if (player != null) {
            left = fillHeldSpool(player, span.voltage, left)
        }
        while (left > 0) {
            val coilItem = when (span.voltage) {
                Voltage.LV -> PowerRegistry.COPPER_WIRE.get()
                Voltage.MV -> PowerRegistry.INSULATED_WIRE.get()
                Voltage.HV -> PowerRegistry.TRANSMISSION_WIRE.get()
                Voltage.EHV -> PowerRegistry.EHV_WIRE.get()
            }
            val give = minOf(left, span.voltage.maxSpan())
            val stack = ItemStack(coilItem)
            stack.set(PowerRegistry.WIRE_SPOOL.get(), WireSpool(span.voltage, give))
            net.minecraft.world.level.block.Block.popResource(level, pos, stack)
            left -= give
        }
    }

    private fun fillHeldSpool(player: Player, voltage: Voltage, meters: Int): Int {
        var left = meters
        for (hand in InteractionHand.entries) {
            val stack = player.getItemInHand(hand)
            val item = stack.item as? SpoolItem ?: continue
            if (item.voltage != voltage) continue
            val space = voltage.maxSpan() - SpoolItem.meters(stack)
            val add = minOf(space, left)
            SpoolItem.setMeters(stack, SpoolItem.meters(stack) + add)
            left -= add
        }
        return left
    }

    private fun suggestMode(level: ServerLevel, be: PowerNodeBlockEntity) {
        val facing = MachineContact.facingOf(be.blockState)
        val target = be.contact.machinePos(be.blockPos, facing)
        if (!level.hasChunkAt(target)) return
        be.contact.bind(level, be.blockPos, facing) { !be.isRemoved }
        if (be.contact.state != ContactState.BOUND) return
        val mode = be.contact.suggestMode()
        val node = data(level).nodes[be.nodeId] ?: return
        if (node.mode != mode) {
            node.mode = mode
            data(level).invalidateGrid(node.id)
        }
        data(level).setDirty()
    }

    /** Ставит на блок трансформатора то же направление, что хранится в сети. */
    private fun updateTransformerState(level: ServerLevel, pos: BlockPos, node: PowerNode) {
        val state = level.getBlockState(pos)
        if (!state.hasProperty(PowerNodeBlock.STEP_UP)) return
        if (state.getValue(PowerNodeBlock.STEP_UP) == node.stepUp) return
        level.setBlock(pos, state.setValue(PowerNodeBlock.STEP_UP, node.stepUp), 2)
    }

    private fun updateSwitchState(level: ServerLevel, pos: BlockPos, node: PowerNode) {
        val state = level.getBlockState(pos)
        val open = !node.closed || node.tripped
        if (state.getValue(PowerNodeBlock.OPEN) == open) return
        level.setBlock(pos, state.setValue(PowerNodeBlock.OPEN, open), 3)
        val sound = when {
            node.kind == NodeKind.BREAKER -> GridSounds.breaker
            open -> GridSounds.open
            else -> GridSounds.close
        }
        GridSounds.play(level, pos, sound, if (node.tripped) 1f else .8f, if (open) .93f else 1.04f)
    }

    fun status(level: ServerLevel, node: PowerNode): StopReason {
        val be = live(level)[node.id]
        return when {
            node.conflict != null -> StopReason.SAVE_CONFLICT
            be == null && (node.kind.needsLoad || node.ports.any { it.voltage >= Voltage.HV }) -> StopReason.END_UNLOADED
            be != null && !be.assembled(level) -> StopReason.INCOMPLETE
            node.tripped -> StopReason.OVERLOAD
            PowerSavedData.isOpen(node) -> StopReason.SWITCH_OPEN
            node.kind != NodeKind.TERMINAL -> StopReason.NONE
            be?.contact?.state == ContactState.CONFLICT -> StopReason.CLASS_MISMATCH
            node.mode == TerminalMode.OFF -> StopReason.MODE_OFF
            be?.contact?.state == ContactState.CHUNK_UNLOADED -> StopReason.END_UNLOADED
            be?.contact?.state == ContactState.NO_INTERFACE -> StopReason.NO_FE
            be?.contact?.state != ContactState.BOUND -> StopReason.MACHINE_WAIT
            node.stop == StopReason.NO_FE || node.stop == StopReason.MODE_OFF -> StopReason.NONE
            else -> node.stop
        }
    }

    fun describe(level: ServerLevel, pos: BlockPos): List<Component> {
        val data = data(level)
        val node = data.nodeAt(pos) ?: return listOf(Component.translatable("power.msg.no_node"))
        val be = live(level)[node.id]
        val spans = data.spansOf(node.id)
        val meters = spans.sumOf { it.meters }
        val voltage = node.ports.firstOrNull()?.voltage ?: Voltage.LV
        val flow = node.lastFlow
        val reason = status(level, node)
        return buildList {
            for (tier in node.ports.map { it.voltage }.distinct().ifEmpty { listOf(voltage) }) {
                add(Component.translatable("power.info.rating", Component.translatable("voltage.lineworks.${tier.serializedName}"), (tier.volts * tier.ratedAmps / PowerConfig.wattsPerTickFE()).toInt()).withStyle(ChatFormatting.GOLD))
            }
            add(Component.translatable("power.info.lines", spans.size, meters).withStyle(ChatFormatting.GRAY))
            if (node.kind == NodeKind.TERMINAL) {
                add(Component.translatable("power.mode.${node.mode.serializedName}").withStyle(ChatFormatting.AQUA))
                if (be != null) add(Component.translatable("power.info.buffer", be.energy))
                if (flow > 0) add(Component.translatable("power.info.last", flow))
            }
            if (node.kind == NodeKind.TRANSFORMER) {
                add(Component.translatable(if (node.stepUp) "power.step.up" else "power.step.down").withStyle(ChatFormatting.AQUA))
            }
            when {
                reason != StopReason.NONE -> add(Component.translatable(reason.key).withStyle(ChatFormatting.YELLOW))
                node.kind != NodeKind.TERMINAL -> Unit
                flow > 0 && level.gameTime - node.lastTick in 0L..1L -> add(Component.translatable(reason.key).withStyle(ChatFormatting.GREEN))
                else -> add(Component.translatable("power.info.idle").withStyle(ChatFormatting.GRAY))
            }
        }
    }
}
