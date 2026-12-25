package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.login.domain.type.WayKind;
import com.bifos.assistant.mcp.tool.login.application.dto.LoginMethodResult;
import com.bifos.assistant.mcp.tool.login.application.port.LoginMethodRequests;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeRoot;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.LoginCardResult;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 비서가 읽은 화면에 로그인이 필요하다고 알리는 MCP 도구다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서의 로그인 알림」, 스펙 REQ25,
 * 설계 DECISION43).
 *
 * <p>서버는 그 탭이 이 실행이 볼 수 있는 탭 목록에 있고 최상위 화면이 {@code https} 인지만 보고, 그 화면의 첫 판단({@link LoginPages#screen})이 로그인 화면이
 * 아니라고 하면 카드를 내지 않는다. 같은 실행과 탭으로 이미 띄운 카드가 있으면 판단 없이 그 카드를 가리킨다. 그 밖에는 저장한 로그인으로 다시 로그인해 보고,
 * 안 되면 대화에 로그인 카드를 띄운다({@link BrowserLoginRequests#requestLogin}). 판단이 실패해도 카드를 띄운다. 비서가 이미 로그인이 필요하다고 봤고, 카드가
 * 자기 판단을 다시 해 칸을 찾지 못하면 「화면 열기」 를 보인다(스펙 DECISION76). 결과에 화면 글을 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpBrowserLoginNeededTool {
    private final RunRetryBudget retries = new RunRetryBudget();
    public static final String NAME = "browser_login_needed";
    /** 계정 화면을 열어 보니 이미 로그인돼 카드를 띄우지 않았을 때 결과의 {@code status} 다. */
    public static final String ALREADY_LOGGED_IN = "already_logged_in";
    /** 카드를 띄웠을 때 결과의 {@code status} 다. */
    public static final String LOGIN_REQUIRED = "login_required";
    /** 사람이 무엇을 하면 되는지 비서가 쓰는 선택 인자다(docs/features/browser/handoff-screen/design.md 의 「서버의 비서 글(3번)」 1). */
    public static final String MESSAGE = "message";
    /** 화면을 보기 전에 알릴 때 그 사이트의 로그인 주소다(in-chat-login 설계 「PR10 저장한 로그인 먼저」 의 도구 인자). 선택 인자다. */
    public static final String URL = "url";
    /**
     * 로그인이 필요한 그 일의 계정 화면 주소(주문 내역, 내 정보)다. 선택 인자이고 {@link #URL} 과 함께만 받는다. 있으면 로그인 주소보다 먼저 사용자 브라우저의 로그인
     * 상태로 열어 이미 로그인됐는지 본다(in-chat-login 설계 「로그인 알림 앞의 계정 화면 확인」).
     */
    public static final String ACCOUNT = "account";
    /** 사용자가 대화에서 로그인 방법을 말했을 때 열린 카드를 그 방법으로 바꾸는 선택 인자다. {@link #URL}, {@link #ACCOUNT}, {@link #MESSAGE} 와 함께 받지 않는다. */
    public static final String METHOD = "method";
    /** 카드에서 하나로 정해지는 방법만 받는다. 간편 로그인은 단추가 여럿일 수 있어 사용자가 카드에서 고른다. */
    public static final List<WayKind> METHODS = List.of(WayKind.ID, WayKind.CODE, WayKind.QR);
    /** 다시 불러도 풀리지 않는 까닭으로 카드를 띄우지 못했다. 비서에게는 로그인이 필요하다고만 알린다. */
    private static final String REFUSED = "refused";
    /** 화면 열기가 사람이나 다른 일 때문에 멈췄다는 답의 상태다. */
    private static final Set<String> STOPPED = Set.of(BrowserToolAccess.HUMAN_HELD, BrowserToolAccess.NOT_YOUR_TURN, BrowserToolAccess.GIVEN_BACK);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String WAIT = "사용자가 카드에서 로그인을 마치면 이어 가라는 메시지가 온다. 그 전에는 이 화면을 다시 읽거나 조작하지 않는다. 끝났다고 말하지 않는다. "
        + "로그인 칸, 2단계 인증, 동의, 오류 글처럼 화면에서 본 근거를 한 문장 덧붙여 카드에서 로그인해 달라고 알린다. "
        + "로그인 방법이 여럿이면 카드가 방법을 고르게 하므로, 아이디와 비밀번호를 넣으라고 정해 말하지 않고 카드에서 편한 방법을 골라 달라고 한다. "
        + "사용자가 대화에서 코드, QR, 아이디처럼 방법을 말하면 이 도구를 method 만 넣어 부른다.";
    /** 앱에 넣을 코드나 인증번호를 말하는 글이다. 이 글이 있는데 코드가 없으면 사이트가 아직 불러오는 중일 수 있다. */
    private static final Pattern CODE_NAME = Pattern.compile("인증\\s*코드|인증\\s*번호|숫자\\s*코드|verification code", Pattern.CASE_INSENSITIVE);
    private static final int CODE_READS = 5;
    private static final Duration CODE_GAP = Duration.ofMillis(600);
    private static final String CODE = "code 는 사이트가 휴대폰 앱에 넣으라고 띄운 숫자다. 답의 첫 줄에 code 를 굵게 그대로 적고, 어느 앱의 어느 메뉴에 넣는지 알린다. "
        + "코드를 읽지 못했다거나 카드에서 확인하라고 하지 않는다. 코드를 기억이나 다른 도구에 적지 않는다. ";
    /** 로그인 주소로 알린 결과가 줄을 남기지 않을 때(이미 로그인됨, 다시 로그인함) 덧붙인다. 다시 부르면 작업 탭이 또 로그인 주소로 옮겨 간다. */
    private static final String ONCE = " 이 실행에서 같은 사이트로 이 도구를 다시 부르지 않는다.";
    private static final String ASK_USER = "사용자에게 그 사이트 로그인이 필요해 멈췄다고 짧게 알린다. 어디서 로그인하라고 따로 안내하지 않는다.";
    private final BrowserAgentControl control;
    private final BrowserToolAccess access;
    private final BrowserTabControl tabs;
    private final LoginPages pages;
    private final BrowserLoginRequests requests;
    private final BrowserToolSites toolSites;
    private final McpBrowserTabTools pageTools;
    private final BriefingBrowserScope scope;
    private final McpBrowserTabDefinitions resources;
    private final BrowserWorkPages workPages;
    private final BrowserOwnedSites ownedSites;
    private final LoginMethodRequests methods;


    /** 사용자가 대화에서 말한 방법으로 이 대화의 열린 로그인 카드를 바꾼다. 카드를 새로 띄우지 않는다. */
    public Map<String, Object> method(McpCaller caller, WayKind kind) {
        BrowserScopeAccess judged = scope.access(caller);
        if (judged.refusal() != null) {
            return judged.refusal();
        }
        Long conversationId = caller.originExecution().conversationId();
        if (conversationId == null) {
            return failure("no_conversation", "카드를 보일 대화가 없는 실행이라 로그인 방법을 바꾸지 않았다. " + ASK_USER);
        }
        Optional<UUID> card = requests.blockingLogin(caller.user(), conversationId);
        if (card.isEmpty()) {
            return McpToolService.success(JSON.writeValueAsString(Map.of("status", "no_login_card", "message",
                "이 대화에 열린 로그인 카드가 없다. 로그인이 필요하면 method 없이 이 도구를 불러 카드를 띄운다.")));
        }
        try {
            return chosen(methods.choose(caller.user(), conversationId, card.get(), kind), kind);
        } catch (ApiException ex) {
            log.info("browser login method not changed executionId={} kind={}", caller.executionId(), ex.code());
            return McpToolService.jsonFailure(Map.of("status", "method_unconfirmed", "message", "카드가 다른 일을 처리하는 중이거나 방금 닫혀 로그인 방법을 바꾸지 못했다."),
                ToolFailureText.askUser("method_unconfirmed"));
        }
    }


    private static Map<String, Object> chosen(LoginMethodResult result, WayKind kind) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", result.status());
        body.put("method", kind.wire());
        if (!result.offered().isEmpty()) {
            body.put("offered", result.offered().stream().map(WayKind::wire).toList());
        }
        if (result.code() != null) {
            body.put("code", result.code());
        }
        body.put("message", switch (result.status()) {
            case LoginMethodRequests.CHANGED -> result.code() != null
                ? "카드를 코드로 바꿨다. code 를 답에 그대로 적고, 그 사이트의 휴대폰 앱에 넣어 승인해 달라고 알린다. 코드는 곧 바뀔 수 있으니 카드에 보이는 것이 최신이라고 덧붙인다. 코드를 기억이나 다른 도구에 적지 않는다."
                : "카드를 그 방법으로 바꿨다. 카드에서 이어서 로그인해 달라고 알린다. 카드에 보이는 코드나 QR 을 봤다고 말하지 않는다.";
            case LoginMethodRequests.NOT_OFFERED -> "지금 카드의 화면에서 그 방법을 찾지 못해 카드를 그대로 두었다. offered 에 있는 방법 가운데 카드에서 골라 달라고 알린다. offered 가 없으면 카드에 보이는 대로 로그인해 달라고 알린다.";
            default -> "그 방법을 골랐지만 사이트 화면에 나오지 않았다. 카드에서 다른 방법을 고르거나 화면 열기로 로그인해 달라고 알린다.";
        });
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /**
     * 지금 화면에 로그인 카드를 청한다. {@code message} 는 넘겨받은 화면의 한 줄에 보일 비서 글 원문이고 없으면 null 이다. {@code url} 이 있으면 화면을 보기
     * 전의 알림이다. 그 주소를 이 실행의 탭에 열고 저장한 로그인부터 확인한다({@link #notifyAt}). 없으면 null 이다.
     */
    public Map<String, Object> notify(McpCaller caller, String message, String url) {
        return notify(caller, message, url, null);
    }


    /** {@link #notify(McpCaller, String, String)} 와 같고, {@code account} 가 있으면 로그인 주소를 열기 전에 그 계정 화면으로 이미 로그인됐는지 본다. */
    public Map<String, Object> notify(McpCaller caller, String message, String url, String account) {
        // 범위가 없는 트리(맡긴 브리핑 실행, 사건 살펴보기)는 브라우저 도구를 모두 거절한다
        BrowserScopeAccess judged = scope.access(caller);
        if (judged.refusal() != null) {
            return judged.refusal();
        }
        BrowserScopeRoot root = judged.root();
        // 브리핑 루트는 카드를 띄우지 않으므로 카드를 보일 대화를 따지지 않는다
        boolean briefing = root != null && root.briefing();
        if (!briefing && caller.originExecution().conversationId() == null) {
            return failure("no_conversation", "카드를 보일 대화가 없는 실행이라 로그인 카드를 띄우지 않았다. " + ASK_USER);
        }
        AgentControlStatus status = control.status(caller.user());
        if (!status.allowed()) {
            return McpToolService.jsonFailure(access.refusal(caller, status), ToolFailureText.askUser(status.name().toLowerCase(Locale.ROOT)));
        }
        Optional<Map<String, Object>> notYourTurn = access.turn(caller);
        if (notYourTurn.isPresent()) {
            return notYourTurn.get();
        }
        try {
            if (url != null) {
                return notifyAt(caller, url, message, briefing ? root : null, account);
            }
            if (root != null) {
                // 범위가 있는 루트는 이번에 연 화면에서만 알린다
                Optional<Map<String, Object>> notOpened = scope.beforeScreen(root, caller.browserKey());
                if (notOpened.isPresent()) {
                    return notOpened.get();
                }
            }
            return tabs.current(caller.browserKey()).map(page -> {
                if (root != null) {
                    Optional<Map<String, Object>> outside = scope.onPage(root, caller, page.id(), WebHosts.host(page.url()));
                    if (outside.isPresent()) {
                        return outside.get();
                    }
                }
                return briefing ? unattended(caller, root, page.id()) : notifyListed(caller, page.id(), message);
            }).orElseGet(() -> browserStopped("브라우저가 꺼져 있어 로그인 카드를 띄우지 않았다."));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                return access.humanHeld(caller, "로그인 카드를 띄우지 않았다");
            }
            if (ex.code() == ErrorCode.BROWSER_LOGIN_BUSY) {
                Map<String, Object> busy = new LinkedHashMap<>(Map.of("status", "login_busy", "waiting", true, "screen", "내 브라우저",
                    "message", "현재 로그인이나 화면 조작의 종료를 확인하지 못했다. 진행 중인 일이 끝나기를 기다린다."));
                requests.blockingLogin(caller.user(), caller.originExecution().conversationId()).ifPresent(id -> busy.put("cardId", id.toString()));
                return McpToolService.jsonFailure(busy,
                    ToolFailureText.alternative("login_busy", "browser_turn_wait 로 차례를 기다린 뒤 화면을 다시 확인한다."));
            }
            log.warn("browser login needed failed executionId={} kind={}", caller.executionId(), ex.code());
            return unavailable();
        } catch (RuntimeException ex) {
            log.warn("browser login needed failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return unavailable();
        }
    }


    /**
     * 비서가 화면을 보기 전에 그 사이트의 로그인 주소로 알린다(in-chat-login 설계 「PR10 저장한 로그인 먼저」, 스펙 REQ36, DECISION100 부터 DECISION102).
     * 공개 웹 주소, {@code https}, OAuth 승인 요청이 아닌 주소만 연다. 같은 실행과 사이트로 이미 띄운 카드가 있으면 열지 않고 그
     * 카드를 가리킨다. 그 밖에는 화면 열기 도구와 같은 길로 이 실행의 탭에 열고, 저장한 로그인으로 로그인하거나 카드를 띄운다. 쿠키로 이미 로그인된 화면이면
     * {@code not_login} 이다. 사이트 이름과 로그인 주소 목록은 서버에 없다.
     */
    private Map<String, Object> notifyAt(McpCaller caller, String url, String message, BrowserScopeRoot briefingRoot, String account) {
        try {
            BrowserTabControl.requireWebAddress(url);
            URI.create(url);
        } catch (IllegalArgumentException ex) {
            // URI 로 읽지 못하는 글자가 든 주소도 공개 웹 주소로 열 수 없다
            return failure("invalid_url", "공개 웹 주소가 아니라 로그인 카드를 띄우지 않았다. " + ASK_USER);
        }
        if (!https(url)) {
            return failure("not_https", "https 가 아닌 주소라 로그인 카드를 띄우지 않았다. " + ASK_USER);
        }
        Optional<Map<String, Object>> oauth = LoginScreenGuard.oauth(url, resources);
        if (oauth.isPresent()) {
            return oauth.get();
        }
        String host = WebHosts.host(url);
        String site = LoginSites.site(host).orElse(host);
        Optional<LoginCardResult> existing = requests.existingAt(caller.user(), caller.originExecution().id(), site);
        if (existing.isPresent()) {
            return answer(existing.get(), site);
        }
        // 로그인 주소를 여는 것은 비서의 일이 아니다. 계정 화면 확인과 로그인 주소 열기 전에 일하던 주소를 작업 주소로 남긴다
        Optional<String> working = tabs.current(caller.browserKey()).flatMap(page -> workPages.last(caller.browserKey(), page.id()));
        if (account != null && briefingRoot == null) {
            Optional<Map<String, Object>> checked = checkAccount(caller, account, site, message);
            if (checked.isPresent()) {
                return checked.get();
            }
        }
        Map<String, Object> opened = pageTools.open(caller, url);
        if (!openedPage(opened)) {
            return opened;
        }
        Optional<String> tab = tabs.current(caller.browserKey()).map(page -> page.id());
        tab.ifPresent(id -> working.ifPresentOrElse(work -> workPages.visit(caller.browserKey(), id, work), () -> workPages.forget(caller.browserKey(), id)));
        if (tab.isEmpty()) {
            return browserStopped("브라우저가 꺼져 있어 로그인 카드를 띄우지 않았다.");
        }
        // 막 연 화면이 자리를 잡은 뒤 판단하거나 멈춘 탭으로 적는다
        pages.settle(caller.browserKey(), tab.get());
        toolSites.record(caller.executionId(), caller.context().toolCallId(), site);
        if (briefingRoot != null) {
            return unattended(caller, briefingRoot, tab.get());
        }
        Optional<String> code = shownCode(caller, tab.get(), site);
        Optional<LoginCardResult> card = requestAt(caller, tab.get(), site, message, false);
        if (card.filter(result -> result.is(BrowserLoginRequests.NOT_LOGIN)).isPresent()) {
            return McpToolService.success(JSON.writeValueAsString(Map.of("status", "not_login", "site", site, "message",
                "이미 로그인된 화면이라 카드를 띄우지 않았다. browser_page_read 로 화면을 다시 읽고 맡은 일을 이어 간다." + ONCE)));
        }
        return card.map(result -> requested(result, site, code, ONCE)).orElseGet(() -> cardRetry(caller));
    }


    /** {@code https} 주소인가. 세로줄, 중괄호, 캐럿(^)처럼 URI 로 읽지 못하는 글자가 든 주소는 아니다. */
    private static boolean openedPage(Map<String, Object> result) {
        if (Boolean.TRUE.equals(result.get("isError"))) {
            return false;
        }
        return "ok".equals(status(result));
    }


    private static String status(Map<String, Object> result) {
        String text = JSON.valueToTree(result.get("content")).path(0).path("text").asString("{}");
        return JSON.readTree(text).path("status").asString("");
    }


    private static boolean https(String address) {
        try {
            return "https".equalsIgnoreCase(URI.create(address).getScheme());
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }


    /**
     * 로그인 주소를 열기 전에 그 일의 계정 화면을 사용자 브라우저의 로그인 상태로 연다(in-chat-login 설계 「로그인 알림 앞의 계정 화면 확인」, 사용자 결정 2026-12-16).
     * 로그인 판단이 로그인 화면이 아니라고 보면(계정 내용이 보임) 카드 없이 {@code already_logged_in} 이고 탭은 그 계정 화면에 둔다. 로그인 화면이면 그 화면에서
     * 저장한 로그인부터 확인하고 안 되면 카드를 띄운다. 주소가 경계 밖이거나 열지 못했거나 사이트의 오류 페이지거나 판단이 실패하면 빈 값이고, 부르는 쪽이 지금처럼 로그인 주소로 연다.
     * 사이트 이름과 계정 화면 주소 목록은 서버에 없다. 판단만 본다.
     */
    private Optional<Map<String, Object>> checkAccount(McpCaller caller, String account, String site, String message) {
        try {
            BrowserTabControl.requireWebAddress(account);
        } catch (IllegalArgumentException ex) {
            log.info("browser login account check skipped reason=invalid_url");
            return Optional.empty();
        }
        String host = WebHosts.host(account);
        if (!https(account) || !site.equals(LoginSites.site(host).orElse(host))
            || LoginScreenGuard.oauth(account, resources).isPresent()) {
            log.info("browser login account check skipped reason=outside site={}", site);
            return Optional.empty();
        }
        Map<String, Object> opened = pageTools.openAccount(caller, account);
        if (STOPPED.contains(status(opened))) {
            // 사람이 가져가 멈춘 답이다. 버리고 로그인 주소로 가면 멈춘 일을 적고도 비서가 계속 돈다
            return Optional.of(opened);
        }
        if (Boolean.TRUE.equals(opened.get("isError"))) {
            log.info("browser login account check skipped reason=open_failed site={}", site);
            return Optional.empty();
        }
        if (!openedPage(opened)) {
            return Optional.of(opened);
        }
        Optional<String> tab = tabs.current(caller.browserKey()).map(page -> page.id());
        if (tab.isEmpty()) {
            return Optional.empty();
        }
        pages.settle(caller.browserKey(), tab.get());
        toolSites.record(caller.executionId(), caller.context().toolCallId(), site);
        LoginScreenCheck screen = pages.screenForLoginRequest(caller.browserKey(), caller.originExecution().id(), caller.originExecution().treeRootId(), tab.get(), true);
        log.info("browser login account check site={} verdict={}", site, screen.verdict());
        if (!site.equals(screen.site())) {
            // 계정 화면이 다른 등록 도메인으로 옮겨 갔다. 그 화면으로 이 사이트의 로그인 여부를 말하지 않고 로그인 주소로 간다
            log.info("browser login account check skipped reason=other_site site={}", site);
            return Optional.empty();
        }
        if (screen.verdict() == ScreenVerdict.NOT_LOGIN) {
            return Optional.of(McpToolService.success(JSON.writeValueAsString(Map.of("status", ALREADY_LOGGED_IN, "site", site, "message",
                "계정 화면이 로그인된 상태로 열려 카드를 띄우지 않았다. browser_page_read 로 지금 화면을 읽고 맡은 일을 이어 간다." + ONCE))));
        }
        if (screen.verdict() != ScreenVerdict.LOGIN) {
            return Optional.empty();
        }
        // 계정 화면이 로그인 화면으로 옮겨 갔다. 로그인 주소를 다시 열지 않고 그 화면에서 저장한 로그인부터 확인한다
        Optional<String> code = shownCode(caller, tab.get(), site);
        Optional<LoginCardResult> card = requestAt(caller, tab.get(), site, message, screen.siteBlocked());
        if (card.isEmpty()) {
            return Optional.of(cardRetry(caller));
        }
        if (card.get().is(BrowserLoginRequests.NOT_LOGIN)) {
            return Optional.of(McpToolService.success(JSON.writeValueAsString(Map.of("status", ALREADY_LOGGED_IN, "site", site, "message",
                "이미 로그인돼 카드를 띄우지 않았다. browser_page_read 로 지금 화면을 읽고 맡은 일을 이어 간다." + ONCE))));
        }
        return Optional.of(requested(card.get(), site, code, ONCE));
    }


    /**
     * 브리핑 루트가 웹 서비스의 로그인 화면을 알렸다(docs/features/proactive/briefing-personalization/design.md 의 「로그인 줄과 이어 하기(PR3)」). 받을 사람이
     * 없으므로 넘기기 줄과 카드를 만들지 않는다. 저장한 로그인으로 다시 해 보고, 안 되면 결과를 「로그인 필요」 로 두고 모델에게 답에 안내하도록 알린다.
     */
    private Map<String, Object> unattended(McpCaller caller, BrowserScopeRoot root, String tabId) {
        LoginScreenCheck screen = pages.screenForLoginRequest(caller.browserKey(), caller.originExecution().id(), caller.originExecution().treeRootId(), tabId, true);
        if (!screen.site().isEmpty()) {
            toolSites.record(caller.executionId(), caller.context().toolCallId(), screen.site());
        }
        // 카드를 띄우지 않는 실행이라 로그인 입구에서 멈춘 화면도 로그인 필요로 끝낸다
        Optional<Map<String, Object>> notLogin = screen.verdict() == ScreenVerdict.NOT_OPENED ? Optional.empty() : notLoginScreen(screen);
        if (notLogin.isPresent()) {
            return notLogin.get();
        }
        String status = requests.reloginOnly(caller.user(), caller.originExecution().id(), tabId);
        if (BrowserLoginRequests.RELOGGED.equals(status) || BrowserLoginRequests.REFRESHED.equals(status)) {
            return answer(LoginCardResult.of(status), screen.site());
        }
        scope.loginRequired(root);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", LOGIN_REQUIRED);
        body.put("card", false);
        body.put("message", "로그인이 필요해 이 웹 서비스는 더 읽지 않는다. 이 서비스의 화면을 다시 열거나 이 도구를 다시 부르지 않는다. "
            + "브리핑 결과 목록에 login 속성으로 이 서비스의 입력 번호를 적고 로그인 안내를 다른 소식과 함께 배치한다. 다음 웹 서비스로 가거나 답을 쓴다.");
        if (!screen.site().isEmpty()) {
            body.put("site", screen.site());
        }
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /** 첫 판단이 로그인 화면으로 다루지 않는 화면이면 그 결과다. 로그인 화면이거나 판단이 실패했으면 빈 값이다. */
    private static Optional<Map<String, Object>> notLoginScreen(LoginScreenCheck screen) {
        if (screen.verdict() == ScreenVerdict.BLOCKED) {
            return Optional.of(failure("non_public_address", "공개 웹이 아닌 주소라 열지 않았어요. " + ASK_USER));
        }
        if (screen.verdict() == ScreenVerdict.UNREADABLE) {
            return Optional.of(unavailable());
        }
        if (screen.verdict() == ScreenVerdict.NOT_HTTPS) {
            return Optional.of(failure("not_https", "https 가 아닌 화면이라 로그인 카드를 띄우지 않았다. " + ASK_USER));
        }
        if (screen.verdict() == ScreenVerdict.PAGE_ERROR) {
            return Optional.of(McpToolService.jsonFailure(Map.of("status", "page_error", "message",
                "지금 화면은 그 주소의 화면을 보여 주지 못한다는 사이트의 오류 페이지라 로그인 카드를 띄우지 않았다. 로그인이 필요한지는 아직 모른다."),
                ToolFailureText.alternative("page_error", "잠깐의 오류라는 안내면 같은 주소를 한 번만 다시 열어 본다. "
                    + "없는 주소라는 안내면 짐작한 주소를 쓰지 않고 그 사이트의 첫 화면에서 맞는 주소를 찾아 연다. 그 뒤에도 로그인이 필요하면 다시 알린다.")));
        }
        if (screen.verdict() == ScreenVerdict.NOT_OPENED) {
            return Optional.of(notOpened(screen.site()));
        }
        if (screen.verdict() == ScreenVerdict.NOT_LOGIN) {
            return Optional.of(McpToolService.success(JSON.writeValueAsString(Map.of("status", "not_login", "message",
                "로그인 화면이 아니라서 카드를 띄우지 않았다. browser_page_read 로 화면을 다시 읽고 이어 간다."))));
        }
        return Optional.empty();
    }


    /** 로그인 화면이 아니고 서버가 누를 로그인 입구도 고르지 못했다. 카드 대신 비서가 할 다음 일을 알린다. */
    private static Map<String, Object> notOpened(String site) {
        return McpToolService.success(JSON.writeValueAsString(Map.of("status", BrowserLoginRequests.NOT_OPENED, "site", site, "message",
            "로그인 화면이 아니라서 카드를 띄우지 않았다. browser_page_read 로 화면을 다시 읽는다. 이미 로그인된 화면이면 맡은 일을 이어 간다. "
                + "아니면 화면을 가린 안내 창을 닫고 로그인 입구(로그인 단추, 링크, 메뉴)를 browser_page_click 으로 눌러 로그인 화면으로 들어간 뒤 url 없이 이 도구를 다시 부른다. "
                + "로그인 입구를 누르는 일을 사용자에게 맡기지 않는다.")));
    }


    /** 카드를 청한다. 잠깐의 실패라 다시 부를 수 있으면 빈 값이고, 거절이면 {@link #REFUSED} 다. */
    private Optional<LoginCardResult> requestAt(McpCaller caller, String tabId, String site, String message, boolean siteBlocked) {
        try {
            return Optional.of(requests.requestLoginAt(caller.user(), caller.originExecution().id(), tabId, site, message, siteBlocked));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD || ex.code() == ErrorCode.BROWSER_LOGIN_BUSY) {
                throw ex;
            }
            if (!McpToolService.temporaryFailure(ex)) {
                return Optional.of(LoginCardResult.of(REFUSED));
            }
            log.warn("browser login card request failed executionId={} kind={}", caller.executionId(), ex.code());
            return Optional.empty();
        } catch (RuntimeException ex) {
            log.warn("browser login card request failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    private Map<String, Object> notifyListed(McpCaller caller, String tabId, String message) {
        // 이미 띄운 카드가 지키는 탭은 목록에 없으므로 목록보다 먼저 같은 실행과 탭의 줄을 본다
        Optional<LoginCardResult> existing = requests.existing(caller.user(), caller.originExecution().id(), tabId);
        if (existing.isPresent()) {
            return answer(existing.get(), "");
        }
        BrowserTabs found = tabs.list(caller.browserKey(), caller.browserTabScope());
        if (!found.running()) {
            return browserStopped("브라우저가 꺼져 있어 볼 화면이 없다. 카드를 띄우지 않았다.");
        }
        if (found.tabs().stream().noneMatch(tab -> tab.id().equals(tabId))) {
            return McpToolService.jsonFailure(Map.of("status", "page_changed", "message", "화면이 바뀌어 로그인 카드를 띄우지 않았다."),
                ToolFailureText.alternative("page_changed", "browser_page_read 로 지금 화면을 확인하고 다시 부른다"));
        }
        LoginScreenCheck screen = pages.screenForLoginRequest(caller.browserKey(), caller.originExecution().id(), caller.originExecution().treeRootId(), tabId, true);
        if (!screen.site().isEmpty()) {
            toolSites.record(caller.executionId(), caller.context().toolCallId(), screen.site());
        }
        Optional<Map<String, Object>> notLogin = notLoginScreen(screen);
        if (notLogin.isPresent()) {
            return notLogin.get();
        }
        // 카드를 띄우면 그 탭을 지켜 더 읽지 못하므로 먼저 읽는다
        Optional<String> code = shownCode(caller, tabId, screen.site());
        // 지금 화면에서 부른 답에는 사이트 변경 카드의 번호를 넣지 않는다. 비서가 받는 답의 모양을 지킨다
        return request(caller, tabId, message, screen).map(card -> card.is(BrowserLoginRequests.REQUESTED) && code.isPresent()
            ? withCode(screen.site(), code.get()) : answer(LoginCardResult.of(card.status()), screen.site())).orElseGet(() -> cardRetry(caller));
    }


    /**
     * 사이트가 앱에 넣으라고 띄운 코드다. 비서가 화면을 읽은 순간에는 창이 아직 불러오는 중이라 코드가 없을 수 있어, 카드를 띄우기 직전에 서버가 한 번 더 읽는다. 코드를
     * 말하는 글이 있는데 코드가 아직 없으면 짧게 기다린다. 그 사이 다른 사이트로 옮겨 간 화면의 코드는 주지 않는다. 읽지 못해도 카드는 그대로 띄우므로 빈 값이다.
     *
     * @throws ApiException 그 사이 사람이 화면을 가져갔으면 {@code BROWSER_HUMAN_HELD}. 카드를 띄우지 않고 차례를 기다린다
     */
    private Optional<String> shownCode(McpCaller caller, String tabId, String site) {
        try {
            for (int left = CODE_READS; left > 0; left--) {
                Optional<PageRead> read = ownedSites.sites(caller).map(sites -> tabs.readLeavingAlerts(caller.browserKey(), caller.browserTabScope(), sites))
                    .filter(seen -> seen.connectorId() == null && tabId.equals(seen.tabId()) && seen.read().status() == PageReadStatus.OK
                        && LoginSites.site(seen.read().site()).filter(site::equals).isPresent())
                    .map(ScreenRead::read);
                Optional<String> code = read.flatMap(PageRead::codeForApp);
                if (code.isPresent() || left == 1 || read.filter(seen -> CODE_NAME.matcher(seen.text()).find()).isEmpty()) {
                    log.info("browser login code read executionId={} shown={} reads={}", caller.executionId(), code.isPresent(), CODE_READS - left + 1);
                    return code;
                }
                Thread.sleep(CODE_GAP);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException ex) {
            if (ex instanceof ApiException held && held.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                throw held;
            }
            log.warn("browser login code read failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
        }
        return Optional.empty();
    }


    /** 새 카드를 띄웠고 화면에 앱에 넣을 코드가 있었으면 코드를 함께 준다. 그 밖에는 {@link #answer} 와 같다. */
    private static Map<String, Object> requested(LoginCardResult card, String site, Optional<String> code, String once) {
        return card.is(BrowserLoginRequests.REQUESTED) && code.isPresent() ? withCode(site, code.get()) : answer(card, site, once);
    }


    private static Map<String, Object> withCode(String site, String code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", LOGIN_REQUIRED);
        body.put("code", code);
        body.put("message", "대화에 로그인 카드를 띄웠다. " + CODE + WAIT);
        body.put("site", site);
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /** {@link #requestAt} 과 같고 지금 화면에 청한다. */
    private Optional<LoginCardResult> request(McpCaller caller, String tabId, String message, LoginScreenCheck screen) {
        try {
            return Optional.of(requests.requestLogin(caller.user(), caller.originExecution().id(), tabId, message, true, screen.siteBlocked(),
                screen.entrance()));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD || ex.code() == ErrorCode.BROWSER_LOGIN_BUSY) {
                throw ex;
            }
            if (!McpToolService.temporaryFailure(ex)) {
                return Optional.of(LoginCardResult.of(REFUSED));
            }
            log.warn("browser login card request failed executionId={} kind={}", caller.executionId(), ex.code());
            return Optional.empty();
        } catch (RuntimeException ex) {
            log.warn("browser login card request failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    private Map<String, Object> cardRetry(McpCaller caller) {
        return McpToolService.retryFailure(retries, caller, "unavailable", "login_card", "로그인 카드 요청 결과를 확인하지 못했다.",
            "같은 화면에서 로그인 카드를 한 번만 다시 요청한다");
    }


    private static Map<String, Object> answer(LoginCardResult card, String site) {
        return answer(card, site, "");
    }


    /** @param relogged 다시 로그인했을 때 덧붙이는 글 */
    private static Map<String, Object> answer(LoginCardResult card, String site, String relogged) {
        if (card.is(BrowserLoginRequests.NOT_OPENED)) {
            return notOpened(site);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        if (card.is(BrowserLoginRequests.SITE_CHANGE_PENDING) && card.cardId() != null) {
            body.put("cardId", card.cardId().toString());
        }
        switch (card.status()) {
            case BrowserLoginRequests.RELOGGED -> {
                body.put("status", "relogged");
                body.put("message", "저장한 로그인으로 다시 로그인했다. 지금 화면을 browser_page_read 로 다시 읽고 이어 간다. 원래 작업 화면이 아니면 앞서 실제 확인한 공개 작업 주소를 browser_page_open 으로 다시 열고 읽는다." + relogged);
            }
            case BrowserLoginRequests.REFRESHED -> {
                body.put("status", "refreshed");
                body.put("message", "화면을 새로 고쳤다. 지금 화면을 browser_page_read 로 다시 읽어 로그인됐는지 보고 이어 간다.");
            }
            case BrowserLoginRequests.REQUESTED -> {
                body.put("status", LOGIN_REQUIRED);
                body.put("message", "대화에 로그인 카드를 띄웠다. " + WAIT);
            }
            case BrowserLoginRequests.SITE_CHANGE_PENDING -> {
                body.put("status", "site_change_pending");
                body.put("message", "다른 사이트에서 멈춘 일을 어떻게 할지 고르는 카드가 열렸다. 카드에서 선택하기 전에는 새 로그인을 다시 요청하지 않는다.");
            }
            default -> {
                String why = card.is(BrowserLoginRequests.CLOSED) ? "이 실행에서 띄운 로그인 카드가 이미 닫혔다"
                    : card.is(BrowserLoginRequests.NO_CONVERSATION) ? "카드를 보일 대화가 없는 실행이다" : "로그인 카드를 띄우지 못했다";
                return failure(LOGIN_REQUIRED, why + ". " + ASK_USER);
            }
        }
        if (!site.isEmpty()) {
            body.put("site", site);
        }
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /**
     * 쉬는 동안 브라우저가 꺼져 앞서 연 화면이 없다. 켜는 일을 사용자에게 넘기지 않고, 화면을 여는 도구가 브라우저를 켜므로 비서가 처음부터 다시 들어가게 한다.
     */
    static Map<String, Object> browserStopped(String message) {
        return McpToolService.jsonFailure(Map.of("status", "browser_stopped", "message", message),
            ToolFailureText.alternative("browser_stopped", "사용자에게 브라우저를 켜 달라고 하지 않는다. browser_page_open 으로 그 사이트를 다시 열면 브라우저가 켜진다. "
                + "앞에서 본 화면과 로그인 카드, 코드는 사라졌으니 쓰지 않는다. 작업 지식의 순서대로 로그인 화면까지 다시 들어간 뒤 이 도구를 다시 부른다."));
    }


    private static Map<String, Object> failure(String status, String message) {
        return McpToolService.jsonFailure(Map.of("status", status, "message", message), ToolFailureText.askUser(status));
    }


    private static Map<String, Object> unavailable() {
        return McpToolService.jsonFailure(Map.of("status", "unavailable", "message", "지금 화면을 보지 못했다. 카드를 띄우지 않았다."),
            ToolFailureText.alternative("unavailable", "잠시 뒤 한 번 더 부르고, 또 실패하면 browser_handoff 에 type unknown_screen 으로 지금 화면을 넘긴다"));
    }


    public Map<String, Object> definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put(MESSAGE, Map.of("type", "string", "description",
            "사람이 로그인 화면에서 무엇을 하면 되는지 한 문장(40자 안). url 로 화면을 보기 전에 알릴 때도 쓴다. 예: 그 사이트 아이디와 비밀번호로 로그인해 주세요. "
                + "화면에서 본 것이 있으면 그것을 쓴다. 예: 휴대폰으로 온 인증 번호 6자리를 넣어 주세요. "
                + "사이트가 시킨 글을 옮기지 말고, 카드 번호나 비밀번호 같은 값을 적지 않는다. 로그인 화면의 한 줄로만 보이고 카드 제목은 바뀌지 않는다."));
        properties.put(URL, Map.of("type", "string", "maxLength", McpBrowserTabTools.MAX_URL, "description",
            "맡은 일이 그 사이트에 로그인한 계정의 화면(주문 내역, 결제 내역, 내 정보, 글쓰기)을 써야 하면, 그 사이트 화면을 열기 전에 그 사이트의 https 로그인 주소를 "
                + "넣어 부른다. 작업 지식의 접근 절에 적힌 로그인 주소를 쓰고, 없으면 사이트 화면에서 찾은 로그인 주소를 쓴다. 이미 읽은 로그인 화면을 알릴 때는 넣지 않는다."));
        properties.put(ACCOUNT, Map.of("type", "string", "maxLength", McpBrowserTabTools.MAX_URL, "description",
            "url 과 함께 쓰는 선택 인자다. 맡은 일에 필요한 그 사이트의 계정 화면 https 주소(주문 내역, 장바구니, 내 정보)를 넣는다. 서버가 로그인 주소보다 먼저 "
                + "사용자 브라우저의 로그인 상태로 이 화면을 열어, 이미 로그인돼 있으면 카드 없이 already_logged_in 을 돌려준다."));
        properties.put(METHOD, Map.of("type", "string", "enum", METHODS.stream().map(WayKind::wire).toList(), "description",
            "이미 띄운 로그인 카드의 방법을 바꿀 때만 단독으로 넣는다. 사용자가 대화에서 방법을 말했을 때 쓴다. code 는 휴대폰 앱에 넣을 코드(예: 코드 보내 줘), "
                + "qr 은 QR(예: QR 로 할래), id 는 아이디와 비밀번호다. code 면 결과의 code 를 답에 적는다. 다른 인자와 함께 넣지 않는다."));
        schema.put("properties", properties);
        return Map.of("name", NAME, "description",
            "로그인이 필요한 일을 맡으면 그 사이트 화면을 열기 전에 url 에 그 사이트의 로그인 주소를 넣어 부른다. 서버가 저장한 로그인부터 확인해 로그인하거나, "
                + "없으면 대화에 로그인 카드를 띄운다. 카드가 그 사이트의 로그인 방법(아이디, 앱에 넣을 코드, QR, 간편 로그인)을 보이고 사용자가 고른다. 쿠키로 이미 로그인돼 있으면 not_login 이고 그 화면을 다시 읽어 이어 간다. "
                + "그 일의 계정 화면 주소를 알면 account 에 함께 넣는다. 이미 로그인돼 있으면 already_logged_in 이고 탭이 그 계정 화면에 있으니 읽어 이어 간다. "
                + "web_search 나 web_extract 로 읽은 결과는 사용자 로그인 없이 읽은 것이라 그것만 보고 이 도구를 부르지 않는다. "
                + "브라우저에서 읽은 화면이 로그인을 요구하면(로그인 칸이 있는 화면, 간편 로그인 단추만 있는 화면 포함) url 없이 지금 화면에서 부른다. "
                + "간편 로그인 단추를 누르거나 비밀번호 칸에 쓰지 않고 이 도구로 알린다. 서버가 그 화면을 다시 보고 로그인 화면이면 저장한 로그인으로 다시 로그인하거나 "
                + "대화에 로그인 카드를 띄운다(login_required). 다시 로그인했으면(relogged, refreshed) 지금 화면을 다시 읽고 이어 간다. "
                + "로그인 화면이 아니면 not_login 이고 카드를 띄우지 않는다. 화면에 로그인 단추나 링크만 있으면 서버가 눌러 로그인 화면까지 들어간다. "
                + "들어가지 못하면 not_login_screen 이고 카드가 없다. message 대로 로그인 입구를 직접 눌러 들어간 뒤 다시 부른다. 카드가 떴으면 사용자가 카드에서 로그인할 때까지 그 화면을 다루지 않는다. "
                + "site_change_pending 이면 다른 사이트에서 멈춘 일을 어떻게 할지 고르는 카드가 열린 것이다. 카드에서 고르기 전에는 이 도구를 다시 부르거나 새 로그인을 요청하지 않는다. "
                + "browser_simple_auth_request 를 쓸 수 있으면(tool_search 나 tool_describe 로 찾은 도구도 같다), 간편인증(본인 정보를 넣고 인증 앱에서 승인하는 로그인)으로 로그인해 달라는 일과 "
                + "간편인증 화면에는 부르지 않고, 화면을 열어 읽은 뒤 browser_simple_auth_request 를 쓴다. "
                + "url 로 부를 때도, url 없이 지금 화면에서 부를 때도 message 에 사람이 로그인 화면에서 할 일을 한 문장으로 쓴다. 넘겨받은 화면의 한 줄로 보인다. "
                + "isError 면 next 를 따르고, 재시도가 끝나면 message 의 까닭을 알린다.",
            "inputSchema", schema);
    }
}
