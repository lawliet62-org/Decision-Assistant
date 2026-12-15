package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import static com.decisionassistant.guidance.OfficialProductParser.Rejection.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static com.decisionassistant.guidance.DiscoveryContracts.*;

class OfficialProductParserTest {
    private static final String URL = "https://qcystore.co.kr/product/detail.html?product_no=1033";
    private static final String OFFER = "\"offers\":{\"@type\":\"Offer\",\"price\":21900,\"priceCurrency\":\"KRW\"}";
    private static final String PURCHASE = "<article itemscope itemtype='https://schema.org/Product'><h1 itemprop='name'>Buds</h1><table><tr><th>판매가</th><td>21,900원</td></tr></table></article>";
    private OfficialProduct parse(String data) { return parse(data, URL); }
    private OfficialProduct parse(String data, String resolved) {
        return OfficialProductParser.parse(URL, new WebEvidenceProvider.Page("Buds", "Buds ANC 지원", "<script type='application/ld+json'>" + data + "</script>" + PURCHASE, resolved), Instant.now());
    }
    private OfficialProductParser.Result inspect(String data) {
        return inspect(data, PURCHASE);
    }
    private OfficialProductParser.Result inspect(String data, String purchase) {
        return OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", "<script type='application/ld+json'>" + data + "</script>" + purchase, URL), Instant.now());
    }
    private String product(String offer) { return "{\"@type\":\"Product\",\"name\":\"Buds\",\"sku\":\"buds-1\",\"image\":\"/web/product/buds.jpg\"," + offer + "}"; }

    @Test void catalogRejectsKnownOfferExpiryBeforeItsPriceLifetime() {
        var checked = Instant.parse("2026-11-01T00:00:00Z");
        var offer = "\"offers\":{\"@type\":\"Offer\",\"price\":21900,\"priceCurrency\":\"KRW\",\"priceValidUntil\":\"2026-11-03\"}";
        var html = "<script type='application/ld+json'>" + product(offer) + "</script>" + PURCHASE;
        var result = OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", html, URL), checked, true);
        assertThat(result.rejection()).isEqualTo(OfficialProductParser.Rejection.PRICE_EXPIRED);
    }

    @Test void sonySingleProductRequiresUnambiguousPurchaseArea() {
        var url = "https://store.sony.co.kr/product-view/109871591";
        var html = "<title>플로트 런 Float Run : 소니</title><div class='product_view_about'>"
                + "<p class='product_tit'>플로트 런 Float Run</p><div class='product_price has_sale'>"
                + "<div class='original'><span class='price'>169,000</span>원</div><div class='sale'><strong class='price'>159,000</strong>원</div></div>"
                + "<div class='prd_select_box'></div><div class='result_btn_box'><a class='direct' href='/order/sheet'>바로 구매</a></div></div>";
        var result = OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", html, url), Instant.now(), true);
        assertThat(result.product().offer().price()).isEqualByComparingTo("159000");
        assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", html, url), Instant.now()).product()).isNull();
        assertThat(result.product().identity()).isEqualTo("sony-kr:109871591");
        assertThat(result.product().priceQuote()).isEqualTo("판매가 159,000원");
        assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", html, url), Instant.now()).rejection()).isEqualTo(UNREGISTERED_STORE);
        var invalid = Map.of(html.replace("159,000", "회원 159,000"), CONDITIONAL_PRICE, html.replace("prd_select_box", "color_select"), VARIANT_UNSUPPORTED,
                html.replace("/order/sheet", "/other"), UNAVAILABLE, html.replace("바로 구매", "일시품절"), UNAVAILABLE,
                html.replace("class='direct'", "class='direct' disabled"), UNAVAILABLE,
                html.replace("Float Run</p>", "다른 모델</p>"), IDENTITY_INVALID,
                html.replace("<title>플로트 런 Float Run : 소니</title>", ""), IDENTITY_INVALID,
                html.replace("159,000</strong>", "159,000</strong><b class='price'>140,000</b>"), PRICE_CONTEXT_MISSING);
        invalid.forEach((page, reason) -> assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", page, url), Instant.now(), true).rejection())
                .as(reason.name()).isEqualTo(reason));
        assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", html, url + "2"), Instant.now(), true).rejection()).isEqualTo(RESOLVED_URL_MISMATCH);
        assertThat(OfficialStorePolicy.store(url + "?option=other")).isEmpty();
        assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", "<title>소니</title>", url), Instant.now(), true).rejection())
                .isEqualTo(OfficialProductParser.Rejection.PRODUCT_MISSING);
        assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", html + html, url), Instant.now(), true).rejection())
                .isEqualTo(OfficialProductParser.Rejection.PRODUCT_AMBIGUOUS);
    }

    @Test void marshallRequiresExactProductInStockAndMatchingPurchasePrice() {
        var url = "https://www.marshall.com/kr/ko/product/motif-ii-anc?pid=1006450";
        var data = "<h1>MOTIF II A.N.C.</h1><script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"MOTIF II A.N.C.\",\"url\":\"" + url + "\",\"sku\":\"1006450\",\"offers\":{\"@type\":\"Offer\",\"price\":269000,\"priceCurrency\":\"KRW\",\"availability\":\"https://schema.org/InStock\"}}</script>";
        var purchase = "<p aria-label='정상 가격: ₩ 269,000'>₩ 269,000</p><div><p>₩ 269,000</p><button>₩ 269,000 - 장바구니</button></div>";
        var valid = OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", data + purchase, url), Instant.now());
        assertThat(valid.product().identity()).isEqualTo("marshall-kr:1006450");
        var unrelated = "<aside><p aria-label='정상 가격: ₩ 169,000'>₩ 169,000</p></aside>";
        assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", data + purchase + unrelated, url), Instant.now()).product()).isNotNull();
        for (var invalid : List.of(data.replace("InStock", "OutOfStock") + purchase, data.replace("1006450\",\"offers", "1006451\",\"offers") + purchase,
                data + purchase.replace("₩ 269,000 - 장바구니", "₩ 250,000 - 장바구니"), data + purchase.replace("<button>", "<button disabled>"),
                data + purchase + purchase))
            assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", invalid, url), Instant.now()).product()).isNull();
        assertThat(OfficialStorePolicy.store(url.replace("1006450", "1006451"))).isEmpty();
        assertThat(OfficialStorePolicy.store(url + "&other=1")).isEmpty();
        assertThat(OfficialStorePolicy.store(url.replace("www.marshall.com", "marshall.com.evil.example"))).isEmpty();
    }

    @Test void minorIvRequiresMatchingModelSkuInStockAndPurchasePrice() {
        var url = "https://www.marshall.com/kr/ko/product/minor-iv?pid=1006653";
        var data = "<h1>MINOR IV</h1><script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"MINOR IV\",\"url\":\"" + url + "\",\"sku\":\"1006653\",\"offers\":{\"@type\":\"Offer\",\"price\":169000,\"priceCurrency\":\"KRW\",\"availability\":\"https://schema.org/InStock\"}}</script>";
        var purchase = "<p aria-label='정상 가격: ₩ 169,000'>₩ 169,000</p><div><p>₩ 169,000</p><button>₩ 169,000 - 장바구니</button></div>";
        var valid = OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", data + purchase, url), Instant.now(), true);
        assertThat(valid.product().identity()).isEqualTo("marshall-kr:1006653");
        for (var invalid : List.of(data.replace("InStock", "OutOfStock") + purchase, data.replace("MINOR IV", "MOTIF II A.N.C.") + purchase,
                data.replace("1006653", "1006450") + purchase, data + purchase.replace("169,000 - 장바구니", "149,000 - 장바구니"),
                data + purchase.replace("<button>", "<button disabled>"), data + purchase + purchase))
            assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", invalid, url), Instant.now(), true).product()).isNull();
        assertThat(OfficialStorePolicy.store(url.replace("1006653", "1006450"))).isEmpty();
        assertThat(OfficialStorePolicy.store(url + "&color=cream")).isEmpty();
    }
    @Test void applePriceRequiresSinglePurchaseLinkMatchingOfferSkuAndAmount() {
        var url = "https://www.apple.com/kr/shop/buy-airpods/airpods-pro-3";
        var data = "<title>AirPods Pro 3</title><script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"AirPods Pro 3\",\"url\":\"" + url + "\",\"offers\":{\"@type\":\"Offer\",\"sku\":\"MFHP4KH/A\",\"price\":369000,\"priceCurrency\":\"KRW\"}}</script>";
        var purchase = "<div class='product-selection-area'><a data-slot-name='productSelection' href='" + url + "?product=mfhp4kh/a&amp;step=select'><span class='current_price'>₩369,000</span></a></div>";
        var result = OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", data + purchase, url), Instant.now());
        assertThat(result.rejection()).isNull();
        assertThat(result.product().identity()).isEqualTo("apple-kr:mfhp4kh/a");
        for (var invalid : List.of(purchase.replace("mfhp4kh/a", "other"), purchase.replace("369,000", "199,000"), purchase + purchase, purchase.replace("₩369,000", "회원 ₩369,000"), purchase.replace("airpods-pro-3?", "airpods-5?"))) {
            assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", data + invalid, url), Instant.now()).product()).isNull();
        }
    }

    @Test void appleAirpods5SelectedConfigurationMustMatchSkuAndPrice() {
        var url = "https://www.apple.com/kr/shop/buy-airpods/airpods-5/무선-충전-케이스-포함";
        var data = "<title>AirPods 5 무선 충전 케이스 모델</title><script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"AirPods 5 무선 충전 케이스 모델\",\"url\":\"" + url + "\",\"offers\":{\"@type\":\"Offer\",\"sku\":\"MKFT4KH/A\",\"price\":229000,\"priceCurrency\":\"KRW\"}}</script>";
        var selected = "<div class='item selection'><a data-slot-name='productSelection' href='" + url + "?product=mkft4kh/a'><span class='current_price'>₩229,000</span></a></div>";
        var other = "<div class='item'><a data-slot-name='productSelection' href='/kr/shop/buy-airpods/airpods-5/무선-충전-케이스-미포함?product=mkft4kh/a'><span class='current_price'>₩199,000</span></a></div>";
        var html = data + "<div class='product-selection-area'>" + other + selected + "</div>";
        assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", html, url), Instant.now()).product().identity()).isEqualTo("apple-kr:mkft4kh/a");
        for (var invalid : List.of(html.replace("mkft4kh/a'><span class='current_price'>₩229,000", "other'><span class='current_price'>₩229,000"),
                html.replace("₩229,000", "₩199,000"), html.replace("item selection", "item"),
                html.replace(other, other.replace("class='item'", "class='item selection'")),
                html.replace("무선-충전-케이스-포함?product=mkft4kh", "무선-충전-케이스-미포함?product=mkft4kh")))
            assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", invalid, url), Instant.now()).product()).isNull();
    }

    @Test void validatesPriceImageAndOfficialIdentityFromCollectedHtml() {
        var product = parse(product(OFFER));
        assertThat(product.name()).isEqualTo("Buds");
        assertThat(product.offer().price()).isEqualByComparingTo("21900");
        assertThat(product.offer().imageUrl()).isEqualTo("https://qcystore.co.kr/web/product/buds.jpg");
        assertThat(product.offer().purchaseUrl()).isEqualTo(URL);
        assertThat(product.offer().policyVersion()).isEqualTo(OfficialStorePolicy.VERSION);
        assertThat(product.identity()).isEqualTo("qcy-kr:buds-1");
        assertThat(product.offer().seller()).isEqualTo("QCY 공식몰");
        assertThat(product.offer().currency()).isEqualTo("KRW");
        assertThat(product.offer().priceBasis()).isEqualTo("상품 구조화 데이터·구매 영역을 대조한 판매가");
        assertThat(product.priceQuote()).contains("21,900");
        assertThat(parse(product(OFFER).replace("/web/product/buds.jpg", "https://unverified.example/image.jpg")).offer().imageUrl()).isNull();
    }

    @Test void resultFieldsUseNormalizedNameIdentityCleanDescriptionAndFirstImage() {
        var at = Instant.parse("2026-11-01T00:00:00Z");
        var data = "{\"@type\":\"Product\",\"name\":\"Buds\",\"description\":\"<p>좋은 <b>소리</b></p>\",\"image\":[\"/a.jpg\",\"/b.jpg\"]," + OFFER + "}";
        var product = OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", "<script type='application/ld+json'>" + data + "</script>" + PURCHASE, URL), at).product();
        assertThat(product.identity()).as("sku가 없으면 판매처와 정규화한 이름").isEqualTo("qcy-kr:buds");
        assertThat(product.description()).isEqualTo("좋은 소리");
        assertThat(product.offer().imageUrl()).isEqualTo("https://qcystore.co.kr/a.jpg");
        assertThat(product.offer().fetchedAt()).isEqualTo(at);
        var objectImage = inspect(data.replace("[\"/a.jpg\",\"/b.jpg\"]", "{\"url\":\"/c.jpg\"}")).product();
        assertThat(objectImage.offer().imageUrl()).isEqualTo("https://qcystore.co.kr/c.jpg");
        assertThat(inspect(data.replace(",\"image\":[\"/a.jpg\",\"/b.jpg\"]", "")).product().offer().imageUrl()).isNull();
        var longDescription = inspect(data.replace("<p>좋은 <b>소리</b></p>", "가".repeat(1600))).product();
        assertThat(longDescription.description()).hasSize(1500);
    }

    @ParameterizedTest(name = "{0}") @ValueSource(strings = {"\"21900.00\"", "21900.0", "\"21900\""})
    void acceptsWholeKrwPricesWrittenWithZeroDecimals(String price) {
        var result = inspect(product("\"offers\":{\"@type\":\"Offer\",\"price\":" + price + ",\"priceCurrency\":\"KRW\"}"));
        assertThat(result.rejection()).isNull();
        assertThat(result.product().offer().price()).isEqualByComparingTo("21900");
    }

    @ParameterizedTest(name = "{0}") @ValueSource(strings = {
            "\"offers\":{\"@type\":\"Offer\",\"price\":21900,\"priceCurrency\":\"KRW\",\"availability\":\"https://schema.org/OnlineOnly\"}",
            "\"offers\":{\"@type\":\"Offer\",\"price\":21900,\"priceCurrency\":\"KRW\",\"availability\":\"https://schema.org/InStock\",\"itemCondition\":\"https://schema.org/NewCondition\"}",
            "\"offers\":{\"@type\":\"Offer\",\"price\":21900,\"priceCurrency\":\"KRW\",\"priceValidUntil\":\"2999-12-31\"}",
            "\"offers\":{\"@type\":\"Offer\",\"price\":21900,\"priceCurrency\":\"KRW\",\"url\":\"https://qcystore.co.kr/product/detail.html?product_no=1033\"}",
            "\"offers\":[{\"@type\":\"Offer\",\"price\":21900,\"priceCurrency\":\"KRW\"},{\"@type\":\"Offer\",\"price\":\"21900\",\"priceCurrency\":\"KRW\"}]",
            "\"offers\":{\"@type\":[\"Offer\",\"Thing\"],\"price\":21900,\"priceCurrency\":\"KRW\"}"})
    void acceptsUnconditionalNewInStockOffersForThisPage(String offer) {
        assertThat(inspect(product(offer)).rejection()).isNull();
    }

    @Test void reportsRejectionWithoutChangingAcceptanceOrRetainingPageContent() {
        var html = "<script type='application/ld+json'>" + product(OFFER) + "</script>" + PURCHASE;
        var valid = new WebEvidenceProvider.Page("Buds", "Buds", html, URL);
        assertThat(OfficialProductParser.inspect(URL, valid, Instant.now()).rejection()).isNull();
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", null, URL), Instant.now()).rejection())
                .isEqualTo(OfficialProductParser.Rejection.HTML_MISSING);
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", html, null), Instant.now()).rejection())
                .isEqualTo(OfficialProductParser.Rejection.RESOLVED_URL_MISSING);
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", "<p>21900원</p>", URL), Instant.now()).rejection())
                .isEqualTo(OfficialProductParser.Rejection.PRODUCT_MISSING);
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", html.replace("KRW", "USD"), URL), Instant.now()).rejection())
                .isEqualTo(OfficialProductParser.Rejection.CURRENCY_UNSUPPORTED);
    }
    // 구매 영역 금액(21,900원)과 같은 가격을 사용해 각 변형이 겨냥한 검증으로만 거절되는지 사유까지 확인한다.
    @ParameterizedTest(name = "{1}: {0}") @CsvSource(delimiter = '|', textBlock = """
            {"@type":"AggregateOffer","lowPrice":21900,"highPrice":21900,"priceCurrency":"KRW"}                       | OFFER_TYPE_UNSUPPORTED
            {"price":21900,"priceCurrency":"KRW"}                                                                       | OFFER_TYPE_UNSUPPORTED
            {"@type":"Offer","price":21900,"priceCurrency":"USD"}                                                       | CURRENCY_UNSUPPORTED
            {"@type":"Offer","price":21900}                                                                             | CURRENCY_UNSUPPORTED
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","eligibleCustomerType":"Member"}                       | CONDITIONAL_PRICE
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","priceSpecification":{"name":"카드 혜택가"}}            | CONDITIONAL_PRICE
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","eligibleQuantity":{"value":2}}                        | CONDITIONAL_PRICE
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","validForMemberTier":"gold"}                           | CONDITIONAL_PRICE
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","businessFunction":"http://purl.org/goodrelations/v1#LeaseOut"} | CONDITIONAL_PRICE
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","availability":"https://schema.org/OutOfStock"}        | UNAVAILABLE
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","availability":"https://schema.org/PreOrder"}          | UNAVAILABLE
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","availability":"InStock"}                              | UNAVAILABLE
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","itemCondition":"https://schema.org/UsedCondition"}   | NOT_NEW
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","itemCondition":"https://schema.org/RefurbishedCondition"} | NOT_NEW
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","url":"https://unverified.example/buds"}              | OFFER_URL_MISMATCH
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","url":"https://qcystore.co.kr/product/detail.html?product_no=999"} | OFFER_URL_MISMATCH
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","priceValidUntil":"2020-01-01"}                       | PRICE_EXPIRED
            {"@type":"Offer","price":21900,"priceCurrency":"KRW","priceValidUntil":"2999/12/31"}                       | PRICE_INVALID
            {"@type":"Offer","price":-21900,"priceCurrency":"KRW"}                                                      | PRICE_INVALID
            {"@type":"Offer","price":0,"priceCurrency":"KRW"}                                                           | PRICE_INVALID
            {"@type":"Offer","price":"","priceCurrency":"KRW"}                                                          | PRICE_INVALID
            {"@type":"Offer","price":"21,900","priceCurrency":"KRW"}                                                    | PRICE_INVALID
            {"@type":"Offer","price":"21900.50","priceCurrency":"KRW"}                                                  | PRICE_INVALID
            {"@type":"Offer","price":100000001,"priceCurrency":"KRW"}                                                   | PRICE_INVALID
            [{"@type":"Offer","price":21900,"priceCurrency":"KRW"},{"@type":"Offer","price":12900,"priceCurrency":"KRW"}] | PRICE_AMBIGUOUS
            []                                                                                                          | OFFER_MISSING
            null                                                                                                        | OFFER_MISSING
            """)
    void rejectsNonComparablePrices(String offer, OfficialProductParser.Rejection reason) {
        assertThat(inspect(product("\"offers\":" + offer)).rejection()).isEqualTo(reason);
    }

    @Test void productWithoutOffersHasNoPrice() {
        assertThat(inspect("{\"@type\":\"Product\",\"name\":\"Buds\",\"sku\":\"buds-1\"}").rejection()).isEqualTo(OFFER_MISSING);
    }

    @Test void catalogPriceValidUntilMustCoverTheWholeSeventyTwoHourLifetime() {
        // 확인 시각 + 72시간의 UTC 날짜까지 유효해야 한다(2026-11-01T00:00Z + 72h = 2026-11-04).
        for (var at : List.of(Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-11-01T23:59:59Z"))) {
            assertThat(inspectCatalog("2026-11-04", at).rejection()).as(at + " 같은 날").isNull();
            assertThat(inspectCatalog("2026-11-03", at).rejection()).as(at + " 하루 전").isEqualTo(PRICE_EXPIRED);
        }
        assertThat(inspectCatalog("2026-11-05", Instant.parse("2026-11-02T00:00:00Z")).rejection()).isNull();
        assertThat(inspectCatalog("2026-11-04", Instant.parse("2026-11-02T00:00:00Z")).rejection()).isEqualTo(PRICE_EXPIRED);
    }
    private OfficialProductParser.Result inspectCatalog(String validUntil, Instant at) {
        var offer = "\"offers\":{\"@type\":\"Offer\",\"price\":21900,\"priceCurrency\":\"KRW\",\"priceValidUntil\":\"" + validUntil + "\"}";
        var html = "<script type='application/ld+json'>" + product(offer) + "</script>" + PURCHASE;
        return OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", html, URL), at, true);
    }

    @Test void pageAndProductPreconditionsReportTheirOwnReasons() {
        var html = "<script type='application/ld+json'>" + product(OFFER) + "</script>" + PURCHASE;
        assertThat(OfficialProductParser.inspect("https://evil.example/product/1033", new WebEvidenceProvider.Page("", "", html, URL), Instant.now()).rejection())
                .isEqualTo(UNREGISTERED_STORE);
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", html, " "), Instant.now()).rejection()).isEqualTo(RESOLVED_URL_MISSING);
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", html, URL.replace("1033", "999")), Instant.now()).rejection())
                .isEqualTo(RESOLVED_URL_MISMATCH);
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", html, "https://evil.example/product/1033"), Instant.now()).rejection())
                .isEqualTo(RESOLVED_URL_MISMATCH);
        var padded = html + "<!--" + "x".repeat(2_000_000 - html.length() - 7) + "-->";
        assertThat(padded).hasSize(2_000_000);
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", padded, URL), Instant.now()).rejection()).isNull();
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", padded + " ", URL), Instant.now()).rejection()).isEqualTo(HTML_TOO_LARGE);
        assertThat(inspect(product(OFFER).replace("\"name\":\"Buds\"", "\"name\":\" \"")).rejection()).isEqualTo(PRODUCT_NAME_INVALID);
        assertThat(inspect(product(OFFER).replace("\"name\":\"Buds\",", "")).rejection()).isEqualTo(PRODUCT_NAME_INVALID);
        var longest = "B".repeat(200);
        assertThat(inspect(product(OFFER).replace("\"Buds\"", "\"" + longest + "\""), PURCHASE.replace(">Buds<", ">" + longest + "<")).rejection()).isNull();
        assertThat(inspect(product(OFFER).replace("\"Buds\"", "\"" + longest + "B\""), PURCHASE.replace(">Buds<", ">" + longest + "B<")).rejection())
                .isEqualTo(PRODUCT_NAME_INVALID);
        assertThat(inspect(product(OFFER).replace("buds-1", "s".repeat(301))).rejection()).isEqualTo(IDENTITY_INVALID);
    }

    @Test void jsonLdDiscoveryFollowsGraphMainEntityAndTypeArraysWithinLimits() {
        var item = product(OFFER);
        for (var data : List.of("{\"@context\":\"https://schema.org\",\"@graph\":[{\"@type\":\"WebPage\"}," + item + "]}",
                "{\"@type\":\"WebPage\",\"mainEntity\":" + item + "}", item.replace("\"@type\":\"Product\"", "\"@type\":[\"Thing\",\"Product\"]"),
                "[" + item + "]"))
            assertThat(inspect(data).rejection()).as(data).isNull();
        var html = "<script type='application/ld+json'>{broken</script><script type='application/ld+json'>" + item + "</script>" + PURCHASE;
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", html, URL), Instant.now()).rejection()).isNull();
        var oversized = item.replace("\"name\":\"Buds\"", "\"name\":\"Buds\",\"description\":\"" + "x".repeat(200_000) + "\"");
        assertThat(inspect(oversized).rejection()).isEqualTo(PRODUCT_MISSING);
        assertThat(inspect(nest(item, 8)).rejection()).isNull();
        assertThat(inspect(nest(item, 9)).rejection()).isEqualTo(PRODUCT_MISSING);
    }
    private static String nest(String item, int depth) {
        var data = item;
        for (int i = 0; i < depth; i++) data = "{\"@graph\":" + data + "}";
        return data;
    }

    @Test void productLinkedToThisPageIsChosenAmongRelatedProducts() {
        var current = product(OFFER).replace("\"name\":\"Buds\"", "\"name\":\"Buds\",\"url\":\"" + URL + "\"");
        var related = product(OFFER.replace("21900", "9900")).replace("\"Buds\"", "\"Case\"").replace("buds-1", "case-1")
                .replace("\"name\":\"Case\"", "\"name\":\"Case\",\"url\":\"https://qcystore.co.kr/product/detail.html?product_no=2000\"");
        var chosen = inspect("[" + related + "," + current + "]");
        assertThat(chosen.rejection()).isNull();
        assertThat(chosen.product().name()).isEqualTo("Buds");
        assertThat(chosen.product().offer().price()).isEqualByComparingTo("21900");
        var byId = current.replace("\"url\":", "\"@id\":");
        assertThat(inspect("[" + related + "," + byId + "]").product().name()).isEqualTo("Buds");
        assertThat(inspect("[" + current + "," + current.replace("buds-1", "buds-2") + "]").rejection()).isEqualTo(PRODUCT_AMBIGUOUS);
        assertThat(inspect("[" + product(OFFER) + "," + related + "]").rejection()).isEqualTo(PRODUCT_AMBIGUOUS);
    }

    @Test void appleOfferSkuMustBeSingleAndMatchTheProduct() {
        var url = "https://www.apple.com/kr/shop/buy-airpods/airpods-pro-3";
        var data = "<title>AirPods Pro 3</title><script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"AirPods Pro 3\",\"url\":\"" + url + "\",\"offers\":{\"@type\":\"Offer\",\"sku\":\"MFHP4KH/A\",\"price\":369000,\"priceCurrency\":\"KRW\"}}</script>";
        var purchase = "<div class='product-selection-area'><a data-slot-name='productSelection' href='" + url + "?product=mfhp4kh/a&amp;step=select'><span class='current_price'>₩369,000</span></a></div>";
        assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", data.replace("\"name\":\"AirPods Pro 3\",", "\"name\":\"AirPods Pro 3\",\"sku\":\"mfhp4kh/a\",") + purchase, url), Instant.now())
                .rejection()).as("대소문자만 다른 상품 SKU").isNull();
        for (var invalid : List.of(data.replace("\"sku\":\"MFHP4KH/A\",", ""), data.replace("\"sku\":\"MFHP4KH/A\",", "\"sku\":\" \","),
                data.replace("\"name\":\"AirPods Pro 3\",", "\"name\":\"AirPods Pro 3\",\"sku\":\"OTHER/A\","),
                data.replace("\"offers\":{\"@type\":\"Offer\",\"sku\":\"MFHP4KH/A\",\"price\":369000,\"priceCurrency\":\"KRW\"}",
                        "\"offers\":[{\"@type\":\"Offer\",\"sku\":\"MFHP4KH/A\",\"price\":369000,\"priceCurrency\":\"KRW\"},{\"@type\":\"Offer\",\"sku\":\"MFHQ4KH/A\",\"price\":369000,\"priceCurrency\":\"KRW\"}]")))
            assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", invalid + purchase, url), Instant.now()).rejection())
                    .isEqualTo(IDENTITY_INVALID);
    }

    @Test void rejectsAmbiguousProductsRedirectsAndUnverifiedStores() {
        assertThat(inspect("[" + product(OFFER) + "," + product(OFFER).replace("Buds", "Case") + "]").rejection()).isEqualTo(PRODUCT_AMBIGUOUS);
        assertThat(parse(product(OFFER), "https://evil.example/product/1033")).isNull();
        assertThat(parse(product(OFFER), null)).isNull();
        assertThat(parse(product(OFFER), URL.replace("1033", "999"))).isNull();
        for (var url : List.of("https://qcystore.co.kr.evil.example/product/detail.html?product_no=1033", "https://qcystore.co.kr@evil.example/product/1033", "https://smartstore.naver.com/other/products/123", "http://qcystore.co.kr/product/detail.html?product_no=1033", "https://qcystore.co.kr/product/%2e%2e/detail.html?product_no=1033"))
            assertThat(OfficialStorePolicy.store(url)).isEmpty();
        assertThat(OfficialStorePolicy.store("https://smartstore.naver.com/ylintl/products/123")).isPresent();
    }
    @Test void acceptsSamePriceColorVariantsButNotCapacityOrDifferentPrices() {
        var variants = "{\"@type\":\"ProductGroup\",\"name\":\"Buds\",\"productGroupID\":\"model-a\",\"variesBy\":[\"color\"],\"hasVariant\":[" + product(OFFER) + "," + product(OFFER) + "]}";
        assertThat(parse(variants).offer().price()).isEqualByComparingTo("21900");
        assertThat(inspect(variants.replace("color", "size")).rejection()).isEqualTo(VARIANT_UNSUPPORTED);
        assertThat(inspect(variants.replaceFirst("21900", "12900")).rejection()).isEqualTo(PRICE_AMBIGUOUS);
        for (var dimension : List.of("\"color\"", "\"https://schema.org/color\"", "[\"http://schema.org/color\"]"))
            assertThat(inspect(variants.replace("[\"color\"]", dimension)).rejection()).as(dimension).isNull();
        assertThat(inspect(variants.replace("\"variesBy\":[\"color\"],", "")).rejection()).isEqualTo(VARIANT_UNSUPPORTED);
        assertThat(inspect(variants.replace("[\"color\"]", "[]")).rejection()).isEqualTo(VARIANT_UNSUPPORTED);
        assertThat(inspect(variants.replace("[\"color\"]", "[\"color\",\"size\"]")).rejection()).isEqualTo(VARIANT_UNSUPPORTED);
        assertThat(inspect(variants.substring(0, variants.indexOf("\"hasVariant\"")) + "\"hasVariant\":[]}").rejection()).isEqualTo(OFFER_MISSING);
        assertThat(OfficialProductParser.samePage(URL, "https://qcystore.co.kr/product/이어폰/1033/category/1/")).isTrue();
    }
    @Test void ht20OnlyAcceptsKnownColorOptionsWithMatchingPrices() {
        var name = "QCY HT20 멜로버즈 블루투스 무선 이어폰 노이즈캔슬링 AI마이크 C타입 커널형 게이밍";
        var variant = "{\"@type\":\"Product\",\"name\":\"" + name + " %s\",\"additionalProperty\":[{\"@type\":\"PropertyValue\",\"name\":\"옵션\",\"value\":\"%s\"}]," + OFFER.replace("\"KRW\"}", "\"KRW\",\"availability\":\"https://schema.org/InStock\"}") + "}";
        var group = "{\"@type\":\"ProductGroup\",\"name\":\"" + name + "\",\"productGroupID\":\"cafe24_ylintlshop_1_1028\",\"variesBy\":[\"옵션\"],\"hasVariant\":["
                + String.join(",", variant.formatted("블랙", "블랙"), variant.formatted("화이트", "화이트"), variant.formatted("퍼플", "퍼플")) + "]}";
        var url = "https://qcystore.co.kr/product/detail.html?product_no=1028";
        var html = "<script type='application/ld+json'>" + group + "</script>" + PURCHASE.replace("Buds", name);
        assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", html, url), Instant.now(), true).product()).isNotNull();
        for (var invalid : List.of(html.replace("퍼플", "대용량"), html.replaceFirst("21900", "19900"),
                html.replace("cafe24_ylintlshop_1_1028", "cafe24_ylintlshop_1_999"), html.replace("옵션", "용량"),
                html.replaceFirst("InStock", "OutOfStock"), html.replace("퍼플", "블랙")))
            assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", invalid, url), Instant.now(), true).product()).isNull();
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", html, URL), Instant.now(), true).product()).isNull();
    }
    @Test void rankingUsesPriceAndSeparatesMissingRequirementsAndBudget() {
        var cheap = parse(product(OFFER)).offer();
        assertThat(DiscoveryRanking.group(cheap, List.of(), null)).isEqualTo(DiscoveryRanking.Group.RECOMMENDED);
        assertThat(DiscoveryRanking.group(cheap, List.of(), new java.math.BigDecimal("20000"))).isEqualTo(DiscoveryRanking.Group.BELOW);
        assertThat(DiscoveryRanking.group(cheap, List.of(new RequirementCheck("anc", "ANC 지원", "지원 필수", RequirementStatus.UNKNOWN, List.of(), UnknownReason.MISSING)), null))
                .isEqualTo(DiscoveryRanking.Group.UNKNOWN);
        assertThat(DiscoveryRanking.group(null, List.of(), null)).isEqualTo(DiscoveryRanking.Group.LEGACY);
    }
}
