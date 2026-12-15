package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static com.decisionassistant.guidance.DiscoveryContracts.ProductFact;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 사양 확인 runner의 예약 조건, 7일 예약, 요청 실패와 revision 경계를 DB 없이 확인한다. 7일 경과 뒤 재시도는 CatalogApiIntegrationTest가 본다. */
class SpecificationRefreshRunnerTest {
    private static final String ID = "spec-product";
    private static final String URL = "https://example.com/spec";
    private static final Set<String> SUPPORTED = Set.of("ANC 지원", "방수");
    private static final CatalogProperties ON = new CatalogProperties(true, true, "", 700);
    private final Instant original = Instant.now().minus(Duration.ofDays(91));
    private final List<String> events = new ArrayList<>();
    private final List<String> matched = new ArrayList<>();
    private final RecordingJdbc jdbc = new RecordingJdbc(events);
    private final CatalogProductRepository products = mock(CatalogProductRepository.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final SpecificationRefreshRunner.Source source = mock(SpecificationRefreshRunner.Source.class);

    static Stream<Arguments> disabled() {
        return Stream.of(Arguments.of(false, ON), Arguments.of(true, new CatalogProperties(false, true, "", 700)));
    }

    @ParameterizedTest @MethodSource("disabled")
    void disabledRunnerReadsReservesAndRequestsNothing(boolean enabled, CatalogProperties config) {
        new SpecificationRefreshRunner(enabled, config, products, jdbc, manager, ID, source, f -> true, (html, f) -> true).refresh();

        assertThat(jdbc.calls).isEmpty();
        verifyNoInteractions(products, manager, source);
    }

    @ParameterizedTest @ValueSource(strings = {"missing", "inactive", "unsupported"})
    void productThatCannotBeCheckedIsNeitherReservedNorRequested(String state) throws Exception {
        var product = product(1, fact("형태", "오픈형"));
        if (!"unsupported".equals(state)) product = product(1, fact("ANC 지원", "지원"));
        when(products.findById(ID)).thenReturn("missing".equals(state) ? Optional.empty() : Optional.of(product));
        when(products.findByActiveTrueOrderByIdAsc()).thenReturn("inactive".equals(state) ? List.of() : List.of(product));

        runner().refresh();

        assertThat(jdbc.calls).isEmpty();
        verifyNoInteractions(source);
        verify(products, never()).save(any());
    }

    @Test void reservationIsSevenDaysAfterTheAttemptAndCommittedBeforeTheRequest() throws Exception {
        var product = product(1, fact("ANC 지원", "지원"));
        available(product);
        when(source.fetch()).thenAnswer(call -> { events.add("fetch"); return "ok"; });
        doAnswer(call -> { events.add("commit"); return null; }).when(manager).commit(any());
        var before = Instant.now();

        runner().refresh();

        var reservation = jdbc.calls.getFirst();
        assertThat(reservation.args().getFirst()).isEqualTo(ID);
        var next = ((Timestamp) reservation.args().get(1)).toInstant();
        var attempted = ((Timestamp) reservation.args().get(2)).toInstant();
        assertThat(attempted).isBetween(before, Instant.now());
        assertThat(Duration.between(attempted, next)).isEqualTo(Duration.ofDays(7));
        assertThat(events).containsExactly("reserve", "commit", "fetch", "commit");
    }

    @Test void existingFutureReservationSkipsTheRequest() throws Exception {
        available(product(1, fact("ANC 지원", "지원")));
        jdbc.reserved = 0;

        runner().refresh();

        assertThat(jdbc.calls).hasSize(1);
        verifyNoInteractions(source);
        verify(products, never()).save(any());
    }

    static Stream<Exception> sourceFailures() {
        return Stream.of(new IOException("private detail"), new TimeoutException("private detail"), new IllegalStateException("private detail"));
    }

    @ParameterizedTest @MethodSource("sourceFailures")
    void sourceFailureKeepsTheReservationAndPreviousReviewWithoutLeakingTheMessage(Exception failure) throws Exception {
        var product = product(1, fact("ANC 지원", "지원"));
        available(product);
        when(source.fetch()).thenThrow(failure);

        try (var logs = new LogCapture(SpecificationRefreshRunner.class)) {
            runner().refresh();
            assertThat(logs.messages()).containsExactly("catalog_spec_refresh product_id=" + ID + " outcome=SOURCE_UNAVAILABLE");
        }
        assertThat(jdbc.calls).hasSize(1);
        verify(products, never()).save(any());
        assertThat(product.usableFacts(Instant.now()).getFirst().fetchedAt()).isEqualTo(original);
    }

    @ParameterizedTest @ValueSource(strings = {"deleted", "revised"})
    void responseIsDiscardedWhenTheProductChangedDuringTheRequest(String change) throws Exception {
        var claimed = product(1, fact("ANC 지원", "지원"));
        var revised = product(2, fact("ANC 지원", "지원"));
        when(products.findByActiveTrueOrderByIdAsc()).thenReturn(List.of(claimed));
        when(products.findById(ID)).thenReturn(Optional.of(claimed), "deleted".equals(change) ? Optional.empty() : Optional.of(revised));
        when(source.fetch()).thenReturn("ok");

        runner().refresh();

        verify(source, times(1)).fetch();
        verify(products, never()).save(any());
        assertThat(matched).isEmpty();
        assertThat(revised.usableFacts(Instant.now()).getFirst().fetchedAt()).isEqualTo(original);
    }

    @Test void onlySupportedMatchingFactsAreReviewedAtTheAttemptTime() throws Exception {
        var product = product(1, fact("ANC 지원", "지원"), fact("방수", "IPX9"), fact("형태", "오픈형"));
        available(product);
        when(source.fetch()).thenReturn("ok");

        try (var logs = new LogCapture(SpecificationRefreshRunner.class)) {
            runner().refresh();
            assertThat(logs.messages()).containsExactly(
                    "catalog_spec_refresh product_id=" + ID + " field=ANC 지원 outcome=VERIFIED",
                    "catalog_spec_refresh product_id=" + ID + " field=방수 outcome=UNVERIFIED");
        }
        var attempted = ((Timestamp) jdbc.calls.getFirst().args().get(2)).toInstant();
        verify(products, times(1)).save(product);
        assertThat(matched).containsExactly("ANC 지원", "방수");
        assertThat(product.usableFacts(Instant.now())).extracting(ProductFact::fetchedAt).containsExactly(attempted, original, original);
    }

    private SpecificationRefreshRunner runner() {
        return new SpecificationRefreshRunner(true, ON, products, jdbc, manager, ID, source,
                fact -> SUPPORTED.contains(fact.name()),
                (html, fact) -> { matched.add(fact.name()); return !"IPX9".equals(fact.value()); });
    }

    private void available(CatalogProduct product) {
        when(products.findById(ID)).thenReturn(Optional.of(product));
        when(products.findByActiveTrueOrderByIdAsc()).thenReturn(List.of(product));
    }

    private CatalogProduct.Fact fact(String name, String value) {
        return new CatalogProduct.Fact(new ProductFact(name, value, URL, name + " " + value, original, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE);
    }

    private static CatalogProduct product(int revision, CatalogProduct.Fact... facts) {
        var product = new CatalogProduct(ID);
        product.register(revision, "Spec Buds", "https://example.com/buy", "test:spec", List.of(facts), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        return product;
    }

    record Call(String sql, List<Object> args) {}

    static final class RecordingJdbc extends JdbcTemplate {
        final List<Call> calls = new ArrayList<>();
        final List<String> events;
        int reserved = 1;
        RecordingJdbc(List<String> events) { this.events = events; }

        @Override public int update(String sql, Object... args) {
            events.add("reserve");
            calls.add(new Call(sql, Arrays.asList(args)));
            return reserved;
        }
    }
}
