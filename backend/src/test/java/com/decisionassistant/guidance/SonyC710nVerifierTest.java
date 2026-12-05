package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.*;

class SonyC710nVerifierTest {
    // 실제 DOM에서 가격·구성 검증에 필요한 짧은 구조만 재구성했다.
    static final String HTML = """
            <title>WF-C710N : 오디오 : 무선 이어폰</title>
            <div class='product_view_about'><p class='product_tit'>WF-C710N</p>
            <div class='product_price'><div class='original'><span class='price'>149,000</span>원</div>
            <div class='sale'><strong class='price'>139,000</strong>원</div></div>
            <div class='result_btn_box'><a class='direct' href='/order/sheet'>바로 구매</a></div></div>
            <a class='opt_list'>WF-C710N / 글래스 블루</a><a class='opt_list'>WF-C710N / 블랙</a>
            <a class='opt_list'>WF-C710N / 화이트</a><a class='opt_list'>WF-C710N / 핑크</a>
            <div class='selected_opt'><div class='opt_info'><span class='opt_name'>WF-C710N / 글래스 블루</span>
            <input class='count' value='1'><p class='opt_price'><strong class='price'>139,000</strong>원</p>
            </div></div>
            """;

    @Test void requiresOneSelectedBlueItemWithMatchingPublicPrice() {
        assertThat(SonyC710nVerifier.price(HTML)).contains(new java.math.BigDecimal("139000"));
        assertThat(SonyC710nVerifier.price(HTML.replace("href='/order/sheet'", "href='https://store.sony.co.kr/order/sheet'")))
                .contains(new java.math.BigDecimal("139000"));
        for (var invalid : List.of(HTML.replace("class='opt_info'", "class='unselected'"),
                HTML.replace("value='1'", "value='2'"), HTML.replace("class='opt_name'>WF-C710N / 글래스 블루", "class='opt_name'>WF-C710N / 블랙"),
                HTML.replace("class='sale'", "class='member'"), HTML.replace("139,000</strong>원</p>", "130,000</strong>원</p>"),
                HTML.replace("class='opt_list'>WF-C710N / 글래스 블루", "class='opt_list disabled'>WF-C710N / 글래스 블루"),
                HTML.replace("class='direct'", "class='direct' aria-disabled='true'"),
                HTML.replace("139,000</strong>원</div>", "139,000</strong>원 회원가</div>"),
                HTML + "<div class='selected_opt'></div>", HTML.replace("WF-C710N", "WF-C700N"),
                HTML.replace("href='/order/sheet'", "href='https://evil.example/order/sheet'"),
                HTML.replace("href='/order/sheet'", "href='https://store.sony.co.kr/order/sheet?other=1'"),
                HTML.replace("href='/order/sheet'", "href='http://store.sony.co.kr/order/sheet'")))
            assertThat(SonyC710nVerifier.price(invalid)).isEmpty();
    }

    @Test void catalogOnlyAndExactResolvedUrlAreRequired() {
        var url=SonyC710nVerifier.URL;
        var page=new WebEvidenceProvider.Page("", "", HTML, url);
        assertThat(OfficialProductParser.inspect(url,page,Instant.now(),true).product().identity()).isEqualTo(SonyC710nVerifier.IDENTITY);
        assertThat(OfficialProductParser.inspect(url,page,Instant.now(),false).product()).isNull();
        assertThat(OfficialProductParser.inspect(url,new WebEvidenceProvider.Page("","",HTML,url+"0"),Instant.now(),true).product()).isNull();
        assertThat(OfficialStorePolicy.store(url+"?color=black")).isEmpty();
        assertThat(OfficialStorePolicy.store("https://store.sony.co.kr/product-view/128838585")).isEmpty();
    }

    @Test void specificationNeedsExactSourceModelTitleAndQuote() {
        var fact = new DiscoveryContracts.ProductFact("ANC 지원", "지원", SonyC710nVerifier.SPEC_URL,
                SonyC710nVerifier.ANC_QUOTE, Instant.now(), "UNREVIEWED", null);
        var html = "<title>WF-C710N 무선 노이즈 캔슬링 이어폰 | 30시간 배터리 | 소니코리아</title>"
                + "<link rel='canonical' href='" + SonyC710nVerifier.SPEC_URL + "'><p>" + SonyC710nVerifier.ANC_QUOTE + "</p>";
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        assertThat(SonyC710nVerifier.specification(json.writeValueAsString(java.util.Map.of(SonyC710nVerifier.SPEC_URL,html)), fact)).isTrue();
        for (var invalid : List.of(html.replace("WF-C710N", "WF-C700N"), html.replace("<p>", "<script>").replace("</p>", "</script>"),
                html.replace("rel='canonical'", "rel='alternate'")))
            assertThat(SonyC710nVerifier.specification(json.writeValueAsString(java.util.Map.of(SonyC710nVerifier.SPEC_URL,invalid)), fact)).isFalse();
    }

    // 표 기반 거절 사례: 한 요소만 바꾸고 첫 거절 단계(sony_c710n_price_check)까지 고정한다.
    private static void assertRejectedAt(String html, String... messages) {
        try (var logs = new LogCapture(SonyC710nVerifier.class)) {
            assertThat(SonyC710nVerifier.price(html)).isEmpty();
            assertThat(logs.messages()).containsExactly(messages);
        }
    }
    private static String stage(String stage) { return "sony_c710n_price_check stage=" + stage; }
    static Stream<Arguments> rejectedPages() {
        var root = HTML.substring(HTML.indexOf("<div class='product_view_about'>"), HTML.indexOf("<a class='opt_list'>"));
        return Stream.of(
                Arguments.of("다른 모델 페이지", HTML.replace("WF-C710N", "WF-C700N"), "PRODUCT_REGION_OR_PAGE_IDENTITY"),
                Arguments.of("상품 영역 2개", HTML + root, "PRODUCT_REGION_OR_PAGE_IDENTITY"),
                Arguments.of("canonical이 다른 상품", "<link rel='canonical' href='https://store.sony.co.kr/product-view/128838585'>" + HTML, "PRODUCT_REGION_OR_PAGE_IDENTITY"),
                Arguments.of("상품명이 세트 구성", HTML.replace("<p class='product_tit'>WF-C710N</p>", "<p class='product_tit'>WF-C710N 세트</p>"), "MODEL_NAME"),
                Arguments.of("상품명 2개", HTML.replace("<p class='product_tit'>WF-C710N</p>", "<p class='product_tit'>WF-C710N</p><p class='product_tit'>WF-C710N</p>"), "MODEL_NAME"),
                Arguments.of("판매가 영역이 회원가", HTML.replace("class='sale'", "class='member'"), "SALE_AREA_AMBIGUOUS"),
                Arguments.of("판매가 영역 2개", HTML.replace("<div class='sale'>", "<div class='sale'><strong class='price'>129,000</strong>원</div><div class='sale'>"), "SALE_AREA_AMBIGUOUS"),
                Arguments.of("판매가에 회원가 문구", HTML.replace("139,000</strong>원</div>", "139,000</strong>원 회원가</div>"), "SALE_FORMAT_OR_CONDITIONS"),
                Arguments.of("판매가에 쿠폰 문구", HTML.replace("139,000</strong>원</div>", "139,000</strong>원 (쿠폰 적용)</div>"), "SALE_FORMAT_OR_CONDITIONS"),
                Arguments.of("판매가 쉼표 없음", HTML.replace("139,000", "139000"), "SALE_FORMAT_OR_CONDITIONS"),
                Arguments.of("판매가가 다른 통화", HTML.replace("139,000</strong>원</div>", "139,000</strong>USD</div>"), "SALE_FORMAT_OR_CONDITIONS"),
                Arguments.of("선택 항목 없음", HTML.replace("class='opt_info'", "class='unselected'"), "SELECTED_CONFIGURATION_MISSING"),
                Arguments.of("선택 영역 2개", HTML + "<div class='selected_opt'></div>", "SELECTED_CONFIGURATION_MISSING"),
                Arguments.of("선택 항목 2개", HTML.replace("원</p>\n</div></div>", "원</p>\n</div><div class='opt_info'></div></div>"), "SELECTED_CONFIGURATION_MISSING"),
                Arguments.of("수량 2", HTML.replace("value='1'", "value='2'"), "SELECTED_LABEL_QUANTITY_OR_PRICE"),
                Arguments.of("선택 색상이 블랙", HTML.replace("class='opt_name'>WF-C710N / 글래스 블루", "class='opt_name'>WF-C710N / 블랙"), "SELECTED_LABEL_QUANTITY_OR_PRICE"),
                Arguments.of("소계가 다름", HTML.replace("139,000</strong>원</p>", "130,000</strong>원</p>"), "SELECTED_LABEL_QUANTITY_OR_PRICE"),
                Arguments.of("소계에 조건 문구", HTML.replace("139,000</strong>원</p>", "139,000</strong>원 카드할인</p>"), "SELECTED_LABEL_QUANTITY_OR_PRICE"),
                Arguments.of("선택 옵션 disabled class", HTML.replace("class='opt_list'>WF-C710N / 글래스 블루", "class='opt_list disabled'>WF-C710N / 글래스 블루"), "SELECTED_OPTION_UNAVAILABLE"),
                Arguments.of("선택 옵션 soldout class", HTML.replace("class='opt_list'>WF-C710N / 글래스 블루", "class='opt_list soldout'>WF-C710N / 글래스 블루"), "SELECTED_OPTION_UNAVAILABLE"),
                Arguments.of("선택 옵션 disabled 속성", HTML.replace("class='opt_list'>WF-C710N / 글래스 블루", "class='opt_list' disabled>WF-C710N / 글래스 블루"), "SELECTED_OPTION_UNAVAILABLE"),
                Arguments.of("선택 옵션 aria-disabled", HTML.replace("class='opt_list'>WF-C710N / 글래스 블루", "class='opt_list' aria-disabled='true'>WF-C710N / 글래스 블루"), "SELECTED_OPTION_UNAVAILABLE"),
                Arguments.of("구매 링크 aria-disabled", HTML.replace("class='direct'", "class='direct' aria-disabled='true'"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 링크 disabled 속성", HTML.replace("class='direct'", "class='direct' disabled"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 링크 soldout class", HTML.replace("class='direct'", "class='direct soldout'"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 링크 문구가 판매종료", HTML.replace(">바로 구매<", ">판매종료<"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 링크 문구가 구매불가", HTML.replace(">바로 구매<", ">구매불가<"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 링크 없음", HTML.replace("class='direct'", "class='cart'"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 링크 2개", HTML.replace("바로 구매</a>", "바로 구매</a><a class='direct' href='/order/sheet'>바로 구매</a>"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 링크가 다른 호스트", HTML.replace("href='/order/sheet'", "href='https://evil.example/order/sheet'"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 링크에 query", HTML.replace("href='/order/sheet'", "href='https://store.sony.co.kr/order/sheet?other=1'"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 링크가 http", HTML.replace("href='/order/sheet'", "href='http://store.sony.co.kr/order/sheet'"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("판매가 0", HTML.replace("139,000", "0,000"), "PRICE_RANGE"),
                Arguments.of("판매가 1억 초과", HTML.replace("139,000", "100,000,001"), "PRICE_RANGE"));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("rejectedPages")
    void rejectsEachUnconfirmedPurchaseConditionAtItsStage(String name, String html, String stage) {
        assertThat(SonyC710nVerifier.price(HTML)).contains(new java.math.BigDecimal("139000"));
        assertRejectedAt(html, stage(stage));
    }
    // 숨김 판정: fixture의 상위 구조는 재구성본이므로 위치·신호별 로그 값까지 고정한다.
    private static final String LINK_BOX = "<div class='result_btn_box'>";
    private static final String ROOT = "<div class='product_view_about'>";
    private static String region(String openTag, String closeTag) {
        return HTML.replace(ROOT, openTag + ROOT).replace("바로 구매</a></div></div>", "바로 구매</a></div></div>" + closeTag);
    }
    static Stream<Arguments> hiddenPurchaseLinks() {
        return Stream.of(
                Arguments.of("링크 hidden 속성", HTML.replace("class='direct'", "class='direct' hidden"), "HIDDEN_ATTRIBUTE depth=0 scope=SELF"),
                Arguments.of("링크 display none", HTML.replace("class='direct'", "class='direct' style='display:none'"), "DISPLAY_NONE depth=0 scope=SELF"),
                Arguments.of("링크 visibility hidden", HTML.replace("class='direct'", "class='direct' style='visibility: hidden'"), "VISIBILITY_HIDDEN depth=0 scope=SELF"),
                Arguments.of("버튼 영역 hidden 속성", HTML.replace(LINK_BOX, "<div class='result_btn_box' hidden>"), "HIDDEN_ATTRIBUTE depth=1 scope=INSIDE_REGION"),
                Arguments.of("버튼 영역 disabled 속성", HTML.replace(LINK_BOX, "<div class='result_btn_box' disabled>"), "DISABLED depth=1 scope=INSIDE_REGION"),
                Arguments.of("버튼 영역 aria-disabled", HTML.replace(LINK_BOX, "<div class='result_btn_box' aria-disabled='true'>"), "ARIA_DISABLED depth=1 scope=INSIDE_REGION"),
                Arguments.of("버튼 영역 display none", HTML.replace(LINK_BOX, "<div class='result_btn_box' style='display: none !important'>"), "DISPLAY_NONE depth=1 scope=INSIDE_REGION"),
                Arguments.of("버튼 영역 visibility collapse", HTML.replace(LINK_BOX, "<div class='result_btn_box' style='Visibility: Collapse'>"), "VISIBILITY_HIDDEN depth=1 scope=INSIDE_REGION"),
                Arguments.of("상품 영역 root display none", HTML.replace(ROOT, "<div class='product_view_about' style='display:none'>"), "DISPLAY_NONE depth=2 scope=REGION_ROOT"),
                Arguments.of("상품 영역 root hidden 속성", HTML.replace(ROOT, "<div class='product_view_about' hidden>"), "HIDDEN_ATTRIBUTE depth=2 scope=REGION_ROOT"),
                Arguments.of("상품 영역 위 display none", region("<main style='display:none'>", "</main>"), "DISPLAY_NONE depth=3 scope=ABOVE_REGION"),
                Arguments.of("상품 영역 위 hidden 속성", region("<main hidden>", "</main>"), "HIDDEN_ATTRIBUTE depth=3 scope=ABOVE_REGION"));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("hiddenPurchaseLinks")
    void rejectsHiddenPurchaseLinkWithSignalDepthAndScope(String name, String html, String fields) {
        assertRejectedAt(html, stage("PURCHASE_LINK_HIDDEN signal=" + fields));
    }
    static Stream<Arguments> visiblePurchaseLinks() {
        var blue = "<a class='opt_list'>WF-C710N / 글래스 블루</a>";
        var pink = "<a class='opt_list'>WF-C710N / 핑크</a>";
        return Stream.of(
                Arguments.of("버튼 영역 display block", HTML.replace(LINK_BOX, "<div class='result_btn_box' style='display: block'>")),
                Arguments.of("버튼 영역 빈 style", HTML.replace(LINK_BOX, "<div class='result_btn_box' style=''>")),
                Arguments.of("링크 backface-visibility hidden", HTML.replace("class='direct'", "class='direct' style='backface-visibility: hidden'")),
                Arguments.of("링크 사용자 정의 속성 --cta-display none", HTML.replace("class='direct'", "class='direct' style='--cta-display: none'")),
                Arguments.of("버튼 영역 aria-hidden", HTML.replace(LINK_BOX, "<div class='result_btn_box' aria-hidden='true'>")),
                Arguments.of("링크 형제의 숨겨진 요소", HTML.replace("바로 구매</a>", "바로 구매</a><a class='cart' hidden style='display:none'>장바구니</a>")),
                Arguments.of("상품 영역 visibility hidden 아래 가까운 visible", HTML.replace(ROOT, "<div class='product_view_about' style='visibility:hidden'>")
                        .replace(LINK_BOX, "<div class='result_btn_box' style='visibility: visible'>")),
                Arguments.of("닫힌 옵션 목록 안의 선택 옵션", HTML.replace(blue, "<ul class='opt_layer' style='display:none' hidden>" + blue).replace(pink, pink + "</ul>")));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("visiblePurchaseLinks")
    void acceptsPurchaseLinkWithoutHiddenSignal(String name, String html) {
        try (var logs = new LogCapture(SonyC710nVerifier.class)) {
            assertThat(SonyC710nVerifier.price(html)).contains(new java.math.BigDecimal("139000"));
            assertThat(logs.messages()).isEmpty();
        }
    }
    @Test void linkOwnConditionsKeepTheirStageEvenWhenAncestorIsHidden() {
        var hiddenBox = HTML.replace(LINK_BOX, "<div class='result_btn_box' style='display:none'>");
        assertRejectedAt(hiddenBox.replace("class='direct'", "class='direct' disabled"), stage("PURCHASE_UNAVAILABLE"));
        assertRejectedAt(hiddenBox.replace("class='direct'", "class='direct soldout'"), stage("PURCHASE_UNAVAILABLE"));
        assertRejectedAt(hiddenBox.replace(">바로 구매<", ">품절<"), stage("PURCHASE_UNAVAILABLE"));
    }

    @Test void missingOrOversizedInputIsRejectedBeforeParsing() {
        assertRejectedAt(null, stage("HTML_MISSING_OR_TOO_LARGE"));
        assertRejectedAt(HTML + " ".repeat(2_000_000), stage("HTML_MISSING_OR_TOO_LARGE"));
        assertRejectedAt("", stage("PRODUCT_REGION_OR_PAGE_IDENTITY"));
    }
    @Test void changedOptionListLogsOnlyCountsWithoutLabels() {
        var blue = "<a class='opt_list'>WF-C710N / 글래스 블루</a>";
        assertRejectedAt(HTML.replace(blue, blue + "<a class='opt_list'>WF-C710N / 그린</a>"),
                "sony_c710n_option_list count=5 distinct=5 expectedMatches=4", stage("OPTION_LIST_CHANGED"));
        assertRejectedAt(HTML.replace(">WF-C710N / 핑크<", ">WF-C710N / 블랙<"),
                "sony_c710n_option_list count=4 distinct=3 expectedMatches=4", stage("OPTION_LIST_CHANGED"));
        assertRejectedAt(HTML.replace("<a class='opt_list'>WF-C710N / 핑크</a>", ""),
                "sony_c710n_option_list count=3 distinct=3 expectedMatches=3", stage("OPTION_LIST_CHANGED"));
        // 선택 색상 자체에 품절 표기가 붙으면 등록 선택지와 달라진 것으로 보고 보류한다.
        assertRejectedAt(HTML.replace("class='opt_list'>WF-C710N / 글래스 블루", "class='opt_list'>WF-C710N / 글래스 블루 (품절)"),
                "sony_c710n_option_list count=4 distinct=4 expectedMatches=3", stage("OPTION_LIST_CHANGED"));
        try (var logs = new LogCapture(SonyC710nVerifier.class)) {
            SonyC710nVerifier.price(HTML.replace(blue, blue + "<a class='opt_list'>WF-C710N / 그린</a>"));
            assertThat(logs.messages()).allSatisfy(text -> assertThat(text).doesNotContain("그린", "글래스", "139,000", "<"));
        }
    }
}
