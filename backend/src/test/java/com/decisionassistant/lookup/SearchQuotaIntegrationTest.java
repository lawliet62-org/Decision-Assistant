package com.decisionassistant.lookup;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.time.LocalDate;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;

@Tag("integration")
@Testcontainers
class SearchQuotaIntegrationTest {
    @Container static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Test void capIsAtomicDurableAndResetsByUtcMonth() throws Exception {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        org.flywaydb.core.Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load().migrate();
        var properties = new SearchProperties(true, "test", 5);
        var quota = new SearchQuota(jdbc, properties);
        var month = LocalDate.of(2026, 9, 1);
        var successes = new AtomicInteger();
        try (var executor = Executors.newFixedThreadPool(8)) {
            var tasks = java.util.stream.IntStream.range(0, 20).mapToObj(i -> executor.submit(() -> {
                try { quota.reserveMonth(month); successes.incrementAndGet(); }
                catch (LookupException expected) { assertThat(expected.code()).isEqualTo("SEARCH_MONTHLY_LIMIT"); }
            })).toList();
            for (var task : tasks) task.get();
        }
        assertThat(successes.get()).isEqualTo(5);
        assertThatThrownBy(() -> new SearchQuota(jdbc, properties).reserveMonth(month)).isInstanceOf(LookupException.class);
        quota.reserveMonth(month.plusMonths(1));
        assertThat(jdbc.queryForObject("SELECT calls FROM search_monthly_usage WHERE month = ?", Integer.class, month)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT calls FROM search_monthly_usage WHERE month = ?", Integer.class, month.plusMonths(1))).isEqualTo(1);
    }

    @Test void limitOfOneAllowsExactlyOneCallAndReserveUsesTheCurrentUtcMonth() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        org.flywaydb.core.Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load().migrate();
        var quota = new SearchQuota(jdbc, new SearchProperties(true, "test", 1));
        var month = LocalDate.of(2027, 3, 1);
        quota.reserveMonth(month);
        assertThatThrownBy(() -> quota.reserveMonth(month)).isInstanceOfSatisfying(LookupException.class, error -> {
            assertThat(error.status()).isEqualTo(429);
            assertThat(error.code()).isEqualTo("SEARCH_MONTHLY_LIMIT");
        });
        assertThat(jdbc.queryForObject("SELECT calls FROM search_monthly_usage WHERE month = ?", Integer.class, month)).isEqualTo(1);

        // reserve()는 내부에서 현재 시각을 읽는다. 실행 중 UTC 월이 바뀌어도 판정할 수 있게 전후 월의 합으로 비교한다.
        var before = LocalDate.now(java.time.ZoneOffset.UTC).withDayOfMonth(1);
        var unlimited = new SearchQuota(jdbc, new SearchProperties(true, "test", 1000));
        var pre = calls(jdbc, before);
        unlimited.reserve();
        var after = LocalDate.now(java.time.ZoneOffset.UTC).withDayOfMonth(1);
        var post = calls(jdbc, before) + (after.equals(before) ? 0 : calls(jdbc, after));
        assertThat(post).isEqualTo(pre + 1);
    }

    private static int calls(JdbcTemplate jdbc, LocalDate month) {
        return jdbc.queryForList("SELECT calls FROM search_monthly_usage WHERE month = ?", Integer.class, month).stream()
                .mapToInt(Integer::intValue).sum();
    }
}
