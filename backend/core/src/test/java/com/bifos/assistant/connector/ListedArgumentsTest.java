package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.connection.domain.ListedArguments;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
        assertThat(ListedArguments.names(kept, "subjects").getLast()).matches(ToolDetailRedactor::hasHidden);
        assertThat(ListedArguments.ids(kept, "ids")).contains(List.of("18c2f0a9b7d6e5f4", "m-2"));
    }


    @Test
    @DisplayName("번호 칸이 없거나 비었거나 글과 정수가 아닌 값이 섞이면 읽지 못한 것이다")
    void unreadableIdsAreEmpty() {
        for (String args : List.of("{}", "{\"ids\":\" , \"}", "{\"ids\":[]}", "{\"ids\":[\"a\",{\"id\":\"b\"}]}", "{\"ids\":{}}", "broken")) {
            assertThat(ListedArguments.ids(args, "ids")).as(args).isEmpty();
        }
        assertThat(ListedArguments.ids("{\"ids\":[12,\"a\"]}", "ids")).contains(List.of("12", "a"));
    }
}
