package dev.lineworks.power.physics

import kotlin.math.abs

private fun near(actual: Double, expected: Double) {
    check(abs(actual - expected) < 1e-6) { "$actual != $expected" }
}

/** Четыре узла, два независимых контура. Простое кольцо сюда не подходит. */
private fun mesh(): Circuit = Circuit(
    4,
    intArrayOf(0, 1, 2, 3, 0, 1),
    intArrayOf(1, 2, 3, 0, 2, 3),
    doubleArrayOf(.2, .2, .2, .2, .5, .5)
)

fun checkDecomposition() {
    val tree = Circuit(4, intArrayOf(0, 1, 1), intArrayOf(1, 2, 3), doubleArrayOf(.1, .1, .2))
    check(tree.solve(128.0, doubleArrayOf(0.0, 0.0, 10.0, 10.0)))
    check(tree.iterations == 0)
    near(tree.amperes(0), 20.0)

    val ring = Circuit(3, intArrayOf(0, 1, 0), intArrayOf(1, 2, 2), doubleArrayOf(.1, .1, .4))
    check(ring.solve(128.0, doubleArrayOf(0.0, 0.0, 30.0), 0))
    check(ring.iterations == 0)
    near(ring.amperes(0), 20.0)
    near(ring.amperes(2), 10.0)

    val circuit = mesh()
    val demand = doubleArrayOf(0.0, 0.0, 8.0, 8.0)
    check(!circuit.solve(128.0, demand, 0))
    check(!circuit.pending)
    check(circuit.solve(128.0, demand))
    check(circuit.iterations > 0)
    near(circuit.wattsLost, circuit.amperes(0).let { var sum = 0.0; for (e in 0 until 6) sum += circuit.amperes(e) * circuit.amperes(e) * doubleArrayOf(.2, .2, .2, .2, .5, .5)[e]; sum })
    near(circuit.volts(2), 126.2857142857)
    near(circuit.volts(3), 126.4571428571)

    val paused = mesh()
    paused.deadlineNanos = System.nanoTime() - 1
    check(!paused.solve(128.0, demand, 64))
    check(paused.pending)
    val steps = paused.iterations
    paused.deadlineNanos = Long.MAX_VALUE
    check(paused.solve(128.0, demand, 64))
    check(!paused.pending)
    check(paused.iterations >= steps)
    near(paused.volts(2), circuit.volts(2))

    val bases = Array(10) { mesh() }
    repeat(10) { i ->
        check(bases[i].solve(128.0, demand))
        near(bases[i].wattsLost, circuit.wattsLost)
    }
}
