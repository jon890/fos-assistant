package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** 인자 전체를 {@code JsonNode} 로 받은 도구가 칸 하나씩 꺼내는 법이다. 모양이 다르면 모두 {@link McpArgumentsRejected} 다. 글은 다듬지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class GivenFields {
    /** 받는 단계 수의 겉 상한이다. 일의 상한(8개)을 넘는 목록은 도구가 "더 크게 묶어" 로 거절하도록 여기서는 넉넉히 받는다. */
    private static final int STEPS_MAX = 50;
    /** 받는 질문, 칩, 답 수의 겉 상한이다. 상한을 넘는 목록은 도구가 고칠 칸을 담아 거절한다. */
    static final int LIST_MAX = 20;
    /** 단계 하나의 {@code purchase_sites} 에서 읽는 사이트 수다. */
    private static final int PURCHASE_SITES_MAX = 5;


    static void only(JsonNode object, Set<String> names) {
        accept(object.isObject() && names.containsAll(object.propertyNames()));
    }


    static String text(JsonNode object, String name) {
        JsonNode value = object.get(name);
        accept(value != null && value.isString());
        return value.stringValue();
    }


    static @Nullable String optionalText(JsonNode object, String name) {
        return present(object, name) ? text(object, name) : null;
    }


    static @Nullable Long optionalLong(JsonNode object, String name) {
        return present(object, name) ? integer(object.get(name)) : null;
    }


    static long integer(JsonNode value) {
        accept(value.isIntegralNumber() && value.canConvertToLong());
        return value.longValue();
    }


    /** 없거나 {@code null} 이면 거짓이다. */
    static boolean flag(JsonNode object, String name) {
        accept(!present(object, name) || object.get(name).isBoolean());
        return present(object, name) && object.get(name).booleanValue();
    }


    /** 없거나 {@code null} 이면 빈 목록이다. */
    static List<String> texts(JsonNode object, String name) {
        return present(object, name) ? texts(object.get(name)) : List.of();
    }


    static List<String> texts(JsonNode items) {
        accept(items.isArray() && items.size() <= LIST_MAX && items.valueStream().allMatch(JsonNode::isString));
        return items.valueStream().map(JsonNode::stringValue).toList();
    }


    static <T> List<T> steps(JsonNode object, Function<JsonNode, T> step) {
        JsonNode steps = object.path("steps");
        accept(steps.isArray() && !steps.isEmpty() && steps.size() <= STEPS_MAX);
        return steps.valueStream().map(step).toList();
    }


    /** 칸을 준 {@code null} 은 받지 않는다. */
    static @Nullable PurchaseScope purchaseScope(JsonNode step) {
        if (!step.has("purchase_scope")) {
            return null;
        }
        String given = text(step, "purchase_scope");
        return Stream.of(PurchaseScope.values()).filter(scope -> scope.name().equals(given)).findFirst().orElseThrow(McpArgumentsRejected::new);
    }


    /** 사용자가 말한 구매 사이트다. 안내에만 쓰는 값이라 모양이 틀려도 맡기기를 거절하지 않고 읽을 수 있는 글만 상한까지 받는다. */
    static List<String> purchaseSites(JsonNode step) {
        return step.path("purchase_sites").valueStream().filter(JsonNode::isString).map(JsonNode::stringValue).filter(site -> !site.isBlank())
            .map(String::strip).limit(PURCHASE_SITES_MAX).toList();
    }


    /** 카드 맨 위에 보일 일 이름이다. 빈 글이면 없는 것으로 본다. */
    static @Nullable String workTitle(JsonNode object) {
        String title = optionalText(object, "title");
        return title == null || title.isBlank() ? null : WorkStep.nameOf(title, WorkDelegations.NAME_MAX_CHARS);
    }


    static boolean present(JsonNode object, String name) {
        return object.hasNonNull(name);
    }


    static void accept(boolean valid) {
        if (!valid) {
            throw new McpArgumentsRejected();
        }
    }
}
