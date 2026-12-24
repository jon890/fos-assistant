package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.orchestration.domain.type.PurchaseScope;
import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;

import com.bifos.assistant.mcp.application.McpWorkTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.orchestration.application.dto.WorkStep;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 맡기기 도구 넷의 인자 모양을 확인하고 {@link McpWorkTools} 로 넘긴다. 스키마를 벗어난 인자는 JSON-RPC 인자 오류다. 값의 뜻(순환, 8개 상한, 없는
 * 번호)은 도구 결과의 거절로 답한다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 */
@Component
@RequiredArgsConstructor
public class McpWorkCalls {

    /** 받는 단계 수의 겉 상한이다. 일의 상한(8개)을 넘는 목록은 도구가 "더 크게 묶어" 로 거절하도록 여기서는 넉넉히 받는다. */
    private static final int STEPS_PARSE_MAX = 50;
    private static final Set<String> STEPS_FIELDS = Set.of("steps", "work_id", "title", "with_user_message");
    private static final Set<String> STEP_FIELDS = Set.of("purchase_scope", "purchase_sites", "key", "name", "agent_code", "task", "after", "replaces");
    private static final Set<String> STATUS_FIELDS = Set.of("execution_id", "work_id", "wait_seconds");
    private static final String EXECUTION_ID = "execution_id";
    private static final String WORK_ID = "work_id";
    private static final String SUBTASK_ID = "subtask_id";
    private static final String PREVIEW = "preview";
    private static final String WAIT_SECONDS = "wait_seconds";
    private final McpWorkTools tools;
    private final McpPlanCalls plans;
    private final EarlierLoginCards earlierLogins;


    Map<String, Object> delegate(McpCaller caller, JsonNode id, JsonNode arguments) {
        var value = McpDtos.AgentDelegateArguments.from(arguments);
        if (value == null) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        // 앞 turn 이 남긴 같은 사이트의 로그인 카드를 맡기기 전에 닫아 하위 작업이 그 카드의 브라우저 차례를 기다리지 않게 한다(multi-task-card 설계)
        earlierLogins.delegating(caller.originExecution(), value.agentCode() == null ? List.of() : List.of(value.agentCode()));
        return response(id, tools.delegate(caller, value.agentCode(), value.task(), value.withUserMessage(), value.waitForResult(), value.title()));
    }


    Map<String, Object> delegateSteps(McpCaller caller, JsonNode id, JsonNode raw) {
        JsonNode preview = raw.get(PREVIEW);
        boolean plainFalse = preview != null && preview.isBoolean() && !preview.asBoolean();
        if (preview != null && !plainFalse) {
            // 계획 카드다(docs/features/agent/plan-preview/design.md 의 「계획 만들기」). 설정이 꺼져 있으면 인자 오류다
            return plans.delegateSteps(caller, id, raw);
        }
        // preview: false 는 지금 맡기기와 같다
        JsonNode arguments = raw;
        if (preview != null) {
            ObjectNode copied = (ObjectNode)raw.deepCopy();
            copied.remove(PREVIEW);
            arguments = copied;
        }
        JsonNode steps = arguments.get("steps");
        if (!STEPS_FIELDS.containsAll(arguments.propertyNames()) || steps == null || !steps.isArray() || steps.isEmpty()
            || steps.size() > STEPS_PARSE_MAX || !optionalLong(arguments.get(WORK_ID)) || !optionalBoolean(arguments.get("with_user_message"))
            || arguments.hasNonNull("title") && !arguments.get("title").isString()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        List<WorkStep> parsed = new ArrayList<>();
        for (JsonNode step : steps) {
            Optional<WorkStep> value = stepOf(step);
            if (value.isEmpty()) {
                return invalidParams(id, INVALID_ARGUMENTS);
            }
            parsed.add(value.get());
        }
        earlierLogins.delegating(caller.originExecution(), parsed.stream().map(WorkStep::agentCode).toList());
        JsonNode title = arguments.get("title");
        return response(id, tools.delegateSteps(caller, parsed, longOrNull(arguments.get(WORK_ID)),
            title == null || title.isNull() ? null : title.asString(), arguments.path("with_user_message").asBoolean(false)));
    }


    /** 인자는 {@code execution_id}(와 {@code wait_seconds}), {@code work_id}, 아무것도 없음 가운데 하나다. */
    Map<String, Object> status(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode executionId = present(arguments.get(EXECUTION_ID));
        JsonNode workId = present(arguments.get(WORK_ID));
        JsonNode wait = present(arguments.get(WAIT_SECONDS));
        if (!STATUS_FIELDS.containsAll(arguments.propertyNames()) || !optionalLong(executionId) || !optionalLong(workId)
            || wait != null && (!isLong(wait) || wait.longValue() < 0)) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        if (executionId != null) {
            if (workId != null) {
                return invalidParams(id, INVALID_ARGUMENTS);
            }
            Duration waitFor = wait == null ? Duration.ZERO : Duration.ofSeconds(wait.longValue());
            return response(id, tools.status(caller, executionId.longValue(), waitFor));
        }
        if (wait != null) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.workStatus(caller, workId == null ? null : workId.longValue()));
    }


    Map<String, Object> startPlan(McpCaller caller, JsonNode id, JsonNode arguments) {
        return plans.start(caller, id, arguments);
    }


    /** 인자는 정수 {@code execution_id} 나 {@code subtask_id} 하나다. 계획 카드를 켜면 {@code work_id} 도 받는다. */
    Map<String, Object> stop(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (arguments.size() != 1) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        if (arguments.has(WORK_ID)) {
            return plans.stopWork(caller, id, arguments);
        }
        JsonNode executionId = arguments.get(EXECUTION_ID);
        JsonNode subtaskId = arguments.get(SUBTASK_ID);
        if (executionId != null && isLong(executionId)) {
            return response(id, tools.stop(caller, executionId.longValue()));
        }
        if (subtaskId != null && isLong(subtaskId)) {
            return response(id, tools.stopSubtask(caller, subtaskId.longValue()));
        }
        return invalidParams(id, INVALID_ARGUMENTS);
    }


    /** 단계 하나다. 선택 인자의 {@code null} 은 없는 것으로 본다. 모르는 키나 틀린 모양이면 비어 있다. */
    private static Optional<WorkStep> stepOf(JsonNode step) {
        if (step == null || !step.isObject() || !STEP_FIELDS.containsAll(step.propertyNames())
            || step.has("purchase_scope") && (!step.path("purchase_scope").isString() || !Set.of("LOOKUP", "PREPARE", "BUY").contains(step.path("purchase_scope").asString()))
            || !McpRpc.text(step, "key") || !McpRpc.text(step, "name") || !McpRpc.text(step, "agent_code") || !McpRpc.text(step, "task")
            || !optionalLong(step.get("replaces"))) {
            return Optional.empty();
        }
        List<String> afterKeys = new ArrayList<>();
        List<Long> afterSubtasks = new ArrayList<>();
        JsonNode after = step.get("after");
        if (after != null && !after.isNull()) {
            if (!after.isArray()) {
                return Optional.empty();
            }
            for (JsonNode item : after) {
                if (item.isString()) {
                    afterKeys.add(item.asString());
                } else if (isLong(item)) {
                    afterSubtasks.add(item.longValue());
                } else {
                    return Optional.empty();
                }
            }
        }
        return Optional.of(new WorkStep(step.get("key").asString(), step.get("name").asString(), step.get("agent_code").asString(),
            step.get("task").asString(), afterKeys, afterSubtasks, longOrNull(step.get("replaces")), PurchaseScope.read(step.path("purchase_scope").stringValue(null)), purchaseSites(step)));
    }


    /** 사용자가 말한 구매 사이트다. 안내에만 쓰는 값이라 모양이 틀려도 맡기기를 거절하지 않고 읽을 수 있는 글만 상한까지 받는다. */
    static List<String> purchaseSites(JsonNode step) {
        List<String> sites = new ArrayList<>();
        for (JsonNode item : step.path("purchase_sites")) {
            if (item.isString() && !item.asString().isBlank() && sites.size() < McpWorkTools.PURCHASE_SITES_MAX) {
                sites.add(item.asString().strip());
            }
        }
        return sites;
    }


    /** 키가 없거나 {@code null} 이면 null 이다. */
    private static JsonNode present(JsonNode value) {
        return value == null || value.isNull() ? null : value;
    }


    private static boolean isLong(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToLong();
    }


    private static boolean optionalLong(JsonNode value) {
        return value == null || value.isNull() || isLong(value);
    }


    private static boolean optionalBoolean(JsonNode value) {
        return value == null || value.isNull() || value.isBoolean();
    }


    private static Long longOrNull(JsonNode value) {
        return value == null || value.isNull() ? null : value.longValue();
    }
}
