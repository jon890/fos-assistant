package com.bifos.assistant.mcp.tool.browserlogin.application.service;

import com.bifos.assistant.browser.login.application.dto.ValueFillRequest;
import com.bifos.assistant.browser.login.application.service.SavedValueFills;
import com.bifos.assistant.browser.login.domain.type.ValueFillStatus;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.dto.ValueFilled;
import com.bifos.assistant.mcp.browser.application.port.LoginProgress;
import com.bifos.assistant.mcp.browser.application.service.McpLoginResults;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.browserlogin.application.dto.BrowserValueFillArguments;
import com.bifos.assistant.mcp.tool.browserlogin.application.dto.BrowserValueFilled;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Component;

/**
 * 비서가 고른 칸에 저장한 아이디와 비밀번호를 넣는 MCP 도구다(docs/features/browser/assistant-login/design.md 의 "값 넣기 도구"). 인자와 결과에 값이 없다. 화면이
 * 무엇인지, 어느 칸과 단추인지, 로그인이 됐는지는 비서가 판단한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpBrowserValueFillTool implements McpTool<BrowserValueFillArguments> {

    /** 사람이 할 수밖에 없을 때의 다음 방법이다. */
    private static final String ASK_PERSON = "browser_login_needed 로 사용자에게 로그인 카드를 띄운다";

    private final McpBrowserTabTools screens;
    private final SavedValueFills fills;
    private final LoginProgress progress;
    private final McpLoginResults results;


    @Override
    public McpToolName name() {
        return McpToolName.BROWSER_SECRET_FILL;
    }


    @Override
    public int order() {
        return 576;
    }


    @Override
    public String lead() {
        return "Fill the saved username or password into fields you choose.";
    }


    @Override
    public Class<BrowserValueFillArguments> arguments() {
        return BrowserValueFillArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, BrowserValueFillArguments arguments) {
        // 앞 로그인의 결과를 먼저 적는다. 새로 넣은 뒤에 적으면 그 결과가 새로 넣은 값의 것이 된다
        results.report(caller, arguments.loginResult());
        AtomicReference<Map<String, Object>> stopped = new AtomicReference<>();
        return screens.fill(caller, arguments.refs(), (screen, humanHeld) -> fill(new ValueFillRequest(caller.browserKey(),
            progress.workOf(caller.originExecution()).orElse(null), caller.originExecution().id(), screen, arguments.picked(), arguments.submitRef(),
            arguments.keepRef(), humanHeld)), stopped::set)
            .map(McpBrowserValueFillTool::answer).orElseGet(() -> BrowserToolAccess.typed(stopped.get()));
    }


    private ValueFillStatus fill(ValueFillRequest request) {
        try {
            return fills.fill(request);
        } catch (ConcurrencyFailureException ex) {
            // 같은 사이트의 기록을 다른 요청과 함께 고쳤다. 값을 낸 뒤일 수 있어 넣지 않았다고 답하지 않는다
            log.warn("saved value fill record conflicted executionId={}", request.executionId());
            return ValueFillStatus.SUBMITTED_UNKNOWN;
        }
    }


    private static McpToolResult answer(ValueFilled filled) {
        ValueFillStatus status = filled.status();
        return switch (status) {
            case SUBMITTED -> done(filled, "저장한 값을 넣고 고른 단추를 눌렀다. screen 을 읽고 로그인됐는지 판단한다. "
                + "다음 화면 도구를 부를 때 login_result 로 알린다. 로그인된 화면이면 signed_in, 아이디나 비밀번호가 틀렸다는 글이 보이면 rejected 다.");
            case FILLED -> done(filled, "저장한 값을 넣기만 했고 내지 않았다. 다음이나 로그인 단추가 화면에 있으면 따로 누르지 말고, 같은 칸과 그 단추를 submit_ref 로 함께 주어 다시 부른다. 단추를 따로 누르면 이어지는 비밀번호 화면에 저장한 값을 넣지 못할 수 있다.");
            case SUBMITTED_UNKNOWN -> done(filled, "값을 넣었지만 단추가 눌렸는지 확인하지 못했다. screen 을 읽고 로그인됐는지 먼저 판단한다. 화면을 보기 전에 다시 넣지 않는다.");
            case REOPENED -> done(filled, "안전하게 넣으려고 화면을 새로 열었고, 고른 칸이 바로 보이지 않아 넣지 않았다. screen 에서 로그인 칸을 여는 탭이나 단추를 누르고 새 번호로 다시 부른다.");
            case NO_SAVED_VALUE -> refused(filled, "이 사이트에 저장한 로그인이 없다.", ASK_PERSON);
            case NOT_ALLOWED_PAGE -> refused(filled, "저장한 값을 넣을 수 없는 화면이다. 결제 화면이거나 https 가 아니거나 저장한 사이트의 화면이 아니다.", ASK_PERSON);
            case NEW_PASSWORD_PAGE -> refused(filled, "새 비밀번호를 정하는 화면이라 넣지 않았다.", "로그인 화면을 다시 찾는다. 비밀번호를 바꿔야만 하는 사이트면 사용자에게 알린다");
            case OTHER_ACCOUNT -> refused(filled, "비밀번호만 묻는 화면인데 저장한 계정의 화면인지 확인하지 못해 넣지 않았다. 다른 계정이 보이거나, 계정이 보이지 않는데 저장한 아이디를 낸 바로 다음 화면이 아니다.",
                "화면에 다른 계정으로 로그인하는 길이 있으면 눌러 아이디 칸이 있는 화면으로 간다. 아이디를 낸 뒤 약관 같은 화면을 거쳐 왔으면 로그인 첫 화면을 열어 아이디부터 한 번만 다시 넣는다. 둘 다 안 되면 " + ASK_PERSON);
            case PAGE_CHANGED -> refused(filled, "고른 칸이 읽은 때와 달라 넣지 않았다.", "screen 의 새 번호로 칸을 다시 골라 부른다");
            case COVERED -> refused(filled, "고른 칸이나 단추가 다른 것에 가려져 넣지 않았다.", "가린 창을 닫거나 접힌 곳을 연 뒤 다시 부른다");
            case HUMAN_HELD -> refused(filled, "로그인 카드가 이 화면에서 사용자를 기다려 넣지 않았다.", "카드를 마치거나 그만둔 뒤 다시 부른다");
            case ATTEMPTS_USED -> refused(filled, "이 일에서 저장한 비밀번호를 넣을 수 있는 횟수를 다 썼다. 다시 부르지 않는다.", ASK_PERSON);
            case ALREADY_REJECTED -> refused(filled, "저장한 비밀번호를 사이트가 받지 않은 적이 있어 넣지 않는다.", ASK_PERSON);
        };
    }


    private static McpToolResult done(ValueFilled filled, String message) {
        return McpToolResult.json(new BrowserValueFilled(filled.status().code(), message, filled.screen()));
    }


    private static McpToolResult refused(ValueFilled filled, String message, String next) {
        return McpToolResult.failed(new BrowserValueFilled(filled.status().code(), message, filled.screen()),
            ToolFailureText.alternative(filled.status().code(), next));
    }
}
