package com.decisionassistant.evaluation;

import com.decisionassistant.common.ConflictException;
import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionService;
import com.decisionassistant.decision.DecisionTypes;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SnapshotLoaderTest {

    private final DecisionService decisions = mock(DecisionService.class);
    private final SnapshotFactory factory = mock(SnapshotFactory.class);
    private final SnapshotLoader loader = new SnapshotLoader(decisions, factory);
    private final Decision decision = new Decision(UUID.randomUUID(), "Laptop", DecisionTypes.TemplateKey.CUSTOM,
            "custom-v1", Instant.EPOCH);

    @Test
    void rejectsAStaleExpectedVersionBeforeBuildingTheSnapshot() {
        when(decisions.required(decision.id())).thenReturn(decision);

        assertThatThrownBy(() -> loader.load(decision.id(), decision.version() + 1))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Decision version이 변경되었습니다. 최신 draft에서 다시 평가하세요.");
        assertThatThrownBy(() -> loader.load(decision.id(), decision.version() - 1))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(factory);
    }

    @Test
    void buildsTheSnapshotFromTheCurrentVersion() {
        var snapshot = new DecisionSnapshot(decision.id(), decision.version(), "Laptop", null, null,
                List.of(), List.of(), List.of());
        when(decisions.required(decision.id())).thenReturn(decision);
        when(factory.create(decision)).thenReturn(snapshot);

        assertThat(loader.load(decision.id(), decision.version())).isSameAs(snapshot);
    }
}
