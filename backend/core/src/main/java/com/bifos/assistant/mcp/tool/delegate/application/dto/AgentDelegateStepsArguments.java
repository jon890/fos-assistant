package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolBody;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

/**
 * {@code agent_delegate_steps} 의 인자다. 계획과 바로 맡기기는 받는 칸이 다르고 선택 칸의 {@code null} 도 칸마다 뜻이 달라 인자 전체를 받는다. 비서가 {@code preview} 를 자주
 * 빠뜨려, 값이 있는 계획 칸으로도 계획을 알아본다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 */
@ToolBody("agent_delegate_steps")
public record AgentDelegateStepsArguments(JsonNode body) {
    /** 계획 카드를 켰을 때 알리는 스키마 파일이다. */
    public static final String SCHEMA_WITH_PLAN = "agent_delegate_steps_plan";
    private static final String SUMMARY = "summary";


    /** 계획으로 읽을까. {@code preview} 가 {@code null} 이나 글이면 계획의 틀린 인자다. */
    public boolean plan() {
        JsonNode preview = body.get("preview");
        if (preview != null && !(preview.isBoolean() && !preview.booleanValue())) {
            return true;
        }
        List<String> fields = planFields();
        // 시작한 일을 고치는 단계에 붙은 summary 는 조건이 아니라 설명이라, 이것만으로 뜻이 갈리지 않는다
        return !fields.isEmpty() && !(editsStartedWork() && fields.equals(List.of(SUMMARY)));
    }


    /** 계획 카드를 끈 설정에서 계획을 받았을 때의 거절이다. */
    public McpArgumentsRejected planOff() {
        String given = String.join(", ", planFields());
        if (given.isEmpty()) {
            return new McpArgumentsRejected();
        }
        return new McpArgumentsRejected(ToolFailureText.alternative("지금은 계획 카드를 쓰지 않아 이 칸을 받지 않습니다: " + given,
            "이 칸을 빼고 다시 부르고, 조건은 그 조건이 걸리는 단계의 task 에 적는다. 계획만 보여 달라는 부탁이면 맡기지 말고 답에 계획을 쓴다"), "plan_preview_off");
    }


    /** 계획 칸이 시작한 일을 고치는 칸과 함께 와, 어느 쪽인지 알 수 없으면 거절한다. */
    void requireClearPlan() {
        String given = String.join(", ", planFields());
        if (editsStartedWork()) {
            throw new McpArgumentsRejected(ToolFailureText.alternative(
                "replaces 와 번호로 적은 after 는 시작한 일을 고칠 때만, " + given + " 는 새 계획에만 쓰는데 함께 왔습니다.",
                "시작한 일을 고치려면 " + given + " 를 빼고 조건은 그 단계의 task 에 적는다. 계획이면 replaces 를 빼고 after 에 같은 요청의 key 를 적는다"),
                "plan_fields_with_started_work");
        }
        if (body.hasNonNull("work_id") && !given(body.path("preview"))) {
            throw new McpArgumentsRejected(ToolFailureText.alternative(
                "work_id 와 " + given + " 가 preview 없이 함께 와, 시작하지 않은 계획을 고치는지 시작한 일에 단계를 더하는지 알 수 없습니다.",
                "계획을 고치려면 preview 를 true 로 주고 단계 목록 전체를 다시 준다. 시작한 일에 더하려면 " + given + " 를 빼고 조건은 그 단계의 task 에 적는다"),
                "plan_fields_with_work_id");
        }
    }


    /** 값이 있는 계획 칸의 이름이다. */
    private List<String> planFields() {
        List<String> fields = new ArrayList<>(Stream.of("preview", "plan_only", "questions", "known").filter(name -> given(body.path(name))).toList());
        if (body.path("steps").valueStream().anyMatch(step -> given(step.path(SUMMARY)))) {
            fields.add(SUMMARY);
        }
        return fields;
    }


    private boolean editsStartedWork() {
        return body.path("steps").valueStream()
            .anyMatch(step -> step.hasNonNull("replaces") || step.path("after").valueStream().anyMatch(JsonNode::isIntegralNumber));
    }


    /** 비었거나 거짓인 칸은 주지 않은 것으로 본다. */
    private static boolean given(JsonNode value) {
        boolean empty = value.isMissingNode() || value.isNull() || value.isArray() && value.isEmpty() || value.isString() && value.stringValue().isBlank()
            || value.isBoolean() && !value.booleanValue();
        return !empty;
    }
}
