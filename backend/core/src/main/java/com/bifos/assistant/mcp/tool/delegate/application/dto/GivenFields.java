package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** 인자 전체를 받은 도구가 칸을 꺼낼 때 오류가 난 위치도 함께 기억한다. */
record GivenFields(JsonNode value, String location) {
    /** 일의 상한을 넘은 목록도 도구가 "더 크게 묶어" 로 거절할 수 있게 넉넉히 읽는다. */
    private static final int STEPS_MAX = 50;
    /** 질문, 칩, 답의 겉 상한이다. 도구는 자체 상한을 넘을 때 고칠 칸을 담아 거절한다. */
    static final int LIST_MAX = 20;
    private static final int PURCHASE_SITES_MAX = 5;


    static GivenFields body(JsonNode object) {
        return new GivenFields(object, "");
    }


    GivenFields field(String name) {
        return new GivenFields(value.path(name), location.isEmpty() ? name : location + "." + name);
    }


    GivenFields item(int index) {
        return new GivenFields(value.path(index), location + "[" + index + "]");
    }


    void only(Set<String> names) {
        accept(value.isObject(), "객체여야 합니다.");
        for (String name : value.propertyNames()) {
            if (!names.contains(name)) {
                throw McpArgumentsRejected.unknownField(location, name);
            }
        }
    }


    String text() {
        if (value.isMissingNode()) {
            throw McpArgumentsRejected.missingField(location);
        }
        accept(value.isString(), "문자열이어야 합니다.");
        return value.stringValue();
    }


    @Nullable
    String optionalText() {
        return present() ? text() : null;
    }


    @Nullable
    Long optionalLong() {
        return present() ? integer("정수여야 합니다.") : null;
    }


    long integer(String typeProblem) {
        accept(value.isIntegralNumber(), typeProblem);
        accept(value.canConvertToLong(), "숫자가 허용 범위를 벗어났습니다.");
        return value.longValue();
    }


    /** 없거나 {@code null} 이면 거짓이다. */
    boolean flag() {
        accept(!present() || value.isBoolean(), "참 또는 거짓이어야 합니다.");
        return present() && value.booleanValue();
    }


    /** 없거나 {@code null} 이면 빈 목록이다. */
    List<String> optionalTexts() {
        return present() ? texts() : List.of();
    }


    List<String> texts() {
        return list(0, LIST_MAX, GivenFields::text);
    }


    <T> List<T> steps(Function<GivenFields, T> step) {
        return field("steps").list(1, STEPS_MAX, step);
    }


    <T> List<T> list(int min, int max, Function<GivenFields, T> read) {
        if (value.isMissingNode()) {
            throw McpArgumentsRejected.missingField(location);
        }
        accept(value.isArray(), "목록이어야 합니다.");
        accept(value.size() >= min && value.size() <= max, "항목 수가 허용 범위를 벗어났습니다.");
        return IntStream.range(0, value.size()).mapToObj(index -> read.apply(item(index))).toList();
    }


    /** 칸을 준 {@code null} 은 받지 않는다. */
    @Nullable
    PurchaseScope purchaseScope() {
        GivenFields scopeField = field("purchase_scope");
        if (scopeField.value().isMissingNode()) {
            return null;
        }
        String given = scopeField.text();
        return Stream.of(PurchaseScope.values()).filter(scope -> scope.name().equals(given)).findFirst()
            .orElseThrow(() -> McpArgumentsRejected.invalidField(scopeField.location(), "도구 설명에 나온 값 중 하나여야 합니다."));
    }


    /** 안내에만 쓰는 값이라 모양이 틀려도 맡기기를 거절하지 않고 읽을 수 있는 글만 받는다. */
    List<String> purchaseSites() {
        return value.path("purchase_sites").valueStream().filter(JsonNode::isString).map(JsonNode::stringValue).filter(site -> !site.isBlank())
            .map(String::strip).limit(PURCHASE_SITES_MAX).toList();
    }


    /** 카드 맨 위에 보일 일 이름이다. 빈 글이면 없는 것으로 본다. */
    @Nullable
    String workTitle() {
        String title = field("title").optionalText();
        return title == null || title.isBlank() ? null : WorkStep.nameOf(title, WorkDelegations.NAME_MAX_CHARS);
    }


    boolean present() {
        return !value.isMissingNode() && !value.isNull();
    }


    void accept(boolean valid, String problem) {
        if (!valid) {
            throw McpArgumentsRejected.invalidField(location, problem);
        }
    }
}
