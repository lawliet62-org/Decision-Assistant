package com.decisionassistant.guidance;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

class DiscoveryTraceTest {
    @AfterEach void clear() { MDC.remove("discoveryDecisionId"); }

    @Test void decisionIdIsScopedToTheTraceAndRestoresAnOuterValue() {
        var outer = UUID.randomUUID(); var inner = UUID.randomUUID();
        try (var first = new DiscoveryTrace(outer)) {
            assertThat(MDC.get("discoveryDecisionId")).isEqualTo(outer.toString());
            try (var second = new DiscoveryTrace(inner)) {
                second.enter(DiscoveryFailure.Stage.SEARCH);
                assertThat(MDC.get("discoveryDecisionId")).isEqualTo(inner.toString());
            }
            assertThat(MDC.get("discoveryDecisionId")).isEqualTo(outer.toString());
            first.enter(DiscoveryFailure.Stage.AI);
        }
        assertThat(MDC.get("discoveryDecisionId")).isNull();
    }
}
