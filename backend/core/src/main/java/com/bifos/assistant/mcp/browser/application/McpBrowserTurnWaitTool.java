package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 하위 작업이 아닌 실행이 브라우저 차례를 그 답 안에서 기다리는 MCP 도구 {@code browser_turn_wait} 다(docs/features/agent/multi-task-card/design.md 의
 * 「브라우저 차례(PR3)」, 설계 DECISION12).
 *
 * <p>도구 판정은 hook 제한 시간 안에 답해야 해 그 안에서 기다릴 수 없다. 그래서 막는 글이 이 도구를 부르게 하고, 이 도구가 짧은 상한까지 기다린다. 그동안 같은
 * profile 의 다른 Control Plane MCP 호출이 뒤에 서므로 상한을 짧게 두고 모델이 되풀이해 부른다. 도구 줄에는 앞에 선 수를 붙인다.
 */
@Component
@RequiredArgsConstructor
public class McpBrowserTurnWaitTool {

    public static final String NAME = McpToolName.BROWSER_TURN_WAIT.wire();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrowserTurnRequests turns;
    private final BrowserToolSites toolSites;
    private final BriefingBrowserScope scope;


    /** 차례가 오거나 상한이 지날 때까지 기다린다. 하위 작업은 기다리지 않고 멈추라고 답한다. */
    public Map<String, Object> await(McpCaller caller) {
        // 범위가 없는 트리(맡긴 브리핑 실행, 사건 살펴보기)는 거절하고, 범위가 있는 루트는 지금 서비스의 마감만 본다
        BrowserScopeAccess judged = scope.access(caller);
        if (judged.refusal() != null) {
            return judged.refusal();
        }
        if (judged.scoped()) {
            Optional<Map<String, Object>> timeUp = scope.beforeWait(judged.root());
            if (timeUp.isPresent()) {
                return timeUp.get();
            }
        }
        if (caller.originExecution().subtaskId() != null) {
            return McpToolService.jsonFailure(Map.of("status", "subtask", "message", BrowserTurnRequests.SUBTASK_BLOCKED),
                ToolFailureText.alternative("subtask", "기다리지 말고 지금 단계에서 멈추고 짧게 끝낸다"));
        }
        BrowserTurnAnswer answer = turns.await(caller.originExecution());
        Map<String, Object> body = new LinkedHashMap<>();
        switch (answer.reason()) {
            case GRANTED -> {
                body.put("status", "granted");
                body.put("message", "브라우저 차례가 왔다. 막혔던 호출을 다시 한다.");
            }
            case HANDED, EARLIER_CARD, GAVE_UP -> {
                String status = switch (answer.reason()) {
                    case HANDED, EARLIER_CARD -> "handed";
                    default -> "gave_up";
                };
                if (answer.reason() == BrowserTurnReason.GAVE_UP) {
                    toolSites.record(caller.executionId(), caller.context().toolCallId(), "브라우저를 오래 쓸 수 없어 멈췄어요", BrowserToolSites.GAVE_UP);
                }
                body.put("status", status);
                body.put("message", BrowserTurnRequests.text(answer.reason(), false));
                addHolder(caller, answer.reason(), body);
                return McpToolService.jsonFailure(body, ToolFailureText.alternative(status, BrowserToolAccess.STOP_HERE));
            }
            case HELD -> {
                toolSites.record(caller.executionId(), caller.context().toolCallId(), "다른 작업이 확인을 기다리고 있어요", BrowserToolSites.HELD, answer.conversationId());
                body.put("status", "waiting");
                body.put("message", BrowserTurnRequests.text(answer.reason(), false));
            }
            case HUMAN -> {
                toolSites.record(caller.executionId(), caller.context().toolCallId(), BrowserTurnRequests.waitingText(0, true), BrowserToolSites.HUMAN);
                body.put("status", "waiting");
                body.put("ahead", 0);
                body.put("message", "사용자가 다른 카드로 브라우저를 쓰는 중이다. 그 카드를 마치면 차례가 온다. 이 도구를 다시 부른다. 사용자가 그만 기다리라고 하면 멈춘다.");
            }
            case OTHER -> {
                toolSites.record(caller.executionId(), caller.context().toolCallId(), BrowserTurnRequests.waitingText(answer.ahead(), false),
                    BrowserToolSites.OTHER);
                body.put("status", "waiting");
                body.put("ahead", answer.ahead());
                body.put("message", "아직 브라우저 차례가 아니다. 다른 작업이 브라우저를 쓰는 중이다. 이 도구를 다시 부른다. 사용자가 그만 기다리라고 하면 멈춘다.");
            }
        }
        if (!answer.granted()) {
            addHolder(caller, answer.reason(), body);
        }
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /** 지금 브라우저를 쓰는 일을 알면 답에 싣고, 그 값으로 할 수 있는 말을 안내에 붙인다. */
    private void addHolder(McpCaller caller, BrowserTurnReason reason, Map<String, Object> body) {
        turns.holder(caller.originExecution()).ifPresent(holder -> {
            body.put("holder", holder);
            body.computeIfPresent("message", (unused, message) -> message + BrowserTurnRequests.guide(holder, reason));
        });
    }


    public Map<String, Object> definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        schema.put("properties", Map.of());
        schema.put("required", List.of());
        return Map.of("name", NAME, "description",
            "「내 브라우저」 도구나 브라우저를 쓰는 플러그인 도구가 「브라우저 차례가 아니다」 나 「사용자가 브라우저를 쓰는 중이다」 로 막혔을 때만 부른다. "
                + "사용자의 브라우저는 하나라 한 건씩 쓴다. 차례가 오거나 잠시 지날 때까지 기다린다. holder 는 지금 브라우저를 쓰는 일의 "
                + "이름과 상태, 그 대화의 링크다. status 가 granted 면 막혔던 호출을 다시 하고, waiting 이면 "
                + "이 도구를 다시 부르거나 브라우저 없이 할 수 있는 일을 먼저 하거나 holder 를 알리고 끝낸다. holder 의 state 가 awaiting_user 면 사용자가 그 카드를 끝내거나 그만둬야 풀린다. handed 면 브라우저를 다시 부르지 않고 짧게 끝낸다. gave_up 이면 너무 오래 기다린 것이라 브라우저를 다시 "
                + "부르지 않고 「브라우저를 오래 쓸 수 없어 멈췄어요. 다시 말씀해 주시면 이어 할게요」 처럼 알리고 끝낸다. 이어 갈 때 쓰던 화면이 사라졌으면 현재 화면에서 할 수 있는 데부터 "
                + "다시 하고 처음부터 다시 했다고 알린다. 맡긴 하위 작업 안에서는 부르지 않는다.",
            "inputSchema", schema);
    }
}
