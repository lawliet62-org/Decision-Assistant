package com.decisionassistant.guidance;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** BR-DISC-02, BR-CMP-01: 같은 상품 구매 영역의 무조건 판매가 하나만 확인하고 다른 가격으로 대체하지 않는다. */
class VisiblePriceTest {
    private static final String URL = "https://www.lge.co.kr/product/notebook/model8";
    private static final BigDecimal PRICE = new BigDecimal("1290000");

    private static VisiblePrice.Result inspect(String rows, BigDecimal price) {
        var html = "<article itemscope itemtype='https://schema.org/Product'><h1 itemprop='name'>Laptop A</h1><table>"
                + rows + "</table></article>";
        return VisiblePrice.inspect(Jsoup.parse(html, URL), URL, "Laptop A", "model8", price);
    }

    private static VisiblePrice.Result inspect(String rows) { return inspect(rows, PRICE); }

    @ParameterizedTest
    @ValueSource(strings = {
            "<tr><th>판매가</th><td>1,290,000원</td></tr>",
            "<tr><th>판매가</th><td>1290000원</td></tr>",
            "<tr><th>판매가</th><td>1,290,000 원</td></tr>",
            "<tr><th>Sale price</th><td>1,290,000 KRW</td></tr>",
            "<tr><th>price</th><td>1,290,000 krw</td></tr>",
            "<tr><th>구매가</th><td>1,290,000₩</td></tr>"})
    void confirmsASingleUnconditionalSalePrice(String row) {
        var result = inspect(row);
        assertThat(result.rejection()).isNull();
        assertThat(result.quote()).isEqualTo(Jsoup.parse("<table>" + row + "</table>").selectFirst("tr").text());
    }

    @Test void comparesAmountsByValueNotScale() {
        assertThat(inspect("<tr><th>판매가</th><td>1,290,000원</td></tr>", new BigDecimal("1290000.00")).rejection()).isNull();
        assertThat(inspect("<tr><th>판매가</th><td>1,290,000원</td></tr>", new BigDecimal("1290000.01")).rejection())
                .isEqualTo(OfficialProductParser.Rejection.PRICE_CONTEXT_MISSING);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // 금액이 더 긴 숫자의 일부이거나 단위가 앞에만 있다.
            "<tr><th>판매가</th><td>11,290,000원</td></tr>",
            "<tr><th>판매가</th><td>1,290,0000원</td></tr>",
            "<tr><th>판매가</th><td>₩1,290,000</td></tr>",
            "<tr><th>판매가</th><td>1,290,000</td></tr>",
            // 정상가와 할인가가 같은 행에 함께 있으면 어느 쪽인지 확정하지 않는다.
            "<tr><th>판매가</th><td>1,550,000원 1,290,000원</td></tr>",
            // 할인 전·정가·소비자가·권장가 문맥
            "<tr><th>할인 전 판매가</th><td>1,290,000원</td></tr>",
            "<tr><th>정가 판매가</th><td>1,290,000원</td></tr>",
            "<tr><th>소비자가 price</th><td>1,290,000원</td></tr>",
            "<tr><th>권장가 price</th><td>1,290,000원</td></tr>",
            // 판매가 문맥이 없다.
            "<tr><th>배송비</th><td>1,290,000원</td></tr>",
            // 다른 금액만 있다.
            "<tr><th>판매가</th><td>1,190,000원</td></tr>"})
    void missingOrAmbiguousContextIsNotConfirmed(String row) {
        var result = inspect(row);
        assertThat(result.quote()).isNull();
        assertThat(result.rejection()).isEqualTo(OfficialProductParser.Rejection.PRICE_CONTEXT_MISSING);
    }

    @ParameterizedTest
    @ValueSource(strings = {"회원가", "멤버십 판매가", "쿠폰 적용 판매가", "카드 할인 판매가", "구독 판매가", "Member price", "Coupon price"})
    void conditionalPriceRowRejectsEvenWhenAnUnconditionalRowAlsoMatches(String label) {
        var confirmedFirst = inspect("<tr><th>판매가</th><td>1,290,000원</td></tr><tr><th>" + label + "</th><td>1,290,000원</td></tr>");
        assertThat(confirmedFirst.quote()).isNull();
        assertThat(confirmedFirst.rejection()).isEqualTo(OfficialProductParser.Rejection.CONDITIONAL_PRICE);
        var conditionalFirst = inspect("<tr><th>" + label + "</th><td>1,290,000원</td></tr><tr><th>판매가</th><td>1,290,000원</td></tr>");
        assertThat(conditionalFirst.rejection()).isEqualTo(OfficialProductParser.Rejection.CONDITIONAL_PRICE);
    }

    @Test void conditionalRowWithAnotherAmountDoesNotBlockTheSalePrice() {
        var result = inspect("<tr><th>회원가</th><td>1,190,000원</td></tr><tr><th>판매가</th><td>1,290,000원</td></tr>");
        assertThat(result.rejection()).isNull();
        assertThat(result.quote()).isEqualTo("판매가 1,290,000원");
    }

    @Test void ignoresReviewAreasAndOverlongRows() {
        var review = "<tr class='review'><th>판매가</th><td>1,290,000원</td></tr>";
        assertThat(inspect(review).rejection()).isEqualTo(OfficialProductParser.Rejection.PRICE_CONTEXT_MISSING);
        var longRow = "<tr><th>판매가</th><td>1,290,000원 " + "x".repeat(600) + "</td></tr>";
        assertThat(inspect(longRow).rejection()).isEqualTo(OfficialProductParser.Rejection.PRICE_CONTEXT_MISSING);
    }

    @Test void pricesOutsideTheIdentifiedProductAreIgnored() {
        var html = "<article itemscope itemtype='https://schema.org/Product'><h1 itemprop='name'>Laptop B</h1><table>"
                + "<tr><th>판매가</th><td>1,290,000원</td></tr></table></article>";
        assertThat(VisiblePrice.inspect(Jsoup.parse(html, URL), URL, "Laptop A", "model8", PRICE).rejection())
                .isEqualTo(OfficialProductParser.Rejection.PRICE_CONTEXT_MISSING);
        var twoRoots = "<article itemscope itemtype='https://schema.org/Product'><h1 itemprop='name'>Laptop A</h1><table>"
                + "<tr><th>판매가</th><td>1,290,000원</td></tr></table></article>"
                + "<article itemscope itemtype='https://schema.org/Product'><h1 itemprop='name'>Laptop A</h1></article>";
        assertThat(VisiblePrice.inspect(Jsoup.parse(twoRoots, URL), URL, "Laptop A", "model8", PRICE).rejection())
                .as("같은 이름의 상품 영역이 둘이면 어느 쪽인지 확정하지 않는다")
                .isEqualTo(OfficialProductParser.Rejection.PRICE_CONTEXT_MISSING);
        var otherSku = "<article itemscope itemtype='https://schema.org/Product'><h1 itemprop='name'>Laptop A</h1>"
                + "<span itemprop='sku'>model32</span><table><tr><th>판매가</th><td>1,290,000원</td></tr></table></article>";
        assertThat(VisiblePrice.inspect(Jsoup.parse(otherSku, URL), URL, "Laptop A", "model8", PRICE).rejection())
                .isEqualTo(OfficialProductParser.Rejection.PRICE_CONTEXT_MISSING);
    }
}
