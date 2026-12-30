package com.atlasot.scout

import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.atlasot.domain.CaseId
import com.atlasot.domain.CaseState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GoldenCasePilotE2ETest {
    @Test fun createAndAuthorizeFromEmptyApplicationState() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("pilotPhase") == "create")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertTrue(activity.findViewById<View>(MainActivity.PROFESSIONAL_CASE_CARD_ID) == null)
                activity.findViewById<View>(MainActivity.PROFESSIONAL_CASE_ACTION_ID).performClick()
            }
            scenario.onActivity { activity ->
                val text = screenText(activity)
                assertTrue(text.contains("North River Water Utility"))
                assertTrue(text.contains("10.0.2.2/32"))
                assertTrue(text.contains("Independent reviewer"))
                activity.findViewById<EditText>(MainActivity.PROFESSIONAL_CASE_LEGAL_ENTITY_ID).setText("North River Utility Pilot")
                activity.findViewById<EditText>(MainActivity.PROFESSIONAL_CASE_QUESTION_ID)
                    .setText("Does the bounded pilot revision still match the approved maintenance baseline?")
            }
            capture("10a-golden-case-preparation")
            scenario.onActivity { activity ->
                val scope = activity.findViewById<EditText>(MainActivity.PROFESSIONAL_CASE_SCOPE_ID)
                scope.setText("192.0.2.0/24")
                activity.findViewById<View>(MainActivity.CREATE_PROFESSIONAL_CASE_ID).performClick()
                val error = activity.findViewById<TextView>(MainActivity.PROFESSIONAL_CASE_ERROR_ID)
                assertTrue(error.text.contains("exactly one IPv4 address"))
                scope.setText(GoldenCustomerAssessment.TARGET_SCOPE)
                activity.findViewById<View>(MainActivity.CREATE_PROFESSIONAL_CASE_ID).performClick()
            }
            scenario.onActivity { activity ->
                assertTrue(screenText(activity).contains("AWAITING AUTHORIZATION"))
                assertTrue(screenText(activity).contains("North River Utility Pilot"))
                activity.findViewById<CheckBox>(MainActivity.OPERATIONAL_APPROVAL_ID).isChecked = true
                activity.findViewById<View>(MainActivity.RECORD_APPROVALS_ID).performClick()
                assertTrue(screenText(activity).contains("operational and security approvals are required"))
                activity.findViewById<CheckBox>(MainActivity.SECURITY_APPROVAL_ID).isChecked = true
                activity.findViewById<View>(MainActivity.RECORD_APPROVALS_ID).performClick()
            }
            scenario.onActivity { activity ->
                assertTrue(screenText(activity).contains("AUTHORIZED"))
                assertTrue(screenText(activity).contains("AUTHORIZATION_APPROVED"))
            }
            capture("11-golden-case-authorized")
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val restored = SqlCipherCaseRepository(context).load(CaseId(GoldenCustomerAssessment.CASE_ID))
        assertEquals(CaseState.AUTHORIZED, restored?.state)
    }

    @Test fun resumeAuthorizedCaseAfterHostForcedProcessRestart() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("pilotPhase") == "resume")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<View>(MainActivity.PROFESSIONAL_CASE_CARD_ID).performClick()
            }
            scenario.onActivity { activity ->
                val text = screenText(activity)
                assertTrue(text.contains("AUTHORIZED"))
                assertTrue(text.contains("North River Treatment Plant"))
                assertTrue(text.contains("Amina El Idrissi"))
                assertTrue(text.contains("Omar Tazi"))
                activity.findViewById<View>(MainActivity.START_PROFESSIONAL_COLLECTION_ID).performClick()
            }
            scenario.onActivity { activity ->
                assertTrue(screenText(activity).contains("PROTECTED COLLECTION AVAILABLE"))
            }
            capture("12-golden-case-restored")
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = SqlCipherCaseRepository(context)
        assertEquals(CaseState.COLLECTING, repository.load(CaseId(GoldenCustomerAssessment.CASE_ID))?.state)
        repository.verifyIntegrity()
    }

    @Test fun progressAuthorizedCaseThroughReviewFinalizationAndSuccessor() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("pilotPhase") == "finalize")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<View>(MainActivity.PROFESSIONAL_CASE_CARD_ID).performClick()
                assertTrue(screenText(activity).contains("COLLECTING"))
                activity.findViewById<View>(MainActivity.BEGIN_EVIDENCE_REVIEW_ID).performClick()
            }
            scenario.onActivity { activity ->
                assertTrue(screenText(activity).contains("EVIDENCE REVIEW"))
                activity.findViewById<View>(MainActivity.BEGIN_RECONCILIATION_ID).performClick()
            }
            scenario.onActivity { activity ->
                assertTrue(screenText(activity).contains("RECONCILING"))
                activity.findViewById<View>(MainActivity.BEGIN_ASSESSMENT_ID).performClick()
            }
            scenario.onActivity { activity ->
                assertTrue(screenText(activity).contains("ASSESSING"))
                activity.findViewById<View>(MainActivity.REQUEST_REVIEW_ID).performClick()
            }
            scenario.onActivity { activity ->
                assertTrue(screenText(activity).contains("REVIEW PENDING"))
                activity.findViewById<EditText>(MainActivity.REVIEW_REASON_ID)
                    .setText("Independent reviewer accepted the bounded pilot evidence and scope.")
                activity.findViewById<View>(MainActivity.ACCEPT_REVIEW_ID).performClick()
            }
            scenario.onActivity { activity ->
                assertTrue(screenText(activity).contains("READY TO FINALIZE"))
                activity.findViewById<View>(MainActivity.FINALIZE_PROFESSIONAL_CASE_ID).performClick()
            }
            scenario.onActivity { activity ->
                assertTrue(screenText(activity).contains("FINALIZED"))
                assertTrue(screenText(activity).contains("Finalized snapshot"))
            }
            capture("13-golden-case-finalized")
            scenario.onActivity { activity ->
                activity.findViewById<View>(MainActivity.CREATE_SUCCESSOR_CASE_ID).performClick()
            }
            scenario.onActivity { activity ->
                val text = screenText(activity)
                assertTrue(text.contains("REVISION DRAFT"))
                assertTrue(text.contains("revision 2", ignoreCase = true))
                activity.findViewById<View>(MainActivity.PREPARE_PROFESSIONAL_CASE_ID).performClick()
            }
            scenario.onActivity { activity ->
                assertTrue(screenText(activity).contains("AWAITING AUTHORIZATION"))
            }
            capture("14-golden-case-successor")
            scenario.onActivity { activity ->
                activity.renderHome()
                activity.findViewById<View>(MainActivity.PROFESSIONAL_CASE_CARD_ID).performClick()
            }
            scenario.onActivity { activity ->
                val text = screenText(activity)
                val title = activity.findViewById<TextView>(MainActivity.SCREEN_TITLE_ID)
                assertEquals(GoldenCustomerAssessment.CASE_NUMBER, title.text.toString())
                assertTrue("Expected revision 2: $text", text.lineSequence().any {
                    it.equals("Professional case · revision 2", ignoreCase = true)
                })
                assertTrue("Expected fresh authorization: $text", text.contains("AWAITING AUTHORIZATION"))
            }
            scenario.onActivity { activity ->
                activity.renderHome()
                activity.findViewById<View>(MainActivity.SITE_CARD_ID).performClick()
            }
            scenario.onActivity { activity ->
                activity.findViewById<View>(MainActivity.REPORT_NAV_ID).performClick()
            }
            scenario.onActivity { activity ->
                val text = screenText(activity)
                assertTrue(text.contains("Signed authorization record"))
                assertTrue(text.contains("Independent reviewer"))
                assertTrue(text.contains("AUTH-ATLAS-PILOT-001-R1"))
                assertTrue(text.contains("Accepted by Omar Tazi"))
                assertTrue(text.contains("Resolve readiness blockers"))
                assertTrue(!activity.findViewById<View>(MainActivity.REPORT_ACTION_ID).isEnabled)
                activity.findViewById<View>(MainActivity.REPORT_BLOCKERS_ACTION_ID).performClick()
            }
            scenario.onActivity { activity ->
                val text = screenText(activity)
                assertTrue("Expected asset inventory: $text", text.contains("Asset inventory", ignoreCase = true))
                val filter = activity.findViewById<Spinner>(MainActivity.INVENTORY_FILTER_ID)
                assertEquals("Needs review", filter.selectedItem)
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = SqlCipherCaseRepository(context)
        val original = requireNotNull(repository.load(CaseId(GoldenCustomerAssessment.CASE_ID)))
        val successor = requireNotNull(repository.load(CaseId("${GoldenCustomerAssessment.CASE_NUMBER}-R2")))
        assertEquals(CaseState.SUPERSEDED, original.state)
        assertEquals(1, original.revision)
        assertEquals(CaseState.AWAITING_AUTHORIZATION, successor.state)
        assertEquals(2, successor.revision)
        assertEquals(original.caseNumber, successor.caseNumber)
        assertEquals(requireNotNull(original.finalizedSnapshot).id, successor.supersedesSnapshotId)
        assertNull(successor.authorization)
        repository.verifyIntegrity()
    }

    private fun screenText(activity: MainActivity): String =
        descendants(activity.window.decorView).filterIsInstance<TextView>().joinToString("\n") { it.text.toString() }

    private fun descendants(root: View): List<View> = buildList {
        add(root)
        if (root is ViewGroup) for (index in 0 until root.childCount) addAll(descendants(root.getChildAt(index)))
    }

    private fun capture(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        SystemClock.sleep(800)
        val resolver = instrumentation.targetContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name-api${Build.VERSION.SDK_INT}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/AtlasOT")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val output = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        resolver.openOutputStream(output).use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, checkNotNull(stream)))
        }
        bitmap.recycle()
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(output, values, null, null)
    }
}
