package dev.lineworks.power.physics

/**
 * Разбивает цепь на двусвязные части алгоритмом Тарьяна без рекурсии.
 * Блоки записаны от листьев к источнику. У каждого блока единственный вход
 * со стороны источника. Все остальные его узлы принадлежат ему ровно один раз.
 * Общие массивы позволяют не создавать отдельный объект для каждого провода дерева.
 */
internal class Blocks(count: Int, a: IntArray, b: IntArray) {
    val root = IntArray(count - 1)
    val edgeStart = IntArray(count)
    val nodeStart = IntArray(count)
    val edges = IntArray(a.size)
    val nodes = IntArray(count - 1)
    var size = 0
        private set
    var hasMesh = false
        private set

    init {
        // Каждый узел хранит следующую непроверенную дугу. Для возврата вверх
        // достаточно помнить ребро входа, в том числе при параллельных проводах.
        val cursor = IntArray(count) { -1 }
        val next = IntArray(2 * a.size)
        for (e in a.indices) {
            next[2 * e] = cursor[a[e]]
            next[2 * e + 1] = cursor[b[e]]
            cursor[a[e]] = 2 * e
            cursor[b[e]] = 2 * e + 1
        }
        val parent = IntArray(count) { -1 }
        val entered = IntArray(count)
        val low = IntArray(count)
        val stack = IntArray(a.size)
        var top = 0
        var time = 1
        var u = 0
        entered[u] = time
        low[u] = time
        while (true) {
            val link = cursor[u]
            if (link >= 0) {
                cursor[u] = next[link]
                val e = link / 2
                if (e == parent[u]) continue
                val v = if (a[e] == u) b[e] else a[e]
                if (entered[v] == 0) {
                    stack[top++] = e
                    parent[v] = e
                    entered[v] = ++time
                    low[v] = time
                    u = v
                } else if (entered[v] < entered[u]) {
                    stack[top++] = e
                    low[u] = minOf(low[u], entered[v])
                }
                continue
            }
            if (u == 0) break
            val incoming = parent[u]
            val p = if (a[incoming] == u) b[incoming] else a[incoming]
            low[p] = minOf(low[p], low[u])
            // Из поддерева нельзя попасть выше p в обход p. Отделяем блок,
            // сохраняя порядок обхода: в простом кольце последнее ребро замыкает путь.
            if (low[u] >= entered[p]) {
                var first = top - 1
                while (stack[first] != incoming) first--
                var ne = edgeStart[size]
                var nn = nodeStart[size]
                for (j in first until top) {
                    val e = stack[j]
                    edges[ne++] = e
                    if (parent[a[e]] == e) nodes[nn++] = a[e]
                    else if (parent[b[e]] == e) nodes[nn++] = b[e]
                }
                top = first
                if (ne - edgeStart[size] > nn - nodeStart[size] + 1) hasMesh = true
                root[size++] = p
                edgeStart[size] = ne
                nodeStart[size] = nn
            }
            u = p
        }
        require(time == count) { "У каждого потребителя должен быть путь к источнику" }
    }
}
