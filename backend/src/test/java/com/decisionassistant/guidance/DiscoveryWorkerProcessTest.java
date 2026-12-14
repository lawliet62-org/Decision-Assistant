package com.decisionassistant.guidance;

import com.decisionassistant.ai.*;
import com.decisionassistant.decision.*;
import com.decisionassistant.lookup.LookupException;
import com.decisionassistant.lookup.ProductLookupService;
import com.decisionassistant.lookup.SearchProperties;
import com.decisionassistant.template.IntakeTemplates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Callable;
import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** worker의 상태 전이와 외부 호출 경계를 저장소·provider 대역으로 검증한다. */
class DiscoveryWorkerProcessTest {
    private static final AiProperties AI = new AiProperties(true, "gemini", "fixture-model", Duration.ofSeconds(5));

    private static DiscoveryRequest request(Map<String, String> requirements, boolean searchConsent) {
        return new DiscoveryRequest("intake-v2", null, List.of("출퇴근"), new BigDecimal("200000"), null,
                searchConsent, true, true, true, requirements);
    }
    private static String url(String name) { return "https://qcystore.co.kr/product/" + name.toLowerCase(Locale.ROOT).replace(' ', '-') + "/" + (int) name.charAt(name.length() - 1) + "/"; }
    private static SourcePage page(String name, String price) {
        var offer = new OfficialOffer(url(name), "QCY 공식몰", new BigDecimal(price), "KRW", null, Instant.now(), "판매가", OfficialStorePolicy.VERSION);
        return new SourcePage(url(name), name, "# " + name + "\n판매가 " + price + "원", Instant.now(),
                new OfficialProduct(name, "qcy-kr:" + name, offer, "", "판매가 " + price + "원"), List.of());
    }
    private static WebSearchProvider.SearchResult result(String name) { return new WebSearchProvider.SearchResult(name, url(name), ""); }
    private static ProposedProduct proposed(String name) { return new ProposedProduct(name, url(name), name, List.of()); }

    private final class Fixture {
        final ProductDiscoveryRepository runs = mock(ProductDiscoveryRepository.class);
        final DecisionRepository decisions = mock(DecisionRepository.class);
        final CandidateSuggestionRepository candidates = mock(CandidateSuggestionRepository.class);
        final ProductLookupService search = mock(ProductLookupService.class);
        final DiscoveryPageCollector collector = mock(DiscoveryPageCollector.class);
        final ProductDiscoverer ai = mock(ProductDiscoverer.class);
        final AiCallExecutor executor = mock(AiCallExecutor.class);
        final Decision decision = new Decision(UUID.randomUUID(), "이어폰 비교", DecisionTypes.TemplateKey.EARBUDS, "earbuds-v1", Instant.now());
        final List<CandidateSuggestion> stored = new ArrayList<>();
        ProductDiscovery run;
        DiscoveryWorker worker;

        Fixture() { this(request(Map.of(), true), true, true); }
        @SuppressWarnings("unchecked")
        Fixture(DiscoveryRequest conditions, boolean aiAvailable, boolean searchConfigured) {
            run = new ProductDiscovery(decision.id(), conditions);
            when(runs.claimNext()).thenReturn(Optional.of(run)).thenReturn(Optional.empty());
            when(runs.findById(decision.id())).thenAnswer(call -> Optional.of(run));
            when(decisions.findById(decision.id())).thenReturn(Optional.of(decision));
            when(decisions.lockByIdAndOwner(decision.id(), decision.ownerUserId())).thenReturn(Optional.of(decision));
            when(candidates.findByDecisionIdOrderByCreatedAtAsc(decision.id())).thenAnswer(call -> List.copyOf(stored));
            when(candidates.save(any())).thenAnswer(call -> { stored.add(call.getArgument(0)); return call.getArgument(0); });
            try {
                when(executor.call(any())).thenAnswer(call -> ((Callable<?>) call.getArgument(0)).call());
            } catch (Exception impossible) { throw new IllegalStateException(impossible); }
            var provider = (ObjectProvider<ProductDiscoverer>) mock(ObjectProvider.class);
            when(provider.getIfAvailable()).thenReturn(aiAvailable ? ai : null);
            var templates = new IntakeTemplates();
            var service = new DiscoveryService(runs, templates, new SearchProperties(searchConfigured, "fixture", 1000),
                    new WebProperties(true, "https://api.example", "fixture", Duration.ofSeconds(5)), AI, new AiDataPolicy(AI),
                    new CatalogProperties(false, false, "fixture", 1), mock(CatalogDiscovery.class));
            worker = new DiscoveryWorker(runs, decisions, candidates, search, collector, provider, executor, AI, service, templates,
                    mock(PlatformTransactionManager.class));
        }
        void searchReturns(String... names) {
            when(search.lookupForOwner(anyString(), eq(decision.ownerUserId()))).thenReturn(Arrays.stream(names).map(DiscoveryWorkerProcessTest::result).toList());
        }
        void collects(List<SourcePage> pages, List<DiscoveryFailure> failures) {
            when(collector.collect(eq(decision.id()), anyList(), anyList(), anyList())).thenReturn(new DiscoveryPageCollector.Result(pages, failures));
        }
        void proposes(String... names) {
            when(ai.discover(any())).thenReturn(new AiContracts.AiResult<>(new DiscoveryProposal(Arrays.stream(names).map(DiscoveryWorkerProcessTest::proposed).toList()), 10, 5));
        }
        /** 첫 추천을 완료하고 다른 제품 찾기로 generation 1을 대기시킨다. */
        void refreshed(CandidateSuggestion... previous) {
            run.running(); run.finish(ProductDiscovery.Status.SUCCEEDED, null); run.displayCurrentGeneration(); run.refresh();
            stored.addAll(List.of(previous));
        }
        CandidateSuggestion previous(String name, int generation) {
            var candidate = new CandidateSuggestion(decision.id(), name, url(name), "이전 설명", PROMPT_VERSION, Instant.now());
            candidate.officialProduct(page(name, "100000").officialProduct());
            candidate.discovered(List.of());
            candidate.generation(generation);
            return candidate;
        }
    }

    @ParameterizedTest @ValueSource(strings = {"CHOSEN", "TRASHED"})
    void closedOrTrashedDecisionFailsAtClaimWithoutExternalCalls(String state) {
        var f = new Fixture();
        if (state.equals("TRASHED")) f.decision.trash(Instant.now()); else f.decision.resolve(DecisionTypes.DecisionStatus.CHOSEN, Instant.now());
        f.worker.processNext();
        assertThat(f.run.status()).isEqualTo(ProductDiscovery.Status.FAILED);
        assertThat(f.run.error()).isEqualTo("종료된 비교입니다.");
        verifyNoInteractions(f.search, f.collector, f.ai);
    }

    @ParameterizedTest @ValueSource(strings = {"consentRevoked", "invalidMinimum", "searchDisabled", "aiMissing"})
    void storedConditionsAreRevalidatedBeforeAnyProviderCall(String scenario) {
        var f = switch (scenario) {
            case "consentRevoked" -> new Fixture(request(Map.of(), false), true, true);
            case "invalidMinimum" -> new Fixture(request(Map.of("memory", "16"), true), true, true);
            case "searchDisabled" -> new Fixture(request(Map.of(), true), true, false);
            default -> new Fixture(request(Map.of(), true), false, true);
        };
        f.worker.processNext();
        assertThat(f.run.status()).isEqualTo(ProductDiscovery.Status.FAILED);
        assertThat(f.run.error()).isEqualTo(DiscoveryFailure.Code.CONFIGURATION_UNAVAILABLE.message());
        verifyNoInteractions(f.search, f.collector, f.ai, f.executor);
    }

    @Test void claimMarksRunningExecutionsOlderThanFifteenMinutesAsInterrupted() {
        var f = new Fixture();
        f.searchReturns();
        var before = Instant.now();
        f.worker.processNext();
        var captor = ArgumentCaptor.forClass(Instant.class);
        verify(f.runs).failInterrupted(captor.capture());
        assertThat(captor.getValue()).isBetween(before.minus(Duration.ofMinutes(15)).minusSeconds(1), Instant.now().minus(Duration.ofMinutes(15)));
    }

    @Test void deletedOrForeignDecisionStopsBeforeSearchProviderAndKeepsRunUntouched() {
        var f = new Fixture();
        when(f.decisions.lockByIdAndOwner(f.decision.id(), f.decision.ownerUserId())).thenReturn(Optional.empty());
        f.worker.processNext();
        verifyNoInteractions(f.search, f.collector, f.ai);
        assertThat(f.run.status()).isNotIn(ProductDiscovery.Status.SUCCEEDED, ProductDiscovery.Status.PARTIAL);
        assertThat(f.run.error()).isNull();
    }

    @Test void newerExecutionDuringSearchIsNeitherCollectedNorOverwritten() {
        var f = new Fixture();
        when(f.search.lookupForOwner(anyString(), any())).thenAnswer(call -> { f.run.pending(); return List.of(result("Buds A")); });
        f.worker.processNext();
        assertThat(f.run.status()).isEqualTo(ProductDiscovery.Status.PENDING);
        assertThat(f.run.error()).isNull();
        verifyNoInteractions(f.collector, f.ai);
    }

    @Test void searchFailureIsRecordedAndProviderIsCalledOnce() {
        var f = new Fixture();
        when(f.search.lookupForOwner(anyString(), any())).thenThrow(new LookupException(429, "SEARCH_MONTHLY_LIMIT", "fixture"));
        f.worker.processNext();
        assertThat(f.run.status()).isEqualTo(ProductDiscovery.Status.FAILED);
        assertThat(f.run.error()).isEqualTo(DiscoveryFailure.Code.SEARCH_MONTHLY_LIMIT.message());
        verify(f.search, times(1)).lookupForOwner(anyString(), any());
        verifyNoInteractions(f.collector, f.ai);
    }

    @Test void refreshExcludesOnlyEarlierGenerationsBeforeCollection() {
        var f = new Fixture();
        f.refreshed(f.previous("Buds A", 0));
        f.searchReturns("Buds A");
        f.worker.processNext();
        assertThat(f.run.status()).isEqualTo(ProductDiscovery.Status.SUCCEEDED);
        assertThat(f.run.emptyReason()).isEqualTo("NO_NEW_PRODUCTS");
        assertThat(f.run.displayedGeneration()).isZero();
        verifyNoInteractions(f.collector, f.ai);

        var retry = new Fixture();
        retry.refreshed(retry.previous("Buds A", 1));
        retry.searchReturns("Buds A");
        retry.collects(List.of(), List.of(new DiscoveryFailure(DiscoveryFailure.Stage.COLLECTION, DiscoveryFailure.Code.COLLECTION_TIMEOUT)));
        retry.worker.processNext();
        verify(retry.collector).collect(eq(retry.decision.id()), eq(List.of(result("Buds A"))), anyList(), anyList());
        assertThat(retry.run.status()).isEqualTo(ProductDiscovery.Status.FAILED);
        assertThat(retry.run.error()).isEqualTo(DiscoveryFailure.Code.COLLECTION_TIMEOUT.message());
        verifyNoInteractions(retry.ai);
    }

    @Test void collectedPreviousProductsYieldNoNewProductsAndPartialWhenSomePagesFailed() {
        for (var partial : List.of(false, true)) {
            var f = new Fixture();
            var old = f.previous("Buds A", 0);
            f.refreshed(old);
            f.searchReturns("Buds Z");
            // 다른 URL로 검색됐지만 같은 공식 상품 식별자를 가진 페이지다.
            var same = page("Buds A", "90000");
            var moved = new SourcePage(url("Buds Z"), same.title(), same.excerpt(), same.fetchedAt(), same.officialProduct(), List.of());
            f.collects(List.of(moved), partial ? List.of(new DiscoveryFailure(DiscoveryFailure.Stage.COLLECTION, DiscoveryFailure.Code.COLLECTION_FAILED)) : List.of());
            f.worker.processNext();
            assertThat(f.run.emptyReason()).isEqualTo("NO_NEW_PRODUCTS");
            assertThat(f.run.status()).isEqualTo(partial ? ProductDiscovery.Status.PARTIAL : ProductDiscovery.Status.SUCCEEDED);
            assertThat(f.run.error()).isEqualTo(partial ? "일부 페이지를 가져오지 못했습니다. 다시 시도할 수 있습니다." : null);
            assertThat(f.run.displayedGeneration()).isZero();
            verifyNoInteractions(f.ai);
        }
    }

    @Test void pagesWithoutVerifiedOfferNeverReachAi() {
        var f = new Fixture();
        f.searchReturns("Buds A");
        f.collects(List.of(new SourcePage(url("Buds A"), "Buds A", "# Buds A", Instant.now())), List.of());
        f.worker.processNext();
        assertThat(f.run.status()).isEqualTo(ProductDiscovery.Status.SUCCEEDED);
        assertThat(f.run.emptyReason()).isEqualTo("NO_VERIFIED_OFFERS");
        verifyNoInteractions(f.ai);
    }

    @Test void unverifiedAiProposalFailsWithoutReplacingDisplayedGeneration() {
        var f = new Fixture();
        f.refreshed(f.previous("Buds A", 0));
        f.searchReturns("Buds B");
        f.collects(List.of(page("Buds B", "100000")), List.of());
        f.proposes("Buds Invented");
        f.worker.processNext();
        assertThat(f.run.status()).isEqualTo(ProductDiscovery.Status.FAILED);
        assertThat(f.run.error()).isEqualTo(DiscoveryFailure.Code.EVIDENCE_INSUFFICIENT.message());
        assertThat(f.run.displayedGeneration()).isZero();
        assertThat(f.run.generation()).isEqualTo(1);
        verify(f.candidates, never()).save(any());
        verify(f.ai, times(1)).discover(any());
    }

    @Test void successfulRefreshSavesNewGenerationAndReplacesDisplayedList() {
        var f = new Fixture();
        f.refreshed(f.previous("Buds A", 0));
        f.searchReturns("Buds B", "Buds C");
        f.collects(List.of(page("Buds C", "150000"), page("Buds B", "100000")), List.of());
        f.proposes("Buds C", "Buds B");
        f.worker.processNext();
        assertThat(f.run.status()).isEqualTo(ProductDiscovery.Status.SUCCEEDED);
        assertThat(f.run.displayedGeneration()).isEqualTo(1);
        assertThat(f.run.history()).extracting(ProductDiscovery.Round::generation).containsExactly(0, 1);
        var saved = f.stored.subList(1, f.stored.size());
        assertThat(saved).extracting(CandidateSuggestion::name).containsExactly("Buds B", "Buds C");
        assertThat(saved).allSatisfy(item -> {
            assertThat(item.generation()).isEqualTo(1);
            assertThat(item.status()).isEqualTo(CandidateSuggestion.Status.PROPOSED);
            assertThat(item.optionId()).isNull();
            assertThat(item.facts().getFirst().name()).isEqualTo("가격");
        });
        assertThat(saved.getFirst().reason()).contains("100000원", "예산 이내");
        verify(f.ai, times(1)).discover(argThat(input -> input.pages().size() == 2 && input.uses().equals(List.of("출퇴근"))));
        verify(f.search, times(1)).lookupForOwner(argThat(query -> query.contains("-\"Buds A\"")), eq(f.decision.ownerUserId()));
    }

    @Test void partialCollectionKeepsCandidatesAndMarksRunPartial() {
        var f = new Fixture();
        f.searchReturns("Buds A", "Buds B");
        f.collects(List.of(page("Buds A", "100000")), List.of(new DiscoveryFailure(DiscoveryFailure.Stage.COLLECTION, DiscoveryFailure.Code.COLLECTION_FAILED)));
        f.proposes("Buds A");
        f.worker.processNext();
        assertThat(f.run.status()).isEqualTo(ProductDiscovery.Status.PARTIAL);
        assertThat(f.run.error()).contains("일부 정보만 확인했습니다");
        assertThat(f.stored).extracting(CandidateSuggestion::name).containsExactly("Buds A");
    }

    @Test void sameGenerationRetryRefreshesOnlyProposedCandidatesAndKeepsUserChoices() {
        var f = new Fixture();
        f.refreshed();
        var proposed = f.previous("Buds A", 1);
        var dismissed = f.previous("Buds B", 1); dismissed.dismiss();
        var accepted = f.previous("Buds C", 1); var option = UUID.randomUUID(); accepted.accept(option);
        f.stored.addAll(List.of(proposed, dismissed, accepted));
        f.searchReturns("Buds A", "Buds B", "Buds C");
        f.collects(List.of(page("Buds A", "80000"), page("Buds B", "80001"), page("Buds C", "80002")), List.of());
        f.proposes("Buds A", "Buds B", "Buds C");
        f.worker.processNext();
        assertThat(f.run.status()).isEqualTo(ProductDiscovery.Status.SUCCEEDED);
        assertThat(f.run.generation()).isEqualTo(1);
        verify(f.candidates, never()).save(any());
        assertThat(proposed.officialOffer().price()).isEqualByComparingTo("80000");
        assertThat(proposed.reason()).contains("80000원");
        assertThat(dismissed.status()).isEqualTo(CandidateSuggestion.Status.DISMISSED);
        assertThat(dismissed.officialOffer().price()).isEqualByComparingTo("100000");
        assertThat(dismissed.reason()).isEqualTo("이전 설명");
        assertThat(accepted.status()).isEqualTo(CandidateSuggestion.Status.ACCEPTED);
        assertThat(accepted.optionId()).isEqualTo(option);
        assertThat(accepted.officialOffer().price()).isEqualByComparingTo("100000");
    }

    @Test void generationNeverHoldsMoreThanFiveCandidates() {
        var f = new Fixture();
        f.refreshed();
        f.stored.addAll(List.of(f.previous("Old X", 1), f.previous("Old Y", 1)));
        var names = List.of("Buds A", "Buds B", "Buds C", "Buds D", "Buds E");
        f.searchReturns(names.toArray(String[]::new));
        f.collects(names.stream().map(name -> page(name, "100000")).toList(), List.of());
        f.proposes(names.toArray(String[]::new));
        f.worker.processNext();
        assertThat(f.stored).hasSize(5);
        verify(f.candidates, times(3)).save(any());
        assertThat(f.run.status()).isEqualTo(ProductDiscovery.Status.SUCCEEDED);
    }

    @Test void lateResultCannotOverwriteNewerExecutionOrClosedDecision() {
        var newer = new Fixture();
        newer.searchReturns("Buds A");
        newer.collects(List.of(page("Buds A", "100000")), List.of());
        when(newer.ai.discover(any())).thenAnswer(call -> {
            newer.run.pending();
            return new AiContracts.AiResult<>(new DiscoveryProposal(List.of(proposed("Buds A"))), 1, 1);
        });
        newer.worker.processNext();
        assertThat(newer.run.status()).isEqualTo(ProductDiscovery.Status.PENDING);
        assertThat(newer.stored).isEmpty();

        var closed = new Fixture();
        closed.searchReturns("Buds A");
        closed.collects(List.of(page("Buds A", "100000")), List.of());
        when(closed.ai.discover(any())).thenAnswer(call -> {
            closed.decision.resolve(DecisionTypes.DecisionStatus.ABANDONED, Instant.now());
            return new AiContracts.AiResult<>(new DiscoveryProposal(List.of(proposed("Buds A"))), 1, 1);
        });
        closed.worker.processNext();
        assertThat(closed.run.status()).isEqualTo(ProductDiscovery.Status.FAILED);
        assertThat(closed.run.error()).isEqualTo("종료된 비교입니다.");
        assertThat(closed.stored).isEmpty();
        assertThat(closed.run.displayedGeneration()).isZero();
    }

    @Test void decisionDeletedDuringAiIsNotPersistedOrMarkedComplete() {
        var f = new Fixture();
        f.searchReturns("Buds A");
        f.collects(List.of(page("Buds A", "100000")), List.of());
        when(f.ai.discover(any())).thenAnswer(call -> {
            when(f.decisions.lockByIdAndOwner(f.decision.id(), f.decision.ownerUserId())).thenReturn(Optional.empty());
            return new AiContracts.AiResult<>(new DiscoveryProposal(List.of(proposed("Buds A"))), 1, 1);
        });
        f.worker.processNext();
        assertThat(f.stored).isEmpty();
        assertThat(f.run.status()).isNotIn(ProductDiscovery.Status.SUCCEEDED, ProductDiscovery.Status.PARTIAL);
        verify(f.ai, times(1)).discover(any());
    }
}
