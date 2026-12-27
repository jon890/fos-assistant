package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.work.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.work.application.dto.PlanStep;
import java.util.List;
import java.util.Set;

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
        GivenFields body = GivenFields.body(arguments.body());
        body.only(FIELDS);
        GivenFields preview = body.field("preview");
        preview.accept(preview.value().isMissingNode() || preview.value().isBoolean(), "참 또는 거짓이어야 합니다.");
        arguments.requireClearPlan();
        PlanDraft draft = new PlanDraft(body.steps(PlanRequest::step), questions(body), body.field("known").optionalTexts(),
            body.field("work_id").optionalLong(), body.workTitle(), body.field("with_user_message").flag());
        return new PlanRequest(draft, body.field("plan_only").flag());
    }


    /** 비서가 빠뜨린 단계 설명은 지시의 첫 줄로 채운다. */
    private static String summary(GivenFields step) {
        String given = step.field("summary").optionalText();
        return given == null || given.isBlank() ? WorkStep.nameOf(step.field("task").text(), WorkPlan.MAX_SUMMARY) : given;
    }


    /** {@code agent_code} 는 비워도 된다. {@code after} 는 같은 요청의 key 만 받는다. */
    private static PlanStep step(GivenFields step) {
        step.only(STEP_FIELDS);
        return new PlanStep(step.field("key").text(), step.field("name").text(), summary(step), step.field("agent_code").optionalText(),
            step.field("task").text(), step.field("after").optionalTexts(), step.purchaseScope(), step.purchaseSites(), step.field("model_tier").optionalText());
    }


    private static List<WorkPlan.Question> questions(GivenFields body) {
        GivenFields questions = body.field("questions");
        if (!questions.present()) {
            return List.of();
        }
        return questions.list(0, GivenFields.LIST_MAX, question -> {
            question.only(QUESTION_FIELDS);
            return new WorkPlan.Question(question.field("key").text(), question.field("label").text(), question.field("chips").optionalTexts());
        });
    }
}
