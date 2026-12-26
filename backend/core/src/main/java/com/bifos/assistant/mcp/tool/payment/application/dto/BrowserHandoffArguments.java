package com.bifos.assistant.mcp.tool.payment.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolBody;
import com.bifos.assistant.mcp.tool.payment.application.port.PaymentHandoffs;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * {@code browser_handoff} 의 인자다. {@code type} 마다 함께 줄 칸이 다르고, 받지 않는 칸은 {@code null} 이어도 거절하므로 받은 그대로 갖는다.
 *
 * @param body {@code _fos_ctx} 를 뗀 인자 전체
 */
@ToolBody("browser_handoff")
public record BrowserHandoffArguments(JsonNode body) {
    private static final Set<String> FIELDS = Set.of("type", "tab", "message", "reason", "stage", "order");


    /** @throws McpArgumentsRejected 함께 줄 수 없는 칸이 있거나 칸의 모양이 틀렸을 때 */
    public BrowserHandoffArguments {
        read(body);
    }


    public BrowserHandoff handoff() {
        return read(body);
    }


    private static BrowserHandoff read(JsonNode body) {
        PaymentFields.accept(FIELDS.containsAll(body.propertyNames()));
        HandoffType type = HandoffType.of(PaymentFields.text(body, "type")).orElseThrow(McpArgumentsRejected::new);
        String tab = PaymentFields.text(body, "tab");
        PaymentFields.accept(tab.length() <= PaymentFields.TEXT_MAX);
        return type == HandoffType.PAYMENT ? payment(body, tab) : screen(body, type, tab);
    }


    /** 주문서 요약({@code order})은 스키마에 없고 쓰지도 않지만, 옛 정의를 기억하는 모델이 보내면 모양만 보고 받는다. */
    private static BrowserHandoff payment(JsonNode body, String tab) {
        PaymentFields.accept(!body.has("message") && !body.has("reason"));
        var stage = PaymentFields.constant(PaymentHandoffs.Stage.class, body, "stage");
        PaymentFields.order(body.get("order"));
        return new BrowserHandoff.Payment(tab, stage);
    }


    private static BrowserHandoff screen(JsonNode body, HandoffType type, String tab) {
        PaymentFields.accept(!body.has("stage") && !body.has("order"));
        return new BrowserHandoff.Screen(type, tab, trimmed(body, "message"), trimmed(body, "reason"));
    }


    private static @Nullable String trimmed(JsonNode body, String name) {
        String value = PaymentFields.optionalText(body, name);
        return value == null ? null : value.strip();
    }


    /** 받은 글을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "BrowserHandoffArguments[]";
    }
}
