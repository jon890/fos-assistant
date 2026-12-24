package com.bifos.assistant.mcp.plan.application;

import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.McpWorkTools;
import com.bifos.assistant.mcp.purchase.application.PurchaseReachNotices;
import com.bifos.assistant.mcp.purchase.application.dto.PurchaseReachNotice;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.plan.application.dto.PlanLoginRequested;
import com.bifos.assistant.orchestration.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.application.WorkDelegations;
import com.bifos.assistant.orchestration.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.orchestration.domain.WorkPlan;
import com.bifos.assistant.orchestration.domain.type.PurchaseScope;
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
    static final String PLANNED_NOTE = "계획 카드를 보였다. 카드의 조건 질문에 답하면 바로 시작한다고 짧게 안내하고 답을 마친다.";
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
    /** {@code agent_delegate_steps} 설명 끝에 붙이는 계획 인자의 뜻이다(설계 「비서의 지시」). 언제 쓸지는 모델이 정한다. */
    static final String STEPS_PLAN = "preview 를 true 로 주면 단계가 계획으로 일 카드에 보이고, 물을 조건이 없으면 서버가 바로 시작한다. 승인을 기다리지 않는다. "
        + "이때 단계마다 summary(무엇을 하는지 한 줄, " + WorkPlan.MAX_SUMMARY + "자까지)를 넣고, 내 도구로 할 단계는 agent_code 를 비운다. "
        + "대화에서 읽은 조건은 known 에 쓴다. 사용자가 정해야 시작할 수 있는 조건은 questions 로 " + WorkPlan.MAX_QUESTIONS
        + "개까지 물을 수 있고(질문마다 key, label, chips " + WorkPlan.MAX_CHIPS + "개까지), 그러면 카드에서 답을 받은 뒤 시작한다. "
        + "login_check 를 true 로 두면 시작하기 전에 정해진 사이트의 로그인을 먼저 받는다. 두지 않아도 하위 작업이 로그인 화면을 만나면 일 카드에서 받는다. "
        + "구매 단계는 purchase_scope 로 표시한다. 가격 조회는 LOOKUP, 주문서 준비는 PREPARE, 사용자가 구매를 요청하면 BUY 다. "
        + (AgentExecution.LAST_CHOICE_INTAKE ? "BUY 단계에는 사용자가 말한 살 사이트의 도메인을 purchase_sites 에도 꼭 넣고, 비서가 떠올린 사이트는 넣지 않는다. " : "")
        + (AgentExecution.LAST_CHOICE_INTAKE
            ? "구매 한 건은 후보 비교부터 결제 확인까지 하나의 BUY 단계로 맡긴다. 별도 LOOKUP 단계로 나누지 않는다. "
                + "새 구매는 예산이나 옵션을 정하지 않았어도 후보 탐색부터 맡긴다. 요청하지 않은 상품과 포장 단위를 계획에서 확정하지 않는다. "
                + "구매 담당에게 이번 사용자 질문 원문을 서버가 직접 전달한다. known 에는 이번 질문의 명시 조건과 사용자가 직접 정한 지속 선호만 쓰고 이전 개별 구매나 비서의 추정을 조건으로 넣지 않는다. "
                + "이전 별도 작업의 취소나 일반 화면 조작 실패만으로 상품 상세 확인을 생략하라고 하지 않는다. 확인된 접근 제한과 사람 확인은 따른다. "
                + "반복 구매는 실제 이전 주문 내역부터 확인하고 현재 상품의 여러 포장·묶음과 혜택을 비교하도록 task 에 적는다. 처음 구매는 실제 리뷰와 평점을 확인한다. 첫 구매 가능 후보를 곧장 확정하지 않는다. 새 비교 요청에서 이번 질문이 정하지 않은 이전 상품명, 맛, 포장 단위를 task 의 필수 조건으로 옮기거나 이전 중단 작업만으로 후보를 제외하지 않는다. 비교한 상품별 결제 예상액과 단위 가격, 적용 확인된 적립과 조건부 적립, 실 체감가를 카드와 답에 보이라고 맡긴다. "
                + "후보와 옵션, 결제 조건은 마지막 선택 카드에서 사람이 고른다. "
                + "사람이 금액 구매 진행을 승인하면 비서가 결제 단추를 누르고, 결제 인증은 사람이 직접 한다. 주문서 준비만 맡기면 결제 단추를 누르지 않는다. "
            : "결제 최종 단추는 사용자가 누른다. ")
        + "사용자가 실행하지 말고 계획만 보여 달라고 하면 plan_only 를 true 로 둔다. 시작 전 계획을 고쳐 달라고 하면 preview 와 그 work_id 로 "
        + "단계 목록 전체를 다시 준다. 시작하지 않은 계획은 preview 로만 고치고 preview 없는 work_id 와 replaces 를 쓰지 않는다. "
        + "사용자가 붙여 넣은 글을 작업의 근거나 원본 파일로 넘겨야 할 때만 with_user_message 를 true 로 둔다. 단순한 작업 지시와 조건은 task 와 known 에 적는다. 계획을 고쳐도 최초 요청의 원문을 쓴다. "
        + "이미 시작했거나 로그인을 기다리는 일을 고쳐 달라고 하면 agent_stop 의 work_id 로 그 일을 멈춘 뒤 새 계획을 만든다. 이미 완료한 외부 조작은 되돌렸다고 말하지 않는다. 고친 글의 원문을 넘겨야 하면 work_id 없이 새 계획을 만든다. "
        + "그만두라고 하면 agent_stop 의 work_id 로 접는다.";
    /** {@code agent_delegate} 설명 끝에 붙이는 글이다. 이 도구로 맡긴 일에는 주문 준비 권한이 없다({@code PurchaseOrigins.startedPlan}). */
    static final String DELEGATE_PURCHASE = "이 도구로 맡긴 일은 주문서를 준비하지 못한다. 주문서 준비나 구매는 agent_delegate_steps 의 "
        + (AgentExecution.LAST_CHOICE_INTAKE ? "purchase_scope 로 맡긴다." : "preview 와 purchase_scope 로 맡긴다.");
    /** 계획 인자가 켜져 있을 때 {@code agent_delegate_steps} 설명 맨 앞에 두는 영어 요지다. 매 실행 목록에는 이 문장만 들어간다. */
    public static final String STEPS_LEAD = "Delegate a task split into steps, shown on a work card and started right away.";
    /** {@code agent_stop} 설명 끝에 붙이는 글이다. */
    static final String STOP_PLAN = "work_id 를 주면 그 일 전체를 그만두고, 시작하지 않은 계획이면 계획을 접는다.";

    public static final String START = "agent_plan_start";

    private final WorkPlanDrafts drafts;
    private final WorkPlanStarts starts;
    private final WorkDelegations works;
    private final SubtaskScheduler scheduler;
    private final ApplicationEventPublisher events;
    private final PurchaseReachNotices reachNotices;


    /** 계획을 만들거나 고친다. 기다리지 않고 일 번호와 단계 번호, 할 일을 돌려준다. */
    public Map<String, Object> delegateSteps(McpCaller caller, PlanDraft draft, boolean planOnly) {
        String createKey = McpWorkTools.keyOf(caller);
        List<String> sites = works.kindOf(caller.originExecution()) == WorkOrigin.WORK
            ? draft.steps().stream().filter(step -> step.purchaseScope() == PurchaseScope.BUY).flatMap(step -> step.purchaseSites().stream()).toList() : List.of();
        var notice = reachNotices.claim(caller.originExecution(), sites);
        WorkCreated created = reachNotices.keepIfAccepted(notice, () -> drafts.save(caller.user(), caller.originExecution(), createKey, draft));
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
        return reachNotices.keepUnlessFailed(notice, () -> planned(caller, created, planOnly, createKey, notice));
    }


    /** 저장한 계획을 시작할 수 있으면 시작하고 도구 결과를 만든다. */
    private Map<String, Object> planned(McpCaller caller, WorkCreated created, boolean planOnly, String createKey, PurchaseReachNotice notice) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(WORK_ID, created.workId());
        var automatic = planOnly ? new AutomaticPlanStart(false, false, null)
            : starts.automatic(caller.user(), caller.originExecution().conversationId(), created.workId(), createKey + ":0");
        String status = automatic.queued() ? "WAITING" : "PLANNED";
        String note = automatic.queued() ? "계획을 보이고 실행 대기열에 넣었다. 계획을 짧게 안내하고 답을 마친다."
            : planOnly ? "요청대로 실행하지 않고 계획만 보였다. 계획을 짧게 안내하고 답을 마친다." : PLANNED_NOTE;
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
        notice.putInto(body);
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
                changed.add(withDescription(tool, DELEGATE_PURCHASE));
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
                    "사용자 요청이 가격 조회나 비교면 LOOKUP, 주문서 준비면 PREPARE, 구매면 BUY 를 해당 단계에 지정한다.")));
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
