package com.decisionassistant;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 카탈로그 갱신 job mode의 bean 구성을 실제 기동으로 확인한다. 카탈로그 제품을 등록하지 않아 외부 요청이 일어나지 않는다.
 * 가격·사양 단계의 순서, 예외 격리와 종료 코드는 {@code CatalogRefreshJobTest}가 본다.
 */
@Tag("integration") @Testcontainers @ExtendWith(OutputCaptureExtension.class)
class CatalogRefreshJobIntegrationTest {
    @Container static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");
    private static final String REFRESH = "--decision-assistant.job=refresh-catalog";
    private static final String RESEARCH = "--decision-assistant.catalog.research-enabled=true";
    // 운영 job과 같은 기능 switch. test profile은 web 수집을 강제로 끄므로 Firecrawl은 호출되지 않는다.
    private static final String[] CATALOG = {
            "--decision-assistant.catalog.enabled=true",
            "--decision-assistant.catalog.refresh-enabled=true",
            "--decision-assistant.catalog.spec-refresh-enabled=true",
            "--decision-assistant.catalog.monthly-limit=500"};
    static JdbcTemplate jdbc;

    @BeforeAll static void migrate() {
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        // 등록 제품이 있으면 사양 worker가 실제 공식 페이지를 요청하므로, 비어 있음을 전제로 둔다.
        assertThat(jdbc.queryForObject("select count(*) from catalog_products", Long.class)).isZero();
    }

    @Test void refreshModeRunsOnlyTheCatalogJobWithoutImportOrSchedulingAndSucceeds(CapturedOutput output) {
        var args = new ArrayList<>(List.of(REFRESH, RESEARCH));
        args.addAll(List.of(CATALOG));
        try (var context = start(args.toArray(String[]::new))) {
            assertThat(context.getBeanNamesForType(com.decisionassistant.guidance.CatalogResearchRunner.class)).isEmpty();
            assertThat(context).isNotInstanceOf(WebApplicationContext.class);
            assertThat(context.containsBean("catalogRefreshJob")).isTrue();
            assertThat(context.containsBean("decisionPurgeJob")).isFalse();
            assertThat(context.getBeanNamesForType(ExitCodeGenerator.class)).containsExactly("catalogRefreshJob");
            assertThat(context.getBeansOfType(ScheduledTaskHolder.class)).isEmpty();
            assertThat(context.getBeanNamesForType(Flyway.class)).isEmpty();
            assertThat(context.getBeanNamesForType(com.decisionassistant.guidance.CatalogImporter.class)).isEmpty();
            assertThat(context.getBeanNamesForType(com.decisionassistant.guidance.CatalogStartupRefresh.class)).isEmpty();
            assertThat(context.getBeanNamesForType(ClientRegistrationRepository.class)).isEmpty();
            assertThat(SpringApplication.exit(context)).isZero();
        }
        // manifest를 등록하지 않고 예약도 만들지 않는다.
        assertThat(jdbc.queryForObject("select count(*) from catalog_products", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from catalog_monthly_usage", Long.class)).isZero();
        assertThat(output.getOut()).contains("product_event=catalog_refresh_run outcome=success price_outcome=success "
                + "price_attempted=0 price_verified=0 price_failed=0 spec_workers=24 spec_failed=0 monthly_calls=0 monthly_limit=500");
    }

    @Test void purgeModeDoesNotRegisterTheCatalogJob() {
        var args = new ArrayList<>(List.of("--decision-assistant.job=purge-expired-decisions"));
        args.addAll(List.of(CATALOG));
        try (var context = start(args.toArray(String[]::new))) {
            assertThat(context.containsBean("decisionPurgeJob")).isTrue();
            assertThat(context.containsBean("catalogRefreshJob")).isFalse();
            assertThat(SpringApplication.exit(context)).isZero();
        }
    }

    @Test void webModeDoesNotRegisterTheCatalogJobAndKeepsScheduledRefresh() throws Exception {
        // web mode에서는 manifest 등록과 예약 사양 확인이 실제로 돌므로 카탈로그와 갱신을 끈 채 등록만 본다.
        try (var context = start("--decision-assistant.catalog.enabled=false", RESEARCH)) {
            assertThat(context).isInstanceOf(WebApplicationContext.class);
            // 유료 조사 runner는 switch를 켜도 local profile 밖에서는 등록되지 않는다.
            assertThat(context.getBeanNamesForType(com.decisionassistant.guidance.CatalogResearchRunner.class)).isEmpty();
            assertThat(context.containsBean("catalogRefreshJob")).isFalse();
            var tasks = context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                    .flatMap(holder -> holder.getScheduledTasks().stream())
                    .map(task -> task.getTask().getRunnable().toString()).toList();
            assertThat(tasks).anyMatch(task -> task.contains("CatalogRefreshWorker.refreshDue"));
            assertThat(tasks).anyMatch(task -> task.contains("QcySpecificationRefreshWorker.refresh"));
            // 예약된 사양 worker가 모두 공통 interface를 구현해야 job이 빠짐없이 실행한다.
            var scheduledSpecWorkers = tasks.stream().filter(task -> task.contains("SpecificationRefreshWorker.refresh")).count();
            assertThat(context.getBeanNamesForType(Class.forName("com.decisionassistant.guidance.CatalogSpecificationRefresh")))
                    .hasSize((int) scheduledSpecWorkers).hasSize(24);
        }
    }

    private static ConfigurableApplicationContext start(String... extra) {
        var args = new ArrayList<>(List.of("--spring.profiles.active=test", "--spring.main.banner-mode=off", "--server.port=0",
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword()));
        args.addAll(List.of(extra));
        return SpringApplication.run(DecisionAssistantApplication.class, args.toArray(String[]::new));
    }
}
