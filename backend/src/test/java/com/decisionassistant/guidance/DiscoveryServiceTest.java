package com.decisionassistant.guidance;

import com.decisionassistant.ai.AiDataPolicy;
import com.decisionassistant.ai.AiProperties;
import com.decisionassistant.common.ConflictException;
import com.decisionassistant.common.InvalidDecisionException;
import com.decisionassistant.common.NotFoundException;
import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionTypes;
import com.decisionassistant.lookup.SearchProperties;
import com.decisionassistant.template.IntakeTemplates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static com.decisionassistant.decision.DecisionTypes.TemplateKey.*;
import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DiscoveryServiceTest {
    private final ProductDiscoveryRepository runs = mock(ProductDiscoveryRepository.class);
    private final CatalogDiscovery catalogDiscovery = mock(CatalogDiscovery.class);
    private final Decision decision = new Decision(UUID.randomUUID(), "비교", EARBUDS, "earbuds-v1", Instant.now());

    private DiscoveryService service(boolean search, boolean web, boolean ai, boolean catalog) {
        var properties = new AiProperties(ai, "gemini", "fixture-model", Duration.ofSeconds(5));
        return new DiscoveryService(runs, new IntakeTemplates(), new SearchProperties(search, "fixture", 1000),
                new WebProperties(web, "https://api.example", "fixture", Duration.ofSeconds(5)), properties, new AiDataPolicy(properties),
                new CatalogProperties(catalog, false, "fixture", 1), catalogDiscovery);
    }
    private DiscoveryService service() { return service(true, true, true, true); }
    private static DiscoveryRequest external(List<String> uses, String compatibility, Map<String, String> requirements) {
        return new DiscoveryRequest("intake-v2", null, uses, new BigDecimal("200000"), compatibility, true, true, true, true, requirements);
    }
    private static DiscoveryRequest consents(Boolean search, Boolean collection, Boolean ai, Boolean sensitive) {
        return new DiscoveryRequest("intake-v2", null, List.of(), null, null, search, collection, ai, sensitive, Map.of());
    }
    private static DiscoveryRequest catalog(Boolean search, Boolean collection, Boolean ai) {
        return new DiscoveryRequest(CatalogProperties.TEMPLATE, null, List.of(), new BigDecimal("100000"), null, search, collection, ai, false, Map.of());
    }

    @Test void acceptsCompleteConsentAndTemplateSelections() {
        var template = service().validate(EARBUDS, external(List.of("출퇴근", "운동", "통화", "음악"), "멀티포인트", Map.of("anc", "required")));
        assertThat(template.version()).isEqualTo("intake-v2");
        assertThat(template.key()).isEqualTo(EARBUDS);
    }

    @Test void rejectsSelectionsOutsideTheTemplateBeforeConsentAndConfigurationChecks() {
        var disabled = service(false, false, false, false);
        var invalid = new ArrayList<DiscoveryRequest>();
        invalid.add(external(List.of("출퇴근", "운동", "통화", "음악", "출퇴근"), null, Map.of()));
        invalid.add(external(Arrays.asList("출퇴근", null), null, Map.of()));
        invalid.add(external(List.of("게임"), null, Map.of()));
        invalid.add(external(List.of(), "Windows", Map.of()));
        invalid.add(external(List.of(), null, Map.of("memory", "16")));
        invalid.add(external(List.of(), null, Map.of("anc", "yes")));
        invalid.add(new DiscoveryRequest("intake-v1", null, List.of(), null, null, true, true, true, true, Map.of("anc", "required")));
        for (var request : invalid)
            assertThatThrownBy(() -> disabled.validate(EARBUDS, request)).as(request.toString()).isInstanceOf(InvalidDecisionException.class);
        assertThatThrownBy(() -> service().validate(EARBUDS, new DiscoveryRequest("intake-v0", null, List.of(), null, null, true, true, true, true, Map.of())))
                .isInstanceOf(InvalidDecisionException.class);
    }

    @Test void everyExternalConsentMustBeExplicitlyTrue() {
        var service = service();
        for (var request : List.of(consents(false, true, true, true), consents(true, false, true, true), consents(true, true, false, true),
                consents(true, true, true, false), consents(null, true, true, true), consents(true, null, true, true),
                consents(true, true, null, true), consents(true, true, true, null)))
            assertThatThrownBy(() -> service.validate(EARBUDS, request)).as(request.toString())
                    .isInstanceOf(InvalidDecisionException.class);
        assertThat(service.validate(EARBUDS, consents(true, true, true, true))).isNotNull();
    }

    @ParameterizedTest @ValueSource(strings = {"search", "web", "ai"})
    void disabledProviderBlocksExternalRecommendation(String disabled) {
        var service = service(!disabled.equals("search"), !disabled.equals("web"), !disabled.equals("ai"), true);
        assertThatThrownBy(() -> service.validate(EARBUDS, consents(true, true, true, true))).isInstanceOf(ConflictException.class);
    }

    @Test void catalogRouteNeedsNoExternalProviderButRefusesExternalConsentAndDisabledCatalog() {
        var offline = service(false, false, false, true);
        assertThat(offline.validate(EARBUDS, catalog(false, false, false)).version()).isEqualTo(CatalogProperties.TEMPLATE);
        for (var request : List.of(catalog(true, false, false), catalog(false, true, false), catalog(false, false, true)))
            assertThatThrownBy(() -> offline.validate(EARBUDS, request)).isInstanceOf(InvalidDecisionException.class);
        assertThatThrownBy(() -> service(true, true, true, false).validate(EARBUDS, catalog(false, false, false))).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> offline.validate(LAPTOP, catalog(false, false, false))).isInstanceOf(InvalidDecisionException.class);
    }

    @Test void startPopulatesOnlyCatalogRunsImmediately() {
        when(runs.save(any())).thenAnswer(call -> call.getArgument(0));
        service().start(decision, external(List.of(), null, Map.of()));
        verifyNoInteractions(catalogDiscovery);
        service().start(decision, catalog(false, false, false));
        verify(catalogDiscovery).populate(eq(decision), any());
        verify(runs, times(2)).save(any());
    }

    private ProductDiscovery stored(DiscoveryRequest request, ProductDiscovery.Status status) {
        var run = new ProductDiscovery(decision.id(), request);
        if (status != ProductDiscovery.Status.PENDING) run.running();
        if (status != ProductDiscovery.Status.PENDING && status != ProductDiscovery.Status.RUNNING) run.finish(status, status == ProductDiscovery.Status.SUCCEEDED ? null : "fixture-error");
        when(runs.lockById(decision.id())).thenReturn(Optional.of(run));
        return run;
    }

    @Test void retryAndRefreshRequireAnExistingRunAndCurrentVersion() {
        when(runs.lockById(decision.id())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service().retry(decision, 0)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service().refresh(decision, 0)).isInstanceOf(NotFoundException.class);
        var run = stored(external(List.of(), null, Map.of()), ProductDiscovery.Status.FAILED);
        var execution = run.executionId();
        assertThatThrownBy(() -> service().retry(decision, run.version() + 1)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service().refresh(decision, run.version() + 1)).isInstanceOf(ConflictException.class);
        assertThat(run.status()).isEqualTo(ProductDiscovery.Status.FAILED);
        assertThat(run.executionId()).isEqualTo(execution);
    }

    @ParameterizedTest @EnumSource(ProductDiscovery.Status.class)
    void retryIsOnlyForFailedOrPartialAndKeepsGeneration(ProductDiscovery.Status status) {
        var run = stored(external(List.of(), null, Map.of()), status);
        var execution = run.executionId();
        if (status == ProductDiscovery.Status.FAILED || status == ProductDiscovery.Status.PARTIAL) {
            service().retry(decision, run.version());
            assertThat(run.status()).isEqualTo(ProductDiscovery.Status.PENDING);
            assertThat(run.generation()).isZero();
            assertThat(run.error()).isNull();
            assertThat(run.executionId()).isNotEqualTo(execution);
            verify(runs).flush();
        } else {
            assertThatThrownBy(() -> service().retry(decision, run.version())).isInstanceOf(ConflictException.class);
            assertThat(run.status()).isEqualTo(status);
            assertThat(run.executionId()).isEqualTo(execution);
        }
        verifyNoInteractions(catalogDiscovery);
    }

    @ParameterizedTest @EnumSource(ProductDiscovery.Status.class)
    void refreshCreatesANewGenerationOnlyWhenNoExecutionIsInProgress(ProductDiscovery.Status status) {
        var run = stored(external(List.of(), null, Map.of()), status);
        var execution = run.executionId();
        if (status == ProductDiscovery.Status.PENDING || status == ProductDiscovery.Status.RUNNING) {
            assertThatThrownBy(() -> service().refresh(decision, run.version())).isInstanceOf(ConflictException.class);
            assertThat(run.generation()).isZero();
            assertThat(run.status()).isEqualTo(status);
        } else {
            service().refresh(decision, run.version());
            assertThat(run.generation()).isEqualTo(1);
            assertThat(run.status()).isEqualTo(ProductDiscovery.Status.PENDING);
            assertThat(run.executionId()).isNotEqualTo(execution);
            assertThat(run.history()).singleElement().satisfies(round -> {
                assertThat(round.generation()).isZero();
                assertThat(round.status()).isEqualTo(status.name());
            });
        }
    }

    @Test void retryAndRefreshRevalidateStoredConditionsBeforeChangingState() {
        var run = stored(external(List.of(), null, Map.of()), ProductDiscovery.Status.FAILED);
        var execution = run.executionId();
        var disabled = service(false, true, true, true);
        assertThatThrownBy(() -> disabled.retry(decision, run.version())).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> disabled.refresh(decision, run.version())).isInstanceOf(ConflictException.class);
        assertThat(run.status()).isEqualTo(ProductDiscovery.Status.FAILED);
        assertThat(run.generation()).isZero();
        assertThat(run.executionId()).isEqualTo(execution);
        verify(runs, never()).flush();
    }

    @Test void catalogRetryAndRefreshRepopulateSynchronously() {
        var run = stored(catalog(false, false, false), ProductDiscovery.Status.FAILED);
        service().retry(decision, run.version());
        verify(catalogDiscovery).populate(decision, run);
        var succeeded = stored(catalog(false, false, false), ProductDiscovery.Status.SUCCEEDED);
        service().refresh(decision, succeeded.version());
        verify(catalogDiscovery).populate(decision, succeeded);
        assertThat(succeeded.generation()).isEqualTo(1);
    }
}
