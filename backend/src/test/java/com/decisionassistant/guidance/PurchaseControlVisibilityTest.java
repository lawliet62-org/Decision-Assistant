package com.decisionassistant.guidance;

import com.decisionassistant.guidance.PurchaseControlVisibility.Hidden;
import com.decisionassistant.guidance.PurchaseControlVisibility.Scope;
import com.decisionassistant.guidance.PurchaseControlVisibility.Signal;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;

class PurchaseControlVisibilityTest {
    /** {@code outer > region > inner > button} 구조에서 각 위치의 속성만 바꿔 판정한다. */
    private static Optional<Hidden> check(String outer, String region, String inner, String button) {
        var doc = Jsoup.parse("<section id='outer' " + outer + "><div id='region' " + region + "><div id='inner' " + inner
                + "><button id='buy' " + button + ">구매</button><span hidden style='display:none'>형제</span></div></div></section>");
        return PurchaseControlVisibility.hidden(doc.getElementById("buy"), doc.getElementById("region"));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "display none              | style='display:none'",
            "display none 공백·대소문자 | style=' Display :  NONE '",
            "display none important    | style='display: none !important'",
            "display none 띄운 important | style='display:none ! important'",
            "여러 선언 중 마지막        | style='display:block; color:red; display:none'",
            "important가 뒤 선언보다 우선 | style='display:none !important; display:block'"})
    void displayNoneIsReadPerDeclaration(String name, String button) {
        assertThat(check("", "", "", button)).contains(new Hidden(Signal.DISPLAY_NONE, 0, Scope.SELF));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "display block             | style='display: block'",
            "빈 style                  | style=''",
            "선언 없는 style            | style=';;  ;'",
            "backface-visibility       | style='backface-visibility: hidden'",
            "사용자 정의 display        | style='--cta-display: none'",
            "사용자 정의 visibility     | style='--visibility: hidden'",
            "값에만 none               | style='content: \"display:none\"'",
            "뒤 선언이 display block    | style='display:none; display:block'",
            "aria-hidden              | aria-hidden='true'",
            "aria-disabled false      | aria-disabled='false'",
            "class 이름               | class='hidden disabled soldout'"})
    void ignoresNonMatchingDeclarationsAndOutOfScopeSignals(String name, String attributes) {
        assertThat(check(attributes, attributes, attributes, attributes)).isEmpty();
    }

    @Test void reportsFirstSignalFromNearestElementWithScope() {
        assertThat(check("", "", "", "hidden")).contains(new Hidden(Signal.HIDDEN_ATTRIBUTE, 0, Scope.SELF));
        assertThat(check("", "", "disabled", "")).contains(new Hidden(Signal.DISABLED, 1, Scope.INSIDE_REGION));
        assertThat(check("", "aria-disabled='true'", "", "")).contains(new Hidden(Signal.ARIA_DISABLED, 2, Scope.REGION_ROOT));
        assertThat(check("style='visibility:collapse'", "", "", "")).contains(new Hidden(Signal.VISIBILITY_HIDDEN, 3, Scope.ABOVE_REGION));
        // 같은 요소에서는 표의 순서대로, 다른 요소 사이에서는 가까운 요소가 먼저다.
        assertThat(check("", "", "hidden disabled style='display:none'", "")).contains(new Hidden(Signal.HIDDEN_ATTRIBUTE, 1, Scope.INSIDE_REGION));
        assertThat(check("hidden", "", "style='visibility:hidden'", "")).contains(new Hidden(Signal.VISIBILITY_HIDDEN, 1, Scope.INSIDE_REGION));
    }

    @Test void nearestVisibilityDeclarationDecidesButDisplayNoneAnywhereHides() {
        assertThat(check("style='visibility:hidden'", "", "style='visibility: visible'", "")).isEmpty();
        assertThat(check("", "style='visibility:hidden'", "", "style='visibility:visible'")).isEmpty();
        assertThat(check("style='visibility:hidden'", "", "style='visibility: inherit'", "")).contains(new Hidden(Signal.VISIBILITY_HIDDEN, 3, Scope.ABOVE_REGION));
        assertThat(check("style='visibility:visible'", "style='visibility:hidden'", "", "")).contains(new Hidden(Signal.VISIBILITY_HIDDEN, 2, Scope.REGION_ROOT));
        assertThat(check("style='display:none'", "", "style='visibility:visible'", "")).contains(new Hidden(Signal.DISPLAY_NONE, 3, Scope.ABOVE_REGION));
        assertThat(check("hidden", "", "style='visibility:visible'", "")).contains(new Hidden(Signal.HIDDEN_ATTRIBUTE, 3, Scope.ABOVE_REGION));
    }

    @Test void logFieldsContainOnlyFixedValues() {
        assertThat(new Hidden(Signal.DISPLAY_NONE, 2, Scope.INSIDE_REGION).logFields()).isEqualTo("signal=DISPLAY_NONE depth=2 scope=INSIDE_REGION");
    }
}
