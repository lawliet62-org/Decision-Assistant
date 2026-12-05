package com.decisionassistant.decision;

import com.decisionassistant.decision.DecisionTypes.DecisionPhase;
import com.decisionassistant.decision.DecisionTypes.DecisionResult;
import com.decisionassistant.decision.DecisionTypes.DecisionStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** docs/domains/decision-comparison.md의 생명주기 표(BR-DEC-04)를 그대로 고정한다. */
class DecisionTypesTest {

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "DRAFT, COMPARING, null",
            "CHOSEN, COMPLETED, OPTION_SELECTED",
            "DEFERRED, COMPLETED, null",
            "ABANDONED, COMPLETED, NOT_PURCHASED",
            "ARCHIVED, ARCHIVED, null"})
    void statusMapsToDocumentedPhaseAndResult(DecisionStatus status, DecisionPhase phase, DecisionResult result) {
        assertThat(DecisionTypes.phase(status)).isEqualTo(phase);
        assertThat(DecisionTypes.result(status)).isEqualTo(result);
    }

    @Test
    void everyStatusIsCoveredByTheLifecycleTable() {
        assertThat(DecisionStatus.values()).extracting(Enum::name)
                .containsExactlyInAnyOrder("DRAFT", "CHOSEN", "DEFERRED", "ABANDONED", "ARCHIVED");
    }

    @Test
    void compatibilityDeferredPhaseIsNeverProducedForCurrentStatuses() {
        assertThat(Arrays.stream(DecisionStatus.values()).map(DecisionTypes::phase))
                .doesNotContain(DecisionPhase.DEFERRED);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "DRAFT, COMPARING, null",
            "CHOSEN, COMPLETED, OPTION_SELECTED",
            "DEFERRED, COMPLETED, null",
            "ABANDONED, COMPLETED, NOT_PURCHASED"})
    void summaryDerivesPhaseAndResultFromStatus(DecisionStatus status, DecisionPhase phase, DecisionResult result) {
        var summary = new DecisionDtos.DecisionSummary(UUID.randomUUID(), 3, "제목", DecisionTypes.TemplateKey.EARBUDS,
                status, Instant.EPOCH, Instant.EPOCH);

        assertThat(summary.getPhase()).isEqualTo(phase);
        assertThat(summary.getResult()).isEqualTo(result);
    }
}
