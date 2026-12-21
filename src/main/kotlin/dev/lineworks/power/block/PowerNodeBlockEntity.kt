package dev.lineworks.power.block

import dev.lineworks.power.PowerConfig
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.neoforged.neoforge.capabilities.Capabilities
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent
import net.neoforged.neoforge.energy.IEnergyStorage
import dev.lineworks.power.ContactState
import dev.lineworks.power.NodeKind
import dev.lineworks.power.PowerRegistry
import dev.lineworks.power.StopReason
import dev.lineworks.power.TerminalMode
import dev.lineworks.power.machine.LineDemand
import dev.lineworks.power.machine.MachineContact
import dev.lineworks.power.network.PowerNetwork
import dev.lineworks.power.network.PowerSavedData
import java.util.UUID

/**
 * Загруженный узел сети. В сохранение блока попадают UUID и локальный заряд.
 * Контакт с машиной после чтения всегда начинается с ожидания.
 */
class PowerNodeBlockEntity(pos: BlockPos, state: BlockState) : BlockEntity(PowerRegistry.NODE_BE.get(), pos, state) {
    var nodeId: UUID = UUID.randomUUID()
    // Optional fixed dispatch ceiling for comparison rigs. Zero keeps normal surge behaviour.
    var lineLimit = 0
        private set
    var energy: Int = 0
    var energyHigh: Int = 0
    val station by lazy(LazyThreadSafetyMode.NONE) { dev.lineworks.power.machine.StationControl() }
    fun isFeeder() = (blockState.block as PowerNodeBlock).feeder

    private val housing = if (kind().station || isFeeder() || kind() == NodeKind.TRANSFORMER ||
        voltage() >= dev.lineworks.power.Voltage.HV) IndustrialHousing(kind(), isFeeder()) else null
    private var lastAssembly: Boolean? = null

    fun assembled(world: ServerLevel): Boolean = if (kind().station) stationPeer() != null
        else housing?.ready(world, blockPos) ?: true

    /** Both heads must face the same way. A missing chunk is an open circuit. */
    fun stationPeer(): PowerNodeBlockEntity? {
        val world = level ?: return null
        if (!kind().station || isRemoved || conflict || housing?.ready(world, blockPos) != true) return null
        val facing = blockState.getValue(PowerNodeBlock.FACING)
        if (facing.axis.isVertical) return null
        val input = kind() == NodeKind.STATION_INPUT
        val pos = blockPos.relative(if (input) facing.clockWise else facing.counterClockWise)
        if (!world.hasChunk(pos.x shr 4, pos.z shr 4)) return null
        val peer = world.getBlockEntity(pos) as? PowerNodeBlockEntity ?: return null
        if (peer.isRemoved || peer.conflict || !peer.kind().station || peer.kind() == kind() ||
            peer.blockState.getValue(PowerNodeBlock.FACING) != facing ||
            peer.housing?.ready(world, pos) != true) return null
        val upstream = if (input) voltage() else peer.voltage()
        val downstream = if (input) peer.voltage() else voltage()
        return peer.takeIf { upstream == downstream || upstream == downstream.higher() }
    }

    // Snapshot at the end of transfer so the order of the two voltage grids cannot affect demand.
    var transformerDraw = 0
    var previousDraw = 0

    fun lineDemand(rate: Int, time: Long): Int {
        val room = (voltage().bufferSize() - energy).coerceAtLeast(0)
        val motor = contact.motorDemand(rate)
        val demand = if (motor == null || motor == 0) contact.withdrawn(time) else motor
        // A starved programmable load still requests its unused budget.
        val bench = contact.storage() as? dev.lineworks.power.bench.BenchEntity
        if (bench != null && bench.canReceive()) {
            val unmet = bench.receiveEnergy(room, true)
            if (unmet > 0) return minOf(room, demand + unmet)
        }
        return LineDemand.terminal(room, rate, demand)
    }
    // Положительное значение — сколько FE подготовить для сети, отрицательное — сколько передать накопителю.
    private var storageRequest = 0
    private var requestTick = Long.MIN_VALUE

    fun requestStorage(time: Long, amount: Int) {
        storageRequest = amount
        requestTick = time + 1
    }

    /** После разрыва сети новый запрос не поступает. Старый действителен только один тик. */
    fun storageTarget(time: Long): Int = if (requestTick == time) storageRequest else 0
    val contact = MachineContact()
    var conflict: Boolean = false
    private var registered = false

    fun kind(): NodeKind = (blockState.block as PowerNodeBlock).kind
    fun voltage() = (blockState.block as PowerNodeBlock).voltage

    override fun onLoad() {
        super.onLoad()
        if (level?.isClientSide == true && kind() == NodeKind.TRANSFORMER) {
            dev.lineworks.power.net.ClientHooks.transformer(this)
        }
        val level = level as? ServerLevel ?: return
        PowerNetwork.onNodeLoaded(level, this)
        registered = true
        if (kind() == NodeKind.TERMINAL) {
            contact.resetSearch(level.gameTime, blockPos.hashCode())
        }
    }

    override fun onChunkUnloaded() {
        val level = level as? ServerLevel
        if (level != null) PowerNetwork.onNodeUnloaded(level, this)
        contact.cache = null
        contact.state = ContactState.WAITING
        super.onChunkUnloaded()
    }

    override fun setRemoved() {
        val level = level as? ServerLevel
        if (level != null && registered) PowerNetwork.onNodeUnloaded(level, this)
        contact.generation++
        contact.cache = null
        super.setRemoved()
    }

    override fun saveAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.saveAdditional(tag, registries)
        tag.putUUID("node", nodeId)
        if (lineLimit > 0) tag.putInt("LineLimit", lineLimit)
        tag.putInt("energy", energy)
        tag.putInt("energyHigh", energyHigh)
    }

    override fun loadAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.loadAdditional(tag, registries)
        if (tag.hasUUID("node")) nodeId = tag.getUUID("node")
        lineLimit = tag.getInt("LineLimit").coerceIn(0, 1_000_000)
        energy = tag.getInt("energy")
        energyHigh = tag.getInt("energyHigh")
        contact.state = ContactState.WAITING
        contact.cache = null
    }

    fun invalidateContact() {
        contact.generation++
        contact.cache = null
        contact.state = ContactState.WAITING
        val level = level as? ServerLevel ?: return
        contact.resetSearch(level.gameTime, blockPos.hashCode())
    }

    var mastDirty = true
    private var nextFanSignal = 0L
    var fanUntil = 0L
        private set

    /** Короткий сигнал только при преобразовании энергии. После его прекращения ротор выбегает по инерции. */
    fun driveFan(server: ServerLevel, amount: Int, rate: Int) {
        if (server.gameTime < nextFanSignal) return
        nextFanSignal = server.gameTime + 4
        server.blockEvent(blockPos, blockState.block, 42, (amount * 100L / rate.coerceAtLeast(1)).toInt().coerceIn(1, 100))
    }

    var fanLoad = 0
        private set

    override fun triggerEvent(id: Int, type: Int): Boolean {
        if (id != 42 || kind() != NodeKind.TRANSFORMER) return super.triggerEvent(id, type)
        fanUntil = (level?.gameTime ?: 0L) + 6
        fanLoad = type
        return true
    }

    private fun updateMast(server: ServerLevel, state: BlockState) {
        val data = PowerSavedData.get(server)
        val neighbors = data.spansOf(nodeId).filter { it.voltage >= dev.lineworks.power.Voltage.HV }
            .mapNotNull { data.nodes[if (it.a == nodeId) it.b else it.a]?.pos }
        val mast = if (neighbors.isEmpty()) 0 else {
            // На углу учитываем обе ветви. Прямой участок ориентируем по линии между опорами.
            val delta = neighbors.first().subtract(neighbors.getOrNull(1) ?: blockPos)
            val direction = Direction.getNearest(delta.x.toFloat(), 0f, delta.z.toFloat())
            1 + (if (direction.axis.isVertical) Direction.SOUTH else direction).get2DDataValue()
        }
        if (state.getValue(PowerNodeBlock.MAST) != mast) {
            server.setBlock(blockPos, state.setValue(PowerNodeBlock.MAST, mast), 2)
        }
    }

    fun serverTick(level: Level, pos: BlockPos, state: BlockState) {
        val server = level as? ServerLevel ?: return
        if (conflict) return
        if (housing != null) {
            val complete = assembled(server)
            if (lastAssembly != complete) {
                lastAssembly = complete
                PowerSavedData.get(server).invalidateGrid(nodeId)
            }
            if (!complete) return
        }
        if (mastDirty) {
            mastDirty = false
            if (kind() == NodeKind.TRAVERSE || (kind() == NodeKind.TRANSFORMER && voltage() >= dev.lineworks.power.Voltage.MV)) {
                updateMast(server, state)
            }
        }
        val data = PowerSavedData.get(server)
        val node = data.nodes[nodeId] ?: return
        if (kind() == NodeKind.TRANSFORMER) {
            // Модель должна совпадать с сохранённым направлением даже после загрузки старого мира.
            val current = server.getBlockState(pos)
            if (current.hasProperty(PowerNodeBlock.STEP_UP) && current.getValue(PowerNodeBlock.STEP_UP) != node.stepUp) {
                server.setBlock(pos, current.setValue(PowerNodeBlock.STEP_UP, node.stepUp), 2)
            }
            return
        }
        if (kind() != NodeKind.TERMINAL) return
        if (state.getValue(PowerNodeBlock.MODE) != node.mode) {
            server.setBlock(pos, state.setValue(PowerNodeBlock.MODE, node.mode), 2)
        }
        if (node.mode == TerminalMode.OFF) return
        contact.beginExchange(server.gameTime)
        tickContact(server, node.mode)
        if (node.mode == TerminalMode.BOTH) {
            val request = storageTarget(server.gameTime)
            if (request > energy) exchange(server, TerminalMode.FROM_MACHINE, request - energy)
            if (request < 0) exchange(server, TerminalMode.TO_MACHINE, -request)
        } else {
            exchange(server, node.mode, voltage().bufferSize())
        }
        detectStall(server, node)
    }

    private fun tickContact(level: ServerLevel, mode: TerminalMode) {
        val facing = MachineContact.facingOf(blockState)
        val target = contact.machinePos(blockPos, facing)
        if (!level.hasChunkAt(target)) {
            contact.state = ContactState.CHUNK_UNLOADED
            contact.cache = null
            return
        }
        if (contact.state == ContactState.BOUND && contact.storage() != null) return
        if (level.gameTime < contact.nextAttempt) return
        contact.bind(level, blockPos, facing) { !isRemoved }
        if (contact.state != ContactState.BOUND) contact.scheduleRetry(level.gameTime)
        else if (mode != TerminalMode.OFF) {
            level.invalidateCapabilities(blockPos)
        }
    }

    private fun exchange(level: ServerLevel, mode: TerminalMode, requested: Int) {
        val storage = contact.storage() ?: return
        val node = PowerSavedData.get(level).nodes[nodeId] ?: return
        when (mode) {
            TerminalMode.FROM_MACHINE -> {
                val space = (voltage().bufferSize() - energy).coerceAtLeast(0)
                val want = minOf(space, requested)
                if (contact.extractedThisTick > 0) return
                if (want > 0) {
                    val taken = storage.extractEnergy(want, false)
                    if (taken > 0) {
                        energy += taken
                        contact.receivedThisTick += taken
                        node.stop = StopReason.NONE
                        setChanged()
                    }
                }
                if (contact.receivedThisTick == 0 && storage.energyStored <= 0) node.stop = StopReason.NO_GENERATION
            }
            TerminalMode.TO_MACHINE -> {
                if (contact.receivedThisTick > 0) return
                val offer = minOf(energy, requested, contact.motorDemand(voltage().rate()) ?: requested)
                if (offer > 0) {
                    val accepted = storage.receiveEnergy(offer, false)
                    if (accepted > 0) {
                        energy -= accepted
                        contact.extractedThisTick += accepted
                        node.lastFlow = accepted.toLong()
                        node.lastTick = level.gameTime
                        node.stop = StopReason.NONE
                        setChanged()
                    } else if (storage.receiveEnergy(offer, true) == 0) {
                        node.stop = StopReason.BUFFER_FULL
                    }
                }
            }
            TerminalMode.BOTH, TerminalMode.OFF -> return
        }
    }

    private fun detectStall(level: ServerLevel, node: dev.lineworks.power.network.PowerNode) {
        if (contact.state != ContactState.BOUND) return
        val storage = contact.storage() ?: return
        val demand = node.mode == TerminalMode.TO_MACHINE && energy > 0 && storage.receiveEnergy(1, true) > 0
        val supply = node.mode == TerminalMode.FROM_MACHINE && energy < voltage().bufferSize() && storage.extractEnergy(1, true) > 0
        val moved = contact.receivedThisTick + contact.extractedThisTick > 0
        if ((demand || supply) && !moved) {
            contact.idleTicks++
            if (contact.idleTicks >= PowerConfig.idleNotifyTicks) {
                invalidateContact()
                if (level.gameTime - contact.lastNotify > PowerConfig.idleNotifyTicks) {
                    contact.lastNotify = level.gameTime
                    level.invalidateCapabilities(contact.machinePos(blockPos, MachineContact.facingOf(blockState)))
                }
            }
        } else {
            contact.idleTicks = 0
        }
    }

    fun energyHandler(side: Direction?): IEnergyStorage? {
        if (kind() != NodeKind.TERMINAL) return null
        val facing = MachineContact.facingOf(blockState)
        if (side != null && side != facing) return null
        val node = (level as? ServerLevel)?.let { PowerSavedData.get(it).nodes[nodeId] }
        val mode = node?.mode ?: TerminalMode.OFF
        if (mode == TerminalMode.OFF) return null
        return TerminalEnergy(this)
    }

    companion object {
        fun registerCapabilities(event: RegisterCapabilitiesEvent) {
            event.registerBlockEntity(
                Capabilities.EnergyStorage.BLOCK,
                PowerRegistry.NODE_BE.get()
            ) { be, side -> be.energyHandler(side) }
        }
    }
}

/** Внешний доступ к буферу клеммы только со стороны машины. */
private class TerminalEnergy(private val be: PowerNodeBlockEntity) : IEnergyStorage {
    private val mode get() = if (be.isRemoved || be.conflict || (be.level as? ServerLevel)?.let(be::assembled) != true) TerminalMode.OFF else be.blockState.getValue(PowerNodeBlock.MODE)

    override fun receiveEnergy(toReceive: Int, simulate: Boolean): Int {
        if (!canReceive() || toReceive <= 0) return 0
        val time = be.level?.gameTime ?: return 0
        be.contact.beginExchange(time)
        if (be.contact.extractedThisTick > 0) return 0
        // Активный накопитель сам предлагает заряд. Без запроса сети он получил бы его обратно.
        val target = if (mode == TerminalMode.BOTH) be.storageTarget(time) else be.voltage().bufferSize()
        val space = (target - be.energy).coerceAtLeast(0)
        val accepted = minOf(toReceive, space)
        if (!simulate && accepted > 0) {
            be.energy += accepted
            be.contact.receivedThisTick += accepted
            be.setChanged()
        }
        return accepted
    }

    override fun extractEnergy(toExtract: Int, simulate: Boolean): Int {
        if (!canExtract() || toExtract <= 0) return 0
        val time = be.level?.gameTime ?: return 0
        if (mode == TerminalMode.BOTH && be.storageTarget(time) >= 0) return 0
        be.contact.beginExchange(time)
        if (be.contact.receivedThisTick > 0) return 0
        val taken = minOf(toExtract, be.energy)
        if (!simulate && taken > 0) {
            be.energy -= taken
            be.contact.extractedThisTick += taken
            be.setChanged()
        }
        return taken
    }

    override fun getEnergyStored(): Int = be.energy
    override fun getMaxEnergyStored(): Int = be.voltage().bufferSize()
    override fun canExtract(): Boolean = mode == TerminalMode.TO_MACHINE || mode == TerminalMode.BOTH
    override fun canReceive(): Boolean = mode == TerminalMode.FROM_MACHINE || mode == TerminalMode.BOTH
}
