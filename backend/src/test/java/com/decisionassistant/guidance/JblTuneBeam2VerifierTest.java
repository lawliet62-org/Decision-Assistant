package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.*;

public class JblTuneBeam2VerifierTest {
    // 실제 DOM의 검증 필드만 재구성한 fixture이며 실제 공급자 응답은 아니다.
    public static final String HTML = """
            <title>JBL TUNE BEAM 2 어댑티브 노이즈 캔슬링 무선 이어폰 | JBLTBEAM2BLKAS | Samsung 대한민국</title>
            <link rel='canonical' href='%s'>
            <script type='application/ld+json'>{"@type":"Product","@id":"%s","name":"%s","sku":"%s",
              "offers":{"@type":"Offer","url":"%s","priceCurrency":"KRW","availability":"https://schema.org/InStock","price":99000}}</script>
            <div id='goodsRevampOrderSummary'><h4 class='prod-title'>%s</h4><p class='prod-sku'>%s</p>
              <div class='summary-price-list'><dl class='event-price'><dt>기준가</dt><dd><span data-price='99000'>99,000</span> 원</dd></dl></div>
              <div>최대 혜택가와 카드 안내는 기준가 증거로 사용하지 않는다.</div><strong id='finalPrc'>99,000</strong><strong class='pd-total-price' name='totalPrice'>99,000</strong>
              <button id='btnDirect' data-cta-type='normal'>구매하기</button></div>
            <input id='countPrd' value='1' max='186'>
            """.formatted(JblTuneBeam2Verifier.URL, JblTuneBeam2Verifier.URL, JblTuneBeam2Verifier.NAME,
                    JblTuneBeam2Verifier.SKU, JblTuneBeam2Verifier.URL, JblTuneBeam2Verifier.NAME,
                    JblTuneBeam2Verifier.SKU);
    public static final String SPEC_HTML = "<title>" + JblTuneBeam2Verifier.SPEC_TITLE + "</title><link rel='canonical' href='"
            + JblTuneBeam2Verifier.SPEC_URL + "'><h1 itemprop='name'>JBL Tune Beam 2</h1><div class='feature-slide'><p>"
            + JblTuneBeam2Verifier.ANC_QUOTE + "</p><p>" + JblTuneBeam2Verifier.ANDROID_QUOTE + "</p></div>";

    @Test void requiresOneSkuPublicBasePriceAndMatchingPurchaseAmount() {
        assertThat(JblTuneBeam2Verifier.price(HTML)).contains(new java.math.BigDecimal("99000"));
        assertThat(JblTuneBeam2Verifier.price(HTML + "<script type='application/ld+json'>{\"@type\":[\"WebPage\",\"ItemPage\"]}</script>"))
                .contains(new java.math.BigDecimal("99000"));
        for (var invalid : List.of(HTML.replace("value='1'", "value='2'"),
                HTML.replace("data-price='99000'", "data-price='89000'"), HTML.replace("99,000</span>", "89,000</span>"),
                HTML.replace("기준가</dt>", "회원가</dt>"), HTML.replace("id='finalPrc'>99,000", "id='finalPrc'>89,000"),
                HTML.replace("name='totalPrice'>99,000", "name='totalPrice'>89,000"),
                HTML.replace("id='btnDirect'", "id='btnDirect' disabled"), HTML.replace("id='btnDirect'", "id='btnDirect' style='display:none'"),
                HTML.replace("schema.org/InStock", "schema.org/OutOfStock"), HTML.replace("JBLTBEAM2BLKAS", "JBLTBEAM2WHTAS"),
                HTML.replace("max='186'", "max='0'"), HTML.replace("\"price\":99000", "\"eligibleCustomerType\":\"Member\",\"price\":99000"),
                HTML + "<input id='countPrd' value='1'>", HTML.replace(".com/sec/", ".com/other/")))
            assertThat(JblTuneBeam2Verifier.price(invalid)).isEmpty();
    }

    @Test void limitedToRegisteredCatalogUrl() {
        var page = new WebEvidenceProvider.Page("", "", HTML, JblTuneBeam2Verifier.URL);
        assertThat(OfficialProductParser.inspect(JblTuneBeam2Verifier.URL, page, Instant.now(), true).product().identity()).isEqualTo(JblTuneBeam2Verifier.IDENTITY);
        assertThat(OfficialProductParser.inspect(JblTuneBeam2Verifier.URL, page, Instant.now(), false).product()).isNull();
        assertThat(OfficialStorePolicy.store(JblTuneBeam2Verifier.URL + "?member=true")).isEmpty();
        assertThat(OfficialStorePolicy.store(JblTuneBeam2Verifier.URL.replace("BLKAS", "WHTAS"))).isEmpty();
    }

    @Test void requiresModelCanonicalAndQuoteInsideFeatureParagraph() {
        var fact = new DiscoveryContracts.ProductFact("ANC 지원", "지원", JblTuneBeam2Verifier.SPEC_URL,
                JblTuneBeam2Verifier.ANC_QUOTE, Instant.now(), "UNREVIEWED");
        assertThat(JblTuneBeam2Verifier.specification(SPEC_HTML, fact)).isTrue();
        for (var invalid : List.of(SPEC_HTML.replace("JBL Tune Beam 2", "JBL Tune Beam 3"),
                SPEC_HTML.replace("feature-slide", "related-product"), SPEC_HTML.replace("</p>", " 미지원</p>"), SPEC_HTML.replace("<p>", "<script>").replace("</p>", "</script>"),
                SPEC_HTML.replace("rel='canonical'", "rel='alternate'")))
            assertThat(JblTuneBeam2Verifier.specification(invalid, fact)).isFalse();
    }

    // 표 기반 거절 사례: 한 요소만 바꾸고 첫 거절 단계(jbl_tunebeam2_price_check)까지 고정한다.
    private static final String CURRENCY = "\"priceCurrency\":\"KRW\"";
    private static void assertRejectedAt(String html, String stage) {
        try (var logs = new LogCapture(JblTuneBeam2Verifier.class)) {
            assertThat(JblTuneBeam2Verifier.price(html)).isEmpty();
            assertThat(logs.messages()).containsExactly("jbl_tunebeam2_price_check stage=" + stage);
        }
    }
    static Stream<Arguments> rejectedPages() {
        var ld = HTML.substring(HTML.indexOf("<script"), HTML.indexOf("</script>") + "</script>".length());
        var region = "<div id='goodsRevampOrderSummary'>";
        return Stream.of(
                Arguments.of("canonical이 다른 경로", HTML.replace(".com/sec/", ".com/other/"), "PAGE_IDENTITY"),
                Arguments.of("다른 색상 SKU 페이지", HTML.replace("JBLTBEAM2BLKAS", "JBLTBEAM2WHTAS"), "PAGE_IDENTITY"),
                Arguments.of("title이 다른 상품", HTML.replace("| Samsung 대한민국</title>", "| 기획전</title>"), "PAGE_IDENTITY"),
                Arguments.of("canonical 2개", HTML + "<link rel='canonical' href='" + JblTuneBeam2Verifier.URL + "'>", "PAGE_IDENTITY"),
                Arguments.of("JSON-LD가 지나치게 큼", HTML + "<script type='application/ld+json'>{\"x\":\"" + "a".repeat(200_001) + "\"}</script>", "JSON_SIZE"),
                Arguments.of("JSON-LD 파싱 실패", HTML + "<script type='application/ld+json'>{broken</script>", "PARSE_FAILED"),
                Arguments.of("Product 없음", HTML.replace("\"@type\":\"Product\"", "\"@type\":\"WebPage\""), "PRODUCT_COUNT"),
                Arguments.of("Product 2개", HTML + ld, "PRODUCT_COUNT"),
                Arguments.of("Product 이름이 다른 모델", HTML.replace("\"name\":\"" + JblTuneBeam2Verifier.NAME, "\"name\":\"JBL TUNE BEAM"), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("Product @id가 다른 주소", HTML.replace("\"@id\":\"" + JblTuneBeam2Verifier.URL, "\"@id\":\"" + JblTuneBeam2Verifier.URL + "?x=1"), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("Offer URL이 다른 주소", HTML.replace("\"url\":\"" + JblTuneBeam2Verifier.URL, "\"url\":\"" + JblTuneBeam2Verifier.URL + "#member"), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("offers가 배열", HTML.replace("\"offers\":{", "\"offers\":[{").replace("\"price\":99000}}", "\"price\":99000}]}"), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("AggregateOffer", HTML.replace("\"@type\":\"Offer\"", "\"@type\":\"AggregateOffer\""), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("KRW가 아닌 통화", HTML.replace(CURRENCY, "\"priceCurrency\":\"USD\""), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("품절", HTML.replace("schema.org/InStock", "schema.org/OutOfStock"), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("예약 판매", HTML.replace("schema.org/InStock", "schema.org/PreOrder"), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("판매 종료", HTML.replace("schema.org/InStock", "schema.org/Discontinued"), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("조건부 priceSpecification", HTML.replace(CURRENCY, CURRENCY + ",\"priceSpecification\":{\"price\":89000}"), "CONDITIONAL_OFFER"),
                Arguments.of("회원 대상 eligibleCustomerType", HTML.replace(CURRENCY, CURRENCY + ",\"eligibleCustomerType\":\"Member\""), "CONDITIONAL_OFFER"),
                Arguments.of("묶음 수량 eligibleQuantity", HTML.replace(CURRENCY, CURRENCY + ",\"eligibleQuantity\":{\"minValue\":2}"), "CONDITIONAL_OFFER"),
                Arguments.of("회원 등급 validForMemberTier", HTML.replace(CURRENCY, CURRENCY + ",\"validForMemberTier\":\"VIP\""), "CONDITIONAL_OFFER"),
                Arguments.of("대여 businessFunction", HTML.replace(CURRENCY, CURRENCY + ",\"businessFunction\":\"LeaseOut\""), "CONDITIONAL_OFFER"),
                Arguments.of("할인 기간 priceValidUntil", HTML.replace(CURRENCY, CURRENCY + ",\"priceValidUntil\":\"2030-12-31\""), "CONDITIONAL_OFFER"),
                Arguments.of("중고 상품", HTML.replace(CURRENCY, CURRENCY + ",\"itemCondition\":\"https://schema.org/UsedCondition\""), "CONDITIONAL_OFFER"),
                Arguments.of("가격 0", HTML.replace("\"price\":99000", "\"price\":0"), "PRICE_FORMAT"),
                Arguments.of("가격 음수", HTML.replace("\"price\":99000", "\"price\":-99000"), "PRICE_FORMAT"),
                Arguments.of("가격 소수", HTML.replace("\"price\":99000", "\"price\":99000.5"), "PRICE_FORMAT"),
                Arguments.of("가격 쉼표 문자열", HTML.replace("\"price\":99000", "\"price\":\"99,000\""), "PRICE_FORMAT"),
                Arguments.of("가격 9자리", HTML.replace("\"price\":99000", "\"price\":100000000"), "PRICE_FORMAT"),
                Arguments.of("구매 영역 없음", HTML.replace(region, "<div id='goodsSummary'>"), "PURCHASE_REGION"),
                Arguments.of("구매 영역 2개", HTML + region + "</div>", "PURCHASE_REGION"),
                Arguments.of("구매 영역 제품명이 다른 모델", HTML.replace("<h4 class='prod-title'>" + JblTuneBeam2Verifier.NAME, "<h4 class='prod-title'>JBL TUNE BEAM"), "SELECTED_SKU"),
                Arguments.of("구매 영역 SKU가 다른 색상", HTML.replace("<p class='prod-sku'>JBLTBEAM2BLKAS", "<p class='prod-sku'>JBLTBEAM2WHTAS"), "SELECTED_SKU"),
                Arguments.of("기준가 라벨이 회원가", HTML.replace("기준가</dt>", "회원가</dt>"), "BASE_PRICE_REGION"),
                Arguments.of("기준가 영역 2개", HTML.replace("</dl></div>", "</dl><dl class='event-price'><dt>기준가</dt><dd><span data-price='99000'>99,000</span> 원</dd></dl></div>"), "BASE_PRICE_REGION"),
                Arguments.of("기준가 data-price가 다름", HTML.replace("data-price='99000'", "data-price='89000'"), "BASE_PRICE_AMOUNT"),
                Arguments.of("기준가 표시가 다름", HTML.replace("99,000</span>", "89,000</span>"), "BASE_PRICE_AMOUNT"),
                Arguments.of("기준가에 카드 조건", HTML.replace("</span> 원</dd>", "</span> 원 (카드 할인 시)</dd>"), "BASE_PRICE_AMOUNT"),
                Arguments.of("선택 총액이 다름", HTML.replace("id='finalPrc'>99,000", "id='finalPrc'>89,000"), "DISPLAYED_TOTAL_OR_BENEFIT_DIFFERENT"),
                Arguments.of("최대 혜택가가 다름", HTML.replace("name='totalPrice'>99,000", "name='totalPrice'>89,000"), "DISPLAYED_TOTAL_OR_BENEFIT_DIFFERENT"),
                Arguments.of("선택 총액 없음", HTML.replace("<strong id='finalPrc'>99,000</strong>", ""), "DISPLAYED_TOTAL_OR_BENEFIT_DIFFERENT"),
                Arguments.of("최대 혜택가 빈 필드", HTML.replace("name='totalPrice'>99,000", "name='totalPrice'>"), "DISPLAYED_TOTAL_OR_BENEFIT_DIFFERENT"),
                Arguments.of("수량 2", HTML.replace("value='1'", "value='2'"), "QUANTITY_OR_STOCK"),
                Arguments.of("재고 상한 0", HTML.replace("max='186'", "max='0'"), "QUANTITY_OR_STOCK"),
                Arguments.of("재고 상한 없음", HTML.replace(" max='186'", ""), "QUANTITY_OR_STOCK"),
                Arguments.of("수량 입력 2개", HTML + "<input id='countPrd' value='1'>", "QUANTITY_OR_STOCK"),
                Arguments.of("구매 버튼 disabled", HTML.replace("id='btnDirect'", "id='btnDirect' disabled"), "PURCHASE_BUTTON"),
                Arguments.of("구매 버튼 aria-disabled", HTML.replace("id='btnDirect'", "id='btnDirect' aria-disabled='true'"), "PURCHASE_BUTTON"),
                Arguments.of("구매 버튼 display none", HTML.replace("id='btnDirect'", "id='btnDirect' style='display:none'"), "PURCHASE_BUTTON"),
                Arguments.of("구매 버튼 visibility hidden", HTML.replace("id='btnDirect'", "id='btnDirect' style='visibility: hidden'"), "PURCHASE_BUTTON"),
                Arguments.of("구매 버튼 soldout class", HTML.replace("id='btnDirect'", "id='btnDirect' class='btn soldout'"), "PURCHASE_BUTTON"),
                Arguments.of("구매 버튼 문구가 품절", HTML.replace(">구매하기<", ">일시품절<"), "PURCHASE_BUTTON"),
                Arguments.of("구매 버튼이 일반 구매 아님", HTML.replace("data-cta-type='normal'", "data-cta-type='subscription'"), "PURCHASE_BUTTON"));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("rejectedPages")
    void rejectsEachUnconfirmedPurchaseConditionAtItsStage(String name, String html, String stage) {
        assertThat(JblTuneBeam2Verifier.price(HTML)).contains(new java.math.BigDecimal("99000"));
        assertRejectedAt(html, stage);
    }
    // 숨김 판정: fixture의 상위 구조는 재구성본이므로 위치·신호별 로그 값까지 고정한다.
    private static final String BUTTON = "<button id='btnDirect' data-cta-type='normal'>구매하기</button>";
    private static final String REGION = "<div id='goodsRevampOrderSummary'>";
    private static String wrapButton(String... openTags) {
        var open = String.join("", openTags);
        var close = new StringBuilder();
        for (var tag : openTags) close.insert(0, "</" + tag.substring(1, tag.indexOf(' ')) + ">");
        return HTML.replace(BUTTON, open + BUTTON + close);
    }
    private static String wrapRegion(String openTag) {
        var tag = openTag.substring(1, openTag.indexOf(' '));
        return HTML.replace(REGION, openTag + REGION).replace(BUTTON + "</div>", BUTTON + "</div></" + tag + ">");
    }
    static Stream<Arguments> hiddenPurchaseButtons() {
        return Stream.of(
                Arguments.of("버튼 hidden 속성", HTML.replace("id='btnDirect'", "id='btnDirect' hidden"), "HIDDEN_ATTRIBUTE depth=0 scope=SELF"),
                Arguments.of("상위 hidden 속성", wrapButton("<div hidden>"), "HIDDEN_ATTRIBUTE depth=1 scope=INSIDE_REGION"),
                Arguments.of("상위 disabled 속성", wrapButton("<fieldset disabled>"), "DISABLED depth=1 scope=INSIDE_REGION"),
                Arguments.of("상위 aria-disabled", wrapButton("<div aria-disabled='true'>"), "ARIA_DISABLED depth=1 scope=INSIDE_REGION"),
                Arguments.of("두 단계 위 display none", wrapButton("<div style='display:none'>", "<div class='cta'>"), "DISPLAY_NONE depth=2 scope=INSIDE_REGION"),
                Arguments.of("상위 display none 대소문자·important", wrapButton("<div style='color: red; DISPLAY : None !important'>"), "DISPLAY_NONE depth=1 scope=INSIDE_REGION"),
                Arguments.of("상위 visibility hidden", wrapButton("<div style='visibility: hidden'>"), "VISIBILITY_HIDDEN depth=1 scope=INSIDE_REGION"),
                Arguments.of("상위 visibility collapse", wrapButton("<div style='visibility:collapse'>"), "VISIBILITY_HIDDEN depth=1 scope=INSIDE_REGION"),
                Arguments.of("구매 영역 root hidden 속성", HTML.replace(REGION, "<div id='goodsRevampOrderSummary' hidden>"), "HIDDEN_ATTRIBUTE depth=1 scope=REGION_ROOT"),
                Arguments.of("구매 영역 root display none", HTML.replace(REGION, "<div id='goodsRevampOrderSummary' style='display: none'>"), "DISPLAY_NONE depth=1 scope=REGION_ROOT"),
                Arguments.of("구매 영역 위 display none", wrapRegion("<section style='display:none'>"), "DISPLAY_NONE depth=2 scope=ABOVE_REGION"),
                Arguments.of("구매 영역 위 visibility hidden", wrapRegion("<section style='visibility: hidden'>"), "VISIBILITY_HIDDEN depth=2 scope=ABOVE_REGION"),
                Arguments.of("가까운 visible 위의 display none", wrapButton("<div style='display:none'>", "<div style='visibility: visible'>"), "DISPLAY_NONE depth=2 scope=INSIDE_REGION"));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("hiddenPurchaseButtons")
    void rejectsHiddenPurchaseButtonWithSignalDepthAndScope(String name, String html, String fields) {
        assertRejectedAt(html, "PURCHASE_BUTTON_HIDDEN signal=" + fields);
    }
    static Stream<Arguments> visiblePurchaseButtons() {
        return Stream.of(
                Arguments.of("상위 display block", wrapButton("<div style='display: block'>")),
                Arguments.of("상위 빈 style", wrapButton("<div style=''>")),
                Arguments.of("상위 backface-visibility hidden", wrapButton("<div style='backface-visibility: hidden'>")),
                Arguments.of("상위 사용자 정의 속성 --cta-display none", wrapButton("<div style='--cta-display: none'>")),
                Arguments.of("상위 aria-hidden", wrapButton("<div aria-hidden='true'>")),
                Arguments.of("상위 aria-disabled false", wrapButton("<div aria-disabled='false'>")),
                Arguments.of("버튼 형제의 숨겨진 요소", HTML.replace(BUTTON, "<span hidden style='display:none'>안내</span>" + BUTTON + "<p disabled style='visibility:hidden'>품절 안내</p>")),
                Arguments.of("상위 visibility hidden 아래 가까운 visible", wrapButton("<div style='visibility: hidden'>", "<div style='visibility: visible'>")),
                Arguments.of("구매 영역 위 visibility hidden 아래 root visible", wrapRegion("<section style='visibility:hidden'>").replace(REGION, "<div id='goodsRevampOrderSummary' style='visibility: visible'>")));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("visiblePurchaseButtons")
    void acceptsButtonWithoutHiddenSignal(String name, String html) {
        try (var logs = new LogCapture(JblTuneBeam2Verifier.class)) {
            assertThat(JblTuneBeam2Verifier.price(html)).contains(new java.math.BigDecimal("99000"));
            assertThat(logs.messages()).isEmpty();
        }
    }
    @Test void buttonOwnConditionsKeepTheirStageEvenWhenAncestorIsHidden() {
        var hiddenParent = wrapButton("<div style='display:none'>");
        assertRejectedAt(hiddenParent.replace("id='btnDirect'", "id='btnDirect' disabled"), "PURCHASE_BUTTON");
        assertRejectedAt(hiddenParent.replace("id='btnDirect'", "id='btnDirect' class='btn soldout'"), "PURCHASE_BUTTON");
        assertRejectedAt(hiddenParent.replace("id='btnDirect'", "id='btnDirect' style='display:none'"), "PURCHASE_BUTTON");
    }
    @Test void hiddenRejectionLogHasOnlyFixedValues() {
        try (var logs = new LogCapture(JblTuneBeam2Verifier.class)) {
            JblTuneBeam2Verifier.price(wrapButton("<div class='cta-wrap' style='display:none'>"));
            assertThat(logs.messages()).singleElement().satisfies(text ->
                    assertThat(text).doesNotContain("cta-wrap", "style", "99", "구매하기", "<"));
        }
    }

    @Test void missingOrOversizedInputIsRejectedBeforeParsing() {
        assertRejectedAt(null, "HTML_SIZE");
        assertRejectedAt(HTML + " ".repeat(2_000_000), "HTML_SIZE");
        assertRejectedAt("", "PAGE_IDENTITY");
    }
}
