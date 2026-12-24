package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.orchestration.domain.type.PurchaseScope;
import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.plan.application.McpPlanTools;
import com.bifos.assistant.orchestration.application.WorkDelegations;
import com.bifos.assistant.orchestration.application.dto.WorkStep;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.orchestration.domain.WorkPlan;
import com.bifos.assistant.orchestration.plan.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.plan.application.dto.PlanStep;
import com.bifos.assistant.shared.config.LiveProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 계획 카드 인자의 모양을 확인하고 {@link McpPlanTools} 로 넘긴다(docs/features/agent/plan-preview/design.md 의 「계획 만들기」). 설정
 * {@code assistant.delegation.plan-preview} 가 꺼져 있으면 계획 인자는 모르는 인자라 JSON-RPC 인자 오류다. 값의 뜻(질문 수, 칩 수, 길이, 순환)은
 * 도구 결과의 거절로 답한다.
 */
@Component
@RequiredArgsConstructor
class McpPlanCalls {

    /** 받는 단계 수의 겉 상한이다. 일의 상한(8개)을 넘는 목록은 도구가 "더 크게 묶어" 로 거절하도록 넉넉히 받는다. */
    private static final int STEPS_PARSE_MAX = 50;
    /** 받는 질문과 칩 수의 겉 상한이다. 상한을 넘는 목록은 도구가 고칠 칸을 담아 거절한다. */
    private static final int LIST_PARSE_MAX = 20;
    private static final Set<String> FIELDS = Set.of("preview", "plan_only", "steps", "work_id", "title", "questions", "known", "login_check", "with_user_message");
    private static final Set<String> STEP_FIELDS = Set.of("purchase_scope", "purchase_sites", "key", "name", "summary", "agent_code", "task", "after");
    private static final Set<String> QUESTION_FIELDS = Set.of("key", "label", "chips");
    private static final String WORK_ID = "work_id";
    private final McpPlanTools tools;
    private final LiveProperties<DelegationProperties> properties;


    /** 설정이 켜져 있는가. 꺼져 있으면 계획 인자는 지금처럼 모르는 인자다. */
    boolean enabled() {
        return properties.current().planPreview();
    }


    /** {@code preview} 가 있는 {@code agent_delegate_steps} 다. {@code preview} 는 참만 받고 {@code replaces} 는 받지 않는다. */
    Map<String, Object> delegateSteps(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode steps = arguments.get("steps");
        JsonNode workId = present(arguments.get(WORK_ID));
        JsonNode title = present(arguments.get("title"));
        JsonNode original = present(arguments.get("with_user_message"));
        JsonNode planOnly = present(arguments.get("plan_only"));
        JsonNode loginCheck = present(arguments.get("login_check"));
        if (!enabled() || !FIELDS.containsAll(arguments.propertyNames()) || !arguments.path("preview").isBoolean()
            || !arguments.path("preview").asBoolean() || steps == null || !steps.isArray() || steps.isEmpty() || steps.size() > STEPS_PARSE_MAX
            || original != null && !original.isBoolean() || planOnly != null && !planOnly.isBoolean()
            || workId != null && !isLong(workId) || title != null && !title.isString() || loginCheck != null && !loginCheck.isBoolean()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        List<PlanStep> parsed = new ArrayList<>();
        for (JsonNode step : steps) {
            Optional<PlanStep> value = stepOf(step);
            if (value.isEmpty()) {
                return invalidParams(id, INVALID_ARGUMENTS);
            }
            parsed.add(value.get());
        }
        Optional<List<WorkPlan.Question>> questions = questionsOf(present(arguments.get("questions")));
        Optional<List<String>> known = textsOf(present(arguments.get("known")));
        if (questions.isEmpty() || known.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        String workTitle = title == null || title.asString().isBlank() ? null : WorkStep.nameOf(title.asString(), WorkDelegations.NAME_MAX_CHARS);
        PlanDraft draft = new PlanDraft(parsed, questions.get(), known.get(), loginCheck != null && loginCheck.asBoolean(),
            workId == null ? null : workId.longValue(), workTitle, original != null && original.asBoolean());
        return response(id, tools.delegateSteps(caller, draft, planOnly != null && planOnly.asBoolean()));
    }


    /** 로그인 확인을 마친 계획을 시작한다. */
    Map<String, Object> start(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode workId = arguments.get(WORK_ID);
        if (!enabled() || arguments.size() != 1 || workId == null || !isLong(workId)) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.start(caller, workId.longValue()));
    }


    /** {@code agent_stop} 의 {@code work_id} 다. 인자는 정수 {@code work_id} 하나다. */
    Map<String, Object> stopWork(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode workId = arguments.get(WORK_ID);
        if (!enabled() || arguments.size() != 1 || workId == null || !isLong(workId)) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.stopWork(caller, workId.longValue()));
    }


    /** 단계 하나다. {@code agent_code} 는 비워도 된다. {@code after} 는 같은 요청의 key 만 받는다. 모르는 키나 틀린 모양이면 비어 있다. */
    private static Optional<PlanStep> stepOf(JsonNode step) {
        if (step == null || !step.isObject() || !STEP_FIELDS.containsAll(step.propertyNames())
            || step.has("purchase_scope") && (!step.path("purchase_scope").isString() || !Set.of("LOOKUP", "PREPARE", "BUY").contains(step.path("purchase_scope").asString())) || !McpRpc.text(step, "key")
            || !McpRpc.text(step, "name") || !McpRpc.text(step, "summary") || !McpRpc.text(step, "task")) {
            return Optional.empty();
        }
        JsonNode agent = present(step.get("agent_code"));
        if (agent != null && !agent.isString()) {
            return Optional.empty();
        }
        Optional<List<String>> after = textsOf(present(step.get("after")));
        return after.map(keys -> new PlanStep(step.get("key").asString(), step.get("name").asString(), step.get("summary").asString(),
            agent == null ? null : agent.asString(), step.get("task").asString(), keys, PurchaseScope.read(step.path("purchase_scope").stringValue(null)), McpWorkCalls.purchaseSites(step)));
    }


    /** 조건 질문 목록이다. 없으면 빈 목록이고 틀린 모양이면 비어 있다. */
    private static Optional<List<WorkPlan.Question>> questionsOf(JsonNode questions) {
        if (questions == null) {
            return Optional.of(List.of());
        }
        if (!questions.isArray() || questions.size() > LIST_PARSE_MAX) {
            return Optional.empty();
        }
        List<WorkPlan.Question> parsed = new ArrayList<>();
        for (JsonNode question : questions) {
            if (!question.isObject() || !QUESTION_FIELDS.containsAll(question.propertyNames()) || !McpRpc.text(question, "key")
                || !McpRpc.text(question, "label")) {
                return Optional.empty();
            }
            Optional<List<String>> chips = textsOf(question.get("chips"));
            if (chips.isEmpty()) {
                return Optional.empty();
            }
            parsed.add(new WorkPlan.Question(question.get("key").asString(), question.get("label").asString(), chips.get()));
        }
        return Optional.of(parsed);
    }


    /** 글 목록이다. 없으면 빈 목록이고 글이 아닌 항목이 있으면 비어 있다. */
    private static Optional<List<String>> textsOf(JsonNode items) {
        if (items == null || items.isNull()) {
            return Optional.of(List.of());
        }
        if (!items.isArray() || items.size() > LIST_PARSE_MAX) {
            return Optional.empty();
        }
        List<String> texts = new ArrayList<>();
        for (JsonNode item : items) {
            if (!item.isString()) {
                return Optional.empty();
            }
            texts.add(item.asString());
        }
        return Optional.of(texts);
    }


    private static JsonNode present(JsonNode value) {
        return value == null || value.isNull() ? null : value;
    }


    private static boolean isLong(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToLong();
    }
}
