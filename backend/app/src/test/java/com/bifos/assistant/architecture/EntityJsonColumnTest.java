package com.bifos.assistant.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Transient;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.type.filter.AssignableTypeFilter;

/**
 * rule-26: 엔티티의 JSON 칸을 글자({@code String})로 두지 않고, 직접 만든 변환기는 까닭을 적은 것만 둔다.
 *
 * <p>JSON 칸은 필드 이름이 {@code Json} 으로 끝나거나, 칸 이름이 {@code _json} 으로 끝나거나, 칸 타입이 {@code JSON} 인 필드다. 셋 다 아닌
 * 칸에 JSON 글을 담는 것은 이 검사가 알 수 없어 리뷰가 본다.
 *
 * <p>변환기가 JSON 을 다루는지는 코드만 보고 확실히 가릴 수 없다. 값 타입의 메서드로 넘기는 변환기도 있다. 그래서 {@link AttributeConverter} 를 모두 목록과
 * 맞춘다.
 */
@Tag("architecture")
class EntityJsonColumnTest {

    /** 아직 글자로 남은 칸과 그 까닭이다. 줄일 수만 있다. 칸에 타입을 주면 줄도 지운다. */
    private static final Map<String, String> REMAINING = Map.of(
        "FollowUp.detailJson", "같은 엔티티를 고치는 다른 변경이 열려 있다. 암호문과 원문이 함께 드는 칸이라 원문을 쥐는 값 타입이 필요하다",
        "DelegatedSubtask.dependsOnJson", "orchestration 패키지를 고치는 작업이 따로 있다. 모양은 번호 목록이다",
        "ProactiveCheck.reportText", "proactive 패키지를 고치는 작업이 따로 있다. 모양은 모델이 낸 보고다");

    /** 직접 만든 변환기와 그 까닭이다. JSON 이 아닌 글이거나 Hibernate 의 JSON 매핑을 쓸 수 없는 것만 둔다. */
    private static final Map<String, String> CONVERTERS = Map.ofEntries(
        Map.entry("BrowserRefConverter", "JSON 이 아니다. 브라우저 번호의 원문 한 줄이다"),
        Map.entry("StoredActionBodyConverter", "JSON 이 아니다. 암호문이 들고 승인 본문을 해시로 대조해 한 글자도 바꾸지 않는다"),
        Map.entry("ServerSecretMetaConverter", "부가 값이 깨져도 비밀값은 읽어야 한다. JSON 매핑은 줄 전체를 읽지 못한다"),
        Map.entry("SentPartsConverter", "아직 옮기지 않았다. 읽지 못한 값은 칸이 없는 것으로 읽어 대화 이력을 막지 않는다"),
        Map.entry("ConnectionFieldsConverter", "아직 옮기지 않았다. 열의 길이를 넘으면 에이전트 기록을 버리고 원문을 예외에 싣지 않는다"),
        Map.entry("ListedToolsConverter", "아직 옮기지 않았다. ConnectionFieldsConverter 와 같은 줄의 칸이다"),
        Map.entry("MemoryProvenanceConverter", "아직 옮기지 않았다. 값과 저장 모양이 다르고 빈 표시를 NULL 로 쓴다"),
        Map.entry("MemoryKindsConverter", "아직 옮기지 않았다. 모르는 종류만 버리고 나머지를 읽는다"),
        Map.entry("MaintenanceDetailConverter", "아직 옮기지 않았다. 모르는 모드를 null 로 읽고 근거를 Jackson 3 의 JsonNode 로 둔다"),
        Map.entry("ResumeItemsJsonConverter", "아직 옮기지 않았다. 시각(Instant)을 Jackson 3 의 모양으로 쓴다"),
        Map.entry("EvaluationSessionJsonConverter", "시각(Instant)이 든다. 실행 classpath 의 Hibernate JSON 매핑은 시각을 쓰지 못해 Jackson 3 로 쓴다"));


    @Test
    @DisplayName("엔티티의 JSON 칸은 예외 목록에 적은 것 말고는 글자로 두지 않는다")
    void typesEveryJsonColumn() {
        Set<String> raw = new TreeSet<>();
        for (Class<?> type : mappedTypes()) {
            raw.addAll(rawJsonFields(type));
        }

        assertThat(raw)
            .as("JSON 칸에는 record, enum, 목록을 주고 Hibernate 의 JSON 매핑(@JdbcTypeCode(SqlTypes.JSON))을 쓴다. 타입을 준 칸은 예외 목록에서 지운다")
            .containsExactlyInAnyOrderElementsOf(REMAINING.keySet());
    }


    @Test
    @DisplayName("이름이나 칸 타입이 JSON 인 글자 필드를 잡고 타입이 있는 필드와 다른 글자 필드는 넘긴다")
    void findsRawJsonFields() {
        assertThat(rawJsonFields(Sample.class))
            .containsExactlyInAnyOrder("Sample.byFieldJson", "Sample.byColumn", "Sample.byDefinition", "Sample.byTypeCode");
    }


    @Test
    @DisplayName("직접 만든 변환기는 까닭을 적은 것만 있다")
    void allowsOnlyListedConverters() {
        assertThat(converters())
            .as("JSON 칸은 변환기를 만들지 않고 @JdbcTypeCode(SqlTypes.JSON) 과 record, enum, 목록을 쓴다. JSON 이 아닌 글이거나 매핑을 쓸 수 없으면 까닭과 함께 목록에 적는다")
            .containsExactlyInAnyOrderElementsOf(CONVERTERS.keySet());
    }


    @Test
    @DisplayName("변환기 없이 Hibernate 의 JSON 매핑에 맡긴 칸의 값에는 시각(java.time)이 없다")
    void keepsTimeOutOfHibernateMappedJson() {
        Set<String> timed = new TreeSet<>();
        for (Class<?> type : mappedTypes()) {
            for (Field field : type.getDeclaredFields()) {
                if (hibernateMappedJson(field) && holdsTime(field.getGenericType(), new HashSet<>())) {
                    timed.add(type.getSimpleName() + "." + field.getName());
                }
            }
        }

        assertThat(timed)
            .as("실행 classpath 에는 Jackson 2 의 시각 모듈(jackson-datatype-jsr310)이 없어 저장할 때 실패한다. 테스트 classpath 에는 있어 저장 테스트는 통과한다. "
                + "ResumeItemsJsonConverter 처럼 Jackson 3 로 쓰는 변환기를 두고 CONVERTERS 에 까닭을 적는다")
            .isEmpty();
    }


    @Test
    @DisplayName("목록 안의 record 에 든 시각도 찾는다")
    void findsTimeInNestedValues() throws NoSuchFieldException {
        assertThat(holdsTime(Sample.class.getDeclaredField("timed").getGenericType(), new HashSet<>())).isTrue();
        assertThat(holdsTime(Sample.class.getDeclaredField("typed").getGenericType(), new HashSet<>())).isFalse();
    }


    /** 운영 코드의 변환기 이름이다. 이 검사가 갖는 예시도 찾는지는 {@link #findsNewConverter} 가 본다. */
    private static Set<String> converters() {
        return converterTypes().stream()
            .filter(type -> type.getEnclosingClass() != EntityJsonColumnTest.class)
            .map(Class::getSimpleName)
            .collect(Collectors.toCollection(TreeSet::new));
    }


    @Test
    @DisplayName("다른 바탕을 이어 만든 변환기도 찾는다")
    void findsNewConverter() {
        assertThat(converterTypes()).contains(NewConverter.class);
    }


    private static List<Class<?>> converterTypes() {
        ClassPathScanningCandidateComponentProvider scanner = scanner();
        scanner.addIncludeFilter(new AssignableTypeFilter(AttributeConverter.class));
        return classes(scanner);
    }


    private static List<Class<?>> mappedTypes() {
        ClassPathScanningCandidateComponentProvider scanner = scanner();
        List.of(Entity.class, Embeddable.class, MappedSuperclass.class)
            .forEach(annotation -> scanner.addIncludeFilter(new AnnotationTypeFilter(annotation, false)));
        List<Class<?>> types = classes(scanner);
        assertThat(types).as("엔티티를 하나도 찾지 못하면 검사가 빈 채로 통과한다").hasSizeGreaterThan(30);
        return types;
    }


    private static ClassPathScanningCandidateComponentProvider scanner() {
        return new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return true;
            }
        };
    }


    private static List<Class<?>> classes(ClassPathScanningCandidateComponentProvider scanner) {
        return scanner.findCandidateComponents("com.bifos.assistant").stream()
            .<Class<?>>map(definition -> load(definition.getBeanClassName()))
            .toList();
    }


    private static Class<?> load(String name) {
        try {
            return Class.forName(name, false, EntityJsonColumnTest.class.getClassLoader());
        } catch (ClassNotFoundException ex) {
            throw new IllegalStateException(ex);
        }
    }


    private static List<String> rawJsonFields(Class<?> type) {
        return Arrays.stream(type.getDeclaredFields())
            .filter(field -> field.getType() == String.class && !Modifier.isStatic(field.getModifiers()))
            .filter(field -> !field.isAnnotationPresent(Transient.class) && json(field))
            .map(field -> type.getSimpleName() + "." + field.getName())
            .toList();
    }


    private static boolean json(Field field) {
        Column column = field.getAnnotation(Column.class);
        JdbcTypeCode code = field.getAnnotation(JdbcTypeCode.class);
        return field.getName().endsWith("Json")
            || column != null && column.name().toLowerCase(Locale.ROOT).endsWith("_json")
            || column != null && column.columnDefinition().toUpperCase(Locale.ROOT).startsWith("JSON")
            || code != null && code.value() == SqlTypes.JSON;
    }


    private static boolean hibernateMappedJson(Field field) {
        JdbcTypeCode code = field.getAnnotation(JdbcTypeCode.class);
        return code != null && code.value() == SqlTypes.JSON && !field.isAnnotationPresent(Convert.class);
    }


    /** 값 타입을 record 의 칸, 목록의 원소, sealed 의 갈래까지 따라가 {@code java.time} 이 있는지 본다. */
    private static boolean holdsTime(Type type, Set<Type> seen) {
        if (!seen.add(type)) {
            return false;
        }
        if (type instanceof ParameterizedType generic) {
            return holdsTime(generic.getRawType(), seen) || Arrays.stream(generic.getActualTypeArguments()).anyMatch(argument -> holdsTime(argument, seen));
        }
        if (type instanceof WildcardType wildcard) {
            return Arrays.stream(wildcard.getUpperBounds()).anyMatch(bound -> holdsTime(bound, seen));
        }
        if (!(type instanceof Class<?> value)) {
            return false;
        }
        if (value.isArray()) {
            return holdsTime(value.getComponentType(), seen);
        }
        if (value.getName().startsWith("java.time.")) {
            return true;
        }
        if (value.isEnum() || !value.getName().startsWith("com.bifos.")) {
            return false;
        }
        if (value.isSealed() && Arrays.stream(value.getPermittedSubclasses()).anyMatch(branch -> holdsTime(branch, seen))) {
            return true;
        }
        return Arrays.stream(value.getDeclaredFields())
            .filter(field -> !Modifier.isStatic(field.getModifiers()))
            .anyMatch(field -> holdsTime(field.getGenericType(), seen));
    }


    private record Stamped(Instant at) {
    }

    private abstract static class ConverterBase implements AttributeConverter<List<String>, String> {

        @Override
        public String convertToDatabaseColumn(List<String> value) {
            return String.join(",", value);
        }


        @Override
        public List<String> convertToEntityAttribute(String column) {
            return List.of(column.split(","));
        }
    }

    /** {@code @Converter} 를 달지 않아 Hibernate 는 쓰지 않는다. */
    private static final class NewConverter extends ConverterBase {
    }

    /** 엔티티로 표시하면 테스트 스키마에 표가 생기므로 칸 선언만 둔다. */
    private static final class Sample {

        private String byFieldJson;

        @Column(name = "payload_json")
        private String byColumn;

        @Column(name = "payload", columnDefinition = "json")
        private String byDefinition;

        @JdbcTypeCode(SqlTypes.JSON)
        private String byTypeCode;

        @Column(name = "typed_json")
        private List<String> typed;

        private List<Stamped> timed;

        @Transient
        private String openedJson;

        @Column(name = "title")
        private String title;
    }
}
