package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("단계의 답과 로그인 방법의 답 합치기")
class LoginWaysAnswerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CODE = "'appCode': {'texts': [4], 'refresh': 9}, 'guide': [5], 'remainingSeconds': 170, 'expired': false";


    private static JsonNode json(String text) {
        return JSON.readTree(text.replace('\'', '"'));
    }


    private static JsonNode merge(String base, String ways) {
        return LoginWaysAnswer.merge(json(base), json(ways));
    }


    @Test
    @DisplayName("아이디와 비밀번호만 있는 화면이면 단계의 답이 고른 단추와 안내를 그대로 둔다")
    void keepsBaseWithoutWays() {
        JsonNode merged = merge("{'login': true, 'stage': 'credentials', 'username': 1, 'auto': 3, 'message': '안내', 'guide': [1]}",
            "{'paymentScreen': false, 'ways': [], 'appCode': null, 'qr': null, 'confirm': null, 'guide': []}");

        assertThat(merged.path("auto").asInt()).isEqualTo(3);
        assertThat(merged.path("message").asString()).isEqualTo("안내");
        assertThat(merged.path("guide")).isEqualTo(json("[1]"));
        assertThat(merged.path("stage").asString()).isEqualTo("credentials");
    }


    @Test
    @DisplayName("코드가 보이는 화면이면 서버가 스스로 누를 단추와 다른 단추를 비우고 결제와 탈퇴 단추의 표시만 남기며, 안내와 남은 시간은 방법의 답을 쓴다")
    void codeClearsAutoAndButtons() {
        JsonNode merged = merge("{'login': true, 'stage': 'human', 'auto': 3, 'resend': 9, 'code': 2, 'message': '화면을 봐 주세요', 'guide': [1], 'codeRequests': [{'n': 9}],"
            + "'buttons': [{'n': 6, 'use': 'other'}, {'n': 7, 'use': 'payment'}, {'n': 8, 'use': 'withdraw'}]}", "{'paymentScreen': false, 'ways': [], " + CODE + "}");

        assertThat(merged.path("stage").asString()).isEqualTo("approval");
        assertThat(merged.path("auto").isNull()).isTrue();
        assertThat(merged.path("resend").isNull()).isTrue();
        assertThat(merged.path("code").isNull()).isTrue();
        assertThat(merged.path("message").isNull()).isTrue();
        assertThat(merged.path("codeRequests")).isEmpty();
        assertThat(merged.path("buttons")).isEqualTo(json("[{'n': 7, 'use': 'payment'}, {'n': 8, 'use': 'withdraw'}]"));
        assertThat(merged.path("guide")).isEqualTo(json("[5]"));
        assertThat(merged.path("remainingSeconds").asInt()).isEqualTo(170);
    }


    @Test
    @DisplayName("아이디 칸과 코드가 함께 있으면 값을 넣는 단계이고, 2차 비밀번호 창이면 앱 승인을 기다리는 단계다")
    void stageFollowsFields() {
        String fields = "{'login': true, 'stage': 'approval', 'username': 1, 'passwordField': 2, 'secondPasswordScreen': %s}";
        String ways = "{'paymentScreen': false, 'ways': [], " + CODE + "}";

        assertThat(merge(fields.formatted("false"), ways).path("stage").asString()).isEqualTo("credentials");
        assertThat(merge(fields.formatted("true"), ways).path("stage").asString()).isEqualTo("approval");
    }


    @Test
    @DisplayName("막힌 화면, 약관 동의, 보안문자가 있으면 사람이 먼저 할 일이라 그 단계를 바꾸지 않는다")
    void keepsHumanStages() {
        String ways = "{'paymentScreen': false, 'ways': [], " + CODE + "}";

        assertThat(merge("{'login': true, 'stage': 'human', 'blocked': true}", ways).path("stage").asString()).isEqualTo("human");
        assertThat(merge("{'login': true, 'stage': 'consent', 'consent': {'agree': 1}}", ways).path("stage").asString()).isEqualTo("consent");
        assertThat(merge("{'login': true, 'stage': 'captcha', 'captcha': {'image': 1}}", ways).path("stage").asString()).isEqualTo("captcha");
    }


    @Test
    @DisplayName("단계의 답이나 방법의 답 가운데 하나라도 결제 화면이라고 하거나 방법의 답에 결제 화면인지가 없으면, 합친 답도 결제 화면이고 스스로 누를 단추와 코드가 없다")
    void paymentInEitherAnswerPressesNothing() {
        String press = "{'login': true, 'stage': 'credentials', 'buttons': [{'n': 3, 'use': 'continue'}], 'auto': 3, 'keep': 4%s}";
        String clear = "{'paymentScreen': false, 'ways': [], " + CODE + "}";

        for (JsonNode merged : List.of(merge(press.formatted(""), clear.replace("false, 'ways'", "true, 'ways'")), merge(press.formatted(""), "{" + CODE + "}"),
            merge(press.formatted(", 'paymentScreen': true"), clear))) {
            assertThat(merged.path("paymentScreen").asBoolean()).isTrue();
            assertThat(merged.path("auto").isNull()).isTrue();
            assertThat(merged.path("keep").isNull()).isTrue();
            assertThat(merged.has("appCode")).isFalse();
        }
    }


    @Test
    @DisplayName("단계의 답이 끝난 로그인이라고 해도 앱에 넣을 코드나 눌러야 할 확인 단추가 남았으면 아직 끝나지 않은 로그인으로 둔다")
    void waitingConfirmIsNotDone() {
        String done = "{'login': false, 'done': true, 'moving': true}";
        JsonNode merged = merge(done, "{'paymentScreen': false, 'ways': [], 'appCode': null, 'confirm': {'n': 3, 'ready': true}}");

        assertThat(merged.path("login").asBoolean()).isTrue();
        assertThat(merged.path("done").asBoolean()).isFalse();
        assertThat(merged.path("moving").asBoolean()).isFalse();
        assertThat(merged.path("stage").asString()).isEqualTo("approval");
        assertThat(merge(done, "{'paymentScreen': false, 'ways': [], 'qr': 4}")).as("앱을 내려받는 QR 일 수 있어 QR 만으로는 바꾸지 않는다").isEqualTo(json(done));
    }


    @Test
    @DisplayName("두 답 가운데 하나라도 JSON 객체가 아니면 단계의 답을 그대로 돌려준다")
    void brokenAnswerKeepsBase() {
        JsonNode base = json("{'login': true, 'stage': 'credentials'}");

        assertThat(LoginWaysAnswer.merge(base, json("[]"))).isEqualTo(base);
        assertThat(LoginWaysAnswer.merge(json("[]"), json("{'paymentScreen': false}"))).isEqualTo(json("[]"));
    }
}
