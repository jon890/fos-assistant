package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.browser.domain.BrowserStrainedException;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices.Reason;
import com.bifos.assistant.mcp.browser.application.dto.BrowserStart;
import com.bifos.assistant.proactive.check.application.BrowserStartPolicy;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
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

    /** 누르거나 조작하는 도중 사람이 카드로 넘겨받아 됐는지 모를 때 {@link #humanHeld} 에 주는 글이다. 시작하기 전에 막혔으면 쓰지 않는다. */
    public static final String UNSURE = "이 조작이 됐는지 확실하지 않다. 화면을 다시 읽고 확인하기 전에는 됐다거나 안 됐다고 말하지 않는다";
    /** 사람이 브라우저를 쥐어 멈춘 상태다. */
    public static final String HUMAN_HELD = "human_held";
    /** 브라우저 차례가 아니라 멈춘 상태다. */
    public static final String NOT_YOUR_TURN = "not_your_turn";
    /** 도구가 도는 도중 사람이 카드로 넘겨받았다가 답이 나가기 전에 마친 상태다. */
    public static final String GIVEN_BACK = "given_back";
    /** 기다려도 차례가 오지 않아 끝내야 할 때의 다음 방법이다. */
    static final String STOP_HERE = "브라우저를 다시 부르지 않고 지금 단계에서 짧게 끝낸다";
    /** 멈춘 도구를 이어 할 때의 순서다. 이미 됐을 수 있는 누르기와 입력을 자동으로 다시 하지 않게 한다. */
    private static final String READ_FIRST = "browser_page_read 로 지금 화면을 먼저 읽고, 아직 되지 않은 일만 이어서 한다. 이미 된 누르기와 입력은 되풀이하지 않는다";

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


    /**
     * 브라우저 차례를 청한다. 차례이면 비어 있고, 아니면 모델에게 줄 도구 실패다. 하위 작업은 멈추고, 그 밖은 차례를 기다리라고 안내한다. 기다려도 차례가 오지 않는
     * 까닭(열린 카드, 포기)이면 기다리라고 하지 않고 끝내라고 한다.
     */
    public Optional<Map<String, Object>> turn(McpCaller caller) {
        boolean subtask = caller.originExecution().subtaskId() != null;
        BrowserTurnAnswer answer = turns.request(caller.originExecution());
        if (answer.granted()) {
            return Optional.empty();
        }
        String next = switch (answer.reason()) {
            case HANDED, EARLIER_CARD, GAVE_UP -> STOP_HERE;
            default -> resources.text(subtask ? BrowserToolText.NOT_YOUR_TURN_SUBTASK_NEXT : BrowserToolText.NOT_YOUR_TURN_NEXT);
        };
        return Optional.of(failed(held(caller, answer.reason(), NOT_YOUR_TURN, BrowserTurnRequests.text(answer.reason(), subtask)), next));
    }


    /**
     * 차례를 받은 도구가 도는 도중에 사람이 브라우저를 쥐어 끝난 결과다. 브라우저 도구는 모두 이 길로 답한다. 차례를 다시 청해 아직 쓰는 중이면 기다리게 하고,
     * 그사이 마쳤으면 화면을 먼저 읽고 다시 하라고 답한다(docs/features/browser/browser-lock/flow.md 의 "도는 도중에 끼어든 카드").
     *
     * @param done 그 도구가 어디까지 했는지의 글. 마침표를 붙이지 않는다
     */
    public Map<String, Object> humanHeld(McpCaller caller, String done) {
        BrowserTurnReason reason = interrupted(caller).reason();
        // 차례를 기다리게 할 때도 끝난 호출을 그대로 다시 하라고 하지 않는다. 이미 됐을 수 있는 동작이라 기다린 뒤에 화면부터 읽는다
        String wait = (caller.originExecution().subtaskId() == null ? "browser_turn_wait 로 기다린다. 차례가 오면 "
            : "지금 단계에서 멈추고 짧게 끝낸다. 이어 할 때는 ") + READ_FIRST;
        return switch (reason) {
            case GRANTED -> failed(new HeldRefusal(GIVEN_BACK, "사용자가 카드로 브라우저를 넘겨받았다가 이미 마쳤다. " + done + ". 멈추지 않고 이어서 한다.", null),
                READ_FIRST);
            case HANDED, GAVE_UP -> failed(held(caller, reason, HUMAN_HELD, done + ". " + BrowserTurnRequests.text(reason, caller.originExecution().subtaskId() != null)),
                "지금 단계에서 짧게 끝낸다. 이어 할 때는 " + READ_FIRST);
            case EARLIER_CARD -> failed(held(caller, reason, HUMAN_HELD, done + ". " + BrowserTurnRequests.EARLIER_CARD), STOP_HERE);
            case HUMAN -> failed(held(caller, reason, HUMAN_HELD, resources.text(BrowserToolText.HUMAN_HELD_MESSAGE, done)), wait);
            case OTHER, HELD -> failed(held(caller, reason, NOT_YOUR_TURN, done + ". 다른 일이 사용자의 브라우저를 쓰고 있다."), wait);
        };
    }


    private BrowserTurnAnswer interrupted(McpCaller caller) {
        try {
            return turns.interrupted(caller.originExecution());
        } catch (RuntimeException ex) {
            // 사람 차지를 다시 읽지 못했다. 사람이 쥔 것으로 두고 기다리게 한다. 기다리는 도구가 다시 본다
            log.warn("browser interrupted turn check failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0);
        }
    }


    /** 다른 일이나 카드가 브라우저를 쓰고 있어 하지 못한 답이다. 쥔 일을 알면 이름, 상태, 링크를 함께 싣는다. */
    private HeldRefusal held(McpCaller caller, BrowserTurnReason reason, String status, String message) {
        return turns.holder(caller.originExecution())
            .map(holder -> new HeldRefusal(status, message + BrowserTurnRequests.guide(holder, reason), holder))
            .orElseGet(() -> new HeldRefusal(status, message, null));
    }


    private static Map<String, Object> failed(HeldRefusal refusal, String next) {
        Map<String, ?> fields = refusal.holder() == null ? Map.of("status", refusal.status(), "message", refusal.message())
            : Map.of("status", refusal.status(), "message", refusal.message(), "holder", refusal.holder());
        return McpToolService.jsonFailure(fields, ToolFailureText.alternative(refusal.status(), next));
    }


    /**
     * 다른 일이나 카드가 브라우저를 쥐어 하지 못한 까닭이다.
     *
     * @param holder 지금 브라우저를 쓰는 일. 알지 못하면 {@code null}
     */
    private record HeldRefusal(String status, String message, @Nullable BrowserHolder holder) {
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
            return browsers.ensureReachable(caller.browserKey()).restarted() ? BrowserStart.RESTARTED : BrowserStart.READY;
        } catch (BrowserStrainedException ex) {
            log.warn("browser start strained executionId={}", caller.executionId());
            return BrowserStart.STRAINED;
        } catch (ApiException ex) {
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
     * 등록부의 브라우저 도구가 일을 시작하기 전에 막힌 까닭이다. 읽기만 하는 범위, 브라우저 사용 설정, 차례를 이 순서로 본다. 막히지 않았으면 비어 있다.
     *
     * @param what 읽기만 하는 범위라서 하지 않은 일의 글. 마침표를 붙이지 않는다
     */
    public Optional<McpToolResult> closed(McpCaller caller, AgentControlStatus status, String what) {
        return readOnlyScope(caller, what)
            .or(() -> status.allowed() ? turn(caller)
                : Optional.of(McpToolService.jsonFailure(refusal(caller, status), ToolFailureText.askUser(status.name().toLowerCase(Locale.ROOT)))))
            .map(BrowserToolAccess::typed);
    }


    /** 옛 도구가 쓰는 결과의 꼴을 등록부의 결과로 바꾼다. */
    private static McpToolResult typed(Map<String, Object> result) {
        Map<?, ?> content = (Map<?, ?>)((List<?>)result.get("content")).getFirst();
        return new McpToolResult((String)content.get("text"), Boolean.TRUE.equals(result.get("isError")));
    }


    /**
     * 도구가 CDP 실패로 끝났다. 탭 렌더러 종료와 끊김을 자원 부족 신호로 센다.
     *
     * @return 탭 렌더러 종료가 연달아 났으면 참이다
     */
    public boolean cdpFailed(McpCaller caller, Throwable error) {
        return browsers.cdpFailed(caller.browserKey(), error);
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
