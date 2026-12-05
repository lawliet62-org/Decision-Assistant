package com.decisionassistant.identity;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.web.context.support.GenericWebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 고정 개발 사용자의 인증 경로는 local web 실행에만 있고, 기본·운영 실행은 OIDC chain만 갖는다
 * (architecture "기본/production 실행에는 인증 우회가 없다"). bean을 만들지 않고 등록 조건만 평가한다.
 */
class AuthenticationProfileActivationTest {

    @ParameterizedTest(name = "profiles={0}, web={1}")
    @CsvSource({
            "local,       true,  true,  false",
            "'local,dev', true,  true,  false",
            "oidc,        true,  false, true",
            "'',          true,  false, true",
            "prod,        true,  false, true",
            "test,        true,  false, false",
            "'oidc,test', true,  false, false",
            "local,       false, false, false",
            "oidc,        false, false, false"})
    void registersOnlyTheChainForTheActiveProfileAndApplicationType(
            String profiles, boolean web, boolean expectLocal, boolean expectOidc) {
        var context = web ? new GenericWebApplicationContext() : new GenericApplicationContext();
        if (!profiles.isBlank()) {
            context.getEnvironment().setActiveProfiles(profiles.split(","));
        }
        var reader = new AnnotatedBeanDefinitionReader(context);

        reader.register(LocalAuthenticationConfiguration.class, SecurityConfiguration.class);

        assertThat(registered(context, LocalAuthenticationConfiguration.class)).isEqualTo(expectLocal);
        assertThat(registered(context, SecurityConfiguration.class)).isEqualTo(expectOidc);
        assertThat(registered(context, LocalAuthenticationConfiguration.class)
                && registered(context, SecurityConfiguration.class)).as("두 chain이 함께 등록되지 않는다").isFalse();
    }

    private static boolean registered(GenericApplicationContext context, Class<?> type) {
        for (var name : context.getBeanDefinitionNames()) {
            if (type.getName().equals(context.getBeanDefinition(name).getBeanClassName())) {
                return true;
            }
        }
        return false;
    }
}
