package com.bifos.assistant.runtime.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 플러그인이 비밀로 선언한 인자가 작업 기록과 실패한 인자의 가림에서 사라지는지 본다. 값은 모두 지어낸 것이다. */
class DeclaredSecretArgumentsTest {
    private static final Set<String> DECLARED = Set.of("approvalNumber", "transactionNumber");


    @Test
    @DisplayName("이름이 같은 칸을 맨 위와 배열, 객체 안에서 모두 가리고 값의 종류와 상관없이 표시만 남긴다")
    void masksEveryDepth() {
        String args = """
            {"approvalNumber":"00112233","rows":[{"memo":"점심","approvalNumber":44556677}],
             "box":{"in":[{"transactionNumber":["9988"]}]}}""";
        String expected = "{\"approvalNumber\":\"[가림]\",\"rows\":[{\"memo\":\"점심\",\"approvalNumber\":\"[가림]\"}],"
            + "\"box\":{\"in\":[{\"transactionNumber\":\"[가림]\"}]}}";

        assertThat(ToolDetailRedactor.redactArguments(args, Set.of(), DECLARED)).isEqualTo(expected);
    }


    @Test
    @DisplayName("실패한 호출은 값의 종류와 상관없이 모두 가리고 칸 이름과 배열의 모양만 남긴다")
    void failedCallKeepsOnlyShape() {
        String args = """
            {"approvalNumber":"00112233","rows":[{"memo":"점심","amount":12000},[true,null]],"empty":[],"box":{},
             "text":"[{\\"approvalNumber\\":\\"00112233\\"}]"}""";

        assertThat(ToolDetailRedactor.redactFailedArguments(args, "mcp__demo__submit", DECLARED)).isEqualTo(
            "{\"approvalNumber\":\"[가림]\",\"rows\":[{\"memo\":\"[가림]\",\"amount\":\"[가림]\"},[\"[가림]\",\"[가림]\"]],"
                + "\"empty\":[],\"box\":{},\"text\":\"[가림]\"}");
        assertThat(ToolDetailRedactor.redactFailedArguments("{\"memo\":\"점심\"}", "mcp__demo__submit", Set.of())).isEqualTo("{\"memo\":\"점심\"}");
    }


    @Test
    @DisplayName("실패한 호출의 칸 이름 자리에 번호가 들어가면 이름도 가리고 순번은 남기며, 읽지 못한 인자는 통째로 가린다")
    void failedCallHidesNumberInName() {
        assertThat(DeclaredSecretArguments.shapeOnly("{\"00112233\":1}")).isEqualTo("{\"[가림]\":\"[가림]\"}");
        assertThat(DeclaredSecretArguments.shapeOnly("{\"no 0011-2233\":{\"a\":1}}")).isEqualTo("{\"[가림]\":{\"a\":\"[가림]\"}}");
        assertThat(DeclaredSecretArguments.shapeOnly("{\"rows[1024].memo\":1}")).isEqualTo("{\"rows[1024].memo\":\"[가림]\"}");
        for (String args : new String[] {"{\"approvalNumber\":\"0011", "00112233", "{\"a\":1} 00112233"}) {
            assertThat(DeclaredSecretArguments.shapeOnly(args)).as(args).isEqualTo("[가림]");
        }
    }


    @Test
    @DisplayName("밑줄이나 대소문자가 다른 이름과 글로 넣은 JSON 안의 칸도 가린다")
    void masksMisspelledAndStringifiedArguments() {
        assertThat(DeclaredSecretArguments.mask("{\"approval_number\":\"00112233\"}", DECLARED)).isEqualTo("{\"approval_number\":\"[가림]\"}");
        assertThat(DeclaredSecretArguments.mask("{\"rows\":\"[{\\\"approvalNumber\\\":\\\"00112233\\\"}]\"}", DECLARED))
            .contains("approvalNumber", "[가림]").doesNotContain("00112233");
        assertThat(DeclaredSecretArguments.mask("{\"rows\":\"[{approvalNumber: 00112233\"}", DECLARED)).isEqualTo("{\"rows\":\"[가림]\"}");
    }


    @Test
    @DisplayName("이름과 값을 따로 담은 쌍과 두 칸 배열에서도 선언한 이름의 값을 가리고 다른 이름의 값은 둔다")
    void masksNameValuePairs() {
        for (String args : new String[] {
            "{\"rows\":[{\"name\":\"approvalNumber\",\"value\":\"00112233\"}]}",
            "{\"rows\":[{\"Key\":\"approval_number\",\"content\":{\"v\":\"00112233\"}}]}",
            "{\"rows\":[[\"approvalNumber\",\"00112233\"]]}"}) {
            assertThat(DeclaredSecretArguments.mask(args, DECLARED)).as(args).contains("[가림]").doesNotContain("00112233");
        }
        String other = "{\"rows\":[{\"name\":\"memo\",\"value\":\"점심\"},[\"memo\",\"저녁\"]]}";
        assertThat(DeclaredSecretArguments.mask(other, DECLARED)).isEqualTo(other);
    }


    @Test
    @DisplayName("JSON 으로 끝까지 읽지 못한 인자는 통째로 가린다")
    void masksUnreadableArguments() {
        for (String args : new String[] {"{\"approvalNumber\":\"0011", "00112233", "{\"a\":1} 00112233", ""}) {
            assertThat(DeclaredSecretArguments.mask(args, DECLARED)).as(args).isEqualTo("[가림]");
        }
    }


    @Test
    @DisplayName("선언이 없으면 받은 글을 그대로 두고, 선언이 있어도 다른 칸은 바꾸지 않는다")
    void keepsOtherArguments() {
        String args = "{ \"memo\" : \"점심\" }";

        assertThat(DeclaredSecretArguments.mask(args, Set.of())).isSameAs(args);
        assertThat(DeclaredSecretArguments.mask(null, DECLARED)).isNull();
        assertThat(DeclaredSecretArguments.mask("{\"memo\":\"[1, 2]\",\"n\":1}", DECLARED)).isEqualTo("{\"memo\":\"[1, 2]\",\"n\":1}");
    }
}
