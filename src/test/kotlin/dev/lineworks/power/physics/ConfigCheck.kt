package dev.lineworks.power.physics

import com.electronwill.nightconfig.core.CommentedConfig
import com.electronwill.nightconfig.toml.TomlParser
import com.electronwill.nightconfig.toml.TomlWriter
import dev.lineworks.power.PowerConfig
import java.io.File

fun checkPowerConfig() {
    val config = CommentedConfig.inMemory()
    val spec = PowerConfig.SPEC
    spec.correct(config)
    check(config.get<Double>("lossPercentPer100Blocks.hv") == 35.0)
    val example = TomlWriter().writeToString(config)
    check(spec.isCorrect(TomlParser().parse(example)))
    File("build/reports/lineworks-server.toml").apply {
        parentFile.mkdirs()
        writeText(example)
    }
    config.set<Double>("lossPercentPer100Blocks.hv", 7.5)
    config.set<Int>("ratedAmps.mv", 12)
    config.set<Double>("volts.lv", 120.0)
    check(spec.isCorrect(config))
    config.set<Int>("equipment.conversionLossPercent", 0)
    config.set<Double>("breaker.tripRatio", 1.8)
    config.set<Boolean>("alerts.showSparks", false)
    config.set<Int>("meter.historyPoints", 400)
    check(spec.isCorrect(config))
    config.set<Int>("equipment.conversionLossPercent", 100)
    config.set<Int>("station.sampleTicks", 0)
    config.set<Int>("meter.historyPoints", 1)
    check(!spec.isCorrect(config))
    spec.correct(config)
    check(spec.isCorrect(config))
}
