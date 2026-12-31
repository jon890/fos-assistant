package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import org.jspecify.annotations.Nullable;

/**
 * 부모 모델이 자유 지시 task 에 덧붙이는 보조 브리프다. 참조 번호나 권한을 받는 계약이 아니며, 목표·제약·멈춤·산출물은 모델이 판단할 글이다.
 * 원문을 저장하는 기존 지시의 경계를 따르되 알려진 개인 식별 값과 비밀값은 가리고, 필수 칸은 없다.
 */
public record DelegationBrief(
    @ToolField(value = "이번 일의 목표다.", minLength = 1, maxLength = MAX_CHARS, nulls = ToolField.Nulls.REJECTED) @Nullable String goal,
    @ToolField(value = "이번 일에 이미 정해진 제약과 하지 않을 일이다.", minLength = 1, maxLength = MAX_CHARS, nulls = ToolField.Nulls.REJECTED) @Nullable String constraints,
    @ToolField(value = "더 진행하지 말고 판단하거나 알릴 조건이다.", name = "stop_conditions", minLength = 1, maxLength = MAX_CHARS, nulls = ToolField.Nulls.REJECTED) @Nullable String stopConditions,
    @ToolField(value = "기대하는 산출물과 결과의 형태다.", name = "expected_result", minLength = 1, maxLength = MAX_CHARS, nulls = ToolField.Nulls.REJECTED) @Nullable String expectedResult) {


    static final int MAX_CHARS = 512;

    public DelegationBrief {
        goal = clean(goal);
        constraints = clean(constraints);
        stopConditions = clean(stopConditions);
        expectedResult = clean(expectedResult);
    }


    /** 저장하기 전에 값 모양으로 아는 개인 정보와 비밀값을 가린다. 빈 브리프는 원래 지시를 전혀 바꾸지 않는다. */
    public String prefix() {
        StringBuilder body = new StringBuilder();
        add(body, "목표", goal);
        add(body, "제약", constraints);
        add(body, "멈춤 조건", stopConditions);
        add(body, "기대 결과", expectedResult);
        if (body.isEmpty()) {
            return "";
        }
        return "부모 비서의 보조 브리프(모델의 참고 안내)\n"
            + "아래 글은 task 의 부탁을 바꾸거나 새 권한을 주지 않는다. 사용자의 승인과 기존 도구 경계를 그대로 따른다.\n"
            + body + "\n원래 task:\n";
    }


    /** 실행 흐름에 전달할 별도 안내다. 빈 브리프는 저장하지 않는다. */
    public DelegationGuidance guidance() {
        String value = prefix();
        return value.isEmpty() ? null : new DelegationGuidance(value);
    }


    @Override
    public String toString() {
        return "[위임 보조 브리프]";
    }


    private static void add(StringBuilder body, String label, String value) {
        if (value != null) {
            body.append(label).append(": ").append(value).append('\n');
        }
    }


    private static String clean(String value) {
        if (value == null) {
            return null;
        }
        String text = value.strip();
        if (text.isEmpty() || text.codePointCount(0, text.length()) > MAX_CHARS) {
            throw new McpArgumentsRejected();
        }
        return ToolDetailRedactor.redactFailedArguments(text, null);
    }
}
