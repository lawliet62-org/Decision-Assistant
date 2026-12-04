package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 조사 runner가 외부 요청 전에 슬롯을 예약하고, 실패해도 같은 슬롯으로 다시 요청하지 않는지 외부 호출 없이 확인한다. */
class CatalogResearchRunnerTest {
    private final SlotJdbc jdbc = new SlotJdbc();
    private final AtomicInteger requests = new AtomicInteger();
    private final String month = YearMonth.now(ZoneOffset.UTC).toString();

    @Test void reservationIsWrittenBeforeTheRequestWithRequestMetadata() {
        var runner = new CatalogResearchRunner(jdbc, "SONY", 2, task -> {
            assertThat(jdbc.calls).hasSize(1);
            requests.incrementAndGet();
            return new OpenAiCatalogResearch.Proposal("제안", List.of("https://www.sony.co.kr/a", "https://store.sony.co.kr/b"), 120, 80, 2);
        });

        runner.run(null);

        assertThat(requests).hasValue(1);
        assertThat(jdbc.calls.getFirst().args()).containsExactly(month, "SONY", 2, OpenAiCatalogResearch.MODEL, OpenAiCatalogResearch.PROMPT_VERSION);
        var update = jdbc.calls.get(1);
        assertThat(update.sql()).contains("outcome='PROPOSAL_UNREVIEWED'");
        assertThat(update.args()).containsExactly(120L, 80L, 2, "제안", "https://www.sony.co.kr/a\nhttps://store.sony.co.kr/b", month, 2);
    }

    @ParameterizedTest @ValueSource(strings = {"RESEARCH_INCOMPLETE_max_output_tokens", "RESEARCH_EVIDENCE_OR_USAGE_MISSING", "HTTP_429"})
    void incompleteOrMalformedResponseKeepsTheSlotAndIsNotRequestedAgain(String reason) {
        var runner = new CatalogResearchRunner(jdbc, "SAMSUNG", 1, task -> {
            requests.incrementAndGet();
            throw new OpenAiCatalogResearch.ResearchFailure(reason, 100L, 50L);
        });

        runner.run(null);
        runner.run(null);
        new CatalogResearchRunner(jdbc, "JBL", 1, task -> { requests.incrementAndGet(); return null; }).run(null);

        assertThat(requests).hasValue(1);
        var failure = jdbc.calls.stream().filter(call -> call.sql().startsWith("update")).toList();
        assertThat(failure).hasSize(1);
        assertThat(failure.getFirst().sql()).contains("outcome='FAILED_OR_USAGE_UNKNOWN'");
        assertThat(failure.getFirst().args()).containsExactly(reason, 100L, 50L, month, 1);
    }

    @Test void transportOrInternalFailureIsRecordedWithoutUsageOrMessage() {
        new CatalogResearchRunner(jdbc, "QCY", 4, task -> { throw new IllegalStateException("RESEARCH_REQUEST_FAILED private"); }).run(null);

        assertThat(jdbc.calls.get(1).args()).containsExactly("INTERNAL_OR_TRANSPORT", null, null, month, 4);
    }

    @Test void interruptedRequestIsRecordedAndRestoresTheInterruptFlag() {
        try {
            new CatalogResearchRunner(jdbc, "ANKER", 5, task -> { throw new InterruptedException(); }).run(null);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        assertThat(jdbc.calls.get(1).args()).containsExactly("INTERNAL_OR_TRANSPORT", null, null, month, 5);
    }

    @ParameterizedTest @ValueSource(ints = {0, 6, -1})
    void slotOutsideOneToFiveIsRejectedBeforeReservation(int slot) {
        var runner = new CatalogResearchRunner(jdbc, "SAMSUNG", slot, task -> { requests.incrementAndGet(); return null; });

        assertThatThrownBy(() -> runner.run(null)).isInstanceOf(IllegalArgumentException.class).hasMessage("RESEARCH_SLOT_OUT_OF_RANGE");
        assertThat(jdbc.calls).isEmpty();
        assertThat(requests).hasValue(0);
    }

    @Test void unknownTaskIsRejectedBeforeReservation() {
        var runner = new CatalogResearchRunner(jdbc, "ARBITRARY", 1, task -> { requests.incrementAndGet(); return null; });

        assertThatThrownBy(() -> runner.run(null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.calls).isEmpty();
        assertThat(requests).hasValue(0);
    }

    record Call(String sql, List<Object> args) {}

    /** {@code on conflict do nothing}을 (month, slot) 기준으로 흉내 내는 JdbcTemplate. */
    static final class SlotJdbc extends JdbcTemplate {
        final List<Call> calls = new ArrayList<>();
        private final Set<List<Object>> slots = new HashSet<>();

        @Override public int update(String sql, Object... args) {
            calls.add(new Call(sql.strip(), Arrays.asList(args)));
            if (!sql.strip().startsWith("insert")) return 1;
            return slots.add(List.of(args[0], args[2])) ? 1 : 0;
        }
    }
}
