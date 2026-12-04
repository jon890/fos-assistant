package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices.Reason;
import com.bifos.assistant.proactive.check.application.BrowserStartPolicy;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 브라우저를 켜도 되는 실행에서만 시작을 시도하고 실패한 까닭을 대화에 남긴다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserToolAccess {

    private static final Map<AgentControlStatus, String> OFF_REASONS = Map.of(
        AgentControlStatus.FEATURE_OFF, "이 서버에서 「내 브라우저」 기능이 꺼져 있다. 브라우저를 다룰 수 없다고 알린다.",
        AgentControlStatus.ADMIN_OFF, "관리자가 에이전트의 브라우저 조작을 꺼 두었다. 관리자에게 부탁하라고 알린다.",
        AgentControlStatus.USER_OFF, "사용자가 에이전트의 브라우저 조작을 꺼 두었다. link 의 화면에서 「에이전트가 쓰게 하기」 를 켜라고 안내한다.");

    private final BrowserStartPolicy policy;
    private final UserBrowserService browsers;
    private final BrowserRefusalNotices notices;


    public boolean canStart(McpCaller caller) {
        return policy.canStart(caller.originExecution());
    }


    public boolean writeBlocked(McpCaller caller) {
        return policy.writeBlocked(caller.originExecution());
    }


    public Optional<ErrorCode> start(McpCaller caller) {
        if (!canStart(caller)) {
            return Optional.empty();
        }
        try {
            browsers.ensureRunning(caller.user().id());
            return Optional.empty();
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_CAPACITY) {
                post(caller, Reason.BROWSER_CAPACITY);
            }
            log.warn("browser start failed executionId={} kind={}", caller.executionId(), ex.code());
            return Optional.of(ex.code());
        } catch (RuntimeException ex) {
            log.warn("browser start failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.of(ErrorCode.BROWSER_START_FAILED);
        }
    }


    public Map<String, Object> refusal(McpCaller caller, AgentControlStatus status) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status.name().toLowerCase(Locale.ROOT));
        body.put("message", OFF_REASONS.get(status));
        if (status == AgentControlStatus.USER_OFF) {
            body.put("link", "/browser");
            post(caller, Reason.USER_OFF);
        } else if (status == AgentControlStatus.ADMIN_OFF) {
            post(caller, Reason.ADMIN_OFF);
        }
        return body;
    }


    public void post(McpCaller caller, Reason reason) {
        try {
            notices.post(caller.executionId(), caller.originExecution().conversationId(), reason);
        } catch (RuntimeException ex) {
            log.warn("browser refusal notice failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
        }
    }
}
