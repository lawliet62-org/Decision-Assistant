package com.decisionassistant.decision;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.time.format.DateTimeParseException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** 운영자가 지정한 복원 기준 시각 안내(ADR 0020, api-contract의 recovery-notice)를 검증한다. */
class DecisionRetentionControllerTest {
    private final DecisionRetentionService service = mock(DecisionRetentionService.class);

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankSettingMeansNoNotice(String configured) {
        assertThat(new DecisionRetentionController(service, configured).recoveryNotice().restoredTo()).isNull();
    }

    @Test
    void isoInstantIsReturnedAsIs() {
        assertThat(new DecisionRetentionController(service, "2026-11-29T03:00:00Z").recoveryNotice().restoredTo())
                .isEqualTo(Instant.parse("2026-11-29T03:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-11-29", "2026-11-29 03:00:00", "어제"})
    void malformedSettingFailsAtStartup(String configured) {
        assertThatThrownBy(() -> new DecisionRetentionController(service, configured))
                .isInstanceOf(DateTimeParseException.class);
    }
}
