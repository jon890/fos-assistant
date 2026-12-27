package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.mcp.registry.domain.ToolOneOf;
import java.util.Collections;
import java.util.stream.IntStream;
import com.bifos.assistant.mcp.registry.application.dto.ToolSchema;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import com.bifos.assistant.mcp.registry.domain.ToolBody;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.io.IOException;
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
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.type.TypeReference;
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

    /** {@code UUID.fromString} 은 {@code 1-1-1-1-1} 같은 줄인 표기도 받아 먼저 거른다. */
    private static final String UUID_SHAPE = "[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";


    private record Plain(@ToolField String value) {
    }


    /**
     * 인자 전체의 스키마다. {@code additionalProperties} 는 넣지 않는다. fos-ctx 가 붙이는 서명 인자를 Hermes 가 도구를 부르기 전에 거절하지 않게 하려는 것이다.
     *
     * @param type 인자 record
     * @param body 인자 record 에 {@link ToolBody} 가 있으면 읽을 스키마 파일 이름
     * @throws IllegalStateException 지원하지 않는 타입이거나 표시가 그 타입에 맞지 않을 때
     */
    static ToolSchema schemaOf(Class<?> type, String body) {
        if (type.isAnnotationPresent(ToolBody.class)) {
            RecordComponent[] components = type.getRecordComponents();
            if (components.length != 1 || components[0].getType() != JsonNode.class) {
                throw new IllegalStateException(type.getName() + ": ToolBody 는 JsonNode 칸 하나만 있는 record 에 쓴다");
            }
            return schemaFile(body);
        }
        return type == NoArguments.class ? ToolSchema.builder().type(List.of("object")).properties(Map.of()).required(List.of()).build() : object(type).build();
    }


    /** 파일에 적은 인자 전체의 스키마다. */
    static ToolSchema schemaFile(String name) {
        return ToolSchema.builder().body(bodyOf(name)).build();
    }


    /** @throws McpArgumentsRejected 받지 않는 인자일 때 */
    static <T> T read(Class<T> type, JsonNode arguments) {
        if (type == NoArguments.class) {
            if (!arguments.isEmpty()) {
                if (arguments.isObject()) {
                    rejectUnknown(arguments, Set.of(), "");
                }
                throw new McpArgumentsRejected("이 도구는 인자를 받지 않습니다.");
            }
            return type.cast(NoArguments.NONE);
        }
        return readObject(type, arguments, "");
    }


    private static <T> T readObject(Class<T> type, JsonNode arguments, String location) {
        accept(arguments.isObject(), location, "객체여야 합니다.");
        RecordComponent[] components = type.getRecordComponents();
        if (type.isAnnotationPresent(ToolBody.class)) {
            return type.cast(create(type, components, new Object[] {arguments}));
        }
        Set<String> names = Arrays.stream(components).map(ToolArguments::nameOf).collect(Collectors.toSet());
        rejectUnknown(arguments, names, location);
        Object[] values = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            RecordComponent component = components[i];
            ToolField field = fieldOf(component);
            String name = nameOf(component);
            String member = location.isEmpty() ? name : location + "." + name;
            JsonNode value = arguments.get(name);
            boolean isNull = value != null && value.isNull();
            boolean hasDefault = !field.defaults().isEmpty();
            boolean isNullable = nullable(component);
            boolean absent = value == null || isNull || field.blankAsAbsent() && value.isString() && value.stringValue().isBlank();
            boolean allowsAbsent = isNullable || hasDefault && value == null;
            boolean rejectsNull = isNull && field.nulls() == ToolField.Nulls.REJECTED;
            if (absent && (!allowsAbsent || rejectsNull)) {
                if (value == null) {
                    throw McpArgumentsRejected.missingField(member);
                }
                String instruction = isNullable || hasDefault ? " 칸은 null을 받지 않습니다. 이 칸을 빼 주세요." : " 칸은 필수입니다. 값을 채워 주세요.";
                throw new McpArgumentsRejected(member + instruction);
            }
            JsonNode given = absent && hasDefault ? JSON.readTree(field.defaults()) : value;
            values[i] = absent && !hasDefault ? null : value(component.getGenericType(), field, given, member);
        }
        ToolOneOf choice = type.getAnnotation(ToolOneOf.class);
        accept(choice == null || chosenOne(groupsOf(choice), IntStream.range(0, components.length)
            .filter(i -> values[i] != null).mapToObj(i -> nameOf(components[i])).collect(Collectors.toSet())),
            location, "도구 설명에 나온 인자 조합 중 하나를 골라야 합니다.");
        return type.cast(create(type, components, values));
    }


    private static void rejectUnknown(JsonNode arguments, Set<String> names, String location) {
        for (String name : arguments.propertyNames()) {
            if (!names.contains(name)) {
                throw McpArgumentsRejected.unknownField(location, name);
            }
        }
    }


    private static ToolSchema.ToolSchemaBuilder object(Class<?> type) {
        Map<String, ToolSchema> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        for (RecordComponent component : type.getRecordComponents()) {
            String name = nameOf(component);
            ToolField field = fieldOf(component);
            require(!nullable(component) || !component.getType().isPrimitive(), component, "기본형에는 @Nullable 을 붙일 수 없다");
            require(!field.blankAsAbsent() || nullable(component), component, "blankAsAbsent 는 @Nullable 칸에만 쓴다");
            require(field.minItems() == 0 && field.maxItems() == 0 && !field.uniqueItems() || component.getType() == List.class, component, "minItems, maxItems, uniqueItems 는 목록에만 쓴다");
            require(field.defaults().isEmpty() || !nullable(component), component, "defaults 는 @Nullable 이 아닌 칸에만 쓴다");
            require(!field.hidden() || nullable(component), component, "hidden 은 @Nullable 칸에만 쓴다");
            require(field.minLength() == 0 && field.maxLength() == 0 || component.getType() == String.class || texts(component.getGenericType()), component, "길이 한도는 글과 글의 목록에만 쓴다");
            require(field.min() == Long.MIN_VALUE && field.max() == Long.MAX_VALUE || integer(component.getType()), component, "min 과 max 는 정수에만 쓴다");
            require(field.pattern().isEmpty() || !field.asGiven() && (component.getType() == String.class || component.getType() == UUID.class), component, "pattern 은 글과 UUID 에만 쓰고 asGiven 과 함께 쓰지 않는다");
            require(field.schema().isEmpty() == (component.getType() != JsonNode.class), component, "schema 는 JsonNode 칸에 꼭 쓰고 다른 칸에는 쓰지 않는다");
            require(field.nulls() == ToolField.Nulls.ABSENT || nullable(component), component, "nulls 는 @Nullable 칸에만 쓴다");
            require(!field.ignoreCase() || component.getType().isEnum(), component, "ignoreCase 는 enum 에만 쓴다");
            require(!field.asGiven() || component.getType() == String.class && !field.blankAsAbsent(), component, "asGiven 은 글에만 쓰고 blankAsAbsent 와 함께 쓰지 않는다");
            require(field.values().length == 0 || field.asGiven(), component, "values 는 asGiven 과 함께 쓴다");
            ToolSchema schema = schema(component.getGenericType(), field);
            if (field.hidden()) {
                continue;
            }
            require(properties.put(name, schema) == null, component, "칸 이름이 겹친다");
            if (!nullable(component) && field.defaults().isEmpty()) {
                required.add(name);
            }
        }
        ToolOneOf choice = type.getAnnotation(ToolOneOf.class);
        List<List<String>> groups = choice == null ? List.of() : groupsOf(choice);
        List<String> chosen = groups.stream().flatMap(List::stream).toList();
        if (!properties.keySet().containsAll(chosen) || !Collections.disjoint(required, chosen)) {
            throw new IllegalStateException(type.getName() + ": ToolOneOf 에는 이 record 의 @Nullable 칸만 쓴다");
        }
        return ToolSchema.builder().type(List.of("object")).properties(properties).required(required.isEmpty() ? null : required)
            .oneOf(choice == null ? null : groups.stream().map(group -> choice(group, choice.groups().length == 0 ? List.of()
                : chosen.stream().filter(name -> !group.contains(name)).toList())).toList());
    }


    /** @param excluded 함께 주면 안 되는 칸. 묶음으로 고를 때는 다른 묶음의 칸을 일부만 더한 것도 {@code oneOf} 를 지나므로 따로 막는다 */
    private static ToolSchema choice(List<String> group, List<String> excluded) {
        List<ToolSchema> others = excluded.stream().map(name -> ToolSchema.builder().required(List.of(name)).build()).toList();
        ToolSchema not = others.isEmpty() ? null : others.size() == 1 ? others.getFirst() : ToolSchema.builder().anyOf(others).build();
        return ToolSchema.builder().required(group).not(not).build();
    }


    private static List<List<String>> groupsOf(ToolOneOf choice) {
        if (choice.groups().length == 0) {
            return Arrays.stream(choice.value()).map(List::of).toList();
        }
        if (choice.value().length > 0) {
            throw new IllegalStateException("ToolOneOf 의 value 와 groups 는 함께 쓰지 않는다");
        }
        return Arrays.stream(choice.groups()).map(group -> List.of(group.value())).toList();
    }


    /** @param given 받은 칸의 이름 */
    private static boolean chosenOne(List<List<String>> groups, Set<String> given) {
        List<List<String>> touched = groups.stream().filter(group -> !Collections.disjoint(group, given)).toList();
        return touched.size() == 1 && given.containsAll(touched.getFirst());
    }


    private static ToolSchema schema(Type type, ToolField field) {
        ToolSchema.ToolSchemaBuilder schema;
        if (type instanceof ParameterizedType list && list.getRawType() == List.class) {
            schema = ToolSchema.builder().type(List.of("array")).items(texts(type) ? text(field).build() : schema(list.getActualTypeArguments()[0], PLAIN))
                .minItems(limit(field.minItems())).maxItems(limit(field.maxItems())).uniqueItems(field.uniqueItems() ? true : null);
        } else if (type == String.class) {
            schema = text(field).values(field.values().length == 0 ? null : List.of(field.values()));
        } else if (type == UUID.class) {
            schema = ToolSchema.builder().type(List.of("string")).format("uuid");
        } else if (type == JsonNode.class) {
            schema = ToolSchema.builder().body(bodyOf(field.schema()));
        } else if (type == LocalDate.class) {
            schema = ToolSchema.builder().type(List.of("string"));
        } else if (integer(type)) {
            schema = ToolSchema.builder().type(List.of("integer")).minimum(field.min() == Long.MIN_VALUE ? null : field.min())
                .maximum(field.max() == Long.MAX_VALUE ? null : field.max());
        } else if (type == boolean.class || type == Boolean.class) {
            schema = ToolSchema.builder().type(List.of("boolean"));
        } else if (type instanceof Class<?> raw && raw.isEnum()) {
            schema = ToolSchema.builder().type(List.of("string")).values(Arrays.stream(raw.getEnumConstants()).map(ToolArguments::wire).toList());
        } else if (type instanceof Class<?> raw && raw.isRecord()) {
            schema = object(raw).additionalProperties(false);
        } else {
            throw new IllegalStateException("도구 인자로 쓸 수 없는 타입이다: " + type.getTypeName());
        }
        ToolSchema built = schema.description(field.value().isEmpty() ? null : field.value()).pattern(field.pattern().isEmpty() ? null : field.pattern())
            .defaults(field.defaults().isEmpty() ? null : JSON.readTree(field.defaults())).build();
        return field.nulls() == ToolField.Nulls.SHOWN ? schema.type(List.of(built.type().getFirst(), "null")).build() : built;
    }


    private static boolean texts(Type type) {
        return type instanceof ParameterizedType list && list.getRawType() == List.class && list.getActualTypeArguments()[0] == String.class;
    }


    private static ToolSchema.ToolSchemaBuilder text(ToolField field) {
        return ToolSchema.builder().type(List.of("string")).minLength(limit(field.minLength())).maxLength(limit(field.maxLength()));
    }


    private static Map<String, JsonNode> bodyOf(String name) {
        ClassPathResource file = new ClassPathResource("mcp/schemas/" + name + ".json");
        try {
            return JSON.readValue(file.getContentAsByteArray(), new TypeReference<LinkedHashMap<String, JsonNode>>() {
            });
        } catch (IOException ex) {
            throw new IllegalStateException("도구 인자의 스키마 파일이 없다: " + file.getPath(), ex);
        }
    }


    /** {@link #schema} 가 받은 타입만 온다. */
    private static Object value(Type type, ToolField field, JsonNode value, String location) {
        if (type instanceof ParameterizedType list) {
            accept(value.isArray(), location, "목록이어야 합니다.");
            accept(value.size() >= field.minItems() && (field.maxItems() == 0 || value.size() <= field.maxItems()), location, "항목 수가 허용 범위를 벗어났습니다.");
            Type itemType = list.getActualTypeArguments()[0];
            List<Object> items = IntStream.range(0, value.size()).mapToObj(index -> {
                String itemLocation = location + "[" + index + "]";
                JsonNode item = value.get(index);
                return itemType == String.class ? text(field, item, itemLocation) : value(itemType, PLAIN, item, itemLocation);
            }).toList();
            accept(!field.uniqueItems() || Set.copyOf(items).size() == items.size(), location, "목록에 같은 항목을 두 번 넣을 수 없습니다.");
            return items;
        }
        if (type == long.class || type == Long.class) {
            accept(value.isIntegralNumber(), location, "정수여야 합니다.");
            accept(value.canConvertToLong() && value.longValue() >= field.min() && value.longValue() <= field.max(), location, "숫자가 허용 범위를 벗어났습니다.");
            return value.longValue();
        }
        if (type == int.class || type == Integer.class) {
            accept(value.isIntegralNumber(), location, "정수여야 합니다.");
            accept(value.canConvertToInt() && value.intValue() >= field.min() && value.intValue() <= field.max(), location, "숫자가 허용 범위를 벗어났습니다.");
            return value.intValue();
        }
        if (type == boolean.class || type == Boolean.class) {
            accept(value.isBoolean(), location, "참 또는 거짓이어야 합니다.");
            return value.booleanValue();
        }
        if (type == JsonNode.class) {
            return value;
        }
        Class<?> raw = (Class<?>)type;
        if (raw.isRecord()) {
            return readObject(raw, value, location);
        }
        accept(value.isString(), location, "문자열이어야 합니다.");
        if (field.asGiven()) {
            return value.stringValue();
        }
        accept(field.pattern().isEmpty() || value.stringValue().matches(field.pattern()), location, "도구 설명에 나온 문자열 형식과 다릅니다.");
        if (raw == UUID.class) {
            accept(value.stringValue().matches(UUID_SHAPE), location, "UUID 형식이어야 합니다.");
            return UUID.fromString(value.stringValue());
        }
        String text = text(field, value, location);
        if (raw.isEnum()) {
            return Arrays.stream(raw.getEnumConstants())
                .filter(constant -> field.ignoreCase() ? wire(constant).equalsIgnoreCase(text) : wire(constant).equals(text))
                .findFirst().orElseThrow(() -> McpArgumentsRejected.invalidField(location, "도구 설명에 나온 값 중 하나여야 합니다."));
        }
        return raw == LocalDate.class ? day(text, location) : text;
    }


    /** 앞뒤 공백을 뗀 글이다. */
    private static String text(ToolField field, JsonNode value, String location) {
        accept(value.isString(), location, "문자열이어야 합니다.");
        String text = value.stringValue().strip();
        int length = text.codePointCount(0, text.length());
        accept(length >= Math.max(1, field.minLength()) && (field.maxLength() == 0 || length <= field.maxLength()), location, "문자열 길이가 허용 범위를 벗어났습니다.");
        return text;
    }


    private static boolean integer(Type type) {
        return type == long.class || type == Long.class || type == int.class || type == Integer.class;
    }


    private static LocalDate day(String text, String location) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException ex) {
            throw McpArgumentsRejected.invalidField(location, "날짜 형식이어야 합니다.");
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


    private static void accept(boolean valid, String location, String problem) {
        if (!valid) {
            throw McpArgumentsRejected.invalidField(location, problem);
        }
    }


    private static void require(boolean valid, RecordComponent component, String message) {
        if (!valid) {
            throw new IllegalStateException(component.getDeclaringRecord().getName() + "." + component.getName() + ": " + message);
        }
    }
}
