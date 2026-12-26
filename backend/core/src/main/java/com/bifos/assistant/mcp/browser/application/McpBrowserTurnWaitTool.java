package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.lock.application.dto.HeldLogin;
import com.bifos.assistant.browser.lock.application.dto.HeldLogin.State;
import com.bifos.assistant.browser.lock.application.dto.LoginCardWish;
import com.bifos.assistant.browser.lock.application.port.HeldLoginCards;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 하위 작업이 아닌 실행이 브라우저 차례를 그 답 안에서 기다리는 MCP 도구 {@code browser_turn_wait} 다(docs/features/agent/multi-task-card/design.md 의
 * 「브라우저 차례(PR3)」, 설계 DECISION12).
 *
 * <p>도구 판정은 hook 제한 시간 안에 답해야 해 그 안에서 기다릴 수 없다. 그래서 막는 글이 이 도구를 부르게 하고, 이 도구가 짧은 상한까지 기다린다. 그동안 같은
 * profile 의 다른 Control Plane MCP 호출이 뒤에 서므로 상한을 짧게 두고 모델이 되풀이해 부른다. 도구 줄에는 앞에 선 수를 붙인다.
 *
 * <p>같은 대화의 앞 답이 띄운 로그인 카드가 막았으면 기다려도 차례가 오지 않으므로 바로 알린다. 새 글이 그 로그인을 다시 부탁한 것인지, 마쳤다거나 기다려 달라는 말인지는 모델이 정해
 * {@value #LOGIN_CARD} 로 다시 부른다(docs/features/browser/browser-lock/design.md 의 "열린 로그인 카드의 교체").
 */
@Component
@RequiredArgsConstructor
public class McpBrowserTurnWaitTool {

    public static final String NAME = "browser_turn_wait";
    public static final String LOGIN_CARD = "login_card";
    private static final String REPLACE = "replace";
    private static final String KEEP = "keep";
    private static final String KEEP_LOGIN = "사용자의 새 글이 그 로그인을 마쳤다거나 마칠 테니 기다려 달라는 말이면 login_card=keep 으로 이 도구를 한 번 더 부른다. ";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrowserTurnRequests turns;
    private final BrowserToolSites toolSites;
    private final BriefingBrowserScope scope;
    private final HeldLoginCards logins;


    /**
     * 차례가 오거나 상한이 지날 때까지 기다린다. 하위 작업은 기다리지 않고 멈추라고 답한다.
     *
     * @param wish 같은 대화의 로그인 카드가 막았을 때 그 카드에 바라는 것
     */
    public Map<String, Object> await(McpCaller caller, LoginCardWish wish) {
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
        Optional<HeldLogin> login = logins.find(caller.user().id(), caller.executionId(), wish);
        if (login.filter(held -> held.state() == State.OPEN || held.state() == State.FIXED).isPresent()) {
            return loginCardOpen(caller, login.get());
        }
        if (login.filter(held -> held.state() == State.KEPT).isPresent()) {
            return loginKept();
        }
        BrowserTurnAnswer answer = turns.await(caller.originExecution());
        Map<String, Object> body = new LinkedHashMap<>();
        if (login.isPresent() && answer.granted()) {
            body.put("status", "granted");
            body.put("message", afterLogin(login.get()));
            return McpToolService.success(JSON.writeValueAsString(body));
        }
        if (login.isPresent() && answer.reason() == BrowserTurnReason.HELD) {
            boolean handsOn = login.get().state() == State.HANDS_ON;
            toolSites.record(caller.executionId(), caller.context().toolCallId(), "로그인을 확인하는 중이에요", BrowserToolSites.HELD, answer.conversationId());
            body.put("status", handsOn ? "login_checking" : "waiting");
            body.put("message", handsOn
                ? "사용자가 앞서 띄운 로그인 카드에서 로그인하거나 휴대폰 승인을 하는 중이라 카드를 바꾸지 않았다. 이 도구를 되풀이해 부르지 않는다. " + KEEP_LOGIN
                    + "새 글이 다른 일이면 로그인하는 중이라 브라우저를 지금 못 쓴다고 알리고 끝낸다."
                : "앞서 띄운 로그인 카드의 로그인을 확인하는 중이다. 곧 끝나므로 이 도구를 다시 부른다. 사용자가 그만 기다리라고 하면 멈춘다.");
            return McpToolService.success(JSON.writeValueAsString(body));
        }
        switch (answer.reason()) {
            case GRANTED -> {
                body.put("status", "granted");
                body.put("message", "브라우저 차례가 왔다. 막혔던 호출을 다시 한다.");
            }
            case TAKEN, HANDED, GAVE_UP -> {
                String status = switch (answer.reason()) {
                    case TAKEN -> "taken";
                    case HANDED -> "handed";
                    default -> "gave_up";
                };
                if (answer.reason() == BrowserTurnReason.GAVE_UP) {
                    toolSites.record(caller.executionId(), caller.context().toolCallId(), "브라우저를 오래 쓸 수 없어 멈췄어요", BrowserToolSites.GAVE_UP);
                }
                return McpToolService.jsonFailure(Map.of("status", status, "message", BrowserTurnRequests.text(answer.reason(), false)),
                    ToolFailureText.alternative(status, "브라우저를 다시 부르지 않고 지금 단계에서 짧게 끝낸다"));
            }
            case HELD -> {
                toolSites.record(caller.executionId(), caller.context().toolCallId(), "다른 작업이 확인을 기다리고 있어요", BrowserToolSites.HELD, answer.conversationId());
                body.put("status", "waiting");
                body.put("message", BrowserTurnRequests.text(answer.reason(), false));
            }
            case HUMAN -> {
                toolSites.record(caller.executionId(), caller.context().toolCallId(), "브라우저를 돌려주시면 이어 할게요", BrowserToolSites.HUMAN);
                body.put("status", "waiting");
                body.put("ahead", 0);
                body.put("message", "사용자가 브라우저를 쓰는 중이다. 사용자가 돌려주면 차례가 온다. 이 도구를 다시 부른다. 사용자가 그만 기다리라고 하면 멈춘다.");
            }
            case OTHER -> {
                toolSites.record(caller.executionId(), caller.context().toolCallId(), BrowserTurnRequests.waitingText(answer.ahead(), false),
                    BrowserToolSites.OTHER);
                body.put("status", "waiting");
                body.put("ahead", answer.ahead());
                body.put("message", "아직 브라우저 차례가 아니다. 다른 작업이 브라우저를 쓰는 중이다. 이 도구를 다시 부른다. 사용자가 그만 기다리라고 하면 멈춘다.");
            }
        }
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /** 로그인 카드가 붙잡아 기다려도 차례가 오지 않는다. 까닭과 재료를 바로 주고, 같은 로그인인지는 모델이 정하게 한다. */
    private Map<String, Object> loginCardOpen(McpCaller caller, HeldLogin held) {
        toolSites.record(caller.executionId(), caller.context().toolCallId(), "로그인 카드가 열려 있어요", BrowserToolSites.HELD,
            caller.originExecution().conversationId());
        boolean replaceable = held.state() == State.OPEN;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "login_card_open");
        if (!held.site().isBlank()) {
            body.put("site", held.site());
        }
        body.put("opened_minutes_ago", held.openedMinutes());
        body.put("replaceable", replaceable);
        String same = replaceable
            ? "사용자의 새 글이 이 사이트의 로그인이나 연결, 또는 그 로그인으로 하려던 일을 다시 부탁한 것이면 login_card=replace 로 이 도구를 한 번 더 불러 새로 연다. "
            : "이 카드는 새로 열 수 없다. 새 글이 같은 로그인을 부탁한 것이면 열려 있는 카드에서 마치거나 그만두라고 알린다. ";
        body.put("message", "이 대화에서 앞서 띄운 로그인 카드가 열려 있어 브라우저를 쓸 수 없다. 기다려도 차례가 오지 않으므로 이 도구를 되풀이해 부르지 않는다. " + same
            + KEEP_LOGIN + "새 글이 다른 일이면 카드를 바꾸지 않는다. 브라우저 없이 되는 일이면 그대로 하고, 브라우저가 꼭 필요하면 열린 로그인 카드 때문에 지금 못 한다고 바로 알린 뒤 "
            + "그 로그인을 먼저 마칠지, 카드의 「그만할래요」 를 누르고 새 일을 할지 묻고 끝낸다.");
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /** 카드를 그대로 두었다. 로그인이 끝나면 서버가 카드를 띄운 일을 이어 가므로 모델은 기다리지 않는다. */
    private static Map<String, Object> loginKept() {
        return McpToolService.success(JSON.writeValueAsString(Map.of("status", "login_kept", "message",
            "서버가 카드의 화면을 확인했지만 아직 로그인되지 않았다. 카드는 그대로 두었고, 로그인이 끝나면 하던 일을 저절로 이어 간다. 이 도구를 다시 부르거나 로그인 화면을 새로 열지 않는다. "
                + "사용자에게 아직 로그인이 확인되지 않았고, 로그인을 마치면 다시 말하지 않아도 이어 하겠다고 알리고 끝낸다. 코드가 만료됐으면 새로 띄워 달라고 말하면 된다고 덧붙인다.")));
    }


    /** 로그인 카드의 자리를 받은 뒤의 글이다. */
    private static String afterLogin(HeldLogin held) {
        String work = held.delegated() ? "앞 카드를 띄운 맡긴 일은 로그인을 마치면 스스로 이어 가므로 되풀이하지 않는다." : "";
        if (held.state() == State.REPLACED) {
            return "브라우저 차례를 받았다. 앞 로그인 카드의 화면과 코드는 더 쓰지 않는다. 앞에서 쓴 것과 같은 로그인 도구(service_connect 나 로그인 주소를 준 browser_login_needed)로 "
                + "같은 사이트의 로그인 화면을 새로 연다. 새 카드가 뜨면 앞 카드는 새 카드로 바뀐다. 도구가 code 를 주면 그 새 코드를 답의 첫 줄에 적는다. " + work;
        }
        return "앞서 띄운 로그인 카드가 끝나 브라우저 차례를 받았다. 로그인 카드를 바로 다시 띄우지 않는다. 화면을 읽어 로그인됐으면 멈춘 일을 이어 하고, 로그인되지 않았을 때만 로그인을 새로 부탁한다. "
            + work;
    }


    /** {@value #LOGIN_CARD} 인자의 값을 읽는다. 인자가 없으면 읽기만 하고, 모르는 값이면 빈 값이다. */
    public static Optional<LoginCardWish> wish(JsonNode value) {
        if (value == null) {
            return Optional.of(LoginCardWish.ASK);
        }
        return switch (value.asString("")) {
            case REPLACE -> Optional.of(LoginCardWish.REPLACE);
            case KEEP -> Optional.of(LoginCardWish.KEEP);
            default -> Optional.empty();
        };
    }


    public Map<String, Object> definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        schema.put("properties", Map.of(LOGIN_CARD, Map.of("type", "string", "enum", List.of(REPLACE, KEEP), "description",
            "이 도구가 login_card_open 이나 login_checking 으로 답한 뒤에만 준다. replace: replaceable=true 이고 사용자의 새 글이 그 로그인을 다시 부탁한 것이다. 앞 카드를 새 로그인 카드로 바꾼다. "
                + "keep: 새 글이 그 로그인을 마쳤다거나 기다려 달라는 말이다. 카드를 그대로 두고 로그인이 끝나면 하던 일을 이어 간다. 새 글이 다른 일이면 주지 않는다.")));
        schema.put("required", List.of());
        return Map.of("name", NAME, "description",
            "「내 브라우저」 도구나 브라우저를 쓰는 플러그인 도구가 「브라우저 차례가 아니다」 나 「사용자가 브라우저를 쓰는 중이다」 로 막혔을 때만 부른다. "
                + "사용자의 브라우저는 하나라 한 건씩 쓴다. 차례가 오거나 잠시 지날 때까지 기다린다. status 가 granted 면 막혔던 호출을 다시 하고, waiting 이면 "
                + "이 도구를 다시 부른다. login_card_open, login_checking, login_kept 면 되풀이하지 않고 message 를 따른다. taken 이나 handed 면 브라우저를 다시 부르지 않고 짧게 끝낸다. gave_up 이면 너무 오래 기다린 것이라 브라우저를 다시 "
                + "부르지 않고 「브라우저를 오래 쓸 수 없어 멈췄어요. 다시 말씀해 주시면 이어 할게요」 처럼 알리고 끝낸다. 이어 갈 때 쓰던 화면이 사라졌으면 현재 화면에서 할 수 있는 데부터 "
                + "다시 하고 처음부터 다시 했다고 알린다. 맡긴 하위 작업 안에서는 부르지 않는다.",
            "inputSchema", schema);
    }
}
