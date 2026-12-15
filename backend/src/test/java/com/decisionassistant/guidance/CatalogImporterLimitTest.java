package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.DefaultResourceLoader;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.function.UnaryOperator;

import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** BR-CAT-03: 운영자가 검토한 로컬 manifest만 등록하고, 등록 전 판매·사양 출처와 형식을 검증한다. */
class CatalogImporterLimitTest {
    private static final Instant NOW = Instant.parse("2026-11-01T00:00:00Z");
    private static final String QCY_URL = "https://qcystore.co.kr/product/buds/1000/";
    private static final String INVALID_PRODUCT = "카탈로그 제품과 공식 판매 URL을 확인하세요.";
    private static final String INVALID_FACT = "사양의 인용·시각·검토 상태가 필요합니다.";
    private static final String INVALID_SOURCE = "등록된 공식 출처만 사양 근거로 허용합니다.";
    @TempDir Path directory;

    private static ProductFact evidence(String name, String source) {
        return new ProductFact(name, "지원", source, name + " 지원", NOW, "UNREVIEWED");
    }
    private static CatalogImporter.Entry entry(String id, String url, String identity, List<CatalogProduct.Fact> facts, boolean active) {
        return new CatalogImporter.Entry(id, 1, "Product " + id, url, identity, facts, active, "QCY", CatalogProduct.BrandStatus.KNOWN);
    }
    private static CatalogImporter.Entry valid() {
        return entry("qcy-buds", QCY_URL, "qcy:buds",
                List.of(new CatalogProduct.Fact(evidence("ANC 지원", "https://www.qcy.com/products/buds"), CatalogProduct.ReviewCycle.HARDWARE)), true);
    }
    private static CatalogImporter.Entry withFact(UnaryOperator<ProductFact> change, CatalogProduct.ReviewCycle cycle) {
        var base = valid();
        return new CatalogImporter.Entry(base.id(), 1, base.name(), base.purchaseUrl(), base.expectedIdentity(),
                List.of(new CatalogProduct.Fact(change.apply(base.facts().getFirst().evidence()), cycle)), true, base.brandName(), base.brandStatus());
    }
    private static CatalogImporter.Entry withSource(String purchaseUrl, String source) {
        return entry("source-test", purchaseUrl, "source:test",
                List.of(new CatalogProduct.Fact(evidence("ANC 지원", source), CatalogProduct.ReviewCycle.HARDWARE)), true);
    }
    private String manifest(Object entries) throws Exception {
        var file = Files.createTempFile(directory, "catalog", ".json");
        new ObjectMapper().writeValue(file.toFile(), entries);
        return file.toUri().toString();
    }
    private CatalogImporter importer(String manifest, CatalogProductRepository products, boolean enabled) {
        return new CatalogImporter(new CatalogProperties(enabled, false, manifest, 0), products, new DefaultResourceLoader());
    }
    private CatalogProductRepository repository(int resultingActiveCount) {
        var products = mock(CatalogProductRepository.class);
        when(products.findByActiveTrueOrderByIdAsc()).thenReturn(Collections.nCopies(resultingActiveCount, mock(CatalogProduct.class)));
        return products;
    }
    private List<CatalogImporter.Entry> entries(int activeEntries, int inactiveEntries) {
        var entries = new ArrayList<CatalogImporter.Entry>();
        for (int i = 0; i < activeEntries + inactiveEntries; i++)
            entries.add(new CatalogImporter.Entry("product-" + i, 1, "Product " + i, "https://qcystore.co.kr/product/buds/" + (1000 + i) + "/",
                    "qcy:test-" + i, List.of(), i < activeEntries, "QCY", CatalogProduct.BrandStatus.KNOWN));
        return entries;
    }

    @Test void permitsThirtyActiveProductsAlongsideInactiveHistory() throws Exception {
        var products = repository(30);
        importer(manifest(entries(30, 2)), products, true).run(null);
        verify(products, times(32)).save(any(CatalogProduct.class));
        verify(products).findById("product-0");
        verify(products).findById("product-31");
    }

    @Test void rejectsMoreThanThirtyActiveProductsIncludingExistingDatabaseEntries() throws Exception {
        var importer = importer(manifest(entries(30, 2)), repository(31), true);
        assertThatThrownBy(() -> importer.run(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("활성 카탈로그는 최대 30개입니다.");
    }

    @Test void newEntriesAreRegisteredWithManifestValues() throws Exception {
        var products = repository(1);
        importer(manifest(List.of(valid())), products, true).run(null);
        var saved = org.mockito.ArgumentCaptor.forClass(CatalogProduct.class);
        verify(products).save(saved.capture());
        var product = saved.getValue();
        assertThat(product.id()).isEqualTo("qcy-buds");
        assertThat(product.revision()).isEqualTo(1);
        assertThat(product.purchaseUrl()).isEqualTo(QCY_URL);
        assertThat(product.expectedIdentity()).isEqualTo("qcy:buds");
        assertThat(product.facts()).isEqualTo(valid().facts());
        assertThat(product.brandName()).isEqualTo("QCY");
        assertThat(product.usableOffer()).as("과거 가격을 seed하지 않는다").isNull();
    }

    @Test void existingRowsAreReRegisteredByRevision() throws Exception {
        var existing = new CatalogProduct("qcy-buds");
        var entry = valid();
        existing.register(2, "현재 이름", entry.purchaseUrl(), entry.expectedIdentity(), entry.facts(), true, "QCY", CatalogProduct.BrandStatus.KNOWN);
        var products = repository(1);
        when(products.findById("qcy-buds")).thenReturn(Optional.of(existing));
        // 낮은 revision의 manifest는 최신 등록을 되돌리지 않는다.
        importer(manifest(List.of(entry)), products, true).run(null);
        assertThat(existing.name()).isEqualTo("현재 이름");
        assertThat(existing.revision()).isEqualTo(2);
        // 같은 revision의 같은 내용은 재기동마다 통과한다.
        var same = new CatalogImporter.Entry("qcy-buds", 2, "현재 이름", entry.purchaseUrl(), entry.expectedIdentity(), entry.facts(), true, "QCY", CatalogProduct.BrandStatus.KNOWN);
        importer(manifest(List.of(same)), products, true).run(null);
        // 같은 revision의 다른 내용은 기동을 거절한다.
        var changed = new CatalogImporter.Entry("qcy-buds", 2, "바뀐 이름", entry.purchaseUrl(), entry.expectedIdentity(), entry.facts(), true, "QCY", CatalogProduct.BrandStatus.KNOWN);
        var rejecting = importer(manifest(List.of(changed)), products, true);
        assertThatThrownBy(() -> rejecting.run(null)).isInstanceOf(IllegalArgumentException.class).hasMessage("카탈로그 수정 시 revision을 올려야 합니다.");
        assertThat(existing.name()).isEqualTo("현재 이름");
    }

    @ParameterizedTest @ValueSource(strings = {"https://example.com/catalog.json", "http://example.com/catalog.json", "catalog/earbuds.json", "/tmp/catalog.json"})
    void onlyLocalManifestsAreAccepted(String location) {
        var products = mock(CatalogProductRepository.class);
        assertThatThrownBy(() -> importer(location, products, true).run(null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("카탈로그는 검토된 로컬 manifest만 허용합니다.");
        verifyNoInteractions(products);
    }

    @Test void disabledOrMissingManifestDoesNothing() throws Exception {
        var products = mock(CatalogProductRepository.class);
        importer(manifest(List.of(valid())), products, false).run(null);
        importer(null, products, true).run(null);
        importer(" ", products, true).run(null);
        importer("https://example.com/catalog.json", products, false).run(null);
        verifyNoInteractions(products);
    }

    @Test void brokenOrMissingManifestFailsStartup() throws Exception {
        var broken = directory.resolve("broken.json");
        Files.writeString(broken, "[{\"id\":");
        var products = mock(CatalogProductRepository.class);
        assertThatThrownBy(() -> importer(broken.toUri().toString(), products, true).run(null)).isInstanceOf(tools.jackson.core.JacksonException.class);
        assertThatThrownBy(() -> importer(directory.resolve("missing.json").toUri().toString(), products, true).run(null))
                .isInstanceOf(java.io.IOException.class);
        verifyNoInteractions(products);
    }

    @Test void duplicateIdsUrlsOrIdentitiesAreRejected() throws Exception {
        var base = valid();
        var duplicates = List.of(
                entry(base.id(), "https://qcystore.co.kr/product/buds/1001/", "qcy:other", List.of(), true),
                entry("other-id", base.purchaseUrl(), "qcy:other", List.of(), true),
                entry("other-id", "https://qcystore.co.kr/product/buds/1001/", base.expectedIdentity(), List.of(), true));
        for (var duplicate : duplicates) {
            var importer = importer(manifest(List.of(base, duplicate)), repository(2), true);
            assertThatThrownBy(() -> importer.run(null)).as(duplicate.toString())
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("중복 카탈로그 항목입니다.");
        }
    }

    @Test void validEntryPassesAtTheBoundaries() {
        assertThatCode(() -> CatalogImporter.validate(valid(), NOW)).doesNotThrowAnyException();
        var facts = new ArrayList<CatalogProduct.Fact>();
        for (int i = 0; i < 20; i++) facts.add(new CatalogProduct.Fact(evidence("항목 " + i, "https://www.qcy.com/p"), CatalogProduct.ReviewCycle.HARDWARE));
        var widest = new CatalogImporter.Entry("a".repeat(100), 1, "n".repeat(300), QCY_URL, "i".repeat(500), facts, true, null, CatalogProduct.BrandStatus.UNVERIFIED);
        assertThatCode(() -> CatalogImporter.validate(widest, NOW)).doesNotThrowAnyException();
        assertThatCode(() -> CatalogImporter.validate(withFact(f -> new ProductFact(f.name(), f.value(), f.sourceUrl(), "q".repeat(600), f.fetchedAt(),
                f.verificationStatus()), CatalogProduct.ReviewCycle.HARDWARE), NOW)).doesNotThrowAnyException();
    }

    @Test void productShapeAndPurchaseUrlMustBeRegistered() {
        var base = valid();
        var facts = new ArrayList<CatalogProduct.Fact>();
        for (int i = 0; i < 21; i++) facts.add(new CatalogProduct.Fact(evidence("항목 " + i, "https://www.qcy.com/p"), CatalogProduct.ReviewCycle.HARDWARE));
        var invalid = List.of(
                new CatalogImporter.Entry("Upper", 1, base.name(), QCY_URL, "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("under_score", 1, base.name(), QCY_URL, "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("", 1, base.name(), QCY_URL, "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry(null, 1, base.name(), QCY_URL, "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("a".repeat(101), 1, base.name(), QCY_URL, "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 0, base.name(), QCY_URL, "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, " ", QCY_URL, "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, null, QCY_URL, "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, "n".repeat(301), QCY_URL, "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, base.name(), QCY_URL, " ", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, base.name(), QCY_URL, null, base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, base.name(), QCY_URL, "i".repeat(501), base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, base.name(), QCY_URL, "qcy:x", null, true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, base.name(), QCY_URL, "qcy:x", facts, true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, base.name(), "https://example.com/buds/1000/", "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, base.name(), "http://qcystore.co.kr/product/buds/1000/", "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, base.name(), "https://qcystore.co.kr/board/1000/", "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED),
                new CatalogImporter.Entry("ok", 1, base.name(), null, "qcy:x", base.facts(), true, null, CatalogProduct.BrandStatus.UNVERIFIED));
        for (var entry : invalid)
            assertThatThrownBy(() -> CatalogImporter.validate(entry, NOW)).as(entry.toString())
                    .isInstanceOf(IllegalArgumentException.class).hasMessage(INVALID_PRODUCT);
    }

    @Test void factsNeedQuoteTimeUnreviewedStateAndCannotCarryPrice() {
        var invalid = List.<UnaryOperator<ProductFact>>of(
                f -> new ProductFact("가격", "21900", f.sourceUrl(), f.quote(), f.fetchedAt(), f.verificationStatus()),
                f -> new ProductFact(null, f.value(), f.sourceUrl(), f.quote(), f.fetchedAt(), f.verificationStatus()),
                f -> new ProductFact(f.name(), " ", f.sourceUrl(), f.quote(), f.fetchedAt(), f.verificationStatus()),
                f -> new ProductFact(f.name(), null, f.sourceUrl(), f.quote(), f.fetchedAt(), f.verificationStatus()),
                f -> new ProductFact(f.name(), f.value(), f.sourceUrl(), " ", f.fetchedAt(), f.verificationStatus()),
                f -> new ProductFact(f.name(), f.value(), f.sourceUrl(), null, f.fetchedAt(), f.verificationStatus()),
                f -> new ProductFact(f.name(), f.value(), f.sourceUrl(), "q".repeat(601), f.fetchedAt(), f.verificationStatus()),
                f -> new ProductFact(f.name(), f.value(), f.sourceUrl(), f.quote(), null, f.verificationStatus()),
                f -> new ProductFact(f.name(), f.value(), f.sourceUrl(), f.quote(), NOW.plusSeconds(1), f.verificationStatus()),
                f -> new ProductFact(f.name(), f.value(), f.sourceUrl(), f.quote(), f.fetchedAt(), "CONFIRMED"),
                f -> new ProductFact(f.name(), f.value(), f.sourceUrl(), f.quote(), f.fetchedAt(), null));
        for (int i = 0; i < invalid.size(); i++) {
            var entry = withFact(invalid.get(i), CatalogProduct.ReviewCycle.HARDWARE);
            assertThatThrownBy(() -> CatalogImporter.validate(entry, NOW)).as("case " + entry.facts())
                    .isInstanceOf(IllegalArgumentException.class).hasMessage(INVALID_FACT);
        }
        assertThatThrownBy(() -> CatalogImporter.validate(withFact(f -> f, null), NOW)).hasMessage(INVALID_FACT);
        var nullEvidence = new CatalogImporter.Entry("qcy-buds", 1, "Buds", QCY_URL, "qcy:buds",
                List.of(new CatalogProduct.Fact(null, CatalogProduct.ReviewCycle.HARDWARE)), true, "QCY", CatalogProduct.BrandStatus.KNOWN);
        assertThatThrownBy(() -> CatalogImporter.validate(nullEvidence, NOW)).hasMessage(INVALID_FACT);
        // 확인 시각이 기동 시각과 같으면 허용한다.
        assertThatCode(() -> CatalogImporter.validate(withFact(f -> f, CatalogProduct.ReviewCycle.SOFTWARE), NOW)).doesNotThrowAnyException();
    }

    @Test void specificationSourcesMustBeRegisteredOfficialPages() {
        for (var source : List.of("https://www.qcy.com/p", "https://qcystore.co.kr/p", "https://www.samsung.com/sec/p", "https://www.apple.com/kr/p",
                "https://support.apple.com/ko-kr/1", "https://www.lge.co.kr/p",
                "https://www.marshall.com/kr/ko/product/motif-ii-anc?pid=1006450",
                "https://kr.sennheiser-hearing.com/product/detail.html?product_no=731"))
            assertThatCode(() -> CatalogImporter.validate(withSource(QCY_URL, source), NOW)).as(source).doesNotThrowAnyException();
        // 제품별로 짝지은 제조사 출처는 해당 판매 URL에서만 허용한다.
        assertThatCode(() -> CatalogImporter.validate(withSource(SonyC710nVerifier.URL, SonyC710nVerifier.SPEC_URL), NOW)).doesNotThrowAnyException();
        assertThatCode(() -> CatalogImporter.validate(withSource(SonyC710nVerifier.URL, SonyC710nVerifier.CONNECTION_URL), NOW)).doesNotThrowAnyException();
        assertThatCode(() -> CatalogImporter.validate(withSource(JblTuneBeam2Verifier.URL, JblTuneBeam2Verifier.SPEC_URL), NOW)).doesNotThrowAnyException();
        assertThatCode(() -> CatalogImporter.validate(withSource("https://www.bose.co.kr/357/?idx=307", BoseQcSpecificationSource.URL), NOW)).doesNotThrowAnyException();
        for (var invalid : List.of(withSource(QCY_URL, SonyC710nVerifier.SPEC_URL), withSource(QCY_URL, JblTuneBeam2Verifier.SPEC_URL),
                withSource(QCY_URL, BoseQcSpecificationSource.URL), withSource(SonyC710nVerifier.URL, JblTuneBeam2Verifier.SPEC_URL),
                withSource(QCY_URL, AudioTechnicaSpecificationSource.URL),
                withSource(QCY_URL, "https://evil.example/qcy"), withSource(QCY_URL, "http://www.qcy.com/p"),
                withSource(QCY_URL, "https://user@www.qcy.com/p"), withSource(QCY_URL, "https://www.qcy.com:443/p"),
                withSource(QCY_URL, "https://qcy.com/p"), withSource(QCY_URL, "https://www.qcy.com.evil.example/p"),
                withSource(QCY_URL, "https://www.marshall.com/kr/ko/product/motif-ii-anc?pid=9999999"),
                withSource(QCY_URL, "/relative/p")))
            assertThatThrownBy(() -> CatalogImporter.validate(invalid, NOW)).as(invalid.facts().getFirst().evidence().sourceUrl())
                    .isInstanceOf(IllegalArgumentException.class).hasMessage(INVALID_SOURCE);
    }
}
