package com.decisionassistant.decision;

import com.decisionassistant.decision.DecisionTypes.EditMode;
import com.decisionassistant.decision.DecisionTypes.ExpectationStatus;
import com.decisionassistant.decision.DecisionTypes.ResolutionKind;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Resolution·OutcomeCheckIn 기록 값의 기본값과 변경 메서드. */
class ResolutionTest {
    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant T1 = Instant.parse("2026-11-02T00:00:00Z");
    private final UUID decisionId = UUID.randomUUID();
    private final UUID optionId = UUID.randomUUID();

    @Test
    void newResolutionHasNoReasonsAndUnrecordedPurchase() {
        var resolution = new Resolution(decisionId, ResolutionKind.CHOSEN, optionId, "가성비", T0);

        assertThat(resolution.id()).isNotNull();
        assertThat(resolution.decisionId()).isEqualTo(decisionId);
        assertThat(resolution.kind()).isEqualTo(ResolutionKind.CHOSEN);
        assertThat(resolution.selectedOptionId()).isEqualTo(optionId);
        assertThat(resolution.rationale()).isEqualTo("가성비");
        assertThat(resolution.createdAt()).isEqualTo(T0);
        assertThat(resolution.reasonIds()).isEmpty();
        assertThat(resolution.primaryReasonId()).isNull();
        // 구매 미기록은 미구매로 간주하지 않는다(decision-comparison.md 구매 상태 표).
        assertThat(resolution.purchaseStatus()).isEqualTo(Resolution.PurchaseStatus.UNRECORDED);
        assertThat(resolution.purchaseRecordedAt()).isNull();
        assertThat(resolution.editMode()).isNull();
        assertThat(resolution.previousResolutionId()).isNull();
        assertThat(resolution.supersededAt()).isNull();
        assertThat(resolution.comparisonSnapshot()).isNull();
        assertThat(resolution.id()).isNotEqualTo(new Resolution(decisionId, ResolutionKind.CHOSEN, optionId, null, T0).id());
    }

    @Test
    void snapshotConstructorKeepsTheCapturedComparison() {
        var snapshot = new Comparison.Snapshot("comparison-v2", T0, null, List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), null, "당시 제목");

        var resolution = new Resolution(decisionId, ResolutionKind.DEFERRED, null, null, T0, snapshot);

        assertThat(resolution.comparisonSnapshot()).isSameAs(snapshot);
        assertThat(resolution.kind()).isEqualTo(ResolutionKind.DEFERRED);
        assertThat(resolution.selectedOptionId()).isNull();
    }

    @Test
    void reasonsPurchaseRevisionAndSupersedeChangeOnlyTheirFields() {
        var resolution = new Resolution(decisionId, ResolutionKind.CHOSEN, optionId, "가성비", T0);
        var previous = UUID.randomUUID();

        resolution.reasons(List.of("budget", "features"), "features");
        resolution.purchase(Resolution.PurchaseStatus.PLANNED, T1);
        resolution.revision(EditMode.CORRECTION, previous);
        resolution.supersede(T1);

        assertThat(resolution.reasonIds()).containsExactly("budget", "features");
        assertThat(resolution.primaryReasonId()).isEqualTo("features");
        assertThat(resolution.purchaseStatus()).isEqualTo(Resolution.PurchaseStatus.PLANNED);
        assertThat(resolution.purchaseRecordedAt()).isEqualTo(T1);
        assertThat(resolution.editMode()).isEqualTo(EditMode.CORRECTION);
        assertThat(resolution.previousResolutionId()).isEqualTo(previous);
        assertThat(resolution.supersededAt()).isEqualTo(T1);
        assertThat(resolution.kind()).isEqualTo(ResolutionKind.CHOSEN);
        assertThat(resolution.selectedOptionId()).isEqualTo(optionId);
        assertThat(resolution.createdAt()).isEqualTo(T0);
    }

    @Test
    void outcomeKeepsEveryAnswerAndIsLinkedToItsResolution() {
        var resolutionId = UUID.randomUUID();
        var outcome = new OutcomeCheckIn(decisionId, 4, ExpectationStatus.PARTIALLY_MET, "메모", false,
                "착용감", "배터리", T0);

        assertThat(outcome.id()).isNotNull();
        assertThat(outcome.resolutionId()).isNull();
        assertThat(outcome).extracting(OutcomeCheckIn::decisionId, OutcomeCheckIn::satisfaction,
                OutcomeCheckIn::expectationStatus, OutcomeCheckIn::notes, OutcomeCheckIn::wouldChooseAgain,
                OutcomeCheckIn::workedWell, OutcomeCheckIn::disappointedBy, OutcomeCheckIn::createdAt)
                .containsExactly(decisionId, 4, ExpectationStatus.PARTIALLY_MET, "메모", false, "착용감", "배터리", T0);

        outcome.resolution(resolutionId);
        assertThat(outcome.resolutionId()).isEqualTo(resolutionId);
    }
}
