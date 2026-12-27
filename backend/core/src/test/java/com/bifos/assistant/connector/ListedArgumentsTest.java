package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.connection.domain.ListedArguments;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 대상 이름과 번호가 든 인자를 나누는 규칙을 본다. */
class ListedArgumentsTest {
    private static final ListedArguments MAIL = new ListedArguments(Set.of("subjects"), Set.of("ids"));


    @Test
    @DisplayName("이름은 줄마다, 번호는 쉼표와 빈칸으로 나누고 다른 칸과 이미 배열인 칸은 그대로 둔다")
    void splitsDeclaredArgumentsOnly() {
        assertThat(MAIL.split("{\"subjects\":\" 할인, 오늘만\\n\\n소식\",\"ids\":\"a-1, b-2,\",\"note\":\"x,y\"}"))
            .isEqualTo("{\"subjects\":[\"할인, 오늘만\",\"소식\"],\"ids\":[\"a-1\",\"b-2\"],\"note\":\"x,y\"}");
        assertThat(MAIL.split("{\"ids\":[\"a,b\"]}")).isEqualTo("{\"ids\":[\"a,b\"]}");
        assertThat(MAIL.split(null)).isNull();
        assertThat(ListedArguments.ids(null, "ids")).isEmpty();
        assertThat(MAIL.split("not json")).isEqualTo("not json");
        assertThat(ListedArguments.NONE.split("{\"ids\":\"a,b\"}")).isEqualTo("{\"ids\":\"a,b\"}");
    }


    @Test
    @DisplayName("비밀값처럼 보이는 이름 하나만 가리고 나머지 이름과 번호는 남긴다")
    void hidesOneNameWithoutHidingOthers() {
        String split = MAIL.split("{\"subjects\":\"소식\\npassword=hunter2-secret\",\"ids\":\"18c2f0a9b7d6e5f4,m-2\"}");

        String kept = ToolDetailRedactor.redactArguments(split, MAIL.ids(), Set.of());

        assertThat(kept).doesNotContain("hunter2-secret");
        assertThat(ListedArguments.names(kept, "subjects")).hasSize(2).first().isEqualTo("소식");
        assertThat(ListedArguments.names(kept, "subjects").getLast()).contains("[가림]");
        assertThat(ListedArguments.ids(kept, "ids")).contains(List.of("18c2f0a9b7d6e5f4", "m-2"));
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "{\"subjects\":\"소식\\npassword:\\nhunter2-secret\"}",
        "{\"subjects\":\"소식\\nAuthorization:\\nBasic hunter2-secret\"}",
        "{\"subjects\":\"소식\\nBearer\\nhunter2-secret\"}",
        "{\"ids\":\"m-1,password: hunter2-secret\"}",
        "{\"ids\":\"Bearer hunter2-secret\"}",
        "{\"ids\":\"m-1,password:\\u00a0hunter2-secret\"}"})
    @DisplayName("이름과 값이 줄이나 쉼표, 빈칸에 걸쳐 나뉜 비밀값도 가린다")
    void hidesSecretsAcrossSeparators(String args) {
        String kept = ToolDetailRedactor.redactArguments(MAIL.split(args), MAIL.ids(), Set.of());

        assertThat(kept).doesNotContain("hunter2").contains("[가림]");
        if (args.contains("subjects")) {
            assertThat(ListedArguments.names(kept, "subjects")).first().isEqualTo("소식");
        }
    }


    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "소식/token: [만료 알림] 확인/할인 | 소식/token: [가림]/할인",
        "소식/password:/[광고] 할인/안내 | 소식/password:/[가림]/안내",
        "소식/password:/{/a: hunter2/}/안내 | 소식/password:/[가림]/안내",
        "소식/token: [만료/[광고] 할인/안내 | 소식/token: [가림]/[광고] 할인/안내",
        "token: [하나]/소식/password:/hunter2 | token: [가림]/소식/password:/[가림]"})
    @DisplayName("비밀 이름 뒤에 괄호로 시작하는 값이 와도 그 값의 줄만 가리고 다른 이름은 남긴다")
    void hidesOnlyLinesOfStructuredSecret(String lines, String expected) {
        String kept = ToolDetailRedactor.redactArguments(MAIL.split("{\"subjects\":\"" + lines.replace("/", "\\n") + "\"}"), MAIL.ids(), Set.of());

        assertThat(ListedArguments.names(kept, "subjects")).containsExactly(expected.split("/"));
    }


    @ParameterizedTest
    @ValueSource(strings = {"\\u2028", "\\u2029", "\\u0085", "\\r\\n"})
    @DisplayName("줄바꿈이 특수 문자여도 괄호로 시작하는 비밀값의 줄만 가린다")
    void hidesOnlyOneLineDespiteSpecialLineBreaks(String line) {
        String kept = ToolDetailRedactor.redactArguments(
            MAIL.split("{\"subjects\":\"소식" + line + "token: [만료]" + line + "할인\"}"), MAIL.ids(), Set.of());

        assertThat(ListedArguments.names(kept, "subjects")).containsExactly("소식", "token: [가림]", "할인");
    }


    @Test
    @DisplayName("번호에 붙은 특수 공백과 보이지 않는 문자는 떼고 읽고, 번호가 아닌 글자가 섞이면 읽지 못한 것이다")
    void readsIdsDespiteSpecialSpaces() {
        for (String space : List.of("\\u00a0", "\\u3000", "\\u2003", "\\u200b", "\\ufeff", "\\u2028", "\\t")) {
            assertThat(ListedArguments.ids("{\"ids\":\"" + space + "m-1" + space + ",m-2\"}", "ids")).as(space).contains(List.of("m-1", "m-2"));
            assertThat(ListedArguments.ids("{\"ids\":[\"m-1" + space + "\"]}", "ids")).as(space).contains(List.of("m-1"));
        }
        for (String odd : List.of("m\\u20101", "\\\"m-1\\\"", "m-1;m-2", "ｍ-1", "[가림]")) {
            assertThat(ListedArguments.ids("{\"ids\":\"" + odd + "\"}", "ids")).as(odd).isEmpty();
        }
        assertThat(ListedArguments.ids("{\"ids\":[\"m-1,m-2\"]}", "ids")).as("배열 한 칸에 든 여러 번호").isEmpty();
    }


    @Test
    @DisplayName("번호 칸이 없거나 비었거나 글과 정수가 아닌 값이 섞이면 읽지 못한 것이다")
    void unreadableIdsAreEmpty() {
        for (String args : List.of("{}", "{\"ids\":\" , \"}", "{\"ids\":[]}", "{\"ids\":[\"a\",{\"id\":\"b\"}]}", "{\"ids\":{}}", "broken")) {
            assertThat(ListedArguments.ids(args, "ids")).as(args).isEmpty();
        }
        for (String unread : List.of("{\"ids\":\"[가림]\"}", "{\"ids\":{}}", "[]", "broken")) {
            assertThat(ListedArguments.namesNoTarget(unread, "ids")).as("비어 있는 것이 아니라 읽지 못했다: " + unread).isFalse();
        }
        assertThat(ListedArguments.namesNoTarget(null, "ids")).isFalse();
        assertThat(ListedArguments.ids("{\"ids\":[12,\"a\"]}", "ids")).contains(List.of("12", "a"));
    }
}
