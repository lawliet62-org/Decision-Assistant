package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class DiscoveryEvidenceTest {
    private static final String BOUNDARY = "\n\n<!-- evidence boundary -->\n\n";

    @Test void pagesUpToTheBudgetAreKeptVerbatim() {
        var exact = "x".repeat(5994) + "ANC 지원";
        assertThat(exact).hasSize(6000);
        assertThat(DiscoveryEvidence.excerpt(exact, List.of())).isSameAs(exact);
        assertThat(DiscoveryEvidence.excerpt("", List.of())).isEmpty();
        var over = "z\n".repeat(2997) + "ANC 지원";
        assertThat(over).hasSize(6000);
        assertThat(DiscoveryEvidence.excerpt(over, List.of())).isSameAs(over);
        var longer = "z" + over;
        assertThat(DiscoveryEvidence.excerpt(longer, List.of())).hasSizeLessThan(1000).endsWith("ANC 지원").startsWith("z\nz");
    }

    @Test void longPageWithoutAnyTermFallsBackToTheFirstBudget() {
        var markdown = "a".repeat(3000) + "\n" + "b".repeat(4000);
        assertThat(DiscoveryEvidence.excerpt(markdown, List.of("무게"))).isEqualTo(markdown.substring(0, 6000));
    }

    @Test void longPageKeepsMatchingPassagesInPageOrderWithinBudget() {
        var filler = "filler line\n".repeat(600);
        var markdown = "# Shop\n" + filler + "## Buds A\n무게 5 g\n" + filler + "## Buds B\n배터리 8시간\n" + filler;
        var excerpt = DiscoveryEvidence.excerpt(markdown, List.of("무게", "배터리"));
        assertThat(excerpt.length()).isLessThanOrEqualTo(6000);
        assertThat(excerpt).contains("## Buds A", "무게 5 g", "## Buds B", "배터리 8시간", BOUNDARY);
        assertThat(excerpt.indexOf("무게 5 g")).isLessThan(excerpt.indexOf("배터리 8시간"));
        assertThat(excerpt).doesNotStartWith("# Shop");
    }

    @Test void productHeadingBindingRejectsSharedHeadingsHeadinglessTextAndOtherSegments() {
        var others = List.of("Buds A", "Buds B");
        assertThat(DiscoveryEvidence.belongsToProduct("", "Buds A", "Buds A 무게 5 g", others)).isTrue();
        assertThat(DiscoveryEvidence.belongsToProduct("## Buds A vs Buds B\n무게 5 g", "Buds A", "무게 5 g", others)).isFalse();
        assertThat(DiscoveryEvidence.belongsToProduct("## Buds A vs Buds B\n무게 5 g", "Buds A", "무게 5 g", List.of("Buds A"))).isTrue();
        assertThat(DiscoveryEvidence.belongsToProduct("Buds A 소개\n무게 5 g", "Buds A", "무게 5 g", others)).isFalse();
        assertThat(DiscoveryEvidence.belongsToProduct("## Buds A\n소개" + BOUNDARY + "무게 5 g", "Buds A", "무게 5 g", others)).isFalse();
        assertThat(DiscoveryEvidence.belongsToProduct("## Buds B\n소개" + BOUNDARY + "## Buds A\n무게 5 g", "Buds A", "무게 5 g", others)).isTrue();
        assertThat(DiscoveryEvidence.belongsToProduct("intro\n## Buds A\n무게 5 g\n## Buds B\n무게 6 g", "Buds A", "무게 6 g", others)).isFalse();
    }
}
