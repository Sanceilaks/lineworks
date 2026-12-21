package dev.lineworks.power.physics

import dev.lineworks.power.machine.StationControl
import dev.lineworks.power.network.Breaker

fun checkStation() {
    val station = StationControl()
    var tick = 0L
    var buffer = 0
    var supplied = 0L
    var consumed = 0L
    val rate = 16384
    fun step(load: Int, powered: Boolean = true) {
        val old = station.request
        station.begin(tick++, buffer, rate, false)
        check(station.request in 0..minOf(rate, station.capacity - buffer, old + rate / 8))
        check(station.available in 0..minOf(buffer, rate * 4))
        station.draw = minOf(load, station.available)
        if (powered) station.receive(station.request, station.request)
        buffer += station.actual - station.draw
        supplied += station.actual
        consumed += station.draw
        check(buffer in 0..station.capacity && supplied == consumed + buffer)
    }
    repeat(800) { step(12000) }
    check(station.request == 12000 && station.updates == 0)
    // Ten ticks off, straddling a sample boundary, followed by motor restart.
    repeat(15) { step(12000) }
    repeat(10) { step(0) }
    repeat(80) { step(12000) }
    check(station.request == 12000 && station.updates == 0)
    step(40000)
    check(station.draw == 40000)
    repeat(80) { step(12000) }
    check(station.updates == 0)
    repeat(800) { step(6000) }
    check(station.request == 6000 && station.updates == 0)
    repeat(200) { step(6000, false) }
    check(buffer == 0 && station.draw == 0)
    repeat(200) { step(rate * 4) }
    check(station.request == rate)
    station.begin(tick, buffer, 0, false)
    check(station.available == 0 && station.request == 0)

    checkLossCompensation()
    checkStationOnWire()

    val feeder = Breaker(20)
    check(Breaker(20).sample(110.0, 0))
    check(!feeder.sample(110.0, 0, true))
    // Cleared fault followed by another short after a gap.
    for (time in 20L..27L) check(!feeder.sample(110.0, time, true))
    check(feeder.sample(110.0, 28, true))
}

private fun checkLossCompensation() {
    val station = StationControl()
    val rate = 65_536
    var buffer = 1_011_862
    var tick = 0L
    fun step(load: Int = 1647, supply: Int = rate, efficiency: Double = 1461.0 / 1647) {
        station.begin(tick++, buffer, rate, false)
        val sent = minOf(station.request, supply)
        val received = kotlin.math.round(sent * efficiency).toInt()
        if (received > 0) station.receive(sent, received)
        station.draw = minOf(load, station.available)
        buffer += received - station.draw
        check(buffer in 0..station.capacity)
    }
    repeat(500) { step() }
    check(station.request == 1857 && station.actual == 1647)
    val stable = buffer
    repeat(1200) { step() }
    check(buffer == stable && station.updates == 0)
    repeat(10) { step(load = 0) }
    repeat(100) { step() }
    check(station.updates == 0)
    // A constrained source still delivers the same fraction of its allocation.
    repeat(100) { step(supply = 900) }
    check(station.request == 1857)
    repeat(100) { step(efficiency = 1.0) }
    check(station.request == 1647)
    repeat(100) { step(load = 0) }
    check(station.request == 0)
}

private fun checkStationOnWire() {
    val station = StationControl()
    val circuit = Circuit(2, intArrayOf(0), intArrayOf(1), doubleArrayOf(12.0))
    val dispatch = Dispatch(circuit, 2, 512.0)
    var buffer = 80_000
    var remainder = 0
    var stable = 0
    repeat(2000) { tick ->
        station.begin(tick.toLong(), buffer, 4096, true)
        dispatch.limits[0] = -4096
        dispatch.limits[1] = station.request
        check(dispatch.calculate(1.25))
        if (dispatch.received > 0) station.receive(dispatch.allocated[1], dispatch.transfer[1])
        station.draw = minOf(1647, station.available)
        val loss = remainder + station.actual
        buffer += station.actual - loss / 100 - station.draw
        remainder = loss % 100
        check(buffer in 0..station.capacity)
        if (tick >= 999) check(station.draw == 1647)
        if (tick == 999) stable = buffer
    }
    check(station.updates == 0)
    check(kotlin.math.abs(stable - buffer) < 1647 * 1000 * .005)
}
