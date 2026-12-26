package com.bifos.assistant.browser.login.domain;

import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 단계와 칸을 물은 답에 로그인 방법을 물은 답을 합친다(docs/features/browser/in-chat-login/flow.md 의 「로그인 방법 고르기」). 두 물음은 서로의 답을 모르므로,
 * 사람이 방법을 고르거나 앱에 코드를 옮길 화면이면 서버가 스스로 누를 단추와 다른 안내를 비운다. 어느 한쪽이라도 결제 화면이라고 하면 합친 답도 결제
 * 화면이고 서버가 누를 것을 남기지 않는다. 번호가 화면과 맞는지는 {@link LoginJudgmentReader} 가 확인한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginWaysAnswer {

    private static final List<String> WAYS = List.of("paymentScreen", "ways", "whyEasy", "appCode", "qr", "confirm");
    /** 결제, 탈퇴 단추가 있는 화면에는 코드와 QR 을 보이지 않으므로 이 쓰임은 남긴다. */
    private static final List<String> KEPT_USES = List.of("payment", "withdraw");


    /** 로그인 화면이 아니라는 답인가. */
    public static boolean notLogin(JsonNode base) {
        return base.path("login").isBoolean() && !base.path("login").asBoolean();
    }


    /** 두 답을 합친다. 둘 가운데 하나라도 JSON 객체가 아니면 단계와 칸의 답을 그대로 준다. 그러면 방법은 없는 것이 된다. */
    public static JsonNode merge(JsonNode base, JsonNode ways) {
        if (!base.isObject() || !ways.isObject()) {
            return base;
        }
        // 결제 화면인지 답하지 않았으면 결제 화면으로 본다
        if (base.path("paymentScreen").asBoolean(false) || !ways.path("paymentScreen").isBoolean() || ways.path("paymentScreen").asBoolean()) {
            return ((ObjectNode)base.deepCopy()).put("paymentScreen", true).putNull("auto").putNull("keep");
        }
        boolean waiting = ways.path("appCode").isObject() || ways.path("confirm").isObject();
        if (notLogin(base) && !waiting) {
            return base;
        }
        ObjectNode merged = (ObjectNode)base.deepCopy();
        WAYS.forEach(name -> merged.set(name, ways.path(name).isMissingNode() ? merged.nullNode() : ways.path(name)));
        if (!waiting && !ways.path("qr").isInt() && ways.path("ways").size() < 2) {
            return merged;
        }
        List.of("guide", "remainingSeconds", "expired").stream().filter(name -> !ways.path(name).isMissingNode()).forEach(name -> merged.set(name, ways.path(name)));
        List.of("auto", "title", "method", "message", "resend", "code").forEach(merged::putNull);
        merged.putArray("codeRequests");
        ArrayNode kept = merged.putArray("buttons");
        base.path("buttons").forEach(button -> {
            if (KEPT_USES.contains(button.path("use").asString(""))) {
                kept.add(button);
            }
        });
        if (notLogin(base)) {
            // 승인이 끝났다고 알려도 코드나 눌러야 할 확인 단추가 남았으면 로그인은 아직 끝나지 않았다
            merged.put("login", true).put("done", false).put("moving", false);
        }
        // 막힌 화면, 동의, 보안문자는 방법을 고르기 전에 사람이 할 일이라 그 단계를 둔다
        if (!base.path("blocked").asBoolean(false) && !base.path("consent").isObject() && !base.path("captcha").isObject()) {
            boolean fields = base.path("username").isInt() || base.path("passwordField").isInt();
            merged.put("stage", fields && !base.path("secondPasswordScreen").asBoolean(false) ? "credentials" : "approval");
        }
        return merged;
    }
}
