package com.atlasot.scout

import com.atlasot.domain.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

internal data class InventoryReview(
    val case: AssessmentCase,
    val expected: List<ExpectedRecord>,
    val observations: List<ObservationRecord>,
    val proposals: List<MatchProposal>,
    val decisions: List<ReconciliationDecision>,
) {
    fun decision(row: MatchProposal) = decisions.lastOrNull {
        it.expectedRecordId == row.expectedId && it.observedSubjectId == row.subjectKey
    }
}

/** Append-only payloads. Each write and replay binds the payload to a verified case audit event. */
internal class InventoryStore(private val repository: SqlCipherCaseRepository) {
    fun load(id: CaseId): InventoryReview {
        val case = requireNotNull(repository.load(id))
        require(case.dataPolicy.deleteAfter?.isAfter(Instant.now()) != false) { "Retention window ended" }
        var expected = emptyList<ExpectedRecord>()
        var observations = emptyList<ObservationRecord>()
        val decisions = mutableListOf<ReconciliationDecision>()
        for ((event, payload) in repository.inventoryEvents(case)) {
            val json = JSONObject(payload)
            require(json.getInt("version") == 1)
            when (event.type) {
                AuditEventType.BASELINE_IMPORTED -> {
                    val csv = InventoryCsv.read(json.getString("original").byteInputStream())
                    require(csv.hash.value == json.getString("hash"))
                    expected = csv.expected(id, json.getJSONObject("mapping").asMap())
                }
                AuditEventType.OBSERVATIONS_IMPORTED -> {
                    val hash = Sha256(json.getString("hash"))
                    val items = json.getJSONArray("observations")
                    observations = (0 until items.length()).map { i ->
                        val item = items.getJSONObject(i)
                        val type = EvidenceSourceType.valueOf(item.getString("type"))
                        ObservationRecord(ObservationId(item.getString("id")), id, item.getString("subject"),
                            item.getJSONObject("fields").asMap(),
                            EvidenceProvenance(type, ArtifactId(hash.value),
                                observedAt = Instant.parse(item.getString("time")),
                                actorId = if (type == EvidenceSourceType.PHYSICAL) event.actor.id else null,
                                toolBuild = item.getString("tool"), parserVersion = item.getString("parser"),
                                packVersion = null, method = item.getString("method")))
                    }
                }
                AuditEventType.RECONCILIATION_RECORDED -> {
                    val evidence = json.getJSONArray("evidence")
                    val action = ReviewAction.valueOf(json.getString("action"))
                    decisions += ReconciliationDecision(ReconciliationId("review-${event.sequence}"), id,
                        json.optString("expected").takeIf { it.isNotEmpty() }?.let(::ExpectedRecordId),
                        json.optString("subject").takeIf { it.isNotEmpty() }, action.outcome, action.status,
                        event.actor, event.at, json.getString("reason"),
                        (0 until evidence.length()).map { ObservationId(evidence.getString(it)) }.toSet())
                }
                else -> error("Unexpected inventory event")
            }
        }
        val proposals = if (observations.isEmpty()) emptyList() else Reconciliation.propose(id, expected, observations)
        return InventoryReview(case, expected, observations, proposals, decisions)
    }

    fun baseline(current: AssessmentCase, csv: InventoryCsv, mapping: Map<String, String>) {
        csv.expected(current.id, mapping)
        val data = JSONObject().put("original", csv.original).put("mapping", JSONObject(mapping))
            .put("hash", csv.hash.value)
        append(current, AuditEventType.BASELINE_IMPORTED, data)
    }

    fun evidence(current: AssessmentCase, observations: List<ObservationRecord>, source: InventoryCsv? = null) {
        val review = load(current.id)
        require(review.expected.isNotEmpty() && review.observations.isEmpty() && observations.isNotEmpty())
        val hash = requireNotNull(observations.first().provenance.artifactId).value
        require(source == null || source.hash.value == hash)
        require(review.expected.first().sourceArtifactId.value != hash) { "Evidence must be independent of the baseline" }
        Reconciliation.propose(current.id, review.expected, observations)
        val items = JSONArray()
        for (row in observations) {
            val p = row.provenance
            require(p.artifactId?.value == hash)
            items.put(JSONObject().put("id", row.id.value).put("subject", row.subjectKey)
                .put("type", p.sourceType.name).put("time", p.observedAt.toString())
                .put("method", p.method).put("parser", p.parserVersion).put("tool", p.toolBuild)
                .put("fields", JSONObject(row.attributes)))
        }
        val data = JSONObject().put("hash", hash).put("observations", items)
        if (source != null) data.put("original", source.original)
        append(current, AuditEventType.OBSERVATIONS_IMPORTED, data)
    }

    fun decide(current: AssessmentCase, row: MatchProposal, action: ReviewAction, reason: String) {
        val live = load(current.id)
        require(row in live.proposals && action in ReviewAction.allowed(row)) { "Invalid decision for this evidence" }
        require(reason.isNotBlank() && reason.length <= 1000) { "Enter a rationale (1–1000 characters)" }
        val data = JSONObject().put("action", action.name).put("reason", reason.trim())
            .put("evidence", JSONArray(row.evidenceIds.map { it.value }))
        row.expectedId?.let { data.put("expected", it.value) }
        row.subjectKey?.let { data.put("subject", it) }
        append(current, AuditEventType.RECONCILIATION_RECORDED, data)
    }

    private fun append(case: AssessmentCase, type: AuditEventType, data: JSONObject) {
        val actor = requireNotNull(repository.loadParticipants(case.id)).assessor
        val now = Instant.now()
        val payload = data.put("version", 1).toString()
        require(payload.toByteArray().size <= 900 * 1024) { "Import is too large to checkpoint" }
        val updated = case.recordInventoryEvent(actor, now, type, payload)
        val next = if (type == AuditEventType.OBSERVATIONS_IMPORTED) {
            updated.beginEvidenceReview(actor, now).beginReconciliation(actor, now)
        } else updated
        repository.appendInventory(case, next, payload)
    }

    private fun JSONObject.asMap() = keys().asSequence().associateWith { getString(it) }
}
