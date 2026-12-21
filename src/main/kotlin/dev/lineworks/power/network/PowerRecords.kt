package dev.lineworks.power.network

import dev.lineworks.power.PowerConfig
import net.minecraft.core.BlockPos
import dev.lineworks.power.NodeKind
import dev.lineworks.power.StopReason
import dev.lineworks.power.TerminalMode
import dev.lineworks.power.Voltage
import java.util.UUID

/** Узел сети: крепление с портами. Живые ссылки на мир здесь не хранятся. */
data class PowerNode(
    val id: UUID,
    var pos: BlockPos,
    val kind: NodeKind,
    var facing: String,
    val ports: MutableList<PortState>,
    var mode: TerminalMode = TerminalMode.OFF,
    var closed: Boolean = true,
    var tripped: Boolean = false,
    var stepUp: Boolean = true,
    var conflict: String? = null,
    var lastFlow: Long = 0,
    var lastTick: Long = 0,
    var stop: StopReason = StopReason.NONE,
    var conversionRemainder: Int = 0
) {
    val breaker = if (kind == NodeKind.BREAKER) Breaker(ports.first().voltage.ratedAmps.toInt()) else null
}

/** Both contacts carry the same series current. Sample once and cool lazily during idle ticks. */
class Breaker(val rating: Int) {
    var setting = rating
        set(value) { field = value.coerceIn(1, rating) }
    var heat = 0.0
    var lastTick = Long.MIN_VALUE

    fun heatAt(now: Long): Double {
        if (lastTick == Long.MIN_VALUE || now <= lastTick) return heat
        return heat * kotlin.math.exp((lastTick - now) / PowerConfig.breakerTicks.toDouble())
    }

    var delayTicks = 0
        private set

    fun sample(amps: Double, now: Long, backup: Boolean = false): Boolean {
        if (lastTick == now) return false
        if (lastTick != now - 1) delayTicks = 0
        val ratio = amps / setting
        val target = (ratio * ratio - 1.0).coerceAtLeast(0.0) / (PowerConfig.tripRatio * PowerConfig.tripRatio - 1.0)
        val previous = heatAt(now - 1)
        lastTick = now
        heat = if (ratio >= PowerConfig.instantRatio) 1.0 else (previous + (target - previous) * STEP).coerceAtMost(1.0)
        // The feeder gives the local breaker a configurable delay to clear the fault.
        if (heat < 1.0 || ratio <= 1.0) {
            delayTicks = 0
            return false
        }
        if (!backup || delayTicks >= PowerConfig.backupDelayTicks) return true
        delayTicks++
        return false
    }

    private val STEP = 1 - kotlin.math.exp(-1.0 / PowerConfig.breakerTicks)
}

data class PortState(
    val index: Int,
    val voltage: Voltage,
    var used: Boolean = false
)

/** Пролёт записан один раз и связывает два порта разных узлов. */
data class PowerSpan(
    val id: UUID,
    val a: UUID,
    var aPort: Int,
    val b: UUID,
    var bPort: Int,
    val voltage: Voltage,
    val meters: Int,
    val paid: Boolean,
    var removed: Boolean = false
) {
    var nextActivityTick = 0L
    var lossRemainder = 0L
    var overloadTicks = 0
    val overloaded get() = amps > voltage.ratedAmps + 1e-7
    val loadRatio get() = amps / voltage.ratedAmps
    val ohms = voltage.ohms(meters.coerceAtLeast(1))
    var amps = 0.0
    var voltsA = 0.0
    var voltsB = 0.0
    val wattsLost get() = amps * amps * ohms
    var temperature = PowerConfig.ambientCelsius()
    private var warned = false
    private var warningTicks = 0
    private var warningTick = Long.MIN_VALUE

    // Одна тревога за перегрузку. Колебания у порога не запускают её повторно.
    fun startHeatWarning(now: Long): Boolean {
        if (now == warningTick) return false
        if (now != warningTick + 1) warningTicks = 0
        warningTick = now
        warningTicks = if (loadRatio >= WARNING) minOf(WARNING_DELAY, warningTicks + 1) else 0
        if (loadRatio < CAUTION) warned = false
        if (warned || warningTicks < WARNING_DELAY) return false
        warned = true
        return true
    }

    val sparking get() = warningTicks >= WARNING_DELAY && loadRatio >= SPARK && temperature < FAILURE_C
    var deferredHeatTick = Long.MIN_VALUE
    private val cooling = voltage.ratedAmps * voltage.ratedAmps * ohms / PowerConfig.ratedRiseCelsius

    // Ток известен только за текущий тик. Простой и отложенные расчёты не догреваем задним числом.
    fun updateHeat(ambient: Double, tick: Long): Boolean {
        if (deferredHeatTick == tick || (amps == 0.0 && temperature == ambient)) return false
        val target = ambient + wattsLost / cooling
        temperature += (target - temperature) * HEAT_STEP
        if (amps == 0.0 && kotlin.math.abs(temperature - ambient) < .01) temperature = ambient
        return true
    }

    private val HEAT_STEP = 1.0 - kotlin.math.exp(-1.0 / PowerConfig.thermalTicks)

    companion object {
        val WARNING_DELAY get() = PowerConfig.warningDelayTicks
        val CAUTION get() = PowerConfig.cautionRatio
        val WARNING get() = PowerConfig.warningRatio
        val SPARK get() = PowerConfig.sparkRatio
        val EMERGENCY get() = PowerConfig.emergencyRatio
        val FAILURE_C get() = PowerConfig.failureCelsius
    }
}

data class SpanView(
    val id: UUID,
    val ax: Int, val ay: Int, val az: Int,
    val bx: Int, val by: Int, val bz: Int,
    val voltage: Voltage,
    val open: Boolean,
    val aPort: Int, val bPort: Int
)
