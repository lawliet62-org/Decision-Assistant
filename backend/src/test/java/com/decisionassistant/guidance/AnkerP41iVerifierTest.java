package com.decisionassistant.guidance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import java.time.Instant;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;
public class AnkerP41iVerifierTest {
    public static String page() {
        return "<title>" + AnkerP41iVerifier.TITLE + "</title><h1>" + AnkerP41iVerifier.NAME + "</h1>"
                + "<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/91/'>"
                + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"" + AnkerP41iVerifier.NAME
                + "\",\"sku\":\"cafe24_ankerkr_1_91\",\"offers\":{\"@type\":\"Offer\",\"url\":\"https://ankerkorea.co.kr/product/anker/91/\","
                + "\"price\":129990,\"priceCurrency\":\"KRW\",\"availability\":\"https://schema.org/InStock\",\"priceValidUntil\":\"2030-12-31 00:00\"}}</script>"
                + "<script>var product_code = 'P00000DN';var item_code = 'P00000DN000A';var product_sale_price = 69900;"
                + "var single_option_stock_data = '{\\\"use_stock\\\":true,\\\"use_soldout\\\":\\\"T\\\",\\\"stock_number\\\":71,\\\"is_reserve_stat\\\":\\\"N\\\"}';</script>"
                + "<div class='xans-product-detail'><table><tr><th>판매가</th><td><strong id='span_product_price_text'>129,990원</strong></td></tr>"
                + "<tr><th>할인가</th><td><span id='span_optimum_discount_price'>69,900원</span></td></tr></table>"
                + "<div class='productAction'><a><span id='actionBuy'>구매하기</span></a></div></div>";
    }
    public static String spec() {
        return "<title>Soundcore P41i | 完全ワイヤレスイヤホンの製品情報 | Anker Japan 公式オンラインストア</title>"
                + "<link rel='canonical' href='" + AnkerP41iVerifier.SPEC_URL + "'><h1>Soundcore P41i</h1>"
                + "<div class='pfs-text'><h3>ウルトラノイズキャンセリング 2.0</h3><p>" + AnkerP41iVerifier.QUOTE + "し、音楽に集中できます。</p></div>";
    }
    @Test void singleProductRequiresExactPriceStockAndIdentity() {
        var page = page(); var now = Instant.parse("2026-10-30T00:00:00Z");
        assertThat(AnkerP41iVerifier.price(page, now)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("69900"));
        for (var invalid : new String[]{page.replace("InStock", "OutOfStock"),page.replace("P00000DN000A", "P00000DN000B"),
                page.replace("stock_number\\\":71", "stock_number\\\":0"),page.replace("할인가</th>", "회원 할인가</th>"),
                page.replace("69,900원", "59,900원"),page.replace("A3937", "A3936"),page.replace("2030-12-31", "2020-12-31"),
                page.replace("/anker/91/\",", "/anker/91/?coupon=1\","),page.replace("\"KRW\"", "\"USD\""),
                page.replace("구매하기", "품절"),page.replace("<a><span", "<a style='display:none'><span")})
            assertThat(AnkerP41iVerifier.price(invalid, now)).isEmpty();
    }
    // 2026-12-05 직접 HTTP 관측(상품 91)의 가격 조합만 축약했다. JSON-LD price가 화면 할인가·product_sale_price와 같고 화면 정상가보다 작다.
    static String salePricedPage() { return page().replace("\"price\":129990", "\"price\":69900"); }
    @Test void salePricedJsonLdAndSaleEqualToRegularAreAccepted() {
        var now = Instant.parse("2026-10-30T00:00:00Z"); var sale = salePricedPage();
        assertThat(sale).doesNotContain("\"price\":129990");
        assertThat(AnkerP41iVerifier.price(sale, now)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("69900"));
        var flat = page().replace("69,900원", "129,990원").replace("product_sale_price = 69900", "product_sale_price = 129990");
        assertThat(AnkerP41iVerifier.price(flat, now)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("129990"));
    }
    @Test void jsonLdPriceMustMatchDisplayedRegularOrDisplayedSale() {
        var now = Instant.parse("2026-10-30T00:00:00Z"); var sale = salePricedPage();
        try (var logs = new LogCapture(AnkerP41iVerifier.class)) {
            assertThat(AnkerP41iVerifier.price(page().replace("\"price\":129990", "\"price\":99900"), now)).isEmpty();
            assertThat(AnkerP41iVerifier.price(sale.replace("129,990원", "59,990원"), now)).isEmpty();
            assertThat(AnkerP41iVerifier.price(sale.replace("product_sale_price = 69900", "product_sale_price = 59900"), now)).isEmpty();
            assertThat(AnkerP41iVerifier.price(sale.replace("priceValidUntil", "priceValidFrom"), now)).isEmpty();
            // now + 72시간 = 2026-11-02 09:00 KST
            assertThat(AnkerP41iVerifier.price(sale.replace("2030-12-31 00:00", "2026-11-02 08:59"), now)).isEmpty();
            assertThat(AnkerP41iVerifier.price(sale.replace("할인가</th>", "회원 할인가</th>"), now)).isEmpty();
            assertThat(logs.messages()).containsExactly("anker_price_check product_no=91 stage=DISPLAYED_REGULAR_PRICE",
                    "anker_price_check product_no=91 stage=DISPLAYED_SALE_PRICE", "anker_price_check product_no=91 stage=SCRIPT_SALE_PRICE",
                    "anker_price_check product_no=91 stage=OFFER_URL_OR_VALIDITY_PARSE", "anker_price_check product_no=91 stage=PRICE_VALID_UNTIL",
                    "anker_price_check product_no=91 stage=SALE_ROW");
        }
    }
    @Test void rejectionLogsOnlyFixedProductNumberAndStage() {
        var page = page(); var now = Instant.parse("2026-10-30T00:00:00Z");
        try (var logs = new LogCapture(AnkerP41iVerifier.class)) {
            assertThat(AnkerP41iVerifier.price(page, now)).isPresent();
            assertThat(AnkerP41iVerifier.price(page.replace("2030-12-31 00:00", "2026-11-01 23:00"), now)).isEmpty();
            assertThat(AnkerP41iVerifier.price(page.replace("stock_number\\\":71", "stock_number\\\":0"), now)).isEmpty();
            assertThat(AnkerP41iVerifier.price(page.replace("A3937", "A3936"), now)).isEmpty();
            assertThat(logs.messages()).containsExactly("anker_price_check product_no=91 stage=PRICE_VALID_UNTIL",
                    "anker_price_check product_no=91 stage=STOCK_STATE", "anker_price_check product_no=91 stage=PAGE_IDENTITY");
            assertThat(logs.messages()).allSatisfy(text -> assertThat(text).doesNotContain("69,900", "129,990", "<"));
        }
    }
    @Test void manufacturerSpecRequiresModelAndAdaptiveFeature() {
        var spec = spec(); assertThat(AnkerP41iVerifier.specification(spec)).isTrue();
        assertThat(AnkerP41iVerifier.specification(spec.replace("a3937", "a3936"))).isFalse();
        assertThat(AnkerP41iVerifier.specification(spec.replace("P41i", "P40i"))).isFalse();
        assertThat(AnkerP41iVerifier.specification(spec.replace("自動で調節し、", "調節しません。"))).isFalse();
    }

    // 표 기반 거절 사례: 한 요소만 바꾸고 첫 거절 단계(anker_price_check product_no=91)까지 고정한다.
    private static final Instant NOW = Instant.parse("2026-10-30T00:00:00Z");
    private static final String OFFER = "\"priceCurrency\":\"KRW\"";
    private static void assertRejectedAt(String html, Instant now, String stage) {
        try (var logs = new LogCapture(AnkerP41iVerifier.class)) {
            assertThat(AnkerP41iVerifier.price(html, now)).isEmpty();
            assertThat(logs.messages()).containsExactly("anker_price_check product_no=91 stage=" + stage);
        }
    }
    private static Arguments reject(String name, String html, String stage) { return Arguments.of(name, html, stage); }
    static Stream<Arguments> rejectedPages() {
        var page = page();
        var ld = page.substring(page.indexOf("<script type='application/ld+json'>"), page.indexOf("</script>") + "</script>".length());
        var stock = "var single_option_stock_data = '";
        return Stream.of(
                reject("canonical이 다른 상품", page.replace("/product/anker/91/'>", "/product/anker/92/'>"), "PAGE_IDENTITY"),
                reject("canonical 없음", page.replace("<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/91/'>", ""), "PAGE_IDENTITY"),
                reject("title이 다른 구성", page.replace("<title>" + AnkerP41iVerifier.TITLE, "<title>P41i 단품"), "PAGE_IDENTITY"),
                reject("h1이 2개", page + "<h1>" + AnkerP41iVerifier.NAME + "</h1>", "PAGE_IDENTITY"),
                reject("JSON-LD 파싱 실패", page + "<script type='application/ld+json'>{broken</script>", "JSON_LD_PARSE"),
                reject("Product 없음", page.replace("\"@type\":\"Product\"", "\"@type\":\"ProductGroup\""), "PRODUCT_IDENTITY"),
                reject("Product 2개", page + ld, "PRODUCT_IDENTITY"),
                reject("Product SKU가 다른 상품", page.replace("cafe24_ankerkr_1_91", "cafe24_ankerkr_1_92"), "PRODUCT_IDENTITY"),
                reject("Product 이름이 다른 모델", page.replace("\"name\":\"" + AnkerP41iVerifier.NAME, "\"name\":\"" + AnkerP41iVerifier.NAME + " 세트"), "PRODUCT_IDENTITY"),
                reject("품절", page.replace("InStock", "OutOfStock"), "OFFER"),
                reject("예약 판매", page.replace("InStock", "PreOrder"), "OFFER"),
                reject("판매 종료", page.replace("InStock", "Discontinued"), "OFFER"),
                reject("KRW가 아닌 통화", page.replace(OFFER, "\"priceCurrency\":\"USD\""), "OFFER"),
                reject("AggregateOffer", page.replace("\"@type\":\"Offer\"", "\"@type\":\"AggregateOffer\""), "OFFER"),
                reject("Offer URL이 다른 상품", page.replace("/anker/91/\",", "/anker/92/\","), "OFFER"),
                reject("조건부 priceSpecification", page.replace(OFFER, OFFER + ",\"priceSpecification\":{\"price\":59900}"), "OFFER"),
                reject("회원 대상 eligibleCustomerType", page.replace(OFFER, OFFER + ",\"eligibleCustomerType\":\"Member\""), "OFFER"),
                reject("묶음 수량 eligibleQuantity", page.replace(OFFER, OFFER + ",\"eligibleQuantity\":{\"minValue\":2}"), "OFFER"),
                reject("회원 등급 validForMemberTier", page.replace(OFFER, OFFER + ",\"validForMemberTier\":\"VIP\""), "OFFER"),
                reject("대여 businessFunction", page.replace(OFFER, OFFER + ",\"businessFunction\":\"LeaseOut\""), "OFFER"),
                reject("중고 상품", page.replace(OFFER, OFFER + ",\"itemCondition\":\"https://schema.org/UsedCondition\""), "OFFER"),
                // 공식 판매처 정책이 query 있는 주소를 먼저 거절하므로 OFFER 단계에서 끝난다.
                reject("Offer URL에 쿠폰 query", page.replace("/anker/91/\",", "/anker/91/?coupon=1\","), "OFFER"),
                reject("Offer URL에 fragment", page.replace("/anker/91/\",", "/anker/91/#member\","), "OFFER_URL"),
                reject("할인 기간 종료", page.replace("2030-12-31 00:00", "2026-10-29 00:00"), "PRICE_VALID_UNTIL"),
                reject("priceValidUntil 없음", page.replace(",\"priceValidUntil\":\"2030-12-31 00:00\"", ""), "OFFER_URL_OR_VALIDITY_PARSE"),
                reject("가격 0", page.replace("\"price\":129990", "\"price\":0"), "OFFER_PRICE_FORMAT"),
                reject("가격 음수", page.replace("\"price\":129990", "\"price\":-129990"), "OFFER_PRICE_FORMAT"),
                reject("가격 소수", page.replace("\"price\":129990", "\"price\":129990.5"), "OFFER_PRICE_FORMAT"),
                reject("가격 9자리", page.replace("\"price\":129990", "\"price\":100000000"), "OFFER_PRICE_FORMAT"),
                reject("옵션 선택이 새로 생김", page.replace("<div class='productAction'>", "<select product_type='product_option'><option>구성</option></select><div class='productAction'>"), "OPTION_PRESENT"),
                reject("구매 버튼 품절", page.replace("구매하기", "품절"), "PURCHASE_AREA"),
                reject("구매 버튼 aria-hidden", page.replace("<a><span", "<a aria-hidden='true'><span"), "PURCHASE_AREA"),
                reject("정상가 영역 없음", page.replace("id='span_product_price_text'", "id='other'"), "PURCHASE_AREA"),
                reject("할인가 행 라벨이 회원가", page.replace("<th>할인가</th>", "<th>회원 할인가</th>"), "SALE_ROW"),
                reject("할인가 행에 쿠폰 조건", page.replace("69,900원</span>", "69,900원</span><em>쿠폰 적용</em>"), "SALE_ROW"),
                reject("할인가 원 단위 없음", page.replace("69,900원</span>", "69,900</span>"), "DISPLAYED_PRICE_FORMAT"),
                reject("표시 정상가가 구조화 가격과 다름", page.replace("129,990원", "139,990원"), "DISPLAYED_REGULAR_PRICE"),
                // 2026-12-02 운영 관측(#151 결정 대기): JSON-LD price가 할인가와 같아진 구조는 현재 수용하지 않는다.
                reject("구조화 가격이 할인가와 같음", page.replace("\"price\":129990", "\"price\":69900"), "DISPLAYED_REGULAR_PRICE"),
                reject("할인가가 정상가보다 큼", page.replace("69,900원", "139,900원").replace("product_sale_price = 69900", "product_sale_price = 139900"), "DISPLAYED_SALE_PRICE"),
                reject("재고 데이터 없음", page.replace(stock, "var other_stock_data = '"), "STOCK_DATA"),
                reject("재고 데이터 2개", page + "<script>" + stock + "{}';</script>", "STOCK_DATA"),
                reject("상품 코드가 다름", page.replace("product_code = 'P00000DN'", "product_code = 'P00000DM'"), "ITEM_CODE"),
                reject("품목 코드 2개", page + "<script>var item_code = 'P00000DN000B';</script>", "ITEM_CODE"),
                reject("스크립트 할인가 없음", page.replace("var product_sale_price = 69900;", ""), "SCRIPT_SALE_PRICE"),
                reject("스크립트 할인가가 다름", page.replace("product_sale_price = 69900", "product_sale_price = 59900"), "SCRIPT_SALE_PRICE"),
                reject("재고 관리 안 함", page.replace("use_stock\\\":true", "use_stock\\\":false"), "STOCK_STATE"),
                reject("품절 표시 사용 안 함", page.replace("use_soldout\\\":\\\"T", "use_soldout\\\":\\\"F"), "STOCK_STATE"),
                reject("재고 음수", page.replace("stock_number\\\":71", "stock_number\\\":-1"), "STOCK_STATE"),
                reject("재고 수가 문자열", page.replace("stock_number\\\":71", "stock_number\\\":\\\"71\\\""), "STOCK_STATE"),
                reject("예약 판매 상태", page.replace("is_reserve_stat\\\":\\\"N", "is_reserve_stat\\\":\\\"Y"), "STOCK_STATE"),
                reject("재고 JSON 깨짐", page.replace(stock, stock + "{broken"), "STOCK_PARSE"));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("rejectedPages")
    void rejectsEachUnconfirmedPurchaseConditionAtItsStage(String name, String html, String stage) {
        assertThat(AnkerP41iVerifier.price(page(), NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("69900"));
        assertRejectedAt(html, NOW, stage);
    }
    @Test void missingInputClockAndOversizedPageAreRejected() {
        assertRejectedAt(null, NOW, "HTML_SIZE");
        assertRejectedAt(page() + " ".repeat(2_000_000), NOW, "HTML_SIZE");
        assertRejectedAt(page(), null, "CLOCK_MISSING");
    }
    @Test void discountMustRemainValidForTheWholeSeventyTwoHourPriceLifetimeInSeoulTime() {
        // NOW + 72시간 = 2026-11-02 09:00 KST. 그 시각까지 유효하면 수용하고 1분 짧으면 보류한다.
        var exact = page().replace("2030-12-31 00:00", "2026-11-02 09:00");
        assertThat(AnkerP41iVerifier.price(exact, NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("69900"));
        assertRejectedAt(page().replace("2030-12-31 00:00", "2026-11-02 08:59"), NOW, "PRICE_VALID_UNTIL");
    }
}
