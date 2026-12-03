package com.decisionassistant.common;

import com.fasterxml.jackson.databind.JavaType;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.oas.models.media.JsonSchema;
import io.swagger.v3.oas.models.media.Schema;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.PropertyCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * API는 값이 없는 선택 속성을 생략하지 않고 null로 보낸다. 계약에도 그 null을 표기해 생성 타입이 {@code T | null}을 갖게 한다.
 * required가 아니고 Java primitive가 아닌 component schema 속성에 null을 허용한다.
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiNullableConfiguration {

    static final String PRIMITIVE_MARKER = "x-java-primitive";

    @Bean
    PropertyCustomizer primitivePropertyMarker() {
        return (property, type) -> {
            if (property != null && isPrimitive(type)) {
                property.addExtension(PRIMITIVE_MARKER, true);
            }
            return property;
        };
    }

    @Bean
    OpenApiCustomizer nullableOptionalProperties() {
        return openApi -> {
            if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) {
                return;
            }
            openApi.getComponents().getSchemas().values().forEach(OpenApiNullableConfiguration::allowNullOnOptionalProperties);
        };
    }

    static void allowNullOnOptionalProperties(Schema<?> schema) {
        Map<String, Schema> properties = schema.getProperties();
        if (properties == null) {
            return;
        }
        Set<String> required = schema.getRequired() == null ? Set.of() : Set.copyOf(schema.getRequired());
        properties.replaceAll((name, property) -> {
            if (removeMarker(property) || required.contains(name)) {
                return property;
            }
            return nullable(property);
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Schema nullable(Schema property) {
        if (property.get$ref() != null) {
            return new JsonSchema().anyOf(List.of(new JsonSchema().$ref(property.get$ref()), nullType()));
        }
        if (property.getTypes() == null || property.getTypes().isEmpty()) {
            if (isNullableComposition(property)) {
                return property;
            }
            return new JsonSchema().anyOf(List.of(property, nullType()));
        }
        property.addType("null");
        if (property.getEnum() != null && !property.getEnum().contains(null)) {
            var values = new ArrayList<>(property.getEnum());
            values.add(null);
            property.setEnum(values);
        }
        return property;
    }

    private static boolean isNullableComposition(Schema<?> property) {
        return property.getAnyOf() != null && property.getAnyOf().stream()
                .anyMatch(item -> item.getTypes() != null && item.getTypes().contains("null"));
    }

    private static Schema<?> nullType() {
        var schema = new JsonSchema();
        schema.addType("null");
        return schema;
    }

    private static boolean removeMarker(Schema<?> property) {
        var extensions = property.getExtensions();
        if (extensions == null || !extensions.containsKey(PRIMITIVE_MARKER)) {
            return false;
        }
        extensions.remove(PRIMITIVE_MARKER);
        if (extensions.isEmpty()) {
            property.setExtensions(null);
        }
        return true;
    }

    private static boolean isPrimitive(AnnotatedType annotatedType) {
        Type type = annotatedType.getType();
        if (type instanceof Class<?> raw) {
            return raw.isPrimitive();
        }
        return type instanceof JavaType javaType && javaType.isPrimitive();
    }
}
