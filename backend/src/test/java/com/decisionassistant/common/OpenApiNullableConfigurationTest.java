package com.decisionassistant.common;

import com.fasterxml.jackson.databind.type.TypeFactory;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.JsonSchema;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * api-contract: required가 아니고 Java primitive가 아닌 component schema 속성만 null을 허용한다. 배열 item과 map 값에는
 * 적용하지 않는다.
 */
class OpenApiNullableConfigurationTest {

    private final OpenApiNullableConfiguration configuration = new OpenApiNullableConfiguration();

    @Test
    void optionalTypedPropertyAllowsNullButRequiredPropertyDoesNot() {
        var schema = object(Map.of("optional", typed("string"), "required", typed("string")), "required");

        OpenApiNullableConfiguration.allowNullOnOptionalProperties(schema);

        assertThat(property(schema, "optional").getTypes()).containsExactlyInAnyOrder("string", "null");
        assertThat(property(schema, "required").getTypes()).containsExactly("string");
    }

    @Test
    void primitiveMarkerKeepsThePropertyNonNullableAndIsRemovedFromTheContract() {
        var marked = typed("integer");
        marked.addExtension(OpenApiNullableConfiguration.PRIMITIVE_MARKER, true);
        var markedWithOther = typed("boolean");
        markedWithOther.addExtension(OpenApiNullableConfiguration.PRIMITIVE_MARKER, true);
        markedWithOther.addExtension("x-other", "kept");
        var schema = object(Map.of("count", marked, "flag", markedWithOther));

        OpenApiNullableConfiguration.allowNullOnOptionalProperties(schema);

        assertThat(property(schema, "count").getTypes()).containsExactly("integer");
        assertThat(property(schema, "count").getExtensions()).isNull();
        assertThat(property(schema, "flag").getTypes()).containsExactly("boolean");
        assertThat(property(schema, "flag").getExtensions()).containsOnlyKeys("x-other");
    }

    @Test
    void optionalReferenceBecomesAnyOfReferenceOrNull() {
        var schema = object(Map.of("context", new JsonSchema().$ref("#/components/schemas/Context")));

        OpenApiNullableConfiguration.allowNullOnOptionalProperties(schema);

        List<Schema> anyOf = property(schema, "context").getAnyOf();
        assertThat(anyOf).hasSize(2);
        assertThat(anyOf.get(0).get$ref()).isEqualTo("#/components/schemas/Context");
        assertThat(anyOf.get(1).getTypes()).containsExactly("null");
        assertThat(property(schema, "context").get$ref()).isNull();
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void optionalEnumAddsNullOnce() {
        Schema status = typed("string");
        status.setEnum(new ArrayList<Object>(List.of("DRAFT", "CHOSEN")));
        Schema alreadyNullable = typed("string");
        alreadyNullable.setEnum(new ArrayList<Object>(Arrays.asList("A", null)));
        var schema = object(Map.of("status", (Schema<?>) status, "other", (Schema<?>) alreadyNullable));

        OpenApiNullableConfiguration.allowNullOnOptionalProperties(schema);

        assertThat((List<Object>) property(schema, "status").getEnum()).containsExactly("DRAFT", "CHOSEN", null);
        assertThat(property(schema, "status").getTypes()).containsExactlyInAnyOrder("string", "null");
        assertThat((List<Object>) property(schema, "other").getEnum()).containsExactly("A", null);
    }

    @Test
    void typelessCompositionIsWrappedUnlessItAlreadyAllowsNull() {
        var nullableComposition = new JsonSchema().anyOf(List.of(typed("string"), typed("null")));
        var otherComposition = new JsonSchema().allOf(List.of(new JsonSchema().$ref("#/components/schemas/Base")));
        var schema = object(Map.of("nullable", nullableComposition, "other", otherComposition));

        OpenApiNullableConfiguration.allowNullOnOptionalProperties(schema);

        assertThat(property(schema, "nullable")).isSameAs(nullableComposition);
        assertThat(nullableComposition.getAnyOf()).hasSize(2);
        List<Schema> wrapped = property(schema, "other").getAnyOf();
        assertThat(wrapped).hasSize(2);
        assertThat(wrapped.get(0)).isSameAs(otherComposition);
        assertThat(wrapped.get(1).getTypes()).containsExactly("null");
    }

    @Test
    void arrayItemsAndMapValuesStayNonNullable() {
        var items = typed("string");
        var array = typed("array");
        array.setItems(items);
        var values = typed("integer");
        var map = typed("object");
        map.setAdditionalProperties(values);
        var schema = object(Map.of("tags", array, "counts", map));

        OpenApiNullableConfiguration.allowNullOnOptionalProperties(schema);

        assertThat(property(schema, "tags").getTypes()).containsExactlyInAnyOrder("array", "null");
        assertThat(property(schema, "tags").getItems().getTypes()).containsExactly("string");
        assertThat(property(schema, "counts").getTypes()).containsExactlyInAnyOrder("object", "null");
        assertThat(((Schema<?>) property(schema, "counts").getAdditionalProperties()).getTypes()).containsExactly("integer");
    }

    @Test
    void customizerAppliesToEveryComponentSchemaAndToleratesMissingComponents() {
        var customizer = configuration.nullableOptionalProperties();
        assertThatCode(() -> customizer.customise(new OpenAPI())).doesNotThrowAnyException();
        assertThatCode(() -> customizer.customise(new OpenAPI().components(new Components()))).doesNotThrowAnyException();

        var first = object(Map.of("name", typed("string")));
        var withoutProperties = typed("string");
        var openApi = new OpenAPI().components(new Components().schemas(new LinkedHashMap<>(Map.of(
                "First", first, "Scalar", withoutProperties))));

        customizer.customise(openApi);

        assertThat(property(first, "name").getTypes()).containsExactlyInAnyOrder("string", "null");
        assertThat(withoutProperties.getTypes()).containsExactly("string");
    }

    @Test
    void markerIsAddedOnlyForJavaPrimitives() {
        var marker = configuration.primitivePropertyMarker();

        assertThat(marker.customize(typed("integer"), new AnnotatedType(int.class)).getExtensions())
                .containsEntry(OpenApiNullableConfiguration.PRIMITIVE_MARKER, true);
        assertThat(marker.customize(typed("boolean"),
                new AnnotatedType(TypeFactory.defaultInstance().constructType(boolean.class))).getExtensions())
                .containsEntry(OpenApiNullableConfiguration.PRIMITIVE_MARKER, true);
        assertThat(marker.customize(typed("integer"), new AnnotatedType(Integer.class)).getExtensions()).isNull();
        assertThat(marker.customize(typed("string"),
                new AnnotatedType(TypeFactory.defaultInstance().constructType(String.class))).getExtensions()).isNull();
        assertThat(marker.customize(null, new AnnotatedType(int.class))).isNull();
    }

    private static Schema<?> typed(String type) {
        var schema = new JsonSchema();
        schema.setTypes(new java.util.LinkedHashSet<>(Set.of(type)));
        return schema;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Schema<?> object(Map<String, Schema<?>> properties, String... required) {
        var schema = typed("object");
        schema.setProperties((Map) new LinkedHashMap<>(properties));
        if (required.length > 0) {
            schema.setRequired(List.of(required));
        }
        return schema;
    }

    private static Schema<?> property(Schema<?> schema, String name) {
        return (Schema<?>) schema.getProperties().get(name);
    }
}
