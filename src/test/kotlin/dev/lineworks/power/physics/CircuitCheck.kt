package dev.lineworks.power.physics

import dev.lineworks.power.Voltage
import dev.lineworks.power.network.PowerSpan
import java.lang.management.ManagementFactory
import java.util.UUID
import kotlin.math.abs

private fun close(actual: Double, expected: Double) {
    check(abs(actual - expected) < 1e-6) { "$actual != $expected" }
}

private fun chain(n: Int) = Circuit(n + 1, IntArray(n) { it }, IntArray(n) { it + 1 }, DoubleArray(n) { .1 / n })

private fun checkOverloadRestart() {
    val span = PowerSpan(UUID.randomUUID(), UUID.randomUUID(), 0, UUID.randomUUID(), 1, Voltage.LV, 4, false)
    span.amps = 2 * Voltage.LV.ratedAmps
    repeat(100) { span.updateHeat(20.0, it.toLong()) }
    span.amps = 0.0
    repeat(2000) { span.updateHeat(20.0, 100L + it) }
    check(span.temperature == 20.0)

    // Остывший пролёт исключён из hot. Возврат после паузы даёт один шаг нагрева.
    span.amps = 2 * Voltage.LV.ratedAmps
    span.deferredHeatTick = 25_000L
    check(!span.updateHeat(20.0, 25_000L))
    check(span.updateHeat(20.0, 25_001L))
    close(span.temperature, 20.798003329)
    repeat(195) { span.updateHeat(20.0, 25_002L + it) }
    check(span.temperature < PowerSpan.FAILURE_C)
    span.updateHeat(20.0, 25_197L)
    check(span.temperature >= PowerSpan.FAILURE_C)
}

fun main(args: Array<String>) {
    checkPowerConfig()
    checkStation()
    checkLongLines("lines" in args)
    checkIndustrialGrid()
    checkOverloadRestart()
    // Четыре узла ВН: одинаковые на индикаторе токи отличаются на 1 FE.
    val hv = chain(3)
    val hvDispatch = Dispatch(hv, 4, 2048.0)
    hvDispatch.limits[3] = 100
    repeat(3443) { tick ->
        val amount = 60 + tick % 2
        hvDispatch.limits[0] = -amount
        check(hvDispatch.calculate(1.25))
        val current = amount * 1.25 / 2048
        close(hv.amperes(1), current)
        close(hv.volts(3), 2048 - current * .1)
        close(hv.wattsLost, current * current * .1)
        check(hvDispatch.spent == amount.toLong())
    }
    check(hv.solves == 2L && hv.cacheHits == 3441L)
    val reverse = doubleArrayOf(0.0, 0.0, 0.0, -1.0)
    check(hv.solve(2048.0, reverse))
    check(hv.solve(2048.0, DoubleArray(4)))
    close(hv.amperes(1), 0.0)
    check(!hv.solve(.01, reverse))
    check(hv.solve(2048.0, reverse))
    close(hv.volts(0), 2047.9)
    close(hv.amperes(1), -1.0)
    check(hv.solve(512.0, reverse))
    close(hv.volts(0), 511.9)

    val line = chain(50)
    val load = DoubleArray(51)
    load[50] = 100.0
    check(line.solve(100.0, load))
    close(line.volts(50), 90.0)
    close(line.wattsLost, 1000.0)
    check(line.solve(100.0, load.copyOf()) && line.solves == 1L)
    check(line.cacheHits == 1L)
    load[50] = 10.0
    check(line.solve(1000.0, load))
    close(line.wattsLost, 10.0)
    check(!line.solve(.5, load))
    check(runCatching { line.volts(50) }.isFailure)
    load[50] = Double.NaN
    check(!line.solve(128.0, load))
    check(runCatching { Circuit(3, intArrayOf(0), intArrayOf(1), doubleArrayOf(.1)) }.isFailure)
    check(runCatching { Circuit(2, intArrayOf(0), intArrayOf(1), doubleArrayOf(0.0)) }.isFailure)

    val fork = Circuit(4, intArrayOf(1, 1, 3), intArrayOf(0, 2, 1), doubleArrayOf(.1, .1, .2))
    check(fork.solve(128.0, doubleArrayOf(0.0, 0.0, 20.0, 10.0)))
    close(fork.amperes(0), -30.0)
    close(fork.amperes(1), 20.0)
    close(fork.amperes(2), -10.0)
    close(fork.wattsLost, 150.0)

    val ring = Circuit(3, intArrayOf(0, 1, 0), intArrayOf(1, 2, 2), doubleArrayOf(.1, .1, .4))
    val request = doubleArrayOf(0.0, 0.0, 30.0)
    check(ring.solve(128.0, request, 1))
    check(ring.iterations == 0)
    check(ring.solve(128.0, request))
    close(ring.amperes(0), 20.0)
    close(ring.amperes(2), 10.0)
    close(ring.volts(2), 124.0)
    close(ring.wattsLost, 120.0)
    request[2] = 15.0
    check(ring.solve(128.0, request))
    close(ring.wattsLost, 30.0)
    check(ring.solve(128.0, DoubleArray(3)))
    close(ring.wattsLost, 0.0)
    close(ring.volts(2), 128.0)

    val dispatch = Dispatch(fork, 4, 128.0)
    intArrayOf(0, 4096, -2048, -2048).copyInto(dispatch.limits)
    repeat(100) {
        check(dispatch.calculate(1.25))
        close(fork.amperes(1), -20.0)
        close(fork.amperes(2), 20.0)
        close(fork.volts(1), 124.0)
        close((dispatch.spent - dispatch.received) * 1.25, fork.wattsLost + dispatch.regulatorWatts)
        check(dispatch.transfer.sum().toLong() == dispatch.received - dispatch.spent)
    }
    intArrayOf(-8192, 0, 2048, 2048).copyInto(dispatch.limits)
    check(dispatch.calculate(1.25))
    close(fork.amperes(0), -40.0)
    check(dispatch.spent == 4096L && dispatch.received == 3872L)
    dispatch.limits[0] = 0
    check(dispatch.calculate(1.25) && dispatch.received == 0L)
    close(fork.amperes(0), 0.0)
    val small = Dispatch(chain(1), 2, 10.0)
    intArrayOf(-1, 1).copyInto(small.limits)
    var total = 0L
    repeat(1000) {
        check(small.calculate(1.0))
        total += small.received
    }
    check(total == 999L && small.remainder == 0L)

    val hot = conductorTemperature(20.0, 20.0, 400.0, 100.0, 2.0, 10.0)
    val cool = conductorTemperature(hot, 20.0, 0.0, 100.0, 2.0, 10.0)
    check(hot > cool && cool > 20)
    close(conductorTemperature(20.0, 20.0, 400.0, 100.0, 0.0, 10.0), 60.0)
    checkDecomposition()
    println("Circuit checks passed")
    if ("benchmark" in args) for (n in intArrayOf(1000, 10000, 100000)) {
        benchmark(n, false)
        benchmark(n, true)
    }
}

private fun benchmark(n: Int, cached: Boolean) {
    val start = System.nanoTime()
    val plan = chain(n)
    val build = System.nanoTime() - start
    val loads = DoubleArray(n + 1)
    val sample = LongArray(1000)
    val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    val thread = Thread.currentThread().threadId()
    repeat(500 + 2_000_000 / n) {
        loads[n] = if (cached) 10.0 else 10.0 + it % 2
        check(plan.solve(128.0, loads))
    }
    val baseline = bean.getThreadAllocatedBytes(thread)
    for (i in sample.indices) {
        loads[n] = if (cached) 10.0 else 10.0 + i % 2
        val before = System.nanoTime()
        check(plan.solve(128.0, loads))
        sample[i] = System.nanoTime() - before
    }
    val allocated = bean.getThreadAllocatedBytes(thread) - baseline
    sample.sort()
    println("edges=$n cached=$cached build_us=${build / 1000} p50_ns=${sample[499]} " +
        "p95_ns=${sample[949]} p99_ns=${sample[989]} bytes_per_1000=$allocated")
}
