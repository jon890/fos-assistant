package com.bifos.assistant.mcp.tool.browserlogin.application.service;

import com.bifos.assistant.browser.login.application.dto.ValueFillRequest;
import com.bifos.assistant.browser.login.application.service.SavedValueFills;
import com.bifos.assistant.browser.login.domain.type.ValueFillStatus;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.SecretFillScreen;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.browserlogin.application.dto.BrowserSecretFillArguments;
import com.bifos.assistant.mcp.tool.browserlogin.application.dto.BrowserSecretFillResult;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 비서가 고른 로그인 칸의 번호만 받아, 값은 브라우저 서비스로 보낸다. */
@Component
@RequiredArgsConstructor
public class McpBrowserSecretFillTool implements McpTool<BrowserSecretFillArguments> {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String CARD = "browser_login_needed 로 사용자에게 로그인 카드를 띄운다.";

    private final McpBrowserTabTools browser;
    private final SavedValueFills fills;


    @Override
    public McpToolName name() {
        return McpToolName.BROWSER_SECRET_FILL;
    }


    @Override
    public int order() {
        return 577;
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.BRIEFING_ROOT_IN_CHECK);
    }


    @Override
    public Class<BrowserSecretFillArguments> arguments() {
        return BrowserSecretFillArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, BrowserSecretFillArguments arguments) {
        if (!browser.briefing(caller)
            && (caller.fromUnattendedWork() || caller.originExecution().conversationId() == null || BrowserTurnKeys.approval(caller.browserKey().work()))) {
            return McpToolResult.failed(ToolFailureText.alternative("not_allowed_page", "이 작업에는 기존 로그인 절차를 사용한다."));
        }
        browser.reportLogin(caller, arguments.loginResult());
        SecretFillScreen result = browser.fillSecret(caller, arguments.refs(), arguments.presses(), arguments.money(),
            screen -> fill(new ValueFillRequest(caller.browserKey(), caller.browserKey().work(), caller.executionId(), screen,
                arguments.picked(), arguments.submitRef(), arguments.keepRef(), browser.briefing(caller))));
        if (result.status() == null) {
            return result.screen();
        }
        ValueFillStatus status = result.status();
        var body = new BrowserSecretFillResult(status.code(), message(status), jsonScreen(result.screen()));
        return status.entered() || status == ValueFillStatus.REOPENED ? McpToolResult.external(body)
            : McpToolResult.externalFailed(body, ToolFailureText.alternative(status.code(), message(status)));
    }


    private ValueFillStatus fill(ValueFillRequest request) {
        try {
            return fills.fill(request);
        } catch (ConcurrencyFailureException ex) {
            // 값을 내기 뒤에 기록만 겹쳤을 수 있으므로, 내지 않았다고 답하지 않는다.
            return ValueFillStatus.SUBMITTED_UNKNOWN;
        }
    }


    private static String jsonScreen(McpToolResult screen) {
        try {
            return JSON.readTree(screen.text()).toString();
        } catch (JacksonException ex) {
            return "null";
        }
    }


    private static String message(ValueFillStatus status) {
        return switch (status) {
            case SUBMITTED -> "저장한 값을 넣고 고른 단추를 눌렀다. screen 을 읽고 결과를 login_result 로 알린다.";
            case FILLED -> "저장한 값을 넣었다. 제출하려면 같은 칸과 제출 단추를 submit_ref 로 골라 다시 부른다.";
            case SUBMITTED_UNKNOWN -> "제출됐는지 확인하지 못했다. 화면을 읽기 전에는 값을 다시 넣지 않는다.";
            case REOPENED -> "화면을 새로 열었다. 화면을 읽고 입력 칸이 보이면 새 번호로 고른다.";
            case NO_SAVED_VALUE, ALREADY_REJECTED, OTHER_ACCOUNT, ATTEMPTS_USED -> CARD;
            case NEEDS_PERSON -> "앞서 이 사이트에 값을 냈지만 로그인을 마쳤다고 확인하지 못했거나, 휴대폰 승인이나 인증번호처럼 사람이 할 단계가 있었다. 지금은 그 단계를 할 사람이 없어 값을 넣지 않았다. "
                + "다른 방식으로도 로그인하지 말고 browser_login_needed 를 부른다.";
            case NOT_ALLOWED_PAGE -> "저장한 값을 자동으로 넣을 수 없다. 로그인 화면이면 " + CARD + " 결제나 인증 화면이면 화면의 안내를 따른다.";
            case NEW_PASSWORD_PAGE -> "새 비밀번호를 정하는 화면이다. 로그인을 계속할 수 없으면 사용자에게 알린다.";
            case PAGE_CHANGED, COVERED -> "지금 화면을 확인해 가린 곳을 열거나 로그인 칸을 새 번호로 고른다.";
            case HUMAN_HELD -> "사용자가 화면을 쓰고 있다. 카드를 마친 뒤 화면을 읽는다.";
        };
    }
}
