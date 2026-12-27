package com.bifos.assistant.runtime.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ArgumentNamesTest {
    private static final Set<String> DECLARED = Set.of("steps", "money", "tab_id");


    @Test
    @DisplayName("선언한 칸의 이름만 남기고, 값과 안쪽 칸, 이름 자리에 온 메일, 전화번호, 영어 소문자 낱말은 글로 남기지 않으며, plugin 이 붙인 칸은 세지 않는다")
    void keepsOnlyDeclaredNames() {
        String args = """
            {"steps":[{"kind":"type","ref":7,"text":"합성비밀-1!"}],"money":"mina.han@example.com","tab_id":"T-481516",
             "01000005821":true,"mina.han@example.com":1,"Hanbit-Pass1":null,"hanbitpass":1,"text":2,"_fos_ctx":{"sig":"합성서명"}}
            """;

        assertThat(ArgumentNames.withheld(args, DECLARED)).isEqualTo(ToolDetailRedactor.WITHHELD_ARGUMENTS_HIDDEN + " 칸: steps, money, tab_id 모르는 칸 5개");
    }


    @Test
    @DisplayName("인자가 객체가 아니거나 깨졌거나 너무 길면 가린 까닭만 남기고, 빈 객체면 칸이 없다고 남긴다")
    void keepsReasonOnlyWhenArgumentsAreNotAnObject() {
        for (String args : List.of("[\"합성비밀-1!\"]", "\"합성비밀-1!\"", "{\"money\":\"합성비밀-1!", "{\"money\":\"" + "가".repeat(70_000) + "\"}")) {
            assertThat(ArgumentNames.withheld(args, DECLARED)).isEqualTo(ToolDetailRedactor.WITHHELD_ARGUMENTS_HIDDEN);
        }
        assertThat(ArgumentNames.withheld("{}", DECLARED)).isEqualTo(ToolDetailRedactor.WITHHELD_ARGUMENTS_HIDDEN + " 칸: 없음");
        assertThat(ArgumentNames.withheld(" ", DECLARED)).isNull();
    }
}
