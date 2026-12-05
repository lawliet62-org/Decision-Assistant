package com.decisionassistant.template;

import com.decisionassistant.decision.DecisionTypes.TemplateKey;
import com.decisionassistant.template.MinimumRequirements.MinimumRequirement;
import com.decisionassistant.template.MinimumRequirements.RequirementChoice;
import com.decisionassistant.template.MinimumRequirements.Rule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MinimumRequirementsTest {

    // ADR 0010: 제품군별 선택 가능한 최소 조건 항목
    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "LAPTOP, memory storage",
            "PHONE, storage refreshRate",
            "TABLET, storage refreshRate pen",
            "MONITOR, resolution refreshRate",
            "EARBUDS, anc"
    })
    void offersTheApprovedRequirementItemsPerCategory(TemplateKey key, String ids) {
        assertThat(MinimumRequirements.forCategory(key)).extracting(MinimumRequirement::id)
                .containsExactlyElementsOf(Arrays.asList(ids.split(" ")));
    }

    @Test
    void customHasNoRequirements() {
        assertThat(MinimumRequirements.forCategory(TemplateKey.CUSTOM)).isEmpty();
    }

    @Test
    void laptopStorageLabelsOneTerabyteAsOneThousandGigabytes() {
        var storage = requirement(TemplateKey.LAPTOP, "storage");

        assertThat(storage.rule()).isEqualTo(Rule.CAPACITY);
        assertThat(storage.factName()).isEqualTo("저장공간");
        assertThat(storage.choices()).extracting(RequirementChoice::id).containsExactly("256", "512", "1000");
        assertThat(storage.choices()).extracting(RequirementChoice::label)
                .containsExactly("256GB 이상", "512GB 이상", "1TB 이상");
        assertThat(storage.choices()).extracting(RequirementChoice::minimum).containsExactly(256, 512, 1000);
        assertThat(requirement(TemplateKey.LAPTOP, "memory").choices()).extracting(RequirementChoice::minimum)
                .containsExactly(8, 16, 32);
    }

    @Test
    void mobileStorageStartsAtOneHundredTwentyEightGigabytes() {
        for (var key : List.of(TemplateKey.PHONE, TemplateKey.TABLET)) {
            assertThat(requirement(key, "storage").choices()).extracting(RequirementChoice::label)
                    .containsExactly("128GB 이상", "256GB 이상", "512GB 이상");
        }
    }

    @Test
    void refreshRatesUseHertzLabelsAndMonitorHasHigherChoices() {
        var phone = requirement(TemplateKey.PHONE, "refreshRate");
        var monitor = requirement(TemplateKey.MONITOR, "refreshRate");

        assertThat(phone.rule()).isEqualTo(Rule.REFRESH_RATE);
        assertThat(phone.factName()).isEqualTo("주사율");
        assertThat(phone.choices()).extracting(RequirementChoice::label).containsExactly("60Hz 이상", "90Hz 이상", "120Hz 이상");
        assertThat(monitor.choices()).extracting(RequirementChoice::minimum).containsExactly(60, 120, 144, 165);
    }

    @Test
    void monitorResolutionComparesWidthAndHeight() {
        var resolution = requirement(TemplateKey.MONITOR, "resolution");

        assertThat(resolution.rule()).isEqualTo(Rule.RESOLUTION);
        assertThat(resolution.choices()).containsExactly(
                new RequirementChoice("fhd", "FHD 이상", 0, 1920, 1080),
                new RequirementChoice("qhd", "QHD 이상", 0, 2560, 1440),
                new RequirementChoice("uhd", "4K UHD 이상", 0, 3840, 2160));
    }

    @Test
    void supportRequirementsHaveASingleRequiredChoice() {
        for (var requirement : List.of(requirement(TemplateKey.TABLET, "pen"), requirement(TemplateKey.EARBUDS, "anc"))) {
            assertThat(requirement.rule()).isEqualTo(Rule.SUPPORT);
            assertThat(requirement.choices()).containsExactly(new RequirementChoice("required", "지원 필수", 0, 0, 0));
        }
        assertThat(requirement(TemplateKey.TABLET, "pen").factName()).isEqualTo("펜 지원");
        assertThat(requirement(TemplateKey.EARBUDS, "anc").factName()).isEqualTo("ANC 지원");
    }

    private MinimumRequirement requirement(TemplateKey key, String id) {
        return MinimumRequirements.forCategory(key).stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow();
    }
}
