package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;

class BoseProductVerifierTest {
    private static final String URL = BoseProductVerifier.URL;
    private static final String NAME = BoseProductVerifier.NAME;
    private static final String OPTION = "O20260113696597912a514";
    private static final String PAGE = "<link rel='canonical' href='" + URL + "'>"
            + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"" + NAME
            + "\",\"brand\":{\"name\":\"BOSE\"},\"offers\":{\"@type\":\"Offer\",\"price\":229000,\"priceCurrency\":\"KRW\","
            + "\"url\":\"https://bose.co.kr/shop_view/?idx=307\",\"availability\":\"http://schema.org/InStock\"}}</script>"
            + "<div id='prod_goods_form'><h1 class='view_tit'>" + NAME + "</h1><div class='pay_detail'><span class='real_price'>229,000원</span></div>"
            + "<div id='prod_options'><label data-opttype='color' data-optcode='" + OPTION + "' data-title='아이스 블루 (229,000원)'>"
            + "<input type='radio' value='" + OPTION + "'></label></div><div class='buy_btns pc'><a class='_btn_buy' data-bs-prod-code='s2026011323a13db67b522'>구매하기</a></div></div>";
    @Test void requiresExactProductSingleOptionAndPurchasePrice() {
        assertThat(BoseProductVerifier.price(PAGE)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("229000"));
        for (var invalid : java.util.List.of(PAGE.replace("307", "308"), PAGE.replace("BOSE", "OTHER"), PAGE.replace("InStock", "OutOfStock"),
                PAGE.replace("229,000원</span>", "199,000원</span>"), PAGE.replace("229,000원)", "199,000원)"),
                PAGE.replace("type='radio'", "type='radio' disabled"), PAGE.replace("s2026011323a13db67b522", "other"),
                PAGE.replace("</label>", "</label><label data-opttype='color' data-optcode='other'></label>"),
                PAGE.replace("KRW", "USD"), PAGE.replace("<a class='_btn_buy'", "<a disabled class='_btn_buy'"),
                PAGE.replace("buy_btns pc", "buy_btns pc displaynone"), PAGE.replace("class='real_price'", "class='real_price' style='display:none'")))
            assertThat(BoseProductVerifier.price(invalid)).isEmpty();
    }
    @Test void policyRestrictsTheCatalogToTheExactProduct() {
        assertThat(OfficialStorePolicy.store(URL)).isPresent();
        assertThat(OfficialStorePolicy.store(URL.replace("307", "426"))).isEmpty();
        assertThat(OfficialStorePolicy.store(URL + "&other=1")).isEmpty();
        var page = new WebEvidenceProvider.Page("", "", PAGE, URL);
        assertThat(OfficialProductParser.inspect(URL, page, java.time.Instant.now()).product()).isNull();
        assertThat(OfficialProductParser.inspect(URL, page, java.time.Instant.now(), true).product().identity()).isEqualTo("bose-kr:307");
    }

    // 표 기반 거절 사례: 단계 로그가 없으므로 기준 fixture 통과와 한 요소만 바꾼 사본의 거절을 함께 확인한다.
    private static final String CURRENCY = "\"priceCurrency\":\"KRW\"";
    static Stream<Arguments> rejectedPages() {
        var ld = PAGE.substring(PAGE.indexOf("<script"), PAGE.indexOf("</script>") + "</script>".length());
        return Stream.of(
                Arguments.of("canonical 없음", PAGE.replace("<link rel='canonical' href='" + URL + "'>", "")),
                Arguments.of("canonical 2개", "<link rel='canonical' href='" + URL + "'>" + PAGE),
                Arguments.of("JSON-LD 파싱 실패", PAGE + "<script type='application/ld+json'>{broken</script>"),
                Arguments.of("Product 2개", PAGE + ld),
                Arguments.of("Product 없음", PAGE.replace("\"@type\":\"Product\"", "\"@type\":\"ProductGroup\"")),
                Arguments.of("Product 이름이 다른 색상", PAGE.replace("\"name\":\"" + NAME, "\"name\":\"" + NAME.replace("아이스 블루", "블랙"))),
                Arguments.of("예약 판매", PAGE.replace("InStock", "PreOrder")),
                Arguments.of("판매 종료", PAGE.replace("InStock", "Discontinued")),
                Arguments.of("AggregateOffer", PAGE.replace("\"@type\":\"Offer\"", "\"@type\":\"AggregateOffer\"")),
                Arguments.of("Offer URL이 다른 상품", PAGE.replace("shop_view/?idx=307", "shop_view/?idx=308")),
                Arguments.of("할인 기간 priceValidUntil", PAGE.replace(CURRENCY, CURRENCY + ",\"priceValidUntil\":\"2030-12-31\"")),
                Arguments.of("조건부 priceSpecification", PAGE.replace(CURRENCY, CURRENCY + ",\"priceSpecification\":{\"price\":199000}")),
                Arguments.of("회원 대상 eligibleCustomerType", PAGE.replace(CURRENCY, CURRENCY + ",\"eligibleCustomerType\":\"Member\"")),
                Arguments.of("묶음 수량 eligibleQuantity", PAGE.replace(CURRENCY, CURRENCY + ",\"eligibleQuantity\":{\"minValue\":2}")),
                Arguments.of("회원 등급 validForMemberTier", PAGE.replace(CURRENCY, CURRENCY + ",\"validForMemberTier\":\"VIP\"")),
                Arguments.of("대여 businessFunction", PAGE.replace(CURRENCY, CURRENCY + ",\"businessFunction\":\"LeaseOut\"")),
                Arguments.of("중고 상품", PAGE.replace(CURRENCY, CURRENCY + ",\"itemCondition\":\"https://schema.org/UsedCondition\"")),
                Arguments.of("가격 0", PAGE.replace("\"price\":229000", "\"price\":0")),
                Arguments.of("가격 음수", PAGE.replace("\"price\":229000", "\"price\":-229000")),
                Arguments.of("가격 소수", PAGE.replace("\"price\":229000", "\"price\":229000.5")),
                Arguments.of("가격 쉼표 문자열", PAGE.replace("\"price\":229000", "\"price\":\"229,000\"")),
                Arguments.of("가격 9자리", PAGE.replace("\"price\":229000", "\"price\":100000000").replace("229,000원", "100,000,000원")),
                Arguments.of("구매 form 2개", PAGE + "<div id='prod_goods_form'></div>"),
                Arguments.of("상품명 제목이 다른 상품", PAGE.replace("<h1 class='view_tit'>" + NAME, "<h1 class='view_tit'>BOSE QC 울트라 이어버드")),
                Arguments.of("표시가 2개", PAGE.replace("</span></div>", "</span><span class='real_price'>229,000원</span></div>")),
                Arguments.of("표시가에 원 단위 없음", PAGE.replace("229,000원</span>", "229,000</span>")),
                Arguments.of("옵션 select 추가", PAGE.replace("</label></div>", "</label><select><option>구성</option></select></div>")),
                Arguments.of("옵션 코드가 다름", PAGE.replace("data-optcode='" + OPTION + "'", "data-optcode='O2026other'")),
                Arguments.of("옵션 라벨이 다른 색상", PAGE.replace("data-title='아이스 블루", "data-title='블랙")),
                Arguments.of("옵션 input이 radio 아님", PAGE.replace("type='radio'", "type='checkbox'")),
                Arguments.of("옵션 input 값이 다름", PAGE.replace("<input type='radio' value='" + OPTION + "'>", "<input type='radio' value='other'>")),
                Arguments.of("옵션 input이 라벨 밖", PAGE.replace("<input type='radio' value='" + OPTION + "'></label>", "</label><input type='radio' value='" + OPTION + "'>")),
                Arguments.of("옵션 input aria-disabled", PAGE.replace("type='radio'", "type='radio' aria-disabled='true'")),
                Arguments.of("옵션 라벨 숨김", PAGE.replace("<label data-opttype", "<label class='displaynone' data-opttype")),
                Arguments.of("구매 버튼 2개", PAGE.replace("구매하기</a>", "구매하기</a><a class='_btn_buy' data-bs-prod-code='s2026011323a13db67b522'>구매하기</a>")),
                Arguments.of("구매 버튼 품절", PAGE.replace(">구매하기<", ">품절<")),
                Arguments.of("구매 버튼 aria-hidden", PAGE.replace("<a class='_btn_buy'", "<a aria-hidden='true' class='_btn_buy'")));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("rejectedPages")
    void rejectsEachUnconfirmedPurchaseCondition(String name, String html) {
        assertThat(BoseProductVerifier.price(PAGE)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("229000"));
        assertThat(BoseProductVerifier.price(html)).isEmpty();
    }
    @Test void missingOrOversizedInputIsRejected() {
        assertThat(BoseProductVerifier.price(null)).isEmpty();
        assertThat(BoseProductVerifier.price("")).isEmpty();
        assertThat(BoseProductVerifier.price(PAGE + " ".repeat(2_000_000))).isEmpty();
    }
    @Test void newConditionIsTheOnlyAcceptedItemCondition() {
        assertThat(BoseProductVerifier.price(PAGE.replace(CURRENCY, CURRENCY + ",\"itemCondition\":\"https://schema.org/NewCondition\"")))
                .hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("229000"));
    }
}
