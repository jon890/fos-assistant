package com.bifos.assistant.mcp.plan.application;

import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.McpWorkTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.plan.application.dto.PlanLoginRequested;
import com.bifos.assistant.orchestration.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.application.WorkDelegations;
import com.bifos.assistant.orchestration.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.orchestration.domain.WorkPlan;
import com.bifos.assistant.orchestration.plan.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.plan.application.WorkPlanStarts;
import com.bifos.assistant.orchestration.plan.application.dto.AutomaticPlanStart;
import com.bifos.assistant.orchestration.plan.application.dto.PlanDraft;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 계획 카드의 도구 쪽이다. {@code agent_delegate_steps} 의 {@code preview} 로 계획을 만들거나 고치고, {@code agent_stop} 의 {@code work_id} 로 일이나
 * 계획을 그만둔다(docs/features/agent/plan-preview/design.md 의 「계획 만들기」, 「접기」, 「비서의 지시」).
 *
 * <p>계획 인자와 지시는 설정 {@code assistant.delegation.plan-preview} 가 켜졌을 때만 도구 정의에 들어간다({@link #withPlanPreview}). 꺼져 있으면
 * 도구 정의와 인자 해석이 지금과 같다(설계 DECISION8).
 */
@Service
@RequiredArgsConstructor
public class McpPlanTools {
    private final RunRetryBudget retries = new RunRetryBudget();

    /** 계획을 보인 뒤 비서가 할 일이다. */
    static final String PLANNED_NOTE = "계획 카드를 보였다. 필요한 조건이 있으면 카드에서 답할 수 있다고만 짧게 안내하고 답을 마친다.";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String WORK_ID = "work_id";
    private static final String DESCRIPTION = "description";
    private static final String INPUT_SCHEMA = "inputSchema";
    private static final String PROPERTIES = "properties";
    private static final String TYPE = "type";
    private static final String STRING = "string";
    private static final String ARRAY = "array";
    private static final String MAX_LENGTH = "maxLength";
    private static final String NOT_FOUND = "일을 찾을 수 없습니다.";
    /** {@code agent_delegate_steps} 설명 끝에 붙이는 계획 카드의 지시다(설계 「비서의 지시」). */
    static final String STEPS_PLAN = "계획 카드: 사람과 대화하는 중에 한 결과를 만드는 하위 작업이 둘 이상이거나, 사이트 화면을 조작하거나, 돈이 드는 일은 preview 를 true 로 주어 "
        + "맡기기 전에 계획을 먼저 보인다. 내 플러그인으로 무료 쓰기 한 건과 그에 필요한 조회를 할 때는 계획이나 위임 없이 직접 한다. 조회 하나로 끝나는 일은 바로 맡긴다. 서로 따로 볼 조회는 각각 agent_delegate 로 맡긴다. preview 에서는 단계마다 summary(무엇을 하는지 한 줄, "
        + WorkPlan.MAX_SUMMARY + "자까지)를 넣고, 다른 에이전트가 아니라 비서가 직접 하던 사이트 조작이나 돈이 드는 일은 agent_code 를 비운다. "
        + "결과를 바꾸는 조건이 대화에 없으면 questions 로 " + WorkPlan.MAX_QUESTIONS + "개까지 묻는다(질문마다 key, label, chips "
        + WorkPlan.MAX_CHIPS + "개까지). 상관없을 수 있는 질문에는 「상관없음」 칩을 둔다. "
        + "사용자가 맡은 에이전트가 직접 묻게 하라고 한 조건은 questions 에 넣지 않고 그 단계의 task 에 ask_user 로 물어 정하라고 적는다. 대화에서 읽은 조건은 known 에 쓴다. "
        + "로그인이 필요할 수 있고 시작 전에 확인할 사이트가 정해진 계획은 login_check 를 true 로 둔다. "
        + "사이트를 찾거나 고르는 일부터 해야 하면 login_check 를 false 로 둔다. 계획을 보이는 turn 에서는 로그인 상태를 보지 않는다. "
        + "조건이 모두 있으면 서버가 바로 시작한다. 구매 단계는 purchase_scope 로 표시한다. 가격 조회는 LOOKUP, 주문서 준비는 PREPARE, 사용자가 구매를 요청하면 BUY 다. 기존 방식으로 시작한 구매 요청의 주문서 준비와 구매는 사용자가 카드에서 시작한다. 사용자가 계획만 보고 아직 시작하지 말라고 명시하면 plan_only 를 true 로 둔다. login_check 계획은 서버가 로그인 확인을 이어 간다. "
        + "조건이 빠지면 카드에서 답하도록 안내한다. 시작 전 계획을 고쳐 달라고 하면 preview 와 그 work_id 로 "
        + "단계 목록 전체를 다시 준다. 시작하지 않은 계획은 preview 로만 고치고 preview 없는 work_id 와 replaces 를 쓰지 않는다. "
        + "사용자가 붙여 넣은 글을 작업의 근거나 원본 파일로 넘겨야 할 때만 with_user_message 를 true 로 둔다. 단순한 작업 지시와 조건은 task 와 known 에 적는다. 계획을 고쳐도 최초 요청의 원문을 쓴다. "
        + "이미 시작했거나 로그인을 기다리는 일을 고쳐 달라고 하면 agent_stop 의 work_id 로 그 일을 멈춘 뒤 새 계획을 만든다. 이미 완료한 외부 조작은 되돌렸다고 말하지 않는다. 고친 글의 원문을 넘겨야 하면 work_id 없이 새 계획을 만든다. "
        + "그만두라고 하면 agent_stop 의 work_id 로 접는다.";
    /** {@code agent_delegate} 설명 끝에 붙이는 글이다. 그대로 두면 비서가 바로 맡겨 계획 카드를 건너뛴다(스펙 DECISION1). */
    static final String DELEGATE_PLAN = "사이트 화면을 조작하거나 돈이 드는 일은 사람과 대화하는 중이면 agent_delegate 대신 agent_delegate_steps 의 preview 로 계획을 먼저 보인다.";
    /** 계획 카드가 켜져 있을 때 {@code agent_delegate_steps} 설명 맨 앞에 두는 영어 요지다. 매 실행 목록에는 이 문장만 들어간다. */
    public static final String STEPS_LEAD = "Preview a plan for combined steps of one task, browser actions or paid work.";
    /** {@code agent_stop} 설명 끝에 붙이는 글이다. */
    static final String STOP_PLAN = "work_id 를 주면 그 일 전체를 그만두고, 시작하지 않은 계획이면 계획을 접는다.";

    public static final String START = "agent_plan_start";

    private final WorkPlanDrafts drafts;
    private final WorkPlanStarts starts;
    private final WorkDelegations works;
    private final SubtaskScheduler scheduler;
    private final ApplicationEventPublisher events;


    /** 계획을 만들거나 고친다. 기다리지 않고 일 번호와 단계 번호, 할 일을 돌려준다. */
    public Map<String, Object> delegateSteps(McpCaller caller, PlanDraft draft, boolean planOnly) {
        String createKey = McpWorkTools.keyOf(caller);
        WorkCreated created = drafts.save(caller.user(), caller.originExecution(), createKey, draft);
        if (!created.accepted()) {
            String next = switch (created.refusal()) {
                case AGENT_UNAVAILABLE, AGENT_DISABLED -> "agent_code 를 고치거나 비워 다시 부른다";
                case ORIGINAL_UNAVAILABLE -> "표시된 까닭과 고칠 방법을 따른다";
                case NOT_FOUND -> "agent_status 를 인자 없이 불러 번호를 다시 읽는다";
                case REDELEGATION_LIMIT -> "더 맡기지 않고 직접 할 수 있는 만큼 한 뒤 못 한 것과 까닭을 사용자에게 말한다";
                case PLAN_CLOSED, NOT_ALLOWED -> "work_id 없이 다시 부르거나 preview 없이 맡긴다";
                default -> "고쳐서 다시 부른다";
            };
            return McpToolService.jsonFailure(failureBody(created.refusal().name(), created.detail()), ToolFailureText.alternative(created.detail(), next));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(WORK_ID, created.workId());
        var automatic = planOnly ? new AutomaticPlanStart(false, false, null, false)
            : starts.automatic(caller.user(), caller.originExecution().conversationId(), created.workId(), createKey + ":0");
        String status = automatic.queued() ? "WAITING" : "PLANNED";
        String note = automatic.queued() ? "계획을 보이고 실행 대기열에 넣었다. 계획을 짧게 안내하고 답을 마친다."
            : planOnly ? "요청대로 실행하지 않고 계획만 보였다. 계획을 짧게 안내하고 답을 마친다." : PLANNED_NOTE;
        if (automatic.purchaseApprovalRequired()) {
            note = "구매 계획을 보였다. 사용자가 카드의 이대로 시작을 누르면 주문 준비를 진행한다.";
        }
        if (automatic.login() != null) {
            events.publishEvent(new PlanLoginRequested(caller.user(), caller.originExecution().conversationId(), automatic.login()));
        }
        if (automatic.checkingLogin()) {
            status = "STARTING";
            note = "계획을 보였다. 서버가 이 답 뒤에 로그인 확인을 이어 간다. 계획을 짧게 안내하고 답을 마친다.";
        }
        body.put("status", status);
        body.put("subtasks", created.subtaskIds().stream().map(id -> Map.of("subtask_id", id)).toList());
        body.put("note", note);
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /** 서버가 시작을 요청한 계획을 시작한다. 비서는 시작 전에 확인할 사이트가 있으면 로그인 상태를 먼저 본다. */
    public Map<String, Object> start(McpCaller caller, Long workId) {
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK) {
            String message = "대화 답에서만 계획을 시작할 수 있다.";
            return McpToolService.jsonFailure(failureBody("NOT_ALLOWED", message), ToolFailureText.askUser(message));
        }
        try {
            var status = starts.afterLogin(caller.user(), origin.conversationId(), workId, origin.treeRootId());
            return McpToolService.success(JSON.writeValueAsString(Map.of(WORK_ID, workId, "status", status.name())));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.PLAN_CHANGED || ex.code() == ErrorCode.PLAN_CLOSED) {
                return McpToolService.recheckFailure(retries, caller, START, ex.code().name(), ex.getMessage(),
                    "같은 work_id 로 agent_status 를 불러 현재 상태를 한 번 확인하고 아직 시작할 수 있을 때만 다시 요청한다");
            }
            return McpToolService.jsonFailure(failureBody(ex.code().name(), ex.getMessage()), ToolFailureText.askUser(ex.getMessage()));
        }
    }


    /** 그 일 전체를 그만둔다. 시작하지 않은 계획이면 계획을 접는다. 일을 만드는 실행만 부른다. */
    public Map<String, Object> stopWork(McpCaller caller, Long workId) {
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK) {
            String message = "work_id 는 대화 답에서 맡긴 일에만 쓴다.";
            return McpToolService.jsonFailure(failureBody("NOT_ALLOWED", message), ToolFailureText.alternative(message, "execution_id 로 멈춘다"));
        }
        SubtaskStopResult result;
        try {
            result = scheduler.stopWork(caller.user().id(), origin.conversationId(), workId);
        } catch (ApiException ex) {
            return McpToolService.jsonFailure(failureBody("NOT_FOUND", NOT_FOUND),
                ToolFailureText.alternative(NOT_FOUND, "agent_status 를 인자 없이 불러 번호를 다시 읽는다"));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(WORK_ID, workId);
        body.put("result", result.name());
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /**
     * 맡기기 도구 정의에 계획 카드의 인자와 지시를 더한 사본이다. 설정이 꺼져 있으면 받은 목록 그대로다. {@code agent_delegate_steps} 의 단계는
     * {@code summary} 를 더하고 {@code agent_code} 를 필수에서 뺀다. 비서는 자기 code 를 몰라 비워야 자기에게 맡길 수 있다(설계 DECISION10).
     */
    public static List<Map<String, Object>> withPlanPreview(List<Map<String, Object>> definitions, DelegationProperties delegation) {
        if (!delegation.planPreview()) {
            return definitions;
        }
        List<Map<String, Object>> changed = new ArrayList<>();
        for (Map<String, Object> tool : definitions) {
            Object name = tool.get("name");
            if (McpWorkTools.DELEGATE_STEPS.equals(name)) {
                changed.add(stepsWithPlan(tool));
            } else if (McpWorkTools.DELEGATE.equals(name)) {
                changed.add(withDescription(tool, DELEGATE_PLAN));
            } else if (McpWorkTools.STOP.equals(name)) {
                Map<String, Object> stop = withDescription(tool, STOP_PLAN);
                stop.put(INPUT_SCHEMA, withProperties(schemaOf(tool), Map.of(WORK_ID, Map.of(TYPE, "integer"))));
                changed.add(stop);
            } else {
                changed.add(tool);
            }
        }
        if (definitions.stream().anyMatch(tool -> McpWorkTools.DELEGATE_STEPS.equals(tool.get("name")))) {
            changed.add(Map.of("name", START, DESCRIPTION,
                "서버가 계획의 로그인 확인을 이어 가라고 안내한 경우에만 호출한다. 확인할 사이트가 없거나 그 사이트의 로그인 확인을 마친 뒤 호출한다. 계획의 work_id 를 준다.",
                INPUT_SCHEMA, Map.of(TYPE, "object", PROPERTIES, Map.of(WORK_ID, Map.of(TYPE, "integer")),
                    "required", List.of(WORK_ID), "additionalProperties", false)));
        }
        return List.copyOf(changed);
    }


    private static Map<String, Object> stepsWithPlan(Map<String, Object> tool) {
        Map<String, Object> schema = schemaOf(tool);
        @SuppressWarnings("unchecked")
        Map<String, Object> steps = new LinkedHashMap<>((Map<String, Object>)((Map<String, Object>)schema.get(PROPERTIES)).get("steps"));
        @SuppressWarnings("unchecked")
        Map<String, Object> step = withProperties(new LinkedHashMap<>((Map<String, Object>)steps.get("items")),
            Map.of("summary", Map.of(TYPE, STRING, MAX_LENGTH, WorkPlan.MAX_SUMMARY),
                "purchase_scope", Map.of(TYPE, STRING, "enum", List.of("LOOKUP", "PREPARE", "BUY"), "description",
                    "사용자 요청이 가격 조회나 비교면 LOOKUP, 주문서 준비면 PREPARE, 구매면 BUY 를 해당 단계에 지정한다. 기존 구매 방식의 PREPARE 와 BUY 계획은 사람이 시작한다.")));
        step.put("required", List.of("key", "name", "task"));
        steps.put("items", step);
        Map<String, Object> question = Map.of(TYPE, "object", PROPERTIES, Map.of(
            "key", Map.of(TYPE, STRING, MAX_LENGTH, WorkPlan.MAX_KEY),
            "label", Map.of(TYPE, STRING, MAX_LENGTH, WorkPlan.MAX_LABEL),
            "chips", Map.of(TYPE, ARRAY, "minItems", 1, "maxItems", WorkPlan.MAX_CHIPS,
                "items", Map.of(TYPE, STRING, MAX_LENGTH, WorkPlan.MAX_CHIP))),
            "required", List.of("key", "label", "chips"));
        Map<String, Object> added = new LinkedHashMap<>();
        added.put("steps", steps);
        added.put("preview", Map.of(TYPE, "boolean"));
        added.put("plan_only", Map.of(TYPE, "boolean"));
        added.put("questions", Map.of(TYPE, ARRAY, "maxItems", WorkPlan.MAX_QUESTIONS, "items", question));
        added.put("known", Map.of(TYPE, ARRAY, "maxItems", WorkPlan.MAX_KNOWN,
            "items", Map.of(TYPE, STRING, MAX_LENGTH, WorkPlan.MAX_KNOWN_TEXT)));
        added.put("login_check", Map.of(TYPE, "boolean"));
        Map<String, Object> definition = withDescription(tool, STEPS_PLAN);
        definition.put(INPUT_SCHEMA, withProperties(schema, added));
        return definition;
    }


    @SuppressWarnings("unchecked")
    private static Map<String, Object> schemaOf(Map<String, Object> tool) {
        return new LinkedHashMap<>((Map<String, Object>)tool.get(INPUT_SCHEMA));
    }


    @SuppressWarnings("unchecked")
    private static Map<String, Object> withProperties(Map<String, Object> schema, Map<String, Object> added) {
        Map<String, Object> properties = new LinkedHashMap<>((Map<String, Object>)schema.get(PROPERTIES));
        properties.putAll(added);
        schema.put(PROPERTIES, properties);
        return schema;
    }


    private static Map<String, Object> withDescription(Map<String, Object> tool, String added) {
        Map<String, Object> definition = new LinkedHashMap<>(tool);
        definition.put(DESCRIPTION, tool.get(DESCRIPTION) + " " + added);
        return definition;
    }


    private static Map<String, Object> failureBody(String code, String message) {
        Map<String, Object> failure = new LinkedHashMap<>();
        failure.put("code", code);
        failure.put("message", message);
        return failure;
    }
}
