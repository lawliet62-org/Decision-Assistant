package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.decisionassistant.guidance.DiscoveryContracts.ProductFact;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 제품별 사양 갱신 worker 24개를 manifest와 대조한다. 각 worker가 자기 제품의 등록 사양만 정확한 문자열로 받고,
 * 자기 source 메서드 하나로 그 사양의 출처 URL만 요청하며, 맞는 verifier로 사양별 확인 시각을 갱신하는지 본다.
 * 예약 SQL·revision 경계·요청 실패는 SpecificationRefreshRunnerTest가 공통으로 다룬다.
 */
class SpecificationRefreshWorkersTest {
    private static final CatalogProperties ON = new CatalogProperties(true, true, "", 700);
    private static final Instant ORIGINAL = Instant.parse("2026-01-01T00:00:00Z");
    private static final List<CatalogImporter.Entry> MANIFEST = manifest();

    /** 원본 manifest에 있지만 Java 사양 worker가 없는 제품. WF-C710N은 문서상 개발 Node helper가 점검하고, T13 ANC는 비활성이며, Float Run은 등록 사양 없이 비활성이다. */
    private static final Set<String> WITHOUT_WORKER = Set.of("sony-wf-c710n-glass-blue", "qcy-t13-anc", "sony-float-run");

    record Break(String from, String to, Set<String> stillReviewed) {}

    record Case(Class<? extends CatalogSpecificationRefresh> type, String id, Class<?> source, String method, String page, List<Break> breaks) {
        @Override public String toString() { return type.getSimpleName(); }
        List<CatalogProduct.Fact> facts() {
            return MANIFEST.stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow().facts();
        }
        Set<String> names() { return facts().stream().map(f -> f.evidence().name()).collect(Collectors.toCollection(TreeSet::new)); }
    }

    private static Break only(String from, String to, String... stillReviewed) { return new Break(from, to, Set.of(stillReviewed)); }

    static final List<Case> CASES = List.of(
            new Case(QcySpecificationRefreshWorker.class, "qcy-t13-pro", QcySpecificationSource.class, "fetch", SpecificationPages.T13_PRO, List.of(
                    only("50dB Adaptive ANC Up", "Up", "호환성", "방수"),
                    only("iOS / Android", "iOS", "ANC 지원", "방수"),
                    only("IPX4", "IPX5", "ANC 지원", "호환성"))),
            new Case(Ht16SpecificationRefreshWorker.class, "qcy-ht16", QcySpecificationSource.class, "fetchHt16",
                    SpecificationPages.qcyStore("990", SpecificationPages.HT16_NAME), List.of(only("ANC 노이즈캔슬링", "일반")) ),
            new Case(Ht10SpecificationRefreshWorker.class, "qcy-ht10-hires", QcySpecificationSource.class, "fetchHt10",
                    SpecificationPages.qcyStore("924", SpecificationPages.HT10_NAME), List.of(only("ANC APP", "ENC APP"))),
            new Case(Ht19SpecificationRefreshWorker.class, "qcy-ht19", QcySpecificationSource.class, "fetchN60", SpecificationPages.HT19, List.of(
                    only("IPX5", "IPX4", "ANC 지원"),
                    only("HT19</p>", "HT16</p>"))),
            new Case(Ht20SpecificationRefreshWorker.class, "qcy-ht20", QcySpecificationSource.class, "fetchHt20",
                    SpecificationPages.qcyStore("1028", SpecificationPages.HT20_NAME), List.of(only("_1_1028", "_1_1029"))),
            new Case(T17SpecificationRefreshWorker.class, "qcy-t17-app", QcySpecificationSource.class, "fetchT17App",
                    SpecificationPages.qcyStore("563", SpecificationPages.T17_NAME), List.of(only("/563/", "/564/"))),
            new Case(T29SpecificationRefreshWorker.class, "qcy-t29-app", QcySpecificationSource.class, "fetchT29",
                    SpecificationPages.qcyStore("709", SpecificationPages.T29_NAME), List.of(only("오픈형", "커널형"))),
            new Case(Ht08SpecificationRefreshWorker.class, "qcy-ht08-pro-plus", QcySpecificationSource.class, "fetchHt08Article",
                    SpecificationPages.HT08, List.of(only("기능으로", "기능이 없으며"))),
            new Case(Ct06SpecificationRefreshWorker.class, "qcy-ct06", QcySpecificationSource.class, "fetchCt06",
                    SpecificationPages.qcyStore("994", SpecificationPages.CT06_NAME), List.of(only("오픈형", "커널형"))),
            new Case(AppleSpecificationRefreshWorker.class, "apple-airpods-pro-3", AppleSpecificationSource.class, "fetch", SpecificationPages.APPLE_PRO3, List.of(
                    only("<li>액티브 노이즈 캔슬링</li>", "<li>노이즈 캔슬링 없음</li>", "방수", "호환성"),
                    only("IP57", "IP54", "ANC 지원", "호환성"),
                    only("airpods-pro/specs/'", "airpods-pro/other/'", "ANC 지원", "방수"))),
            new Case(Apple5SpecificationRefreshWorker.class, "apple-airpods-5-wireless", AppleSpecificationSource.class, "fetchAirpods5", SpecificationPages.APPLE_5, List.of(
                    only("<li>액티브 노이즈 캔슬링</li>", "<li>노이즈 캔슬링 없음</li>", "방수", "호환성"),
                    only("IP57", "IP54", "ANC 지원", "호환성"),
                    only("airpods-5/specs/'", "airpods-5/other/'", "ANC 지원", "방수"))),
            new Case(MarshallSpecificationRefreshWorker.class, "marshall-motif-ii-anc", MarshallSpecificationSource.class, "fetch",
                    SpecificationPages.MOTIF, List.of(only("<p>예</p>", "<p>아니요</p>"))),
            new Case(MinorIvSpecificationRefreshWorker.class, "marshall-minor-iv-black", MarshallSpecificationSource.class, "fetchMinorIv",
                    SpecificationPages.MINOR_IV, List.of(only("IPX4", "IPX5"))),
            new Case(SennheiserSpecificationRefreshWorker.class, "sennheiser-momentum-tw5", SennheiserSpecificationSource.class, "fetch",
                    SpecificationPages.SENNHEISER, List.of(only("IP54", "IP55", "ANC 지원"), only("하이브리드 적응형 ANC", "지원하지 않음", "방수"))),
            new Case(AnkerP31iSpecificationRefreshWorker.class, "anker-p31i-d1202", AnkerP31iSpecificationSource.class, "fetch",
                    SpecificationPages.P31I, List.of(only("アクティブノイズキャンセリング搭載。", "搭載。"))),
            new Case(AnkerAeroclipSpecificationRefreshWorker.class, "anker-aeroclip-a3388", AnkerAeroclipSpecificationSource.class, "fetch",
                    SpecificationPages.AEROCLIP, List.of(only("cafe24_ankerkr_1_45", "cafe24_ankerkr_1_46"))),
            new Case(AnkerLibertySpecificationRefreshWorker.class, "anker-liberty5-a3957", AnkerLibertySpecificationSource.class, "fetch",
                    SpecificationPages.LIBERTY, List.of(only(">Yes<", ">No<", "ANC 지원"), only("Real-Time Adaptive ANC 3.0:", "No ANC", "호환성"))),
            new Case(AnkerLibertyProSpecificationRefreshWorker.class, "anker-liberty5-pro-d1203", AnkerLibertyProSpecificationSource.class, "fetch",
                    SpecificationPages.LIBERTY_PRO, List.of(only("IP55の防塵・防水規格に対応", "防塵規格", "ANC 지원"), only("4.0を搭載。", "4.0を非搭載。", "방수"))),
            new Case(AnkerP41iSpecificationRefreshWorker.class, "anker-p41i-a3937", AnkerP41iSpecificationSource.class, "fetch",
                    AnkerP41iVerifierTest.spec(), List.of(only("自動で調節し、", "調節しません。"))),
            new Case(AudioTechnicaSpecificationRefreshWorker.class, "audio-technica-sq1tw2nc", AudioTechnicaSpecificationSource.class, "fetch",
                    SpecificationPages.AUDIO_TECHNICA_SQ1, List.of(only("ATH-SQ1TW2NC", "ATH-SQ1TW"))),
            new Case(AudioTechnicaAc5SpecificationRefreshWorker.class, "audio-technica-ac5tw", AudioTechnicaAc5Source.class, "fetch",
                    SpecificationPages.AUDIO_TECHNICA_AC5, List.of(only("<p>무선 오픈이어 이어폰</p>", "<p>무선 커널형 이어폰</p>"))),
            new Case(BoseQcSpecificationRefreshWorker.class, "bose-qc-earbuds-ice-blue", BoseQcSpecificationSource.class, "fetch",
                    BoseQcSpecificationTest.HTML, List.of(only(">Yes</p>", ">No</p>"))),
            new Case(JblTuneBeam2SpecificationRefreshWorker.class, "jbl-tune-beam2-black", JblTuneBeam2SpecificationSource.class, "fetch",
                    JblTuneBeam2VerifierTest.SPEC_HTML, List.of(only("<p>" + JblTuneBeam2Verifier.ANC_QUOTE + "</p>", "", "호환성"),
                            only("<p>" + JblTuneBeam2Verifier.ANDROID_QUOTE + "</p>", "", "ANC 지원"))),
            new Case(SamsungBuds4SpecificationRefreshWorker.class, "samsung-galaxy-buds4-white", SamsungBuds4SpecificationSource.class, "fetch",
                    SamsungBuds4VerifierTest.SPEC_HTML, List.of(only("갤럭시 버즈4는 뛰어난 사운드 시스템 ", "", "호환성"),
                            only(SamsungBuds4Verifier.BASIC_QUOTE, "갤럭시 버즈4 블루투스 연결", "ANC 지원"))));

    static Stream<Case> cases() { return CASES.stream(); }

    // ---------- worker 목록과 manifest 대조 ----------

    @Test void tableCoversEveryRegisteredSpecificationWorker() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(CatalogSpecificationRefresh.class));
        var found = scanner.findCandidateComponents(getClass().getPackageName()).stream()
                .map(d -> d.getBeanClassName()).collect(Collectors.toCollection(TreeSet::new));
        assertThat(found).isEqualTo(CASES.stream().map(c -> c.type().getName()).collect(Collectors.toCollection(TreeSet::new)));
        assertThat(CASES.stream().map(Case::id).distinct()).hasSize(CASES.size());
    }

    @Test void everyWorkerIsDisabledByDefaultAndPolledHourlyByDefault() throws Exception {
        for (var c : CASES) {
            assertThat(c.type().isAnnotationPresent(Component.class)).as(c.toString()).isTrue();
            var constructor = c.type().getConstructors()[0];
            assertThat(constructor.getParameters()[0].getAnnotation(Value.class).value()).as(c.toString())
                    .isEqualTo("${decision-assistant.catalog.spec-refresh-enabled:false}");
            assertThat(c.type().getMethod("refresh").getAnnotation(Scheduled.class).fixedDelayString()).as(c.toString())
                    .isEqualTo("${decision-assistant.catalog.spec-poll-interval:3600000}");
        }
    }

    @Test void eachRegisteredSpecificationIsClaimedOnlyByItsOwnProductsWorker() throws Exception {
        var expected = new LinkedHashMap<String, Set<String>>();
        var claimed = new LinkedHashMap<String, Set<String>>();
        var workerIds = CASES.stream().map(Case::id).collect(Collectors.toSet());
        for (var entry : MANIFEST) for (var fact : entry.facts()) {
            var key = entry.id() + " / " + fact.evidence().name();
            expected.put(key, workerIds.contains(entry.id()) ? Set.of(entry.id()) : Set.of());
            claimed.put(key, new TreeSet<>());
        }
        for (var c : CASES) {
            var h = new Harness(c);
            for (var entry : MANIFEST) for (var fact : entry.facts()) {
                h.reset();
                h.register(product(c.id(), fact), true);
                h.worker.refresh();
                if (!h.jdbc.calls.isEmpty()) {
                    claimed.get(entry.id() + " / " + fact.evidence().name()).add(c.id());
                    assertThat(h.requests()).as(c + " " + entry.id()).containsExactly(c.source().getSimpleName() + "." + c.method());
                } else assertThat(h.requests()).as(c + " " + entry.id()).isEmpty();
            }
        }
        assertThat(claimed).isEqualTo(expected);
        var manifestIds = MANIFEST.stream().map(CatalogImporter.Entry::id).collect(Collectors.toSet());
        assertThat(manifestIds).containsAll(workerIds);
        assertThat(manifestIds.stream().filter(id -> !workerIds.contains(id))).containsExactlyInAnyOrderElementsOf(WITHOUT_WORKER);
    }

    @ParameterizedTest @MethodSource("cases")
    void registeredActiveStateDecidesWhetherTheWorkerReservesAndRequests(Case c) throws Exception {
        var entry = MANIFEST.stream().filter(e -> e.id().equals(c.id())).findFirst().orElseThrow();
        var product = new CatalogProduct(entry.id());
        product.register(entry.revision(), entry.name(), entry.purchaseUrl(), entry.expectedIdentity(), entry.facts(), entry.active(),
                entry.brandName(), entry.brandStatus());
        var h = new Harness(c);
        h.register(product, entry.active());

        h.worker.refresh();

        // 문서상 HT10 Hi-Res와 MINOR IV는 비활성이라 예약·조회하지 않는다.
        var inactive = Set.of("qcy-ht10-hires", "marshall-minor-iv-black").contains(c.id());
        assertThat(entry.active()).isEqualTo(!inactive);
        assertThat(h.jdbc.calls).hasSize(inactive ? 0 : 1);
        assertThat(h.requests()).hasSize(inactive ? 0 : 1);
    }

    static Stream<Arguments> ownedFacts() {
        return CASES.stream().flatMap(c -> c.facts().stream().map(f -> Arguments.of(c, f.evidence().name())));
    }

    @ParameterizedTest(name = "{0} {1}") @MethodSource("ownedFacts")
    void anyChangeToSourceValueQuoteOrNameIsNeitherReservedNorRequested(Case c, String name) throws Exception {
        var original = c.facts().stream().filter(f -> f.evidence().name().equals(name)).findFirst().orElseThrow();
        var h = new Harness(c);
        h.register(product(c.id(), original), true);
        h.worker.refresh();
        assertThat(h.jdbc.calls).as("등록 원본은 예약해야 변형 결과가 의미 있다").hasSize(1);

        var accepted = new ArrayList<String>();
        var variants = variants(original.evidence());
        for (var variant : variants.entrySet()) {
            h.reset();
            h.register(product(c.id(), new CatalogProduct.Fact(variant.getValue(), original.cycle())), true);
            h.worker.refresh();
            if (!h.jdbc.calls.isEmpty() || !h.requests().isEmpty()) accepted.add(variant.getKey());
        }
        assertThat(variants).hasSizeGreaterThan(20);
        assertThat(accepted).isEmpty();
    }

    @ParameterizedTest @MethodSource("cases")
    void disabledWorkerReadsReservesAndRequestsNothing(Case c) throws Exception {
        for (var config : List.of(ON, new CatalogProperties(false, true, "", 700))) {
            var h = new Harness(c, config == ON ? false : true, config);
            h.register(product(c.id(), c.facts().toArray(CatalogProduct.Fact[]::new)), true);
            h.worker.refresh();
            assertThat(h.jdbc.calls).isEmpty();
            assertThat(h.requests()).isEmpty();
            verifyNoInteractions(h.products);
        }
    }

    // ---------- worker와 verifier 연결 ----------

    @ParameterizedTest @MethodSource("cases")
    void officialPageReviewsEveryRegisteredSpecificationAtTheAttemptTimeWithSevenDayReservation(Case c) throws Exception {
        var h = new Harness(c);
        var product = product(c.id(), c.facts().toArray(CatalogProduct.Fact[]::new));
        h.register(product, true);
        h.respond(c.page());

        h.worker.refresh();

        assertThat(h.jdbc.calls).hasSize(1);
        var args = h.jdbc.calls.getFirst().args();
        assertThat(args.getFirst()).isEqualTo(c.id());
        var attempted = ((Timestamp) args.get(2)).toInstant();
        assertThat(Duration.between(attempted, ((Timestamp) args.get(1)).toInstant())).isEqualTo(Duration.ofDays(7));
        assertThat(h.requests()).containsExactly(c.source().getSimpleName() + "." + c.method());
        assertThat(reviewed(product, attempted)).isEqualTo(c.names());
        verify(h.products).save(product);
    }

    @ParameterizedTest @MethodSource("cases")
    void changedSpecificationAreaLeavesOnlyThatSpecificationUnreviewed(Case c) throws Exception {
        assertThat(c.breaks()).isNotEmpty();
        for (var broken : c.breaks()) {
            assertThat(c.page()).as(broken.from()).contains(broken.from());
            var h = new Harness(c);
            var product = product(c.id(), c.facts().toArray(CatalogProduct.Fact[]::new));
            h.register(product, true);
            h.respond(c.page().replace(broken.from(), broken.to()));

            h.worker.refresh();

            var attempted = ((Timestamp) h.jdbc.calls.getFirst().args().get(2)).toInstant();
            assertThat(reviewed(product, attempted)).as(broken.from()).isEqualTo(new TreeSet<>(broken.stillReviewed()));
            assertThat(c.names()).containsAll(broken.stillReviewed());
        }
    }

    @ParameterizedTest @MethodSource("cases")
    void emptyOrMissingResponseReviewsNothing(Case c) throws Exception {
        for (var body : Arrays.asList("", null, "<html><body>점검 중</body></html>")) {
            var h = new Harness(c);
            var product = product(c.id(), c.facts().toArray(CatalogProduct.Fact[]::new));
            h.register(product, true);
            h.respond(body);
            h.worker.refresh();
            assertThat(h.jdbc.calls).hasSize(1);
            var attempted = ((Timestamp) h.jdbc.calls.getFirst().args().get(2)).toInstant();
            assertThat(reviewed(product, attempted)).as(String.valueOf(body)).isEmpty();
            assertThat(touched(product)).as(String.valueOf(body)).isEmpty();
        }
    }

    @ParameterizedTest @MethodSource("cases")
    void anotherProductsOfficialPageReviewsNothing(Case c) throws Exception {
        var h = new Harness(c);
        var accepted = new ArrayList<String>();
        for (var other : CASES) {
            if (other == c) continue;
            h.reset();
            var product = product(c.id(), c.facts().toArray(CatalogProduct.Fact[]::new));
            h.register(product, true);
            h.respond(other.page());
            h.worker.refresh();
            assertThat(h.jdbc.calls).as(other.toString()).hasSize(1);
            var attempted = ((Timestamp) h.jdbc.calls.getFirst().args().get(2)).toInstant();
            if (!reviewed(product, attempted).isEmpty() || !touched(product).isEmpty()) accepted.add(other.toString());
        }
        assertThat(accepted).isEmpty();
    }

    // ---------- source의 고정 URL ----------

    @ParameterizedTest @MethodSource("cases")
    void sourceRequestsOnlyTheRegisteredSpecificationUrl(Case c) throws Exception {
        var urls = c.facts().stream().map(f -> f.evidence().sourceUrl()).collect(Collectors.toSet());
        assertThat(urls).hasSize(1);
        try (var fetcher = mockStatic(SpecificationPageFetcher.class)) {
            fetcher.when(() -> SpecificationPageFetcher.fetch(any(URI.class))).thenReturn("body");
            var source = c.source().getConstructor().newInstance();

            assertThat(c.source().getMethod(c.method()).invoke(source)).isEqualTo("body");

            fetcher.verify(() -> SpecificationPageFetcher.fetch(URI.create(urls.iterator().next())));
            fetcher.verifyNoMoreInteractions();
        }
    }

    @Test void everyPublicSourceMethodBelongsToExactlyOneWorker() {
        var used = CASES.stream().map(c -> c.source().getSimpleName() + "." + c.method()).toList();
        assertThat(used).doesNotHaveDuplicates();
        var declared = CASES.stream().map(Case::source).distinct().flatMap(type -> Arrays.stream(type.getDeclaredMethods())
                .filter(m -> java.lang.reflect.Modifier.isPublic(m.getModifiers()))
                .map(m -> type.getSimpleName() + "." + m.getName())).toList();
        assertThat(declared).containsExactlyInAnyOrderElementsOf(used);
    }

    // ---------- 도구 ----------

    static Map<String, ProductFact> variants(ProductFact f) {
        var out = new LinkedHashMap<String, ProductFact>();
        var url = f.sourceUrl();
        java.util.function.BiConsumer<String, String> withUrl = (label, u) -> {
            if (!u.equals(url)) out.put("url " + label, new ProductFact(f.name(), f.value(), u, f.quote(), f.fetchedAt(), f.verificationStatus()));
        };
        withUrl.accept("끝 slash", url.endsWith("/") ? url.substring(0, url.length() - 1) : url + "/");
        withUrl.accept("http", url.replace("https://", "http://"));
        var host = URI.create(url).getHost();
        withUrl.accept("대문자 host", url.replace(host, host.toUpperCase()));
        withUrl.accept("대문자 경로", url.replace(URI.create(url).getRawPath(), URI.create(url).getRawPath().toUpperCase()));
        withUrl.accept("query 추가", url + (url.contains("?") ? "&" : "?") + "utm_source=x");
        withUrl.accept("fragment", url + "#spec");
        withUrl.accept("host www 변경", url.contains("://www.") ? url.replace("://www.", "://") : url.replace("://", "://www."));
        withUrl.accept("다른 상품 번호", url.replaceFirst("[0-9]+(/?)$", "1$1").replaceFirst("product_no=[0-9]+", "product_no=1"));
        for (var region : List.of(List.of("/kr/", "/jp/"), List.of("://kr.", "://us."), List.of(".co.kr", ".com"), List.of("ankerjapan.com", "anker.com"),
                List.of(".co.jp", ".com"), List.of("/sec/", "/uk/"), List.of(".com/products/", ".com/uk/products/"), List.of(".com/p/", ".com/en_us/p/")))
            if (url.contains(region.get(0))) withUrl.accept("지역 " + region.get(0), url.replace(region.get(0), region.get(1)));
        out.put("url null", new ProductFact(f.name(), f.value(), null, f.quote(), f.fetchedAt(), f.verificationStatus()));

        for (var value : Arrays.asList(f.value() + " ", " " + f.value(), f.value().toLowerCase(), f.value().toUpperCase(), "미지원", "아니요", "", null))
            if (!f.value().equals(value)) out.put("value " + value, new ProductFact(f.name(), value, url, f.quote(), f.fetchedAt(), f.verificationStatus()));
        for (var quote : Arrays.asList(f.quote() + " ", " " + f.quote(), f.quote().substring(1), f.quote().substring(0, f.quote().length() - 1),
                f.quote() + " 미지원", f.quote().replaceFirst(" ", " "), f.quote().toLowerCase(), "", null))
            if (!f.quote().equals(quote)) out.put("quote " + quote, new ProductFact(f.name(), f.value(), url, quote, f.fetchedAt(), f.verificationStatus()));
        for (var name : List.of(f.name() + " ", "ANC 지원".equals(f.name()) ? "방수" : "ANC 지원", "ANC", "형태 ", "가격"))
            if (!f.name().equals(name)) out.put("name " + name, new ProductFact(name, f.value(), url, f.quote(), f.fetchedAt(), f.verificationStatus()));
        return out;
    }

    private static Set<String> reviewed(CatalogProduct product, Instant at) {
        return product.usableFacts(Instant.now()).stream().filter(f -> f.fetchedAt().equals(at) && !f.fetchedAt().equals(ORIGINAL))
                .map(ProductFact::name).collect(Collectors.toCollection(TreeSet::new));
    }

    /** 시도 시각과 무관하게 manifest의 원래 확인 시각에서 바뀐 사양. 시도 시각 비교가 놓치는 갱신도 잡는다. */
    private static Set<String> touched(CatalogProduct product) {
        return product.usableFacts(Instant.now()).stream().filter(f -> !ORIGINAL.equals(f.fetchedAt()))
                .map(ProductFact::name).collect(Collectors.toCollection(TreeSet::new));
    }

    private static CatalogProduct product(String id, CatalogProduct.Fact... manifestFacts) {
        var facts = Arrays.stream(manifestFacts).map(f -> new CatalogProduct.Fact(new ProductFact(f.evidence().name(), f.evidence().value(),
                f.evidence().sourceUrl(), f.evidence().quote(), ORIGINAL, "UNREVIEWED"), CatalogProduct.ReviewCycle.HARDWARE)).toList();
        var product = new CatalogProduct(id);
        product.register(1, "Spec Buds", "https://example.com/buy", "test:" + id, facts, true, "Test", CatalogProduct.BrandStatus.KNOWN);
        return product;
    }

    private static List<CatalogImporter.Entry> manifest() {
        try (var stream = SpecificationRefreshWorkersTest.class.getResourceAsStream("/catalog/earbuds.json")) {
            return List.of(new ObjectMapper().readValue(stream, CatalogImporter.Entry[].class));
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }

    private static final List<Class<?>> SOURCE_TYPES = CASES.stream().<Class<?>>map(Case::source).distinct().toList();

    static final class Harness {
        final Map<Class<?>, Object> sources = new LinkedHashMap<>();
        final SpecificationRefreshRunnerTest.RecordingJdbc jdbc = new SpecificationRefreshRunnerTest.RecordingJdbc(new ArrayList<>());
        final CatalogProductRepository products = mock(CatalogProductRepository.class);
        final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        final CatalogSpecificationRefresh worker;
        private final Case c;

        Harness(Case c) throws Exception { this(c, true, ON); }
        Harness(Case c, boolean enabled, CatalogProperties config) throws Exception {
            this.c = c;
            for (var type : SOURCE_TYPES) sources.put(type, mock(type));
            var constructor = c.type().getConstructors()[0];
            assertThat(constructor.getParameterTypes()).containsExactly(boolean.class, CatalogProperties.class, CatalogProductRepository.class,
                    JdbcTemplate.class, c.source(), PlatformTransactionManager.class);
            worker = (CatalogSpecificationRefresh) constructor.newInstance(enabled, config, products, jdbc, sources.get(c.source()), manager);
        }

        void register(CatalogProduct product, boolean active) {
            when(products.findById(product.id())).thenReturn(Optional.of(product));
            when(products.findByActiveTrueOrderByIdAsc()).thenReturn(active ? List.of(product) : List.of());
        }

        void respond(String body) throws Exception {
            var mock = sources.get(c.source());
            when(c.source().getMethod(c.method()).invoke(mock)).thenReturn(body);
            clearInvocations(mock);
        }

        void reset() {
            jdbc.calls.clear();
            clearInvocations(sources.values().toArray());
        }

        List<String> requests() {
            var calls = new ArrayList<String>();
            for (var entry : sources.entrySet())
                for (var invocation : mockingDetails(entry.getValue()).getInvocations())
                    calls.add(entry.getKey().getSimpleName() + "." + invocation.getMethod().getName());
            return calls;
        }
    }

}
