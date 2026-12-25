package com.bifos.assistant.runtime.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비밀 인자를 선언한 도구의 인자가 작업 기록과 실패한 인자에 모양만 남는지 본다. 값은 모두 지어낸 것이다. */
class DeclaredSecretArgumentsTest {
    private static final Set<String> DECLARED = Set.of("approvalNumber", "transactionNumber");


    @Test
    @DisplayName("작업 기록과 실패한 인자 모두 값의 종류와 상관없이 가리고 칸 이름과 배열의 모양만 남긴다")
    void keepsOnlyShape() {
        String args = """
            {"approvalNumber":"00112233","rows":[{"memo":"점심","amount":12000},[true,null]],"empty":[],"box":{},
             "text":"[{\\"approvalNumber\\":\\"00112233\\"}]"}""";
        String expected = "{\"approvalNumber\":\"[가림]\",\"rows\":[{\"memo\":\"[가림]\",\"amount\":\"[가림]\"},[\"[가림]\",\"[가림]\"]],"
            + "\"empty\":[],\"box\":{},\"text\":\"[가림]\"}";

        assertThat(ToolDetailRedactor.redactArguments(args, Set.of("memo"), DECLARED)).isEqualTo(expected);
        assertThat(ToolDetailRedactor.redactFailedArguments(args, "mcp__demo__submit", DECLARED)).isEqualTo(expected);
    }


    @Test
    @DisplayName("비밀 인자를 선언하지 않은 도구의 인자는 지금 규칙으로만 가려 값이 남는다")
    void keepsArgumentsWithoutDeclaration() {
        String args = "{\"memo\":\"점심\",\"password\":\"합성비밀\"}";
        String expected = "{\"memo\":\"점심\",\"password\":\"[가림]\"}";

        assertThat(ToolDetailRedactor.redactArguments(args, Set.of(), Set.of())).isEqualTo(expected);
        assertThat(ToolDetailRedactor.redactFailedArguments(args, "mcp__demo__submit", Set.of())).isEqualTo(expected);
    }


    @Test
    @DisplayName("칸 이름 자리에 긴 번호가 들어가면 이름도 가리고 순번은 남기며, 읽지 못한 인자는 통째로 가린다")
    void hidesNumberInName() {
        assertThat(DeclaredSecretArguments.shapeOnly("{\"00112233\":1}")).isEqualTo("{\"[가림]\":\"[가림]\"}");
        assertThat(DeclaredSecretArguments.shapeOnly("{\"no 0011-2233\":{\"a\":1}}")).isEqualTo("{\"[가림]\":{\"a\":\"[가림]\"}}");
        assertThat(DeclaredSecretArguments.shapeOnly("{\"rows[1024].memo\":1}")).isEqualTo("{\"rows[1024].memo\":\"[가림]\"}");
        for (String args : new String[] {"{\"approvalNumber\":\"0011", "00112233", "{\"a\":1} 00112233", ""}) {
            assertThat(DeclaredSecretArguments.shapeOnly(args)).as(args).isEqualTo("[가림]");
        }
        assertThat(ToolDetailRedactor.redactArguments(null, Set.of(), DECLARED)).isNull();
    }
}
