package dev.lineworks.power

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.phys.Vec3
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Общая кривая провиса для предпросмотра, проверки трассы и итоговой модели. */
object PowerCurve {
    /** Положение прицела вдоль ряда контактов в пикселях модели до поворота блока. */
    fun socketPosition(pos: BlockPos, facing: Direction, hit: Vec3): Double = 16 * when (facing) {
        Direction.EAST -> hit.z - pos.z
        Direction.SOUTH -> pos.x + 1 - hit.x
        Direction.WEST -> pos.z + 1 - hit.z
        else -> hit.x - pos.x
    }

    fun socketX(count: Int, index: Int) = if (count == 2) 6.0 + 4 * index else 2.75 + 3.5 * index

    fun nearestSocket(count: Int, position: Double, occupied: Int): Int? {
        var nearest: Int? = null
        var distance = Double.POSITIVE_INFINITY
        for (i in 0 until count) {
            if (occupied and (1 shl i) != 0) continue
            val delta = kotlin.math.abs(socketX(count, i) - position)
            if (delta < distance) {
                distance = delta
                nearest = i
            }
        }
        return nearest
    }

    // Положительный итог означает, что при обмене шпилей НН и СН сумма
    // квадратов расстояний до соседей меньше. При равенстве оставляем штатные места.
    fun swapScore(pos: BlockPos, facing: Direction, voltage: Voltage, target: Vec3): Double {
        val offset = target.subtract(anchor(pos)).dot(pinRight(facing))
        return if (voltage == Voltage.LV) offset else -offset
    }

    fun transformerPin(port: Int, score: Double): Int =
        if (score <= 0.0) port else if (port < 4) 4 else 0

    fun anchor(pos: BlockPos): Vec3 = Vec3(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5)

    /** Порты узла: индекс и класс напряжения. Совпадает с серверным списком при установке блока. */
    fun nodePorts(kind: NodeKind, blockVoltage: Voltage): List<Pair<Int, Voltage>> = when (kind) {
        NodeKind.TERMINAL, NodeKind.DISCONNECT, NodeKind.BREAKER, NodeKind.SUSPENSION, NodeKind.TRAVERSE, NodeKind.STAND ->
            listOf(0 to blockVoltage, 1 to blockVoltage)
        NodeKind.INSULATOR, NodeKind.JUNCTION, NodeKind.STATION_INPUT, NodeKind.STATION_OUTPUT ->
            listOf(0 to blockVoltage, 1 to blockVoltage, 2 to blockVoltage, 3 to blockVoltage)
        NodeKind.TRANSFORMER -> {
            val high = blockVoltage.higher()
            listOf(0 to blockVoltage, 1 to blockVoltage, 2 to blockVoltage, 3 to blockVoltage, 4 to high, 5 to high)
        }
    }

    /**
     * Локальные координаты шпиля в пикселях модели до поворота блока.
     * Несколько портов одного напряжения могут сходиться в один видимый шпиль:
     * тогда все они дают одну и ту же точку, и провод всё равно садится на модель.
     */
    data class Pin(val x: Double, val y: Double, val z: Double, val pitch: Double = 0.0)

    fun localPin(kind: NodeKind, blockVoltage: Voltage, port: Int, mast: Int): Pin = when (kind) {
        NodeKind.TERMINAL -> Pin(socketX(2, port.coerceIn(0, 1)), 10.25, 14.125)
        NodeKind.JUNCTION, NodeKind.STATION_INPUT, NodeKind.STATION_OUTPUT -> Pin(socketX(4, port.coerceIn(0, 3)), 16.0, 9.0)
        NodeKind.DISCONNECT, NodeKind.BREAKER -> Pin(if (port == 0) 4.0 else 12.0, 15.5, 9.0)
        NodeKind.TRANSFORMER -> if (blockVoltage == Voltage.LV) {
            // НН/СН: порты 0..3 сидят на левом шпиле, 4..5 — на правом.
            Pin(if (port < 4) 4.0 else 12.0, 14.25, 8.0)
        } else if (port < 4) {
            Pin(8.0, if (mast != 0) 15.5 else 14.25, 4.0)
        } else if (mast != 0) {
            Pin(8.0, 20.875, 11.0, 8.0)
        } else {
            Pin(8.0, 13.75, 11.0, 5.0)
        }
        NodeKind.INSULATOR -> Pin(8.0, 12.5, 8.0)
        NodeKind.SUSPENSION -> Pin(8.0, 2.5, 8.0)
        NodeKind.TRAVERSE -> if (mast != 0) Pin(8.0, 20.875, 8.0, 8.0) else Pin(8.0, 13.75, 8.0, 5.0)
        NodeKind.STAND -> Pin(8.0, 8.0, 8.0)
    }

    /** Направление модели: у магистрали его задаёт mast, у остальных блоков — facing. */
    fun mountFacing(facing: Direction, mast: Int): Direction =
        if (mast == 0) facing else Direction.from2DDataValue(mast - 1).opposite

    fun pinRight(facing: Direction): Vec3 = when (facing) {
        Direction.EAST -> Vec3(0.0, 0.0, 1.0)
        Direction.SOUTH -> Vec3(-1.0, 0.0, 0.0)
        Direction.WEST -> Vec3(0.0, 0.0, -1.0)
        else -> Vec3(1.0, 0.0, 0.0)
    }

    /** Мировая точка крепления провода. Рисовальщик и выбор порта считают её одинаково. */
    fun pinWorld(
        pos: BlockPos, kind: NodeKind, blockVoltage: Voltage, port: Int,
        facing: Direction, mast: Int
    ): Vec3 {
        val pin = localPin(kind, blockVoltage, port, mast)
        val mount = mountFacing(facing, mast)
        val center = anchor(pos)
        val right = pinRight(mount)
        if (kind == NodeKind.TERMINAL) {
            val outward = Vec3.atLowerCornerOf(mount.opposite.normal)
            val up = outward.cross(right)
            return center
                .add(right.scale((pin.x - 8.0) / 16))
                .add(up.scale((pin.y - 8.0) / 16))
                .add(outward.scale((pin.z - 8.0) / 16))
        }
        val back = Vec3(-right.z, 0.0, right.x)
        return center
            .add(right.scale((pin.x - 8.0) / 16))
            .add(0.0, (pin.y - 8.0) / 16, 0.0)
            .add(back.scale((pin.z - 8.0) / 16))
    }

    /**
     * Свободный порт нужного напряжения, чей шпиль ближе всего к цели.
     * Занятые порты пропускает. При равном расстоянии берёт меньший индекс.
     * `keep` — порт, который этот же пролёт уже занимает: его можно оставить или сменить.
     */
    fun closestFreePort(
        pos: BlockPos, kind: NodeKind, blockVoltage: Voltage, facing: Direction, mast: Int,
        ports: List<Pair<Int, Voltage>>, voltage: Voltage, occupied: Int, target: Vec3, keep: Int? = null
    ): Int? {
        if (kind == NodeKind.TERMINAL && voltage != blockVoltage) return null
        var best: Int? = null
        var bestDist = Double.POSITIVE_INFINITY
        for ((index, portVoltage) in ports) {
            if (portVoltage != voltage) continue
            if (occupied and (1 shl index) != 0 && index != keep) continue
            val dist = pinWorld(pos, kind, blockVoltage, index, facing, mast).distanceToSqr(target)
            if (dist < bestDist - 1e-12 || (kotlin.math.abs(dist - bestDist) <= 1e-12 && (best == null || index < best))) {
                bestDist = dist
                best = index
            }
        }
        return best
    }

    fun lengthMeters(a: BlockPos, b: BlockPos): Int {
        val dx = (a.x - b.x).toDouble()
        val dy = (a.y - b.y).toDouble()
        val dz = (a.z - b.z).toDouble()
        return ceil(sqrt(dx * dx + dy * dy + dz * dz)).toInt().coerceAtLeast(1)
    }

    fun sag(a: Vec3, b: Vec3): Double {
        val horizontal = sqrt((a.x - b.x) * (a.x - b.x) + (a.z - b.z) * (a.z - b.z))
        if (horizontal < 0.05) return 0.0
        return min(4.0, horizontal * 0.04)
    }

    fun point(a: Vec3, b: Vec3, t: Double): Vec3 {
        val sag = sag(a, b)
        val x = a.x + (b.x - a.x) * t
        val y = a.y + (b.y - a.y) * t - 4.0 * sag * t * (1.0 - t)
        val z = a.z + (b.z - a.z) * t
        return Vec3(x, y, z)
    }

    fun samples(a: Vec3, b: Vec3, segments: Int): List<Vec3> {
        val count = max(2, segments)
        return (0..count).map { point(a, b, it / count.toDouble()) }
    }

    fun bounds(a: BlockPos, b: BlockPos): Pair<BlockPos, BlockPos> {
        val start = anchor(a)
        val end = anchor(b)
        val sag = sag(start, end)
        val minX = min(a.x, b.x)
        val minY = min(a.y, b.y) - ceil(sag).toInt()
        val minZ = min(a.z, b.z)
        val maxX = max(a.x, b.x)
        val maxY = max(a.y, b.y)
        val maxZ = max(a.z, b.z)
        return BlockPos(minX, minY, minZ) to BlockPos(maxX, maxY, maxZ)
    }
}
