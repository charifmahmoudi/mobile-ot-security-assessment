package com.atlasot.domain

import java.time.Instant

/** Imported metadata is not an approval. A CSV assertion never attests itself. */
object InventoryEvidence {
    fun observations(
        caseId: CaseId, csv: InventoryCsv, at: Instant, assessor: ActorRef, physicalReviewed: Boolean,
    ): List<ObservationRecord> {
        require(assessor.role == ActorRole.ASSESSOR)
        require(csv.headers.containsAll(listOf("id", "source"))) { "Evidence needs id and source" }
        val seen = mutableSetOf<String>()
        return csv.rows.mapIndexed { index, row ->
            val number = index + 2
            val cells = csv.headers.zip(row).associate { (k, v) -> k to v.trim() }
            val id = cells.getValue("id")
            require(id.isNotBlank() && seen.add(id)) { "Row $number: missing or duplicate observation ID" }
            val claimed = cells.getValue("source")
            val type = when (claimed) {
                "PASSIVE_CAPTURE" -> EvidenceSourceType.PASSIVE_CAPTURE
                "PHYSICAL" -> if (physicalReviewed) EvidenceSourceType.PHYSICAL else EvidenceSourceType.WEAK_ATTRIBUTION
                else -> error("Row $number: use PHYSICAL or PASSIVE_CAPTURE")
            }
            val attrs = cells.filter { (k, v) ->
                k in setOf("ip", "mac", "hostname", "vendor", "model", "serial") && v.isNotEmpty()
            }.toMutableMap()
            require(attrs.isNotEmpty()) { "Row $number: missing observation attributes" }
            InventoryCsv.normalize(attrs, number)
            val time = cells["observed_at"]?.takeIf { it.isNotBlank() }?.let {
                requireNotNull(runCatching { Instant.parse(it) }.getOrNull()) { "Row $number: invalid observed_at" }
            }
            require(time == null || !time.isAfter(at)) { "Row $number: future observation time" }
            val basis = if (time == null) "import time; field time unknown" else "source time"
            ObservationRecord(ObservationId(id), caseId, id, attrs,
                EvidenceProvenance(type, ArtifactId(csv.hash.value), observedAt = time ?: at,
                    actorId = if (type == EvidenceSourceType.PHYSICAL) assessor.id else null,
                    toolBuild = "0.1.0-p0", parserVersion = "evidence-csv/1", packVersion = null,
                    method = "$claimed · CSV row $number · $basis"))
        }
    }

    fun passive(caseId: CaseId, analysis: PassiveAnalysis, imported: Instant): List<ObservationRecord> {
        require(analysis.assets.size in 1..256 && analysis.parsedPackets > 0 && analysis.warnings.isEmpty()) {
            "Use a complete supported capture with 1–256 observed endpoints"
        }
        val hash = Sha256(analysis.sha256)
        return analysis.assets.mapIndexed { i, asset ->
            val fields = linkedMapOf("ip" to asset.address, "role" to asset.role)
            asset.vendor?.let { fields["vendor"] = it }
            asset.product?.let { fields["model"] = it }
            val ref = "Endpoint ${i + 1} · ${asset.protocols.joinToString { it.label }} · " +
                "${asset.packetCount} packets · capture window ${analysis.startedAt ?: "unknown"} to ${analysis.endedAt ?: "unknown"}"
            ObservationRecord(ObservationId("endpoint-${i + 1}"), caseId, asset.address, fields,
                EvidenceProvenance(EvidenceSourceType.PASSIVE_CAPTURE, ArtifactId(hash.value),
                    observedAt = analysis.startedAt ?: imported, actorId = null,
                    toolBuild = "0.1.0-p0", parserVersion = "PassivePcapAnalyzer/1", packVersion = null, method = ref))
        }
    }

    fun claims(observation: ObservationRecord): List<IdentityClaim> {
        val p = observation.provenance
        val level = when (p.sourceType) {
            EvidenceSourceType.PHYSICAL -> EvidenceLevel.E1
            EvidenceSourceType.PASSIVE_CAPTURE -> EvidenceLevel.E4
            else -> EvidenceLevel.E5
        }
        return observation.attributes.filterValues { it.isNotBlank() }.map { (field, value) ->
            val confidence = when {
                level == EvidenceLevel.E1 -> 0.90
                level == EvidenceLevel.E4 && field in setOf("mac", "ip") -> 0.70
                else -> 0.30
            }
            IdentityClaim(ClaimId("${observation.id.value}/$field"), observation.caseId,
                observation.subjectKey, field, value, level, confidence, "source-strength", "1", p.observedAt,
                ClaimReviewState.PROPOSED, null, setOf(observation.id))
        }
    }
}

enum class ReviewAction(val label: String, val outcome: ReconciliationOutcome, val status: AssetStatus) {
    CONFIRM("Confirm match", ReconciliationOutcome.MATCH_CONFIRMED, AssetStatus.CONFIRMED),
    REJECT("Reject candidate", ReconciliationOutcome.NOT_SAME_ASSET, AssetStatus.UNRESOLVED),
    DEFER("Leave unresolved", ReconciliationOutcome.NEEDS_MORE_EVIDENCE, AssetStatus.UNRESOLVED),
    PRESERVE("Preserve conflict", ReconciliationOutcome.NEEDS_MORE_EVIDENCE, AssetStatus.CONFLICT),
    MISSING("Mark not observed", ReconciliationOutcome.NEEDS_MORE_EVIDENCE, AssetStatus.NOT_OBSERVED),
    EXTRA("Mark unexpected", ReconciliationOutcome.NOT_SAME_ASSET, AssetStatus.UNEXPECTED);

    companion object {
        fun allowed(proposal: MatchProposal): List<ReviewAction> = when (proposal.status) {
            AssetStatus.CONFIRMED -> listOf(CONFIRM, REJECT, DEFER)
            AssetStatus.PROBABLE -> listOf(REJECT, DEFER)
            AssetStatus.CONFLICT -> listOf(PRESERVE)
            AssetStatus.UNEXPECTED -> listOf(EXTRA, DEFER)
            AssetStatus.NOT_OBSERVED -> listOf(MISSING, DEFER)
            AssetStatus.EXCLUDED -> emptyList()
            else -> if (proposal.subjectKey == null) listOf(DEFER) else listOf(REJECT, DEFER)
        }
    }
}
