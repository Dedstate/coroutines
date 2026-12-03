package lab.proof

import lab.fixed.Indexer as FixedIndexer
import lab.given.Indexer as GivenIndexer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.concurrent.thread
import kotlin.system.measureNanoTime
import java.io.File

class ThroughputTest {
    private val input = makeInput()
    private val all = input.flatten()
    private val expectedLines = all.sumOf { it.second.toLong() }
    private val expectedCounts = all.groupingBy { it.first.substringAfterLast('.') }.eachCount()

    private var originalMismatches = 0

    private fun run(fixed: Boolean, workers: Int): Double {
        val parts = if (workers == 1) listOf(all) else input
        val corrected = FixedIndexer()
        val original = GivenIndexer()
        val record: (String, Int) -> Unit = if (fixed) corrected::record else original::record
        val elapsed = measureNanoTime {
            val threads = parts.map { part -> thread { for ((path, lines) in part) record(path, lines) } }
            threads.forEach { it.join() }
        }
        if (fixed) {
            val result = corrected.snapshot()
            assertEquals(expectedLines, result.totalLines)
            assertEquals(expectedCounts, result.filesByExtension)
        } else {
            val result = original.snapshot()
            if (result.totalLines != expectedLines || result.filesByExtension != expectedCounts) {
                originalMismatches++
            }
        }
        return elapsed / 1_000_000.0
    }

    @Test
    fun fixedMatchesSequential() {
        run(true, 8)
    }

    @Test
    fun benchmark() {
        run(true, 8)
        val variants = listOf("given/8" to (false to 8), "fixed/8" to (true to 8), "fixed/1" to (true to 1))
        repeat(3) { for ((_, config) in variants) run(config.first, config.second) }
        originalMismatches = 0
        val samples = variants.associate { it.first to mutableListOf<Double>() }
        repeat(5) { round ->
            for ((name, config) in if (round % 2 == 0) variants else variants.reversed()) {
                samples.getValue(name).add(run(config.first, config.second))
            }
        }
        fun median(name: String) = samples.getValue(name).sorted()[2]
        val report = buildString {
            appendLine("JDK=${System.getProperty("java.version")}; OS=${System.getProperty("os.name")} ${System.getProperty("os.arch")}; CPUs=${Runtime.getRuntime().availableProcessors()}")
            appendLine("FILES=$FILES SEED=$SEED, warmup=3, measurements=5, ms")
            samples.forEach { (name, times) -> appendLine("$name: $times; median=${median(name)}; range=${times.minOrNull()}..${times.maxOrNull()}") }
            appendLine("given/8 mismatches: $originalMismatches/5")
            appendLine("Overhead: ${(median("fixed/8") - median("given/8")) / median("given/8") * 100}%")
            appendLine("Scaling: ${median("fixed/1") / median("fixed/8")}")
        }
        println(report)
        val file = File("build/reports/throughput.txt")
        file.parentFile.mkdirs()
        file.writeText(report)
    }
}
