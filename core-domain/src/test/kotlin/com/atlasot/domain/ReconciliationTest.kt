package com.atlasot.domain

import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ReconciliationTest {
    private val caseId = CaseId("GOLDEN-WATER-001")
    private val now = Instant.parse("2026-09-01T00:00:00Z")

    // Fixed, unquoted fixture format only; not the customer-facing CSV reader.
    private fun rows(file: String): List<Map<String, String>> {
        val lines = File(requireNotNull(System.getProperty("atlas.reconciliation.fixture")), file).readLines()
        val headers = lines.first().split(',')
        return lines.drop(1).map { line ->
            val columns = line.split(',')
            require(columns.size == headers.size && '"' !in line)
            headers.zip(columns).toMap()
        }
    }

    private fun record(id: String, fields: Map<String, String>, row: Long = 1) = ExpectedRecord(
        ExpectedRecordId(id), caseId, ArtifactId("expected"), row,
        Sha256.digest(CanonicalText.encode(fields.values)), fields,
        mapOf("scope_status" to "in_scope") + fields,
    )

    private fun observation(
        id: String,
        attributes: Map<String, String>,
        source: EvidenceSourceType = EvidenceSourceType.PASSIVE_CAPTURE,
    ) = ObservationRecord(
        ObservationId(id), caseId, id, attributes,
        EvidenceProvenance(
            source, ArtifactId("observed"), observedAt = now,
            actorId = if (source == EvidenceSourceType.PHYSICAL) ActorId("fixture-inspector") else null,
            toolBuild = "fixture", parserVersion = "1", packVersion = null, method = "offline sample",
        ),
    )

    private fun propose(expected: List<ExpectedRecord>, observed: List<ObservationRecord>) =
        Reconciliation.propose(caseId, expected, observed)

    @Test
    fun `golden sample matches every review row regardless of input order`() {
        val inventory = rows("expected.csv").mapIndexed { index, fields ->
            record(fields.getValue("id"), fields, index + 2L)
        }
        val evidence = rows("observations.csv").map {
            observation(it.getValue("id"), it, EvidenceSourceType.valueOf(it.getValue("source")))
        }
        val proposals = propose(inventory, evidence)
        assertEquals(proposals, propose(inventory.reversed(), evidence.reversed()))
        val expected = rows("review.csv").map {
            Triple(it.getValue("expected_id"), it.getValue("observation_id"), it.getValue("proposed_status"))
        }
        assertEquals(19, proposals.size)
        assertEquals(expected.toSet(), proposals.map {
            Triple(it.expectedId?.value.orEmpty(), it.subjectKey.orEmpty(), it.status.name)
        }.toSet())
        val conflict = proposals.single { it.status == AssetStatus.CONFLICT }
        assertEquals(setOf("model", "serial"), conflict.conflicts)
        assertEquals(listOf(ObservationId("O16")), conflict.evidenceIds)
        assertEquals(setOf("mac", "ip"), proposals.single { it.subjectKey == "O01" }.agreements)
    }

    @Test
    fun `weak evidence and recycled declarations do not establish identity`() {
        for (key in listOf("ip", "hostname", "mac", "serial")) {
            val fields = mapOf(key to "same")
            val item = record("A", fields)
            val evidence = observation("1", fields, EvidenceSourceType.WEAK_ATTRIBUTION)
            assertEquals(AssetStatus.UNRESOLVED, propose(listOf(item), listOf(evidence)).single().status)
        }
        val fields = mapOf("serial" to "S9", "hostname" to "changed")
        val physical = observation("asset", fields, EvidenceSourceType.PHYSICAL)
        val item = record("A", fields + ("hostname" to "old"))
        assertEquals(AssetStatus.CONFIRMED, propose(listOf(item), listOf(physical)).single().status)
        val circular = physical.copy(provenance = physical.provenance.copy(artifactId = item.sourceArtifactId))
        assertEquals(AssetStatus.UNRESOLVED, propose(listOf(item), listOf(circular)).single().status)
        val oui = mapOf("oui" to "02:00:00")
        val unknown = propose(listOf(record("OUI", oui)), listOf(observation("oui", oui)))
        assertEquals(AssetStatus.UNRESOLVED, unknown.first().status)
        assertTrue(unknown.none { it.status == AssetStatus.CONFIRMED || it.status == AssetStatus.PROBABLE })
    }

    @Test
    fun `shared keys preserve every alternative and contradictions survive grouping`() {
        val fields = mapOf("ip" to "192.0.2.1", "mac" to "02:00:00:00:00:01")
        val a = record("A", fields)
        val b = record("B", fields)
        val x = observation("x", fields)
        val y = observation("y", fields)
        for (result in listOf(propose(listOf(a, b), listOf(x)), propose(listOf(a), listOf(x, y)))) {
            assertEquals(2, result.size)
            assertTrue(result.all { it.status == AssetStatus.UNRESOLVED })
        }
        val changed = y.copy(subjectKey = "x", attributes = mapOf("ip" to "192.0.2.9"))
        val conflict = propose(listOf(a), listOf(x, changed)).single()
        assertEquals(AssetStatus.CONFLICT, conflict.status)
        assertEquals(listOf(x.id, y.id), conflict.evidenceIds)
        val excluded = record("C", fields + ("scope_status" to "excluded"))
        assertEquals(AssetStatus.UNRESOLVED, propose(listOf(a, excluded), listOf(x)).first().status)
    }

    @Test
    fun `mixed cases duplicate evidence and oversized imports are rejected`() {
        val item = record("A", mapOf("ip" to "192.0.2.1"))
        val x = observation("x", item.declaredFields)
        assertFailsWith<IllegalArgumentException> { propose(listOf(item), listOf(x.copy(caseId = CaseId("other")))) }
        assertFailsWith<IllegalArgumentException> { propose(listOf(item), listOf(x, x)) }
        val inventory = (1..65).map { item.copy(id = ExpectedRecordId("row-$it")) }
        assertEquals(64, propose(inventory.take(64), emptyList()).size)
        assertFailsWith<IllegalArgumentException> { propose(inventory, emptyList()) }
        assertFailsWith<IllegalArgumentException> {
            propose(listOf(item), (1..257).map { observation("subject-$it", item.declaredFields) })
        }
    }
}
