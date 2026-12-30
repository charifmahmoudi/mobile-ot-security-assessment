package com.atlasot.scout

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.atlasot.domain.AssessmentCase
import com.atlasot.domain.CaseId
import com.atlasot.domain.CaseIntegrityException
import com.atlasot.domain.CaseReviewDecision
import com.atlasot.domain.CaseReviewOutcome
import com.atlasot.domain.CaseState
import com.atlasot.domain.EvidenceMethod
import com.atlasot.domain.Sha256
import com.atlasot.domain.SnapshotId
import com.atlasot.domain.SnapshotMaterial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ProfessionalCaseApplicationTest {
    private fun application() = ProfessionalCaseApplication(
        SqlCipherCaseRepository(ApplicationProvider.getApplicationContext())
    )

    @Test fun missingApprovalFailsClosedInTheDomainAuthorizationPath() {
        val app = application()
        val now = Instant.now()
        val case = app.createPrepared(GoldenCustomerAssessment.input(now, uniqueId("MISSING")), now)
        val proposal = app.proposeAuthorization(
            case.id,
            operationalApproved = true,
            securityApproved = false,
            validFrom = now.minusSeconds(1),
            validUntil = now.plusSeconds(3600),
            artifactText = "one-sided approval must not authorize",
            at = now.plusMillis(10),
        )

        val failure = runCatching { app.authorize(case.id, proposal, now.plusMillis(20)) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals(CaseState.AWAITING_AUTHORIZATION, app.load(case.id)?.state)
    }

    @Test fun expiredAuthorityCannotStartProtectedCollection() {
        val app = application()
        val now = Instant.now()
        val case = app.createPrepared(GoldenCustomerAssessment.input(now, uniqueId("EXPIRED")), now)
        val proposal = app.proposeAuthorization(
            case.id,
            operationalApproved = true,
            securityApproved = true,
            validFrom = now,
            validUntil = now.plusSeconds(30),
            artifactText = "short deterministic authorization",
            at = now.plusMillis(10),
        )
        app.authorize(case.id, proposal, now.plusMillis(20))

        val failure = runCatching { app.startCollection(case.id, now.plusSeconds(31)) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals(CaseState.AUTHORIZED, app.load(case.id)?.state)
    }

    @Test fun unsafeActiveScopesAreRejectedBeforeSaving() {
        val app = application()
        val now = Instant.now()
        val input = GoldenCustomerAssessment.input(now, uniqueId("SCOPE"))
        for (invalid in listOf(
            input.copy(scopeCidrs = setOf("192.0.2.0/24")),
            input.copy(scopeCidrs = setOf("192.0.2.1/32", "192.0.2.2/32")),
            input.copy(excludedAddresses = setOf(GoldenCustomerAssessment.TARGET)),
        )) {
            val failure = runCatching { app.createPrepared(invalid, now) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertNull(app.load(CaseId(input.caseId)))
        }
    }

    @Test fun offlineOnlyPreparationDoesNotRequireAnActiveAddress() {
        val now = Instant.now()
        val input = GoldenCustomerAssessment.input(now, uniqueId("OFFLINE")).copy(
            methods = setOf(EvidenceMethod.H3_OFFLINE_IMPORT),
            scopeCidrs = emptySet(),
        )
        val prepared = application().createPrepared(input, now)
        assertEquals(CaseState.AWAITING_AUTHORIZATION, prepared.state)
        assertTrue(prepared.scope.allowedOperations.isEmpty())
    }

    @Test fun matchingScopeAndPolicyDoNotTransferApprovalBetweenCases() {
        val app = application()
        val now = Instant.now()
        val first = app.createPrepared(GoldenCustomerAssessment.input(now, uniqueId("FIRST")), now)
        val second = app.createPrepared(GoldenCustomerAssessment.input(now, uniqueId("SECOND")), now)
        val proposal = app.proposeAuthorization(
            first.id, true, true, now.minusSeconds(1), now.plusSeconds(3600),
            "approval for first case only", now.plusMillis(10),
        )
        assertEquals(second.scopeHash, proposal.scopeHash)
        assertEquals(second.dataPolicyHash, proposal.dataPolicyHash)
        val failure = runCatching { app.authorize(second.id, proposal, now.plusMillis(20)) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals(CaseState.AWAITING_AUTHORIZATION, app.load(second.id)?.state)
        assertNull(app.load(second.id)?.authorization)
    }

    @Test fun staleScopeFingerprintCannotAuthorizeTheSameCase() {
        val app = application()
        val now = Instant.now()
        val original = app.createPrepared(GoldenCustomerAssessment.input(now, uniqueId("ORIGINAL")), now)
        val stale = app.proposeAuthorization(
            original.id,
            operationalApproved = true,
            securityApproved = true,
            validFrom = now.minusSeconds(1),
            validUntil = now.plusSeconds(3600),
            artifactText = "authorization bound to original scope",
            at = now.plusMillis(10),
        )
        val outdated = stale.copy(scopeHash = Sha256.digest("previous scope"))
        val failure = runCatching { app.authorize(original.id, outdated, now.plusSeconds(2)) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals(CaseState.AWAITING_AUTHORIZATION, app.load(original.id)?.state)
    }

    @Test fun finalizedAndSupersededCasesStayClosedAfterEncryptedRestore() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repository = SqlCipherCaseRepository(context)
        val app = ProfessionalCaseApplication(repository)
        val now = Instant.now()
        val awaiting = app.createPrepared(GoldenCustomerAssessment.input(now, uniqueId("FINAL")), now)
        val proposal = app.proposeAuthorization(
            awaiting.id, true, true, now.minusSeconds(1), now.plusSeconds(3600),
            "finalized integration authorization", now.plusMillis(10),
        )
        val authorized = app.authorize(awaiting.id, proposal, now.plusMillis(20))
        val participants = requireNotNull(app.participants(awaiting.id))
        val collecting = app.startCollection(authorized.id, now.plusMillis(30))
        val final = collecting
            .beginEvidenceReview(participants.assessor, now.plusMillis(40))
            .beginReconciliation(participants.assessor, now.plusMillis(50))
            .beginAssessment(participants.assessor, now.plusMillis(60))
            .requestReview(participants.assessor, now.plusMillis(70))
            .recordReview(CaseReviewDecision(
                participants.independentReviewer,
                CaseReviewOutcome.ACCEPTED,
                "Pilot integration QA accepted",
                now.plusMillis(80),
            ))
            .finalizeCase(
                participants.independentReviewer,
                now.plusMillis(90),
                SnapshotId("SNAP-${awaiting.id.value}"),
                SnapshotMaterial(
                    mapOf("golden-outcomes" to Sha256.digest("golden outcomes v1")),
                    "pilot-instrumentation",
                    mapOf("P0-WATER" to Sha256.digest("P0-WATER fixture v1")),
                ),
            )
        repository.save(final, expectedVersion = collecting.version)

        assertTrue(runCatching { app.startCollection(final.id, now.plusMillis(100)) }.isFailure)
        assertEquals(CaseState.FINALIZED, app.load(final.id)?.state)

        val supersession = final.supersedeWith(CaseId(uniqueId("SUCCESSOR")), participants.assessor, now.plusMillis(110))
        repository.saveSupersession(supersession, final.version, participants)
        assertTrue(runCatching { app.startCollection(supersession.superseded.id, now.plusMillis(120)) }.isFailure)
        assertEquals(CaseState.SUPERSEDED, app.load(supersession.superseded.id)?.state)
    }

    private fun finalizedCase(app: ProfessionalCaseApplication, now: Instant): AssessmentCase {
        val awaiting = app.createPrepared(GoldenCustomerAssessment.input(now, uniqueId("FLOW")), now)
        val proposal = app.proposeAuthorization(
            awaiting.id, true, true, now.minusSeconds(1), now.plusSeconds(3600),
            "workflow authorization", now.plusMillis(10),
        )
        app.authorize(awaiting.id, proposal, now.plusMillis(20))
        app.startCollection(awaiting.id, now.plusMillis(30))
        app.beginEvidenceReview(awaiting.id, now.plusMillis(40))
        app.beginReconciliation(awaiting.id, now.plusMillis(50))
        app.beginAssessment(awaiting.id, now.plusMillis(60))
        app.requestReview(awaiting.id, now.plusMillis(70))
        app.recordReview(awaiting.id, accepted = true, reason = "independent review accepted", at = now.plusMillis(80))
        return app.finalizeCase(awaiting.id, now.plusMillis(90))
    }

    @Test fun successorCollisionLeavesOriginalFinalizedAfterReopen() {
        val app = application()
        val now = Instant.now()
        val original = finalizedCase(app, now)
        val occupied = app.createPrepared(
            GoldenCustomerAssessment.input(now, "${original.caseNumber}-R2").copy(caseNumber = uniqueId("OTHER")),
            now,
        )

        val failure = runCatching { app.createSuccessorRevision(original.id, now.plusMillis(100)) }.exceptionOrNull()
        assertTrue(failure is CaseIntegrityException)
        val reopened = application()
        val restored = requireNotNull(reopened.load(original.id))
        assertEquals(CaseState.FINALIZED, restored.state)
        assertEquals(original.version, restored.version)
        assertEquals(original.finalizedSnapshot?.id, restored.finalizedSnapshot?.id)
        assertEquals(occupied.caseNumber, reopened.load(occupied.id)?.caseNumber)
    }

    @Test fun applicationBoundaryCanDriveReviewFinalizationAndSuccessorPreparation() {
        val app = application()
        val now = Instant.now()
        val finalized = finalizedCase(app, now)
        assertEquals(CaseState.FINALIZED, finalized.state)
        assertEquals(CaseState.FINALIZED, app.load(finalized.id)?.state)

        val supersession = app.createSuccessorRevision(finalized.id, now.plusMillis(100))
        assertEquals(CaseState.SUPERSEDED, app.load(finalized.id)?.state)
        assertEquals(CaseState.DRAFT, supersession.successor.state)
        assertEquals(2, supersession.successor.revision)

        val awaitingSuccessor = app.prepareAndRequestAuthorization(supersession.successor.id, now.plusMillis(110))
        assertEquals(CaseState.AWAITING_AUTHORIZATION, awaitingSuccessor.state)
        assertEquals(CaseState.AWAITING_AUTHORIZATION, app.load(supersession.successor.id)?.state)
    }

    private fun uniqueId(prefix: String) = "GOLDEN-$prefix-${UUID.randomUUID()}"
}
