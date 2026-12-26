package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * 일 하나를 하위 작업으로 나눠 바로 맡기는 요청이다. 값의 뜻(순환, 8개 상한, 없는 번호)은 맡기기가 결과로 거절한다(docs/features/agent/multi-task-card/design.md 의 「맡기는
 * 도구」).
 *
 * @param workId 더하거나 고칠 일. 새 일이면 null
 * @param title 카드 맨 위에 보일 일 이름. 없으면 null
 */
public record StepsRequest(List<WorkStep> steps, @Nullable Long workId, @Nullable String title, boolean withUserMessage) {


    /** 계획 칸은 비었을 때만 여기로 온다. 값이 있으면 계획으로 읽는다. */
    private static final Set<String> FIELDS = Set.of("preview", "plan_only", "questions", "known", "steps", "work_id", "title", "with_user_message");
    private static final Set<String> STEP_FIELDS = Set.of("purchase_scope", "purchase_sites", "key", "name", "summary", "agent_code", "task", "after", "replaces", "model_tier");

    /** @throws McpArgumentsRejected 모르는 칸이나 틀린 모양일 때 */
    public static StepsRequest of(AgentDelegateStepsArguments arguments) {
        JsonNode body = arguments.body();
        GivenFields.only(body, FIELDS);
        return new StepsRequest(GivenFields.steps(body, StepsRequest::step), GivenFields.optionalLong(body, "work_id"), GivenFields.workTitle(body),
            GivenFields.flag(body, "with_user_message"));
    }


    /** {@code after} 는 같은 요청의 key 와 같은 일의 하위 작업 번호를 섞어 받는다. */
    private static WorkStep step(JsonNode step) {
        GivenFields.only(step, STEP_FIELDS);
        List<String> afterKeys = new ArrayList<>();
        List<Long> afterSubtasks = new ArrayList<>();
        if (GivenFields.present(step, "after")) {
            JsonNode after = step.get("after");
            GivenFields.accept(after.isArray());
            for (JsonNode item : after) {
                if (item.isString()) {
                    afterKeys.add(item.stringValue());
                } else {
                    afterSubtasks.add(GivenFields.integer(item));
                }
            }
        }
        return new WorkStep(GivenFields.text(step, "key"), GivenFields.text(step, "name"), GivenFields.text(step, "agent_code"), GivenFields.text(step, "task"),
            afterKeys, afterSubtasks, GivenFields.optionalLong(step, "replaces"), GivenFields.purchaseScope(step), GivenFields.purchaseSites(step), GivenFields.optionalText(step, "model_tier"));
    }
}
