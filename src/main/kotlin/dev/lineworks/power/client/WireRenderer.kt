package dev.lineworks.power.client

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.Tesselator
import com.mojang.blaze3d.vertex.VertexFormat
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.phys.BlockHitResult
import dev.lineworks.power.NodeKind
import dev.lineworks.power.block.PowerNodeBlock
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.client.event.RenderLevelStageEvent
import dev.lineworks.power.PowerCurve
import dev.lineworks.power.Voltage
import dev.lineworks.power.network.SpanView

/** Рисует провисающие провода и дугу предпросмотра одной кривой. */
object WireRenderer {
    fun render(event: RenderLevelStageEvent) {
        if (event.stage != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return
        val minecraft = Minecraft.getInstance()
        val camera = event.camera.position
        val pose = event.poseStack
        pose.pushPose()
        RenderSystem.enableDepthTest()
        RenderSystem.depthMask(true)
        RenderSystem.setShader(GameRenderer::getPositionColorShader)
        val builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR)
        val matrix = pose.last().pose()
        for (span in ClientPowerCache.spans.values) {
            drawSpan(builder, matrix, span, camera)
        }
        val start = ClientPowerCache.selectStart()
        val hit = minecraft.hitResult
        if (start != null && hit != null) {
            val end = hit.location
            val voltage = ClientPowerCache.selectVoltage()
            val dest = (hit as? BlockHitResult)?.blockPos
            val startTarget = dest?.let { PowerCurve.anchor(it) } ?: end
            drawCurve(builder, matrix, contacts(start, startTarget, voltage, camera, keepSelected = true),
                dest?.let { contacts(it, PowerCurve.anchor(start), voltage, camera, end, click = end) }
                    ?: Contacts(end.subtract(camera)), voltage, false)
        }
        val mesh = builder.build()
        if (mesh != null) {
            com.mojang.blaze3d.vertex.BufferUploader.drawWithShader(mesh)
        }
        pose.popPose()
    }

    private fun drawSpan(builder: com.mojang.blaze3d.vertex.BufferBuilder, matrix: org.joml.Matrix4f, span: SpanView, camera: Vec3) {
        val a = BlockPos(span.ax, span.ay, span.az)
        val b = BlockPos(span.bx, span.by, span.bz)
        drawCurve(builder, matrix, contacts(a, PowerCurve.anchor(b), span.voltage, camera, port = span.aPort),
            contacts(b, PowerCurve.anchor(a), span.voltage, camera, port = span.bPort), span.voltage, span.open, highlight = GridOverlay.tint(span.id))
    }

    private data class Contacts(val center: Vec3, val spacing: Vec3 = Vec3.ZERO)

    internal fun tutorial(builder: com.mojang.blaze3d.vertex.VertexConsumer, matrix: org.joml.Matrix4f,
                          world: net.minecraft.world.level.BlockGetter, a: BlockPos, b: BlockPos,
                          tier: Voltage, progress: Double, pulse: Double, open: Boolean, aPort: Int, bPort: Int) {
        val start = contacts(a, PowerCurve.anchor(b), tier, Vec3.ZERO, world = world, port = aPort)
        val end = contacts(b, PowerCurve.anchor(a), tier, Vec3.ZERO, world = world, port = bPort)
        val tip = if (progress >= 1) end else Contacts(start.center.lerp(end.center, progress), end.spacing)
        drawCurve(builder, matrix, start, tip, tier, open, pulse)
    }

    // Точка крепления берётся из PowerCurve: сервер выбирает порт по той же геометрии.
    private fun contacts(pos: BlockPos, other: Vec3, voltage: Voltage, camera: Vec3,
                         fallback: Vec3 = PowerCurve.anchor(pos),
                         world: net.minecraft.world.level.BlockGetter? = Minecraft.getInstance().level,
                         port: Int? = null, click: Vec3? = null, keepSelected: Boolean = false): Contacts {
        val state = world?.getBlockState(pos)
        val block = state?.block as? PowerNodeBlock ?: return Contacts(fallback.subtract(camera))
        val mast = state.getValue(PowerNodeBlock.MAST)
        val facing = state.getValue(PowerNodeBlock.FACING)
        val mount = PowerCurve.mountFacing(facing, mast)
        val right = PowerCurve.pinRight(mount)
        val index = port ?: previewPort(pos, block, voltage, other, click, keepSelected, facing, mast)
            ?: return Contacts(fallback.subtract(camera))
        val physical = if (block.kind == NodeKind.TRANSFORMER && block.voltage == Voltage.LV) {
            val existing = if (world === Minecraft.getInstance().level) ClientPowerCache.transformerScore(pos, mount) else 0.0
            val extra = if (port == null || world !== Minecraft.getInstance().level)
                PowerCurve.swapScore(pos, mount, voltage, other) else 0.0
            PowerCurve.transformerPin(index, existing + extra)
        } else index
        val pin = PowerCurve.localPin(block.kind, block.voltage, physical, mast)
        val worldPin = PowerCurve.pinWorld(pos, block.kind, block.voltage, physical, facing, mast)
        return Contacts(worldPin.subtract(camera), right.scale(pin.pitch / 16))
    }

    /** Предпросмотр повторяет серверный выбор: клик по клемме, иначе ближайший свободный шпиль. */
    private fun previewPort(
        pos: BlockPos, block: PowerNodeBlock, voltage: Voltage, other: Vec3, click: Vec3?,
        keepSelected: Boolean, facing: Direction, mast: Int
    ): Int? {
        val ports = PowerCurve.nodePorts(block.kind, block.voltage)
        val occupied = ClientPowerCache.occupiedMask(pos)
        val clickSocket = voltage == block.voltage && (block.kind == NodeKind.TERMINAL || block.kind == NodeKind.JUNCTION || block.kind.station)
        if (clickSocket) {
            if (keepSelected) return ClientPowerCache.select?.port
            val hit = click ?: return null
            return ClientPowerCache.previewPort(pos, ports.size, PowerCurve.socketPosition(pos, facing, hit))
        }
        return PowerCurve.closestFreePort(
            pos, block.kind, block.voltage, facing, mast, ports, voltage, occupied, other
        )
    }

    private fun drawCurve(
        builder: com.mojang.blaze3d.vertex.VertexConsumer,
        matrix: org.joml.Matrix4f,
        start: Contacts,
        end: Contacts,
        voltage: Voltage,
        open: Boolean,
        pulse: Double = -1.0,
        highlight: Int? = null
    ) {
        val a = start.center
        val b = end.center
        val axis = b.subtract(a)
        if (axis.lengthSqr() < 0.0001) return
        val distance = a.add(axis.scale((-a.dot(axis) / axis.lengthSqr()).coerceIn(0.0, 1.0))).length()
        val segments = when {
            distance > 96 -> 4
            distance > 48 -> 8
            else -> 16
        }
        val side = if (axis.horizontalDistanceSqr() < 1e-8) Vec3(1.0, 0.0, 0.0)
            else Vec3(-axis.z, 0.0, axis.x).normalize()
        val up = side.cross(axis).normalize()
        val sides = if (distance > 48) 4 else 8
        val normals = Array(sides) {
            val angle = (it + 0.5) * Math.PI * 2 / sides
            side.scale(kotlin.math.cos(angle)).add(up.scale(kotlin.math.sin(angle)))
        }
        val length = axis.length()
        val high = voltage >= Voltage.HV
        val bays = (length / 4).toInt().coerceAtLeast(1)
        val points = PowerCurve.samples(a, b, if (high) bays * when {
            distance > 64 -> 2
            distance > 24 -> 4
            else -> 8
        } else segments)
        fun tube(p: Vec3, q: Vec3, radius: Double, color: Int, section: Array<Vec3> = normals,
                 endRadius: Double = radius) {
            for (j in section.indices) {
                val u = section[j].scale(radius)
                val v = section[(j + 1) % section.size].scale(radius)
                val shade = (0.72 + (u.y + v.y) * 0.15 / radius + (u.x + v.x) * 0.06 / radius).toFloat()
                fun vertex(point: Vec3, offset: Vec3) {
                    builder.addVertex(matrix, (point.x + offset.x).toFloat(), (point.y + offset.y).toFloat(),
                        (point.z + offset.z).toFloat()).setColor(
                        (color shr 16 and 255) * shade / 255f, (color shr 8 and 255) * shade / 255f,
                        (color and 255) * shade / 255f, 1f)
                }
                vertex(p, u)
                vertex(q, if (radius == endRadius) u else section[j].scale(endRadius))
                vertex(q, if (radius == endRadius) v else section[(j + 1) % section.size].scale(endRadius))
                vertex(p, v)
            }
        }
        val radius = when (voltage) {
            Voltage.LV -> 0.035
            Voltage.MV -> 0.068
            Voltage.HV -> 0.112
            Voltage.EHV -> 0.13
        }
        val color = highlight ?: if (open) 0x666666 else voltage.color
        val lit = if (pulse < 0) -1 else (pulse * points.lastIndex).toInt()
        if (!high) {
            for (i in 0 until points.lastIndex) {
                tube(points[i], points[i+1], radius, if (i == lit) 0xFFF489 else color)
            }
            return
        }
        val along = axis.normalize()
        val offsets = listOf(up.scale(.19), side.scale(.34).add(up.scale(-.13)), side.scale(-.34).add(up.scale(-.13)))
        val metal = if (open) 0x747578 else 0xBDCDD5
        val brass = if (open) 0x776F61 else 0xEEAD51
        val jacket = 0x384252
        val porcelain = if (open) 0x868784 else 0x75CDC1
        // Локальное сечение распорки перпендикулярно ей, а не оси магистрали.
        fun brace(p: Vec3, q: Vec3, r: Double, tint: Int) {
            val width = along.cross(q.subtract(p)).normalize()
            val section = arrayOf(along.add(width), along.subtract(width), along.add(width).reverse(), width.subtract(along))
            tube(p, q, r, tint, section)
        }
        // У промышленной клеммы один ввод. У самой гильзы все три фазы сходятся
        // в точку и сужаются, у траверсы остаются на трёх раздельных контактах.
        fun endpoint(i: Int) = if (i * 2 <= points.lastIndex) start else end
        val spread = DoubleArray(points.size) { i ->
            (points[i].distanceTo(endpoint(i).center) / minOf(1.5, axis.length() / 2)).coerceAtMost(1.0)
        }
        val radii = DoubleArray(points.size) { i ->
            if (endpoint(i).spacing.lengthSqr() == 0.0) .048 + (radius - .048) * spread[i] else radius
        }
        fun strand(i: Int, j: Int): Vec3 {
            val contact = endpoint(i)
            val order = if (contact.spacing.dot(side) < 0) -1.0 else 1.0
            val socket = contact.spacing.scale(order * when (j) { 1 -> 1.0; 2 -> -1.0; else -> 0.0 })
            return points[i].add(socket.lerp(offsets[j], spread[i]))
        }
        val phases = Array(3) { j -> Array(points.size) { i -> strand(i, j) } }
        // Верхний трос натянут сильнее фаз. На коротких перемычках подвес не нужен.
        val messenger = if (length < 4) null else Array(points.size) { i ->
            val t = i.toDouble() / points.lastIndex
            val lift = minOf(1.0, t * length / 2, (1 - t) * length / 2)
            val socketHeight = if (endpoint(i).spacing.lengthSqr() == 0.0) .17 * spread[i] else .17
            points[i].add(up.scale(socketHeight + lift * (.55 + .35 * (a.lerp(b, t).y - points[i].y))))
        }
        val step = points.lastIndex / bays
        for (i in 0 until points.lastIndex) {
            for ((j, phase) in phases.withIndex()) {
                val tint = if (highlight != null || open || voltage == Voltage.EHV) color else when (j) {
                    0 -> 0xE2E5DE
                    1 -> metal
                    else -> 0xA7B5C8
                }
                tube(phase[i], phase[i+1], radii[i], if (i == lit) 0xFFF489 else tint, endRadius = radii[i+1])
            }
            if (messenger == null) continue
            tube(messenger[i], messenger[i+1], .041, 0x65717F)
            if (distance > 64 || i % step != step / 2) continue
            val top = messenger[i]
            val center = phases[0][i]
            val left = phases[1][i]
            val right = phases[2][i]
            brace(left, right, .032, jacket)
            brace(left, center, .032, jacket)
            brace(right, center, .032, jacket)
            brace(center, top, .037, metal)
            if (distance > 32) continue
            for (j in 0..2) {
                val t = .33 + j * .16
                brace(center.lerp(top, t), center.lerp(top, t + .09), .084, porcelain)
            }
            for (seat in listOf(top, center, left, right)) {
                val r = if (seat === top) .074 else .149
                val inner = if (seat === top) .031 else .092
                fun at(t: Double) = seat.add(along.scale(t))
                tube(at(-.14), at(-.09), inner, jacket, endRadius = r)
                tube(at(-.09), at(-.05), r, brass)
                tube(at(-.05), at(.05), r, jacket)
                tube(at(.05), at(.09), r, brass)
                tube(at(.09), at(.14), r, jacket, endRadius = inner)
            }
        }
    }
}
