package com.decisionassistant.template;

import com.decisionassistant.common.InvalidDecisionException;
import com.decisionassistant.decision.DecisionTypes.TemplateKey;
import com.decisionassistant.guidance.CatalogProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IntakeTemplatesTest {

    private final IntakeTemplates templates = new IntakeTemplates();

    @Test
    void listsTheFiveProductCategoriesAsIntakeV2WithoutCatalog() {
        var disabled = new IntakeTemplates(new CatalogProperties(false, false, null, 0));

        for (var list : List.of(templates.list(), disabled.list())) {
            assertThat(list).extracting(IntakeTemplates.IntakeTemplate::key).containsExactly(
                    TemplateKey.LAPTOP, TemplateKey.PHONE, TemplateKey.TABLET, TemplateKey.MONITOR, TemplateKey.EARBUDS);
            assertThat(list).allSatisfy(template -> {
                assertThat(template.version()).isEqualTo("intake-v2");
                assertThat(template.minimumRequirements()).isEqualTo(MinimumRequirements.forCategory(template.key()));
                assertThat(template.uses()).isNotEmpty();
                assertThat(template.budgets()).isNotEmpty().isSorted();
            });
        }
    }

    @Test
    void listsOnlyTheEarbudsCatalogTemplateWhenCatalogIsEnabled() {
        var catalog = new IntakeTemplates(new CatalogProperties(true, false, null, 0));

        var list = catalog.list();

        assertThat(list).hasSize(1);
        assertThat(list.getFirst().key()).isEqualTo(TemplateKey.EARBUDS);
        assertThat(list.getFirst().version()).isEqualTo(CatalogProperties.TEMPLATE);
        assertThat(list.getFirst().budgets()).containsExactly(30000, 50000, 100000, 200000);
    }

    @Test
    void rejectsTheCustomCategory() {
        assertThatThrownBy(() -> templates.required(TemplateKey.CUSTOM))
                .isInstanceOf(InvalidDecisionException.class)
                .satisfies(error -> assertThat(((InvalidDecisionException) error).violations())
                        .containsExactly("지원하는 제품군을 선택하세요."));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = TemplateKey.class, names = "CUSTOM", mode = EnumSource.Mode.EXCLUDE)
    void returnsTheCurrentTemplateForItsOwnVersion(TemplateKey key) {
        assertThat(templates.required(key, "intake-v2")).isSameAs(templates.required(key));
    }

    @Test
    void catalogVersionOnlyChangesEarbudsBudgets() {
        var current = templates.required(TemplateKey.EARBUDS);

        var catalog = templates.required(TemplateKey.EARBUDS, CatalogProperties.TEMPLATE);

        assertThat(catalog.version()).isEqualTo(CatalogProperties.TEMPLATE);
        assertThat(catalog.budgets()).containsExactly(30000, 50000, 100000, 200000);
        assertThat(catalog.uses()).isEqualTo(current.uses());
        assertThat(catalog.compatibility()).isEqualTo(current.compatibility());
        assertThat(catalog.facts()).isEqualTo(current.facts());
        assertThat(catalog.minimumRequirements()).isEqualTo(current.minimumRequirements());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = TemplateKey.class, names = {"LAPTOP", "PHONE", "TABLET", "MONITOR"})
    void catalogVersionIsRejectedForOtherCategories(TemplateKey key) {
        assertThatThrownBy(() -> templates.required(key, CatalogProperties.TEMPLATE))
                .isInstanceOf(InvalidDecisionException.class)
                .satisfies(error -> assertThat(((InvalidDecisionException) error).violations())
                        .containsExactly("지원하는 템플릿 버전을 사용하세요."));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = TemplateKey.class, names = "CUSTOM", mode = EnumSource.Mode.EXCLUDE)
    void intakeV1KeepsTheOriginalContractWithoutMinimumRequirements(TemplateKey key) {
        var current = templates.required(key);

        var legacy = templates.required(key, "intake-v1");

        assertThat(legacy.version()).isEqualTo("intake-v1");
        assertThat(legacy.minimumRequirements()).isEmpty();
        assertThat(legacy.budgets()).isEqualTo(current.budgets());
        assertThat(legacy.uses()).isEqualTo(current.uses());
        assertThat(legacy.compatibility()).isEqualTo(current.compatibility());
        if (key == TemplateKey.PHONE || key == TemplateKey.TABLET) {
            assertThat(legacy.facts()).doesNotContain("주사율")
                    .containsExactlyElementsOf(current.facts().stream().filter(name -> !name.equals("주사율")).toList());
        } else {
            assertThat(legacy.facts()).isEqualTo(current.facts());
        }
    }

    @ParameterizedTest(name = "version={0}")
    @NullSource
    @ValueSource(strings = {"", "intake-v3", "INTAKE-V2", "catalog-v1"})
    void rejectsUnknownVersions(String version) {
        assertThatThrownBy(() -> templates.required(TemplateKey.PHONE, version))
                .isInstanceOf(InvalidDecisionException.class);
    }
}
