package dev.lineworks.power.machine

import dev.lineworks.power.PowerConfig
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.neoforged.neoforge.capabilities.BlockCapabilityCache
import net.neoforged.neoforge.capabilities.Capabilities
import net.neoforged.neoforge.energy.IEnergyStorage
import dev.lineworks.power.ContactState
import dev.lineworks.power.TerminalMode
import dev.lineworks.power.bench.BenchEntity
import dev.lineworks.power.block.PowerNodeBlock
import dev.lineworks.power.block.PowerNodeBlockEntity

/**
 * Контакт клеммы с гранью соседней машины.
 * Ссылка на capability живёт только пока чанк загружен.
 */
class MachineContact {
    var state: ContactState = ContactState.WAITING
    var cache: BlockCapabilityCache<IEnergyStorage, Direction?>? = null
    var generation: Int = 0
    var nextAttempt: Long = 0
    var attempt: Int = 0
    var idleTicks: Int = 0
    var lastNotify: Long = 0
    var receivedThisTick: Int = 0
    var extractedThisTick: Int = 0
    private var motorConsumption: (() -> Int)? = null
    private var exchangeTick = Long.MIN_VALUE

    /** Машина может обратиться к клемме до её собственного тика. Не допускаем встречного обмена в том же тике. */
    fun beginExchange(time: Long) {
        if (exchangeTick == time) return
        exchangeTick = time
        receivedThisTick = 0
        extractedThisTick = 0
    }

    fun machinePos(terminal: BlockPos, facing: Direction): BlockPos = terminal.relative(facing)

    fun machineFace(facing: Direction): Direction = facing.opposite

    fun resetSearch(gameTime: Long, salt: Int) {
        motorConsumption = null
        cache = null
        state = ContactState.WAITING
        attempt = 0
        nextAttempt = gameTime + 1 + (salt and 3)
        idleTicks = 0
    }

    fun scheduleRetry(gameTime: Long) {
        val delay = when (attempt) {
            0 -> PowerConfig.firstRetryTicks
            1 -> PowerConfig.secondRetryTicks
            2 -> PowerConfig.thirdRetryTicks
            else -> PowerConfig.repeatRetryTicks
        }
        attempt++
        nextAttempt = gameTime + delay
    }

    fun bind(level: ServerLevel, terminal: BlockPos, facing: Direction, valid: () -> Boolean) {
        val target = machinePos(terminal, facing)
        if (!level.hasChunkAt(target)) {
            state = ContactState.CHUNK_UNLOADED
            cache = null
            return
        }
        // Обычные FE-машины не задают напряжение. У стенда оно явно задано.
        val tier = (level.getBlockState(terminal).block as? PowerNodeBlock)?.voltage
        val machine = level.getBlockEntity(target)
        if ((machine is BenchEntity && machine.voltage != tier) ||
            (machine is PowerNodeBlockEntity && machine.voltage() != tier)) {
            state = ContactState.CONFLICT
            cache = null
            return
        }
        // Optional integration. Resolve once per binding, without a hard dependency.
        motorConsumption = if (machine?.javaClass?.name ==
            "com.mrh0.createaddition.blocks.electric_motor.ElectricMotorBlockEntity") {
            runCatching { machine.javaClass.getMethod("getEnergyConsumption") }.getOrNull()?.let { getter ->
                { getter.invoke(machine) as Int }
            }
        } else null
        val expected = generation
        // Сброс до создания кэша: машина может отдать интерфейс только после обновления соседей.
        // Сброс после привязки нельзя: он сразу вызывает слушатель этого кэша и снова ставит ожидание.
        if (machine !is BenchEntity) level.invalidateCapabilities(target)
        // Сначала грань машины, обращённая к клемме. Если мод отдаёт FE только без стороны, берём общий интерфейс.
        cache = BlockCapabilityCache.create(
            Capabilities.EnergyStorage.BLOCK,
            level,
            target,
            machineFace(facing),
            valid
        ) {
            if (generation == expected) {
                cache = null
                state = ContactState.WAITING
            }
        }
        if (cache?.capability == null) {
            cache = BlockCapabilityCache.create(
                Capabilities.EnergyStorage.BLOCK,
                level,
                target,
                null,
                valid
            ) {
                if (generation == expected) {
                    cache = null
                    state = ContactState.WAITING
                }
            }
        }
        val storage = cache?.capability
        if (storage == null) {
            state = ContactState.NO_INTERFACE
            cache = null
        } else {
            state = ContactState.BOUND
            attempt = 0
        }
    }

    fun withdrawn(time: Long) = if (exchangeTick == time) extractedThisTick else 0

    fun motorDemand(rate: Int): Int? {
        val consumption = motorConsumption ?: return null
        val storage = storage() ?: return null
        return LineDemand.motor(rate, consumption(), storage.energyStored, storage.maxEnergyStored)
    }

    fun storage(): IEnergyStorage? = cache?.capability

    fun canExtract(): Boolean = storage()?.canExtract() == true
    fun canReceive(): Boolean = storage()?.canReceive() == true

    fun suggestMode(): TerminalMode {
        val extract = canExtract()
        val receive = canReceive()
        return when {
            extract && receive -> TerminalMode.BOTH
            extract && !receive -> TerminalMode.FROM_MACHINE
            receive && !extract -> TerminalMode.TO_MACHINE
            else -> TerminalMode.OFF
        }
    }

    companion object {
        fun facingOf(state: net.minecraft.world.level.block.state.BlockState): Direction =
            state.getValue(PowerNodeBlock.FACING)
    }
}
