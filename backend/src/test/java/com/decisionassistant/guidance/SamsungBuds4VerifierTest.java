package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.*;
import static com.decisionassistant.guidance.DiscoveryContracts.*;

public class SamsungBuds4VerifierTest {
    static final Instant AT=Instant.parse("2026-11-13T13:00:00Z");
    // 공개 DOM의 필요한 구조만 재구성했다. 실제 수집 결과와 구분한다.
    public static final String HTML="""
            <title>%s</title><link rel='canonical' href='%s'>
            <script type='application/ld+json'>{"@type":["WebPage","ItemPage"]}</script>
            <script type='application/ld+json'>{"@type":"ProductGroup","@id":"%s","hasVariant":[
              {"name":"갤럭시 버즈4|화이트","sku":"%s","color":"화이트","offers":{"@type":"Offer","url":"%s",
              "priceCurrency":"KRW","price":"220200","availability":"https://schema.org/InStock","itemCondition":"https://schema.org/NewCondition"}},
              {"name":"갤럭시 버즈4 프로|화이트","sku":"SM-R640NZWAKOO","color":"화이트","offers":{"price":"323100"}}]}</script>
            <p id='bcBottomMdlCode'>%s</p><div id='goodsInfo'><p class='pd_txt'>%s</p></div>
            <div><input type='radio' data-bc-opt-gb='30' checked><label><strong class='choice_tit'>갤럭시 버즈4</strong></label></div>
            <li><input type='radio' data-bc-opt-gb='10' checked><label><span class='color_txt'>화이트</span></label></li>
            <input id='buy_count' value=''><span aria-live='polite' id='buy_count_status'>1</span>
            <dt id='bcOrgPriceDt'>기준가</dt><span id='bcOrgPrice'>259,000</span><dt id='bcPriceNm'>혜택가</dt>
            <em id='bcPrice' data-price='220200'>220,200</em><em id='bcTotalPrice' data-price='220200'>220,200</em>
            <li id='defaultDiscountInfo' data-discount-amount='38800'><h5 class='list_tit'>즉시 할인</h5><span class='list_price'><em>-38,800</em> 원</span></li>
            <div><input id='chkPayBenefitCard' type='checkbox' disabled><span class='price'>금액대 미달성</span></div>
            <button id='btnDirect' data-cta-type='normal'>구매하기</button>
            <p>기간 : 2026.11.01 ~ 2026.11.22</p>
            """.formatted(SamsungBuds4Verifier.TITLE,SamsungBuds4Verifier.CANONICAL,SamsungBuds4Verifier.GROUP,
                    SamsungBuds4Verifier.SKU,SamsungBuds4Verifier.URL,SamsungBuds4Verifier.SKU,SamsungBuds4Verifier.SKU);
    public static final String SPEC_HTML="<title>"+SamsungBuds4Verifier.TITLE+"</title><link rel='canonical' href='"
            +SamsungBuds4Verifier.CANONICAL+"'><p>갤럭시 버즈4는 뛰어난 사운드 시스템 "
            +SamsungBuds4Verifier.ANC_QUOTE+"</p><p>"+SamsungBuds4Verifier.BASIC_QUOTE+"</p>";

    @Test void selectedVariantInstantDiscountAndNoCardBenefitMustAgree() {
        assertThat(SamsungBuds4Verifier.price(HTML,AT)).contains(new java.math.BigDecimal("220200"));
        assertThat(OfficialProductParser.inspect(SamsungBuds4Verifier.URL,new WebEvidenceProvider.Page("","",HTML+" ".repeat(2_000_000),SamsungBuds4Verifier.URL),AT,true).product()).isNotNull();
        assertThat(SamsungBuds4Verifier.price(HTML+" ".repeat(3_000_000),AT)).isEmpty();
        for(var bad:List.of(HTML.replace("'buy_count_status'>1","'buy_count_status'>2"),
                HTML.replace("data-price='220200'>220,200</em><em id='bcTotalPrice'","data-price='210200'>210,200</em><em id='bcTotalPrice'"),
                HTML.replace("data-discount-amount='38800'","data-discount-amount='38801'"),
                HTML.replace("즉시 할인</h5>","회원 쿠폰</h5>"),HTML.replace("checkbox' disabled","checkbox' checked"),
                HTML.replace("금액대 미달성","할인 적용"),HTML.replace("id='btnDirect'","id='btnDirect' disabled"),
                HTML.replace("<button id='btnDirect'","<div hidden><button id='btnDirect'").replace("</button>","</button></div>"),
                HTML.replace("class='color_txt'>화이트","class='color_txt'>블랙"),
                HTML.replace("class='choice_tit'>갤럭시 버즈4","class='choice_tit'>갤럭시 버즈4 프로"),
                HTML.replace("schema.org/InStock","schema.org/OutOfStock"),HTML.replace("\"priceCurrency\":\"KRW\"","\"priceCurrency\":\"USD\""),
                HTML.replace("기간 : 2026.11.01 ~ 2026.11.22","기간 : 2026.11.01 ~ 2026.11.14"),
                HTML+"<p>기간 : 2026.11.01 ~ 2026.11.30</p>",HTML+"<p id='bcBottomMdlCode'>other</p>"))
            assertThat(SamsungBuds4Verifier.price(bad,AT)).isEmpty();
        assertThat(SamsungBuds4Verifier.price(HTML,Instant.parse("2026-11-21T00:00:00Z"))).isEmpty();
    }

    @Test void baseLabelIsAcceptedOnlyWithoutAnyInstantDiscount() {
        // 2026-11-29 렌더링 관측: 즉시 할인이 끝나 혜택가 라벨이 기준가로 바뀌고 할인 0원, 기준가=총액이 됐다. 금액은 fixture 값이다.
        var none = HTML.replace("\"price\":\"220200\"", "\"price\":\"250000\"").replace("<span id='bcOrgPrice'>259,000", "<span id='bcOrgPrice'>250,000")
                .replace("<dt id='bcPriceNm'>혜택가", "<dt id='bcPriceNm'>기준가").replace("data-price='220200'>220,200", "data-price='250000'>250,000")
                .replace("data-discount-amount='38800'", "data-discount-amount='0'").replace("<em>-38,800</em>", "<em>-0</em>")
                .replace("<p>기간 : 2026.11.01 ~ 2026.11.22</p>", "");
        assertThat(SamsungBuds4Verifier.price(none, AT)).contains(new java.math.BigDecimal("250000"));
        assertThat(SamsungBuds4Verifier.price(none, Instant.parse("2026-11-29T09:40:00Z"))).contains(new java.math.BigDecimal("250000"));
        var product = OfficialProductParser.inspect(SamsungBuds4Verifier.URL, new WebEvidenceProvider.Page("", "", none, SamsungBuds4Verifier.URL), AT, true).product();
        assertThat(product.priceQuote()).isEqualTo("즉시 할인 없는 기준가 250000원");
        assertThat(product.offer().priceBasis()).doesNotContain("즉시 할인·");
        assertThat(OfficialProductParser.inspect(SamsungBuds4Verifier.URL, new WebEvidenceProvider.Page("", "", HTML, SamsungBuds4Verifier.URL), AT, true)
                .product().priceQuote()).isEqualTo("즉시 할인 적용가 220200원");
        try (var logs = new LogCapture(SamsungBuds4Verifier.class)) {
            // 기준가 라벨에 할인 금액이 함께 있으면 할인 여부가 모순되므로 거절한다.
            assertThat(SamsungBuds4Verifier.price(HTML.replace("<dt id='bcPriceNm'>혜택가", "<dt id='bcPriceNm'>기준가"), AT)).isEmpty();
            assertThat(SamsungBuds4Verifier.price(none.replace("<span id='bcOrgPrice'>250,000", "<span id='bcOrgPrice'>260,000"), AT)).isEmpty();
            assertThat(SamsungBuds4Verifier.price(none.replace("<dt id='bcPriceNm'>기준가", "<dt id='bcPriceNm'>최대 혜택가"), AT)).isEmpty();
            assertThat(SamsungBuds4Verifier.price(none.replace("data-price='250000'>250,000</em><em id='bcTotalPrice' data-price='250000'>250,000",
                    "data-price='250000'>250,000</em><em id='bcTotalPrice' data-price='240000'>240,000"), AT)).isEmpty();
            assertThat(SamsungBuds4Verifier.price(none.replace("금액대 미달성", "할인 적용"), AT)).isEmpty();
            assertThat(logs.messages()).containsExactly("samsung_buds4_price_check stage=BASE_LABEL_WITH_DISCOUNT",
                    "samsung_buds4_price_check stage=DISCOUNT_CALCULATION", "samsung_buds4_price_check stage=PRICE_LABEL",
                    "samsung_buds4_price_check stage=PUBLIC_PRICE_OR_TOTAL", "samsung_buds4_price_check stage=CARD_BENEFIT_UNVERIFIED");
        }
    }

    @Test void onlyExactCatalogUrlAndItsKnownCanonicalAreAllowed() {
        var p=new WebEvidenceProvider.Page("","",HTML,SamsungBuds4Verifier.URL);
        assertThat(OfficialProductParser.inspect(SamsungBuds4Verifier.URL,p,AT,true).product()).isNotNull();
        assertThat(OfficialProductParser.inspect(SamsungBuds4Verifier.URL,p,AT,false).product()).isNull();
        var other=SamsungBuds4Verifier.URL.replace("SM-R540NZWAKOO","SM-R640NZWAKOO");
        assertThat(OfficialStorePolicy.store(other)).isEmpty();
        assertThat(OfficialStorePolicy.store(SamsungBuds4Verifier.URL+"&coupon=true")).isEmpty();
        assertThat(OfficialProductParser.inspect(SamsungBuds4Verifier.URL,new WebEvidenceProvider.Page("","",HTML,other),AT,true).product()).isNull();
    }

    @Test void osIndependentBasicAudioIsNarrowlyMappedWithoutPromotingAppSupport() {
        var fact=new ProductFact("호환성","Android/iOS",SamsungBuds4Verifier.URL,SamsungBuds4Verifier.BASIC_QUOTE,AT,"UNREVIEWED");
        assertThat(SamsungBuds4Verifier.specification(SPEC_HTML,fact)).isTrue();
        for(var platform:List.of("Android","iOS"))
            assertThat(CompatibilityMatcher.check(com.decisionassistant.decision.DecisionTypes.TemplateKey.EARBUDS,platform,List.of(fact),null,true).status()).isEqualTo(RequirementStatus.MEETS);
        var liveOffer=new OfficialOffer(SamsungBuds4Verifier.URL,"삼성닷컴",java.math.BigDecimal.ONE,"KRW",null,AT,"판매가",OfficialStorePolicy.VERSION);
        assertThat(CompatibilityMatcher.check(com.decisionassistant.decision.DecisionTypes.TemplateKey.EARBUDS,"iOS",List.of(fact),liveOffer,false).status()).isEqualTo(RequirementStatus.UNKNOWN);
        var app=new ProductFact("호환성","Android/iOS",SamsungBuds4Verifier.URL,"갤럭시 웨어러블 앱 Android 지원",AT,"UNREVIEWED");
        assertThat(CompatibilityMatcher.check(com.decisionassistant.decision.DecisionTypes.TemplateKey.EARBUDS,"Android",List.of(app),null,true).status()).isEqualTo(RequirementStatus.UNKNOWN);
        assertThat(SamsungBuds4Verifier.specification(SPEC_HTML.replace("SM-R540NZWAKOO","SM-R640NZWAKOO"),fact)).isFalse();
        assertThat(SamsungBuds4Verifier.specification(SPEC_HTML.replace("<p>","<script>").replace("</p>","</script>"),fact)).isFalse();
    }

    // 표 기반 거절 사례: 한 요소만 바꾸고 첫 거절 단계(samsung_buds4_price_check)까지 고정한다.
    private static final String OFFER_KRW = "\"priceCurrency\":\"KRW\"";
    private static void assertRejectedAt(String html, Instant at, String stage) {
        try (var logs = new LogCapture(SamsungBuds4Verifier.class)) {
            assertThat(SamsungBuds4Verifier.price(html, at)).isEmpty();
            assertThat(logs.messages()).containsExactly("samsung_buds4_price_check stage=" + stage);
        }
    }
    static Stream<Arguments> rejectedPages() {
        var group = HTML.substring(HTML.indexOf("<script type='application/ld+json'>{\"@type\":\"ProductGroup\""));
        group = group.substring(0, group.indexOf("</script>") + "</script>".length());
        var card = "<div><input id='chkPayBenefitCard' type='checkbox' disabled><span class='price'>금액대 미달성</span></div>";
        return Stream.of(
                Arguments.of("title이 다른 SKU", HTML.replace("<title>" + SamsungBuds4Verifier.TITLE, "<title>갤럭시 버즈4 프로 (화이트)"), "PAGE_IDENTITY"),
                Arguments.of("canonical이 다른 SKU", HTML.replace("<link rel='canonical' href='" + SamsungBuds4Verifier.CANONICAL, "<link rel='canonical' href='" + SamsungBuds4Verifier.CANONICAL.replace("SM-R540NZWAKOO", "SM-R540NZKAKOO")), "PAGE_IDENTITY"),
                Arguments.of("JSON-LD가 지나치게 큼", HTML + "<script type='application/ld+json'>{\"x\":\"" + "a".repeat(200_001) + "\"}</script>", "JSON_SIZE"),
                Arguments.of("JSON-LD 파싱 실패", HTML + "<script type='application/ld+json'>{broken</script>", "PARSE_FAILED"),
                Arguments.of("ProductGroup 2개", HTML + group, "PRODUCT_GROUP"),
                Arguments.of("ProductGroup @id가 다른 주소", HTML.replace("\"@id\":\"" + SamsungBuds4Verifier.GROUP, "\"@id\":\"" + SamsungBuds4Verifier.GROUP + "pro/"), "PRODUCT_GROUP"),
                Arguments.of("선택 SKU variant 없음", HTML.replace("\"sku\":\"" + SamsungBuds4Verifier.SKU, "\"sku\":\"SM-R540NZKAKOO"), "VARIANT_IDENTITY"),
                Arguments.of("같은 SKU variant 2개", HTML.replace("\"sku\":\"SM-R640NZWAKOO\"", "\"sku\":\"" + SamsungBuds4Verifier.SKU + "\""), "VARIANT_IDENTITY"),
                Arguments.of("variant 이름이 다른 색상", HTML.replace("\"name\":\"갤럭시 버즈4|화이트\"", "\"name\":\"갤럭시 버즈4|블랙\""), "VARIANT_IDENTITY"),
                Arguments.of("variant 색상이 다름", HTML.replaceFirst("\"color\":\"화이트\"", "\"color\":\"블랙\""), "VARIANT_IDENTITY"),
                Arguments.of("Offer URL이 다른 modelCode", HTML.replace("\"url\":\"" + SamsungBuds4Verifier.URL, "\"url\":\"" + SamsungBuds4Verifier.URL.replace("SM-R540NZWAKOO", "SM-R640NZWAKOO")), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("KRW가 아닌 통화", HTML.replace(OFFER_KRW, "\"priceCurrency\":\"USD\""), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("품절", HTML.replace("schema.org/InStock", "schema.org/OutOfStock"), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("예약 판매", HTML.replace("schema.org/InStock", "schema.org/PreOrder"), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("중고 상품", HTML.replace("schema.org/NewCondition", "schema.org/UsedCondition"), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("상품 상태 표기 없음", HTML.replace(",\"itemCondition\":\"https://schema.org/NewCondition\"", ""), "OFFER_IDENTITY_OR_STOCK"),
                Arguments.of("조건부 priceSpecification", HTML.replace(OFFER_KRW, OFFER_KRW + ",\"priceSpecification\":{\"price\":200000}"), "UNSUPPORTED_OFFER_CONDITION"),
                Arguments.of("회원 대상 eligibleCustomerType", HTML.replace(OFFER_KRW, OFFER_KRW + ",\"eligibleCustomerType\":\"Member\""), "UNSUPPORTED_OFFER_CONDITION"),
                Arguments.of("묶음 수량 eligibleQuantity", HTML.replace(OFFER_KRW, OFFER_KRW + ",\"eligibleQuantity\":{\"minValue\":2}"), "UNSUPPORTED_OFFER_CONDITION"),
                Arguments.of("회원 등급 validForMemberTier", HTML.replace(OFFER_KRW, OFFER_KRW + ",\"validForMemberTier\":\"VIP\""), "UNSUPPORTED_OFFER_CONDITION"),
                Arguments.of("대여 businessFunction", HTML.replace(OFFER_KRW, OFFER_KRW + ",\"businessFunction\":\"LeaseOut\""), "UNSUPPORTED_OFFER_CONDITION"),
                Arguments.of("할인 기간 priceValidUntil", HTML.replace(OFFER_KRW, OFFER_KRW + ",\"priceValidUntil\":\"2026-11-22\""), "UNSUPPORTED_OFFER_CONDITION"),
                Arguments.of("가격 0", HTML.replace("\"price\":\"220200\"", "\"price\":\"0\""), "PRICE_FORMAT"),
                Arguments.of("가격 쉼표 문자열", HTML.replace("\"price\":\"220200\"", "\"price\":\"220,200\""), "PRICE_FORMAT"),
                Arguments.of("가격 9자리", HTML.replace("\"price\":\"220200\"", "\"price\":\"100000000\""), "PRICE_FORMAT"),
                Arguments.of("표시 모델 코드가 다름", HTML.replace("<p id='bcBottomMdlCode'>" + SamsungBuds4Verifier.SKU, "<p id='bcBottomMdlCode'>SM-R640NZWAKOO"), "DISPLAYED_SKU"),
                Arguments.of("상품 정보 SKU가 다름", HTML.replace("<p class='pd_txt'>" + SamsungBuds4Verifier.SKU, "<p class='pd_txt'>SM-R640NZWAKOO"), "DISPLAYED_SKU"),
                Arguments.of("표시 모델 코드 중복", HTML + "<p id='bcBottomMdlCode'>other</p>", "DISPLAYED_SKU"),
                Arguments.of("선택 모델이 프로", HTML.replace("class='choice_tit'>갤럭시 버즈4", "class='choice_tit'>갤럭시 버즈4 프로"), "SELECTED_MODEL_OR_COLOR"),
                Arguments.of("선택 색상이 블랙", HTML.replace("class='color_txt'>화이트", "class='color_txt'>블랙"), "SELECTED_MODEL_OR_COLOR"),
                Arguments.of("모델 선택 없음", HTML.replace("data-bc-opt-gb='30' checked", "data-bc-opt-gb='30'"), "SELECTED_MODEL_OR_COLOR"),
                Arguments.of("색상 선택 2개", HTML.replace("화이트</span></label></li>", "화이트</span></label></li><li><input type='radio' data-bc-opt-gb='10' checked><label><span class='color_txt'>블랙</span></label></li>"), "SELECTED_MODEL_OR_COLOR"),
                Arguments.of("수량 2", HTML.replace("'buy_count_status'>1", "'buy_count_status'>2"), "QUANTITY"),
                Arguments.of("수량 입력값 2", HTML.replace("<input id='buy_count' value=''>", "<input id='buy_count' value='2'>"), "QUANTITY"),
                Arguments.of("수량 입력 2개", HTML + "<input id='buy_count' value='1'>", "QUANTITY"),
                Arguments.of("기준가 라벨이 정가", HTML.replace("<dt id='bcOrgPriceDt'>기준가", "<dt id='bcOrgPriceDt'>정가"), "PRICE_LABEL"),
                Arguments.of("혜택가 라벨이 최대 혜택가", HTML.replace("<dt id='bcPriceNm'>혜택가", "<dt id='bcPriceNm'>최대 혜택가"), "PRICE_LABEL"),
                Arguments.of("혜택가가 다름", HTML.replace("data-price='220200'>220,200</em><em id='bcTotalPrice'", "data-price='210200'>210,200</em><em id='bcTotalPrice'"), "PUBLIC_PRICE_OR_TOTAL"),
                Arguments.of("총액 data-price가 다름", HTML.replace("<em id='bcTotalPrice' data-price='220200'", "<em id='bcTotalPrice' data-price='230200'"), "PUBLIC_PRICE_OR_TOTAL"),
                Arguments.of("총액 쉼표 없음", HTML.replace("<em id='bcTotalPrice' data-price='220200'>220,200", "<em id='bcTotalPrice' data-price='220200'>220200"), "PUBLIC_PRICE_OR_TOTAL"),
                Arguments.of("기준가 쉼표 없음", HTML.replace("<span id='bcOrgPrice'>259,000", "<span id='bcOrgPrice'>259000"), "BASE_PRICE"),
                Arguments.of("즉시 할인 라벨이 회원 쿠폰", HTML.replace("즉시 할인</h5>", "회원 쿠폰</h5>"), "INSTANT_DISCOUNT"),
                Arguments.of("즉시 할인 영역 없음", HTML.replace("id='defaultDiscountInfo'", "id='otherDiscountInfo'"), "INSTANT_DISCOUNT"),
                Arguments.of("할인 속성과 표시가 다름", HTML.replace("data-discount-amount='38800'", "data-discount-amount='38801'"), "DISCOUNT_AMOUNT"),
                Arguments.of("할인 속성이 숫자 아님", HTML.replace("data-discount-amount='38800'", "data-discount-amount='38,800'"), "DISCOUNT_AMOUNT"),
                Arguments.of("기준가-할인이 혜택가와 다름", HTML.replace("<span id='bcOrgPrice'>259,000", "<span id='bcOrgPrice'>260,000"), "DISCOUNT_CALCULATION"),
                Arguments.of("카드 혜택 선택됨", HTML.replace("checkbox' disabled", "checkbox' disabled checked"), "CARD_BENEFIT_UNVERIFIED"),
                Arguments.of("카드 혜택 활성", HTML.replace("checkbox' disabled", "checkbox'"), "CARD_BENEFIT_UNVERIFIED"),
                Arguments.of("카드 혜택 적용 문구", HTML.replace("금액대 미달성", "할인 적용"), "CARD_BENEFIT_UNVERIFIED"),
                Arguments.of("카드 혜택 정보 없음", HTML.replace(card, ""), "CARD_BENEFIT_UNVERIFIED"),
                Arguments.of("카드 혜택 11개", HTML.replace(card, card.repeat(11)), "CARD_BENEFIT_UNVERIFIED"),
                Arguments.of("구매 버튼 disabled", HTML.replace("id='btnDirect'", "id='btnDirect' disabled"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 버튼 aria-disabled", HTML.replace("id='btnDirect'", "id='btnDirect' aria-disabled='true'"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 버튼 상위 숨김", HTML.replace("<button id='btnDirect'", "<div hidden><button id='btnDirect'").replace("</button>", "</button></div>"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 버튼 상위 display none", HTML.replace("<button id='btnDirect'", "<div style='display: none'><button id='btnDirect'").replace("</button>", "</button></div>"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 버튼 문구가 품절", HTML.replace(">구매하기<", ">일시품절<"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("구매 버튼이 구독", HTML.replace("data-cta-type='normal'", "data-cta-type='subscription'"), "PURCHASE_UNAVAILABLE"),
                Arguments.of("행사 기간이 72시간 전에 끝남", HTML.replace("기간 : 2026.11.01 ~ 2026.11.22", "기간 : 2026.11.01 ~ 2026.11.14"), "PROMOTION_HORIZON"),
                Arguments.of("서로 다른 행사 기간 2개", HTML + "<p>기간 : 2026.11.01 ~ 2026.11.30</p>", "PROMOTION_HORIZON"),
                Arguments.of("행사 기간 문구 없음", HTML.replace("<p>기간 : 2026.11.01 ~ 2026.11.22</p>", ""), "PROMOTION_HORIZON"),
                Arguments.of("존재하지 않는 종료일", HTML.replace("2026.11.22", "2026.11.31"), "PROMOTION_HORIZON"),
                Arguments.of("행사가 아직 시작 전", HTML.replace("기간 : 2026.11.01", "기간 : 2026.11.14"), "PROMOTION_HORIZON"));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("rejectedPages")
    void rejectsEachUnconfirmedPurchaseConditionAtItsStage(String name, String html, String stage) {
        assertThat(SamsungBuds4Verifier.price(HTML, AT)).contains(new java.math.BigDecimal("220200"));
        assertRejectedAt(html, AT, stage);
    }
    @Test void missingOrOversizedInputIsRejectedBeforeParsing() {
        assertRejectedAt(null, AT, "HTML_SIZE");
        assertRejectedAt(HTML + " ".repeat(SamsungBuds4Verifier.MAX_PRICE_HTML), AT, "HTML_SIZE");
        assertRejectedAt("", AT, "PAGE_IDENTITY");
        // 시각이 없으면 할인 기간을 판정할 수 없으므로 할인 가격을 수용하지 않는다.
        assertThat(SamsungBuds4Verifier.price(HTML, null)).isEmpty();
    }
    @Test void instantDiscountPeriodMustCoverTheWholeSeventyTwoHourLifetimeInSeoulTime() {
        // 기간 2026.11.01-2026.11.22(KST)는 2026-10-31T15:00Z부터 2026-11-22T15:00Z(11-23 00:00 KST)까지다.
        var start = Instant.parse("2026-10-31T15:00:00Z");
        var lastCovered = Instant.parse("2026-11-19T15:00:00Z");
        assertThat(SamsungBuds4Verifier.price(HTML, start)).contains(new java.math.BigDecimal("220200"));
        assertThat(SamsungBuds4Verifier.price(HTML, lastCovered)).contains(new java.math.BigDecimal("220200"));
        assertRejectedAt(HTML, start.minusSeconds(1), "PROMOTION_HORIZON");
        assertRejectedAt(HTML, lastCovered.plusSeconds(1), "PROMOTION_HORIZON");
        // 같은 기간이 여러 번 표시돼도 기간은 하나다. 하이픈 구분도 같은 기간으로 읽는다.
        assertThat(SamsungBuds4Verifier.price(HTML + "<p>기간 : 2026.11.01 - 2026.11.22</p>", AT)).contains(new java.math.BigDecimal("220200"));
        assertThat(SamsungBuds4Verifier.promotionCovers("기간 : 2026.11.01 ~ 2026.11.22", lastCovered)).isTrue();
        assertThat(SamsungBuds4Verifier.promotionCovers("기간 : 2026.11.01 ~ 2026.11.22", lastCovered.plusSeconds(1))).isFalse();
        assertThat(SamsungBuds4Verifier.promotionCovers("기간 : 2026.02.30 ~ 2026.03.22", Instant.parse("2026-03-01T00:00:00Z"))).isFalse();
    }
    @Test void verifiedResultDistinguishesInstantDiscountFromBasePrice() {
        assertThat(SamsungBuds4Verifier.verify(HTML, AT)).contains(new SamsungBuds4Verifier.Verified(new java.math.BigDecimal("220200"), true));
    }
}
