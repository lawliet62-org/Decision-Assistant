package com.decisionassistant;

import com.decisionassistant.guidance.*;
import com.decisionassistant.identity.*;
import com.decisionassistant.lookup.SerperSearchProvider;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import tools.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Tag("integration") @Testcontainers
@SpringBootTest(properties = {"decision-assistant.catalog.enabled=true", "decision-assistant.catalog.manifest=classpath:catalog/earbuds.json",
        "decision-assistant.catalog.refresh-enabled=true", "decision-assistant.catalog.poll-interval=3600000",
        "decision-assistant.catalog.monthly-limit=2", "decision-assistant.web.enabled=true", "decision-assistant.web.api-key=test"})
@AutoConfigureMockMvc @ActiveProfiles("test")
@Import(DecisionApiIntegrationTest.TestSecurityConfiguration.class)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class CatalogApiIntegrationTest {
    @Container @ServiceConnection static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");
    @Autowired MockMvc mvc;
    @Autowired ApplicationUserRepository users;
    @Autowired CatalogProductRepository products;
    @Autowired CatalogRefreshWorker worker;
    @Autowired JdbcTemplate jdbc;
    @Autowired CatalogProperties catalogProperties;
    @Autowired CatalogImporter importer;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @MockitoBean QcySpecificationSource specificationSource;
    @MockitoBean AppleSpecificationSource appleSpecificationSource;
    @MockitoBean MarshallSpecificationSource marshallSpecificationSource;
    @MockitoBean SennheiserSpecificationSource sennheiserSpecificationSource;
    @MockitoBean AnkerP31iSpecificationSource ankerSpecificationSource;
    @MockitoBean AnkerAeroclipSpecificationSource ankerAeroclipSpecificationSource;
    @MockitoBean AnkerLibertySpecificationSource ankerLibertySpecificationSource;
    @MockitoBean AnkerLibertyProSpecificationSource ankerLibertyProSpecificationSource;
    @MockitoBean AnkerP41iSpecificationSource ankerP41iSpecificationSource;
    @MockitoBean AudioTechnicaSpecificationSource audioTechnicaSource;
    @MockitoBean AudioTechnicaAc5Source audioTechnicaAc5Source;
    @MockitoBean BoseQcSpecificationSource boseQcSource;
    @MockitoBean SerperSearchProvider search;
    @MockitoBean FirecrawlWebEvidenceProvider web;
    @MockitoBean ProductDiscoverer ai;
    @MockitoBean EvidenceWorkflowWorker evidenceWorker;
    @MockitoBean CatalogStartupRefresh startupRefresh;
    final ObjectMapper json = new ObjectMapper();
    RequestPostProcessor owner;
    private static final String BODY = """
            {"templateKey":"EARBUDS","intentText":"비공개 구매 메모",
            "discovery":{"templateVersion":"intake-catalog-v1","uses":["출퇴근"],"maxBudget":50000,
            "compatibility":"Android","minimumRequirements":{"anc":"required"},
            "searchConsent":false,"collectionConsent":false,"aiConsent":false,"sensitiveDataAcknowledged":false}}
            """;
    @BeforeEach void setup() {
        jdbc.update("delete from catalog_observations"); jdbc.update("delete from catalog_spec_attempts"); jdbc.update("delete from catalog_products"); jdbc.update("delete from catalog_monthly_usage");
        owner = owner();
    }
    private RequestPostProcessor owner() {
        var id = UUID.randomUUID(); var principal = new AppUserPrincipal(id, id + "@example.com", "Test");
        users.save(new ApplicationUser(id, principal.email(), principal.email(), "Test", Instant.now()));
        return authentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }
    private CatalogProduct product(int n, Instant priceAt) {
        var p = new CatalogProduct("product-" + n); var now = Instant.now(); var url = url(n);
        p.register(1, "Buds " + n, url, "qcy-kr:buds " + n, List.of(
                new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", url, "ANC 지원", now, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE),
                new CatalogProduct.Fact(new ProductFact("호환성", "Android", url, "Android 지원", now, "UNREVIEWED"), CatalogProduct.ReviewCycle.SOFTWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        if (priceAt != null) p.observed(new OfficialProduct(p.name(), p.expectedIdentity(), new OfficialOffer(url, "QCY 공식몰", BigDecimal.valueOf(20000 + n), "KRW", null, priceAt, "판매가", "catalog-v1"), "", "판매가 " + (20000 + n) + "원"));
        return products.saveAndFlush(p);
    }
    private String url(int n) { return "https://qcystore.co.kr/product/buds/" + (1000 + n) + "/"; }
    @Test void brandStatesRoundTripWithoutInventingAName() {
        for (var status : List.of(CatalogProduct.BrandStatus.UNBRANDED, CatalogProduct.BrandStatus.UNVERIFIED)) {
            var id = "generic-" + status.name().toLowerCase(Locale.ROOT);
            var p = new CatalogProduct(id);
            p.register(1, "이어폰", "https://example.com/" + id, "generic:" + id, List.of(), true, null, status);
            products.saveAndFlush(p);
            var stored = products.findById(id).orElseThrow();
            assertThat(stored.brandName()).isNull();
            assertThat(stored.brandStatus()).isEqualTo(status);
        }
    }
    @Test void migrationPreservesLongerDelayAndRequiresOldPricesToBeReverified() throws Exception {
        product(1, Instant.now()); product(2, null);
        var attempted = Instant.parse("2026-10-01T00:00:00Z");
        jdbc.update("update catalog_products set last_attempt_at=?, next_attempt_at=? where id='product-1'",
                java.sql.Timestamp.from(attempted), java.sql.Timestamp.from(attempted.plus(Duration.ofHours(24))));
        jdbc.update("update catalog_products set last_attempt_at=?, next_attempt_at=? where id='product-2'",
                java.sql.Timestamp.from(attempted), java.sql.Timestamp.from(attempted.plus(Duration.ofHours(72))));
        var resource = new org.springframework.core.io.ClassPathResource("db/migration/V14__catalog_48h_attempt_interval.sql");
        try (var connection = Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection, resource);
        }
        assertThat(jdbc.queryForObject("select price_status from catalog_products where id='product-1'", String.class)).isEqualTo("UNVERIFIED");
        assertThat(jdbc.queryForObject("select next_attempt_at from catalog_products where id='product-1'", java.sql.Timestamp.class).toInstant()).isEqualTo(attempted.plus(Duration.ofHours(48)));
        assertThat(jdbc.queryForObject("select next_attempt_at from catalog_products where id='product-2'", java.sql.Timestamp.class).toInstant()).isEqualTo(attempted.plus(Duration.ofHours(72)));
    }
    private String create() throws Exception {
        var result = mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(result).path("id").asText();
    }
    @Test void realRegisteredEvidenceSupportsRequiredAncAndEachBasicPlatformWithoutProviders() throws Exception {
        try (var stream = new org.springframework.core.io.ClassPathResource("catalog/earbuds.json").getInputStream()) {
            var entry = Arrays.stream(json.readValue(stream, CatalogImporter.Entry[].class))
                    .filter(e -> e.id().equals("qcy-t13-pro")).findFirst().orElseThrow();
            var p = new CatalogProduct(entry.id());
            p.register(entry.revision(), entry.name(), entry.purchaseUrl(), entry.expectedIdentity(), entry.facts(), true, entry.brandName(), entry.brandStatus());
            // 판매가 수집과 사양 판정을 분리한다. 실제 판매가를 조회한 시험은 아니다.
            p.observed(new OfficialProduct(p.name(), p.expectedIdentity(), new OfficialOffer(p.purchaseUrl(), "QCY", BigDecimal.valueOf(30000),
                    "KRW", null, Instant.now(), "판매가", CatalogProperties.VERSION), "", "판매가 30,000원"));
            products.saveAndFlush(p);
            // 시험 실행 날짜에 따라 등록된 SOFTWARE 근거가 만료되지 않도록 재확인 시각만 fixture로 제공한다.
            jdbc.update("update catalog_products set fact_reviews = cast(? as jsonb) where id = ?",
                    json.writeValueAsString(Map.of("호환성", Instant.now().toString())), p.id());
            for (var platform : List.of("Android", "iOS")) {
                var response = mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                                .content(BODY.replace("Android", platform)))
                        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
                var id = json.readTree(response).path("id").asText();
                mvc.perform(get("/api/v1/decisions/" + id).with(owner))
                        .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("RECOMMENDED"))
                        .andExpect(jsonPath("$.guidance.candidateSuggestions[0].requirementChecks[0].status").value("MEETS"))
                        .andExpect(jsonPath("$.guidance.candidateSuggestions[0].compatibilityCheck.status").value("MEETS"))
                        .andExpect(jsonPath("$.guidance.candidateSuggestions[0].reason").value(org.hamcrest.Matchers.not(
                                org.hamcrest.Matchers.containsString("확인하지 못했습니다"))));
            }
            verifyNoInteractions(search, web, ai);
        }
    }
    @Test void sonyRegisteredFactsReachAncAndroidRecommendationWithoutAi() throws Exception {
        try (var stream = new org.springframework.core.io.ClassPathResource("catalog/earbuds.json").getInputStream()) {
            var entry = Arrays.stream(json.readValue(stream, CatalogImporter.Entry[].class))
                    .filter(e -> e.id().equals("sony-wf-c710n-glass-blue")).findFirst().orElseThrow();
            var p = new CatalogProduct(entry.id());
            p.register(entry.revision(), entry.name(), entry.purchaseUrl(), entry.expectedIdentity(), entry.facts(), true, entry.brandName(), entry.brandStatus());
            // API 시험의 가격은 fixture다. 실제 공급자 저장 결과는 평가 문서에서 구분한다.
            p.observed(new OfficialProduct(p.name(), p.expectedIdentity(), new OfficialOffer(p.purchaseUrl(), "소니 공식 스토어",
                    BigDecimal.valueOf(139000), "KRW", null, Instant.now(), "판매가", CatalogProperties.VERSION), "", "판매가 139,000원"));
            products.saveAndFlush(p);
            jdbc.update("update catalog_products set fact_reviews=cast(? as jsonb) where id=?",
                    json.writeValueAsString(Map.of("호환성",Instant.now().toString(),"ANC 지원",Instant.now().toString())),p.id());
            var response=mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content(BODY.replace("50000","150000"))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
            var id=json.readTree(response).path("id").asText();
            mvc.perform(get("/api/v1/decisions/"+id).with(owner))
                    .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("RECOMMENDED"))
                    .andExpect(jsonPath("$.guidance.candidateSuggestions[0].compatibilityCheck.status").value("MEETS"))
                    .andExpect(jsonPath("$.guidance.candidateSuggestions[0].requirementChecks[0].status").value("MEETS"));
            verifyNoInteractions(search,web,ai);
        }
    }

    @Test void separatePlatformSourcesRemainIndependentInCatalogResponses() throws Exception {
        var p = product(1, Instant.now());
        var facts = new ArrayList<>(p.facts());
        facts.add(new CatalogProduct.Fact(new ProductFact("호환성", "iOS", "https://example.com/ios",
                "iOS 기본 연결 지원", Instant.now(), "UNREVIEWED"), CatalogProduct.ReviewCycle.SOFTWARE));
        facts.add(new CatalogProduct.Fact(new ProductFact("호환성", "멀티포인트", "https://example.com/multipoint",
                "멀티포인트 지원", Instant.now(), "UNREVIEWED"), CatalogProduct.ReviewCycle.SOFTWARE));
        p.register(2, p.name(), p.purchaseUrl(), p.expectedIdentity(), facts, true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        var id = create();
        mvc.perform(get("/api/v1/decisions/" + id).with(owner))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("RECOMMENDED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].compatibilityCheck.status").value("MEETS"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].compatibilityCheck.facts.length()").value(1))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].facts.length()").value(5));
        assertThat(products.findById(p.id()).orElseThrow().facts()).hasSize(4);
        verifyNoInteractions(search, web, ai);
    }
    @Test void catalogWorksWithoutExternalConsentAndPreservesOwnershipAndHistoricalFacts() throws Exception {
        var p = product(1, Instant.now()); product(2, Instant.now().minus(Duration.ofDays(4))); product(3, null);
        var id = create();
        var result = mvc.perform(get("/api/v1/decisions/" + id).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.discovery.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.discovery.policyVersion").value("catalog-v1"))
                .andExpect(jsonPath("$.guidance.aiConsent").value(false))
                .andExpect(jsonPath("$.guidance.webConsent").value(false))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("RECOMMENDED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[1].priceStatus").value("EXPIRED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[2].recommendationGroup").value("UNKNOWN"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[2].compatibilityCheck.status").value("MEETS"))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(get("/api/v1/decisions/" + id).with(owner())).andExpect(status().isNotFound());
        var candidate = json.readTree(result).path("guidance").path("candidateSuggestions").get(0).path("id").asText();
        mvc.perform(patch("/api/v1/decisions/" + id + "/candidate-suggestions/" + candidate).with(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"ACCEPT\"}"))
                .andExpect(status().isOk());
        p.register(2, p.name(), p.purchaseUrl(), p.expectedIdentity(), List.of(), true, "Test", CatalogProduct.BrandStatus.KNOWN); products.saveAndFlush(p);
        mvc.perform(get("/api/v1/decisions/" + id).with(owner)).andExpect(jsonPath("$.productFacts[0].facts.length()").value(3));
        verifyNoInteractions(search, web, ai);
    }
    @Test void expiredPriceNeverPassesBudgetEvenWhenSpecsMeetRequirements() throws Exception {
        product(1, Instant.now().minus(Duration.ofHours(73)));
        var id = create();
        mvc.perform(get("/api/v1/decisions/" + id).with(owner))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("UNKNOWN"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].priceStatus").value("EXPIRED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].reason").value(org.hamcrest.Matchers.containsString("예산 충족 여부를 판정하지 않았습니다")));
    }
    private CatalogProduct catalogItem(int n, int price, String anc, boolean active) {
        var p = new CatalogProduct("item-" + n); var now = Instant.now(); var url = url(100 + n);
        p.register(1, "Item " + n, url, "qcy-kr:item " + n, List.of(
                new CatalogProduct.Fact(new ProductFact("ANC 지원", anc, url, "ANC " + anc, now, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE),
                new CatalogProduct.Fact(new ProductFact("호환성", "Android", url, "Android 지원", now, "UNREVIEWED"), CatalogProduct.ReviewCycle.SOFTWARE)),
                active, "Test", CatalogProduct.BrandStatus.KNOWN);
        p.observed(new OfficialProduct(p.name(), p.expectedIdentity(), new OfficialOffer(url, "QCY 공식몰", BigDecimal.valueOf(price), "KRW", null, now,
                "판매가", OfficialStorePolicy.VERSION), "", "판매가 " + price + "원"));
        return products.saveAndFlush(p);
    }
    private List<String> names(String response) {
        var names = new ArrayList<String>();
        json.readTree(response).path("guidance").path("candidateSuggestions").forEach(item -> names.add(item.path("name").asText()));
        return names;
    }
    private String refresh(String id) throws Exception {
        var version = json.readTree(mvc.perform(get("/api/v1/decisions/" + id).with(owner)).andReturn().getResponse().getContentAsString())
                .path("discovery").path("version").asLong();
        mvc.perform(post("/api/v1/decisions/" + id + "/discovery/refresh").with(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":" + version + "}")).andExpect(status().isOk());
        return mvc.perform(get("/api/v1/decisions/" + id).with(owner)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }
    @Test void storesAtMostFiveCandidatesPreferringQualifiedProductsAndSkippingInactiveOnes() throws Exception {
        for (int n = 1; n <= 5; n++) catalogItem(n, 40000 + n, "지원", true);
        catalogItem(6, 9000, "미지원", true);         // 명확한 미달(BELOW)이지만 가장 저렴하다.
        catalogItem(7, 10000, "확인 필요", true);     // 근거 부족(UNKNOWN)이지만 저렴하다.
        catalogItem(8, 60000, "지원", true);          // 예산 초과(BELOW)
        catalogItem(9, 1000, "지원", false);          // 비활성은 조건을 충족해도 제외한다.
        var id = create();
        var response = mvc.perform(get("/api/v1/decisions/" + id).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.discovery.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions.length()").value(5))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[*].recommendationGroup").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("RECOMMENDED"))))
                .andReturn().getResponse().getContentAsString();
        assertThat(names(response)).containsExactly("Item 1", "Item 2", "Item 3", "Item 4", "Item 5");
        assertThat(jdbc.queryForObject("select count(*) from candidate_suggestions where decision_id = cast(? as uuid)", Integer.class, id)).isEqualTo(5);

        // 추가 탐색은 이전 후보를 모두 제외하고 남은 활성 제품만 보여 준다.
        var second = refresh(id);
        assertThat(names(second)).containsExactlyInAnyOrder("Item 6", "Item 7", "Item 8");
        assertThat(json.readTree(second).path("discovery").path("displayedGeneration").asInt()).isEqualTo(1);
        // 남은 제품이 없으면 이전 목록을 유지하고 사유를 구분한다.
        var third = refresh(id);
        assertThat(json.readTree(third).path("discovery").path("emptyReason").asText()).isEqualTo("NO_NEW_PRODUCTS");
        assertThat(json.readTree(third).path("discovery").path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(json.readTree(third).path("discovery").path("displayedGeneration").asInt()).isEqualTo(1);
        assertThat(names(third)).containsExactlyInAnyOrder("Item 6", "Item 7", "Item 8");
        assertThat(jdbc.queryForObject("select count(*) from candidate_suggestions where decision_id = cast(? as uuid)", Integer.class, id)).isEqualTo(8);
        assertThat(response + second + third).doesNotContain("Item 9");
        verifyNoInteractions(search, web, ai);
    }
    @Test void emptyCatalogIsReportedSeparatelyFromExhaustedCatalog() throws Exception {
        catalogItem(1, 20000, "지원", false);
        var id = create();
        mvc.perform(get("/api/v1/decisions/" + id).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.discovery.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.discovery.emptyReason").value("CATALOG_EMPTY"))
                .andExpect(jsonPath("$.discovery.policyVersion").value("catalog-v1"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions.length()").value(0));
        verifyNoInteractions(search, web, ai);
    }
    @Test void catalogRequestsRejectAnyExternalTransferConsent() throws Exception {
        catalogItem(1, 20000, "지원", true);
        var before = jdbc.queryForObject("select count(*) from decisions", Integer.class);
        for (var consent : List.of("searchConsent", "collectionConsent", "aiConsent")) {
            for (var value : List.of("true", "null")) {
                mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                                .content(BODY.replace("\"" + consent + "\":false", "\"" + consent + "\":" + value)))
                        .andExpect(status().isBadRequest());
            }
        }
        assertThat(jdbc.queryForObject("select count(*) from decisions", Integer.class)).isEqualTo(before);
        verifyNoInteractions(search, web, ai);
    }
    @Test void verifiedPriceBecomesTheFirstUnreviewedFactAndRejectedPriceIsWithheld() throws Exception {
        var priced = product(1, Instant.now());
        var rejected = product(2, Instant.now());
        rejected.rejected("UNAVAILABLE"); products.saveAndFlush(rejected);
        var response = json.readTree(mvc.perform(get("/api/v1/decisions/" + create()).with(owner)).andReturn().getResponse().getContentAsString());
        var candidates = response.path("guidance").path("candidateSuggestions");
        assertThat(candidates).hasSize(2);
        var first = candidates.get(0);
        assertThat(first.path("name").asText()).isEqualTo("Buds 1");
        assertThat(first.path("priceStatus").asText()).isEqualTo("VERIFIED");
        var price = first.path("facts").get(0);
        assertThat(price.path("name").asText()).isEqualTo("가격");
        assertThat(price.path("value").asText()).isEqualTo("20001 KRW");
        assertThat(price.path("sourceUrl").asText()).isEqualTo(priced.purchaseUrl());
        assertThat(price.path("quote").asText()).isEqualTo("판매가 20001원");
        assertThat(price.path("verificationStatus").asText()).isEqualTo("UNREVIEWED");
        assertThat(first.path("facts")).hasSize(3);
        var withheld = candidates.get(1);
        assertThat(withheld.path("name").asText()).isEqualTo("Buds 2");
        assertThat(withheld.path("officialOffer").isNull() || withheld.path("officialOffer").isMissingNode()).isTrue();
        assertThat(withheld.path("priceStatus").asText()).isEqualTo("UNVERIFIED");
        assertThat(withheld.path("recommendationGroup").asText()).isEqualTo("UNKNOWN");
        assertThat(withheld.path("facts")).hasSize(2).noneMatch(fact -> fact.path("name").asText().equals("가격"));
    }
    @Test void restartingWithTheSameManifestKeepsPricesAndReviews() throws Exception {
        importer.run(null);
        var active = products.findByActiveTrueOrderByIdAsc();
        assertThat(active).isNotEmpty();
        var p = products.findById("qcy-ht16").orElseThrow();
        p.observed(new OfficialProduct(p.name(), p.expectedIdentity(), new OfficialOffer(p.purchaseUrl(), "QCY 공식몰", BigDecimal.valueOf(31800),
                "KRW", null, Instant.now(), "판매가", OfficialStorePolicy.VERSION), "", "판매가 31,800원"));
        products.saveAndFlush(p);
        var reviewed = p.facts().getFirst().evidence().fetchedAt().plusSeconds(60);
        jdbc.update("update catalog_products set fact_reviews = cast(? as jsonb) where id = 'qcy-ht16'",
                json.writeValueAsString(Map.of(p.facts().getFirst().evidence().name(), reviewed.toString())));
        // jsonb에서 읽은 사실과 manifest 사실이 동등 비교를 통과해야 재기동이 실패하지 않는다.
        assertThatCode(() -> importer.run(null)).doesNotThrowAnyException();
        var reloaded = products.findById("qcy-ht16").orElseThrow();
        assertThat(reloaded.usableOffer().price()).isEqualByComparingTo("31800");
        assertThat(reloaded.usableFacts(reviewed.plusSeconds(1)).getFirst().fetchedAt()).isEqualTo(reviewed);
        assertThat(products.findByActiveTrueOrderByIdAsc()).extracting(CatalogProduct::id).isEqualTo(active.stream().map(CatalogProduct::id).toList());
        verifyNoInteractions(search, web, ai);
    }
    @Test void storedFactReviewIsLoadedWithoutChangingManifestFacts() throws Exception {
        var p = product(1, Instant.now());
        var original = p.facts().get(1).evidence().fetchedAt();
        var reviewed = original.plusSeconds(10);
        jdbc.update("update catalog_products set fact_reviews = cast(? as jsonb) where id = ?",
                json.writeValueAsString(Map.of("호환성", reviewed.toString())), p.id());
        var loaded = products.findById(p.id()).orElseThrow();
        assertThat(loaded.facts().get(1).evidence().fetchedAt()).isEqualTo(original);
        assertThat(loaded.usableFacts(reviewed.plusSeconds(1)).get(1).fetchedAt()).isEqualTo(reviewed);
    }
    @Test void scheduledSpecificationReviewPersistsOnlyMatchingFactsAndRespectsAttemptInterval() throws Exception {
        var id = "qcy-t13-pro"; var now = Instant.now().minus(Duration.ofDays(31));
        var sourceUrl = "https://www.qcy.com/products/qcy-t13-pro";
        var p = new CatalogProduct(id);
        p.register(1, "QCY T13 Pro", url(9), "qcy:test", List.of(), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        var specWorker = new QcySpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        specWorker.refresh();
        verify(specificationSource, never()).fetch();
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=?", Integer.class, id)).isZero();
        p = products.findById(id).orElseThrow();
        p.register(2, "QCY T13 Pro", url(9), "qcy:test", List.of(
                new CatalogProduct.Fact(new ProductFact("방수", "IPX5", sourceUrl, "Water Resistance Range: IPX5", now, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        specWorker.refresh();
        verify(specificationSource, never()).fetch();
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=?", Integer.class, id)).isZero();
        p = products.findById(id).orElseThrow();
        p.register(3, "QCY T13 Pro", url(9), "qcy:test", List.of(
                new CatalogProduct.Fact(new ProductFact("호환성", "iOS / Android", sourceUrl, "Compatible Systems: iOS / Android", now, "UNREVIEWED"), CatalogProduct.ReviewCycle.SOFTWARE),
                new CatalogProduct.Fact(new ProductFact("방수", "IPX4", sourceUrl, "Water Resistance Range: IPX4", now, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE),
                new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", sourceUrl, "50dB Adaptive ANC", now, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(specificationSource.fetch()).thenReturn("<title>QCY T13 Pro – QCY Official</title><meta name='description' content='50dB Adaptive ANC Up to 47H Playtime'><div class='specification-content'><div class='spec-details'><p>Product Name: QCY T13 Pro</p><p>Compatible Systems: iOS / Android<br>Water Resistance Range: IPX5</p></div></div>");
        specWorker.refresh(); specWorker.refresh();
        var facts = products.findById(id).orElseThrow().usableFacts(Instant.now());
        assertThat(facts).extracting(ProductFact::name).containsExactly("호환성", "방수", "ANC 지원");
        assertThat(facts.getFirst().fetchedAt()).isAfter(now);
        assertThat(facts.get(1).fetchedAt()).isEqualTo(now);
        assertThat(facts.get(2).fetchedAt()).isAfter(now);
        verify(specificationSource, times(1)).fetch();
    }
    @Test void ht16ReviewPersistsOnlyExactOfficialModel() throws Exception {
        var id = "qcy-ht16"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://qcystore.co.kr/product/detail.html?product_no=990";
        var name = "QCY HT16 멜로버즈 무선 블루투스 이어폰 ANC 노이즈캔슬링 블랙";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "qcy:test", List.of(new CatalogProduct.Fact(
                new ProductFact("ANC 지원", "지원", url, "ANC 노이즈캔슬링", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(specificationSource.fetchHt16()).thenReturn("<title>" + name + " - QCY스토어</title><h1>" + name + "</h1>"
                + "<link rel='canonical' href='https://qcystore.co.kr/product/model/990/'>"
                + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + name + "\",\"productGroupID\":\"cafe24_ylintlshop_1_990\"}</script>");
        var worker = new Ht16SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        worker.refresh(); worker.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        verify(specificationSource, times(1)).fetchHt16();
    }
    @Test void t17ReviewPersistsOnlyExactOfficialModel() throws Exception {
        var id = "qcy-t17-app"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://qcystore.co.kr/product/detail.html?product_no=563";
        var name = "QCY T17APP 블루투스이어폰 커널형 무선이어폰 저지연 큐씨와이 초경량 블루투스5.3버전 블랙";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "qcy:test", List.of(new CatalogProduct.Fact(
                new ProductFact("형태", "커널형", url, "커널형", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(specificationSource.fetchT17App()).thenReturn("<title>" + name + " - QCY스토어</title><h1>" + name + "</h1>"
                + "<link rel='canonical' href='https://qcystore.co.kr/product/model/563/'>"
                + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + name + "\",\"productGroupID\":\"cafe24_ylintlshop_1_563\"}</script>");
        var worker = new T17SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        worker.refresh(); worker.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        verify(specificationSource, times(1)).fetchT17App();
    }
    @Test void ht19ReviewRequiresExactSourceAndPersistsOnlyMatchingWaterResistance() throws Exception {
        var id = "qcy-ht19"; var old = Instant.now().minus(Duration.ofDays(91));
        var source = "https://www.qcy.com/products/qcy-melobuds-n60";
        var p = new CatalogProduct(id);
        p.register(1, "QCY HT19", url(8), "qcy:test", List.of(), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        var worker = new Ht19SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        worker.refresh();
        verify(specificationSource, never()).fetchN60();
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=?", Integer.class, id)).isZero();
        p.register(2, "QCY HT19", url(8), "qcy:test", List.of(
                new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", source, "Bluetooth 6.0, 56dB ANC, Hi-Res, 45-Hour Playtime, HT19", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE),
                new CatalogProduct.Fact(new ProductFact("방수", "IPX5", source, "Water Resistance Range: IPX5", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(specificationSource.fetchN60()).thenReturn("<title>QCY MeloBuds N60: Affordable Wireless Earbuds with Rich Sound – QCY Official</title>"
                + "<p class='product__text subtitle'>Bluetooth 6.0, 56dB ANC, Hi-Res, 45-Hour Playtime, HT19</p>"
                + "<div class='specification-content'><div class='spec-details'><p>Product Name: QCY MeloBuds N60<br>Water Resistance Range: IPX4</p></div></div>");
        worker.refresh(); worker.refresh();
        var facts = products.findById(id).orElseThrow().usableFacts(Instant.now());
        assertThat(facts.getFirst().fetchedAt()).isAfter(old);
        assertThat(facts.get(1).fetchedAt()).isEqualTo(old);
        verify(specificationSource, times(1)).fetchN60();
    }
    @Test void appleReviewUpdatesOnlyMatchingSpecification() throws Exception {
        var id = "apple-airpods-pro-3"; var now = Instant.now().minus(Duration.ofDays(91));
        var source = "https://www.apple.com/kr/airpods-pro/specs/";
        var p = new CatalogProduct(id);
        p.register(1, "AirPods Pro 3", "https://www.apple.com/kr/shop/buy-airpods/airpods-pro-3", "apple:test", List.of(), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        var worker = new AppleSpecificationRefreshWorker(true, catalogProperties, products, jdbc, appleSpecificationSource, transactionManager);
        worker.refresh();
        verify(appleSpecificationSource, never()).fetch();
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=?", Integer.class, id)).isZero();
        p = products.findById(id).orElseThrow();
        p.register(2, "AirPods Pro 3", "https://www.apple.com/kr/shop/buy-airpods/airpods-pro-3", "apple:test", List.of(
                new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", "https://www.apple.com/kr/other/", "액티브 노이즈 캔슬링", now, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        worker.refresh();
        verify(appleSpecificationSource, never()).fetch();
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=?", Integer.class, id)).isZero();
        p = products.findById(id).orElseThrow();
        p.register(3, "AirPods Pro 3", "https://www.apple.com/kr/shop/buy-airpods/airpods-pro-3", "apple:test", List.of(
                new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", source, "액티브 노이즈 캔슬링", now, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE),
                new CatalogProduct.Fact(new ProductFact("방수", "IP57", source, "먼지, 땀, 습기에 강한 방진 및 생활 방수 디자인(IP57)", now, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(appleSpecificationSource.fetch()).thenReturn("<title>AirPods Pro 3 - 제품 사양 - Apple (KR)</title><div class='techspecs-section section-audio'><ul class='techspecs-list'><li>액티브 노이즈 캔슬링</li></ul></div><div class='techspecs-section section-water'><ul class='techspecs-list'><li>IP54</li></ul></div>");
        worker.refresh(); worker.refresh();
        var facts = products.findById(id).orElseThrow().usableFacts(Instant.now());
        assertThat(facts.getFirst().fetchedAt()).isAfter(now);
        assertThat(facts.get(1).fetchedAt()).isEqualTo(now);
        verify(appleSpecificationSource, times(1)).fetch();
    }
    @Test void airpods5ReviewPersistsOnlyMatchingSpecification() throws Exception {
        var id = "apple-airpods-5-wireless"; var old = Instant.now().minus(Duration.ofDays(91));
        var source = "https://www.apple.com/kr/airpods-5/specs/";
        var p = new CatalogProduct(id);
        p.register(1, "AirPods 5", "https://www.apple.com/kr/shop/buy-airpods/airpods-5/무선-충전-케이스-포함", "apple:test", List.of(
                new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", source, "액티브 노이즈 캔슬링", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE),
                new CatalogProduct.Fact(new ProductFact("방수", "IP57", source, "먼지, 땀, 습기에 강한 방진 및 생활 방수 디자인(IP57)", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(appleSpecificationSource.fetchAirpods5()).thenReturn("<title>AirPods 5 - 제품 사양 - Apple (KR)</title><div class='techspecs-section section-audio'><ul class='techspecs-list'><li>액티브 노이즈 캔슬링</li></ul></div><div class='techspecs-section section-water'><ul class='techspecs-list'><li>IP54</li></ul></div>");
        var worker = new Apple5SpecificationRefreshWorker(true, catalogProperties, products, jdbc, appleSpecificationSource, transactionManager);
        worker.refresh(); worker.refresh();
        var facts = products.findById(id).orElseThrow().usableFacts(Instant.now());
        assertThat(facts.getFirst().fetchedAt()).isAfter(old);
        assertThat(facts.get(1).fetchedAt()).isEqualTo(old);
        verify(appleSpecificationSource, times(1)).fetchAirpods5();
    }
    @Test void marshallReviewRequiresMatchingModelAndPersistsOncePerWeek() throws Exception {
        var id = "marshall-motif-ii-anc"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://www.marshall.com/kr/ko/product/motif-ii-anc?pid=1006450";
        var p = new CatalogProduct(id);
        p.register(1, "MOTIF II A.N.C.", url, "marshall-kr:1006450", List.of(
                new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", url, "액티브 노이즈 캔슬링", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(marshallSpecificationSource.fetch()).thenReturn("<link rel='canonical' href='" + url + "'><h1>MOTIF II A.N.C.</h1>"
                + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"MOTIF II A.N.C.\",\"sku\":\"1006450\",\"url\":\"" + url + "\"}</script>"
                + "<div><p>액티브 노이즈 캔슬링</p><div><p>예</p></div></div>");
        var worker = new MarshallSpecificationRefreshWorker(true, catalogProperties, products, jdbc, marshallSpecificationSource, transactionManager);
        worker.refresh(); worker.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        verify(marshallSpecificationSource, times(1)).fetch();
    }
    @Test void appleIosReviewsExpireAndRefreshOnceWithoutChangingPriceOrItsReservation() throws Exception {
        CatalogImporter.Entry[] entries;
        try(var stream=new org.springframework.core.io.ClassPathResource("catalog/earbuds.json").getInputStream()) {
            entries=json.readValue(stream,CatalogImporter.Entry[].class);
        }
        var old=Instant.now().minus(Duration.ofDays(31));
        for(var entry:Arrays.stream(entries).filter(e->e.id().startsWith("apple-airpods")).toList()) {
            var original=entry.facts().stream().filter(f->f.evidence().name().equals("호환성")).findFirst().orElseThrow().evidence();
            var fact=new CatalogProduct.Fact(new ProductFact(original.name(),original.value(),original.sourceUrl(),original.quote(),old,"UNREVIEWED"),CatalogProduct.ReviewCycle.SOFTWARE);
            var p=new CatalogProduct(entry.id());p.register(entry.revision(),entry.name(),entry.purchaseUrl(),entry.expectedIdentity(),List.of(fact),true,"Apple",CatalogProduct.BrandStatus.KNOWN);
            var priceAt=Instant.now().minusSeconds(60);p.attempted(priceAt);
            p.observed(new OfficialProduct(p.name(),p.expectedIdentity(),new OfficialOffer(p.purchaseUrl(),"Apple",BigDecimal.valueOf(229000),"KRW",null,priceAt,"테스트 가격",CatalogProperties.VERSION),"","테스트 가격"));
            products.saveAndFlush(p);
            var next=jdbc.queryForObject("select next_attempt_at from catalog_products where id=?",java.sql.Timestamp.class,p.id());
            assertThat(p.usableFacts(Instant.now())).isEmpty();
            var five=p.id().contains("5-wireless");
            var page="<title>"+(five?"AirPods 5":"AirPods Pro 3")+" - 제품 사양 - Apple (KR)</title><link rel='canonical' href='"+original.sourceUrl()+"'>"
                    +"<div class='techspecs-section section-requirements'><ul class='techspecs-list'><li>"+original.quote()+"</li>"
                    +"<li>AirPods은 이전 버전 소프트웨어를 사용하는 Apple 기기 및 Apple 기기가 아닌 제품과도 무선 Bluetooth 헤드폰으로 페어링해 사용할 수 있지만, 기능은 제한될 수 있습니다.</li></ul></div>";
            if(five) when(appleSpecificationSource.fetchAirpods5()).thenReturn(page); else when(appleSpecificationSource.fetch()).thenReturn(page);
            if(five) {var w=new Apple5SpecificationRefreshWorker(true,catalogProperties,products,jdbc,appleSpecificationSource,transactionManager);w.refresh();w.refresh();}
            else {var w=new AppleSpecificationRefreshWorker(true,catalogProperties,products,jdbc,appleSpecificationSource,transactionManager);w.refresh();w.refresh();}
            var updated=products.findById(p.id()).orElseThrow();
            assertThat(CompatibilityMatcher.check(com.decisionassistant.decision.DecisionTypes.TemplateKey.EARBUDS,"iOS",updated.usableFacts(Instant.now()),null,true).status()).isEqualTo(RequirementStatus.MEETS);
            assertThat(updated.usableOffer().fetchedAt()).isEqualTo(priceAt);
            assertThat(jdbc.queryForObject("select next_attempt_at from catalog_products where id=?",java.sql.Timestamp.class,p.id())).isEqualTo(next);
            assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at>now()+interval '6 days'",Integer.class,p.id())).isEqualTo(1);
        }
        verify(appleSpecificationSource,times(1)).fetch();verify(appleSpecificationSource,times(1)).fetchAirpods5();
    }
    @Test void samsungBasicAudioAndAncReachBothPlatformsWithOneWeeklyReview() throws Exception {
        CatalogImporter.Entry entry;
        try(var stream=new org.springframework.core.io.ClassPathResource("catalog/earbuds.json").getInputStream()) {
            entry=Arrays.stream(json.readValue(stream,CatalogImporter.Entry[].class)).filter(e->e.id().equals("samsung-galaxy-buds4-white")).findFirst().orElseThrow();
        }
        var old=Instant.now().minus(Duration.ofDays(91));
        var facts=entry.facts().stream().map(f->new CatalogProduct.Fact(new ProductFact(f.evidence().name(),f.evidence().value(),f.evidence().sourceUrl(),f.evidence().quote(),old,"UNREVIEWED"),f.cycle())).toList();
        var p=new CatalogProduct(entry.id());p.register(entry.revision(),entry.name(),entry.purchaseUrl(),entry.expectedIdentity(),facts,true,"Samsung",CatalogProduct.BrandStatus.KNOWN);
        var priceAt=Instant.now().minusSeconds(60);p.attempted(priceAt);
        p.observed(new OfficialProduct(entry.name(),entry.expectedIdentity(),new OfficialOffer(entry.purchaseUrl(),"삼성닷컴",BigDecimal.valueOf(220200),"KRW",null,priceAt,"즉시 할인",CatalogProperties.VERSION),"","즉시 할인 적용가 220,200원"));
        products.saveAndFlush(p);
        var next=jdbc.queryForObject("select next_attempt_at from catalog_products where id=?",java.sql.Timestamp.class,entry.id());
        var source=mock(SamsungBuds4SpecificationSource.class);
        when(source.fetch()).thenReturn(com.decisionassistant.guidance.SamsungBuds4VerifierTest.SPEC_HTML);
        var worker=new SamsungBuds4SpecificationRefreshWorker(true,catalogProperties,products,jdbc,source,transactionManager);
        worker.refresh();worker.refresh();
        assertThat(products.findById(entry.id()).orElseThrow().usableFacts(Instant.now())).hasSize(2).allMatch(f->f.fetchedAt().isAfter(old));
        assertThat(products.findById(entry.id()).orElseThrow().usableOffer().fetchedAt()).isEqualTo(priceAt);
        assertThat(jdbc.queryForObject("select next_attempt_at from catalog_products where id=?",java.sql.Timestamp.class,entry.id())).isEqualTo(next);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at>now()+interval '6 days'",Integer.class,entry.id())).isEqualTo(1);
        verify(source,times(1)).fetch();
        for(var platform:List.of("Android","iOS")) {
            var body=BODY.replace("50000","250000").replace("Android",platform);
            var response=mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
            var id=json.readTree(response).path("id").asText();
            mvc.perform(get("/api/v1/decisions/"+id).with(owner))
                    .andExpect(jsonPath("$.guidance.candidateSuggestions[0].officialOffer.price").value(220200))
                    .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("RECOMMENDED"))
                    .andExpect(jsonPath("$.guidance.candidateSuggestions[0].compatibilityCheck.status").value("MEETS"))
                    .andExpect(jsonPath("$.guidance.candidateSuggestions[0].requirementChecks[0].status").value("MEETS"));
        }
        verifyNoInteractions(search,web,ai);
    }

    @Test void jblReviewsPersistOncePerWeekAndReachAndroidAncRecommendation() throws Exception {
        CatalogImporter.Entry entry;
        try (var stream = new org.springframework.core.io.ClassPathResource("catalog/earbuds.json").getInputStream()) {
            entry = Arrays.stream(json.readValue(stream, CatalogImporter.Entry[].class)).filter(e -> e.id().equals("jbl-tune-beam2-black")).findFirst().orElseThrow();
        }
        var old = Instant.now().minus(Duration.ofDays(91));
        var facts = entry.facts().stream().map(f -> new CatalogProduct.Fact(new ProductFact(f.evidence().name(), f.evidence().value(),
                f.evidence().sourceUrl(), f.evidence().quote(), old, "UNREVIEWED"), f.cycle())).toList();
        var p = new CatalogProduct(entry.id());
        p.register(entry.revision(),entry.name(),entry.purchaseUrl(),entry.expectedIdentity(),facts,true,"JBL",CatalogProduct.BrandStatus.KNOWN);
        var priceAt = Instant.now().minusSeconds(60);
        p.attempted(priceAt);
        p.observed(new OfficialProduct(entry.name(),entry.expectedIdentity(),new OfficialOffer(entry.purchaseUrl(),"삼성닷컴 JBL 공식 판매",
                BigDecimal.valueOf(99000),"KRW",null,priceAt,"기준가",CatalogProperties.VERSION),"","기준가 99,000원"));
        products.saveAndFlush(p);
        var source = mock(JblTuneBeam2SpecificationSource.class);
        when(source.fetch()).thenReturn(com.decisionassistant.guidance.JblTuneBeam2VerifierTest.SPEC_HTML);
        var worker = new JblTuneBeam2SpecificationRefreshWorker(true,catalogProperties,products,jdbc,source,transactionManager);
        worker.refresh(); worker.refresh();
        var refreshed = products.findById(entry.id()).orElseThrow();
        assertThat(refreshed.usableFacts(Instant.now())).hasSize(2).allMatch(f -> f.fetchedAt().isAfter(old));
        assertThat(refreshed.usableOffer().fetchedAt()).isEqualTo(priceAt);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at > now()+interval '6 days'",Integer.class,entry.id())).isEqualTo(1);
        verify(source,times(1)).fetch();
        var response=mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(BODY.replace("50000","100000"))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var id=json.readTree(response).path("id").asText();
        mvc.perform(get("/api/v1/decisions/"+id).with(owner))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("RECOMMENDED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].officialOffer.price").value(99000))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].compatibilityCheck.status").value("MEETS"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].requirementChecks[0].status").value("MEETS"));
        verifyNoInteractions(search,web,ai);
    }

    @Test void ct06ReviewPersistsAndReservesOncePerWeek() throws Exception {
        var id = "qcy-ct06"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://qcystore.co.kr/product/detail.html?product_no=994";
        var name = "QCY CT06 오픈형 귀찌 무선 블루투스 이어폰 러닝 자전거 운동용 이어커프";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "qcy:test", List.of(
                new CatalogProduct.Fact(new ProductFact("형태", "오픈형", url, "오픈형", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(specificationSource.fetchCt06()).thenReturn("<title>" + name + " - QCY스토어</title><h1>" + name + "</h1>"
                + "<link rel='canonical' href='https://qcystore.co.kr/product/model/994/'>"
                + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + name + "\",\"productGroupID\":\"cafe24_ylintlshop_1_994\"}</script>");
        var worker = new Ct06SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        worker.refresh(); worker.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at > now() + interval '6 days'", Integer.class, id)).isEqualTo(1);
        verify(specificationSource, times(1)).fetchCt06();
    }
    @Test void ht08ReviewPersistsAndReservesOncePerWeek() throws Exception {
        var id = "qcy-ht08-pro-plus"; var old = Instant.now().minus(Duration.ofDays(91));
        var source = "https://qcystore.co.kr/article/%EB%A7%A4%EA%B1%B0%EC%A7%84/8/16170/";
        var name = "QCY HT08 멜로버즈 프로 플러스 블루투스 이어폰 노이즈캔슬링 / 블랙";
        var title = "QCY, 적응형 노이즈 캔슬링 블루투스 이어폰 ‘HT08 멜로버즈 프로 플러스’ 출시";
        var p = new CatalogProduct(id);
        p.register(1, name, "https://qcystore.co.kr/product/detail.html?product_no=977", "qcy:test", List.of(
                new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", source, "적응형 액티브 노이즈 캔슬링 기능", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(specificationSource.fetchHt08Article()).thenReturn("<title>" + title + " 도매특판 - QCY스토어</title>"
                + "<form id='BoardDelForm'><input id='no' name='no' value='16170'><div id='gd' class='xans-board-read'>"
                + "<div class='titleArea'><h2>" + title + "</h2></div><div class='detail'><div class='fr-view-article'>"
                + "QCY HT08 멜로버즈 프로 플러스는 적응형 액티브 노이즈 캔슬링 기능으로 작동한다.</div></div></div></form>");
        var worker = new Ht08SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        worker.refresh(); worker.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at > now() + interval '6 days'", Integer.class, id)).isEqualTo(1);
        verify(specificationSource, times(1)).fetchHt08Article();
    }
    @Test void minorIvReviewPersistsAndReservesOncePerWeek() throws Exception {
        var id = "marshall-minor-iv-black"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://www.marshall.com/kr/ko/product/minor-iv?pid=1006653";
        var p = new CatalogProduct(id);
        p.register(1, "MINOR IV", url, "marshall-kr:1006653", List.of(
                new CatalogProduct.Fact(new ProductFact("방수", "IPX4", url, "이어버드 IPX4", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(marshallSpecificationSource.fetchMinorIv()).thenReturn("<link rel='canonical' href='" + url + "'><h1>MINOR IV</h1>"
                + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"MINOR IV\",\"sku\":\"1006653\",\"url\":\"" + url + "\"}</script>"
                + "<div><div>방수</div><div>이어버드 IPX4</div></div>");
        var worker = new MinorIvSpecificationRefreshWorker(true, catalogProperties, products, jdbc, marshallSpecificationSource, transactionManager);
        worker.refresh(); worker.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at > now() + interval '6 days'", Integer.class, id)).isEqualTo(1);
        verify(marshallSpecificationSource, times(1)).fetchMinorIv();
    }
    @Test void p41iRefreshStoresDiscountAndAnc() throws Exception {
        var id = "anker-p41i-a3937"; var url = "https://ankerkorea.co.kr/product/detail.html?product_no=91";
        var source = "https://www.ankerjapan.com/products/a3937"; var old = Instant.now().minus(Duration.ofDays(91));
        var name = "앤커 사운드코어 P41i 노이즈캔슬링 블루투스이어폰 A3937";
        var quote = "周囲の騒音レベルに応じてノイズキャンセリングの強さを自動で調節";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "anker-kr:91", List.of(new CatalogProduct.Fact(
                new ProductFact("ANC 지원", "지원", source, quote, old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(web.scrapeProduct(url)).thenReturn(new WebEvidenceProvider.Page("", "", AnkerP41iVerifierTest.page(), url));
        worker.refreshNext();
        assertThat(products.findById(id).orElseThrow().usableOffer().price()).isEqualByComparingTo("69900");
        when(ankerP41iSpecificationSource.fetch()).thenReturn(AnkerP41iVerifierTest.spec());
        var spec = new AnkerP41iSpecificationRefreshWorker(true, catalogProperties, products, jdbc, ankerP41iSpecificationSource, transactionManager);
        spec.refresh(); spec.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at > now() + interval '6 days'", Integer.class, id)).isEqualTo(1);
        verify(ankerP41iSpecificationSource, times(1)).fetch();
        var body = BODY.replace("\"maxBudget\":50000", "\"maxBudget\":100000").replace("\"compatibility\":\"Android\",", "");
        var result = mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var decision = json.readTree(result).path("id").asText();
        mvc.perform(get("/api/v1/decisions/" + decision).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].officialOffer.price").value(69900))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("RECOMMENDED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].requirementChecks[0].status").value("MEETS"));
    }
    @Test void libertyProRefreshKeepsUnverifiedWaterSeparateFromVerifiedAnc() throws Exception {
        var id = "anker-liberty5-pro-d1203"; var url = "https://ankerkorea.co.kr/product/detail.html?product_no=154";
        var source = "https://www.ankerjapan.com/products/d1203"; var old = Instant.now().minus(Duration.ofDays(91));
        var p = new CatalogProduct(id);
        p.register(1, "앤커 사운드코어 리버티 5 프로 무선 블루투스 이어폰 D1203", url, "anker-kr:154",
                List.of(new CatalogProduct.Fact(new ProductFact("방수", "IP55", source, "IP55", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE),
                        new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", source, "ウルトラノイズキャンセリング 4.0を搭載", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(ankerLibertyProSpecificationSource.fetch()).thenReturn("<title>Soundcore Liberty 5 Pro | ワイヤレスイヤホンの製品情報 | Anker Japan 公式オンラインストア</title>"
                + "<link rel='canonical' href='" + source + "'><h1>Soundcore Liberty 5 Pro</h1>"
                + "<div class='pfs-text'><h3>Anker史上最高(※1)のノイズキャンセリング</h3>"
                + "<p>究極の静けさを実現する、ウルトラノイズキャンセリング 4.0を搭載。</p></div>");
        var spec = new AnkerLibertyProSpecificationRefreshWorker(true, catalogProperties, products, jdbc, ankerLibertyProSpecificationSource, transactionManager);
        spec.refresh();
        var facts = products.findById(id).orElseThrow().usableFacts(Instant.now());
        assertThat(facts).filteredOn(f -> f.name().equals("ANC 지원")).singleElement().satisfies(f -> assertThat(f.fetchedAt()).isAfter(old));
        assertThat(facts).filteredOn(f -> f.name().equals("방수")).singleElement().satisfies(f ->
                assertThat(f.fetchedAt()).isBetween(old.minusSeconds(1), old.plusSeconds(1)));
    }
    @Test void libertyProRefreshStoresDiscountAndWaterResistance() throws Exception {
        var id = "anker-liberty5-pro-d1203"; var url = "https://ankerkorea.co.kr/product/detail.html?product_no=154";
        var source = "https://www.ankerjapan.com/products/d1203"; var old = Instant.now().minus(Duration.ofDays(91));
        var name = "앤커 사운드코어 리버티 5 프로 무선 블루투스 이어폰 D1203";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "anker-kr:154", List.of(new CatalogProduct.Fact(
                new ProductFact("방수", "IP55", source, "IP55", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE),
                new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", source, "ウルトラノイズキャンセリング 4.0を搭載", old, "UNREVIEWED"),
                        CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        var colors = new String[]{"미드나잇 블랙", "펄 화이트", "스카이 블루", "실버 핑크"};
        var variants = new ArrayList<Map<String, Object>>(); var stocks = new LinkedHashMap<String, Object>();
        var options = new StringBuilder("<option value='*'>선택</option>");
        for (int i = 0; i < colors.length; i++) {
            var color = colors[i]; var code = "P00000FY000" + (char)('A' + i);
            variants.add(Map.of("@type", "Product", "name", name + " " + color, "sku", "cafe24_ankerkr_1_154_" + code,
                    "additionalProperty", List.of(Map.of("@type", "PropertyValue", "name", "색상선택", "value", color)),
                    "offers", Map.of("@type", "Offer", "url", "https://ankerkorea.co.kr/product/anker/154/?item_code=" + code,
                            "price", 249900, "priceCurrency", "KRW", "availability", "https://schema.org/InStock",
                            "priceValidUntil", LocalDate.now(ZoneId.of("Asia/Seoul")).plusYears(2) + " 00:00")));
            stocks.put(code, Map.of("option_value", color, "is_selling", "T", "is_display", "T", "is_auto_soldout", "F", "is_reserve_stat", "N",
                    "option_price", 249900, "stock_price", "0.00", "origin_option_added_price", "0.00"));
            options.append("<option value='").append(color).append("'>").append(color).append("</option>");
        }
        var group = json.writeValueAsString(Map.of("@type", "ProductGroup", "name", name, "productGroupID", "cafe24_ankerkr_1_154",
                "variesBy", List.of("색상선택"), "hasVariant", variants));
        var stock = json.writeValueAsString(stocks).replace("\\", "\\\\").replace("\"", "\\\"");
        var html = "<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/154/'><script type='application/ld+json'>" + group
                + "</script><script>var option_stock_data = '" + stock + "';var product_sale_price = 214900;</script>"
                + "<div class='xans-product-detail'><table><tr><th>판매가</th><td><strong id='span_product_price_text'>249,900원</strong></td></tr>"
                + "<tr><th>할인가</th><td><span id='span_optimum_discount_price'>214,900원</span></td></tr></table>"
                + "<select product_type='product_option' option_product_no='154' option_title='색상선택'>" + options + "</select>"
                + "<div class='productAction'><a><span id='actionBuy'>구매하기</span></a></div></div>";
        when(web.scrapeProduct(url)).thenReturn(new WebEvidenceProvider.Page("", "", html, url));
        worker.refreshNext();
        assertThat(products.findById(id).orElseThrow().usableOffer().price()).isEqualByComparingTo("214900");
        when(ankerLibertyProSpecificationSource.fetch()).thenReturn("<title>Soundcore Liberty 5 Pro | ワイヤレスイヤホンの製品情報 | Anker Japan 公式オンラインストア</title>"
                + "<link rel='canonical' href='" + source + "'><h1>Soundcore Liberty 5 Pro</h1>"
                + "<div class='pfs-text'><h3>IP55 防塵・防水規格</h3><p>IP55の防塵・防水規格に対応</p></div>"
                + "<div class='pfs-text'><h3>Anker史上最高(※1)のノイズキャンセリング</h3>"
                + "<p>究極の静けさを実現する、ウルトラノイズキャンセリング 4.0を搭載。</p></div>");
        var spec = new AnkerLibertyProSpecificationRefreshWorker(true, catalogProperties, products, jdbc, ankerLibertyProSpecificationSource, transactionManager);
        spec.refresh(); spec.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now())).hasSize(2)
                .allSatisfy(fact -> assertThat(fact.fetchedAt()).isAfter(old));
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at > now() + interval '6 days'", Integer.class, id)).isEqualTo(1);
        verify(ankerLibertyProSpecificationSource, times(1)).fetch();
        var body = BODY.replace("\"maxBudget\":50000", "\"maxBudget\":250000").replace("\"compatibility\":\"Android\",", "");
        var result = mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var decision = json.readTree(result).path("id").asText();
        mvc.perform(get("/api/v1/decisions/" + decision).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("RECOMMENDED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].requirementChecks[0].status").value("MEETS"));
    }
    @Test void libertyRefreshStoresDiscountAncAndMultipointWithOneSpecificationFetch() throws Exception {
        var id = "anker-liberty5-a3957"; var url = "https://ankerkorea.co.kr/product/detail.html?product_no=40";
        var source = "https://www.soundcore.com/products/a3957-liberty-5-tws-earbuds"; var old = Instant.now().minus(Duration.ofDays(91));
        var name = "앤커 사운드코어 리버티5 노이즈캔슬링 블루투스 이어폰 A3957";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "anker-kr:40", List.of(new CatalogProduct.Fact(
                new ProductFact("ANC 지원", "지원", source, "Real-Time Adaptive ANC 3.0", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE),
                new CatalogProduct.Fact(new ProductFact("호환성", "멀티포인트", source, "Multipoint Connection Yes", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.SOFTWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        var colors = new String[]{"블랙", "화이트"};
        var variants = new ArrayList<Map<String, Object>>(); var stocks = new LinkedHashMap<String, Object>();
        var options = new StringBuilder("<option value='*'>선택</option>");
        for (int i = 0; i < colors.length; i++) {
            var color = colors[i]; var code = "P00000BO000" + (char)('B' + i);
            variants.add(Map.of("@type", "Product", "name", name + " " + color, "sku", "cafe24_ankerkr_1_40_" + code,
                    "additionalProperty", List.of(Map.of("@type", "PropertyValue", "name", "옵션선택", "value", color)),
                    "offers", Map.of("@type", "Offer", "url", "https://ankerkorea.co.kr/product/anker/40/?item_code=" + code,
                            "price", 139990, "priceCurrency", "KRW", "availability", "https://schema.org/InStock",
                            "priceValidUntil", LocalDate.now(ZoneId.of("Asia/Seoul")).plusYears(2) + " 00:00")));
            stocks.put(code, Map.of("option_value", color, "is_selling", "T", "is_display", "T", "is_auto_soldout", "F", "is_reserve_stat", "N",
                    "option_price", 139990, "stock_price", "0.00", "origin_option_added_price", "0.00"));
            options.append("<option value='").append(color).append("'>").append(color).append("</option>");
        }
        var group = json.writeValueAsString(Map.of("@type", "ProductGroup", "name", name, "productGroupID", "cafe24_ankerkr_1_40",
                "variesBy", List.of("옵션선택"), "hasVariant", variants));
        var stock = json.writeValueAsString(stocks).replace("\\", "\\\\").replace("\"", "\\\"");
        var html = "<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/40/'><script type='application/ld+json'>" + group
                + "</script><script>var option_stock_data = '" + stock + "';var product_sale_price = 99900;</script>"
                + "<div class='xans-product-detail'><table><tr><th>판매가</th><td><strong id='span_product_price_text'>139,990원</strong></td></tr>"
                + "<tr><th>할인가</th><td><span id='span_optimum_discount_price'>99,900원</span></td></tr></table>"
                + "<select product_type='product_option' option_product_no='40' option_title='옵션선택'>" + options + "</select>"
                + "<div class='productAction'><a><span id='actionBuy'>구매하기</span></a></div></div>";
        when(web.scrapeProduct(url)).thenReturn(new WebEvidenceProvider.Page("", "", html, url));
        worker.refreshNext();
        assertThat(products.findById(id).orElseThrow().usableOffer().price()).isEqualByComparingTo("99900");
        when(ankerLibertySpecificationSource.fetch()).thenReturn("<title>soundcore Liberty 5 | Noise-Cancelling Earbuds with Dolby 3D Audio</title>"
                + "<link rel='canonical' href='" + source + "'><h1>soundcore Liberty 5 | Noise-Cancelling Earbuds with Dolby Audio</h1>"
                + "<meta name='description' content='Buy soundcore Liberty 5 earbuds with Dolby 3D Audio, adaptive ANC, and premium sound.'><strong>Real-Time Adaptive ANC 3.0:</strong>"
                + "<div><h2>Specs</h2><table><tr><td>Multipoint Connection</td><td>Yes</td></tr></table></div>");
        var spec = new AnkerLibertySpecificationRefreshWorker(true, catalogProperties, products, jdbc, ankerLibertySpecificationSource, transactionManager);
        spec.refresh(); spec.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now())).hasSize(2).allMatch(f -> f.fetchedAt().isAfter(old));
        verify(ankerLibertySpecificationSource, times(1)).fetch();
        var body = BODY.replace("\"maxBudget\":50000", "\"maxBudget\":100000").replace("Android", "멀티포인트");
        var result = mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var decision = json.readTree(result).path("id").asText();
        mvc.perform(get("/api/v1/decisions/" + decision).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].officialOffer.price").value(99900))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].compatibilityCheck.status").value("MEETS"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("RECOMMENDED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].requirementChecks[0].status").value("MEETS"));
    }
    @Test void aeroclipRefreshStoresDiscountAndOpenForm() throws Exception {
        var id = "anker-aeroclip-a3388"; var url = "https://ankerkorea.co.kr/product/detail.html?product_no=45";
        var name = "앤커 사운드코어 에어로클립 오픈형 블루투스이어폰 A3388"; var old = Instant.now().minus(Duration.ofDays(91));
        var p = new CatalogProduct(id);
        p.register(1, name, url, "anker-kr:45", List.of(new CatalogProduct.Fact(
                new ProductFact("형태", "오픈형", url, "오픈형", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        var colors = new String[]{"블랙", "화이트", "핑크", "블루"};
        var variants = new ArrayList<Map<String, Object>>(); var stocks = new LinkedHashMap<String, Object>();
        var options = new StringBuilder("<option value='*'>선택</option>");
        for (int i = 0; i < colors.length; i++) {
            var color = colors[i]; var code = "P00000BT000" + (char)('B' + i);
            variants.add(Map.of("@type", "Product", "name", name + " " + color, "sku", "cafe24_ankerkr_1_45_" + code,
                    "additionalProperty", List.of(Map.of("@type", "PropertyValue", "name", "색상선택", "value", color)),
                    "offers", Map.of("@type", "Offer", "url", "https://ankerkorea.co.kr/product/anker/45/?item_code=" + code,
                            "price", 159990, "priceCurrency", "KRW", "availability", "https://schema.org/InStock",
                            "priceValidUntil", LocalDate.now(ZoneId.of("Asia/Seoul")).plusYears(2) + " 00:00")));
            stocks.put(code, Map.of("option_value", color, "is_selling", "T", "is_display", "T", "is_auto_soldout", "F", "is_reserve_stat", "N",
                    "option_price", 159990, "stock_price", "0.00", "origin_option_added_price", "0.00"));
            options.append("<option value='").append(color).append("'>").append(color).append("</option>");
        }
        var group = json.writeValueAsString(Map.of("@type", "ProductGroup", "name", name, "productGroupID", "cafe24_ankerkr_1_45",
                "variesBy", List.of("색상선택"), "hasVariant", variants));
        var stock = json.writeValueAsString(stocks).replace("\\", "\\\\").replace("\"", "\\\"");
        var html = "<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/45/'><script type='application/ld+json'>" + group
                + "</script><script>var option_stock_data = '" + stock + "';var product_sale_price = 129900;</script>"
                + "<div class='xans-product-detail'><table><tr><th>판매가</th><td><strong id='span_product_price_text'>159,990원</strong></td></tr>"
                + "<tr><th>할인가</th><td><span id='span_optimum_discount_price'>129,900원</span></td></tr></table>"
                + "<select product_type='product_option' option_product_no='45' option_title='색상선택'>" + options + "</select>"
                + "<div class='productAction'><a><span id='actionBuy'>구매하기</span></a></div></div>";
        when(web.scrapeProduct(url)).thenReturn(new WebEvidenceProvider.Page("", "", html, url));
        worker.refreshNext();
        assertThat(products.findById(id).orElseThrow().usableOffer().price()).isEqualByComparingTo("129900");
        when(ankerAeroclipSpecificationSource.fetch()).thenReturn("<title>에어로클립 오픈형 러닝 블루투스이어폰 A3388</title><h1>" + name + "</h1>"
                + "<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/45/'>"
                + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + name + "\",\"productGroupID\":\"cafe24_ankerkr_1_45\"}</script>");
        var spec = new AnkerAeroclipSpecificationRefreshWorker(true, catalogProperties, products, jdbc, ankerAeroclipSpecificationSource, transactionManager);
        spec.refresh(); spec.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        verify(ankerAeroclipSpecificationSource, times(1)).fetch();
    }
    @Test void ankerRefreshStoresDiscountAndMatchingAncEvidence() throws Exception {
        var id = "anker-p31i-d1202"; var url = "https://ankerkorea.co.kr/product/detail.html?product_no=43";
        var source = "https://www.ankerjapan.com/products/d1202"; var old = Instant.now().minus(Duration.ofDays(91));
        var name = "앤커 사운드코어 P31i(R60i NC) 노이즈캔슬링 무선 블루투스 이어폰 D1202";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "anker-kr:43", List.of(new CatalogProduct.Fact(
                new ProductFact("ANC 지원", "지원", source, "アクティブノイズキャンセリング搭載", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        var colors = new String[]{"블랙", "블루", "핑크", "화이트"};
        var variants = new ArrayList<Map<String, Object>>(); var stocks = new LinkedHashMap<String, Object>();
        var options = new StringBuilder("<option value='*'>선택</option>");
        for (int i = 0; i < colors.length; i++) {
            var color = colors[i]; var code = "P00000BR000" + (char)('B' + i);
            variants.add(Map.of("@type", "Product", "name", name + " " + color, "sku", "cafe24_ankerkr_1_43_" + code,
                    "additionalProperty", List.of(Map.of("@type", "PropertyValue", "name", "색상선택", "value", color)),
                    "offers", Map.of("@type", "Offer", "url", "https://ankerkorea.co.kr/product/anker/43/?item_code=" + code,
                            "price", 59990, "priceCurrency", "KRW", "availability", "https://schema.org/InStock",
                            "priceValidUntil", LocalDate.now(ZoneId.of("Asia/Seoul")).plusYears(2) + " 00:00")));
            stocks.put(code, Map.of("option_value", color, "is_selling", "T", "is_display", "T", "is_auto_soldout", "F", "is_reserve_stat", "N",
                    "option_price", 59990, "stock_price", "0.00", "origin_option_added_price", "0.00"));
            options.append("<option value='").append(color).append("'>").append(color).append("</option>");
        }
        var group = json.writeValueAsString(Map.of("@type", "ProductGroup", "name", name, "productGroupID", "cafe24_ankerkr_1_43",
                "variesBy", List.of("색상선택"), "hasVariant", variants));
        var stock = json.writeValueAsString(stocks).replace("\\", "\\\\").replace("\"", "\\\"");
        var html = "<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/43/'><script type='application/ld+json'>" + group
                + "</script><script>var option_stock_data = '" + stock + "';var product_sale_price = 39900;</script>"
                + "<div class='xans-product-detail'><table><tr><th>판매가</th><td><strong id='span_product_price_text'>59,990원</strong></td></tr>"
                + "<tr><th>할인가</th><td><span id='span_optimum_discount_price'>39,900원</span></td></tr></table>"
                + "<select product_type='product_option' option_product_no='43' option_title='색상선택'>" + options + "</select>"
                + "<div class='productAction'><a><span id='actionBuy'>구매하기</span></a></div></div>";
        when(web.scrapeProduct(url)).thenReturn(new WebEvidenceProvider.Page("", "", html, url));
        worker.refreshNext();
        assertThat(products.findById(id).orElseThrow().usableOffer().price()).isEqualByComparingTo("39900");
        when(ankerSpecificationSource.fetch()).thenReturn("<title>Soundcore P31i | 完全ワイヤレスイヤホンの製品情報 | Anker Japan 公式オンラインストア</title>"
                + "<link rel='canonical' href='" + source + "'><h1>Soundcore P31i</h1>"
                + "<meta name='description' content='Soundcore P31iならAnker (アンカー) Japan 公式オンラインストア。アクティブノイズキャンセリング搭載。'>");
        var spec = new AnkerP31iSpecificationRefreshWorker(true, catalogProperties, products, jdbc, ankerSpecificationSource, transactionManager);
        spec.refresh(); spec.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        verify(ankerSpecificationSource, times(1)).fetch();
        var body = BODY.replace("\"compatibility\":\"Android\",", "");
        var result = mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var decision = json.readTree(result).path("id").asText();
        mvc.perform(get("/api/v1/decisions/" + decision).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].officialOffer.price").value(39900))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("RECOMMENDED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].requirementChecks[0].status").value("MEETS"));
    }
    @Test void bosePriceRefreshDoesNotInventAncEvidence() throws Exception {
        var id = "bose-qc-earbuds-ice-blue"; var url = "https://www.bose.co.kr/357/?idx=307";
        var name = "[New Launch] BOSE 보스 QC 이어버드(New)(아이스 블루)";
        var option = "O20260113696597912a514";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "bose-kr:307", List.of(), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        var html = "<link rel='canonical' href='" + url + "'><script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"" + name
                + "\",\"brand\":{\"name\":\"BOSE\"},\"offers\":{\"@type\":\"Offer\",\"price\":229000,\"priceCurrency\":\"KRW\","
                + "\"url\":\"https://bose.co.kr/shop_view/?idx=307\",\"availability\":\"http://schema.org/InStock\"}}</script>"
                + "<div id='prod_goods_form'><h1 class='view_tit'>" + name + "</h1><div class='pay_detail'><span class='real_price'>229,000원</span></div>"
                + "<div id='prod_options'><label data-opttype='color' data-optcode='" + option + "' data-title='아이스 블루 (229,000원)'>"
                + "<input type='radio' value='" + option + "'></label></div><div class='buy_btns pc'><a class='_btn_buy' data-bs-prod-code='s2026011323a13db67b522'>구매하기</a></div></div>";
        when(web.scrapeProduct(url)).thenReturn(new WebEvidenceProvider.Page("", "", html, url));
        worker.refreshNext();
        assertThat(products.findById(id).orElseThrow().usableOffer().price()).isEqualByComparingTo("229000");
        assertThat(jdbc.queryForObject("select outcome from catalog_observations where product_id=?", String.class, id)).isEqualTo("VERIFIED");
        var body = BODY.replace("\"maxBudget\":50000", "\"maxBudget\":500000").replace("\"compatibility\":\"Android\",", "");
        var result = mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var decision = json.readTree(result).path("id").asText();
        mvc.perform(get("/api/v1/decisions/" + decision).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].priceStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("UNKNOWN"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].requirementChecks[0].status").value("UNKNOWN"));
    }
    @Test void sennheiserPriceRefreshPersistsValidatedOfferAndSupportsRecommendations() throws Exception {
        var id = "sennheiser-momentum-tw5";
        var url = "https://kr.sennheiser-hearing.com/product/detail.html?product_no=731";
        var canonical = "https://kr.sennheiser-hearing.com/product/모멘텀-트루-와이어리스-5/731/";
        var p = new CatalogProduct(id);
        p.register(1, "모멘텀 트루 와이어리스 5", url, "sennheiser-kr:cafe24_bnispace_1_731", List.of(
                new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", url, "하이브리드 적응형 ANC", Instant.now(), "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        var colors = new String[]{"블랙 그래파이트", "크림", "데님", "라벤더", "코퍼"};
        var variants = new ArrayList<Map<String, Object>>(); var options = new StringBuilder("<option value='*'>선택</option>");
        for (int i = 0; i < colors.length; i++) {
            var color = colors[i]; var code = "P0000BCD000" + (char)('B' + i);
            variants.add(Map.of("@type", "Product", "name", "모멘텀 트루 와이어리스 5 " + color, "color", color,
                    "sku", "cafe24_bnispace_1_731_" + code, "offers", Map.of("@type", "Offer", "price", 429000,
                    "priceCurrency", "KRW", "availability", "https://schema.org/InStock", "url", canonical + "?item_code=" + code)));
            options.append("<option value='").append(color).append("'>").append(color).append("</option>");
        }
        var data = json.writeValueAsString(Map.of("@type", "ProductGroup", "name", "모멘텀 트루 와이어리스 5",
                "productGroupID", "cafe24_bnispace_1_731", "variesBy", List.of("color"), "hasVariant", variants));
        var html = "<link rel='canonical' href='" + canonical + "'><script type='application/ld+json'>" + data + "</script>"
                + "<div class='xans-product-detail'><span class='senn-final-price'>₩429,000</span><select product_type='product_option' option_product_no='731' option_title='컬러'>"
                + options + "</select><div class='productAction'><a class='btnSubmit gFull' href='#none'><span id='actionBuy'>바로 구매하기</span></a></div></div>";
        when(web.scrapeProduct(url)).thenReturn(new WebEvidenceProvider.Page("", "", html, url));
        worker.refreshNext();
        assertThat(products.findById(id).orElseThrow().usableOffer().price()).isEqualByComparingTo("429000");
        assertThat(jdbc.queryForObject("select outcome from catalog_observations where product_id=?", String.class, id)).isEqualTo("VERIFIED");
        assertThat(jdbc.queryForObject("select calls from catalog_monthly_usage", Integer.class)).isEqualTo(1);
        var body = BODY.replace("\"maxBudget\":50000", "\"maxBudget\":500000").replace("\"compatibility\":\"Android\",", "");
        var result = mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var decision = json.readTree(result).path("id").asText();
        mvc.perform(get("/api/v1/decisions/" + decision).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.discovery.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].name").value("모멘텀 트루 와이어리스 5"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].officialOffer.price").value(429000))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].priceStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("RECOMMENDED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].requirementChecks[0].status").value("MEETS"));
        var lowBudget = body.replace("\"maxBudget\":500000", "\"maxBudget\":400000");
        var lowResult = mvc.perform(post("/api/v1/decisions").with(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(lowBudget))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var lowDecision = json.readTree(lowResult).path("id").asText();
        mvc.perform(get("/api/v1/decisions/" + lowDecision).with(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].priceStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.guidance.candidateSuggestions[0].recommendationGroup").value("BELOW"));
    }
    @Test void sennheiserReviewsMatchingFactAndKeepsChangedFactUnconfirmed() throws Exception {
        var id = "sennheiser-momentum-tw5"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://kr.sennheiser-hearing.com/product/detail.html?product_no=731";
        var p = new CatalogProduct(id);
        p.register(1, "모멘텀 트루 와이어리스 5", url, "sennheiser-kr:cafe24_bnispace_1_731", List.of(
                new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", url, "하이브리드 적응형 ANC", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE),
                new CatalogProduct.Fact(new ProductFact("방수", "IP54", url, "IP54 방진 및 생활 방수 (이어버드만 해당)", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(sennheiserSpecificationSource.fetch()).thenReturn("<link rel='canonical' href='https://kr.sennheiser-hearing.com/product/모멘텀-트루-와이어리스-5/731/'>"
                + "<h1>모멘텀 트루 와이어리스 5</h1><script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"모멘텀 트루 와이어리스 5\",\"productGroupID\":\"cafe24_bnispace_1_731\"}</script>"
                + "<div class='table-wrapper'><div class='table-row'><div class='label'>액티브 노이즈 캔슬링</div><div class='description'>하이브리드 적응형 ANC</div></div>"
                + "<div class='table-row'><div class='label'>방진·방수 등급</div><div class='description'>IP55</div></div></div>");
        var spec = new SennheiserSpecificationRefreshWorker(true, catalogProperties, products, jdbc, sennheiserSpecificationSource, transactionManager);
        spec.refresh(); spec.refresh();
        var facts = products.findById(id).orElseThrow().usableFacts(Instant.now());
        assertThat(facts.getFirst().fetchedAt()).isAfter(old);
        assertThat(facts.get(1).fetchedAt()).isEqualTo(old);
        verify(sennheiserSpecificationSource, times(1)).fetch();
    }
    @Test void ht10SpecificationRefreshSavesVerifiedAncOnce() throws Exception {
        var id = "qcy-ht10-hires"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://qcystore.co.kr/product/detail.html?product_no=924";
        var name = "QCY HT10 Hi-Res ANC APP 노이즈캔슬링 블루투스 이어폰 LDAC / 블랙";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "qcy:test", List.of(new CatalogProduct.Fact(
                new ProductFact("ANC 지원", "지원", url, "ANC APP 노이즈캔슬링", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(specificationSource.fetchHt10()).thenReturn("<title>" + name + " - QCY스토어</title><h1>" + name + "</h1>"
                + "<link rel='canonical' href='https://qcystore.co.kr/product/model/924/'>"
                + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + name + "\",\"productGroupID\":\"cafe24_ylintlshop_1_924\"}</script>");
        var worker = new Ht10SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        worker.refresh(); worker.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=?", Integer.class, id)).isEqualTo(1);
        verify(specificationSource, times(1)).fetchHt10();
    }
    @Test void t29SpecificationRefreshSavesVerifiedFormOnce() throws Exception {
        var id = "qcy-t29-app"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://qcystore.co.kr/product/detail.html?product_no=709";
        var name = "QCY T29 APP 블루투스이어폰 오픈형 13mm 드라이버";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "qcy:test", List.of(new CatalogProduct.Fact(
                new ProductFact("형태", "오픈형", url, "오픈형", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(specificationSource.fetchT29()).thenReturn("<title>" + name + " - QCY스토어</title><h1>" + name + "</h1>"
                + "<link rel='canonical' href='https://qcystore.co.kr/product/model/709/'>"
                + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + name + "\",\"productGroupID\":\"cafe24_ylintlshop_1_709\"}</script>");
        var worker = new T29SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        worker.refresh(); worker.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=?", Integer.class, id)).isEqualTo(1);
        verify(specificationSource, times(1)).fetchT29();
    }
    @Test void ht20SpecificationRefreshSavesVerifiedFormOnce() throws Exception {
        var id = "qcy-ht20"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://qcystore.co.kr/product/detail.html?product_no=1028";
        var name = "QCY HT20 멜로버즈 블루투스 무선 이어폰 노이즈캔슬링 AI마이크 C타입 커널형 게이밍";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "qcy:test", List.of(new CatalogProduct.Fact(
                new ProductFact("형태", "커널형", url, "커널형", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(specificationSource.fetchHt20()).thenReturn("<title>" + name + " - QCY스토어</title><h1>" + name + "</h1>"
                + "<link rel='canonical' href='https://qcystore.co.kr/product/model/1028/'>"
                + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + name + "\",\"productGroupID\":\"cafe24_ylintlshop_1_1028\"}</script>");
        var worker = new Ht20SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        worker.refresh(); worker.refresh();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=?", Integer.class, id)).isEqualTo(1);
        verify(specificationSource, times(1)).fetchHt20();
    }
    @Test void concurrentSpecificationWorkersShareOneAttempt() throws Exception {
        var id = "qcy-ht16"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://qcystore.co.kr/product/detail.html?product_no=990";
        var p = new CatalogProduct(id);
        p.register(1, "HT16", url, "qcy:test", List.of(new CatalogProduct.Fact(
                new ProductFact("ANC 지원", "지원", url, "ANC 노이즈캔슬링", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        when(specificationSource.fetchHt16()).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
            return "";
        });
        var worker = new Ht16SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var first = executor.submit(worker::refresh);
            try {
                assertThat(entered.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                worker.refresh();
            } finally { release.countDown(); }
            first.get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        verify(specificationSource, times(1)).fetchHt16();
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=?", Integer.class, id)).isEqualTo(1);
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isEqualTo(old);
    }
    @Test void specificationResponseForPreviousRevisionCannotRefreshNewRevision() throws Exception {
        var id = "qcy-ht16"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://qcystore.co.kr/product/detail.html?product_no=990";
        var fact = new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", url, "ANC 노이즈캔슬링", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE);
        var p = new CatalogProduct(id); p.register(1, "HT16", url, "qcy:test", List.of(fact), true, "Test", CatalogProduct.BrandStatus.KNOWN); products.saveAndFlush(p);
        when(specificationSource.fetchHt16()).thenAnswer(call -> {
            var changed = products.findById(id).orElseThrow();
            changed.register(2, "HT16", url, "qcy:test", List.of(fact), true, "Test", CatalogProduct.BrandStatus.KNOWN); products.saveAndFlush(changed);
            var name = "QCY HT16 멜로버즈 무선 블루투스 이어폰 ANC 노이즈캔슬링 블랙";
            return "<title>" + name + " - QCY스토어</title><h1>" + name + "</h1>"
                    + "<link rel='canonical' href='https://qcystore.co.kr/product/model/990/'>"
                    + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + name + "\",\"productGroupID\":\"cafe24_ylintlshop_1_990\"}</script>";
        });
        new Ht16SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager).refresh();
        var updated = products.findById(id).orElseThrow();
        assertThat(updated.revision()).isEqualTo(2);
        assertThat(updated.usableFacts(Instant.now()).getFirst().fetchedAt()).isEqualTo(old);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=?", Integer.class, id)).isEqualTo(1);
    }
    @Test void failedSpecificationRequestKeepsPreviousReviewAndWeeklyLimit() throws Exception {
        var id = "qcy-ht16"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://qcystore.co.kr/product/detail.html?product_no=990";
        var p = new CatalogProduct(id); p.register(1, "HT16", url, "qcy:test", List.of(new CatalogProduct.Fact(
                new ProductFact("ANC 지원", "지원", url, "ANC 노이즈캔슬링", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(specificationSource.fetchHt16()).thenThrow(new IllegalStateException("source unavailable"));
        var worker = new Ht16SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        worker.refresh(); worker.refresh();
        verify(specificationSource, times(1)).fetchHt16();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isEqualTo(old);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=?", Integer.class, id)).isEqualTo(1);
    }
    @Test void audioTechnicaSpecificationReviewPersistsAndRespectsWeeklyInterval() throws Exception {
        var id = "audio-technica-sq1tw2nc";
        var source = "https://www.audio-technica.co.jp/corp/news/detail/1350";
        var quote = "アクティブノイズキャンセリング（ANC）機能を新搭載";
        var old = Instant.now().minus(Duration.ofDays(10));
        var product = new CatalogProduct(id);
        product.register(1, "ATH-SQ1TW2NC", "https://audio-technica.co.kr/product/ath-sq1tw2nc/955/", "audio-technica-kr:cafe24_audiotechnica_1_955",
                List.of(new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", source, quote, old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(product);
        when(audioTechnicaSource.fetch()).thenReturn("<title>完全ワイヤレスイヤホン『ATH-SQ1TW2NC』が登場｜オーディオテクニカ</title><span class='style_bold'>" + quote + "</span>");
        var spec = new AudioTechnicaSpecificationRefreshWorker(true, catalogProperties, products, jdbc, audioTechnicaSource, transactionManager);
        spec.refresh(); spec.refresh();
        verify(audioTechnicaSource, times(1)).fetch();
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at > now() + interval '6 days'", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select jsonb_exists(fact_reviews, 'ANC 지원') from catalog_products where id=?", Boolean.class, id)).isTrue();
    }
    @Test void audioTechnicaAc5SpecReviewKeepsModelAndWeeklyInterval() throws Exception {
        var id = "audio-technica-ac5tw"; var url = "https://audio-technica.co.kr/product/ath-ac5tw/921/";
        var old = Instant.now().minus(Duration.ofDays(10)); var product = new CatalogProduct(id);
        product.register(1, "ATH-AC5TW", url, "audio-technica-kr:cafe24_audiotechnica_1_921",
                List.of(new CatalogProduct.Fact(new ProductFact("형태", "오픈형", url, "무선 오픈이어 이어폰", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(product);
        when(audioTechnicaAc5Source.fetch()).thenReturn("<link rel='canonical' href='" + url + "'><script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"ATH-AC5TW\",\"productGroupID\":\"cafe24_audiotechnica_1_921\"}</script><div class='xans-product-detail'><div class='detail_name'><h2>ATH-AC5TW</h2><p>무선 오픈이어 이어폰</p></div></div>");
        var spec = new AudioTechnicaAc5SpecificationRefreshWorker(true, catalogProperties, products, jdbc, audioTechnicaAc5Source, transactionManager);
        spec.refresh(); spec.refresh();
        verify(audioTechnicaAc5Source, times(1)).fetch();
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at > now() + interval '6 days'", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select jsonb_exists(fact_reviews, '형태') from catalog_products where id=?", Boolean.class, id)).isTrue();
    }
    @Test void boseQcSpecReviewPersistsAndRespectsWeeklyInterval() throws Exception {
        var id = "bose-qc-earbuds-ice-blue";
        var url = "https://www.bose.com/p/earbuds/bose-quietcomfort-headphones/QCEARB24-HEADPHONEIN.html";
        var quote = "Active Noise Cancellation";
        var product = new CatalogProduct(id);
        product.register(1, "QC Earbuds", "https://www.bose.co.kr/357/?idx=307", "bose-kr:307",
                List.of(new CatalogProduct.Fact(new ProductFact("ANC 지원", "지원", url, quote, Instant.now().minus(Duration.ofDays(10)), "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(product);
        when(boseQcSource.fetch()).thenReturn("<link rel='canonical' href='" + url + "'><h1 class='product-name'>Bose QuietComfort Earbuds</h1>"
                + "<input class='color-attribute' data-color='Ice Blue' id='iceblue-qcearb24-headphonein-ddpmnt-ww'>"
                + "<div class='product-description__content'>New Bose QuietComfort Earbuds offer iconic audio, renowned noise cancellation</div>"
                + "<li class='product-carousel__item'><a class='image-container-product-url-label' href='/p/earbuds/bose-quietcomfort-headphones/QCEARB24-HEADPHONEIN.html'>Bose QuietComfort Earbuds</a>"
                + "<p class='product-attribute-name'>Active Noise Cancellation</p><p class='product-attribute-value'>Yes</p></li>");
        var spec = new BoseQcSpecificationRefreshWorker(true, catalogProperties, products, jdbc, boseQcSource, transactionManager);
        spec.refresh(); spec.refresh();
        verify(boseQcSource, times(1)).fetch();
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at > now() + interval '6 days'", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select jsonb_exists(fact_reviews, 'ANC 지원') from catalog_products where id=?", Boolean.class, id)).isTrue();
    }
    @Test void changedProductIdentityDoesNotBypassTheAttemptInterval() {
        var p = product(1, Instant.now());
        p.attempted(Instant.now());
        p = products.saveAndFlush(p);
        var next = jdbc.queryForObject("select next_attempt_at from catalog_products where id=?", java.sql.Timestamp.class, p.id());
        p.register(2, "Buds new", url(2), "qcy-kr:buds new", p.facts(), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        assertThat(p.usableOffer()).isNull();
        assertThat(jdbc.queryForObject("select next_attempt_at from catalog_products where id=?", java.sql.Timestamp.class, p.id())).isEqualTo(next);
        worker.refreshNext();
        verify(web, never()).scrapeProduct(anyString());
        assertThat(jdbc.queryForObject("select count(*) from catalog_monthly_usage", Integer.class)).isZero();
    }
    @Test void refreshBudgetSurvivesFailureAndRepeatedTicks() {
        var expired = Instant.now().minus(Duration.ofDays(4));
        product(1, expired); product(2, null); product(3, null);
        // 기한이 이른 제품부터, 같으면 id 순으로 고른다. 한도 2라 product-3은 선택되지 않아야 한다.
        var due = Instant.now().minus(Duration.ofHours(1)).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("update catalog_products set next_attempt_at=? where id in ('product-1','product-3')", java.sql.Timestamp.from(due));
        jdbc.update("update catalog_products set next_attempt_at=? where id='product-2'", java.sql.Timestamp.from(due.minus(Duration.ofHours(1))));
        // 직전 UTC 달의 소진된 사용량은 이번 달 예약을 막지 않는다.
        var previousMonth = YearMonth.now(ZoneOffset.UTC).minusMonths(1).toString();
        jdbc.update("insert into catalog_monthly_usage(month, calls) values (?, 2)", previousMonth);
        when(web.scrapeProduct(anyString())).thenThrow(new IllegalStateException("private provider error"));
        worker.refreshNext(); worker.refreshNext(); worker.refreshNext(); worker.refreshNext();
        var order = inOrder(web);
        order.verify(web).scrapeProduct(url(2));
        order.verify(web).scrapeProduct(url(1));
        verify(web, times(2)).scrapeProduct(anyString());
        assertThat(jdbc.queryForObject("select calls from catalog_monthly_usage where month=?", Integer.class, YearMonth.now(ZoneOffset.UTC).toString())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select calls from catalog_monthly_usage where month=?", Integer.class, previousMonth)).isEqualTo(2);
        assertThat(worker.monthlyCalls()).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from catalog_observations where outcome='COLLECTION_FAILED' and completed_at is not null and price is null", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from catalog_observations where product_id='product-3'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select last_attempt_at from catalog_products where id='product-3'", java.sql.Timestamp.class)).isNull();
        assertThat(jdbc.queryForObject("select next_attempt_at from catalog_products where id='product-3'", java.sql.Timestamp.class).toInstant()).isEqualTo(due);
        var expiredOffer = products.findById("product-1").orElseThrow().usableOffer();
        assertThat(expiredOffer.fetchedAt()).isEqualTo(expired);
        assertThat(CatalogDiscovery.fresh(expiredOffer, Instant.now())).isFalse();
    }
    @Test void collectionFailureKeepsStillValidPriceAndItsCheckTime() {
        var checkedAt = Instant.now().minus(Duration.ofHours(1));
        product(1, checkedAt);
        when(web.scrapeProduct(url(1))).thenThrow(new IllegalStateException("private provider error"));
        assertThat(worker.refreshDueSummary()).isEqualTo(new CatalogRefreshWorker.RunSummary(1, 0));
        var offer = products.findById("product-1").orElseThrow().usableOffer();
        assertThat(offer.price()).isEqualByComparingTo("20001");
        assertThat(offer.fetchedAt()).isEqualTo(checkedAt);
        assertThat(CatalogDiscovery.fresh(offer, Instant.now())).isTrue();
        assertThat(jdbc.queryForObject("select price_status from catalog_products where id='product-1'", String.class)).isEqualTo("VERIFIED");
        assertThat(jdbc.queryForObject("select count(*) from catalog_observations where outcome='COLLECTION_FAILED' and price is null and currency is null and completed_at >= attempted_at", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from catalog_products where id='product-1' and next_attempt_at = last_attempt_at + interval '48 hours'", Integer.class)).isEqualTo(1);
    }
    @ParameterizedTest @ValueSource(strings = {"UNAVAILABLE", "PRICE_CONTEXT_MISSING"})
    void outOfStockOrUnconfirmedVisiblePriceWithholdsTheStillValidOffer(String outcome) {
        product(1, Instant.now().minus(Duration.ofHours(1)));
        var page = "UNAVAILABLE".equals(outcome)
                ? page(1, "Buds 1", Map.of("availability", "https://schema.org/OutOfStock"), "<tr><th>판매가</th><td>35,000원</td></tr>")
                : page(1, "Buds 1", Map.of(), "");
        when(web.scrapeProduct(url(1))).thenReturn(page);
        assertThat(worker.refreshDueSummary()).isEqualTo(new CatalogRefreshWorker.RunSummary(1, 0));
        assertThat(products.findById("product-1").orElseThrow().usableOffer()).isNull();
        assertThat(jdbc.queryForObject("select price_status from catalog_products where id='product-1'", String.class)).isEqualTo(outcome);
        assertThat(jdbc.queryForObject("select count(*) from catalog_observations where outcome=? and price is null and completed_at is not null", Integer.class, outcome)).isEqualTo(1);
    }
    @ParameterizedTest @ValueSource(strings = {"Buds 1", "Other model"})
    void lateResultAfterRegistrationRevisionChangeIsDiscardedAndKeepsValidPrice(String pageModel) {
        var checkedAt = Instant.now().minus(Duration.ofHours(1));
        product(1, checkedAt);
        when(web.scrapeProduct(url(1))).thenAnswer(call -> {
            var changed = products.findById("product-1").orElseThrow();
            changed.register(2, "Buds 1", url(1), "qcy-kr:buds 1", changed.facts(), true, "Test", CatalogProduct.BrandStatus.KNOWN);
            products.saveAndFlush(changed);
            return page(1, pageModel);
        });
        assertThat(worker.refreshDueSummary()).isEqualTo(new CatalogRefreshWorker.RunSummary(1, 0));
        var stored = products.findById("product-1").orElseThrow();
        assertThat(stored.revision()).isEqualTo(2);
        assertThat(stored.usableOffer().price()).isEqualByComparingTo("20001");
        assertThat(stored.usableOffer().fetchedAt()).isEqualTo(checkedAt);
        assertThat(jdbc.queryForObject("select price_status from catalog_products where id='product-1'", String.class)).isEqualTo("VERIFIED");
        assertThat(jdbc.queryForObject("select count(*) from catalog_observations where outcome='REGISTRATION_CHANGED' and price is null and currency is null and completed_at is not null", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from catalog_products where id='product-1' and next_attempt_at = last_attempt_at + interval '48 hours'", Integer.class)).isEqualTo(1);
    }
    @Test void lateResultCannotRestoreAPriceClearedByAnIdentityChange() {
        product(1, Instant.now().minus(Duration.ofHours(1)));
        when(web.scrapeProduct(url(1))).thenAnswer(call -> {
            var changed = products.findById("product-1").orElseThrow();
            changed.register(2, "Buds 1", url(1), "qcy-kr:buds 1 new", changed.facts(), true, "Test", CatalogProduct.BrandStatus.KNOWN);
            products.saveAndFlush(changed);
            return page(1, "Buds 1");
        });
        worker.refreshDueSummary();
        assertThat(products.findById("product-1").orElseThrow().usableOffer()).isNull();
        assertThat(jdbc.queryForObject("select price_status from catalog_products where id='product-1'", String.class)).isEqualTo("UNVERIFIED");
        assertThat(jdbc.queryForObject("select outcome from catalog_observations", String.class)).isEqualTo("REGISTRATION_CHANGED");
    }
    @Test void inactiveDueProductIsNeverClaimedOrReserved() {
        var inactive = new CatalogProduct("inactive");
        inactive.register(1, "Inactive", url(7), "qcy-kr:inactive", List.of(), false, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(inactive);
        assertThat(worker.refreshDueSummary()).isEqualTo(new CatalogRefreshWorker.RunSummary(0, 0));
        verify(web, never()).scrapeProduct(anyString());
        assertThat(jdbc.queryForObject("select count(*) from catalog_monthly_usage", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from catalog_observations", Integer.class)).isZero();
    }
    @Test void claimIncludesProductDueExactlyNowAndDirectClaimOnlyItsAddress() {
        product(1, null); product(2, null);
        var due = Instant.now().minus(Duration.ofHours(1)).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("update catalog_products set next_attempt_at=?", java.sql.Timestamp.from(due));
        assertThat(claimed(() -> products.claimNext(due.minus(Duration.ofNanos(1000))))).isEmpty();
        assertThat(claimed(() -> products.claimNext(due))).contains("product-1");
        assertThat(claimed(() -> products.claimNextDirect(due, url(2)))).contains("product-2");
        assertThat(claimed(() -> products.claimNextDirect(due, QcyCatalogPriceSource.URL))).isEmpty();
    }
    private Optional<String> claimed(java.util.function.Supplier<Optional<CatalogProduct>> claim) {
        Optional<String> id = new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                .execute(status -> claim.get().map(CatalogProduct::id));
        return id;
    }
    @Test void lockedProductIsSkippedWithoutWaiting() throws Exception {
        product(1, null); product(2, null);
        when(web.scrapeProduct(anyString())).thenThrow(new IllegalStateException("private provider error"));
        try (var connection = Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("select id from catalog_products where id='product-1' for update");
                 var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
            }
            try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
                var run = executor.submit(worker::refreshDueSummary);
                try {
                    assertThat(run.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(new CatalogRefreshWorker.RunSummary(1, 0));
                } finally {
                    connection.rollback();
                }
            }
        }
        verify(web, times(1)).scrapeProduct(url(2));
        verify(web, never()).scrapeProduct(url(1));
        assertThat(jdbc.queryForObject("select last_attempt_at from catalog_products where id='product-1'", java.sql.Timestamp.class)).isNull();
    }
    @Test void specificationIsRetriedOnlyAfterItsSevenDayReservationEvenAfterAFailure() throws Exception {
        var id = "qcy-ht16"; var old = Instant.now().minus(Duration.ofDays(91));
        var url = "https://qcystore.co.kr/product/detail.html?product_no=990";
        var name = "QCY HT16 멜로버즈 무선 블루투스 이어폰 ANC 노이즈캔슬링 블랙";
        var p = new CatalogProduct(id);
        p.register(1, name, url, "qcy:test", List.of(new CatalogProduct.Fact(
                new ProductFact("ANC 지원", "지원", url, "ANC 노이즈캔슬링", old, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)), true, "Test", CatalogProduct.BrandStatus.KNOWN);
        products.saveAndFlush(p);
        when(specificationSource.fetchHt16()).thenThrow(new IllegalStateException("source unavailable"))
                .thenReturn("<title>" + name + " - QCY스토어</title><h1>" + name + "</h1>"
                        + "<link rel='canonical' href='https://qcystore.co.kr/product/model/990/'>"
                        + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + name + "\",\"productGroupID\":\"cafe24_ylintlshop_1_990\"}</script>");
        var spec = new Ht16SpecificationRefreshWorker(true, catalogProperties, products, jdbc, specificationSource, transactionManager);
        var sevenDays = "select count(*) from catalog_spec_attempts where product_id=? and next_attempt_at between now() + interval '7 days' - interval '1 minute' and now() + interval '7 days'";
        spec.refresh(); spec.refresh();
        verify(specificationSource, times(1)).fetchHt16();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isEqualTo(old);
        assertThat(jdbc.queryForObject(sevenDays, Integer.class, id)).isEqualTo(1);
        // 예약이 지나면 기존 행을 갱신(upsert의 update 분기)하고 다시 요청한다.
        jdbc.update("update catalog_spec_attempts set next_attempt_at = now() - interval '1 second' where product_id=?", id);
        spec.refresh();
        verify(specificationSource, times(2)).fetchHt16();
        assertThat(products.findById(id).orElseThrow().usableFacts(Instant.now()).getFirst().fetchedAt()).isAfter(old);
        assertThat(jdbc.queryForObject(sevenDays, Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from catalog_spec_attempts", Integer.class)).isEqualTo(1);
        // 아직 오지 않은 예약은 요청하지 않는다.
        jdbc.update("update catalog_spec_attempts set next_attempt_at = now() + interval '1 hour' where product_id=?", id);
        spec.refresh();
        verify(specificationSource, times(2)).fetchHt16();
    }
    @Test void concurrentWorkersDoNotCollectTheSameProductTwice() throws Exception {
        product(1, null);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        when(web.scrapeProduct(url(1))).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
            return page(1, "Buds 1");
        });
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var first = executor.submit(worker::refreshDueSummary);
            try {
                assertThat(entered.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                // 외부 호출 중에 다른 연결에서 보이므로 예약·시도 기록·다음 시도 시각은 호출 전에 commit됐다.
                assertThat(jdbc.queryForObject("select calls from catalog_monthly_usage where month=?", Integer.class, YearMonth.now(ZoneOffset.UTC).toString())).isEqualTo(1);
                assertThat(jdbc.queryForObject("select outcome from catalog_observations where product_id='product-1' and completed_at is null", String.class)).isEqualTo("ATTEMPTED");
                assertThat(jdbc.queryForObject("select count(*) from catalog_products where id='product-1' and next_attempt_at = last_attempt_at + interval '48 hours'", Integer.class)).isEqualTo(1);
                assertThat(worker.refreshDueSummary().attempted()).isZero();
            } finally { release.countDown(); }
            assertThat(first.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(new CatalogRefreshWorker.RunSummary(1, 1));
        }
        verify(web, times(1)).scrapeProduct(url(1));
        assertThat(jdbc.queryForObject("select sum(calls) from catalog_monthly_usage", Integer.class)).isEqualTo(1);
    }
    @Test void dueRefreshSummaryCountsVerifiedAndFailedAttemptsAndMonthlyReservations() {
        product(1, null); product(2, null);
        when(web.scrapeProduct(url(1))).thenReturn(page(1, "Buds 1"));
        when(web.scrapeProduct(url(2))).thenThrow(new IllegalStateException("private provider error"));
        var summary = worker.refreshDueSummary();
        assertThat(summary.attempted()).isEqualTo(2);
        assertThat(summary.verified()).isEqualTo(1);
        assertThat(summary.failed()).isEqualTo(1);
        assertThat(worker.monthlyCalls()).isEqualTo(2);
        // 두 제품 모두 48시간 뒤로 예약됐으므로 다시 실행해도 외부 요청 없이 끝난다(job 재시도와 같은 경로).
        assertThat(worker.refreshDueSummary().attempted()).isZero();
        verify(web, times(1)).scrapeProduct(url(1));
        verify(web, times(1)).scrapeProduct(url(2));
    }
    @Test void validatedPriceUpdatesWhileDifferentModelInvalidatesOldOffer() {
        product(1, Instant.now()); product(2, Instant.now());
        when(web.scrapeProduct(url(1))).thenReturn(page(1, "Buds 1"));
        when(web.scrapeProduct(url(2))).thenReturn(page(2, "Other model"));
        worker.refreshNext(); worker.refreshNext();
        assertThat(products.findById("product-1").orElseThrow().usableOffer().price()).isEqualByComparingTo("35000");
        assertThat(products.findById("product-2").orElseThrow().usableOffer()).isNull();
        assertThat(jdbc.queryForList("select outcome from catalog_observations", String.class)).containsExactlyInAnyOrder("VERIFIED", "MODEL_MISMATCH");
        assertThat(jdbc.queryForObject("select count(*) from catalog_observations where product_id='product-1' and price = 35000 and currency='KRW' and completed_at >= attempted_at", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from catalog_observations where product_id='product-2' and price is null and currency is null and completed_at >= attempted_at", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select price_status from catalog_products where id='product-2'", String.class)).isEqualTo("MODEL_MISMATCH");
    }
    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void largePriceChangeIsLoggedButStillUpdatesVerifiedOffer(org.springframework.boot.test.system.CapturedOutput output) {
        var p = product(1, Instant.now());
        p.observed(new OfficialProduct(p.name(), p.expectedIdentity(), new OfficialOffer(url(1), "QCY 공식몰",
                BigDecimal.valueOf(10000), "KRW", null, Instant.now(), "판매가", "catalog-v1"), "", "판매가 10000원"));
        products.saveAndFlush(p);
        when(web.scrapeProduct(url(1))).thenReturn(page(1, "Buds 1"));
        worker.refreshNext();
        assertThat(products.findById(p.id()).orElseThrow().usableOffer().price()).isEqualByComparingTo("35000");
        assertThat(output.getAll()).contains("catalog_price_change product_id=product-1 reason=PRICE_DOUBLED_OR_HALVED");
    }
    private WebEvidenceProvider.Page page(int n, String name) {
        return page(n, name, Map.of(), "<tr><th>판매가</th><td>35,000원</td></tr>");
    }
    private WebEvidenceProvider.Page page(int n, String name, Map<String, Object> offerExtra, String priceRow) {
        var offer = new LinkedHashMap<String, Object>(Map.of("@type", "Offer", "priceCurrency", "KRW", "price", 35000));
        offer.putAll(offerExtra);
        var data = json.writeValueAsString(Map.of("@type", "Product", "name", name, "sku", name, "url", url(n), "offers", offer));
        var html = "<script type='application/ld+json'>" + data + "</script><article itemscope itemtype='https://schema.org/Product'><h1 itemprop='name'>" + name
                + "</h1><table>" + priceRow + "</table></article>";
        return new WebEvidenceProvider.Page(name, priceRow.isEmpty() ? "" : "판매가 35,000원", html, url(n));
    }
    @Test void measureDatabaseBaselineAtFiveAndThirtyProductsWithoutCache() throws Exception {
        var reports = new ArrayList<Map<String, Object>>();
        for (var count : List.of(5, 30)) {
            for (int i = 1; i <= count; i++) product(i, Instant.now());
            for (int i = 0; i < 5; i++) create();
            for (var concurrency : List.of(1, 5)) {
                var samples = new ArrayList<Double>();
                try (var executor = java.util.concurrent.Executors.newFixedThreadPool(concurrency)) {
                    var tasks = new ArrayList<java.util.concurrent.Callable<Double>>();
                    for (int i = 0; i < 30; i++) tasks.add(() -> { var start = System.nanoTime(); create(); return (System.nanoTime() - start) / 1_000_000.0; });
                    for (var result : executor.invokeAll(tasks)) samples.add(result.get());
                }
                samples.sort(Double::compareTo);
                reports.add(Map.of("products", count, "requests", samples.size(), "p50Ms", samples.get(14), "p95Ms", samples.get(28), "maxMs", samples.getLast(), "concurrency", concurrency));
            }
        }
        var output = Path.of("build/reports/catalog-benchmark.json"); Files.createDirectories(output.getParent());
        Files.writeString(output, json.writerWithDefaultPrettyPrinter().writeValueAsString(Map.of("measuredAt", Instant.now().toString(), "environment", "MockMvc + Testcontainers PostgreSQL; warm JVM; no browser/network latency", "samples", reports)));
        verifyNoInteractions(search, web, ai);
    }
}
