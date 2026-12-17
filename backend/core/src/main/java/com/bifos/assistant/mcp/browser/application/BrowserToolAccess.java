package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.browser.domain.BrowserStrainedException;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices.Reason;
import com.bifos.assistant.mcp.browser.application.dto.BrowserStart;
import com.bifos.assistant.proactive.check.application.BrowserStartPolicy;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 브라우저를 켜도 되는 실행에서만 시작을 시도하고 실패한 까닭을 대화에 남긴다. 브라우저를 쓰기 전에 사용자마다 한 건씩 쓰는 차례를 청한다
 * (docs/features/agent/multi-task-card/design.md 의 「브라우저 차례(PR3)」).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserToolAccess {

    private static final Map<AgentControlStatus, BrowserToolText> OFF_REASONS = Map.of(
        AgentControlStatus.FEATURE_OFF, BrowserToolText.FEATURE_OFF_MESSAGE,
        AgentControlStatus.ADMIN_OFF, BrowserToolText.ADMIN_OFF_MESSAGE,
        AgentControlStatus.USER_OFF, BrowserToolText.USER_OFF_MESSAGE);

    private final BrowserStartPolicy policy;
    private final UserBrowserRevival browsers;
    private final BrowserRefusalNotices notices;
    private final BrowserTurnRequests turns;
    private final BriefingBrowserScope scope;
    private final McpBrowserTabDefinitions resources;


    public boolean canStart(McpCaller caller) {
        return policy.canStart(caller.originExecution());
    }


    public boolean writeBlocked(McpCaller caller) {
        return policy.writeBlocked(caller.originExecution());
    }


    /** 다른 일이 브라우저 차례를 쥐었는가. 사람에게 화면을 넘기기 전에 그 화면이 이 일의 것인지 본다. */
    public boolean otherHoldsTurn(McpCaller caller) {
        return turns.otherHolds(caller.originExecution());
    }


    /** 브라우저 차례를 청한다. 차례이면 비어 있고, 아니면 모델에게 줄 도구 실패다. 하위 작업은 멈추고, 그 밖은 차례를 기다리라고 안내한다. */
    public Optional<Map<String, Object>> turn(McpCaller caller) {
        boolean subtask = caller.originExecution().subtaskId() != null;
        return turns.refusal(caller.originExecution()).map(message -> McpToolService.jsonFailure(
            Map.of("status", "not_your_turn", "message", message),
            ToolFailureText.alternative("not_your_turn", subtask ? resources.text(BrowserToolText.NOT_YOUR_TURN_SUBTASK_NEXT) : resources.text(BrowserToolText.NOT_YOUR_TURN_NEXT))));
    }


    /**
     * 브라우저를 켜도 되는 실행이면 켜 둔다. 켜짐으로 보이지만 응답하지 않는 브라우저는 끄고 다시 켠다(user-browser flow 의 「응답하지 않는
     * 브라우저 되살리기」).
     */
    public BrowserStart start(McpCaller caller) {
        return start(caller, false);
    }


    /**
     * {@link #start(McpCaller)} 와 같고, 웹 서비스가 범위인 브리핑 루트의 열기({@code scopedOpen})면 살펴보기 트리여도 켠다(briefing-personalization 설계
     * 「브라우저 켜기와 자리 기다림」).
     */
    public BrowserStart start(McpCaller caller, boolean scopedOpen) {
        if (!scopedOpen && !canStart(caller)) {
            return BrowserStart.READY;
        }
        try {
            return browsers.ensureReachable(caller.user().id()).restarted() ? BrowserStart.RESTARTED : BrowserStart.READY;
        } catch (BrowserStrainedException ex) {
            log.warn("browser start strained executionId={}", caller.executionId());
            return BrowserStart.STRAINED;
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_CAPACITY) {
                post(caller, Reason.BROWSER_CAPACITY);
            }
            log.warn("browser start failed executionId={} kind={}", caller.executionId(), ex.code());
            return BrowserStart.failedWith(ex.code());
        } catch (RuntimeException ex) {
            log.warn("browser start failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return BrowserStart.failedWith(ErrorCode.BROWSER_START_FAILED);
        }
    }


    /**
     * 읽기만 하는 범위(브리핑의 웹 서비스 읽기와 그 [이어 하기] 읽기 turn)나 범위가 없는 살펴보기 트리면 그 거절이다. 카드를 띄워 사람에게 넘기는 도구가 쓴다.
     * 판정하지 않는 실행이면 비어 있다.
     */
    public Optional<Map<String, Object>> readOnlyScope(McpCaller caller, String what) {
        BrowserScopeAccess judged = scope.access(caller);
        if (judged.refusal() != null) {
            return Optional.of(judged.refusal());
        }
        if (!judged.scoped()) {
            return Optional.empty();
        }
        return Optional.of(McpToolService.jsonFailure(Map.of("status", "read_only", "message", "브리핑의 웹 서비스를 읽기만 하는 일이라 " + what + "."),
            ToolFailureText.alternative("read_only", "이 서비스는 그만 읽고 읽지 못했다고 알린다")));
    }


    /**
     * 도구가 CDP 실패로 끝났다. 탭 렌더러 종료와 끊김을 자원 부족 신호로 센다.
     *
     * @return 탭 렌더러 종료가 연달아 났으면 참이다
     */
    public boolean cdpFailed(McpCaller caller, Throwable error) {
        return browsers.cdpFailed(caller.user().id(), error);
    }


    public Map<String, Object> refusal(McpCaller caller, AgentControlStatus status) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status.name().toLowerCase(Locale.ROOT));
        BrowserToolText message = OFF_REASONS.get(status);
        body.put("message", message == null ? null : resources.text(message));
        if (status == AgentControlStatus.USER_OFF) {
            body.put("link", "/connections#browser");
            post(caller, Reason.USER_OFF);
        } else if (status == AgentControlStatus.ADMIN_OFF) {
            post(caller, Reason.ADMIN_OFF);
        }
        return body;
    }


    public void post(McpCaller caller, Reason reason) {
        if (scope.quiet(caller)) {
            // 웹 서비스를 읽는 브리핑 루트는 거절 알림 줄을 남기지 않는다. 답 고치기의 줄이 그 서비스의 까닭을 알린다
            return;
        }
        try {
            notices.post(caller.executionId(), caller.originExecution().conversationId(), reason);
        } catch (RuntimeException ex) {
            log.warn("browser refusal notice failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
        }
    }
}
