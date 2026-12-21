package dev.lineworks.power.physics

import dev.lineworks.power.NodeKind
import dev.lineworks.power.PowerCurve
import dev.lineworks.power.Voltage
import dev.lineworks.power.bench.BenchSettings
import dev.lineworks.power.bench.Pattern
import dev.lineworks.power.bench.Signal
import dev.lineworks.power.network.Breaker
import dev.lineworks.power.network.PowerSpan
import dev.lineworks.power.machine.LineDemand
import java.util.UUID
import kotlin.math.abs

fun checkIndustrialGrid() {
    val watts = 1.25
    val start = LineDemand.motor(2048, 480, 0, 5000) + LineDemand.refill(2048)
    val running = 480
    check(LineDemand.transformer(65536, 2048, 16384, 0) == 128)
    check(LineDemand.transformer(65536, 2048, 16384, 9900) == 10128)
    check(LineDemand.transformer(65536, 2048, 16384, 16384) == 16384)
    check(LineDemand.transformer(4, 2048, 16384, 200) == 4)
    check(start == 1920 + 128)
    check(LineDemand.motor(2048, 240, 0, 5000) == 960)
    check(LineDemand.motor(2048, 480, 4900, 5000) == 100)
    check(LineDemand.motor(2048, 480, 5000, 5000) == 0)
    // An 8 A upstream breaker instantly opens at 40 A, but can handle staggered starts.
    val main = Breaker(20).apply { setting = 8 }
    fun amps(fe: Int) = fe * watts / 128
    check(main.sample(amps(start * 2), 1))
    val staged = Breaker(20).apply { setting = 8 }
    check(!staged.sample(amps(start), 1))
    for (tick in 2L..21L) check(!staged.sample(amps(running), tick))
    check(!staged.sample(amps(start + running), 22))
    for (tick in 23L..200L) check(!staged.sample(amps(2 * running), tick))
    for (tier in Voltage.entries) {
        val wire = PowerSpan(UUID.randomUUID(), UUID.randomUUID(), 0, UUID.randomUUID(), 0, tier, 10, false)
        val rating = tier.ratedAmps
        check(LineDemand.terminal(tier.defaultRate * 4, tier.defaultRate, 0) == tier.defaultRate / 16)
        check(LineDemand.terminal(tier.defaultRate * 4, tier.defaultRate, 2 * tier.defaultRate) > tier.defaultRate)
        check(LineDemand.terminal(5, tier.defaultRate, tier.defaultRate) == 5)
        var time = 0L
        wire.temperature = 115.0
        for (ratio in listOf(1.02, 1.1, 1.25, 1.49)) {
            wire.amps = rating * ratio
            check(!wire.startHeatWarning(++time) && !wire.sparking)
        }
        wire.temperature = 20.0
        wire.amps = rating * 5
        repeat(5) { check(!wire.startHeatWarning(++time) && !wire.sparking) }
        wire.amps = rating
        check(!wire.startHeatWarning(++time))
        wire.amps = rating * 1.5
        repeat(5) { check(!wire.startHeatWarning(++time)) }
        check(wire.startHeatWarning(++time) && !wire.startHeatWarning(++time) && !wire.sparking)
        wire.amps = rating * 1.75
        check(wire.sparking && !wire.startHeatWarning(++time))
        wire.amps = rating * 1.25
        val breaker = Breaker(rating.toInt())
        repeat(3000) { tick ->
            wire.updateHeat(20.0, tick.toLong())
            check(!breaker.sample(wire.amps, tick.toLong()))
        }
        check(abs(wire.temperature - 82.5) < .001)
        fun trip(ratio: Double): Long {
            val device = Breaker(rating.toInt())
            return (1L..500L).first { device.sample(rating * ratio, it) }
        }
        check(trip(5.0) == 1L && trip(2.0) < trip(1.75) && trip(1.75) < trip(1.5))
        breaker.setting = rating.toInt() / 2
        check(!breaker.sample(rating, 3000))
        val heat = breaker.heat
        check(!breaker.sample(rating, 3000) && breaker.heat == heat)
        val tick = (3001L..3500L).first { breaker.sample(rating, it) }
        check(breaker.sample(rating, tick + 1))
        check(breaker.heatAt(tick + 500) < .03 && !breaker.sample(rating, tick + 500))

        val nominal = (tier.volts * tier.ratedAmps / watts).toInt()
        check(tier.defaultRate == nominal)
        val bench = BenchSettings(tier, 1_000_000, tier.ratedAmps.toInt())
        check(bench.budget(0, false, watts, 0) == nominal)
        for (kind in listOf(NodeKind.TERMINAL, NodeKind.JUNCTION, NodeKind.DISCONNECT, NodeKind.BREAKER)) {
            val ports = PowerCurve.nodePorts(kind, tier)
            check(ports.size == if (kind == NodeKind.JUNCTION) 4 else 2)
            check(ports.all { it.second == tier })
        }
        if (tier != Voltage.EHV) {
            val windings = PowerCurve.nodePorts(NodeKind.TRANSFORMER, tier)
            check(windings.map { it.second } == List(4) { tier } + List(2) { tier.higher() })
        }
    }

    val hv = Voltage.HV
    val source = BenchSettings(hv, 100_000, 70)
    val load = source.budget(0, false, watts, 0)
    check(load == 100_000)
    check(source.copy(signal = Signal.HIGH).budget(0, false, watts, 0) == 0)
    check(source.copy(signal = Signal.LOW).budget(0, true, watts, 0) == 0)
    check(source.copy(pattern = Pattern.PULSE).budget(20, false, watts, 0) == 0)
    check(source.copy(pattern = Pattern.RAMP).budget(199, false, watts, 0) == load)
    check(source.copy(pattern = Pattern.RANDOM).budget(42, true, watts, 0) in 0..load)

    // Два одинаковых маршрута между коробками, затем разрыв одного из них.
    val pair = Circuit(4, intArrayOf(0, 1, 0, 2), intArrayOf(1, 3, 2, 3), DoubleArray(4) { hv.ohms(20) })
    val dispatch = Dispatch(pair, 4, hv.volts)
    dispatch.limits[0] = -load
    dispatch.limits[3] = load
    check(dispatch.calculate(watts))
    check(dispatch.received in 1 until dispatch.spent)
    val amps = load * watts / hv.volts
    check(amps / 2 < hv.ratedAmps)
    check((0..3).all { abs(pair.amperes(it) - amps / 2) < 1e-6 })
    val single = Circuit(2, intArrayOf(0), intArrayOf(1), doubleArrayOf(hv.ohms(40)))
    check(single.solve(hv.volts, doubleArrayOf(0.0, amps)))
    check(single.amperes(0) > hv.ratedAmps)
    check(abs(single.wattsLost - 2 * pair.wattsLost) < 1e-6)
}
