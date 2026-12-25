package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.mcp.registry.domain.ToolOneOf;
import java.util.Collections;
import java.util.stream.IntStream;
import com.bifos.assistant.mcp.registry.application.dto.ToolSchema;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 도구 인자 record 하나로 모델이 받는 스키마를 만들고 받은 인자를 읽는다.
 *
 * <p>모르는 칸, 빠진 필수 칸, 다른 타입, 한도를 넘은 값은 모두 {@link McpArgumentsRejected} 다. 칸 사이의 조건은 record 의 생성자가 같은 예외로 거절한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ToolArguments {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 표시가 없는 칸과 목록의 항목이 쓰는 기본값이다. */
    private static final ToolField PLAIN = Plain.class.getRecordComponents()[0].getAnnotation(ToolField.class);


    private record Plain(@ToolField String value) {
    }


    /**
     * 인자 전체의 스키마다. {@code additionalProperties} 는 넣지 않는다. fos-ctx 가 붙이는 서명 인자를 Hermes 가 도구를 부르기 전에 거절하지 않게 하려는 것이다.
     *
     * @param type 인자 record. 인자가 없는 도구면 null 이다
     * @throws IllegalStateException 지원하지 않는 타입이거나 표시가 그 타입에 맞지 않을 때
     */
    static ToolSchema schemaOf(@Nullable Class<?> type) {
        return type == null ? ToolSchema.builder().type("object").properties(Map.of()).required(List.of()).build() : object(type).build();
    }


    /** @throws McpArgumentsRejected 받지 않는 인자일 때 */
    static Object read(Class<?> type, JsonNode arguments) {
        RecordComponent[] components = type.getRecordComponents();
        Set<String> names = Arrays.stream(components).map(ToolArguments::nameOf).collect(Collectors.toSet());
        if (!arguments.isObject() || !names.containsAll(arguments.propertyNames())) {
            throw new McpArgumentsRejected();
        }
        Object[] values = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            RecordComponent component = components[i];
            ToolField field = fieldOf(component);
            JsonNode value = arguments.get(nameOf(component));
            boolean absent = value == null || value.isNull() || field.blankAsAbsent() && value.isString() && value.stringValue().isBlank();
            if (absent && !nullable(component)) {
                throw new McpArgumentsRejected();
            }
            values[i] = absent ? null : value(component.getGenericType(), field, value);
        }
        ToolOneOf choice = type.getAnnotation(ToolOneOf.class);
        accept(choice == null || IntStream.range(0, components.length)
            .filter(i -> values[i] != null && List.of(choice.value()).contains(nameOf(components[i]))).count() == 1);
        return create(type, components, values);
    }


    private static ToolSchema.ToolSchemaBuilder object(Class<?> type) {
        Map<String, ToolSchema> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        for (RecordComponent component : type.getRecordComponents()) {
            String name = nameOf(component);
            ToolField field = fieldOf(component);
            require(!nullable(component) || !component.getType().isPrimitive(), component, "기본형에는 @Nullable 을 붙일 수 없다");
            require(!field.blankAsAbsent() || nullable(component), component, "blankAsAbsent 는 @Nullable 칸에만 쓴다");
            require(field.maxItems() == 0 || component.getType() == List.class, component, "maxItems 는 목록에만 쓴다");
            require(field.minLength() == 0 && field.maxLength() == 0 || component.getType() == String.class, component, "길이 한도는 글에만 쓴다");
            require(field.min() == Long.MIN_VALUE || integer(component.getType()), component, "min 은 정수에만 쓴다");
            require(!field.ignoreCase() || component.getType().isEnum(), component, "ignoreCase 는 enum 에만 쓴다");
            require(!field.asGiven() || component.getType() == String.class && !field.blankAsAbsent(), component, "asGiven 은 글에만 쓰고 blankAsAbsent 와 함께 쓰지 않는다");
            require(field.values().length == 0 || field.asGiven(), component, "values 는 asGiven 과 함께 쓴다");
            require(properties.put(name, schema(component.getGenericType(), field)) == null, component, "칸 이름이 겹친다");
            if (!nullable(component)) {
                required.add(name);
            }
        }
        ToolOneOf choice = type.getAnnotation(ToolOneOf.class);
        if (choice != null && !(properties.keySet().containsAll(List.of(choice.value())) && Collections.disjoint(required, List.of(choice.value())))) {
            throw new IllegalStateException(type.getName() + ": ToolOneOf 에는 이 record 의 @Nullable 칸만 쓴다");
        }
        return ToolSchema.builder().type("object").properties(properties).required(required)
            .oneOf(choice == null ? null : Arrays.stream(choice.value()).map(name -> ToolSchema.builder().required(List.of(name)).build()).toList());
    }


    private static ToolSchema schema(Type type, ToolField field) {
        ToolSchema.ToolSchemaBuilder schema;
        if (type instanceof ParameterizedType list && list.getRawType() == List.class) {
            schema = ToolSchema.builder().type("array").items(schema(list.getActualTypeArguments()[0], PLAIN)).maxItems(limit(field.maxItems()));
        } else if (type == String.class) {
            schema = ToolSchema.builder().type("string").minLength(limit(field.minLength())).maxLength(limit(field.maxLength()))
                .values(field.values().length == 0 ? null : List.of(field.values()));
        } else if (type == LocalDate.class) {
            schema = ToolSchema.builder().type("string");
        } else if (integer(type)) {
            schema = ToolSchema.builder().type("integer").minimum(field.min() == Long.MIN_VALUE ? null : field.min());
        } else if (type == boolean.class || type == Boolean.class) {
            schema = ToolSchema.builder().type("boolean");
        } else if (type instanceof Class<?> raw && raw.isEnum()) {
            schema = ToolSchema.builder().type("string").values(Arrays.stream(raw.getEnumConstants()).map(ToolArguments::wire).toList());
        } else if (type instanceof Class<?> raw && raw.isRecord()) {
            schema = object(raw).additionalProperties(false);
        } else {
            throw new IllegalStateException("도구 인자로 쓸 수 없는 타입이다: " + type.getTypeName());
        }
        return schema.description(field.value().isEmpty() ? null : field.value()).build();
    }


    /** {@link #schema} 가 받은 타입만 온다. */
    private static Object value(Type type, ToolField field, JsonNode value) {
        if (type instanceof ParameterizedType list) {
            accept(value.isArray() && (field.maxItems() == 0 || value.size() <= field.maxItems()));
            return value.valueStream().map(item -> value(list.getActualTypeArguments()[0], PLAIN, item)).toList();
        }
        if (type == long.class || type == Long.class) {
            accept(value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= field.min());
            return value.longValue();
        }
        if (type == int.class || type == Integer.class) {
            accept(value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= field.min());
            return value.intValue();
        }
        if (type == boolean.class || type == Boolean.class) {
            accept(value.isBoolean());
            return value.booleanValue();
        }
        Class<?> raw = (Class<?>)type;
        if (raw.isRecord()) {
            return read(raw, value);
        }
        accept(value.isString());
        if (field.asGiven()) {
            return value.stringValue();
        }
        String text = value.stringValue().strip();
        int length = text.codePointCount(0, text.length());
        accept(length >= Math.max(1, field.minLength()) && (field.maxLength() == 0 || length <= field.maxLength()));
        if (raw.isEnum()) {
            return Arrays.stream(raw.getEnumConstants())
                .filter(constant -> field.ignoreCase() ? wire(constant).equalsIgnoreCase(text) : wire(constant).equals(text))
                .findFirst().orElseThrow(McpArgumentsRejected::new);
        }
        return raw == LocalDate.class ? day(text) : text;
    }


    private static boolean integer(Type type) {
        return type == long.class || type == Long.class || type == int.class || type == Integer.class;
    }


    private static LocalDate day(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException ex) {
            throw new McpArgumentsRejected();
        }
    }


    private static Object create(Class<?> type, RecordComponent[] components, Object[] values) {
        try {
            Constructor<?> constructor = type.getDeclaredConstructor(Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new));
            constructor.trySetAccessible();
            return constructor.newInstance(values);
        } catch (InvocationTargetException ex) {
            throw ex.getCause() instanceof RuntimeException cause ? cause : new IllegalStateException(ex.getCause());
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("도구 인자 record 를 만들지 못했다: " + type.getName(), ex);
        }
    }


    /** 모델이 주고받는 글자다. {@code @JsonValue} 가 있으면 그 값이고 없으면 상수 이름이다. */
    private static String wire(Object constant) {
        return JSON.valueToTree(constant).stringValue();
    }


    private static String nameOf(RecordComponent component) {
        String name = fieldOf(component).name();
        return name.isEmpty() ? component.getName() : name;
    }


    private static ToolField fieldOf(RecordComponent component) {
        ToolField field = component.getAnnotation(ToolField.class);
        return field == null ? PLAIN : field;
    }


    private static boolean nullable(RecordComponent component) {
        return component.getAnnotatedType().isAnnotationPresent(Nullable.class);
    }


    private static Integer limit(int value) {
        return value == 0 ? null : value;
    }


    private static void accept(boolean valid) {
        if (!valid) {
            throw new McpArgumentsRejected();
        }
    }


    private static void require(boolean valid, RecordComponent component, String message) {
        if (!valid) {
            throw new IllegalStateException(component.getDeclaringRecord().getName() + "." + component.getName() + ": " + message);
        }
    }
}
