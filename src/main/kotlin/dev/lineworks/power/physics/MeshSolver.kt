package dev.lineworks.power.physics

import kotlin.math.abs
import kotlin.math.max

internal enum class MeshResult { SOLVED, PAUSED, FAILED }

/**
 * Считает падения напряжения в одном двусвязном блоке методом сопряжённых градиентов.
 * Вход блока принят за ноль. Неизвестны только остальные узлы блока.
 * Матрица не хранится: умножение проходит по проводам блока.
 * Предобуславливатель Якоби делит невязку на сумму проводимостей узла.
 */
internal class MeshSolver(
    private val blocks: Blocks,
    private val a: IntArray,
    private val b: IntArray,
    private val ohms: DoubleArray,
    private val drops: DoubleArray,
    private val amps: DoubleArray,
    private val loads: DoubleArray
) {
    private val local = IntArray(drops.size) { -1 }
    private var n = 0
    private var root = 0
    private var edgeFrom = 0
    private var edgeTo = 0
    private var nodeFrom = 0
    private var x = DoubleArray(0)
    private var r = DoubleArray(0)
    private var z = DoubleArray(0)
    private var p = DoubleArray(0)
    private var ap = DoubleArray(0)
    private var diag = DoubleArray(0)
    private var rho = 0.0
    private var scale = 1.0
    var steps = 0
        private set

    fun begin() {
        steps = 0
    }

    fun start(block: Int) {
        root = blocks.root[block]
        val first = blocks.nodeStart[block]
        val end = blocks.nodeStart[block + 1]
        edgeFrom = blocks.edgeStart[block]
        edgeTo = blocks.edgeStart[block + 1]
        nodeFrom = blocks.nodeStart[block]
        n = end - first
        if (x.size < n) {
            x = DoubleArray(n)
            r = DoubleArray(n)
            z = DoubleArray(n)
            p = DoubleArray(n)
            ap = DoubleArray(n)
            diag = DoubleArray(n)
        }
        local[root] = -1
        for (i in 0 until n) {
            val node = blocks.nodes[first + i]
            local[node] = i
            x[i] = drops[node]
            diag[i] = 0.0
        }
        for (k in edgeFrom until edgeTo) {
            val e = blocks.edges[k]
            val g = 1.0 / ohms[e]
            val u = local[a[e]]
            val v = local[b[e]]
            if (u >= 0) diag[u] += g
            if (v >= 0) diag[v] += g
        }
        apply(x, ap)
        scale = 1.0
        for (i in 0 until n) {
            val demand = loads[blocks.nodes[first + i]]
            r[i] = demand - ap[i]
            scale = max(scale, abs(demand))
            z[i] = if (diag[i] > 0.0) r[i] / diag[i] else 0.0
            p[i] = z[i]
        }
        rho = dot(r, z)
    }

    fun advance(limit: Int, deadlineNanos: Long): MeshResult {
        if (converged()) {
            publish()
            return MeshResult.SOLVED
        }
        while (steps < limit) {
            if (System.nanoTime() >= deadlineNanos) return MeshResult.PAUSED
            apply(p, ap)
            val denom = dot(p, ap)
            if (!denom.isFinite() || denom <= 0.0) return MeshResult.FAILED
            val alpha = rho / denom
            if (!alpha.isFinite()) return MeshResult.FAILED
            for (i in 0 until n) {
                x[i] += alpha * p[i]
                r[i] -= alpha * ap[i]
            }
            steps++
            if (converged()) {
                publish()
                return MeshResult.SOLVED
            }
            if (steps >= limit) return MeshResult.FAILED
            for (i in 0 until n) z[i] = if (diag[i] > 0.0) r[i] / diag[i] else 0.0
            val next = dot(r, z)
            if (!next.isFinite()) return MeshResult.FAILED
            val beta = if (rho == 0.0) 0.0 else next / rho
            for (i in 0 until n) p[i] = z[i] + beta * p[i]
            rho = next
        }
        return MeshResult.FAILED
    }

    private fun converged(): Boolean {
        var worst = 0.0
        for (i in 0 until n) worst = max(worst, abs(r[i]))
        return worst <= 1e-8 * scale
    }

    private fun publish() {
        for (i in 0 until n) drops[blocks.nodes[nodeFrom + i]] = x[i]
        drops[root] = 0.0
        for (k in edgeFrom until edgeTo) {
            val e = blocks.edges[k]
            amps[e] = (dropOf(b[e]) - dropOf(a[e])) / ohms[e]
        }
    }

    private fun dropOf(node: Int) = if (node == root) 0.0 else drops[node]

    private fun apply(vector: DoubleArray, out: DoubleArray) {
        out.fill(0.0, 0, n)
        for (k in edgeFrom until edgeTo) {
            val e = blocks.edges[k]
            val g = 1.0 / ohms[e]
            val u = local[a[e]]
            val v = local[b[e]]
            val du = if (u >= 0) vector[u] else 0.0
            val dv = if (v >= 0) vector[v] else 0.0
            val flow = g * (du - dv)
            if (u >= 0) out[u] += flow
            if (v >= 0) out[v] -= flow
        }
    }

    private fun dot(left: DoubleArray, right: DoubleArray): Double {
        var sum = 0.0
        for (i in 0 until n) sum += left[i] * right[i]
        return sum
    }
}
