package dev.lineworks.power.network

import net.minecraft.server.level.ServerLevel
import dev.lineworks.power.NodeKind
import dev.lineworks.power.Voltage
import java.util.UUID

/**
 * Связи неизменны до монтажа или демонтажа. Положение рубильников, загрузку и занятость
 * проводов проверяем во время поиска, чтобы не передавать энергию по отключённому пути.
 * Только для последовательного использования серверным потоком одного измерения.
 */
internal class RoutePlan(data: PowerSavedData) {
    private val nodes = data.nodes.values.sortedBy { it.id }.toTypedArray()
    private val index = nodes.indices.associateBy { nodes[it].id }
    private val edges = data.spans.values.filterNot { it.removed }.sortedBy { it.id }.toTypedArray()
    private val head = IntArray(nodes.size) { -1 }
    private val next = IntArray(edges.size * 2)
    private val target = IntArray(next.size)
    private val distance = LongArray(nodes.size)
    private val previous = IntArray(nodes.size)
    private val heap = IntArray(nodes.size)
    private val position = IntArray(nodes.size) { -1 }
    private val seen = LongArray(nodes.size)
    private var size = 0
    private val path = ArrayList<PowerSpan>()
    var searches = 0L
        private set

    init {
        for (i in edges.indices.reversed()) {
            val u = index.getValue(edges[i].a)
            val v = index.getValue(edges[i].b)
            link(2 * i, u, v)
            link(2 * i + 1, v, u)
        }
    }

    private fun link(i: Int, from: Int, to: Int) {
        target[i] = to
        next[i] = head[from]
        head[from] = i
    }

    private fun before(u: Int, v: Int) =
        distance[u] < distance[v] || distance[u] == distance[v] && u < v

    private fun put(i: Int, u: Int) {
        heap[i] = u
        position[u] = i
    }

    private fun offer(u: Int, meters: Long, via: Int) {
        var i = if (seen[u] == searches) position[u] else size++
        seen[u] = searches
        distance[u] = meters
        previous[u] = via
        while (i > 0) {
            val parent = (i - 1) / 2
            if (!before(u, heap[parent])) break
            put(i, heap[parent])
            i = parent
        }
        put(i, u)
    }

    private fun poll(): Int {
        val u = heap[0]
        val last = heap[--size]
        var i = 0
        while (2 * i + 1 < size) {
            var child = 2 * i + 1
            if (child + 1 < size && before(heap[child + 1], heap[child])) child++
            if (!before(heap[child], last)) break
            put(i, heap[child])
            i = child
        }
        if (size > 0) put(i, last)
        position[u] = -1
        return u
    }

    /** Возвращает кратчайший путь либо null. Результат переиспользуется следующим вызовом. */
    fun find(level: ServerLevel, from: UUID, to: UUID, voltage: Voltage): List<PowerSpan>? {
        val start = index[from] ?: return null
        val end = index[to] ?: return null
        searches++
        size = 0
        path.clear()
        offer(start, 0, -1)
        while (size > 0) {
            val u = poll()
            val node = nodes[u]
            if (!PowerNetwork.conducts(level, node)) continue
            if (u == end) {
                var via = previous[u]
                while (via >= 0) {
                    path.add(edges[via / 2])
                    via = previous[target[via xor 1]]
                }
                path.reverse()
                return path
            }
            if (u != start && node.kind == NodeKind.TRANSFORMER) continue
            var link = head[u]
            while (link >= 0) {
                val i = link
                link = next[i]
                val edge = edges[i / 2]
                if (edge.voltage != voltage) continue
                val v = target[i]
                val meters = distance[u] + edge.meters
                if (seen[v] != searches || position[v] >= 0 && meters < distance[v]) offer(v, meters, i)
            }
        }
        return null
    }
}
