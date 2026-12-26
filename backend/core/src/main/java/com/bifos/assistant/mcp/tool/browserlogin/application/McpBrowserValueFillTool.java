package com.bifos.assistant.mcp.tool.browserlogin.application;

import com.bifos.assistant.browser.login.application.SavedValueFills;
import com.bifos.assistant.browser.login.application.dto.ValueFillRequest;
import com.bifos.assistant.browser.login.domain.type.ValueFillStatus;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.ValueFilled;
import com.bifos.assistant.mcp.browser.application.port.LoginProgress;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.McpLoginResults;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.browserlogin.application.dto.BrowserValueFillArguments;
import com.bifos.assistant.mcp.tool.browserlogin.application.dto.BrowserValueFilled;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;

/**
 * 비서가 고른 칸에 저장한 아이디와 비밀번호를 넣는 MCP 도구다(docs/features/browser/assistant-login/design.md 의 "값 넣기 도구"). 인자와 결과에 값이 없다. 화면이
 * 무엇인지, 어느 칸과 단추인지, 로그인이 됐는지는 비서가 판단한다.
 */
@McpToolBean
@RequiredArgsConstructor
public class McpBrowserValueFillTool {

    public static final String NAME = "browser_secret_fill";
    /** 사람이 할 수밖에 없을 때의 다음 방법이다. */
    private static final String ASK_PERSON = "browser_login_needed 로 사용자에게 로그인 카드를 띄운다";

    private final McpBrowserTabTools screens;
    private final SavedValueFills fills;
    private final LoginProgress progress;
    private final McpLoginResults results;


    @McpTool(name = NAME, order = 576, lead = "Fill the saved username or password into fields you choose.")
    public McpToolResult fill(McpCaller caller, BrowserValueFillArguments arguments) {
        results.report(caller, arguments.loginResult());
        AtomicReference<Map<String, Object>> stopped = new AtomicReference<>();
        return screens.fill(caller, arguments.refs(), screen -> fills.fill(new ValueFillRequest(caller.browserKey(),
            progress.workOf(caller.originExecution()).orElse(null), caller.originExecution().id(), screen, arguments.picked(), arguments.submitRef(),
            arguments.keepRef())), stopped::set)
            .map(McpBrowserValueFillTool::answer).orElseGet(() -> BrowserToolAccess.typed(stopped.get()));
    }


    private static McpToolResult answer(ValueFilled filled) {
        ValueFillStatus status = filled.status();
        return switch (status) {
            case SUBMITTED -> done(filled, "저장한 값을 넣고 고른 단추를 눌렀다. screen 을 읽고 로그인됐는지 판단한다. "
                + "다음 화면 도구를 부를 때 login_result 로 알린다. 로그인된 화면이면 signed_in, 아이디나 비밀번호가 틀렸다는 글이 보이면 rejected 다.");
            case FILLED -> done(filled, "저장한 값을 넣기만 했다. 로그인 단추를 눌러 마저 진행한다.");
            case SUBMITTED_UNKNOWN -> done(filled, "값을 넣었지만 단추가 눌렸는지 확인하지 못했다. screen 을 읽고 로그인됐는지 먼저 판단한다. 화면을 보기 전에 다시 넣지 않는다.");
            case REOPENED -> done(filled, "안전하게 넣으려고 화면을 새로 열었고, 고른 칸이 바로 보이지 않아 넣지 않았다. screen 에서 로그인 칸을 여는 탭이나 단추를 누르고 새 번호로 다시 부른다.");
            case NO_SAVED_VALUE -> refused(filled, "이 사이트에 저장한 로그인이 없다.", ASK_PERSON);
            case NOT_ALLOWED_PAGE -> refused(filled, "저장한 값을 넣을 수 없는 화면이다. 결제 화면이거나 https 가 아니거나 저장한 사이트의 화면이 아니다.", ASK_PERSON);
            case NEW_PASSWORD_PAGE -> refused(filled, "새 비밀번호를 정하는 화면이라 넣지 않았다.", "로그인 화면을 다시 찾는다. 비밀번호를 바꿔야만 하는 사이트면 사용자에게 알린다");
            case OTHER_ACCOUNT -> refused(filled, "비밀번호만 묻는 화면인데 저장한 계정의 화면인지 확인하지 못해 넣지 않았다. 다른 계정이 보이거나, 바로 앞 화면에 저장한 아이디를 넣지 않았고 계정이 온전히 보이지 않는다.",
                "화면에 다른 계정으로 로그인하는 길이 있으면 눌러 아이디 칸이 있는 화면으로 간다. 없으면 " + ASK_PERSON);
            case PAGE_CHANGED -> refused(filled, "고른 칸이 읽은 때와 달라 넣지 않았다.", "screen 의 새 번호로 칸을 다시 골라 부른다");
            case COVERED -> refused(filled, "고른 칸이나 단추가 다른 것에 가려져 넣지 않았다.", "가린 창을 닫거나 접힌 곳을 연 뒤 다시 부른다");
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
