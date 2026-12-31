package com.atlasot.scout

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.*
import com.atlasot.domain.*
import java.time.Instant
import java.util.concurrent.Executors

/** Private to the Case App. No site inventory, customer files or pending decisions go in saved state. */
class InventoryActivity : Activity() {
    private val id by lazy { CaseId(requireNotNull(intent.getStringExtra("case"))) }
    private val repository by lazy { SqlCipherCaseRepository(this) }
    private val store by lazy { InventoryStore(repository) }
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var panel: LinearLayout
    private var previous: (() -> Unit)? = null
    private var generation = 0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setResult(RESULT_OK, Intent().putExtra("case", id.value))
        summary()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("API 29 navigation")
    override fun onBackPressed() = previous?.invoke() ?: finish()

    private fun page(title: String, back: (() -> Unit)? = null) {
        generation++
        previous = back
        val pad = (20 * resources.displayMetrics.density).toInt()
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(Color.rgb(245, 248, 252))
            addView(panel)
        })
        label(if (back == null) "‹  PROFESSIONAL CASE" else "‹  BACK", true).apply {
            setTextColor(Color.rgb(25, 88, 175))
            setOnClickListener { back?.invoke() ?: finish() }
        }
        label(title, true).textSize = 24f
    }

    private fun label(value: String, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = 15f
        setTextColor(Color.rgb(26, 48, 74))
        if (bold) setTypeface(typeface, Typeface.BOLD)
        val pad = (8 * resources.displayMetrics.density).toInt()
        setPadding(0, pad, 0, pad)
        panel.addView(this)
    }

    private fun action(title: String, block: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        setOnClickListener { block() }
        panel.addView(this)
    }

    private fun <T> runTask(title: String, task: () -> T, show: (T) -> Unit) {
        page(title)
        val version = generation
        worker.execute {
            val result = runCatching(task)
            runOnUiThread {
                if (isFinishing || isDestroyed || version != generation) return@runOnUiThread
                result.onSuccess(show).onFailure {
                    page("Could not continue", ::summary)
                    label(if (it is IllegalArgumentException || it is IllegalStateException && it !is CaseIntegrityException)
                        it.message.orEmpty() else "Check the file, its encoding and the case history.")
                    action("Reload case", ::summary)
                }
            }
        }
    }

    private fun summary() = runTask("Opening inventory", { store.load(id) }, ::showReview)

    private fun pick(code: Int) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }, code)
    }

    @Deprecated("Retained for API 29")
    public override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode == RESULT_OK && uri.scheme == "content") openDocument(requestCode, uri)
    }

    private fun openDocument(code: Int, uri: Uri) {
        if (code == CAPTURE) {
            runTask("Checking capture", {
                val current = store.load(id).case
                current.assertImportAllowed(Instant.now())
                val analysis = requireNotNull(contentResolver.openInputStream(uri)).use { PassivePcapAnalyzer.analyze(it) }
                current to InventoryEvidence.passive(id, analysis, Instant.now())
            }) { (case, rows) -> evidencePreview(case, rows, null) }
        } else if (code == BASELINE || code == OBSERVATIONS) {
            runTask("Reading CSV", {
                val current = store.load(id).case
                current.assertImportAllowed(Instant.now())
                current to requireNotNull(contentResolver.openInputStream(uri)).use { InventoryCsv.read(it) }
            }) { (case, csv) ->
                if (code == BASELINE) mapColumns(case, csv, csv.suggestedMapping())
                else observationSheet(case, csv)
            }
        }
    }

    private fun mapColumns(case: AssessmentCase, csv: InventoryCsv, initial: Map<String, String>) {
        page("Map inventory columns", ::summary)
        label("Map scope_status and at least one name or identifier. Unmapped cells stay in the original file.")
        val options = listOf("Do not map") + InventoryCsv.fields
        val controls = csv.headers.associateWith { header ->
            label(header, true)
            Spinner(this).apply {
                adapter = ArrayAdapter(this@InventoryActivity, android.R.layout.simple_spinner_dropdown_item, options)
                setSelection(options.indexOf(initial[header].orEmpty()).coerceAtLeast(0))
                panel.addView(this)
            }
        }
        val error = label("")
        action("Preview inventory") {
            val mapping = controls.filterValues { it.selectedItemPosition > 0 }
                .mapValues { it.value.selectedItem.toString() }
            runCatching { csv.expected(id, mapping) }.onFailure { error.text = it.message }
                .onSuccess { records ->
                    page("${records.size} expected records", { mapColumns(case, csv, mapping) })
                    label("${records.count { it.normalizedFields["scope_status"] == "excluded" }} excluded · source ${csv.hash.value.take(12)}")
                    label("Check these declarations. Saving locks this source and mapping for the revision.")
                    action("Save expected inventory") {
                        runTask("Saving inventory", { store.baseline(case, csv, mapping) }) { summary() }
                    }
                    records.forEach {
                        label("Row ${it.sourceRow} · ${it.id.value}", true)
                        label(describe(it.normalizedFields))
                    }
                }
        }
    }

    private fun observationSheet(case: AssessmentCase, csv: InventoryCsv) {
        page("Review source rows", ::summary)
        label("Source ${csv.hash.value.take(12)} · ${csv.rows.size} rows. A label alone cannot establish physical identity.")
        val attested = CheckBox(this).apply {
            setText(R.string.inventory_physical_attestation)
            setTextColor(Color.rgb(26, 48, 74))
            panel.addView(this)
        }
        action("Preview observations") {
            val reviewed = attested.isChecked
            runTask("Validating observations", {
                val actor = requireNotNull(repository.loadParticipants(id)).assessor
                InventoryEvidence.observations(id, csv, Instant.now(), actor, reviewed)
            }) { evidencePreview(case, it, csv) }
        }
        csv.rows.forEachIndexed { i, row ->
            label("Row ${i + 2}", true)
            label(describe(csv.headers.zip(row).toMap()))
        }
    }

    private fun evidencePreview(case: AssessmentCase, rows: List<ObservationRecord>, csv: InventoryCsv?) {
        page("${rows.size} observations", { if (csv != null) observationSheet(case, csv) else summary() })
        label("Accepting this source ends collection and starts review. No proposed match is automatically accepted.")
        label("SHA-256 · ${rows.first().provenance.artifactId?.value}")
        action("End collection and compare") {
            runTask("Comparing evidence", { store.evidence(case, rows, csv) }) { summary() }
        }
        rows.forEach {
            label("${it.id.value} · ${it.provenance.sourceType}", true)
            label(describe(it.attributes))
        }
    }

    private fun showReview(review: InventoryReview) {
        val case = review.case
        page(if (review.proposals.isEmpty()) "Expected inventory" else "Review matches")
        label("${case.caseNumber} · Revision ${case.revision} · ${case.state}")
        if (review.proposals.isEmpty()) {
            if (case.state == CaseState.COLLECTING) {
                if (review.expected.isEmpty()) {
                    label("Choose a UTF-8 CSV with up to 64 assets. Preview and map columns before saving.")
                    action("Choose inventory CSV") { pick(BASELINE) }
                } else {
                    label("${review.expected.size} expected · no observations imported yet", true)
                    label("Compare one offline evidence source. No devices will be contacted.")
                    action("Choose observation CSV") { pick(OBSERVATIONS) }
                    action("Choose PCAP or PCAPNG") { pick(CAPTURE) }
                }
            }
            review.expected.forEach { label("${it.id.value} · ${describe(it.normalizedFields)}") }
            return
        }
        label("Expected records: ${review.expected.size} · Reviewed: ${review.decisions.distinctBy {
            it.expectedRecordId to it.observedSubjectId
        }.size}", true)
        label("Suggestions only. Not observed does not mean absent.")
        val totals = review.proposals.groupingBy { it.status }.eachCount()
        label(totals.entries.sortedBy { it.key.name }.joinToString("\n") { "${title(it.key)}: ${it.value}" }, true)
        val rows = review.proposals.sortedBy { when (it.status) {
            AssetStatus.CONFLICT -> 0
            AssetStatus.PROBABLE -> 1
            AssetStatus.UNEXPECTED -> 2
            else -> 3
        } }
        showRows(review, rows, 0)
    }

    private fun showRows(review: InventoryReview, rows: List<MatchProposal>, offset: Int) {
        val batch = rows.drop(offset).take(25)
        batch.forEach { row ->
            val outcome = review.decision(row)?.let { " · Reviewed: ${title(it.resultingStatus)}" }.orEmpty()
            action("${row.expectedId?.value ?: row.subjectKey} · ${title(row.status)}$outcome") { details(review, row) }
        }
        if (offset + batch.size < rows.size) {
            lateinit var more: Button
            more = action("Show more") {
                panel.removeView(more)
                showRows(review, rows, offset + batch.size)
            }
        }
    }

    private fun title(status: AssetStatus) = status.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
    private fun describe(fields: Map<String, String>) = fields.filterValues { it.isNotBlank() }
        .entries.joinToString(" · ") { "${it.key}: ${it.value}" }

    private fun details(review: InventoryReview, row: MatchProposal) {
        page("${row.expectedId?.value ?: row.subjectKey} · ${title(row.status)}", ::summary)
        label(row.reason, true)
        if (row.conflicts.isNotEmpty()) label("Disagreement: ${row.conflicts.joinToString()}")
        if (row.agreements.isNotEmpty()) label("Agreement: ${row.agreements.joinToString()}")
        val expected = review.expected.firstOrNull { it.id == row.expectedId }
        if (expected != null) {
            label("Declared · row ${expected.sourceRow}", true)
            label(describe(expected.declaredFields))
        }
        val evidence = review.observations.filter { it.id in row.evidenceIds }
        evidence.forEach {
            label("Observed · ${it.id.value}", true)
            label(describe(it.attributes))
            label("${it.provenance.method} · ${it.provenance.observedAt}")
        }
        review.decisions.filter { it.expectedRecordId == row.expectedId && it.observedSubjectId == row.subjectKey }
            .forEach {
                label("${it.actor.displayName} · ${it.actor.role} · ${it.at}", true)
                label("${it.outcome} · ${it.resultingStatus}: ${it.rationale}")
            }
        if (review.case.state == CaseState.RECONCILING && ReviewAction.allowed(row).isNotEmpty()) {
            val reason = EditText(this).apply {
                hint = "Why did you make this decision?"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                isSaveEnabled = false
                panel.addView(this)
            }
            ReviewAction.allowed(row).forEach { choice ->
                action(choice.label) {
                    val note = reason.text.toString().trim()
                    if (note.isEmpty() || note.length > 1000) {
                        reason.error = "Enter a rationale (1–1000 characters)"
                    } else {
                        runTask("Saving decision", { store.decide(review.case, row, choice, note) }) { summary() }
                    }
                }
            }
        }
        label("Source history", true)
        expected?.let { label("Inventory SHA-256: ${it.sourceArtifactId.value}\nRow: ${it.sourceRowHash.value}") }
        evidence.forEach {
            label("Evidence SHA-256: ${it.provenance.artifactId?.value}\n${it.provenance.parserVersion}")
            InventoryEvidence.claims(it).forEach { claim ->
                label("${claim.attribute}: ${claim.value} · ${claim.sourceLevel} · ${claim.confidence} · ${claim.reviewState}")
            }
        }
    }

    companion object {
        const val BASELINE = 401
        const val OBSERVATIONS = 402
        const val CAPTURE = 403
    }
}
