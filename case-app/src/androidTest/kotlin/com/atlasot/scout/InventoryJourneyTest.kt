package com.atlasot.scout

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.atlasot.domain.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class InventoryJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val id = CaseId(GoldenCustomerAssessment.CASE_ID)
    private val repository = SqlCipherCaseRepository(context)
    private val store = InventoryStore(repository)

    private fun launch() = ActivityScenario.launch<InventoryActivity>(
        Intent(context, InventoryActivity::class.java).putExtra("case", id.value))

    private fun views(root: View): List<View> = buildList {
        add(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) addAll(views(root.getChildAt(i)))
    }

    private fun ActivityScenario<InventoryActivity>.see(expected: String, then: (InventoryActivity, List<View>) -> Unit = { _, _ -> }) {
        var text = ""
        repeat(180) {
            var found = false
            onActivity { activity ->
                val all = views(activity.window.decorView)
                text = all.filterIsInstance<TextView>().joinToString("\n") { it.text.toString() }
                if (expected in text) {
                    found = true
                    then(activity, all)
                }
            }
            if (found) return
            SystemClock.sleep(100)
        }
        fail("Missing $expected. Screen: ${text.take(500)}")
    }

    private fun ActivityScenario<InventoryActivity>.click(label: String) {
        see(label) { _, all -> all.filterIsInstance<Button>().first { it.text.startsWith(label) }.performClick() }
    }

    private fun ActivityScenario<InventoryActivity>.document(code: Int, name: String) {
        val uri = Uri.parse("content://com.atlasot.scout.testcaptures/$name")
        onActivity { it.onActivityResult(code, Activity.RESULT_OK, Intent().setData(uri)) }
    }

    private fun prepare() {
        val app = ProfessionalCaseApplication(repository)
        val at = Instant.now().minusSeconds(15)
        app.createPrepared(GoldenCustomerAssessment.input(at), at)
        val proposal = app.proposeAuthorization(id, true, true, at, at.plusSeconds(3600), "test fixture", at.plusSeconds(1))
        app.authorize(id, proposal, at.plusSeconds(2))
        app.startCollection(id, at.plusSeconds(3))
    }

    @Test fun inventoryJourney() {
        val phase = InstrumentationRegistry.getArguments().getString("inventoryPhase")
        assumeTrue(phase == "compare" || phase == "restore")
        if (phase == "compare") {
            prepare()
            launch().use { screen ->
                screen.see("Choose inventory CSV")
                screen.document(InventoryActivity.BASELINE, "expected.csv")
                screen.click("Preview inventory")
                screen.see("18 expected records")
                assertTrue(store.load(id).expected.isEmpty())
                screen.click("Save expected inventory")
                screen.see("Choose observation CSV")
                val original = store.load(id)
                screen.document(InventoryActivity.CAPTURE, "expected.csv")
                screen.see("Could not continue")
                assertEquals(original.case.version, store.load(id).case.version)
                screen.click("Reload case")
                screen.see("Choose observation CSV")
                screen.document(InventoryActivity.OBSERVATIONS, "observations.csv")
                screen.see("Preview observations") { _, all -> all.filterIsInstance<CheckBox>().single().isChecked = true }
                screen.click("Preview observations")
                screen.see("16 observations")
                screen.click("End collection and compare")
                listOf("Expected records: 18", "Confirmed: 12", "Probable: 2", "Conflict: 1",
                    "Unexpected: 1", "Not observed: 2", "Excluded: 1").forEach { screen.see(it) }
                GoldenCasePilotE2ETest().capture("15-inventory-summary")
                screen.click("IO-02 · Conflict")
                screen.see("serial: RI102")
                screen.see("serial: RI999")
                screen.see("model: R16")
                GoldenCasePilotE2ETest().capture("16-inventory-conflict")
                screen.onActivity { it.onBackPressed() }
                screen.click("PLC-01 · Probable")
                screen.see("independent identity is still needed") { _, all ->
                    assertFalse(all.filterIsInstance<Button>().any { it.text.toString() == "Confirm match" })
                }
                GoldenCasePilotE2ETest().capture("17-inventory-probable")
                screen.onActivity { it.onBackPressed() }
                screen.click("PMP-01 · Confirmed")
                screen.see("Confirm match") { _, all ->
                    all.filterIsInstance<EditText>().single().setText("Reviewed nameplate PM101 against the declaration")
                }
                screen.click("Confirm match")
                screen.see("Reviewed: 1")
            }
        } else {
            launch().use { screen ->
                screen.see("Reviewed: 1")
                screen.click("PMP-01 · Confirmed")
                screen.see("Reviewed nameplate PM101 against the declaration")
            }
        }
        val restored = store.load(id)
        val decision = restored.decisions.single()
        assertEquals(19, restored.proposals.size)
        assertEquals(ActorRole.ASSESSOR, decision.actor.role)
        assertEquals(AssetStatus.CONFIRMED, decision.resultingStatus)
        assertEquals(setOf(ObservationId("O04")), decision.evidenceIds)
        assertEquals(1, restored.proposals.count { it.status == AssetStatus.CONFLICT })
        assertTrue(restored.case.auditTrail.verifies())
        repository.verifyIntegrity()
    }

    @Test fun staleOrUnauthorizedImportCannotChangeTheCase() {
        val app = ProfessionalCaseApplication(repository)
        val at = Instant.now().minusSeconds(15)
        val input = GoldenCustomerAssessment.input(at, "IMPORT-${java.util.UUID.randomUUID()}")
        val awaiting = app.createPrepared(input, at)
        val csv = InventoryCsv.read("id,scope\nA,in_scope".byteInputStream())
        fun save(case: AssessmentCase) = store.baseline(case, csv, csv.suggestedMapping())
        assertTrue(runCatching { save(awaiting) }.isFailure)
        assertTrue(store.load(awaiting.id).expected.isEmpty())

        val proposal = app.proposeAuthorization(awaiting.id, true, true, at, at.plusSeconds(3600),
            "test authority", at.plusSeconds(1))
        app.authorize(awaiting.id, proposal, at.plusSeconds(2))
        val collecting = app.startCollection(awaiting.id, at.plusSeconds(3))
        assertTrue(runCatching { collecting.assertImportAllowed(at.plusSeconds(3600)) }.isFailure)
        save(collecting)
        val baseline = store.load(awaiting.id)
        assertTrue(runCatching { save(collecting) }.exceptionOrNull() is CaseVersionConflictException)
        assertTrue(runCatching { save(baseline.case) }.isFailure)
        val reopened = store.load(awaiting.id)
        assertEquals(baseline.case.auditTrail.head, reopened.case.auditTrail.head)
        assertEquals("A", reopened.expected.single().id.value)
    }

    @Test fun offlineCaptureHasProvenanceAndCannotSelfConfirm() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("inventoryPhase") == "capture")
        prepare()
        launch().use { screen ->
            screen.see("Choose inventory CSV")
            screen.document(InventoryActivity.BASELINE, "expected.csv")
            screen.click("Preview inventory")
            screen.click("Save expected inventory")
            screen.see("Choose PCAP")
            screen.document(InventoryActivity.CAPTURE, "modbus.pcap")
            screen.click("End collection and compare")
            screen.see("Review matches")
        }
        val review = store.load(id)
        assertTrue(review.observations.isNotEmpty())
        assertTrue(review.observations.all { it.provenance.sourceType == EvidenceSourceType.PASSIVE_CAPTURE &&
            it.provenance.artifactId?.value == "94942b3d014810710f50836c95d3faf6df6e6370a6560bae541397c1df50213d" })
        assertTrue(review.proposals.none { it.status == AssetStatus.CONFIRMED })
        assertTrue(review.decisions.isEmpty())
    }
}
