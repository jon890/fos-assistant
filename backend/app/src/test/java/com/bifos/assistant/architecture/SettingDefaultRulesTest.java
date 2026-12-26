package com.bifos.assistant.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.architecture.SettingDefaultRules.Violation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 설정의 기본값이 코드에 다시 들어오는지 본다. */
@Tag("architecture")
class SettingDefaultRulesTest {

    /** 아직 옮기지 않은 타입과 남은 기본값의 상한이다. 옮기면 줄이고, 늘리지 않는다. */
    private static final Map<String, Long> REMAINING = Map.of(
        "DelegationProperties", 13L,
        "SubtaskReportProperties", 8L,
        "ProactiveCheckProperties", 7L,
        "MemoryOrganizeProperties", 1L,
        "TurnCancellation", 1L);

    @TempDir
    Path temporary;


    @Test
    @DisplayName("운영 소스의 설정 기본값은 아직 옮기지 않은 타입에만 정한 수 이하로 남아 있다")
    void productionKeepsDefaultsInApplicationYml() throws Exception {
        var sources = new ArrayList<Path>();
        for (String root : List.of("shared/src/main/java", "user/src/main/java", "core/src/main/java", "quality/src/main/java", "admin/src/main/java",
            "app/src/main/java")) {
            try (var files = Files.walk(Path.of(root))) {
                files.filter(file -> file.toString().endsWith(".java")).forEach(sources::add);
            }
        }
        sources.sort(Comparator.comparing(Path::toString));
        var violations = SettingDefaultRules.violations(sources);

        assertThat(violations.stream().filter(violation -> !REMAINING.containsKey(violation.owner())).map(Violation::detail)).isEmpty();
        assertThat(violations.stream().collect(Collectors.groupingBy(Violation::owner, Collectors.counting())))
            .allSatisfy((owner, count) -> assertThat(count).as(owner).isLessThanOrEqualTo(REMAINING.getOrDefault(owner, 0L)));
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "size = size == null ? 5 : size;",
        "if (size == null) { size = 5; }",
        "size = size == null ? DEFAULT_SIZE : size;",
        "size = orDefault(size, 5);",
        "size = fallback(size);",
        "size = viaLocal(size);",
        "enabled = enabled == null || enabled;",
        "enabled = enabled != null && enabled;",
        "enabled = Boolean.TRUE.equals(enabled);",
        "wait = wait == null ? Duration.ofSeconds(5) : wait;",
        "wait = wait == null ? Duration.ZERO : wait;",
        "hosts = hosts == null ? List.of() : List.copyOf(hosts);",
        "Integer other = size == null ? 5 : size; size = other;"
    })
    @DisplayName("생성자가 빠진 칸을 코드의 값으로 채우면 거절한다")
    void rejectsConstructorDefaults(String statement) throws Exception {
        assertThat(check(settings("Integer size, Boolean enabled, Duration wait, List<String> hosts", statement)))
            .singleElement().satisfies(violation -> {
                assertThat(violation.owner()).isEqualTo("SampleProperties");
                assertThat(violation.detail()).contains("rule-24", "application.yml");
            });
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "name = name == null ? null : name.strip();",
        "name = strip(name);",
        "hosts = hosts == null ? null : List.copyOf(hosts);",
        "limits = limits == null ? Map.of() : Map.copyOf(limits);",
        "if (longer.compareTo(wait) < 0) { longer = wait; }",
        "if (size != null && size < 1) { throw new IllegalStateException(\"size must be at least 1\"); }",
        "if (name.isBlank()) { name = null; }"
    })
    @DisplayName("칸을 다듬는 정리와 칸 사이의 조건, 값 검사는 허용한다")
    void acceptsCleanupAndChecks(String statement) throws Exception {
        assertThat(check(settings(
            "String name, Integer size, Duration wait, Duration longer, List<String> hosts, Map<String, Duration> limits", statement))).isEmpty();
    }


    @Test
    @DisplayName("DefaultValue 와 짧은 생성자, 기본값을 채워 만드는 static 메서드, 칸의 초기값, 중첩한 값의 기본값을 거절한다")
    void rejectsOtherDefaults() throws Exception {
        assertThat(check(settings("@DefaultValue(\"5\") int size", ""))).hasSize(1);
        assertThat(check(IMPORTS + "@ConfigurationProperties(\"sample\") record SampleProperties(int size, int max) {"
            + " SampleProperties(int size) { this(size, 5); } }")).hasSize(1);
        assertThat(check(IMPORTS + "@ConfigurationProperties(\"sample\") record SampleProperties(int size) {"
            + " static SampleProperties defaults() { return new SampleProperties(5); } }")).hasSize(1);
        assertThat(check(IMPORTS + "@ConfigurationProperties(\"sample\") class SampleProperties { private int size = 5; }")).hasSize(1);
        assertThat(check(IMPORTS + "@ConfigurationProperties(\"sample\") record SampleProperties(Inner inner) {"
            + " record Inner(String model) { Inner { model = model == null ? \"unknown\" : model; } } }"))
                .extracting(Violation::owner).containsExactly("Inner");
    }


    @Test
    @DisplayName("Value 의 기본값은 거절하고 이름만 적은 Value 와 설정이 아닌 타입의 대입은 허용한다")
    void checksValuePlaceholders() throws Exception {
        assertThat(check(IMPORTS + "class Sample { Sample(@Value(\"${sample.wait:5s}\") Duration wait) {} }"))
            .extracting(Violation::owner).containsExactly("Sample");
        assertThat(check(IMPORTS + "class Sample { Sample(@Value(\"${sample.wait:}\") Duration wait) {} }")).hasSize(1);
        assertThat(check(IMPORTS + "class Sample { int size; Sample(@Value(\"${sample.wait}\") Duration wait) { size = 5; } }")).isEmpty();
    }


    private static final String IMPORTS = """
        import java.time.Duration;
        import java.util.List;
        import java.util.Map;
        import org.springframework.beans.factory.annotation.Value;
        import org.springframework.boot.context.properties.ConfigurationProperties;
        import org.springframework.boot.context.properties.bind.DefaultValue;
        """;


    private static String settings(String components, String statement) {
        return IMPORTS + """
            @ConfigurationProperties("sample")
            record SampleProperties(%s) {
                static final int DEFAULT_SIZE = 5;
                SampleProperties { %s }
                static Integer orDefault(Integer value, int other) { return value == null ? other : value; }
                static Integer fallback(Integer value) { return value == null ? DEFAULT_SIZE : value; }
                static Integer viaLocal(Integer value) { Integer result = value == null ? 5 : value; return result; }
                static String strip(String value) { return value == null ? null : value.strip(); }
            }
            """.formatted(components, statement);
    }


    private List<Violation> check(String source) throws Exception {
        Path file = temporary.resolve("Sample.java");
        Files.writeString(file, source);
        return SettingDefaultRules.violations(List.of(file));
    }
}
