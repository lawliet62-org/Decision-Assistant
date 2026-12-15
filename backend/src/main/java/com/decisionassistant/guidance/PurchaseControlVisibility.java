package com.decisionassistant.guidance;

import org.jsoup.nodes.Element;
import java.util.Locale;
import java.util.Optional;

/**
 * 구매 버튼·링크에서 문서 root까지 올라가며 HTML 속성과 inline style만으로 판정할 수 있는 숨김·비활성 신호를 찾는다.
 * class 이름, {@code aria-hidden}, 외부 stylesheet·{@code <style>} 규칙은 HTML만으로 효과를 판정할 수 없어 보지 않는다.
 */
final class PurchaseControlVisibility {
    enum Signal { HIDDEN_ATTRIBUTE, DISABLED, ARIA_DISABLED, DISPLAY_NONE, VISIBILITY_HIDDEN }
    enum Scope { SELF, INSIDE_REGION, REGION_ROOT, ABOVE_REGION }

    /** 처음 찾은 신호와 위치. 로그에는 고정 값만 남긴다. */
    record Hidden(Signal signal, int depth, Scope scope) {
        String logFields() { return "signal=" + signal + " depth=" + depth + " scope=" + scope; }
    }

    private PurchaseControlVisibility() {}

    /** {@code regionRoot}는 구매 영역 root이며 {@code control}의 조상이어야 scope가 의미를 가진다. */
    static Optional<Hidden> hidden(Element control, Element regionRoot) {
        var visibilityDecided = false;
        var passedRegion = false;
        var depth = 0;
        for (var element = control; element != null; element = element.parent(), depth++) {
            var scope = depth == 0 ? Scope.SELF
                    : element == regionRoot ? Scope.REGION_ROOT
                    : passedRegion ? Scope.ABOVE_REGION : Scope.INSIDE_REGION;
            if (element == regionRoot) passedRegion = true;
            Signal signal = null;
            if (element.hasAttr("hidden")) signal = Signal.HIDDEN_ATTRIBUTE;
            else if (element.hasAttr("disabled")) signal = Signal.DISABLED;
            else if ("true".equals(element.attr("aria-disabled"))) signal = Signal.ARIA_DISABLED;
            else if ("none".equals(declaration(element, "display"))) signal = Signal.DISPLAY_NONE;
            else if (!visibilityDecided) {
                var visibility = declaration(element, "visibility");
                // inherit 계열은 상위 값을 따르므로 판정을 위로 넘긴다.
                if (visibility != null && !java.util.Set.of("inherit", "unset", "revert", "revert-layer").contains(visibility)) {
                    visibilityDecided = true;
                    if (visibility.equals("hidden") || visibility.equals("collapse")) signal = Signal.VISIBILITY_HIDDEN;
                }
            }
            if (signal != null) return Optional.of(new Hidden(signal, depth, scope));
        }
        return Optional.empty();
    }

    /**
     * inline style에서 이름이 정확히 {@code property}인 선언의 값을 돌려준다. 같은 이름이 여러 번 있으면
     * CSS처럼 {@code !important} 선언을 우선하고, 그다음 마지막 선언을 쓴다. 없으면 null.
     */
    static String declaration(Element element, String property) {
        String last = null;
        String important = null;
        for (var part : element.attr("style").split(";")) {
            var colon = part.indexOf(':');
            if (colon < 0 || !part.substring(0, colon).trim().toLowerCase(Locale.ROOT).equals(property)) continue;
            var value = part.substring(colon + 1).trim().toLowerCase(Locale.ROOT);
            var stripped = value.replaceFirst("!\\s*important$", "").trim();
            var isImportant = !stripped.equals(value);
            value = stripped;
            last = value;
            if (isImportant) important = value;
        }
        return important != null ? important : last;
    }
}
