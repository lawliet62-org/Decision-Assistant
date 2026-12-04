package com.decisionassistant.guidance;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class MarshallPriceDiagnosticsTest {
    private static final String URL = "https://www.marshall.com/kr/ko/product/motif-ii-anc?pid=1006450";
    private static final String REGULAR = "<p aria-label='정상 가격: ₩ 269,000'>₩ 269,000</p>";
    private static final String PURCHASE = "<div><p>₩ 269,000</p><button>₩ 269,000 - 장바구니</button></div>";

    @Test void distinguishesMissingAmbiguousMismatchedAndDisabledAreasWithoutLoggingPageContent() {
        var logger = (Logger) org.slf4j.LoggerFactory.getLogger(VisiblePrice.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            var pages = List.of(
                    PURCHASE,
                    REGULAR + REGULAR + PURCHASE,
                    REGULAR,
                    REGULAR + PURCHASE + PURCHASE,
                    REGULAR + PURCHASE.replace("<p>₩ 269,000", "<p>₩ 250,000"),
                    REGULAR + PURCHASE.replace("269,000 -", "250,000 -"),
                    REGULAR + PURCHASE.replace("<button>", "<button disabled>"),
                    REGULAR + PURCHASE.replace("<button>", "<button aria-disabled='true'>"),
                    // 2026-11-29 렌더링 관측: 같은 구매 영역에 정상가(취소선)와 할인가가 함께 있다. 가격은 fixture 값이다.
                    REGULAR + "<div><p>₩ 289,000</p><p aria-label='할인된 가격: ₩ 269,000'>₩ 269,000</p><button>₩ 269,000 - 장바구니</button></div>");
            for (var html : pages) {
                var result = inspect(html + "<aside>PRIVATE_PAGE_SENTINEL</aside>");
                assertThat(result.rejection()).isEqualTo(OfficialProductParser.Rejection.PRICE_CONTEXT_MISSING);
            }
            assertThat(events.list.stream().map(ILoggingEvent::getFormattedMessage)).containsExactly(
                    message("REGULAR_PRICE_AREA", 0, 1), message("REGULAR_PRICE_AREA", 2, 1),
                    message("PURCHASE_AREA", 1, 0, 0, 0), message("PURCHASE_AREA", 1, 2, 2, 0),
                    message("PURCHASE_PRICE_MISMATCH", 1, 1), message("BUTTON_PRICE_OR_LABEL_MISMATCH", 1, 1),
                    message("BUTTON_DISABLED", 1, 1), message("BUTTON_DISABLED", 1, 1), message("PURCHASE_AREA", 1, 2, 1, 1));
            assertThat(events.list.stream().map(ILoggingEvent::getFormattedMessage))
                    .allSatisfy(text -> assertThat(text).doesNotContain("PRIVATE_PAGE_SENTINEL", "269,000", "250,000", "289,000", "<"));
            events.list.clear();
            assertThat(inspect(REGULAR + PURCHASE).rejection()).isNull();
            assertThat(events.list).isEmpty();
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }

    private static VisiblePrice.Result inspect(String html) {
        return VisiblePrice.inspect(Jsoup.parse("<h1>MOTIF II A.N.C.</h1>" + html, URL), URL,
                "MOTIF II A.N.C.", "1006450", new BigDecimal("269000"));
    }

    private static String message(String stage, int regular, int purchase) {
        return message(stage, regular, purchase, purchase, 0);
    }

    private static String message(String stage, int regular, int purchase, int containers, int discounted) {
        return "marshall_visible_price_check sku=1006450 stage=" + stage + " regularMatches=" + regular + " purchaseAreas=" + purchase
                + " purchaseContainers=" + containers + " pageDiscountLabels=" + discounted;
    }

    @Test void outOfStockOfferLogsOnlyRegisteredSkuAndSchemaAvailability() {
        var url = "https://www.marshall.com/kr/ko/product/minor-iv?pid=1006653";
        var html = "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"MINOR IV\",\"sku\":\"1006653\","
                + "\"offers\":{\"@type\":\"Offer\",\"priceCurrency\":\"KRW\",\"price\":150000,\"availability\":\"https://schema.org/OutOfStock\"}}</script>"
                + "<aside>PRIVATE_PAGE_SENTINEL</aside>";
        try (var logs = new LogCapture(OfficialProductParser.class)) {
            for (var page : List.of(html, html.replace("OutOfStock", "Custom<Value>"), html.replace("1006653\",", "9999999\",")))
                assertThat(OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", page, url), java.time.Instant.now(), true)
                        .rejection()).isEqualTo(OfficialProductParser.Rejection.UNAVAILABLE);
            assertThat(logs.messages()).containsExactly(
                    "marshall_offer_check sku=1006653 stage=UNAVAILABLE availability=OutOfStock",
                    "marshall_offer_check sku=1006653 stage=UNAVAILABLE availability=OTHER",
                    "marshall_offer_check sku=OTHER stage=UNAVAILABLE availability=OutOfStock");
        }
    }

    @Test void acceptedPurchaseAreaKeepsItsQuoteAndMismatchedLabelsAreCountedSeparately() {
        var logger = (Logger) org.slf4j.LoggerFactory.getLogger(VisiblePrice.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            var accepted = inspect(REGULAR + PURCHASE);
            assertThat(accepted.rejection()).isNull();
            assertThat(accepted.quote()).isEqualTo("구매 영역 판매가 ₩ 269,000");
            // 본문 금액이 같아도 접근성 라벨의 금액이 다르면 정상 가격 영역으로 세지 않는다.
            assertThat(inspect(REGULAR.replace("정상 가격: ₩ 269,000", "정상 가격: ₩ 289,000") + PURCHASE).rejection())
                    .isEqualTo(OfficialProductParser.Rejection.PRICE_CONTEXT_MISSING);
            // 장바구니가 아닌 알림받기 버튼은 구매 영역이 아니다(품절 화면).
            assertThat(inspect(REGULAR + PURCHASE.replace("₩ 269,000 - 장바구니", "알림받기")).rejection())
                    .isEqualTo(OfficialProductParser.Rejection.PRICE_CONTEXT_MISSING);
            assertThat(events.list.stream().map(ILoggingEvent::getFormattedMessage)).containsExactly(
                    message("REGULAR_PRICE_AREA", 0, 1), message("PURCHASE_AREA", 1, 0, 0, 0));
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }
}
