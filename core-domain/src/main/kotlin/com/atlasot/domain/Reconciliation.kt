package com.atlasot.domain

/** A review suggestion, never an accepted asset or a professional decision. */
data class MatchProposal(
    val expectedId: ExpectedRecordId?,
    val subjectKey: String?,
    val status: AssetStatus,
    val evidenceIds: List<ObservationId>,
    val agreements: Set<String> = emptySet(),
    val conflicts: Set<String> = emptySet(),
    val reason: String,
)

/** Both sides use normalized field names: serial, mac, ip, vendor, model, hostname. */
object Reconciliation {
    private val keys = listOf("serial", "mac", "ip", "hostname")
    private val material = listOf("serial", "model", "vendor", "mac", "ip")

    fun propose(
        caseId: CaseId,
        expected: List<ExpectedRecord>,
        observations: List<ObservationRecord>,
    ): List<MatchProposal> {
        require(expected.size <= 64 && expected.all { it.caseId == caseId })
        require(observations.all { it.caseId == caseId })
        require(expected.distinctBy { it.id }.size == expected.size)
        require(observations.distinctBy { it.id }.size == observations.size)
        val subjects = observations.sortedBy { it.id.value }.groupBy { it.subjectKey }.toSortedMap()
        require(subjects.size <= 256)
        val candidates = mutableListOf<MatchProposal>()
        val accounted = mutableSetOf<String>()
        val excluded = mutableSetOf<String>()
        for (record in expected.sortedBy { it.id.value }) {
            val fields = record.normalizedFields
            val scope = fields["scope_status"]
            require(scope == "in_scope" || scope == "excluded") { "Explicit scope required" }
            val matches = subjects.filterValues { group ->
                keys.any { key -> group.any { it.matches(key, fields[key]) } }
            }
            if (scope == "excluded") {
                // Do not propose identities for excluded records or hide unrelated evidence.
                excluded += matches.filterValues { group ->
                    group.any { it.matches("ip", fields["ip"]) || it.matches("mac", fields["mac"]) }
                }.keys
                candidates += MatchProposal(record.id, null, AssetStatus.EXCLUDED, emptyList(),
                    reason = "Excluded from this assessment")
            } else if (matches.isEmpty()) {
                val comparable = keys.any { !fields[it].isNullOrBlank() }
                candidates += if (comparable) {
                    MatchProposal(record.id, null, AssetStatus.NOT_OBSERVED, emptyList(),
                        reason = "No matching observation in this sample; absence is not established")
                } else {
                    MatchProposal(record.id, null, AssetStatus.UNRESOLVED, emptyList(),
                        reason = "No comparable identifier was supplied")
                }
            } else {
                for ((subject, group) in matches) {
                    accounted += subject
                    candidates += evaluate(record, subject, group)
                }
            }
        }

        val byRecord = candidates.groupingBy { it.expectedId }.eachCount()
        val bySubject = candidates.groupingBy { it.subjectKey }.eachCount()
        val proposals = candidates.map { candidate ->
            if (candidate.status == AssetStatus.CONFLICT) {
                candidate
            } else if (candidate.subjectKey != null && candidate.subjectKey in excluded) {
                candidate.copy(status = AssetStatus.UNRESOLVED, reason = "Overlaps an excluded record")
            } else if (candidate.subjectKey != null &&
                (byRecord.getValue(candidate.expectedId) > 1 || bySubject.getValue(candidate.subjectKey) > 1)
            ) {
                candidate.copy(status = AssetStatus.UNRESOLVED, reason = "Multiple candidates; review each link")
            } else candidate
        }
        return proposals + subjects.filterKeys { it !in accounted && it !in excluded }.map { (subject, group) ->
            MatchProposal(null, subject, AssetStatus.UNEXPECTED, group.map { it.id },
                reason = "Observation has no candidate in the supplied inventory")
        }
    }

    private fun ObservationRecord.matches(key: String, value: String?): Boolean =
        !value.isNullOrBlank() && value == attributes[key]

    private fun evaluate(
        record: ExpectedRecord,
        subject: String,
        group: List<ObservationRecord>,
    ): MatchProposal {
        val fields = record.normalizedFields
        val agreements = (keys + listOf("vendor", "model")).filterTo(linkedSetOf()) { key ->
            group.any { it.matches(key, fields[key]) }
        }
        val conflicts = material.filterTo(linkedSetOf()) { key ->
            val values = group.mapNotNull { it.attributes[key] } + listOfNotNull(fields[key])
            values.filter { it.isNotBlank() }.distinct().size > 1
        }
        val supported = group.filter {
            val source = it.provenance.artifactId
            source != null && source != record.sourceArtifactId
        }
        val exact = supported.any {
            it.matches("serial", fields["serial"]) && when (it.provenance.sourceType) {
                EvidenceSourceType.PHYSICAL -> it.provenance.actorId != null
                EvidenceSourceType.PROTOCOL_IDENTITY ->
                    it.provenance.byteRanges.isNotEmpty() && it.provenance.parserVersion != null
                else -> false
            }
        }
        val correlated = supported.any {
            it.provenance.sourceType in setOf(EvidenceSourceType.PASSIVE_CAPTURE,
                EvidenceSourceType.PHYSICAL, EvidenceSourceType.PROTOCOL_IDENTITY) &&
                it.matches("mac", fields["mac"]) && it.matches("ip", fields["ip"])
        }
        val (status, reason) = when {
            conflicts.isNotEmpty() -> AssetStatus.CONFLICT to "Material attributes disagree"
            exact -> AssetStatus.CONFIRMED to "Independent identity evidence corroborates the declared serial"
            correlated -> AssetStatus.PROBABLE to "MAC and IP agree; independent identity is still needed"
            else -> AssetStatus.UNRESOLVED to "Weak or insufficiently sourced identifiers"
        }
        return MatchProposal(record.id, subject, status, group.map { it.id }, agreements, conflicts, reason)
    }
}
