package com.decisionassistant.guidance;

import com.decisionassistant.ai.AiCallExecutor;
import com.decisionassistant.ai.AiContracts;
import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionRepository;
import com.decisionassistant.decision.DecisionTypes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

class EvidenceWorkflowWorkerTest {

    @Test
    @SuppressWarnings("unchecked")
    void importsPublicEvidenceAndProposesButDoesNotAutoAcceptAnAlternative() {
        var imports = mock(EvidenceImportRepository.class);
        var suggestions = mock(CandidateSuggestionRepository.class);
        var questions = mock(DecisionQuestionRepository.class);
        var decisions = mock(DecisionRepository.class);
        var web = mock(WebEvidenceProvider.class);
        var search = mock(WebSearchProvider.class);
        var structurer = (ObjectProvider<AiContracts.DecisionStructurer>) mock(ObjectProvider.class);
        var aiExecutor = mock(AiCallExecutor.class);
        var webProperties = new WebProperties(true, "https://api.example", "key", Duration.ofSeconds(5));
        var decision = new Decision(UUID.randomUUID(), "노트북 비교", DecisionTypes.TemplateKey.LAPTOP,
                "laptop-v2", Instant.now());
        decision.startGuidedIntake("가벼운 개발용 노트북", false, true, "test", Instant.now());
        var option = decision.addOption(null, "후보 · example.com", null, "https://example.com/a", null);
        var run = new EvidenceImport(decision.id(), option.id(), option.sourceUrl(), Instant.now());

        when(imports.findFirstByStatusOrderByCreatedAtAsc(EvidenceImport.Status.PENDING)).thenReturn(Optional.of(run));
        when(imports.countByDecisionIdAndStatusIn(any(), any())).thenReturn(0L);
        when(imports.findByDecisionIdOrderByCreatedAtAsc(decision.id())).thenReturn(List.of(run));
        when(decisions.lockById(decision.id())).thenReturn(Optional.of(decision));
        when(web.scrape(run.url())).thenReturn(new WebEvidenceProvider.Page("Example Laptop", "# Example Laptop\n16GB RAM"));
        when(search.search(any(), any(Integer.class))).thenReturn(List.of(
                new WebSearchProvider.SearchResult("Alternative", "https://example.org/b", "더 가벼운 대안")));
        when(suggestions.findByDecisionIdOrderByCreatedAtAsc(decision.id())).thenReturn(List.of());
        when(structurer.getIfAvailable()).thenReturn(null);

        new EvidenceWorkflowWorker(imports, suggestions, questions, decisions, web, webProperties, search,
                structurer, aiExecutor).processNext();

        assertThat(run.status()).isEqualTo(EvidenceImport.Status.SUCCEEDED);
        assertThat(decision.options().getFirst().name()).isEqualTo("Example Laptop");
        assertThat(decision.processingStatus()).isEqualTo(DecisionTypes.ProcessingStatus.NEEDS_INPUT);
        verify(suggestions).save(any(CandidateSuggestion.class));
        assertThat(decision.options()).hasSize(1);
    }

    @Test
    void structuresEarlierEvidenceWhenTheLastSourceExhaustsRetries() throws Exception {
        var fixture = new Fixture();
        fixture.run.running(Instant.now());
        fixture.run.failed("first attempt", "firecrawl", Instant.now());
        var imported = fixture.decision.addOption(null, "Imported product", null, "https://example.com/ok", "Price: 100");
        var success = new EvidenceImport(fixture.decision.id(), imported.id(), imported.sourceUrl(), Instant.now());
        success.succeeded(imported.name(), "hash", imported.sourceText(), "firecrawl", Instant.now());
        when(fixture.imports.findByDecisionIdOrderByCreatedAtAsc(fixture.decision.id()))
                .thenReturn(List.of(success, fixture.run));
        var price = fixture.decision.addCriterion(null, "가격", DecisionTypes.CriterionKind.NUMERIC_UTILITY,
                DecisionTypes.PreferenceDirection.LOWER_BETTER, BigDecimal.ONE,
                BigDecimal.valueOf(1000), BigDecimal.ZERO, "KRW", true);
        fixture.decision.addCriterion(null, "비활성 기준", DecisionTypes.CriterionKind.RATING_1_TO_5,
                DecisionTypes.PreferenceDirection.NOT_APPLICABLE, BigDecimal.ONE, null, null, null, false);
        when(fixture.structurer.structure(any())).thenAnswer(invocation -> {
            AiContracts.StructureInput input = invocation.getArgument(0);
            assertThat(input.criteria()).containsExactly(new AiContracts.CriterionInput(
                    price.name(), price.kind(), price.unit()));
            assertThat(input.options()).anySatisfy(option -> {
                assertThat(option.id()).isEqualTo(imported.id());
                assertThat(option.sourceText()).isEqualTo("Price: 100");
            });
            var value = new AiContracts.ValueSuggestion(imported.id().toString(), price.name(),
                    BigDecimal.valueOf(100), null, "ESTIMATED", "Price: 100");
            return new AiContracts.AiResult<>(new AiContracts.StructureProposal(
                    List.of(), List.of(value), List.of(), List.of(), List.of()), 1, 1);
        });
        doThrow(new IllegalStateException("upstream credential detail")).when(fixture.web).scrape(fixture.run.url());

        fixture.worker().processNext();

        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.FAILED);
        assertThat(fixture.run.error()).doesNotContain("credential");
        assertThat(success.status()).isEqualTo(EvidenceImport.Status.SUCCEEDED);
        assertThat(fixture.decision.processingStatus()).isEqualTo(DecisionTypes.ProcessingStatus.NEEDS_INPUT);
        assertThat(fixture.decision.values()).singleElement().satisfies(value -> {
            assertThat(value.numericValue()).isEqualByComparingTo("100");
            assertThat(value.sourceUrl()).isEqualTo(imported.sourceUrl());
            assertThat(value.verificationStatus()).isEqualTo(DecisionTypes.VerificationStatus.UNREVIEWED);
        });
    }

    @Test
    void keepsImportingWhileAnotherSourceIsStillPending() throws Exception {
        var fixture = new Fixture();
        fixture.run.running(Instant.now());
        fixture.run.failed("first attempt", "firecrawl", Instant.now());
        when(fixture.imports.countByDecisionIdAndStatusIn(eq(fixture.decision.id()), any())).thenReturn(1L);
        doThrow(new IllegalStateException()).when(fixture.web).scrape(fixture.run.url());

        fixture.worker().processNext();

        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.FAILED);
        assertThat(fixture.decision.processingStatus()).isEqualTo(DecisionTypes.ProcessingStatus.IMPORTING);
        verifyNoInteractions(fixture.structurer, fixture.search);
    }

    @Test
    void retriesEmptyPagesWithoutCallingAiAndEventuallyStops() throws Exception {
        var fixture = new Fixture();
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Empty", " "));
        when(fixture.imports.countByDecisionIdAndStatusIn(eq(fixture.decision.id()), any()))
                .thenAnswer(ignored -> fixture.run.status() == EvidenceImport.Status.PENDING ? 1L : 0L);
        var worker = fixture.worker();

        worker.processNext();
        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.PENDING);
        assertThat(fixture.decision.processingStatus()).isEqualTo(DecisionTypes.ProcessingStatus.IMPORTING);
        worker.processNext();

        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.FAILED);
        assertThat(fixture.run.attemptCount()).isEqualTo(2);
        assertThat(fixture.decision.processingStatus()).isEqualTo(DecisionTypes.ProcessingStatus.NEEDS_INPUT);
        verifyNoInteractions(fixture.structurer, fixture.search);
    }

    @Test
    void aiFailureDoesNotChangeSuccessfulImportIntoFailure() throws Exception {
        var fixture = new Fixture();
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Product", "Specs"));
        when(fixture.structurer.structure(any())).thenThrow(new IllegalStateException("AI failed"));

        fixture.worker().processNext();

        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.SUCCEEDED);
        assertThat(fixture.decision.options().getFirst().sourceText()).isEqualTo("Specs");
        assertThat(fixture.decision.processingStatus()).isEqualTo(DecisionTypes.ProcessingStatus.NEEDS_INPUT);
    }

    @Test
    void finishingImportDoesNotEditAnAlreadyChosenDecision() throws Exception {
        var fixture = new Fixture();
        fixture.decision.resolve(DecisionTypes.DecisionStatus.CHOSEN, Instant.now());
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("New name", "New specs"));
        fixture.worker().processNext();
        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.SUCCEEDED);
        assertThat(fixture.decision.options().getFirst().sourceText()).isNull();
        assertThat(fixture.decision.status()).isEqualTo(DecisionTypes.DecisionStatus.CHOSEN);
        verifyNoInteractions(fixture.structurer, fixture.search);
    }

    @Test
    void earbudsNeverAutoFillSubjectiveRatings() throws Exception {
        var fixture = new Fixture(DecisionTypes.TemplateKey.EARBUDS);
        new com.decisionassistant.template.DecisionTemplateFactory().apply(fixture.decision);
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Buds", "Price 100000; ANC supported"));
        var optionId = fixture.run.optionId().toString();
        when(fixture.structurer.structure(any())).thenReturn(new AiContracts.AiResult<>(new AiContracts.StructureProposal(
                List.of(), List.of(
                new AiContracts.ValueSuggestion(optionId, "가격", BigDecimal.valueOf(100000), null, "CONFIRMED", "Price"),
                new AiContracts.ValueSuggestion(optionId, "음질", null, 5, "CONFIRMED", "Invented rating")),
                List.of(), List.of(), List.of()), 1, 1));
        fixture.worker().processNext();
        assertThat(fixture.decision.values()).singleElement().satisfies(value -> {
            assertThat(value.numericValue()).isEqualByComparingTo("100000");
            assertThat(value.verificationStatus()).isEqualTo(DecisionTypes.VerificationStatus.UNREVIEWED);
        });
    }

    private static final String FAILURE_MESSAGE = "제품 정보를 가져오지 못했습니다. 다시 시도하거나 직접 입력하세요.";

    @Test
    void doesNothingWhenWebCollectionIsNotConfigured() throws Exception {
        var fixture = new Fixture();
        fixture.worker(new WebProperties(false, "https://api.example", "key", Duration.ofSeconds(5))).processNext();
        fixture.worker(new WebProperties(true, "https://api.example", "disabled", Duration.ofSeconds(5))).processNext();
        verifyNoInteractions(fixture.imports, fixture.decisions, fixture.structurer, fixture.suggestions);
        verify(fixture.web, never()).scrape(any());
        verify(fixture.search, never()).search(any(), anyInt());
        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.PENDING);
        assertThat(fixture.run.attemptCount()).isZero();
    }

    @Test
    void doesNotLockOrCollectWhenNothingIsPending() throws Exception {
        var fixture = new Fixture();
        when(fixture.imports.findFirstByStatusOrderByCreatedAtAsc(EvidenceImport.Status.PENDING)).thenReturn(Optional.empty());
        fixture.worker().processNext();
        verifyNoInteractions(fixture.decisions);
        verify(fixture.web, never()).scrape(any());
    }

    @Test
    void deletedDecisionIsNeverCollectedAndTheRunIsLeftUntouched() throws Exception {
        var fixture = new Fixture();
        when(fixture.decisions.lockById(fixture.decision.id())).thenReturn(Optional.empty());
        fixture.worker().processNext();
        verify(fixture.web, never()).scrape(any());
        verify(fixture.imports, never()).flush();
        verify(fixture.decisions, never()).save(any());
        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.PENDING);
        assertThat(fixture.run.attemptCount()).isZero();
    }

    static Stream<Arguments> collectionFailures() {
        return Stream.of(
                Arguments.of("provider response invalid", (Answer<?>) ignored -> { throw new WebEvidenceException(WebEvidenceException.Reason.RESPONSE_INVALID); }),
                Arguments.of("provider rejected", (Answer<?>) ignored -> { throw new WebEvidenceException(WebEvidenceException.Reason.REJECTED); }),
                Arguments.of("timeout", (Answer<?>) ignored -> { throw new org.springframework.web.client.ResourceAccessException("Read timed out token=fc-secret"); }),
                Arguments.of("rate limited", (Answer<?>) ignored -> { throw org.springframework.web.client.HttpClientErrorException.create(
                        org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "token=fc-secret", null, null, null); }),
                Arguments.of("provider disabled", (Answer<?>) ignored -> { throw new IllegalStateException("token=fc-secret"); }),
                Arguments.of("null page", (Answer<?>) ignored -> null),
                Arguments.of("null markdown", (Answer<?>) ignored -> new WebEvidenceProvider.Page("Title", null)),
                Arguments.of("blank markdown", (Answer<?>) ignored -> new WebEvidenceProvider.Page("Title", " \n\t ")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("collectionFailures")
    void firstFailureOfAnyKindIsRetriedWithAFixedMessageAndNoAiOrSearch(String name, Answer<?> failure) throws Exception {
        var fixture = new Fixture();
        when(fixture.web.scrape(fixture.run.url())).thenAnswer(failure);
        when(fixture.imports.countByDecisionIdAndStatusIn(eq(fixture.decision.id()), any()))
                .thenAnswer(ignored -> fixture.run.status() == EvidenceImport.Status.PENDING ? 1L : 0L);
        try (var logs = new LogCapture(EvidenceWorkflowWorker.class)) {
            fixture.worker().processNext();

            assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.PENDING);
            assertThat(fixture.run.attemptCount()).isEqualTo(1);
            assertThat(fixture.run.error()).isEqualTo(FAILURE_MESSAGE);
            assertThat(fixture.run.provider()).isEqualTo("firecrawl");
            assertThat(fixture.run.fetchedAt()).isNull();
            assertThat(fixture.run.excerpt()).isNull();
            assertThat(fixture.run.contentHash()).isNull();
            assertThat(fixture.decision.processingStatus()).isEqualTo(DecisionTypes.ProcessingStatus.IMPORTING);
            assertThat(fixture.decision.options()).singleElement().satisfies(option -> {
                assertThat(option.name()).isEqualTo("후보 · example.com");
                assertThat(option.sourceText()).isNull();
            });
            assertThat(logs.messages()).singleElement().satisfies(message -> {
                assertThat(message).startsWith("product_event=evidence_import_failed");
                assertThat(message).doesNotContain("fc-secret", "Read timed out");
            });
        }
        verifyNoInteractions(fixture.structurer, fixture.search, fixture.suggestions);
    }

    @Test
    void failureAfterTheDecisionWasResolvedDoesNotSaveTheDecision() throws Exception {
        var fixture = new Fixture();
        fixture.decision.resolve(DecisionTypes.DecisionStatus.CHOSEN, Instant.now());
        var before = fixture.decision.processingStatus();
        doThrow(new IllegalStateException()).when(fixture.web).scrape(fixture.run.url());
        fixture.worker().processNext();
        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.PENDING);
        assertThat(fixture.decision.processingStatus()).isEqualTo(before);
        verify(fixture.decisions, never()).save(any());
        verifyNoInteractions(fixture.structurer, fixture.search);
    }

    @Test
    void successStoresOnlyAnExcerptHashTitleProviderAndFetchTime() throws Exception {
        var fixture = new Fixture();
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Product A", "abc"));
        fixture.worker().processNext();
        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.SUCCEEDED);
        assertThat(fixture.run.title()).isEqualTo("Product A");
        assertThat(fixture.run.excerpt()).isEqualTo("abc");
        // SHA-256("abc") 표준 test vector
        assertThat(fixture.run.contentHash()).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(fixture.run.provider()).isEqualTo("firecrawl");
        assertThat(fixture.run.fetchedAt()).isNotNull();
        assertThat(fixture.run.error()).isNull();
        assertThat(fixture.run.attemptCount()).isEqualTo(1);
        assertThat(fixture.decision.options().getFirst().name()).isEqualTo("Product A");
        assertThat(fixture.decision.options().getFirst().sourceText()).isEqualTo("abc");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {5999, 6000, 6001, 20000})
    void excerptIsCappedAt6000CharactersWhileTheHashCoversTheWholePage(int length) throws Exception {
        var fixture = new Fixture();
        var markdown = "가".repeat(length);
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Long", markdown));
        fixture.worker().processNext();
        assertThat(fixture.run.excerpt()).isEqualTo(markdown.substring(0, Math.min(length, 6000)));
        assertThat(fixture.decision.options().getFirst().sourceText()).hasSize(Math.min(length, 6000));
        var digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(markdown.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(fixture.run.contentHash()).isEqualTo(digest);
    }

    @Test
    void collectsOnlyTheConsentedImportUrlAndNeverSearchResultsOrReferenceSources() throws Exception {
        var fixture = new Fixture(DecisionTypes.TemplateKey.LAPTOP);
        new com.decisionassistant.template.DecisionTemplateFactory().apply(fixture.decision);
        var reference = fixture.decision.addOption(null, "직접 확인 후보", null, "https://reference.example/manual", null);
        var criterion = fixture.decision.criteria().getFirst();
        fixture.decision.addValue(null, reference.id(), criterion.id(), BigDecimal.ONE, null,
                DecisionTypes.ValueCertainty.CONFIRMED, "https://reference.example/source", "직접 확인");
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Laptop", "Specs"));
        when(fixture.search.search(any(), anyInt())).thenReturn(List.of(
                new WebSearchProvider.SearchResult("Alternative", "https://alternative.example/a", "대안")));
        when(fixture.structurer.structure(any())).thenReturn(new AiContracts.AiResult<>(null, 1, 1));

        fixture.worker().processNext();

        verify(fixture.web, times(1)).scrape(any());
        verify(fixture.web).scrape("https://example.com/pending");
        verify(fixture.suggestions).save(any(CandidateSuggestion.class));
        // BR-EVD-02: 제안은 승인 전 Option이 아니다.
        assertThat(fixture.decision.options()).extracting(option -> option.sourceUrl())
                .containsExactly("https://example.com/pending", "https://reference.example/manual");
    }

    @Test
    void withoutAiConsentTheStructurerIsNeverCalled() throws Exception {
        var fixture = new Fixture(DecisionTypes.TemplateKey.CUSTOM, false, "guided-v1");
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Product", "Specs"));
        fixture.worker().processNext();
        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.SUCCEEDED);
        assertThat(fixture.decision.processingStatus()).isEqualTo(DecisionTypes.ProcessingStatus.NEEDS_INPUT);
        assertThat(fixture.decision.values()).isEmpty();
        verifyNoInteractions(fixture.structurer, fixture.executor, fixture.questions);
    }

    @Test
    void proposalReferencesOutsideTheDecisionAreIgnored() throws Exception {
        var fixture = new Fixture();
        var price = fixture.decision.addCriterion(null, "가격", DecisionTypes.CriterionKind.NUMERIC_UTILITY,
                DecisionTypes.PreferenceDirection.LOWER_BETTER, BigDecimal.ONE, BigDecimal.valueOf(1000), BigDecimal.ZERO, "KRW", true);
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Product", "Price 100"));
        var optionId = fixture.run.optionId().toString();
        when(fixture.structurer.structure(any())).thenReturn(new AiContracts.AiResult<>(new AiContracts.StructureProposal(
                List.of(), List.of(
                new AiContracts.ValueSuggestion("not-a-uuid", "가격", BigDecimal.ONE, null, "CONFIRMED", "x"),
                new AiContracts.ValueSuggestion(UUID.randomUUID().toString(), "가격", BigDecimal.TWO, null, "CONFIRMED", "x"),
                new AiContracts.ValueSuggestion(optionId, "없는 기준", BigDecimal.TEN, null, "CONFIRMED", "x"),
                new AiContracts.ValueSuggestion(optionId, "가격", BigDecimal.valueOf(100), null, "confirmed", "Price 100")),
                List.of(), null, List.of()), 1, 1));

        fixture.worker().processNext();

        assertThat(fixture.decision.values()).singleElement().satisfies(value -> {
            assertThat(value.optionId()).isEqualTo(fixture.run.optionId());
            assertThat(value.criterionId()).isEqualTo(price.id());
            assertThat(value.numericValue()).isEqualByComparingTo("100");
            assertThat(value.sourceUrl()).isEqualTo("https://example.com/pending");
            assertThat(value.verificationStatus()).isEqualTo(DecisionTypes.VerificationStatus.UNREVIEWED);
        });
        verify(fixture.questions, never()).save(any());
    }

    @Test
    void emptyProposalOrNullValuesChangeNothing() throws Exception {
        for (var proposal : java.util.Arrays.asList(null, new AiContracts.StructureProposal(null, null, null, null, null))) {
            var fixture = new Fixture();
            when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Product", "Specs"));
            when(fixture.structurer.structure(any())).thenReturn(new AiContracts.AiResult<>(proposal, 1, 1));
            fixture.worker().processNext();
            assertThat(fixture.decision.values()).isEmpty();
            assertThat(fixture.decision.processingStatus()).isEqualTo(DecisionTypes.ProcessingStatus.NEEDS_INPUT);
            verify(fixture.questions, never()).save(any());
        }
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"0,3", "1,2", "2,1", "3,0"})
    void missingInformationQuestionsFillOnlyUpToThreeOpenQuestions(int open, int expectedSaved) throws Exception {
        var fixture = new Fixture();
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Product", "Specs"));
        when(fixture.questions.findTop3ByDecisionIdAndStatusOrderByPriorityAscCreatedAtAsc(fixture.decision.id(), DecisionQuestion.Status.OPEN))
                .thenReturn(java.util.Collections.nCopies(open, mock(DecisionQuestion.class)));
        when(fixture.structurer.structure(any())).thenReturn(new AiContracts.AiResult<>(new AiContracts.StructureProposal(
                List.of(), List.of(), List.of(), List.of("무게", "배터리", "가격", "색상"), List.of()), 1, 1));
        fixture.worker().processNext();
        var saved = ArgumentCaptor.forClass(DecisionQuestion.class);
        verify(fixture.questions, times(expectedSaved)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(DecisionQuestion::prompt)
                .containsExactlyElementsOf(List.of("무게", "배터리", "가격").subList(0, expectedSaved));
        assertThat(saved.getAllValues()).allSatisfy(question -> {
            assertThat(question.decisionId()).isEqualTo(fixture.decision.id());
            assertThat(question.targetKey()).isEqualTo("ai.missing");
        });
    }

    @Test
    void candidateDiscoverySkipsUnusableOrKnownUrlsKeepsThreeAndSendsNoPersonalText() throws Exception {
        var fixture = new Fixture();
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Imported A", "Specs"));
        when(fixture.structurer.structure(any())).thenReturn(new AiContracts.AiResult<>(null, 1, 1));
        when(fixture.suggestions.existsByDecisionIdAndUrl(fixture.decision.id(), "https://known.example/a")).thenReturn(true);
        when(fixture.search.search(any(), anyInt())).thenReturn(java.util.Arrays.asList(
                new WebSearchProvider.SearchResult("Null", null, "x"),
                new WebSearchProvider.SearchResult("Blank", " ", "x"),
                new WebSearchProvider.SearchResult("Same option", "https://example.com/pending", "x"),
                new WebSearchProvider.SearchResult("Known", "https://known.example/a", "x"),
                new WebSearchProvider.SearchResult("B", "https://b.example/", "설".repeat(501)),
                new WebSearchProvider.SearchResult("C", "https://c.example/", null),
                new WebSearchProvider.SearchResult("D", "https://d.example/", "d"),
                new WebSearchProvider.SearchResult("E", "https://e.example/", "e")));

        fixture.worker().processNext();

        var query = ArgumentCaptor.forClass(String.class);
        verify(fixture.search).search(query.capture(), eq(5));
        assertThat(query.getValue()).startsWith("전자기기 비교 추천 대안").contains("Imported A")
                .doesNotContain("개인 메모", "보안").isEqualTo(query.getValue().strip());
        var saved = ArgumentCaptor.forClass(CandidateSuggestion.class);
        verify(fixture.suggestions, times(3)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(CandidateSuggestion::url)
                .containsExactly("https://b.example/", "https://c.example/", "https://d.example/");
        assertThat(saved.getAllValues().getFirst().reason()).hasSize(500);
        assertThat(saved.getAllValues().get(1).reason()).isEmpty();
        assertThat(saved.getAllValues()).allSatisfy(item -> assertThat(item.provider()).isEqualTo("firecrawl"));
        assertThat(fixture.decision.options()).hasSize(1);
    }

    @Test
    void candidateDiscoveryDoesNotRunForDiscoveryRunsOrWhenSuggestionsExist() throws Exception {
        var discovery = new Fixture(DecisionTypes.TemplateKey.CUSTOM, true, "discovery-v1");
        when(discovery.web.scrape(discovery.run.url())).thenReturn(new WebEvidenceProvider.Page("Product", "Specs"));
        when(discovery.structurer.structure(any())).thenReturn(new AiContracts.AiResult<>(null, 1, 1));
        discovery.worker().processNext();
        verify(discovery.search, never()).search(any(), anyInt());
        assertThat(discovery.decision.processingStatus()).isEqualTo(DecisionTypes.ProcessingStatus.NEEDS_INPUT);

        var existing = new Fixture();
        when(existing.web.scrape(existing.run.url())).thenReturn(new WebEvidenceProvider.Page("Product", "Specs"));
        when(existing.structurer.structure(any())).thenReturn(new AiContracts.AiResult<>(null, 1, 1));
        when(existing.suggestions.findByDecisionIdOrderByCreatedAtAsc(existing.decision.id())).thenReturn(List.of(
                new CandidateSuggestion(existing.decision.id(), "Earlier", "https://earlier.example/", "", "firecrawl", Instant.now())));
        existing.worker().processNext();
        verify(existing.search, never()).search(any(), anyInt());
        verify(existing.suggestions, never()).save(any());
    }

    @Test
    void searchFailureDoesNotUndoTheImportOrBlockInput() throws Exception {
        var fixture = new Fixture();
        when(fixture.web.scrape(fixture.run.url())).thenReturn(new WebEvidenceProvider.Page("Product", "Specs"));
        when(fixture.structurer.structure(any())).thenReturn(new AiContracts.AiResult<>(null, 1, 1));
        when(fixture.search.search(any(), anyInt())).thenThrow(new IllegalStateException("token=fc-secret"));
        try (var logs = new LogCapture(EvidenceWorkflowWorker.class)) {
            fixture.worker().processNext();
            assertThat(logs.messages()).anySatisfy(message -> assertThat(message)
                    .startsWith("product_event=candidate_discovery_failed").doesNotContain("fc-secret"));
        }
        assertThat(fixture.run.status()).isEqualTo(EvidenceImport.Status.SUCCEEDED);
        assertThat(fixture.decision.processingStatus()).isEqualTo(DecisionTypes.ProcessingStatus.NEEDS_INPUT);
        verify(fixture.suggestions, never()).save(any());
        verify(fixture.decisions).save(fixture.decision);
    }

    private static final class Fixture {
        final EvidenceImportRepository imports = mock(EvidenceImportRepository.class);
        final CandidateSuggestionRepository suggestions = mock(CandidateSuggestionRepository.class);
        final DecisionQuestionRepository questions = mock(DecisionQuestionRepository.class);
        final DecisionRepository decisions = mock(DecisionRepository.class);
        final WebEvidenceProvider web = mock(WebEvidenceProvider.class);
        final WebSearchProvider search = mock(WebSearchProvider.class);
        final AiContracts.DecisionStructurer structurer = mock(AiContracts.DecisionStructurer.class);
        final AiCallExecutor executor = mock(AiCallExecutor.class);
        final Decision decision;
        final EvidenceImport run;

        Fixture() throws Exception {
            this(DecisionTypes.TemplateKey.CUSTOM);
        }

        Fixture(DecisionTypes.TemplateKey template) throws Exception {
            this(template, true, "guided-v1");
        }

        Fixture(DecisionTypes.TemplateKey template, boolean aiConsent, String policyVersion) throws Exception {
            decision = new Decision(UUID.randomUUID(), "Comparison", template,
                    new com.decisionassistant.template.DecisionTemplateFactory().version(template), Instant.now());
            decision.startGuidedIntake("개인 메모: 회사 보안 기기 교체", aiConsent, true, policyVersion, Instant.now());
            var option = decision.addOption(null, "후보 · example.com", null, "https://example.com/pending", null);
            run = new EvidenceImport(decision.id(), option.id(), option.sourceUrl(), Instant.now());
            when(imports.findFirstByStatusOrderByCreatedAtAsc(EvidenceImport.Status.PENDING)).thenReturn(Optional.of(run));
            when(imports.findByDecisionIdOrderByCreatedAtAsc(decision.id())).thenReturn(List.of(run));
            when(decisions.lockById(decision.id())).thenReturn(Optional.of(decision));
            when(executor.call(any())).thenAnswer(invocation -> ((Callable<?>) invocation.getArgument(0)).call());
        }

        EvidenceWorkflowWorker worker() {
            return worker(new WebProperties(true, "https://api.example", "key", Duration.ofSeconds(5)));
        }

        @SuppressWarnings("unchecked")
        EvidenceWorkflowWorker worker(WebProperties properties) {
            when(web.name()).thenReturn("firecrawl");
            when(search.name()).thenReturn("firecrawl");
            var provider = (ObjectProvider<AiContracts.DecisionStructurer>) mock(ObjectProvider.class);
            when(provider.getIfAvailable()).thenReturn(structurer);
            return new EvidenceWorkflowWorker(imports, suggestions, questions, decisions, web, properties,
                    search, provider, executor);
        }
    }
}
