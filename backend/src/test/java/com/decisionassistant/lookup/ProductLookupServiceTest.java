package com.decisionassistant.lookup;

import com.decisionassistant.guidance.*;
import com.decisionassistant.identity.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductLookupServiceTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private final WebSearchProvider provider = mock(WebSearchProvider.class);
    private final SearchQuota quota = mock(SearchQuota.class);
    private final CurrentUserProvider user = mock(CurrentUserProvider.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    @BeforeEach void signIn() {
        when(user.current()).thenReturn(new CurrentUser(OWNER, "owner@example.com", "Owner"));
    }

    private ProductLookupService service(SearchProperties properties) {
        return new ProductLookupService(provider, properties, quota, user, new PublicUrlPolicy(), metrics);
    }

    private ProductLookupService service() { return service(new SearchProperties(true, "test", 1000)); }

    private static WebSearchProvider.SearchResult result(String title, String url) {
        return new WebSearchProvider.SearchResult(title, url, title + " snippet");
    }

    private static void assertLookupError(Throwable error, int status, String code) {
        assertThat(error).isInstanceOfSatisfying(LookupException.class, lookup -> {
            assertThat(lookup.status()).isEqualTo(status);
            assertThat(lookup.code()).isEqualTo(code);
        });
    }

    @Test void validatesDeduplicatesAndReservesBeforeSearch() {
        when(provider.search("Buds", 5)).thenReturn(List.of(
                new WebSearchProvider.SearchResult("Buds", "https://example.com/buds", "text"),
                new WebSearchProvider.SearchResult("Again", "https://example.com/buds", "text"),
                new WebSearchProvider.SearchResult("Private", "http://[::1]/", "text")));
        var service = service();
        assertThat(service.lookup("Buds")).containsExactly(
                new WebSearchProvider.SearchResult("Buds", "https://example.com/buds", "text"));
        var order = inOrder(quota, provider);
        order.verify(quota).reserve();
        order.verify(provider).search("Buds", 5);
        doThrow(new LookupException(429, "SEARCH_MONTHLY_LIMIT", "limit")).when(quota).reserve();
        assertThatThrownBy(() -> service.lookup("Buds"))
                .satisfies(error -> assertLookupError(error, 429, "SEARCH_MONTHLY_LIMIT"));
        verify(provider, times(1)).search(anyString(), anyInt());
    }

    @Test void excludesNonPublicAndNonHttpUrlsKeepsProviderOrderAndCapsAtFive() {
        when(provider.search("Buds", 5)).thenReturn(List.of(
                result("ftp", "ftp://example.com/buds"),
                result("javascript", "javascript:alert(1)"),
                result("loopback", "http://127.0.0.1/admin"),
                result("private", "http://192.168.0.10/"),
                result("localhost", "http://localhost:8080/"),
                result("credentials", "https://user:pass@example.com/"),
                result("A", "https://a.example.com/"),
                result("B", "https://b.example.com/"),
                result("A again", "https://a.example.com/"),
                result("C", "http://c.example.com/"),
                result("D", "https://d.example.com/"),
                result("E", "https://e.example.com/"),
                result("F", "https://f.example.com/")));
        assertThat(service().lookup("Buds")).extracting(WebSearchProvider.SearchResult::title, WebSearchProvider.SearchResult::url)
                .containsExactly(tuple("A", "https://a.example.com/"), tuple("B", "https://b.example.com/"),
                        tuple("C", "http://c.example.com/"), tuple("D", "https://d.example.com/"),
                        tuple("E", "https://e.example.com/"));
    }

    @Test void returnsEmptyListWhenEveryResultIsRejected() {
        when(provider.search("Buds", 5)).thenReturn(List.of(result("private", "http://10.0.0.1/")));
        assertThat(service().lookup("Buds")).isEmpty();
        verify(quota).reserve();
    }

    @ParameterizedTest
    @CsvSource(value = {"false,test", "true,NULL", "true,' '", "true,disabled"}, nullValues = "NULL")
    void disabledSearchFailsClosedWithoutQuotaOrProvider(boolean enabled, String apiKey) {
        var properties = new SearchProperties(enabled, apiKey, 1000);
        assertThat(properties.configured()).isFalse();
        assertThatThrownBy(() -> service(properties).lookup("Buds"))
                .satisfies(error -> assertLookupError(error, 503, "SEARCH_DISABLED"));
        verifyNoInteractions(quota, provider);
        assertThat(metrics.counter("product.lookup.requests", "outcome", "SEARCH_DISABLED").count()).isEqualTo(1.0);
    }

    @Test void configuredRequiresEnabledAndUsableKey() {
        assertThat(new SearchProperties(true, "key", 1).configured()).isTrue();
    }

    @Test void providerFailureStillConsumesReservedQuotaAndReleasesThePermit() {
        when(provider.search("Buds", 5))
                .thenThrow(new LookupException(504, "SEARCH_TIMEOUT", "timeout"))
                .thenThrow(new LookupException(502, "SEARCH_PROVIDER_UNAVAILABLE", "down"))
                .thenThrow(new IllegalStateException("unexpected"))
                .thenReturn(List.of(result("A", "https://a.example.com/")));
        var service = service();
        assertThatThrownBy(() -> service.lookup("Buds")).satisfies(error -> assertLookupError(error, 504, "SEARCH_TIMEOUT"));
        assertThatThrownBy(() -> service.lookup("Buds")).satisfies(error -> assertLookupError(error, 502, "SEARCH_PROVIDER_UNAVAILABLE"));
        assertThatThrownBy(() -> service.lookup("Buds")).isInstanceOf(IllegalStateException.class);
        // 실패한 세 요청이 permit을 반환하지 않았다면 동시 2건 제한으로 SEARCH_BUSY가 된다.
        assertThat(service.lookup("Buds")).hasSize(1);
        verify(quota, times(4)).reserve();
        assertThat(metrics.counter("product.lookup.requests", "outcome", "SEARCH_TIMEOUT").count()).isEqualTo(1.0);
        assertThat(metrics.counter("product.lookup.requests", "outcome", "SEARCH_PROVIDER_UNAVAILABLE").count()).isEqualTo(1.0);
        assertThat(metrics.counter("product.lookup.requests", "outcome", "internal_error").count()).isEqualTo(1.0);
        assertThat(metrics.counter("product.lookup.requests", "outcome", "success").count()).isEqualTo(1.0);
    }

    @Test void sixthRequestInAMinuteIsRateLimitedBeforeQuotaAndProvider() {
        when(provider.search("Buds", 5)).thenReturn(List.of());
        var service = service();
        for (int i = 0; i < 5; i++) service.lookup("Buds");
        assertThatThrownBy(() -> service.lookup("Buds")).satisfies(error -> assertLookupError(error, 429, "SEARCH_RATE_LIMIT"));
        verify(quota, times(5)).reserve();
        verify(provider, times(5)).search("Buds", 5);
    }

    @Test void internalLookupUsesTheGivenOwnerForBurstLimit() {
        when(provider.search("Buds", 5)).thenReturn(List.of());
        var service = service();
        var other = UUID.fromString("00000000-0000-0000-0000-0000000000bb");
        for (int i = 0; i < 5; i++) service.lookupForOwner("Buds", other);
        assertThatThrownBy(() -> service.lookupForOwner("Buds", other)).satisfies(error -> assertLookupError(error, 429, "SEARCH_RATE_LIMIT"));
        // 다른 owner의 사용량은 현재 사용자 한도를 소비하지 않는다.
        assertThat(service.lookup("Buds")).isEmpty();
        verify(user, times(1)).current();
    }

    @Test void burstLimitExpiresAndIsPerUser() {
        var service = new ProductLookupService(null, null, null, null, null, new SimpleMeterRegistry());
        var user = UUID.randomUUID();
        var now = Instant.parse("2026-09-01T00:00:00Z");
        for (int i = 0; i < 5; i++) service.admit(user, now);
        assertThatThrownBy(() -> service.admit(user, now.plusSeconds(59)))
                .satisfies(error -> assertLookupError(error, 429, "SEARCH_RATE_LIMIT"));
        assertThatCode(() -> service.admit(UUID.randomUUID(), now)).doesNotThrowAnyException();
        assertThatCode(() -> service.admit(user, now.plusSeconds(60))).doesNotThrowAnyException();
    }

    @Test void rejectedAttemptsDoNotExtendTheBurstWindow() {
        var service = new ProductLookupService(null, null, null, null, null, new SimpleMeterRegistry());
        var user = UUID.randomUUID();
        var now = Instant.parse("2026-09-01T00:00:00Z");
        for (int i = 0; i < 5; i++) service.admit(user, now.plusSeconds(i));
        for (int i = 0; i < 3; i++) assertThatThrownBy(() -> service.admit(user, now.plusSeconds(30))).isInstanceOf(LookupException.class);
        // 첫 허용(0초)만 만료된 시점에는 한 자리만 다시 열린다.
        assertThatCode(() -> service.admit(user, now.plusSeconds(60))).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.admit(user, now.plusSeconds(60))).isInstanceOf(LookupException.class);
    }

    @Test @Timeout(10)
    void thirdConcurrentLookupIsBusyAndDoesNotReserveQuota() throws Exception {
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        when(provider.search("Buds", 5)).thenAnswer(call -> {
            entered.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return List.of();
        });
        var service = service();
        var owners = List.of(UUID.randomUUID(), UUID.randomUUID());
        try (var pool = Executors.newFixedThreadPool(2)) {
            var running = owners.stream().map(owner -> pool.submit(() -> service.lookupForOwner("Buds", owner))).toList();
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            try {
                assertThatThrownBy(() -> service.lookupForOwner("Buds", UUID.randomUUID()))
                        .satisfies(error -> assertLookupError(error, 429, "SEARCH_BUSY"));
                verify(quota, times(2)).reserve();
            } finally { release.countDown(); }
            for (var future : running) assertThat(future.get(5, TimeUnit.SECONDS)).isEmpty();
        }
        assertThat(service.lookupForOwner("Buds", UUID.randomUUID())).isEmpty();
        verify(quota, times(3)).reserve();
    }
}
