package com.decisionassistant;

import com.decisionassistant.identity.AppUserPrincipal;
import com.decisionassistant.identity.ApplicationUser;
import com.decisionassistant.identity.ApplicationUserRepository;
import com.decisionassistant.identity.SecurityConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Import(DecisionApiIntegrationTest.TestSecurityConfiguration.class)
class DecisionApiIntegrationTest {
    @Autowired com.decisionassistant.guidance.CandidateSuggestionRepository candidateRepository;

    @Test
    void cancellingRevisionRestoresCandidateSelectionsAndAllowsAcceptingAgain() throws Exception {
        var created = revisionFixture(); var id = created.path("id").asText(); var decisionId = UUID.fromString(id);
        var alphaId = UUID.fromString(created.path("options").get(0).path("id").asText());
        var original = new com.decisionassistant.guidance.CandidateSuggestion(decisionId, "Alpha", "https://example.com/alpha", "기존 수락", "fixture", Instant.now());
        original.discovered(List.of()); original.accept(alphaId);
        var gamma = new com.decisionassistant.guidance.CandidateSuggestion(decisionId, "Gamma", "https://example.com/gamma", "추가 후보", "fixture", Instant.now());
        gamma.discovered(List.of());
        var toDismiss = new com.decisionassistant.guidance.CandidateSuggestion(decisionId, "Delta", "https://example.com/delta", "검토 전 제안", "fixture", Instant.now());
        var dismissed = new com.decisionassistant.guidance.CandidateSuggestion(decisionId, "Epsilon", "https://example.com/epsilon", "이미 제외", "fixture", Instant.now());
        dismissed.dismiss();
        candidateRepository.saveAllAndFlush(List.of(original, gamma, toDismiss, dismissed));
        resolveRevision(id, "CHOSEN", alphaId.toString());
        startRevision(id, "RECONSIDERATION", readDecision(id).path("version").asLong());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/decisions/{id}/candidate-suggestions/{candidate}", id, gamma.id())
                .with(signedIn()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"ACCEPT\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.options.length()").value(3));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/decisions/{id}/candidate-suggestions/{candidate}", id, toDismiss.id())
                .with(signedIn()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"DISMISS\"}"))
                .andExpect(status().isOk());
        var fresh = new com.decisionassistant.guidance.CandidateSuggestion(decisionId, "Zeta", "https://example.com/zeta", "검토 중 새 후보", "fixture", Instant.now());
        fresh.dismiss(); candidateRepository.saveAndFlush(fresh);
        mvc.perform(post("/api/v1/decisions/{id}/revisions/cancel", id).with(signedIn()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":" + readDecision(id).path("version") + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.options.length()").value(2));
        var restoredGamma = candidateRepository.findById(gamma.id()).orElseThrow();
        org.assertj.core.api.Assertions.assertThat(restoredGamma.status()).isEqualTo(com.decisionassistant.guidance.CandidateSuggestion.Status.PROPOSED);
        org.assertj.core.api.Assertions.assertThat(restoredGamma.optionId()).isNull();
        org.assertj.core.api.Assertions.assertThat(candidateRepository.findById(original.id()).orElseThrow().optionId()).isEqualTo(alphaId);
        org.assertj.core.api.Assertions.assertThat(candidateRepository.findById(original.id()).orElseThrow().status()).isEqualTo(com.decisionassistant.guidance.CandidateSuggestion.Status.ACCEPTED);
        org.assertj.core.api.Assertions.assertThat(candidateRepository.findById(dismissed.id()).orElseThrow().status()).isEqualTo(com.decisionassistant.guidance.CandidateSuggestion.Status.DISMISSED);
        org.assertj.core.api.Assertions.assertThat(candidateRepository.findById(toDismiss.id()).orElseThrow().status()).isEqualTo(com.decisionassistant.guidance.CandidateSuggestion.Status.PROPOSED);
        org.assertj.core.api.Assertions.assertThat(candidateRepository.findById(fresh.id()).orElseThrow().status()).isEqualTo(com.decisionassistant.guidance.CandidateSuggestion.Status.PROPOSED);
        startRevision(id, "RECONSIDERATION", readDecision(id).path("version").asLong());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/decisions/{id}/candidate-suggestions/{candidate}", id, gamma.id())
                .with(signedIn()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"ACCEPT\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.options.length()").value(3));
    }

    static final UUID TEST_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final AppUserPrincipal TEST_USER = new AppUserPrincipal(
            TEST_USER_ID, "owner@example.com", "Owner");

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    com.decisionassistant.decision.DecisionRetentionService retention;

    @Autowired
    com.decisionassistant.preference.PreferenceMemoryRepository preferenceMemories;

    @Autowired
    MockMvc mvc;

    @Autowired
    ApplicationUserRepository users;

    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired javax.sql.DataSource dataSource;
    @Autowired com.decisionassistant.decision.DecisionRepository decisionRepository;
    @Autowired com.decisionassistant.notification.OutcomeReminderRepository reminderRepository;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test @org.junit.jupiter.api.Timeout(15)
    void concurrentDeletesAndAConcurrentUpdateCannotSilentlyDeleteANewerVersion() throws Exception {
        var owner = createOtherUser();
        var id = seedDecision(owner, "동시 수정", "DRAFT", "EARBUDS");
        try (var connection = dataSource.getConnection(); var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("select id from decisions where id = ? for update")) {
                statement.setObject(1, id); statement.executeQuery().close();
            }
            var started = new java.util.concurrent.CountDownLatch(1);
            var deletion = pool.submit(() -> { started.countDown(); return deleteStatus(owner, id, 0); });
            org.assertj.core.api.Assertions.assertThat(started.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            try {
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> deletion.get(200, java.util.concurrent.TimeUnit.MILLISECONDS))
                        .isInstanceOf(java.util.concurrent.TimeoutException.class);
                try (var statement = connection.prepareStatement("update decisions set version = version + 1 where id = ?")) {
                    statement.setObject(1, id); statement.executeUpdate();
                }
            } finally { connection.commit(); }
            org.assertj.core.api.Assertions.assertThat(deletion.get(5, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(409);
            var first = pool.submit(() -> deleteStatus(owner, id, 1));
            var second = pool.submit(() -> deleteStatus(owner, id, 1));
            org.assertj.core.api.Assertions.assertThat(List.of(first.get(5, java.util.concurrent.TimeUnit.SECONDS), second.get(5, java.util.concurrent.TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(204, 404);
        }
    }

    @Test @org.junit.jupiter.api.Timeout(15)
    void aReminderAlreadySelectedBeforeDeletionDoesNotSendAfterDeletionCommits() throws Exception {
        var owner = createOtherUser();
        var id = seedDecision(owner, "삭제와 알림", "CHOSEN", "EARBUDS");
        var reminder = reminderRepository.saveAndFlush(new com.decisionassistant.notification.OutcomeReminder(id,
                Instant.now().minusSeconds(60), com.decisionassistant.notification.OutcomeReminder.Channel.EMAIL, Instant.now()));
        var delivery = org.mockito.Mockito.mock(com.decisionassistant.notification.ReminderDeliveryPort.class);
        // 실제 repository가 선택한 엔티티를 넘기되 조회 시점을 latch로 고정한다.
        var selected = new java.util.concurrent.CountDownLatch(1);
        var selectedRepository = org.mockito.Mockito.mock(com.decisionassistant.notification.OutcomeReminderRepository.class);
        org.mockito.Mockito.when(selectedRepository.findTop10ByStatusAndDueAtLessThanEqualOrderByDueAtAsc(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> { selected.countDown(); return List.of(reminder); });
        var worker = new com.decisionassistant.notification.OutcomeReminderWorker(selectedRepository, decisionRepository, users, delivery,
                new com.decisionassistant.notification.ReminderProperties(true, "https://example.com", "fixture", "fixture@example.com"), "https://example.com");
        try (var connection = dataSource.getConnection(); var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("delete from decisions where id = ?")) {
                statement.setObject(1, id); statement.executeUpdate();
            }
            var future = pool.submit(() -> new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(tx -> worker.sendDue()));
            try {
                org.assertj.core.api.Assertions.assertThat(selected.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            } finally { connection.commit(); }
            future.get(5, java.util.concurrent.TimeUnit.SECONDS);
        }
        org.mockito.Mockito.verifyNoInteractions(delivery);
        org.assertj.core.api.Assertions.assertThat(reminderRepository.findById(reminder.id())).isEmpty();
    }

    @Test @org.junit.jupiter.api.Timeout(15)
    void aReminderSelectedBeforeReconsiderationCannotSendForTheOldResolution() throws Exception {
        var created = revisionFixture(); var id = UUID.fromString(created.path("id").asText());
        var resolved = resolveRevision(id.toString(), "CHOSEN", created.path("options").get(0).path("id").asText());
        reminderRepository.saveAndFlush(new com.decisionassistant.notification.OutcomeReminder(id, Instant.now(), com.decisionassistant.notification.OutcomeReminder.Channel.EMAIL, Instant.now()));
        var seededReminder = reminderRepository.findByDecisionIdOrderByDueAtAsc(id).getFirst(); seededReminder.resolution(UUID.fromString(resolved.path("id").asText())); reminderRepository.saveAndFlush(seededReminder);
        var reminder = reminderRepository.findByDecisionIdOrderByDueAtAsc(id).stream()
                .filter(r -> r.channel() == com.decisionassistant.notification.OutcomeReminder.Channel.EMAIL).findFirst().orElseThrow();
        reminder.reschedule(Instant.now().minusSeconds(60)); reminderRepository.saveAndFlush(reminder);
        var selected = new java.util.concurrent.CountDownLatch(1);
        var selectedRepository = org.mockito.Mockito.mock(com.decisionassistant.notification.OutcomeReminderRepository.class);
        org.mockito.Mockito.when(selectedRepository.findTop10ByStatusAndDueAtLessThanEqualOrderByDueAtAsc(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> { selected.countDown(); return List.of(reminder); });
        org.mockito.Mockito.when(selectedRepository.pendingForDelivery(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> reminderRepository.pendingForDelivery(call.getArgument(0), call.getArgument(1)));
        var delivery = org.mockito.Mockito.mock(com.decisionassistant.notification.ReminderDeliveryPort.class);
        var worker = new com.decisionassistant.notification.OutcomeReminderWorker(selectedRepository, decisionRepository, users, delivery,
                new com.decisionassistant.notification.ReminderProperties(true, "https://example.com", "fixture", "fixture@example.com"), "https://example.com");
        try (var connection = dataSource.getConnection(); var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            connection.setAutoCommit(false);
            // 새 선택이 먼저 확정되고 worker는 이전 resolution의 엔티티를 이미 읽은 순서를 재현한다.
            try (var statement = connection.prepareStatement("update decisions set current_resolution_id = ?, version = version + 1 where id = ?")) {
                statement.setObject(1, UUID.randomUUID()); statement.setObject(2, id); statement.executeUpdate();
            }
            var future = pool.submit(() -> new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(tx -> worker.sendDue()));
            try { org.assertj.core.api.Assertions.assertThat(selected.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue(); }
            finally { connection.commit(); }
            future.get(5, java.util.concurrent.TimeUnit.SECONDS);
        }
        org.mockito.Mockito.verifyNoInteractions(delivery);
        org.assertj.core.api.Assertions.assertThat(reminderRepository.findById(reminder.id()).orElseThrow().resolutionId().toString())
                .isEqualTo(resolved.path("id").asText());
    }

    private int deleteStatus(AppUserPrincipal owner, UUID id, int version) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/decisions/{id}", id)
                .param("expectedVersion", Integer.toString(version)).with(signedIn(owner)).with(csrf())).andReturn().getResponse().getStatus();
    }

    @Test
    void pagesFiltersAndSortsOnlyOwnedDecisionSummaries() throws Exception {
        var owner = createOtherUser();
        var ids = new java.util.ArrayList<UUID>();
        for (int i = 0; i < 13; i++) ids.add(seedDecision(owner, "같은 제목", "DRAFT", "EARBUDS"));
        seedDecision(owner, "완료", "CHOSEN", "LAPTOP");
        seedDecision(owner, "보류", "DEFERRED", "PHONE");
        seedDecision(createOtherUser(), "다른 사용자", "DRAFT", "EARBUDS");
        mvc.perform(get("/api/v1/decisions/selection").with(signedIn(owner)).param("statuses", "DRAFT", "CHOSEN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(14))
                .andExpect(jsonPath("$[0].id").isNotEmpty()).andExpect(jsonPath("$[0].version").value(0));
        mvc.perform(get("/api/v1/decisions/selection").with(signedIn(owner)).param("statuses", "ARCHIVED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/decisions/selection")).andExpect(status().isUnauthorized());
        var seen = new java.util.HashSet<String>();
        for (int page = 0; page < 2; page++) {
            var response = mapper.readTree(mvc.perform(get("/api/v1/decisions").with(signedIn(owner))
                            .param("statuses", "DRAFT").param("page", String.valueOf(page)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(13))
                    .andExpect(jsonPath("$.totalPages").value(2))
                    .andExpect(jsonPath("$.items.length()").value(page == 0 ? 10 : 3))
                    .andReturn().getResponse().getContentAsString());
            response.path("items").forEach(item -> org.assertj.core.api.Assertions.assertThat(seen.add(item.path("id").asText())).isTrue());
        }
        org.assertj.core.api.Assertions.assertThat(seen).hasSize(13);
        jdbc.update("update decisions set created_at = '2025-01-01', updated_at = '2027-01-01' where id = ?", ids.getFirst());
        jdbc.update("update decisions set created_at = '2027-01-01', updated_at = '2025-01-01' where id = ?", ids.get(1));
        mvc.perform(get("/api/v1/decisions").with(signedIn(owner)).param("sort", "CREATED_AT").param("direction", "ASC"))
                .andExpect(jsonPath("$.items[0].id").value(ids.getFirst().toString()));
        mvc.perform(get("/api/v1/decisions").with(signedIn(owner)).param("sort", "UPDATED_AT").param("direction", "ASC"))
                .andExpect(jsonPath("$.items[0].id").value(ids.get(1).toString()));
        mvc.perform(get("/api/v1/decisions").with(signedIn(owner)).param("statuses", "DRAFT", "CHOSEN"))
                .andExpect(jsonPath("$.totalElements").value(14));
        mvc.perform(get("/api/v1/decisions").with(signedIn(owner)).param("statuses", "ARCHIVED"))
                .andExpect(jsonPath("$.items.length()").value(0)).andExpect(jsonPath("$.totalPages").value(0));
        mvc.perform(get("/api/v1/decisions").with(signedIn(owner)).param("statuses", "DRAFT").param("page", "999"))
                .andExpect(jsonPath("$.page").value(1)).andExpect(jsonPath("$.items.length()").value(3));
        mvc.perform(get("/api/v1/decisions/counts").with(signedIn(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.status == 'DRAFT')].count").value(13))
                .andExpect(jsonPath("$[?(@.status == 'CHOSEN')].count").value(1));
        for (var sort : List.of("UPDATED_AT", "CREATED_AT", "TITLE", "TEMPLATE_KEY")) {
            var asc = mapper.readTree(mvc.perform(get("/api/v1/decisions").with(signedIn(owner))
                    .param("sort", sort).param("direction", "ASC").param("size", "50"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("items");
            var desc = mapper.readTree(mvc.perform(get("/api/v1/decisions").with(signedIn(owner))
                    .param("sort", sort).param("direction", "DESC").param("size", "50"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("items");
            org.assertj.core.api.Assertions.assertThat(asc.size()).isEqualTo(15);
            org.assertj.core.api.Assertions.assertThat(desc.size()).isEqualTo(15);
            var field = switch (sort) { case "UPDATED_AT" -> "updatedAt"; case "CREATED_AT" -> "createdAt"; case "TITLE" -> "title"; default -> "templateKey"; };
            org.assertj.core.api.Assertions.assertThat(asc.get(0).path(field)).isEqualTo(desc.get(14).path(field));
        }
        for (var params : List.of(new String[]{"page", "-1"}, new String[]{"page", "2147483647"}, new String[]{"size", "0"}, new String[]{"size", "51"},
                new String[]{"sort", "invalid"}, new String[]{"statuses", "invalid"}, new String[]{"direction", "invalid"})) {
            mvc.perform(get("/api/v1/decisions").with(signedIn(owner)).param(params[0], params[1]))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/v1/decisions/counts")).andExpect(status().isUnauthorized());
    }

    @Test
    void deleteRequiresAuthenticationCsrfOwnershipAndLatestVersion() throws Exception {
        var owner = createOtherUser();
        var id = seedDecision(owner, "삭제할 결정", "CHOSEN", "EARBUDS");
        mvc.perform(deleteRequest(id, 0).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(deleteRequest(id, 0).with(signedIn(owner))).andExpect(status().isForbidden());
        mvc.perform(deleteRequest(id, 0).with(signedIn(createOtherUser())).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(deleteRequest(id, 99).with(signedIn(owner)).with(csrf())).andExpect(status().isConflict());
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select deleted_at is null from decisions where id = ?", Boolean.class, id)).isTrue();
        mvc.perform(deleteRequest(id, 0).with(signedIn(owner)).with(csrf())).andExpect(status().isNoContent());
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select deleted_at is not null from decisions where id = ?", Boolean.class, id)).isTrue();
        mvc.perform(get("/api/v1/decisions/{id}", id).with(signedIn(owner))).andExpect(status().isNotFound());
        // 휴지통의 결정을 다시 삭제하면 이미 삭제된 것으로 404다.
        mvc.perform(deleteRequest(id, 1).with(signedIn(owner)).with(csrf())).andExpect(status().isNotFound());
    }

    /** 영구 삭제가 지워야 하는 decision 종속 table. 모두 seed해 cascade가 없으면 실패하게 한다. */
    private static final List<String> DEPENDENT_TABLES = List.of("decision_options", "criteria", "option_values",
            "decision_constraints", "constraint_results", "resolutions", "outcome_check_ins", "evaluations", "structure_runs",
            "evidence_imports", "candidate_suggestions", "decision_questions", "product_discoveries", "outcome_reminders",
            "memory_insight_inputs", "memory_insights");

    @Test
    void purgeRemovesEveryDependentRowOnlyAfterRetentionExpiresAndKeepsOtherDecisions() throws Exception {
        var owner = createOtherUser();
        var id = seedDecision(owner, "삭제할 결정", "CHOSEN", "EARBUDS");
        var keep = seedDecision(owner, "유지할 결정", "CHOSEN", "EARBUDS");
        var idResolution = seedAggregate(owner, id);
        var keepResolution = seedAggregate(owner, keep);
        // 서로를 원본으로 쓴 기록 해석: 현재·원본 어느 쪽으로 연결돼도 영구 삭제 대상이다.
        seedInsight(id, keep, keepResolution);
        seedInsight(keep, id, idResolution);
        for (var table : DEPENDENT_TABLES) {
            org.assertj.core.api.Assertions.assertThat(dependentRows(table, id)).as("seed " + table).isPositive();
            org.assertj.core.api.Assertions.assertThat(dependentRows(table, keep)).as("seed " + table).isPositive();
        }
        org.assertj.core.api.Assertions.assertThat(preferenceRows(id)).isEqualTo(3);
        var catalogBefore = jdbc.queryForObject("select count(*) from catalog_products", Long.class);
        mvc.perform(deleteRequest(id, 0).with(signedIn(owner)).with(csrf())).andExpect(status().isNoContent());
        // 휴지통 이동은 데이터를 지우지 않는다.
        org.assertj.core.api.Assertions.assertThat(preferenceRows(id)).isEqualTo(3);
        org.assertj.core.api.Assertions.assertThat(dependentRows("decision_options", id)).isPositive();
        org.assertj.core.api.Assertions.assertThat(retention.purgeExpired(id, Instant.now())).isFalse();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from decisions where id = ?", Long.class, id)).isEqualTo(1);

        jdbc.update("update decisions set deleted_at = now() - interval '31 days' where id = ?", id);
        org.assertj.core.api.Assertions.assertThat(retention.purgeExpired(id, Instant.now())).isTrue();

        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from decisions where id = ?", Long.class, id)).isZero();
        for (var table : DEPENDENT_TABLES) {
            org.assertj.core.api.Assertions.assertThat(dependentRows(table, id)).as(table).isZero();
        }
        org.assertj.core.api.Assertions.assertThat(preferenceRows(id)).isZero();
        // 다른 결정의 자식 행은 남는다. 단, 삭제한 결정을 원본으로 쓴 해석은 함께 사라진다.
        for (var table : DEPENDENT_TABLES.stream().filter(table -> !table.startsWith("memory_insight")).toList()) {
            org.assertj.core.api.Assertions.assertThat(dependentRows(table, keep)).as("keep " + table).isPositive();
        }
        org.assertj.core.api.Assertions.assertThat(preferenceRows(keep)).isEqualTo(3);
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from catalog_products", Long.class)).isEqualTo(catalogBefore);
        mvc.perform(get("/api/v1/decisions/{id}", keep).with(signedIn(owner))).andExpect(status().isOk());
        mvc.perform(deleteRequest(id, 0).with(signedIn(owner)).with(csrf())).andExpect(status().isNotFound());
        // 이미 없는 결정은 다시 영구 삭제하지 않는다.
        org.assertj.core.api.Assertions.assertThat(retention.purgeExpired(id, Instant.now())).isFalse();
    }

    @Test
    void purgeAppliesTheThirtyDayBoundaryExactlyAndSkipsRestoredDecisions() throws Exception {
        var owner = createOtherUser();
        var id = seedDecision(owner, "경계", "ABANDONED", "LAPTOP");
        var deletedAt = Instant.parse("2026-01-01T00:00:00Z");
        jdbc.update("update decisions set deleted_at = ? where id = ?", java.sql.Timestamp.from(deletedAt), id);
        var expiry = deletedAt.plus(30, java.time.temporal.ChronoUnit.DAYS);
        org.assertj.core.api.Assertions.assertThat(retention.purgeExpired(id, expiry.minusMillis(1))).isFalse();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from decisions where id = ?", Long.class, id)).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(retention.purgeExpired(id, expiry)).isTrue();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from decisions where id = ?", Long.class, id)).isZero();

        var restored = seedDecision(owner, "복구됨", "ABANDONED", "LAPTOP");
        org.assertj.core.api.Assertions.assertThat(retention.purgeExpired(restored, expiry.plus(365, java.time.temporal.ChronoUnit.DAYS))).isFalse();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from decisions where id = ?", Long.class, restored)).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(retention.purgeExpired(UUID.randomUUID(), expiry)).isFalse();
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder deleteRequest(UUID id, long version) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/decisions/{id}", id)
                .param("expectedVersion", Long.toString(version));
    }

    private long dependentRows(String table, UUID decisionId) {
        var condition = table.startsWith("memory_insight") ? "decision_id = ? or source_decision_id = ?" : "decision_id = ?";
        var args = table.startsWith("memory_insight") ? new Object[]{decisionId, decisionId} : new Object[]{decisionId};
        return jdbc.queryForObject("select count(*) from " + table + " where " + condition, Long.class, args);
    }

    private long preferenceRows(UUID sourceDecisionId) {
        return jdbc.queryForObject("select count(*) from preference_memories where source_decision_id = ?", Long.class, sourceDecisionId);
    }

    /** 결정 하나의 모든 종속 table에 행을 만들고 Resolution id를 돌려준다. */
    private UUID seedAggregate(AppUserPrincipal owner, UUID id) {
        var option = UUID.randomUUID();
        var criterion = UUID.randomUUID();
        var constraint = UUID.randomUUID();
        var outcome = UUID.randomUUID();
        var resolution = UUID.randomUUID();
        jdbc.update("insert into decision_options(id, decision_id, name) values (?, ?, '후보')", option, id);
        jdbc.update("insert into criteria(id, decision_id, name, kind, direction, weight, active) values (?, ?, '가격', 'RATING_1_TO_5', 'NOT_APPLICABLE', 1, true)", criterion, id);
        jdbc.update("insert into option_values(id, decision_id, option_id, criterion_id, rating, certainty) values (?, ?, ?, ?, 3, 'CONFIRMED')", UUID.randomUUID(), id, option, criterion);
        jdbc.update("insert into decision_constraints(id, decision_id, name, kind, active) values (?, ?, '필수', 'MANUAL', true)", constraint, id);
        jdbc.update("insert into constraint_results(id, decision_id, option_id, constraint_id, status) values (?, ?, ?, ?, 'PASS')", UUID.randomUUID(), id, option, constraint);
        jdbc.update("insert into outcome_check_ins(id, decision_id, satisfaction, expectation_status, created_at) values (?, ?, 4, 'MET', now())", outcome, id);
        jdbc.update("insert into resolutions(id, decision_id, kind, selected_option_id, created_at) values (?, ?, 'CHOSEN', ?, now())", resolution, id, option);
        jdbc.update("insert into evaluations(id, decision_id, decision_version, input_snapshot, input_hash, algorithm_result, llm_status, created_at) values (?, ?, 0, '{}', 'fixture', '{}', 'PENDING', now())", UUID.randomUUID(), id);
        jdbc.update("insert into structure_runs(id, decision_id, decision_version, input_snapshot, status, created_at) values (?, ?, 0, '{}', 'PENDING', now())", UUID.randomUUID(), id);
        jdbc.update("insert into evidence_imports(id, decision_id, option_id, url, status, created_at, updated_at) values (?, ?, ?, 'https://example.com', 'PENDING', now(), now())", UUID.randomUUID(), id, option);
        jdbc.update("insert into candidate_suggestions(id, decision_id, name, url, reason, status, created_at) values (?, ?, '후보', 'https://example.com', 'fixture', 'PROPOSED', now())", UUID.randomUUID(), id);
        jdbc.update("insert into decision_questions(id, decision_id, kind, target_key, prompt, status, priority, created_at) values (?, ?, 'TEXT', 'fixture', '질문', 'OPEN', 1, now())", UUID.randomUUID(), id);
        jdbc.update("insert into product_discoveries(decision_id, conditions, status, updated_at, prompt_version, schema_version) values (?, '{}', 'RUNNING', now(), 'fixture', 'fixture')", id);
        jdbc.update("insert into outcome_reminders(id, decision_id, due_at, status, channel, created_at) values (?, ?, now(), 'PENDING', 'EMAIL', now())", UUID.randomUUID(), id);
        for (var state : List.of("PROPOSED", "CONFIRMED", "DISMISSED")) {
            jdbc.update("insert into preference_memories(id, owner_user_id, statement, strength, status, confidence, source_decision_id, source_outcome_id, created_at, updated_at) values (?, ?, '기억', 1, ?, 'LOW', ?, ?, now(), now())", UUID.randomUUID(), owner.userId(), state, id, outcome);
        }
        return resolution;
    }

    private void seedInsight(UUID current, UUID source, UUID resolution) {
        var input = UUID.randomUUID();
        jdbc.update("insert into memory_insight_inputs(id, decision_id, source_decision_id, resolution_id, input_hash, snapshot, created_at) values (?, ?, ?, ?, 'fixture', '{}', now())", input, current, source, resolution);
        jdbc.update("insert into memory_insights(id, decision_id, source_decision_id, resolution_id, input_hash, result, provider, model, prompt_version, schema_version, input_tokens, output_tokens, latency_ms, created_at, input_id) values (?, ?, ?, ?, 'fixture', '{}', 'fixture', 'fixture', 'fixture', 'fixture', 1, 1, 1, now(), ?)", UUID.randomUUID(), current, source, resolution, input);
    }

    @Test
    void archiveTrashRestoreAndPersonalizationRespectOwnerVersionAndExpiry() throws Exception {
        var owner = createOtherUser();
        var id = seedDecision(owner, "완료 기록", "CHOSEN", "EARBUDS");
        var draft = seedDecision(owner, "진행 중", "DRAFT", "EARBUDS");
        jdbc.update("insert into preference_memories(id, owner_user_id, template_key, statement, strength, status, confidence, source_decision_id, created_at, updated_at) values (?, ?, 'EARBUDS', '가격 중시', 2, 'CONFIRMED', 'LOW', ?, now(), now())", UUID.randomUUID(), owner.userId(), id);
        var endpoint = "/api/v1/decisions/" + id + "/retention";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(endpoint)
                .with(signedIn(createOtherUser())).with(csrf()).contentType("application/json")
                .content("{\"expectedVersion\":0,\"action\":\"ARCHIVE\"}")).andExpect(status().isNotFound());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/decisions/" + draft + "/retention")
                .with(signedIn(owner)).with(csrf()).contentType("application/json")
                .content("{\"expectedVersion\":0,\"action\":\"ARCHIVE\"}")).andExpect(status().isUnprocessableEntity());
        changeRetention(owner, id, 0, "ARCHIVE", 200);
        assertPersonalizationCount(owner, 1);
        mvc.perform(get("/api/v1/decisions/management").param("view", "ARCHIVE").with(signedIn(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(id.toString()));
        mvc.perform(get("/api/v1/decisions/selection").with(signedIn(owner)))
                .andExpect(jsonPath("$[*].id", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem(id.toString()))));
        changeRetention(owner, id, 0, "UNARCHIVE", 409);
        changeRetention(owner, id, 1, "PERSONALIZATION_OFF", 200);
        assertPersonalizationCount(owner, 0);
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select personalization_enabled from decisions where id = ?", Boolean.class, id)).isFalse();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/decisions/" + id)
                .param("expectedVersion", "2").with(signedIn(owner)).with(csrf())).andExpect(status().isNoContent());
        changeRetention(owner, id, 3, "RESTORE", 200);
        assertPersonalizationCount(owner, 0);
        // 복구는 이전 보관 여부와 개인화 설정을 보존한다.
        mvc.perform(get("/api/v1/decisions/management").param("view", "ARCHIVE").with(signedIn(owner)))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id.toString()))
                .andExpect(jsonPath("$.items[0].archivedAt").isNotEmpty())
                .andExpect(jsonPath("$.items[0].deletedAt").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.items[0].personalizationEnabled").value(false));
        mvc.perform(get("/api/v1/decisions/management").param("view", "TRASH").with(signedIn(owner)))
                .andExpect(jsonPath("$.items.length()").value(0));
        changeRetention(owner, id, 4, "PERSONALIZATION_ON", 200);
        assertPersonalizationCount(owner, 1);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/decisions/" + id)
                .param("expectedVersion", "5").with(signedIn(owner)).with(csrf())).andExpect(status().isNoContent());
        assertPersonalizationCount(owner, 0);
        org.assertj.core.api.Assertions.assertThat(preferenceMemories.findAllByOwnerUserIdOrderByUpdatedAtDesc(owner.userId())).isEmpty();
        // 만료 판정과 같은 애플리케이션 시계를 사용한다. Docker DB 시계와의 차이를 경계 판정에 섞지 않는다.
        jdbc.update("update decisions set deleted_at = ? where id = ?",
                java.sql.Timestamp.from(Instant.now().minus(30, java.time.temporal.ChronoUnit.DAYS).minusSeconds(1)), id);
        changeRetention(owner, id, 6, "RESTORE", 409);
    }

    @Test
    void decisionDetailExposesPersonalizationSettingAndItsVersion() throws Exception {
        var owner = createOtherUser();
        var id = seedDecision(owner, "완료 기록", "CHOSEN", "EARBUDS");
        // 기본값은 활용 허용이다.
        mvc.perform(get("/api/v1/decisions/{id}", id).with(signedIn(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.personalizationEnabled").value(true))
                .andExpect(jsonPath("$.version").value(0));
        changeRetention(owner, id, 0, "PERSONALIZATION_OFF", 200);
        // 변경 결과와 증가한 version을 상세 응답으로 다시 읽어 후속 요청에 사용할 수 있다.
        mvc.perform(get("/api/v1/decisions/{id}", id).with(signedIn(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.personalizationEnabled").value(false))
                .andExpect(jsonPath("$.version").value(1));
        changeRetention(owner, id, 0, "PERSONALIZATION_ON", 409);
        mvc.perform(get("/api/v1/decisions/{id}", id).with(signedIn(createOtherUser()))).andExpect(status().isNotFound());
        changeRetention(owner, id, 1, "PERSONALIZATION_ON", 200);
        mvc.perform(get("/api/v1/decisions/{id}", id).with(signedIn(owner)))
                .andExpect(jsonPath("$.personalizationEnabled").value(true)).andExpect(jsonPath("$.version").value(2));
    }

    @Test
    void retentionChangesReturnTheItemAndTrashedDecisionsMustBeRestoredFirst() throws Exception {
        var owner = createOtherUser();
        var id = seedDecision(owner, "보관과 복구", "CHOSEN", "EARBUDS");
        retention(owner, id, 0, "ARCHIVE").andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString())).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.title").value("보관과 복구")).andExpect(jsonPath("$.status").value("CHOSEN"))
                .andExpect(jsonPath("$.archivedAt").isNotEmpty())
                .andExpect(jsonPath("$.deletedAt").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.recoverableUntil").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.recoverable").value(false))
                .andExpect(jsonPath("$.personalizationEnabled").value(true));
        retention(owner, id, 1, "UNARCHIVE").andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2)).andExpect(jsonPath("$.archivedAt").value(org.hamcrest.Matchers.nullValue()));
        management(owner, "ACTIVE", 0).andExpect(jsonPath("$.items[*].id").value(org.hamcrest.Matchers.contains(id.toString())));
        management(owner, "ARCHIVE", 0).andExpect(jsonPath("$.items.length()").value(0));
        // 휴지통이 아닌 결정은 복구할 수 없다.
        retention(owner, id, 2, "RESTORE").andExpect(status().isConflict());
        mvc.perform(deleteRequest(id, 2).with(signedIn(owner)).with(csrf())).andExpect(status().isNoContent());
        for (var action : List.of("ARCHIVE", "UNARCHIVE", "PERSONALIZATION_ON", "PERSONALIZATION_OFF")) {
            retention(owner, id, 3, action).andExpect(status().isNotFound());
        }
        var row = jdbc.queryForMap("select version, archived_at, deleted_at, personalization_enabled from decisions where id = ?", id);
        org.assertj.core.api.Assertions.assertThat(row.get("version")).isEqualTo(3L);
        org.assertj.core.api.Assertions.assertThat(row.get("archived_at")).isNull();
        org.assertj.core.api.Assertions.assertThat(row.get("deleted_at")).isNotNull();
        org.assertj.core.api.Assertions.assertThat(row.get("personalization_enabled")).isEqualTo(true);
        // 기한 직전에는 복구할 수 있다. 서버 시계(Instant.now) 기준이므로 실행 지연만큼 60초 여유를 둔다.
        jdbc.update("update decisions set deleted_at = ? where id = ?", java.sql.Timestamp.from(
                Instant.now().minus(30, java.time.temporal.ChronoUnit.DAYS).plusSeconds(60)), id);
        retention(owner, id, 3, "RESTORE").andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.deletedAt").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.recoverableUntil").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.recoverable").value(false));
        mvc.perform(get("/api/v1/decisions/{id}", id).with(signedIn(owner))).andExpect(status().isOk());
    }

    @Test
    void abandonedDecisionCanBeArchivedAndKeepsItsStatus() throws Exception {
        // DEFERRED의 보관 허용 여부와 기존 호환 ARCHIVED 상태 이후의 동작은 아직 결정되지 않아 고정하지 않는다.
        var owner = createOtherUser();
        var abandoned = seedDecision(owner, "포기", "ABANDONED", "LAPTOP");
        retention(owner, abandoned, 0, "ARCHIVE").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ABANDONED"));
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select archived_at is not null from decisions where id = ?", Boolean.class, abandoned)).isTrue();
    }

    @Test
    void managementViewsSeparateActiveArchiveAndTrashAndDefaultListsExcludeBoth() throws Exception {
        var owner = createOtherUser();
        var active = seedDecision(owner, "진행 중", "DRAFT", "LAPTOP");
        var archived = seedDecision(owner, "보관", "CHOSEN", "LAPTOP");
        var archivedThenTrashed = seedDecision(owner, "보관 후 삭제", "CHOSEN", "LAPTOP");
        var expired = seedDecision(owner, "기한 경과", "DRAFT", "LAPTOP");
        retention(owner, archived, 0, "ARCHIVE").andExpect(status().isOk());
        retention(owner, archivedThenTrashed, 0, "ARCHIVE").andExpect(status().isOk());
        mvc.perform(deleteRequest(archivedThenTrashed, 1).with(signedIn(owner)).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(deleteRequest(expired, 0).with(signedIn(owner)).with(csrf())).andExpect(status().isNoContent());
        jdbc.update("update decisions set deleted_at = now() - interval '31 days' where id = ?", expired);

        management(owner, "ACTIVE", 0).andExpect(jsonPath("$.items[*].id").value(org.hamcrest.Matchers.contains(active.toString())))
                .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.hasNext").value(false));
        management(owner, "ARCHIVE", 0).andExpect(jsonPath("$.items[*].id").value(org.hamcrest.Matchers.contains(archived.toString())));
        var trash = json(management(owner, "TRASH", 0)).path("items");
        var byId = new java.util.HashMap<String, tools.jackson.databind.JsonNode>();
        trash.forEach(item -> byId.put(item.path("id").asText(), item));
        org.assertj.core.api.Assertions.assertThat(byId.keySet()).containsExactlyInAnyOrder(archivedThenTrashed.toString(), expired.toString());
        var recoverable = byId.get(archivedThenTrashed.toString());
        org.assertj.core.api.Assertions.assertThat(Instant.parse(recoverable.path("recoverableUntil").asText()))
                .isEqualTo(Instant.parse(recoverable.path("deletedAt").asText()).plus(30, java.time.temporal.ChronoUnit.DAYS));
        org.assertj.core.api.Assertions.assertThat(recoverable.path("recoverable").asBoolean()).isTrue();
        // 삭제 전 보관 여부는 휴지통에서도 유지한다.
        org.assertj.core.api.Assertions.assertThat(recoverable.path("archivedAt").isNull()).isFalse();
        org.assertj.core.api.Assertions.assertThat(byId.get(expired.toString()).path("recoverable").asBoolean()).isFalse();
        var stranger = createOtherUser();
        for (var view : List.of("ACTIVE", "ARCHIVE", "TRASH")) {
            management(stranger, view, 0).andExpect(jsonPath("$.items.length()").value(0)).andExpect(jsonPath("$.hasNext").value(false));
        }
        // 기본 목록·건수·전체 선택은 보관함과 휴지통을 제외한다.
        mvc.perform(get("/api/v1/decisions").with(signedIn(owner)))
                .andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].id").value(active.toString()));
        mvc.perform(get("/api/v1/decisions/counts").with(signedIn(owner)))
                .andExpect(jsonPath("$[?(@.status == 'DRAFT')].count").value(org.hamcrest.Matchers.contains(1)))
                .andExpect(jsonPath("$[?(@.status == 'CHOSEN')].count").value(org.hamcrest.Matchers.contains(0)));
        mvc.perform(get("/api/v1/decisions/selection").with(signedIn(owner)))
                .andExpect(jsonPath("$[*].id").value(org.hamcrest.Matchers.contains(active.toString())));
    }

    @Test
    void managementPagesTenItemsByLatestUpdate() throws Exception {
        var owner = createOtherUser();
        var ids = new java.util.ArrayList<UUID>();
        for (int i = 0; i < 11; i++) {
            var id = seedDecision(owner, "관리 " + i, "DRAFT", "LAPTOP");
            jdbc.update("update decisions set updated_at = ? where id = ?", java.sql.Timestamp.from(Instant.parse("2026-02-01T00:00:00Z").plusSeconds(i)), id);
            ids.add(id);
        }
        var first = json(management(owner, "ACTIVE", 0).andExpect(jsonPath("$.items.length()").value(10))
                .andExpect(jsonPath("$.hasNext").value(true)).andExpect(jsonPath("$.page").value(0))).path("items");
        org.assertj.core.api.Assertions.assertThat(first.get(0).path("id").asText()).isEqualTo(ids.get(10).toString());
        org.assertj.core.api.Assertions.assertThat(first.get(9).path("id").asText()).isEqualTo(ids.get(1).toString());
        management(owner, "ACTIVE", 1).andExpect(jsonPath("$.items[*].id").value(org.hamcrest.Matchers.contains(ids.getFirst().toString())))
                .andExpect(jsonPath("$.hasNext").value(false)).andExpect(jsonPath("$.page").value(1));
    }

    @Test
    void managementAndRetentionRequestsAreValidated() throws Exception {
        var owner = createOtherUser();
        var id = seedDecision(owner, "검증", "CHOSEN", "LAPTOP");
        mvc.perform(get("/api/v1/decisions/management").with(signedIn(owner))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/decisions/management").param("view", "DELETED").with(signedIn(owner))).andExpect(status().isBadRequest());
        for (var page : List.of("-1", "1000001", "x")) {
            mvc.perform(get("/api/v1/decisions/management").param("view", "ACTIVE").param("page", page).with(signedIn(owner)))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/v1/decisions/management").param("view", "ACTIVE").param("page", "1000000").with(signedIn(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/v1/decisions/management").param("view", "ACTIVE")).andExpect(status().isUnauthorized());
        var endpoint = "/api/v1/decisions/" + id + "/retention";
        for (var body : List.of("{\"expectedVersion\":0}", "{\"expectedVersion\":-1,\"action\":\"ARCHIVE\"}",
                "{\"expectedVersion\":0,\"action\":\"DELETE\"}")) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(endpoint).with(signedIn(owner)).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        var valid = "{\"expectedVersion\":0,\"action\":\"ARCHIVE\"}";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(endpoint).with(signedIn(owner))
                .contentType(MediaType.APPLICATION_JSON).content(valid)).andExpect(status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(endpoint).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(valid)).andExpect(status().isUnauthorized());
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select version from decisions where id = ?", Long.class, id)).isZero();
    }

    @Test
    void revisionStartLeavesRemindersAndArchiveUntouchedWhenRejectedAndUnarchivesWhenAccepted() throws Exception {
        var owner = createOtherUser();
        var created = guided(owner, "EARBUDS", "보관 후 재검토");
        var id = UUID.fromString(created.path("id").asText());
        resolve(owner, id, "CHOSEN", created.path("options").get(0).path("id").asText());
        var reminder = reminderRepository.saveAndFlush(new com.decisionassistant.notification.OutcomeReminder(id,
                Instant.now().plusSeconds(3600), com.decisionassistant.notification.OutcomeReminder.Channel.EMAIL, Instant.now()));
        retention(owner, id, read(owner, id).path("version").asLong(), "ARCHIVE").andExpect(status().isOk());
        var version = read(owner, id).path("version").asLong();
        mvc.perform(post("/api/v1/decisions/{id}/revisions", id).with(signedIn(owner)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"RECONSIDERATION\",\"expectedVersion\":%d,\"notPurchased\":false}".formatted(version)))
                .andExpect(status().isConflict());
        org.assertj.core.api.Assertions.assertThat(reminderRepository.findById(reminder.id()).orElseThrow().status())
                .isEqualTo(com.decisionassistant.notification.OutcomeReminder.Status.PENDING);
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select archived_at is not null from decisions where id = ?", Boolean.class, id)).isTrue();
        mvc.perform(post("/api/v1/decisions/{id}/revisions", id).with(signedIn(owner)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"RECONSIDERATION\",\"expectedVersion\":%d,\"notPurchased\":true}".formatted(version)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.editMode").value("RECONSIDERATION"));
        org.assertj.core.api.Assertions.assertThat(reminderRepository.findById(reminder.id()).orElseThrow().status())
                .isEqualTo(com.decisionassistant.notification.OutcomeReminder.Status.SKIPPED);
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select archived_at is null from decisions where id = ?", Boolean.class, id)).isTrue();
        management(owner, "ACTIVE", 0).andExpect(jsonPath("$.items[*].id").value(org.hamcrest.Matchers.contains(id.toString())));
    }

    private org.springframework.test.web.servlet.ResultActions retention(AppUserPrincipal owner, UUID id, long version, String action) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/decisions/{id}/retention", id)
                .with(signedIn(owner)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":" + version + ",\"action\":\"" + action + "\"}"));
    }

    private org.springframework.test.web.servlet.ResultActions management(AppUserPrincipal owner, String view, int page) throws Exception {
        return mvc.perform(get("/api/v1/decisions/management").param("view", view).param("page", Integer.toString(page))
                .with(signedIn(owner))).andExpect(status().isOk());
    }

    private tools.jackson.databind.JsonNode json(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private void assertPersonalizationCount(AppUserPrincipal owner, int expected) {
        org.assertj.core.api.Assertions.assertThat(preferenceMemories.findByOwnerUserIdAndStatusAndTemplateKey(
                owner.userId(), com.decisionassistant.preference.PreferenceMemory.Status.CONFIRMED,
                com.decisionassistant.decision.DecisionTypes.TemplateKey.EARBUDS)).hasSize(expected);
    }

    private void changeRetention(AppUserPrincipal owner, UUID id, int version, String action, int expected) throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/decisions/" + id + "/retention")
                .with(signedIn(owner)).with(csrf()).contentType("application/json")
                .content("{\"expectedVersion\":" + version + ",\"action\":\"" + action + "\"}"))
                .andExpect(status().is(expected));
    }

    private UUID seedDecision(AppUserPrincipal owner, String title, String status, String template) {
        var id = UUID.randomUUID();
        jdbc.update("insert into decisions(id, owner_user_id, title, template_key, template_version, status, created_at, updated_at) values (?, ?, ?, ?, 'fixture', ?, '2026-01-01', '2026-01-01')", id, owner.userId(), title, template, status);
        return id;
    }

    @Test
    void correctionPreservesSnapshotsAndOutcomesAndExcludesOldPersonalization() throws Exception {
        var created = revisionFixture();
        var id = created.path("id").asText();
        var first = resolveRevision(id, "CHOSEN", created.path("options").get(0).path("id").asText());
        var old = readDecision(id);
        mvc.perform(post("/api/v1/decisions/{id}/outcome-check-ins", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"satisfaction":4,"expectationStatus":"MET","workedWell":"착용감",
                 "resolutionId":"%s","expectedVersion":%s}
                """.formatted(first.path("id").asText(), old.path("version"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.resolutionId").value(first.path("id").asText()));
        var memory = preferenceMemories.findAllByOwnerUserIdOrderByUpdatedAtDesc(TEST_USER_ID).stream()
                .filter(m -> m.sourceDecisionId().toString().equals(id)).findFirst().orElseThrow();
        memory.confirm(Instant.now()); preferenceMemories.saveAndFlush(memory);
        var editing = startRevision(id, "CORRECTION", old.path("version").asLong());
        org.assertj.core.api.Assertions.assertThat(preferenceMemories.findByOwnerUserIdAndStatusAndTemplateKey(
                TEST_USER_ID, com.decisionassistant.preference.PreferenceMemory.Status.CONFIRMED,
                com.decisionassistant.decision.DecisionTypes.TemplateKey.EARBUDS))
                .noneMatch(m -> m.id().equals(memory.id()));
        startRevisionStatus(id, "CORRECTION", old.path("version").asLong(), 409);
        mvc.perform(post("/api/v1/decisions/{id}/resolutions", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"DEFERRED\"}"))
                .andExpect(status().isConflict());
        var draft = mapper.createObjectNode();
        for (var field : List.of("title", "context", "options", "criteria", "values", "constraints", "constraintResults"))
            draft.set(field, editing.path(field));
        draft.put("expectedVersion", editing.path("version").asLong());
        draft.put("title", "정정한 제목");
        mvc.perform(put("/api/v1/decisions/{id}/draft", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(draft))).andExpect(status().isOk());
        var corrected = resolveRevision(id, "ABANDONED", null);
        org.assertj.core.api.Assertions.assertThat(corrected.path("editMode").asText()).isEqualTo("CORRECTION");
        org.assertj.core.api.Assertions.assertThat(corrected.path("previousResolutionId").asText()).isEqualTo(first.path("id").asText());
        var finalDecision = readDecision(id);
        org.assertj.core.api.Assertions.assertThat(finalDecision.path("phase").asText()).isEqualTo("COMPLETED");
        org.assertj.core.api.Assertions.assertThat(finalDecision.path("result").asText()).isEqualTo("NOT_PURCHASED");
        var previous = finalDecision.path("resolutions").get(1);
        org.assertj.core.api.Assertions.assertThat(previous.path("supersededAt").isNull()).isFalse();
        org.assertj.core.api.Assertions.assertThat(previous.path("comparisonSnapshot")).isEqualTo(first.path("comparisonSnapshot"));
        org.assertj.core.api.Assertions.assertThat(previous.path("comparisonSnapshot").path("title").asText()).isEqualTo(created.path("title").asText());
        org.assertj.core.api.Assertions.assertThat(corrected.path("comparisonSnapshot").path("title").asText()).isEqualTo("정정한 제목");
        org.assertj.core.api.Assertions.assertThat(finalDecision.path("outcomes").get(0).path("resolutionId").asText()).isEqualTo(first.path("id").asText());
        org.assertj.core.api.Assertions.assertThat(preferenceMemories.findByIdAndOwnerUserId(memory.id(), TEST_USER_ID)).isEmpty();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/preferences/{id}", memory.id())
                .with(signedIn()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"CONFIRM\"}"))
                .andExpect(status().isNotFound());
        org.assertj.core.api.Assertions.assertThat(reminderRepository.findByDecisionIdOrderByDueAtAsc(UUID.fromString(id)))
                .allMatch(r -> r.status() != com.decisionassistant.notification.OutcomeReminder.Status.PENDING);
        mvc.perform(post("/api/v1/decisions/{id}/resolutions", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"DEFERRED\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v1/decisions/{id}/outcome-check-ins", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"satisfaction":3,"expectationStatus":"MET","resolutionId":"%s","expectedVersion":%s}
                """.formatted(first.path("id").asText(), finalDecision.path("version")))).andExpect(status().isConflict());
        mvc.perform(post("/api/v1/decisions/{id}/outcome-check-ins", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"satisfaction":4,"expectationStatus":"MET","notes":"구매하지 않아도 괜찮았습니다.","resolutionId":"%s","expectedVersion":%s}
                """.formatted(corrected.path("id").asText(), finalDecision.path("version")))).andExpect(status().isCreated());
    }

    @Test
    void reconsiderationPreservesValidHistoryAndCanCompleteWithAnotherOption() throws Exception {
        var created = revisionFixture(); var id = created.path("id").asText();
        var first = resolveRevision(id, "ABANDONED", null);
        var completed = readDecision(id);
        mvc.perform(post("/api/v1/decisions/{id}/revisions", id).with(signedIn(createOtherUser())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"RECONSIDERATION\",\"expectedVersion\":0}"))
                .andExpect(status().isNotFound());
        startRevisionStatus(id, "RECONSIDERATION", 0, 409);
        var editing = startRevision(id, "RECONSIDERATION", completed.path("version").asLong());
        org.assertj.core.api.Assertions.assertThat(editing.path("status").asText()).isEqualTo("DRAFT");
        org.assertj.core.api.Assertions.assertThat(editing.path("resolutions").get(0).path("comparisonSnapshot")).isEqualTo(first.path("comparisonSnapshot"));
        var deferred = resolveRevision(id, "DEFERRED", null);
        startRevision(id, "RECONSIDERATION", readDecision(id).path("version").asLong());
        var second = resolveRevision(id, "CHOSEN", created.path("options").get(1).path("id").asText());
        org.assertj.core.api.Assertions.assertThat(second.path("editMode").asText()).isEqualTo("RECONSIDERATION");
        org.assertj.core.api.Assertions.assertThat(second.path("previousResolutionId").asText()).isEqualTo(deferred.path("id").asText());
        var result = readDecision(id);
        org.assertj.core.api.Assertions.assertThat(result.path("result").asText()).isEqualTo("OPTION_SELECTED");
        org.assertj.core.api.Assertions.assertThat(result.path("resolutions").get(2).path("supersededAt").isNull()).isTrue();
        org.assertj.core.api.Assertions.assertThat(reminderRepository.findByDecisionIdOrderByDueAtAsc(UUID.fromString(id)))
                .isEmpty();
    }

    @Test
    void legacySnapshotsAndUnlinkedOutcomesSurviveCorrectionWithoutRevivingOldReminders() throws Exception {
        var created = revisionFixture(); var id = created.path("id").asText();
        var first = resolveRevision(id, "CHOSEN", created.path("options").get(0).path("id").asText());
        mvc.perform(post("/api/v1/decisions/{id}/outcome-check-ins", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"satisfaction\":4,\"expectationStatus\":\"MET\",\"workedWell\":\"착용감\"}"))
                .andExpect(status().isCreated());
        var uuid = UUID.fromString(id);
        jdbc.update("update decisions set current_resolution_id = null where id = ?", uuid);
        jdbc.update("update outcome_check_ins set resolution_id = null where decision_id = ?", uuid);
        reminderRepository.saveAndFlush(new com.decisionassistant.notification.OutcomeReminder(uuid, Instant.now(), com.decisionassistant.notification.OutcomeReminder.Channel.EMAIL, Instant.now()));
        jdbc.update("update outcome_reminders set resolution_id = null where decision_id = ?", uuid);
        jdbc.update("update resolutions set comparison_snapshot = jsonb_set(comparison_snapshot - 'title', '{schemaVersion}', '\"comparison-v1\"') where decision_id = ?", uuid);
        var before = readDecision(id);
        org.assertj.core.api.Assertions.assertThat(before.path("currentResolutionId").asText()).isEqualTo(first.path("id").asText());
        org.assertj.core.api.Assertions.assertThat(before.path("resolutions").get(0).path("comparisonSnapshot").path("title").isNull()).isTrue();
        startRevision(id, "CORRECTION", before.path("version").asLong());
        resolveRevision(id, "CHOSEN", created.path("options").get(1).path("id").asText());
        var after = readDecision(id);
        org.assertj.core.api.Assertions.assertThat(after.path("outcomes").get(0).path("resolutionId").isNull()).isTrue();
        org.assertj.core.api.Assertions.assertThat(after.path("resolutions").get(1).path("comparisonSnapshot").path("schemaVersion").asText()).isEqualTo("comparison-v1");
        org.assertj.core.api.Assertions.assertThat(preferenceMemories.findAllByOwnerUserIdOrderByUpdatedAtDesc(TEST_USER_ID))
                .noneMatch(m -> uuid.equals(m.sourceDecisionId()));
        var legacy = reminderRepository.findByDecisionIdOrderByDueAtAsc(uuid).stream().filter(r -> r.resolutionId() == null).findFirst().orElseThrow();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/decisions/{id}/reminders/{reminder}", id, legacy.id())
                .with(signedIn()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"RESCHEDULE\",\"dueAt\":\"2030-01-01T00:00:00Z\"}"))
                .andExpect(status().isConflict());
    }

    private tools.jackson.databind.JsonNode revisionFixture() throws Exception {
        return mapper.readTree(mvc.perform(post("/api/v1/decisions").with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"intentText":"결정 정정 검증", "templateKey":"EARBUDS", "webConsent":false,
                 "selectedSources":[{"url":"https://example.com/alpha", "name":"Alpha"},
                                    {"url":"https://example.com/beta", "name":"Beta"}]}
                """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private tools.jackson.databind.JsonNode readDecision(String id) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/decisions/{id}", id).with(signedIn()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private tools.jackson.databind.JsonNode resolveRevision(String id, String kind, String option) throws Exception {
        var body = mapper.createObjectNode().put("kind", kind).put("rationale", "기록 " + kind)
                .put("expectedVersion", readDecision(id).path("version").asLong());
        if (option != null) body.put("selectedOptionId", option);
        return mapper.readTree(mvc.perform(post("/api/v1/decisions/{id}/resolutions", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private tools.jackson.databind.JsonNode startRevision(String id, String mode, long version) throws Exception {
        return mapper.readTree(mvc.perform(post("/api/v1/decisions/{id}/revisions", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"%s\",\"expectedVersion\":%d,\"notPurchased\":true}".formatted(mode, version)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private void startRevisionStatus(String id, String mode, long version, int expected) throws Exception {
        mvc.perform(post("/api/v1/decisions/{id}/revisions", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"%s\",\"expectedVersion\":%d,\"notPurchased\":true}".formatted(mode, version)))
                .andExpect(status().is(expected));
    }

    tools.jackson.databind.ObjectMapper mapper = new tools.jackson.databind.ObjectMapper();

    @BeforeEach
    void createTestUser() {
        users.findById(TEST_USER_ID).orElseGet(() -> users.save(new ApplicationUser(
                TEST_USER_ID, TEST_USER.email(), TEST_USER.email().toLowerCase(), TEST_USER.displayName(), Instant.now())));
    }

    @Test
    void earbudsAndSelectedSourcesReuseExistingLifecycle() throws Exception {
        var json = mvc.perform(post("/api/v1/decisions").with(signedIn()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"intentText":"출퇴근용 무선 이어폰", "templateKey":"EARBUDS", "webConsent":false,
                         "selectedSources":[{"url":"https://example.com/buds", "name":"Buds Pro"}]}
                        """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.templateVersion").value("earbuds-v1"))
                .andExpect(jsonPath("$.criteria.length()").value(5)).andExpect(jsonPath("$.criteria[0].bestAnchor").value(50000))
                .andExpect(jsonPath("$.criteria[0].worstAnchor").value(500000))
                .andExpect(jsonPath("$.options[0].name").value("Buds Pro"))
                .andExpect(jsonPath("$.constraints.length()").value(2))
                .andExpect(jsonPath("$.guidance.evidence.length()").value(0))
                .andReturn().getResponse().getContentAsString();
        var id = mapper.readTree(json).path("id").asText();
        mvc.perform(post("/api/v1/decisions/{id}/sources", id).with(signedIn()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"url":"https://example.com/buds", "name":"Duplicate"}
                        """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.options.length()").value(1));
        mvc.perform(post("/api/v1/decisions/{id}/sources", id).with(signedIn()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"url":"https://example.com/other", "name":"Other Buds"}
                        """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.options.length()").value(2))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void comparisonConditionsConfirmationAndResolutionSnapshotSurviveReopening() throws Exception {
        var created = mapper.readTree(mvc.perform(post("/api/v1/decisions").with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"intentText":"비교 흐름 검증", "templateKey":"EARBUDS", "webConsent":false,
                 "selectedSources":[{"url":"https://example.com/alpha", "name":"Alpha"},
                                    {"url":"https://example.com/beta", "name":"Beta"}]}
                """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        var id = created.path("id").asText();
        var optionId = created.path("options").get(0).path("id").asText();
        var settings = """
                {"maxBudget":100000,"ancRequired":true,"compatibility":"iOS","focus":"ANC 지원","deferredOptionIds":["%s"]}
                """.formatted(optionId);
        var changed = mapper.readTree(mvc.perform(put("/api/v1/decisions/{id}/comparison", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":" + created.path("version") + ",\"settings\":" + settings + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.comparison.options[0].checks[0].status").value("UNKNOWN"))
                .andExpect(jsonPath("$.comparison.options[0].checks[1].status").value("UNKNOWN"))
                .andExpect(jsonPath("$.comparison.options[0].checks[2].status").value("UNKNOWN"))
                .andReturn().getResponse().getContentAsString());
        mvc.perform(put("/api/v1/decisions/{id}/comparison", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":" + created.path("version") + ",\"settings\":" + settings + "}"))
                .andExpect(status().isConflict());
        var confirmed = mapper.readTree(mvc.perform(put("/api/v1/decisions/{id}/comparison/confirmation", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"expectedVersion":%s,"optionId":"%s","feature":"anc","supported":true,
                 "note":"설명서에서 직접 확인", "sourceUrl":"https://example.com/manual"}
                """.formatted(changed.path("version"), optionId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.comparison.options[0].checks[0].status").value("MEETS"))
                .andExpect(jsonPath("$.comparison.options[0].checks[1].status").value("UNKNOWN"))
                .andReturn().getResponse().getContentAsString());
        // 직접 확인도 최신 version에서만 기록한다.
        mvc.perform(put("/api/v1/decisions/{id}/comparison/confirmation", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"expectedVersion":%s,"optionId":"%s","feature":"iOS","supported":true}
                """.formatted(changed.path("version"), optionId)))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v1/decisions/{id}/resolutions", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"kind":"DEFERRED","rationale":"iOS 확인 대기","expectedVersion":%s}
                """.formatted(confirmed.path("version"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.comparisonSnapshot.comparison.options[0].checks[1].status").value("UNKNOWN"))
                .andExpect(jsonPath("$.comparisonSnapshot.schemaVersion").value("comparison-v2"))
                .andExpect(jsonPath("$.comparisonSnapshot.capturedAt").isNotEmpty());
        startRevision(id, "RECONSIDERATION", readDecision(id).path("version").asLong());
        var reopened = mapper.readTree(mvc.perform(get("/api/v1/decisions/{id}", id).with(signedIn()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.comparison.confirmations[0].note").value("설명서에서 직접 확인"))
                .andReturn().getResponse().getContentAsString());
        mvc.perform(put("/api/v1/decisions/{id}/comparison/confirmation", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"expectedVersion":%s,"optionId":"%s","feature":"anc","supported":false,"note":"다른 모델의 설명서였음"}
                """.formatted(reopened.path("version"), optionId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.comparison.options[0].checks[0].status").value("BELOW"))
                .andExpect(jsonPath("$.resolutions[0].comparisonSnapshot.comparison.options[0].checks[0].status").value("MEETS"));
    }

    @Test
    void lookupRequiresAuthenticationCsrfAndExplicitConsentEvenWhenDisabled() throws Exception {
        mvc.perform(post("/api/v1/product-lookups").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"Buds\",\"searchConsent\":true}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/product-lookups").with(signedIn()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"Buds\",\"searchConsent\":true}")).andExpect(status().isForbidden());
        for (var body : List.of("{\"query\":\"Buds\"}", "{\"query\":\"Buds\",\"searchConsent\":false}",
                "{\"query\":\" \",\"searchConsent\":true}")) {
            mvc.perform(post("/api/v1/product-lookups").with(signedIn()).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        mvc.perform(post("/api/v1/product-lookups").with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"Buds\",\"searchConsent\":true}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SEARCH_DISABLED"));
        mvc.perform(get("/api/v1/product-lookups/capabilities").with(signedIn()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.searchEnabled").value(false))
                .andExpect(jsonPath("$.searchProvider").value("Serper"));
    }

    @Test
    void reasonsPurchaseReconsiderationAndMemoryRespectHistoryAndOwnership() throws Exception {
        var created = revisionFixture(); var id = created.path("id").asText();
        var option = created.path("options").get(0).path("id").asText();
        mvc.perform(post("/api/v1/decisions/{id}/resolutions", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"kind":"CHOSEN","selectedOptionId":"%s","reasonIds":["budget","features"],"primaryReasonId":"budget","rationale":"직접 확인"}
                """.formatted(option))).andExpect(status().isCreated()).andExpect(jsonPath("$.reasonIds.length()").value(2));
        var saved = readDecision(id);
        mvc.perform(post("/api/v1/decisions/{id}/revisions", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"expectedVersion":%s,"mode":"RECONSIDERATION"}
                """.formatted(saved.path("version")))).andExpect(status().isConflict());
        startRevision(id, "RECONSIDERATION", saved.path("version").asLong());
        var active = readDecision(id);
        var edited = mapper.createObjectNode();
        for (var field : List.of("context", "options", "criteria", "values", "constraints", "constraintResults")) edited.set(field, active.path(field));
        edited.put("title", "취소할 편집 제목"); edited.put("expectedVersion", active.path("version").asLong());
        mvc.perform(put("/api/v1/decisions/{id}/draft", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(edited))).andExpect(status().isOk());
        active = readDecision(id);
        mvc.perform(post("/api/v1/decisions/{id}/revisions/cancel", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":" + active.path("version") + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CHOSEN"))
                .andExpect(jsonPath("$.title").value(created.path("title").asText()));
        var next = revisionFixture(); var nextId = next.path("id").asText();
        // 공유 사용자의 다른 기록과 섞이지 않도록 이 결정의 항목을 id로 찾는다.
        mvc.perform(get("/api/v1/decisions/{id}/memories", nextId).with(signedIn()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.decisionId == '%s')].reasonIds".formatted(id)).value(org.hamcrest.Matchers.contains(List.of("budget", "features"))))
                .andExpect(jsonPath("$[?(@.decisionId == '%s')].primaryReasonId".formatted(id)).value(org.hamcrest.Matchers.contains("budget")));
        mvc.perform(get("/api/v1/decisions/{id}/memories", nextId).with(signedIn(createOtherUser())))
                .andExpect(status().isNotFound());
        jdbc.update("update decisions set personalization_enabled = false where id = ?", UUID.fromString(id));
        var excluded = mvc.perform(get("/api/v1/decisions/{id}/memories", nextId).with(signedIn()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(mapper.readTree(excluded).findValuesAsString("decisionId")).doesNotContain(id);
        jdbc.update("update decisions set personalization_enabled = true, deleted_at = now() where id = ?", UUID.fromString(id));
        var deleted = mvc.perform(get("/api/v1/decisions/{id}/memories", nextId).with(signedIn()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(mapper.readTree(deleted).findValuesAsString("decisionId")).doesNotContain(id);
        jdbc.update("update decisions set deleted_at = null where id = ?", UUID.fromString(id));
        // 제외 조건을 되돌리면 다시 포함된다(위 제외 단언이 다른 이유로 통과하지 않았음을 확인).
        org.assertj.core.api.Assertions.assertThat(mapper.readTree(mvc.perform(get("/api/v1/decisions/{id}/memories", nextId).with(signedIn()))
                .andReturn().getResponse().getContentAsString()).findValuesAsString("decisionId")).contains(id);
        jdbc.update("update decisions set deleted_at = null where id = ?", UUID.fromString(id));
        var beforePurchase = readDecision(id);
        mvc.perform(put("/api/v1/decisions/{id}/purchase", id).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"expectedVersion":%s,"resolutionId":"%s","status":"PURCHASED"}
                """.formatted(beforePurchase.path("version"), beforePurchase.path("currentResolutionId").asText())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.resolutions[0].purchaseStatus").value("PURCHASED"));
        startRevisionStatus(id, "RECONSIDERATION", readDecision(id).path("version").asLong(), 409);
        mvc.perform(post("/api/v1/decisions/{id}/resolutions", nextId).with(signedIn()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"DEFERRED\",\"reasonIds\":[\"budget\"]}"))
                .andExpect(status().isUnprocessableEntity());
        resolveRevision(nextId, "DEFERRED", null);
        org.assertj.core.api.Assertions.assertThat(readDecision(nextId).path("phase").asText()).isEqualTo("COMPLETED");
    }

    @Test
    void bootsMigratesDatabaseAndCreatesLaptopDecision() throws Exception {
        var response = mvc.perform(post("/api/v1/decisions").with(signedIn()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"새 노트북", "templateKey":"LAPTOP"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.criteria.length()").value(7))
                .andExpect(jsonPath("$.constraints.length()").value(5))
                .andReturn().getResponse().getContentAsString();

        var id = mapper.readTree(response).get("id").asText();
        mvc.perform(get("/api/v1/decisions/{id}", id).with(signedIn()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("새 노트북"));
        mvc.perform(get("/api/v1/ai/capabilities").with(signedIn()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("gemini"))
                .andExpect(jsonPath("$.requiresSensitiveDataAcknowledgement").value(true));
        mvc.perform(post("/api/v1/decisions/{id}/structure-proposals", id).with(signedIn()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedVersion":0,"aiConsent":true,"sensitiveDataAcknowledged":false}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.violations[0]").value(org.hamcrest.Matchers.containsString("Gemini API")));
        var openApi = mvc.perform(get("/api/openapi"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists())
                // 값이 없는 선택 속성은 응답에 null로 나가므로 계약에도 null을 표기한다. required·primitive 속성은 제외한다.
                .andExpect(jsonPath("$.components.schemas.Settings.properties.maxBudget.type",
                        org.hamcrest.Matchers.contains("number", "null")))
                .andExpect(jsonPath("$.components.schemas.Settings.properties.focus.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.Settings.properties.ancRequired.type").value("boolean"))
                .andExpect(jsonPath("$.components.schemas.DecisionResponse.properties.options.type",
                        org.hamcrest.Matchers.contains("array", "null")))
                .andExpect(jsonPath("$.components.schemas.DecisionResponse.properties.comparison.anyOf[0]['$ref']")
                        .value("#/components/schemas/Data"))
                .andExpect(jsonPath("$.components.schemas.DecisionResponse.properties.comparison.anyOf[1].type").value("null"))
                .andExpect(jsonPath("$.components.schemas.DecisionResponse.properties.templateKey.enum",
                        org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.nullValue())))
                .andExpect(jsonPath("$.components.schemas.DecisionResponse.properties.version.type").value("integer"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(
                        "x-java-primitive"))))
                .andReturn().getResponse().getContentAsString();
        var output = Path.of("build", "generated", "openapi.json");
        Files.createDirectories(output.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), mapper.readTree(openApi));
    }

    @Test
    void savesCompleteDraftAndCreatesReproducibleAlgorithmEvaluation() throws Exception {
        var firstOptionId = UUID.randomUUID().toString();
        var secondOptionId = UUID.randomUUID().toString();
        var updated = laptopReadyForEvaluation(TEST_USER, firstOptionId, secondOptionId);
        var decisionId = updated.get("id").asText();

        var evaluation = mapper.readTree(mvc.perform(post("/api/v1/decisions/{id}/evaluations", decisionId)
                        .with(signedIn()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedVersion":%d,"includeLlm":false,"aiConsent":false}
                                """.formatted(updated.get("version").asLong())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.decisionVersion").value(1))
                .andExpect(jsonPath("$.algorithmResult.recommendedOptionId").value(secondOptionId))
                .andExpect(jsonPath("$.algorithmResult.options[1].usesEstimatedValues").value(true))
                .andExpect(jsonPath("$.llmStatus").value("NOT_REQUESTED"))
                .andReturn().getResponse().getContentAsString());

        var other = createOtherUser();

        mvc.perform(get("/api/v1/decisions/{decisionId}/evaluations/{evaluationId}",
                        decisionId, evaluation.get("id").asText()).with(signedIn(other)))
                .andExpect(status().isNotFound());
    }

    @Test
    void createsGuidedDecisionAnswersCriticalQuestionsAndBuildsPreferenceMemory() throws Exception {
        var created = mapper.readTree(mvc.perform(post("/api/v1/decisions").with(signedIn()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "intentText":"카메라와 배터리가 중요한 새 스마트폰을 고르고 있어요.",
                                  "sourceUrls":["https://example.com/phone-a"],
                                  "templateKey":"PHONE",
                                  "webConsent":false,
                                  "aiConsent":false
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.templateKey").value("PHONE"))
                .andExpect(jsonPath("$.options.length()").value(1))
                .andExpect(jsonPath("$.guidance.processingStatus").value("NEEDS_INPUT"))
                .andExpect(jsonPath("$.guidance.readiness").value("PROVISIONAL"))
                .andExpect(jsonPath("$.guidance.questions.length()").value(3))
                .andReturn().getResponse().getContentAsString());
        var decisionId = created.get("id").asText();
        var optionId = created.get("options").get(0).get("id").asText();
        var budgetQuestion = created.get("guidance").get("questions").get(0).get("id").asText();

        mvc.perform(post("/api/v1/decisions/{id}/questions/{questionId}/answer", decisionId, budgetQuestion)
                        .with(signedIn()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answer\":\"1500000\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.context.budget").value(1500000));

        mvc.perform(post("/api/v1/decisions/{id}/sources", decisionId).with(signedIn()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.org/phone-b\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.options.length()").value(2));

        mvc.perform(post("/api/v1/decisions/{id}/resolutions", decisionId).with(signedIn()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"CHOSEN\",\"selectedOptionId\":\"%s\",\"rationale\":\"배터리\"}".formatted(optionId)))
                .andExpect(status().isCreated());

        mvc.perform(post("/api/v1/decisions/{id}/outcome-check-ins", decisionId).with(signedIn()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"satisfaction":4,"expectationStatus":"MET","wouldChooseAgain":true,
                                 "workedWell":"배터리 적합도","disappointedBy":"가격"}
                                """))
                .andExpect(status().isCreated());

        var memories = mapper.readTree(mvc.perform(get("/api/v1/preferences").with(signedIn()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].status").value("PROPOSED"))
                .andReturn().getResponse().getContentAsString());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/v1/preferences/{id}", memories.get(0).get("id").asText())
                        .with(signedIn()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"CONFIRM\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
    }

    @Test
    void requiresAuthenticationAndCsrf() throws Exception {
        mvc.perform(get("/api/v1/decisions"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/v1/decisions").with(signedIn())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"CSRF 없는 요청", "templateKey":"CUSTOM"}
                                """))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/me").with(signedIn()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(TEST_USER_ID.toString()))
                .andExpect(jsonPath("$.email").value(TEST_USER.email()));
    }

    @Test
    void isolatesEveryDecisionOperationByOwner() throws Exception {
        var created = mapper.readTree(mvc.perform(post("/api/v1/decisions").with(signedIn()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Owner only", "templateKey":"CUSTOM"}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        var decisionId = created.get("id").asText();
        var other = createOtherUser();

        mvc.perform(put("/api/v1/decisions/{id}/comparison", decisionId).with(signedIn(other)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"expectedVersion":0,"settings":{"ancRequired":false,"focus":"가격","deferredOptionIds":[]}}
                """))
                .andExpect(status().isNotFound());
        mvc.perform(put("/api/v1/decisions/{id}/comparison/confirmation", decisionId).with(signedIn(other)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"expectedVersion":0,"optionId":"00000000-0000-0000-0000-000000000001","feature":"anc","supported":true}
                """))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/decisions").with(signedIn(other)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/v1/decisions/{id}", decisionId).with(signedIn(other)))
                .andExpect(status().isNotFound());

        var draft = mapper.createObjectNode().put("expectedVersion", 0).put("title", "Forbidden update");
        draft.set("context", created.get("context"));
        draft.set("options", created.get("options"));
        draft.set("criteria", created.get("criteria"));
        draft.set("values", created.get("values"));
        draft.set("constraints", created.get("constraints"));
        draft.set("constraintResults", created.get("constraintResults"));
        mvc.perform(put("/api/v1/decisions/{id}/draft", decisionId).with(signedIn(other)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(draft)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/decisions/{id}/evaluations", decisionId).with(signedIn(other)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedVersion":0,"includeLlm":false,"aiConsent":false}
                                """))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/decisions/{id}/structure-proposals", decisionId)
                        .with(signedIn(other)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedVersion":0,"aiConsent":true,"sensitiveDataAcknowledged":true}
                                """))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/decisions/{id}/resolutions", decisionId).with(signedIn(other)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"kind":"DEFERRED"}
                                """))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/decisions/{id}/outcome-check-ins", decisionId)
                        .with(signedIn(other)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"satisfaction":3,"expectationStatus":"MET"}
                                """))
                .andExpect(status().isNotFound());
        // 완료 이후 경로도 다른 사용자에게는 존재 여부를 드러내지 않는다.
        var resolution = resolve(TEST_USER, decisionId, "ABANDONED", null).path("id").asText();
        var version = readDecision(decisionId).path("version").asLong();
        for (var request : List.of(
                put("/api/v1/decisions/{id}/purchase", decisionId).content("{\"expectedVersion\":%d,\"resolutionId\":\"%s\",\"status\":\"PLANNED\"}".formatted(version, resolution)),
                post("/api/v1/decisions/{id}/revisions", decisionId).content("{\"mode\":\"RECONSIDERATION\",\"expectedVersion\":%d,\"notPurchased\":true}".formatted(version)),
                post("/api/v1/decisions/{id}/revisions/cancel", decisionId).content("{\"expectedVersion\":%d}".formatted(version)),
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/decisions/{id}/values/{value}/verification", decisionId, UUID.randomUUID()).content("{\"rating\":3}"),
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/decisions/{id}/retention", decisionId).content("{\"expectedVersion\":%d,\"action\":\"ARCHIVE\"}".formatted(version)))) {
            mvc.perform(request.with(signedIn(other)).with(csrf()).contentType(MediaType.APPLICATION_JSON)).andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/v1/decisions/{id}/memories", decisionId).with(signedIn(other))).andExpect(status().isNotFound());
        var after = readDecision(decisionId);
        org.assertj.core.api.Assertions.assertThat(after.path("version").asLong()).isEqualTo(version);
        org.assertj.core.api.Assertions.assertThat(after.path("status").asText()).isEqualTo("ABANDONED");
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select archived_at is null from decisions where id = ?", Boolean.class, UUID.fromString(decisionId))).isTrue();
    }

    @Test
    void creationTitleIsTrimmedFallsBackWhenBlankAndDrivesListSorting() throws Exception {
        var owner = createOtherUser();
        // 직접 추가 경로: 입력한 제목을 trim해 쓰고, 없거나 공백뿐이면 상황 설명으로 자동 제목을 만든다.
        var titled = createDirect(owner, "\"  가 내가 정한 이어폰  \"");
        org.assertj.core.api.Assertions.assertThat(titled.path("title").asText()).isEqualTo("가 내가 정한 이어폰");
        // 공백·제어 문자(U+0020 이하)만 있어 trim하면 비는 제목도 자동 제목을 쓴다. JSON escape로 보낸다.
        for (var blank : List.of("null", "\"\"", "\"   \"", "\"\\u0001\"", "\" \\u0001\\t\"")) {
            org.assertj.core.api.Assertions.assertThat(createDirect(owner, blank).path("title").asText()).isEqualTo("하 출퇴근용 무선 이어폰");
        }
        mvc.perform(post("/api/v1/decisions").with(signedIn(owner)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(directBody("\"" + "가".repeat(201) + "\""))).andExpect(status().isBadRequest());
        // 길이는 trim 전 원문 기준이다. trim 후 199자여도 원문이 201자면 거절한다.
        mvc.perform(post("/api/v1/decisions").with(signedIn(owner)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(directBody("\" " + "가".repeat(199) + " \""))).andExpect(status().isBadRequest());
        // 제목과 templateKey만 받는 기존 생성 경로도 같은 trim 규칙을 따른다.
        var legacy = mapper.readTree(mvc.perform(post("/api/v1/decisions").with(signedIn(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"title":"  나 새 노트북  ", "templateKey":"LAPTOP"}
                        """))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        org.assertj.core.api.Assertions.assertThat(legacy.path("title").asText()).isEqualTo("나 새 노트북");
        // 자동 제목이 없는 경로는 trim하면 비는 제목(공백·제어 문자만)을 빈 제목과 같이 422로 거절한다.
        for (var empty : List.of("\"   \"", "\"\\u0001\"", "\"\\u0000\"", "\" \\u0001\\t\"")) {
            mvc.perform(post("/api/v1/decisions").with(signedIn(owner)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"title\":" + empty + ", \"templateKey\":\"LAPTOP\"}")).andExpect(status().isUnprocessableEntity());
        }
        // 다시 조회한 상세·목록과 제목 정렬이 저장한 제목을 사용한다.
        mvc.perform(get("/api/v1/decisions/{id}", titled.path("id").asText()).with(signedIn(owner)))
                .andExpect(jsonPath("$.title").value("가 내가 정한 이어폰"));
        var asc = mapper.readTree(mvc.perform(get("/api/v1/decisions").with(signedIn(owner))
                        .param("sort", "TITLE").param("direction", "ASC").param("size", "50"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("items");
        var titles = new java.util.ArrayList<String>();
        asc.forEach(item -> titles.add(item.path("title").asText()));
        org.assertj.core.api.Assertions.assertThat(titles).containsExactly(
                "가 내가 정한 이어폰", "나 새 노트북", "하 출퇴근용 무선 이어폰", "하 출퇴근용 무선 이어폰", "하 출퇴근용 무선 이어폰",
                "하 출퇴근용 무선 이어폰", "하 출퇴근용 무선 이어폰");
    }

    @Test
    void draftUpdateRejectsStaleCompletedAndInconsistentInputWithoutPartialWrites() throws Exception {
        var owner = createOtherUser();
        var created = createTitled(owner, "초안 검증", "LAPTOP");
        var id = created.path("id").asText();
        var base = draftOf(created);
        base.withArray("options").add(option(UUID.randomUUID().toString(), "기존 후보"));
        saveDraft(owner, id, base).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        var saved = read(owner, id);

        var stale = draftOf(saved).put("expectedVersion", 0).put("title", "늦게 도착한 제목");
        saveDraft(owner, id, stale).andExpect(status().isConflict());
        // 다른 자기 결정의 Option을 참조한 값은 같은 요청의 제목·후보 변경과 함께 거절된다.
        var other = createTitled(owner, "다른 결정", "LAPTOP");
        var otherDraft = draftOf(other);
        var foreignOption = UUID.randomUUID().toString();
        otherDraft.withArray("options").add(option(foreignOption, "다른 결정의 후보"));
        saveDraft(owner, other.path("id").asText(), otherDraft).andExpect(status().isOk());
        var broken = draftOf(saved).put("title", "반영되면 안 되는 제목");
        broken.withArray("options").add(option(UUID.randomUUID().toString(), "반영되면 안 되는 후보"));
        broken.withArray("values").add(mapper.createObjectNode().put("optionId", foreignOption)
                .put("criterionId", saved.path("criteria").get(5).path("id").asText()).put("rating", 3).put("certainty", "CONFIRMED"));
        saveDraft(owner, id, broken).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.violations").value(org.hamcrest.Matchers.contains("OptionValue가 현재 Option/Criterion을 참조해야 합니다.")));
        var unchanged = read(owner, id);
        org.assertj.core.api.Assertions.assertThat(unchanged.path("title").asText()).isEqualTo("초안 검증");
        org.assertj.core.api.Assertions.assertThat(unchanged.path("version").asLong()).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(unchanged.path("options")).isEqualTo(saved.path("options"));
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from decision_options where decision_id = ?", Long.class, UUID.fromString(id))).isEqualTo(1);

        resolve(owner, id, "ABANDONED", null);
        var completed = read(owner, id);
        saveDraft(owner, id, draftOf(completed).put("title", "완료 후 직접 수정")).andExpect(status().isConflict());
        org.assertj.core.api.Assertions.assertThat(read(owner, id).path("title").asText()).isEqualTo("초안 검증");
    }

    @Test
    void replacingAValueOfTheSameOptionAndCriterionWithANewIdKeepsOneValue() throws Exception {
        var owner = createOtherUser();
        var created = createTitled(owner, "값 교체", "LAPTOP");
        var id = created.path("id").asText();
        var draft = draftOf(created);
        var optionId = UUID.randomUUID().toString();
        var criterionId = created.path("criteria").get(5).path("id").asText();
        draft.withArray("options").add(option(optionId, "후보"));
        draft.withArray("values").add(mapper.createObjectNode().put("optionId", optionId).put("criterionId", criterionId)
                .put("rating", 2).put("certainty", "ESTIMATED"));
        var manual = java.util.stream.StreamSupport.stream(created.path("constraints").spliterator(), false)
                .filter(c -> c.path("kind").asText().equals("MANUAL")).findFirst().orElseThrow().path("id").asText();
        draft.withArray("constraintResults").add(mapper.createObjectNode().put("optionId", optionId).put("constraintId", manual).put("status", "FAIL"));
        var saved = json(saveDraft(owner, id, draft).andExpect(status().isOk()));
        // 클라이언트가 값을 지웠다가 같은 조합으로 다시 만든 경우: 이전 id는 빠지고 id 없는 새 값이 온다.
        var replaced = draftOf(saved);
        var value = (tools.jackson.databind.node.ObjectNode) replaced.withArray("values").get(0);
        value.remove("id");
        value.put("rating", 5);
        var result = (tools.jackson.databind.node.ObjectNode) replaced.withArray("constraintResults").get(0);
        result.remove("id");
        result.put("status", "PASS");
        var after = json(saveDraft(owner, id, replaced).andExpect(status().isOk())
                .andExpect(jsonPath("$.values.length()").value(1)).andExpect(jsonPath("$.values[0].rating").value(5))
                .andExpect(jsonPath("$.constraintResults.length()").value(1)).andExpect(jsonPath("$.constraintResults[0].status").value("PASS")));
        org.assertj.core.api.Assertions.assertThat(after.path("values").get(0).path("id")).isNotEqualTo(saved.path("values").get(0).path("id"));
        org.assertj.core.api.Assertions.assertThat(after.path("version").asLong()).isEqualTo(saved.path("version").asLong() + 1);
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from option_values where decision_id = ?", Long.class, UUID.fromString(id))).isEqualTo(1);
    }

    @Test
    void chosenResolutionMustSelectAnOptionOfTheSameDecision() throws Exception {
        var owner = createOtherUser();
        var target = guided(owner, "EARBUDS", "완료 검증");
        var other = guided(owner, "EARBUDS", "다른 결정");
        var id = UUID.fromString(target.path("id").asText());
        var body = mapper.createObjectNode().put("kind", "CHOSEN").put("expectedVersion", target.path("version").asLong())
                .put("selectedOptionId", other.path("options").get(0).path("id").asText());
        mvc.perform(post("/api/v1/decisions/{id}/resolutions", id).with(signedIn(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.violations[0]").value("CHOSEN resolution에는 Decision의 selectedOptionId가 필요합니다."));
        mvc.perform(post("/api/v1/decisions/{id}/resolutions", id).with(signedIn(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body.put("expectedVersion", 7))))
                .andExpect(status().isConflict());
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from resolutions where decision_id = ?", Long.class, id)).isZero();
        org.assertj.core.api.Assertions.assertThat(read(owner, id).path("status").asText()).isEqualTo("DRAFT");
    }

    @Test
    void valueVerificationConfirmsOrDisputesOnlyTheOwnersEditableValues() throws Exception {
        var owner = createOtherUser();
        var created = createTitled(owner, "값 확인", "LAPTOP");
        var id = created.path("id").asText();
        var draft = draftOf(created);
        var optionId = UUID.randomUUID().toString();
        draft.withArray("options").add(option(optionId, "수집 후보"));
        draft.withArray("values").add(mapper.createObjectNode().put("optionId", optionId)
                .put("criterionId", created.path("criteria").get(5).path("id").asText()).put("rating", 2).put("certainty", "ESTIMATED")
                .put("origin", "WEB_EXTRACTED").put("verificationStatus", "UNREVIEWED"));
        var valueId = json(saveDraft(owner, id, draft).andExpect(status().isOk())
                .andExpect(jsonPath("$.values[0].origin").value("WEB_EXTRACTED"))).path("values").get(0).path("id").asText();
        verifyValue(createOtherUser(), id, valueId, "{\"rating\":4}").andExpect(status().isNotFound());
        verifyValue(owner, id, UUID.randomUUID().toString(), "{\"rating\":4}").andExpect(status().isNotFound());
        verifyValue(owner, id, valueId, "{\"rating\":6}").andExpect(status().isBadRequest());
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select verification_status from option_values where id = ?", String.class, UUID.fromString(valueId))).isEqualTo("UNREVIEWED");
        verifyValue(owner, id, valueId, "{\"rating\":4}").andExpect(status().isOk())
                .andExpect(jsonPath("$.values[0].rating").value(4)).andExpect(jsonPath("$.values[0].certainty").value("CONFIRMED"))
                .andExpect(jsonPath("$.values[0].origin").value("WEB_EXTRACTED"))
                .andExpect(jsonPath("$.values[0].verificationStatus").value("CONFIRMED"));
        verifyValue(owner, id, valueId, "{\"disputed\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.values[0].rating").value(4)).andExpect(jsonPath("$.values[0].verificationStatus").value("DISPUTED"));
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select verification_status from option_values where id = ?", String.class, UUID.fromString(valueId))).isEqualTo("DISPUTED");
        resolve(owner, id, "ABANDONED", null);
        verifyValue(owner, id, valueId, "{\"rating\":5}").andExpect(status().isConflict());
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select rating from option_values where id = ?", Integer.class, UUID.fromString(valueId))).isEqualTo(4);
    }

    @Test
    void comparisonSettingsApplyOnlyToEarbudsDecisions() throws Exception {
        var owner = createOtherUser();
        var laptop = createTitled(owner, "노트북", "LAPTOP");
        mvc.perform(put("/api/v1/decisions/{id}/comparison", laptop.path("id").asText()).with(signedIn(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"expectedVersion":0,"settings":{"ancRequired":false,"focus":"가격","deferredOptionIds":[]}}
                        """))
                .andExpect(status().isUnprocessableEntity());
        org.assertj.core.api.Assertions.assertThat(read(owner, laptop.path("id").asText()).path("version").asLong()).isZero();
    }

    @Test
    void memoriesListOnlyTheOwnersRecentValidRecordsOfTheSameCategory() throws Exception {
        var owner = createOtherUser();
        var past = new java.util.ArrayList<UUID>();
        var resolutions = new java.util.ArrayList<String>();
        for (int i = 0; i < 4; i++) {
            var created = guided(owner, "EARBUDS", "과거 이어폰 " + i);
            var id = UUID.fromString(created.path("id").asText());
            jdbc.update("update decisions set context_notes = '개인 메모 " + i + "' where id = ?", id);
            var resolution = i % 2 == 0 ? resolve(owner, id, "CHOSEN", created.path("options").get(1).path("id").asText())
                    : resolve(owner, id, "ABANDONED", null);
            jdbc.update("update resolutions set created_at = ? where id = ?",
                    java.sql.Timestamp.from(Instant.parse("2026-03-01T00:00:00Z").plus(i, java.time.temporal.ChronoUnit.DAYS)),
                    UUID.fromString(resolution.path("id").asText()));
            past.add(id); resolutions.add(resolution.path("id").asText());
        }
        // 다른 제품군과 다른 소유자의 기록은 참고 대상이 아니다.
        var laptop = guided(owner, "LAPTOP", "노트북 기록");
        resolve(owner, laptop.path("id").asText(), "ABANDONED", null);
        var stranger = createOtherUser();
        var foreign = guided(stranger, "EARBUDS", "다른 사람 기록");
        resolve(stranger, foreign.path("id").asText(), "ABANDONED", null);
        // 원본 제목을 나중에 바꿔도 당시 고정본의 제목을 쓴다.
        jdbc.update("update decisions set title = '나중에 바뀐 제목' where id = ?", past.get(2));
        for (int i = 0; i < 3; i++) {
            mvc.perform(post("/api/v1/decisions/{id}/outcome-check-ins", past.get(2)).with(signedIn(owner)).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content("{\"satisfaction\":%d,\"expectationStatus\":\"MET\"}".formatted(i + 2)))
                    .andExpect(status().isCreated());
        }
        var current = guided(owner, "EARBUDS", "새 이어폰").path("id").asText();

        var memories = json(mvc.perform(get("/api/v1/decisions/{id}/memories", current).with(signedIn(owner))).andExpect(status().isOk()));
        org.assertj.core.api.Assertions.assertThat(memories).hasSize(3);
        org.assertj.core.api.Assertions.assertThat(topLevel(memories, "resolutionId"))
                .containsExactly(resolutions.get(3), resolutions.get(2), resolutions.get(1));
        var chosen = memories.get(1);
        org.assertj.core.api.Assertions.assertThat(chosen.path("decisionId").asText()).isEqualTo(past.get(2).toString());
        org.assertj.core.api.Assertions.assertThat(chosen.path("title").asText()).isEqualTo("과거 이어폰 2");
        org.assertj.core.api.Assertions.assertThat(chosen.path("kind").asText()).isEqualTo("CHOSEN");
        org.assertj.core.api.Assertions.assertThat(chosen.path("selectedName").asText()).isEqualTo("Beta");
        org.assertj.core.api.Assertions.assertThat(chosen.path("decidedAt").asText()).isEqualTo("2026-03-03T00:00:00Z");
        org.assertj.core.api.Assertions.assertThat(chosen.path("outcomes")).hasSize(2);
        org.assertj.core.api.Assertions.assertThat(chosen.path("outcomes").get(0).path("satisfaction").asInt()).isEqualTo(4);
        org.assertj.core.api.Assertions.assertThat(memories.get(0).path("selectedName").isNull()).isTrue();
        // 당시 Context의 메모는 응답(그리고 AI 해석 입력)에 넣지 않는다.
        memories.forEach(memory -> {
            org.assertj.core.api.Assertions.assertThat(memory.path("context").path("notes").isNull()).isTrue();
            org.assertj.core.api.Assertions.assertThat(memory.path("context").path("currency").asText()).isEqualTo("KRW");
        });
        org.assertj.core.api.Assertions.assertThat(memories.toString()).doesNotContain("개인 메모");

        // 보관은 제외 사유가 아니다. 활용 해제와 휴지통은 제외한다.
        retention(owner, past.get(3), read(owner, past.get(3)).path("version").asLong(), "ARCHIVE").andExpect(status().isOk());
        retention(owner, past.get(2), read(owner, past.get(2)).path("version").asLong(), "PERSONALIZATION_OFF").andExpect(status().isOk());
        mvc.perform(deleteRequest(past.get(1), read(owner, past.get(1)).path("version").asLong()).with(signedIn(owner)).with(csrf()))
                .andExpect(status().isNoContent());
        memories = json(mvc.perform(get("/api/v1/decisions/{id}/memories", current).with(signedIn(owner))).andExpect(status().isOk()));
        org.assertj.core.api.Assertions.assertThat(topLevel(memories, "resolutionId")).containsExactly(resolutions.get(3), resolutions.getFirst());

        mvc.perform(get("/api/v1/decisions/{id}/memories", current).with(signedIn(stranger))).andExpect(status().isNotFound());
        mvc.perform(deleteRequest(UUID.fromString(current), read(owner, current).path("version").asLong()).with(signedIn(owner)).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/decisions/{id}/memories", current).with(signedIn(owner))).andExpect(status().isNotFound());
    }

    @Test
    void memoriesExcludeARecordUnderCorrectionAndItsSupersededResolution() throws Exception {
        var owner = createOtherUser();
        var created = guided(owner, "EARBUDS", "정정할 기록");
        var source = created.path("id").asText();
        var first = resolve(owner, source, "CHOSEN", created.path("options").get(0).path("id").asText()).path("id").asText();
        var current = guided(owner, "EARBUDS", "현재 결정").path("id").asText();
        var url = "/api/v1/decisions/" + current + "/memories";

        startRevision(owner, source, "RECONSIDERATION");
        mvc.perform(get(url).with(signedIn(owner))).andExpect(jsonPath("$[*].resolutionId").value(org.hamcrest.Matchers.contains(first)));
        mvc.perform(post("/api/v1/decisions/{id}/revisions/cancel", source).with(signedIn(owner)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":" + read(owner, source).path("version") + "}")).andExpect(status().isOk());
        startRevision(owner, source, "CORRECTION");
        mvc.perform(get(url).with(signedIn(owner))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        var corrected = resolve(owner, source, "ABANDONED", null).path("id").asText();
        mvc.perform(get(url).with(signedIn(owner))).andExpect(jsonPath("$[*].resolutionId").value(org.hamcrest.Matchers.contains(corrected)));
    }

    private tools.jackson.databind.JsonNode laptopReadyForEvaluation(AppUserPrincipal owner, String firstOptionId, String secondOptionId) throws Exception {
        var created = createTitled(owner, "개발용 노트북", "LAPTOP");
        var options = mapper.createArrayNode();
        options.add(option(firstOptionId, "Option A"));
        options.add(option(secondOptionId, "Option B"));
        var criteria = (tools.jackson.databind.node.ArrayNode) created.get("criteria");
        for (var criterion : criteria) {
            if ("NUMERIC_UTILITY".equals(criterion.get("kind").asText())) {
                var node = (tools.jackson.databind.node.ObjectNode) criterion;
                if ("LOWER_BETTER".equals(criterion.get("direction").asText())) {
                    node.put("worstAnchor", 100).put("bestAnchor", 0);
                } else {
                    node.put("worstAnchor", 0).put("bestAnchor", 100);
                }
            }
        }
        var values = mapper.createArrayNode();
        for (var optionId : new String[]{firstOptionId, secondOptionId}) {
            for (var criterion : criteria) {
                var value = mapper.createObjectNode()
                        .put("optionId", optionId)
                        .put("criterionId", criterion.get("id").asText())
                        .put("certainty", optionId.equals(firstOptionId) ? "CONFIRMED" : "ESTIMATED");
                if ("NUMERIC_UTILITY".equals(criterion.get("kind").asText())) {
                    value.put("numericValue", optionId.equals(firstOptionId) ? 60 : 80);
                } else {
                    value.put("rating", optionId.equals(firstOptionId) ? 3 : 5);
                }
                values.add(value);
            }
        }
        var constraints = (tools.jackson.databind.node.ArrayNode) created.get("constraints");
        constraints.forEach(node -> ((tools.jackson.databind.node.ObjectNode) node).put("active", false));
        var draft = mapper.createObjectNode().put("expectedVersion", 0).put("title", "개발용 노트북");
        draft.set("context", created.get("context"));
        draft.set("options", options);
        draft.set("criteria", criteria);
        draft.set("values", values);
        draft.set("constraints", constraints);
        draft.set("constraintResults", mapper.createArrayNode());
        return json(saveDraft(owner, created.path("id").asText(), draft).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1)));
    }

    private org.springframework.test.web.servlet.ResultActions evaluate(AppUserPrincipal owner, String id, String body) throws Exception {
        return mvc.perform(post("/api/v1/decisions/{id}/evaluations", id).with(signedIn(owner)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private long evaluationRows(String decisionId) {
        return jdbc.queryForObject("select count(*) from evaluations where decision_id = ?", Long.class, UUID.fromString(decisionId));
    }

    @Test
    void evaluationRequiresLatestCompleteDraftAndExplicitConsent() throws Exception {
        var owner = createOtherUser();
        var ready = laptopReadyForEvaluation(owner, UUID.randomUUID().toString(), UUID.randomUUID().toString());
        var id = ready.path("id").asText();
        evaluate(owner, id, "{\"expectedVersion\":0,\"includeLlm\":false,\"aiConsent\":false}").andExpect(status().isConflict());
        evaluate(owner, id, "{\"expectedVersion\":1,\"includeLlm\":true,\"aiConsent\":false}").andExpect(status().isBadRequest());
        org.assertj.core.api.Assertions.assertThat(evaluationRows(id)).isZero();
        // 한 후보의 활성 기준 값이 빠지면 평가를 만들지 않는다.
        var missing = draftOf(ready);
        var values = (tools.jackson.databind.node.ArrayNode) missing.get("values");
        var removedCriterion = values.get(values.size() - 1).path("criterionId").asText();
        values.remove(values.size() - 1);
        saveDraft(owner, id, missing).andExpect(status().isOk());
        var criterionName = java.util.stream.StreamSupport.stream(ready.path("criteria").spliterator(), false)
                .filter(c -> c.path("id").asText().equals(removedCriterion)).findFirst().orElseThrow().path("name").asText();
        evaluate(owner, id, "{\"expectedVersion\":2,\"includeLlm\":false,\"aiConsent\":false}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.violations").value(org.hamcrest.Matchers.hasItem("Option 'Option B'의 Criterion '%s' 값이 필요합니다.".formatted(criterionName))));
        org.assertj.core.api.Assertions.assertThat(evaluationRows(id)).isZero();
    }

    @Test
    void activeMaximumBudgetPassesAtTheThresholdAndBlocksWhenUnknown() throws Exception {
        var owner = createOtherUser();
        var first = UUID.randomUUID().toString();
        var second = UUID.randomUUID().toString();
        var ready = laptopReadyForEvaluation(owner, first, second);
        var id = ready.path("id").asText();
        var withBudget = draftOf(ready);
        for (var constraint : withBudget.withArray("constraints")) {
            if ("최대 예산".equals(constraint.path("name").asText())) ((tools.jackson.databind.node.ObjectNode) constraint).put("active", true).put("threshold", 60);
        }
        // Option A 가격 60 = threshold(통과), Option B 가격 80(초과). B의 점수가 더 높아도 추천에서 제외한다.
        saveDraft(owner, id, withBudget).andExpect(status().isOk());
        var body = "{\"expectedVersion\":2,\"includeLlm\":false,\"aiConsent\":false}";
        var firstRun = json(evaluate(owner, id, body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.algorithmResult.recommendedOptionId").value(first))
                .andExpect(jsonPath("$.algorithmResult.options[0].feasible").value(true))
                .andExpect(jsonPath("$.algorithmResult.options[0].failedConstraints.length()").value(0))
                .andExpect(jsonPath("$.algorithmResult.options[1].feasible").value(false))
                .andExpect(jsonPath("$.algorithmResult.options[1].failedConstraints").value(org.hamcrest.Matchers.contains("최대 예산"))));
        // 같은 draft를 다시 평가하면 같은 입력 hash와 결과로 새 평가를 만든다.
        var secondRun = json(evaluate(owner, id, body).andExpect(status().isCreated()));
        org.assertj.core.api.Assertions.assertThat(secondRun.path("id").asText()).isNotEqualTo(firstRun.path("id").asText());
        org.assertj.core.api.Assertions.assertThat(secondRun.path("inputHash").asText()).isEqualTo(firstRun.path("inputHash").asText());
        org.assertj.core.api.Assertions.assertThat(secondRun.path("algorithmResult")).isEqualTo(firstRun.path("algorithmResult"));
        // 활성 numeric constraint의 값이 없으면 UNKNOWN이므로 평가를 막는다.
        var unknown = draftOf(read(owner, id));
        var priceId = java.util.stream.StreamSupport.stream(ready.path("criteria").spliterator(), false)
                .filter(c -> c.path("name").asText().equals("가격")).findFirst().orElseThrow().path("id").asText();
        for (var value : unknown.withArray("values")) {
            if (value.path("optionId").asText().equals(second) && value.path("criterionId").asText().equals(priceId)) {
                ((tools.jackson.databind.node.ObjectNode) value).putNull("numericValue");
            }
        }
        saveDraft(owner, id, unknown).andExpect(status().isOk());
        evaluate(owner, id, "{\"expectedVersion\":3,\"includeLlm\":false,\"aiConsent\":false}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.violations").value(org.hamcrest.Matchers.hasItem("Option 'Option B'의 Constraint '최대 예산' 상태를 확인해야 합니다.")));
        org.assertj.core.api.Assertions.assertThat(evaluationRows(id)).isEqualTo(2);
    }

    @Test
    void storedEvaluationIsImmutableAndScopedToItsDecision() throws Exception {
        var owner = createOtherUser();
        var ready = laptopReadyForEvaluation(owner, UUID.randomUUID().toString(), UUID.randomUUID().toString());
        var id = ready.path("id").asText();
        var created = json(evaluate(owner, id, "{\"expectedVersion\":1,\"includeLlm\":false,\"aiConsent\":false}").andExpect(status().isCreated()));
        var evaluationId = created.path("id").asText();
        var changed = draftOf(ready);
        for (var value : changed.withArray("values")) {
            if (value.has("rating") && !value.path("rating").isNull()) ((tools.jackson.databind.node.ObjectNode) value).put("rating", 1);
        }
        saveDraft(owner, id, changed).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        var stored = json(mvc.perform(get("/api/v1/decisions/{id}/evaluations/{evaluation}", id, evaluationId).with(signedIn(owner)))
                .andExpect(status().isOk()));
        org.assertj.core.api.Assertions.assertThat(stored.path("decisionVersion").asLong()).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(stored.path("inputHash")).isEqualTo(created.path("inputHash"));
        org.assertj.core.api.Assertions.assertThat(stored.path("algorithmResult")).isEqualTo(created.path("algorithmResult"));
        // 같은 소유자라도 다른 결정의 경로로는 평가를 조회할 수 없다.
        var otherDecision = createTitled(owner, "다른 결정", "LAPTOP").path("id").asText();
        mvc.perform(get("/api/v1/decisions/{id}/evaluations/{evaluation}", otherDecision, evaluationId).with(signedIn(owner)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/decisions/{id}/evaluations/{evaluation}/llm-retries", id, evaluationId).with(signedIn(owner)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"aiConsent\":false,\"sensitiveDataAcknowledged\":true}"))
                .andExpect(status().isBadRequest());
        // AI가 꺼져 있어도 동의한 LLM 요청은 algorithm 결과를 유지한 채 실패로 기록한다.
        evaluate(owner, id, "{\"expectedVersion\":2,\"includeLlm\":true,\"aiConsent\":true,\"sensitiveDataAcknowledged\":true}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.llmStatus").value("FAILED"))
                .andExpect(jsonPath("$.llmError").value("AI가 비활성화되어 있습니다."))
                .andExpect(jsonPath("$.algorithmResult.options.length()").value(2));
    }

    private List<String> topLevel(tools.jackson.databind.JsonNode array, String field) {
        return java.util.stream.StreamSupport.stream(array.spliterator(), false).map(item -> item.path(field).asText()).toList();
    }

    private tools.jackson.databind.JsonNode createTitled(AppUserPrincipal owner, String title, String template) throws Exception {
        return json(mvc.perform(post("/api/v1/decisions").with(signedIn(owner)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(mapper.createObjectNode().put("title", title).put("templateKey", template))))
                .andExpect(status().isCreated()));
    }

    /** 후보 Alpha·Beta를 가진 직접 추가 결정을 만든다. */
    private tools.jackson.databind.JsonNode guided(AppUserPrincipal owner, String template, String intent) throws Exception {
        return json(mvc.perform(post("/api/v1/decisions").with(signedIn(owner)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                {"intentText":"%s", "templateKey":"%s", "webConsent":false,
                 "selectedSources":[{"url":"https://example.com/alpha", "name":"Alpha"},
                                    {"url":"https://example.com/beta", "name":"Beta"}]}
                """.formatted(intent, template))).andExpect(status().isCreated()));
    }

    private tools.jackson.databind.JsonNode read(AppUserPrincipal owner, Object id) throws Exception {
        return json(mvc.perform(get("/api/v1/decisions/{id}", id).with(signedIn(owner))).andExpect(status().isOk()));
    }

    private tools.jackson.databind.JsonNode resolve(AppUserPrincipal owner, Object id, String kind, String option) throws Exception {
        var body = mapper.createObjectNode().put("kind", kind).put("rationale", "기록 " + kind)
                .put("expectedVersion", read(owner, id).path("version").asLong());
        if (option != null) body.put("selectedOptionId", option);
        return json(mvc.perform(post("/api/v1/decisions/{id}/resolutions", id).with(signedIn(owner)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andExpect(status().isCreated()));
    }

    private void startRevision(AppUserPrincipal owner, String id, String mode) throws Exception {
        mvc.perform(post("/api/v1/decisions/{id}/revisions", id).with(signedIn(owner)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"%s\",\"expectedVersion\":%d,\"notPurchased\":true}".formatted(mode, read(owner, id).path("version").asLong())))
                .andExpect(status().isOk());
    }

    /** 응답의 편집 가능한 필드와 version으로 PUT /draft 본문을 만든다. */
    private tools.jackson.databind.node.ObjectNode draftOf(tools.jackson.databind.JsonNode decision) {
        var draft = mapper.createObjectNode();
        for (var field : List.of("title", "context", "options", "criteria", "values", "constraints", "constraintResults"))
            draft.set(field, decision.path(field).deepCopy());
        return draft.put("expectedVersion", decision.path("version").asLong());
    }

    private org.springframework.test.web.servlet.ResultActions saveDraft(AppUserPrincipal owner, String id, tools.jackson.databind.JsonNode draft) throws Exception {
        return mvc.perform(put("/api/v1/decisions/{id}/draft", id).with(signedIn(owner)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(draft)));
    }

    private org.springframework.test.web.servlet.ResultActions verifyValue(AppUserPrincipal owner, String id, String valueId, String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/decisions/{id}/values/{value}/verification", id, valueId)
                .with(signedIn(owner)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private tools.jackson.databind.JsonNode createDirect(AppUserPrincipal owner, String title) throws Exception {
        return mapper.readTree(mvc.perform(post("/api/v1/decisions").with(signedIn(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(directBody(title)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private String directBody(String title) {
        return """
                {"title":%s, "intentText":"  하 출퇴근용   무선 이어폰 ", "templateKey":"EARBUDS", "webConsent":false,
                 "selectedSources":[{"url":"https://example.com/buds", "name":"Buds Pro"}]}
                """.formatted(title);
    }

    private tools.jackson.databind.node.ObjectNode option(String id, String name) {
        return mapper.createObjectNode().put("id", id).put("name", name);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor signedIn() {
        return signedIn(TEST_USER);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor signedIn(AppUserPrincipal principal) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    private AppUserPrincipal createOtherUser() {
        var id = UUID.randomUUID();
        var principal = new AppUserPrincipal(id, "other-" + id + "@example.com", "Other");
        users.save(new ApplicationUser(
                id, principal.email(), principal.email().toLowerCase(), principal.displayName(), Instant.now()));
        return principal;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestSecurityConfiguration {
        @Bean
        SecurityFilterChain testSecurity(HttpSecurity http) throws Exception {
            SecurityConfiguration.configureCsrf(http);
            http.authorizeHttpRequests(authorize -> authorize
                            .requestMatchers("/api/openapi", "/actuator/health", "/actuator/info").permitAll()
                            .anyRequest().authenticated())
                    .exceptionHandling(exceptions -> exceptions.defaultAuthenticationEntryPointFor(
                            new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                            request -> request.getRequestURI().startsWith("/api/")));
            return http.build();
        }
    }
}
