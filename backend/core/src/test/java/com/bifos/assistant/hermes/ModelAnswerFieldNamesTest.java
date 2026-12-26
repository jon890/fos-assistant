package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 모델이 JSON 으로 답하는 칸에 Hermes 가 비밀값으로 보는 이름이 없는지 본다(hermes/docs/contract/runs-api.md 의 「마지막 답의 비밀값을 가린다」). Hermes 는 마지막 답의
 * {@code "password": 4} 를 {@code "password": "***"} 로 바꿔 서버가 번호를 읽지 못한다. 실제 가리기 함수와의 대조는 {@code hermes/tests/contract/test_answer_redaction_contract.py} 가 한다.
 */
@DisplayName("모델이 답하는 JSON 의 칸 이름")
class ModelAnswerFieldNamesTest {

    /** {@code "이름":} 과 Java 글 안의 {@code \"이름\":} 이다. 삼항 연산은 콜론 앞에 빈칸이 있어 걸리지 않는다. */
    private static final Pattern FIELD = Pattern.compile("\\\\?\"([A-Za-z0-9_.-]{1,64})\\\\?\":");
    /** Hermes 가 값을 가리는 이름의 끝이다. 구분 기호를 빼고 소문자로 견준다. */
    private static final List<String> MASKED = List.of("password", "passwd", "secret", "token", "apikey", "privatekey", "accesskey", "credential",
        "credentials", "authorization", "bearer");


    @Test
    @DisplayName("지시문과 코드에 적힌 JSON 칸에 password, secret, token 처럼 Hermes 가 값을 가리는 이름이 없다")
    void noMaskedNames() throws IOException {
        Map<String, String> found = new TreeMap<>();
        for (String root : List.of("shared/src/main", "user/src/main", "core/src/main", "quality/src/main", "app/src/main")) {
            try (Stream<Path> files = Files.walk(Path.of(root))) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java") || path.toString().endsWith(".txt")).toList()) {
                    Matcher matcher = FIELD.matcher(Files.readString(file));
                    while (matcher.find()) {
                        found.putIfAbsent(matcher.group(1), file.toString());
                    }
                }
            }
        }

        assertThat(found).as("칸 이름을 뽑는 식이 로그인 판단의 답을 읽는다").containsKeys("passwordField", "stage", "verdict");
        assertThat(found.entrySet().stream().filter(entry -> masked(entry.getKey())).toList())
            .as("Hermes 가 이 칸의 값을 *** 로 바꾼다. 지시문과 읽는 코드에서 passwordField 처럼 다른 이름을 쓴다").isEmpty();
    }


    @Test
    @DisplayName("password, clientSecret, access_token 은 가려지는 이름으로, passwordField 와 inputTokens 는 아닌 이름으로 본다")
    void maskedNames() {
        assertThat(List.of("password", "clientSecret", "access_token", "API_KEY")).allMatch(ModelAnswerFieldNamesTest::masked);
        assertThat(List.of("passwordField", "inputTokens", "key", "code", "auto")).noneMatch(ModelAnswerFieldNamesTest::masked);
    }


    private static boolean masked(String name) {
        String plain = name.replaceAll("[_.-]", "").toLowerCase(Locale.ROOT);
        return MASKED.stream().anyMatch(plain::endsWith);
    }
}
