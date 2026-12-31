package com.atlasot.domain

import java.io.File
import java.time.Instant
import kotlin.test.*

class InventoryCsvTest {
    private val caseId = CaseId("water")
    private val assessor = ActorRef(ActorId("a"), "Example", ActorRole.ASSESSOR)
    private val time = Instant.parse("2026-09-01T00:00:00Z")
    private fun read(text: String) = InventoryCsv.read(text.byteInputStream())
    private fun expected(text: String) = read(text).let { it.expected(caseId, it.suggestedMapping()) }

    @Test fun sourceAndNormalizedValuesStaySeparate() {
        val source = "\uFEFFTag,notes,mac,scope\r\n\"a,b\",\"a \"\"quote\"\"\nnew line\", AB-AB-AB-AB-AB-AB ,in_scope\r\n"
        val csv = read(source)
        val mapping = csv.suggestedMapping() + ("Tag" to "asset_tag")
        val row = csv.expected(caseId, mapping).single()
        assertEquals(Sha256.digest(source), csv.hash)
        assertEquals("a,b", row.declaredFields["Tag"])
        assertEquals("a \"quote\"\nnew line", row.normalizedFields["notes"])
        assertEquals(" AB-AB-AB-AB-AB-AB ", row.declaredFields["mac"])
        assertEquals("ab:ab:ab:ab:ab:ab", row.normalizedFields["mac"])
        assertEquals(2L, row.sourceRow)
        assertFails { csv.expected(caseId, mapping + ("notes" to "asset_tag")) }
    }

    @Test fun failBeforeSavingAnyRows() {
        val source = "id,scope,ip\nA,in_scope,192.0.2.1\n"
        for (bad in listOf("A,excluded,", "B,,", "B,in_scope", "B,in_scope,1.2.3.999",
            ",in_scope,", "\"unfinished", "\"bad\"tail,in_scope,")) {
            assertFails { expected(source + bad) }
        }
        assertFails { read("id,ID\na,b") }
        assertFails { read("X".repeat(262145)) }
        assertFails { InventoryCsv.read(byteArrayOf(-1, -2).inputStream()) }
        val rows = "id,scope\n" + (1..64).joinToString("\n") { "$it,in_scope" }
        assertEquals(64, expected(rows).size)
        assertFails { expected("$rows\n65,in_scope") }
    }

    @Test fun physicalTextNeedsAnIndependentAttestation() {
        fun file(name: String) = File(System.getProperty("atlas.reconciliation.fixture"), name)
            .inputStream().use { InventoryCsv.read(it) }
        val input = file("expected.csv")
        val source = file("observations.csv")
        val baseline = input.expected(caseId, input.suggestedMapping())
        fun compare(attested: Boolean) = Reconciliation.propose(caseId, baseline,
            InventoryEvidence.observations(caseId, source, time, assessor, attested))
        assertTrue(compare(false).none { it.status == AssetStatus.CONFIRMED })
        val matches = compare(true)
        assertEquals(12, matches.count { it.status == AssetStatus.CONFIRMED })
        assertEquals(19, matches.size)
        assertEquals(setOf("model", "serial"), matches.single { it.status == AssetStatus.CONFLICT }.conflicts)
        matches.filter { it.status != AssetStatus.CONFIRMED }.forEach {
            assertFalse(ReviewAction.CONFIRM in ReviewAction.allowed(it))
        }
    }
}
