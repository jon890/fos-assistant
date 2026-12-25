package com.bifos.assistant.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Transient;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

/**
 * rule-26: 엔티티의 JSON 칸을 글자({@code String})로 두지 않는다.
 *
 * <p>JSON 칸은 필드 이름이 {@code Json} 으로 끝나거나, 칸 이름이 {@code _json} 으로 끝나거나, 칸 타입이 {@code JSON} 인 필드다. 셋 다 아닌
 * 칸에 JSON 글을 담는 것은 이 검사가 알 수 없어 리뷰가 본다.
 */
@Tag("architecture")
class EntityJsonColumnTest {

    /** 아직 글자로 남은 칸과 그 까닭이다. 줄일 수만 있다. 칸에 타입을 주면 줄도 지운다. */
    private static final Map<String, String> REMAINING = Map.of(
        "FollowUp.detailJson", "같은 엔티티를 고치는 다른 변경이 열려 있다. 암호문과 원문이 함께 드는 칸이라 원문을 쥐는 값 타입이 필요하다",
        "DelegatedSubtask.dependsOnJson", "orchestration 패키지를 고치는 작업이 따로 있다. 모양은 번호 목록이다",
        "ProactiveCheck.reportText", "proactive 패키지를 고치는 작업이 따로 있다. 모양은 모델이 낸 보고다");


    @Test
    @DisplayName("엔티티의 JSON 칸은 예외 목록에 적은 것 말고는 글자로 두지 않는다")
    void typesEveryJsonColumn() {
        Set<String> raw = new TreeSet<>();
        for (Class<?> type : mappedTypes()) {
            raw.addAll(rawJsonFields(type));
        }

        assertThat(raw)
            .as("JSON 칸에는 record, enum, 목록이나 원문을 쥐는 값 타입을 주고 JsonColumnConverter 로 바꾼다. 타입을 준 칸은 예외 목록에서 지운다")
            .containsExactlyInAnyOrderElementsOf(REMAINING.keySet());
    }


    @Test
    @DisplayName("이름이나 칸 타입이 JSON 인 글자 필드를 잡고 타입이 있는 필드와 다른 글자 필드는 넘긴다")
    void findsRawJsonFields() {
        assertThat(rawJsonFields(Sample.class))
            .containsExactlyInAnyOrder("Sample.byFieldJson", "Sample.byColumn", "Sample.byDefinition", "Sample.byTypeCode");
    }


    private static List<Class<?>> mappedTypes() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return true;
            }
        };
        List.of(Entity.class, Embeddable.class, MappedSuperclass.class)
            .forEach(annotation -> scanner.addIncludeFilter(new AnnotationTypeFilter(annotation, false)));
        List<Class<?>> types = scanner.findCandidateComponents("com.bifos.assistant").stream()
            .<Class<?>>map(definition -> load(definition.getBeanClassName()))
            .toList();
        assertThat(types).as("엔티티를 하나도 찾지 못하면 검사가 빈 채로 통과한다").hasSizeGreaterThan(30);
        return types;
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

        @Transient
        private String openedJson;

        @Column(name = "title")
        private String title;
    }
}
