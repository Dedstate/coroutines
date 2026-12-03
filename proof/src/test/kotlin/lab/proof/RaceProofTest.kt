package lab.proof

import lab.fixed.Indexer as FixedIndexer
import lab.given.Indexer as GivenIndexer
import org.jetbrains.lincheck.Lincheck
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.concurrent.thread

@Tag("race-proof")
class RaceProofTest {
    private val marker = "INDEXER_STATS_MISMATCH"
    private var firstTrace: String? = null

    @Test
    fun checkTarget() {
        val target = requireNotNull(System.getProperty("kfd.target"))
        require(target in setOf("given", "fixed")) { "Unknown target: $target" }
        val failures = (1..100).count { defectReproduced(target) }
        firstTrace?.let { trace ->
            val file = File("build/reports/race-proof/$target.txt")
            file.parentFile.mkdirs()
            file.writeText(trace)
            println(trace)
        }
        println("RACE-PROOF: $failures/100 runs failed on $target/")
        assertEquals(0, failures, "Counterexample found")
    }

    private fun verify(lines: Long, counts: Map<String, Int>) {
        check(lines == 8L && counts == mapOf("kt" to 2)) {
            "$marker expected=(8, {kt=2}), actual=($lines, $counts)"
        }
    }

    private fun defectReproduced(target: String): Boolean {
        try {
            Lincheck.runConcurrentTest {
                if (target == "given") {
                    val indexer = GivenIndexer()
                    val a = thread { indexer.record("A.kt", 3) }
                    val b = thread { indexer.record("B.kt", 5) }
                    a.join(); b.join()
                    val result = indexer.snapshot()
                    verify(result.totalLines, result.filesByExtension)
                } else {
                    val indexer = FixedIndexer()
                    val a = thread { indexer.record("A.kt", 3) }
                    val b = thread { indexer.record("B.kt", 5) }
                    a.join(); b.join()
                    val result = indexer.snapshot()
                    verify(result.totalLines, result.filesByExtension)
                }
            }
            return false
        } catch (e: Throwable) {
            val trace = e.stackTraceToString()
            if (!generateSequence(e) { it.cause }.any { it.message?.contains(marker) == true }) throw e
            if (firstTrace == null) firstTrace = trace
            return true
        }
    }
}
