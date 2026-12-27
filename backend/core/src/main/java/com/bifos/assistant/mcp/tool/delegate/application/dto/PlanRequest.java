package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.work.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.work.application.dto.PlanStep;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * 계획 카드로 보일 단계의 요청이다. 값의 뜻(질문 수, 칩 수, 길이, 순환)은 계획 저장이 결과로 거절한다(docs/features/agent/plan-preview/design.md 의 「계획 만들기」).
 *
 * @param planOnly 실행하지 않고 계획만 보일까
 */
public record PlanRequest(PlanDraft draft, boolean planOnly) {
    private static final Set<String> FIELDS = Set.of("preview", "plan_only", "steps", "work_id", "title", "questions", "known", "with_user_message");
    private static final Set<String> STEP_FIELDS = Set.of("purchase_scope", "purchase_sites", "key", "name", "summary", "agent_code", "task", "after", "model_tier");
    private static final Set<String> QUESTION_FIELDS = Set.of("key", "label", "chips");


    /** @throws McpArgumentsRejected 모르는 칸이나 틀린 모양일 때 */
    public static PlanRequest of(AgentDelegateStepsArguments arguments) {
        JsonNode body = arguments.body();
        GivenFields.only(body, FIELDS);
        GivenFields.accept(!body.has("preview") || body.get("preview").isBoolean());
        arguments.requireClearPlan();
        PlanDraft draft = new PlanDraft(GivenFields.steps(body, PlanRequest::step), questions(body), GivenFields.texts(body, "known"),
            GivenFields.optionalLong(body, "work_id"), GivenFields.workTitle(body), GivenFields.flag(body, "with_user_message"));
        return new PlanRequest(draft, GivenFields.flag(body, "plan_only"));
    }


    /** 비서가 빠뜨린 단계 설명은 지시의 첫 줄로 채운다. */
    private static String summary(JsonNode step) {
        String given = GivenFields.optionalText(step, "summary");
        return given == null || given.isBlank() ? WorkStep.nameOf(GivenFields.text(step, "task"), WorkPlan.MAX_SUMMARY) : given;
    }


    /** {@code agent_code} 는 비워도 된다. {@code after} 는 같은 요청의 key 만 받는다. */
    private static PlanStep step(JsonNode step) {
        GivenFields.only(step, STEP_FIELDS);
        return new PlanStep(GivenFields.text(step, "key"), GivenFields.text(step, "name"), summary(step),
            GivenFields.optionalText(step, "agent_code"), GivenFields.text(step, "task"), GivenFields.texts(step, "after"), GivenFields.purchaseScope(step),
            GivenFields.purchaseSites(step), GivenFields.optionalText(step, "model_tier"));
    }


    private static List<WorkPlan.Question> questions(JsonNode body) {
        if (!GivenFields.present(body, "questions")) {
            return List.of();
        }
        JsonNode questions = body.get("questions");
        GivenFields.accept(questions.isArray() && questions.size() <= GivenFields.LIST_MAX);
        return questions.valueStream().map(question -> {
            GivenFields.only(question, QUESTION_FIELDS);
            return new WorkPlan.Question(GivenFields.text(question, "key"), GivenFields.text(question, "label"), GivenFields.texts(question, "chips"));
        }).toList();
    }
}
