package com.bifos.assistant.mcp.tool.payment.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.payment.application.port.PaymentHandoffs;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** 비서가 화면에서 읽어 보낸 주문의 칸을 하나씩 꺼내는 법이다. 모양이 다르면 모두 {@link McpArgumentsRejected} 다. 빈 글은 보이지 않은 값으로 보고, 나머지 글은 다듬지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PaymentFields {
    /** 모델이 화면에서 읽은 글의 길이 상한이다. */
    static final int TEXT_MAX = 200;
    private static final int OPTIONS_MAX = 10;
    /** 금액과 수량의 상한이다. */
    private static final long COUNT_MAX = Integer.MAX_VALUE * 1000L;
    private static final Set<String> ORDER_FIELDS = Set.of("siteName", "product", "options", "quantity", "amountKrw", "differentOrder");


    /**
     * 주문서 요약이다. 없으면 null 이다.
     *
     * @throws McpArgumentsRejected 모르는 칸이 있거나 칸의 모양이 틀렸을 때
     */
    public static PaymentHandoffs.@Nullable Order order(@Nullable JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        accept(node.isObject() && ORDER_FIELDS.containsAll(node.propertyNames()));
        accept(!node.has("differentOrder") || node.get("differentOrder").isBoolean());
        return new PaymentHandoffs.Order(optionalText(node, "siteName"), optionalText(node, "product"), options(node, true), quantity(node), amount(node),
            node.path("differentOrder").asBoolean(false));
    }


    static void accept(boolean accepted) {
        if (!accepted) {
            throw new McpArgumentsRejected();
        }
    }


    static String text(JsonNode node, String name) {
        JsonNode value = node.get(name);
        accept(value != null && value.isString());
        return value.stringValue();
    }


    static @Nullable String optionalText(JsonNode node, String name) {
        accept(shortText(node, name));
        return present(node, name) && !node.get(name).stringValue().isBlank() ? node.get(name).stringValue() : null;
    }


    /** 없거나 {@code null} 이거나 길이 상한 안의 글인가. */
    static boolean shortText(JsonNode node, String name) {
        return !present(node, name) || node.get(name).isString() && node.get(name).stringValue().length() <= TEXT_MAX;
    }


    static <E extends Enum<E>> E constant(Class<E> type, JsonNode node, String name) {
        String given = text(node, name);
        return Arrays.stream(type.getEnumConstants()).filter(value -> value.name().equals(given)).findFirst().orElseThrow(McpArgumentsRejected::new);
    }


    static @Nullable Long amount(JsonNode node) {
        return count(node, "amountKrw", 0);
    }


    /** 정수 범위를 넘는 수량은 보이지 않은 것으로 둔다. */
    static @Nullable Integer quantity(JsonNode node) {
        Long value = count(node, "quantity", 1);
        return value == null || value > Integer.MAX_VALUE ? null : Integer.valueOf(value.intValue());
    }


    /**
     * 빠졌거나 {@code null} 이면 보이지 않은 옵션이라 null 이다. 빈 배열(옵션 없음)과 구분한다.
     *
     * @param blankAllowed 빈 옵션 이름을 받는가
     */
    static @Nullable List<String> options(JsonNode node, boolean blankAllowed) {
        if (!present(node, "options")) {
            return null;
        }
        JsonNode options = node.get("options");
        accept(options.isArray() && options.size() <= OPTIONS_MAX);
        return options.valueStream().map(option -> {
            accept(option.isString() && option.stringValue().length() <= TEXT_MAX && (blankAllowed || !option.stringValue().isBlank()));
            return option.stringValue();
        }).toList();
    }


    static boolean present(JsonNode node, String name) {
        return node.hasNonNull(name);
    }


    private static @Nullable Long count(JsonNode node, String name, long minimum) {
        if (!present(node, name)) {
            return null;
        }
        JsonNode value = node.get(name);
        accept(value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= minimum && value.longValue() <= COUNT_MAX);
        return value.longValue();
    }
}
