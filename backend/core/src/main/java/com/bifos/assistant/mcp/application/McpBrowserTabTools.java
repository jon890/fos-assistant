package com.bifos.assistant.mcp.application;

import com.bifos.assistant.browser.domain.CrashedTabException;
import static com.bifos.assistant.mcp.application.McpBrowserActPlan.capacity;
import static com.bifos.assistant.mcp.application.McpBrowserActPlan.humanHeld;
import static com.bifos.assistant.mcp.application.McpBrowserActPlan.startFailure;
import static com.bifos.assistant.mcp.application.McpBrowserActPlan.unavailable;
import static com.bifos.assistant.mcp.domain.BrowserToolNotices.PAGE_NOTICE;
import static com.bifos.assistant.mcp.domain.BrowserToolNotices.SHOT_NOTICE;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices.Reason;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.dto.BrowserStart;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseActOutcome;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.LoginScreenGuard;
import com.bifos.assistant.orchestration.application.RunWorkLogs;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 요청자의 「내 브라우저」 탭을 보고 읽고 열고 닫으며, 쓰기가 아닌 누르기를 하고, 화면을 조작하는 MCP 도구다
 * (docs/features/browser/agent-browser/design.md 의 「PR1 도구」, 「PR2 페이지 읽기」, 「PR4 화면 사진」, docs/features/browser/profile-browser-sync/design.md
 * 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」).
 *
 * <p>브라우저는 늘 요청자({@link McpCaller#user()})의 것이고 인자로 사용자나 브라우저를 받지 않는다. 사용자와 관리자의 스위치가 모두 켜져야
 * 쓴다. 탭 열기와 닫기, 화면 안의 조작은 바로 하고, 결제와 증권 주문 단추는 사람에게 넘긴다. 먼저 살펴보기 트리에서는 꺼진 브라우저를
 * 켜지 않는다. 실패 글에 탭 제목과 주소를 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpBrowserTabTools {
    public static final String OPEN = McpBrowserTabDefinitions.OPEN;
    public static final String READ = McpBrowserTabDefinitions.READ;
    public static final String ACT = McpBrowserTabDefinitions.ACT;
    public static final String CLICK = McpBrowserTabDefinitions.CLICK;
    public static final String SCREENSHOT = McpBrowserTabDefinitions.SCREENSHOT;
    /** 한 번에 묶을 단계 수의 상한이다. */
    public static final int MAX_STEPS = 20;
    /** 고를 선택지 이름의 글자 수 상한이다. 읽기 결과의 선택지 이름 상한과 같다. */
    public static final int MAX_OPTION = 80;
    /** 한 단계에 넣을 글의 글자 수 상한이다. 글 초안 한 편이 들어가는 길이다. */
    public static final int MAX_TEXT = 5000;
    /** 열 주소의 글자 수 상한이다. 카드가 읽을 수 있는 길이다. */
    public static final int MAX_URL = 2000;
    /** 열기, 읽기, 누르기, 조작이 받는 선택 인자 이름이다. 무엇을 위한 조작인지 한 줄이고 작업 과정에 보인다(multi-task-card 설계 「작업 과정과 조작 수」). */
    public static final String PURPOSE = "purpose";
    /** {@link #PURPOSE} 의 글자 수 상한이다. 저장은 가린 뒤 더 짧게 자른다. */
    public static final int MAX_PURPOSE = 200;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final BrowserAgentControl control;
    private final BrowserTabControl tabs;
    private final BrowserTabRequests requests;
    private final BrowserToolSites toolSites;
    private final BrowserRunFrames runFrames;
    private final BrowserPageActs acts;
    private final BrowserToolAccess access;
    private final BrowserPurchaseGrant purchase;
    private final RunWorkLogs runWorkLogs;
    private final TaskKnowledgeTrail taskKnowledgeTrail;
    private final BrowserOwnedSites ownedSites;
    private final EarlierLoginCards earlierLogins;
    private final LoginScreenGuard loginGuard;


    /** 권한과 차례를 먼저 확인한 뒤 현재 창에 도구를 적용한다. */
    private Map<String, Object> onCurrent(McpCaller caller, Function<String, Map<String, Object>> action) {
        return onScreen(caller, "화면을 찾지 못했다", () -> tabs.current(caller.user().id())
            .map(page -> McpBrowserActPlan.blankScreen(page.url()).orElseGet(() -> action.apply(page.id())))
            .orElseGet(() -> McpBrowserActPlan.readFailure(PageReadStatus.BROWSER_STOPPED)));
    }


    /**
     * 권한과 차례를 먼저 확인한 뒤 지금 화면을 읽는 도구를 돌린다. 지금 화면은 브라우저 서비스가 읽으면서 고르므로 탭을 먼저 찾지 않는다. 거절하면 서비스에
     * 아무것도 보내지 않는다.
     */
    private Map<String, Object> onScreen(McpCaller caller, Supplier<Map<String, Object>> action) {
        return onScreen(caller, "화면을 읽지 못했다", action);
    }


    private Map<String, Object> onScreen(McpCaller caller, String failed, Supplier<Map<String, Object>> action) {
        try {
            return tabs.withScreenAccess(caller.user().id(), () -> ready(caller).orElseGet(action));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_LOGIN_BUSY) {
                return McpBrowserActPlan.loginInProgress();
            }
            throw ex;
        } catch (RuntimeException ex) {
            return cdpFailure(caller, ex, failed);
        }
    }


    /** 지금 화면의 보이는 글과 누를 수 있는 요소를 읽는다. 화면을 바꾸지 않고 카드를 띄우지 않는다. */
    public Map<String, Object> read(McpCaller caller) {
        return onScreen(caller, () -> readPage(caller, null));
    }


    public Map<String, Object> read(McpCaller caller, String tabId) {
        earlierLogins.tabUsed(caller.originExecution(), tabId);
        return ready(caller).orElseGet(() -> readPage(caller, tabId));
    }


    private Map<String, Object> readPage(McpCaller caller, String tabId) {
        Map<String, Object> failure = new LinkedHashMap<>();
        ScreenRead screen = readPage(caller, tabId, failure, false);
        if (screen == null) {
            return failure;
        }
        PageRead read = screen.read();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("site", read.site());
        body.put("title", read.title());
        body.put("page_text", read.text());
        body.put("page_text_truncated", read.textTruncated());
        body.put("elements", read.modelElements());
        body.put("elements_truncated", read.elementsTruncated());
        body.put("notice", PAGE_NOTICE);
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /** 그 탭의 보이는 영역을 찍어 그림 조각으로 돌려준다(「PR4 화면 사진」). 카드를 띄우지 않는다. 사진은 저장하지 않는다. */
    public Map<String, Object> screenshot(McpCaller caller) {
        return onScreen(caller, () -> screenshotPage(caller, null));
    }


    public Map<String, Object> screenshot(McpCaller caller, String tabId) {
        earlierLogins.tabUsed(caller.originExecution(), tabId);
        return ready(caller).orElseGet(() -> screenshotPage(caller, tabId));
    }


    private Map<String, Object> screenshotPage(McpCaller caller, String tabId) {
        Map<String, Object> failure = new LinkedHashMap<>();
        ScreenRead screen = readPage(caller, tabId, failure, true);
        if (screen == null) {
            return failure;
        }
        PageRead shot = screen.read();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("site", shot.site());
        body.put("notice", SHOT_NOTICE);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(Map.of("type", "text", "text", JSON.writeValueAsString(body)),
            Map.of("type", "image", "mimeType", "image/jpeg", "data", shot.image())));
        result.put("isError", false);
        return result;
    }


    public Map<String, Object> act(McpCaller caller, List<PageStep> steps, boolean handoff) {
        return refuseAct(caller).orElseGet(() -> onScreen(caller, () -> actPage(caller, null, steps, handoff)));
    }


    /** 한 탭에서 조작을 하고, 마지막 단계가 사람 몫이면 그 앞에서 멈춘다. */
    public Map<String, Object> act(McpCaller caller, String tabId, List<PageStep> steps) {
        return act(caller, tabId, steps, false);
    }


    public Map<String, Object> act(McpCaller caller, String tabId, List<PageStep> steps, boolean handoff) {
        earlierLogins.tabUsed(caller.originExecution(), tabId);
        Optional<Map<String, Object>> refused = refuseAct(caller).or(() -> ready(caller));
        return refused.orElseGet(() -> actPage(caller, tabId, steps, handoff));
    }


    private Optional<Map<String, Object>> refuseAct(McpCaller caller) {
        if (access.writeBlocked(caller)) {
            return Optional.of(McpBrowserActPlan.readOnly());
        }
        return McpBrowserActPlan.noConversation(caller);
    }


    private Map<String, Object> actPage(McpCaller caller, String expectedTab, List<PageStep> steps, boolean handoff) {
        Map<String, Object> failure = new LinkedHashMap<>();
        ScreenRead screen = readPage(caller, expectedTab, failure, false);
        if (screen == null) {
            return failure;
        }
        // 조작은 아직 CDP 로 한다. 서비스가 읽은 그 창에 한다
        String tabId = screen.tabId();
        PageRead read = screen.read();
        Optional<Map<String, Object>> invalid = McpBrowserActPlan.refusal(read, steps, handoff);
        if (invalid.isPresent()) {
            return McpToolService.jsonFailure(invalid.get(), ToolFailureText.alternative(String.valueOf(invalid.get().get("status")),
                "browser_page_read 로 화면을 다시 읽고 사람만 할 일은 사용자에게 넘긴다"));
        }
        try {
            // 로그인 화면이면 누르거나 넣지 않는다. 승인 카드 없이 도는 길이라 구매 탭 허락보다 먼저 본다(in-chat-login 설계 「PR9 비서 도구 거절」)
            Optional<Map<String, Object>> login = McpBrowserActPlan.oauthLink(read, steps).or(() -> loginGuard.refusal(caller, tabId, McpBrowserActPlan.refs(steps)));
            if (login.isPresent()) {
                return login.get();
            }
            // 승인한 주문서 채우기가 비서를 기다리는 탭이면 구매 탭 허락으로 카드 없이 한다(purchase-flow 설계 「PR1 구매 탭 허락」)
            String callKey = Sha256.hex(caller.context().sessionId() + "\n" + caller.context().toolCallId());
            var actLog = new PageActLog(runWorkLogs.of(caller.originExecution()), "browser:mcp:" + caller.executionId() + ":" + callKey);
            List<PageStep> purchaseSteps = handoff ? steps.subList(0, steps.size() - 1) : steps;
            Optional<PurchaseActOutcome> granted = purchase.act(caller, tabId, read, purchaseSteps, handoff, actLog);
            if (granted.isPresent()) {
                return McpBrowserActPlan.purchaseResult(requests, caller, tabId, granted.get());
            }
            return McpBrowserActPlan.execute(acts, requests, caller, McpBrowserActPlan.request(read, tabId, steps, handoff), actLog);
        } catch (ApiException ex) {
            return ex.code() == ErrorCode.BROWSER_HUMAN_HELD ? humanHeld("하지 않았다") : unavailable();
        } catch (RuntimeException ex) {
            log.warn("browser page act tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), CdpFailure.describe(ex));
            boolean repeated = access.cdpFailed(caller, ex);
            if (CdpFailure.crashed(ex)) {
                tabs.crashed(caller.user().id(), tabId);
                return McpBrowserActPlan.crashed("조작을 마치지 못했다", true, repeated);
            }
            return McpToolService.jsonFailure(Map.of("status", "act_unavailable", "message", "조작을 어디까지 했는지 화면에서 확인한다."),
                ToolFailureText.alternative("act_unavailable", "browser_page_read 로 확인한 뒤 필요한 단계만 이어서 한다"));
        }
    }


    /**
     * 지금 화면을 읽거나 찍는다. 읽지 못하면 {@code failure} 에 도구 결과를 채우고 {@code null} 이다. 읽으면 그 사이트를 도구 줄에 적는다.
     *
     * @param expectedTab 읽으려던 탭 번호. 지금 화면이 그 탭이 아니면 화면이 바뀐 것으로 본다. 지금 화면을 그대로 읽으면 null 이다
     */
    private ScreenRead readPage(McpCaller caller, String expectedTab, Map<String, Object> failure, boolean screenshot) {
        BrowserTabScope scope = caller.browserTabScope();
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        if (sites.isEmpty()) {
            failure.putAll(BrowserOwnedSites.listUnavailable());
            return null;
        }
        ScreenRead screen;
        try {
            screen = screenshot ? tabs.screenshot(caller.user().id(), scope, sites.get()) : tabs.read(caller.user().id(), scope, sites.get());
        } catch (ApiException ex) {
            log.info("browser page read tool stopped executionId={} kind={}", caller.executionId(), ex.code());
            failure.putAll(ex.code() == ErrorCode.BROWSER_HUMAN_HELD ? humanHeld("읽지 않았다") : unavailable());
            return null;
        } catch (RuntimeException ex) {
            log.warn("browser page read tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), CdpFailure.describe(ex));
            if (ex instanceof CrashedTabException crashed) {
                tabs.crashed(caller.user().id(), crashed.tabId());
            }
            failure.putAll(cdpFailure(caller, ex, "읽지 못했다"));
            return null;
        }
        if (screen.connectorId() != null) {
            failure.putAll(ownedSites.refusalFor(caller, screen.connectorId()));
            return null;
        }
        PageRead read = screen.read();
        if (read.status() == PageReadStatus.OK && expectedTab != null && !expectedTab.equals(screen.tabId())) {
            failure.putAll(McpBrowserActPlan.readFailure(PageReadStatus.PAGE_CHANGED));
            return null;
        }
        if (read.status() == PageReadStatus.OK && ownedSites.refuseRead(caller, read, failure)) { // 읽은 문서의 사이트로 다시 판정한다. 맞거나 알 수 없으면 내용을 버린다
            return null;
        }
        if (read.status() == PageReadStatus.OK) {
            // 로그인 화면이면 앞 turn 의 카드를 이어받지 않고 이 turn 의 카드를 띄우게 먼저 닫는다
            earlierLogins.siteUsed(caller.originExecution(), read.site());
        }
        if (read.status() != PageReadStatus.OK) {
            // 공개 웹 주소가 아니라서 읽지 못했을 때만 아직 아무 주소도 열지 않은 빈 화면인지 묻는다. 읽기가 성공하는 길에서는 묻지 않는다
            Optional<Map<String, Object>> blank = read.status() != PageReadStatus.NON_PUBLIC_ADDRESS ? Optional.empty()
                : tabs.current(caller.user().id()).flatMap(page -> McpBrowserActPlan.blankScreen(page.url()));
            failure.putAll(blank.orElseGet(() -> McpBrowserActPlan.readFailure(read.status())));
            return null;
        }
        toolSites.record(caller.executionId(), caller.context().toolCallId(), read.site());
        taskKnowledgeTrail.visitScreen(caller.executionId(), read.site());
        runFrames.record(caller.user().id(), caller.originExecution().treeRootId(), screen.tabId(), read.site());
        return screen;
    }


    /** 읽기용 링크와 펼치기 단추만 카드 없이 조작한다. 쓰기가 필요하면 화면 조작 도구를 안내한다. */
    public Map<String, Object> click(McpCaller caller, String ref) {
        return onCurrent(caller, id -> clickPage(caller, id, ref));
    }


    public Map<String, Object> click(McpCaller caller, String tabId, String ref) {
        earlierLogins.tabUsed(caller.originExecution(), tabId);
        return ready(caller).orElseGet(() -> clickPage(caller, tabId, ref));
    }


    private Map<String, Object> clickPage(McpCaller caller, String tabId, String ref) {
        PageClick click;
        AtomicBoolean oauth = new AtomicBoolean();
        try {
            Optional<Map<String, Object>> login = loginGuard.refusal(caller, tabId, List.of(ref));
            if (login.isPresent()) {
                return login.get();
            }
            click = acts.click(caller.user().id(), tabId, ref,
                LoginScreenGuard.authorizeMarking(oauth).or(ownedSites.owns(caller)).or(url -> purchase.restrictFreeClick(caller, tabId, url)));
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.BROWSER_HUMAN_HELD) {
                log.warn("browser page click tool failed executionId={} kind={}", caller.executionId(), ex.code());
                return unavailable();
            }
            return humanHeld("누르지 않았다");
        } catch (RuntimeException ex) {
            log.warn("browser page click tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), CdpFailure.describe(ex));
            if (CdpFailure.crashed(ex)) {
                tabs.crashed(caller.user().id(), tabId);
            }
            return cdpFailure(caller, ex, "누르지 못했다");
        }
        if (oauth.get() && click.status() == PageClick.Status.OWNED_SITE) {
            return LoginScreenGuard.oauthRefusal();
        }
        if (!click.site().isEmpty()) {
            toolSites.record(caller.executionId(), caller.context().toolCallId(), click.site());
            if (click.status() == PageClick.Status.CLICKED) {
                taskKnowledgeTrail.visitScreen(caller.executionId(), click.site());
            }
            runFrames.record(caller.user().id(), caller.originExecution().treeRootId(), tabId, click.site());
        }
        String status = click.status().name().toLowerCase(Locale.ROOT);
        return switch (click.status()) {
            case CLICKED -> McpToolService.success(JSON.writeValueAsString(Map.of("status", "ok", "site", click.site(),
                "message", "눌렀다.")));
            case WRITE_REQUIRED -> McpToolService.jsonFailure(Map.of("status", status, "message",
                "쓰기 단계다. 같은 ref 로 browser_page_act 를 부른다."),
                ToolFailureText.alternative(status, "같은 ref 로 browser_page_act 를 불러 조작한 뒤 화면을 확인한다"));
            case HUMAN_ONLY -> McpToolService.jsonFailure(Map.of("status", status, "message", "사람만 할 요소라 누르지 않았다."),
                ToolFailureText.alternative(status, "그 ref 를 마지막 단계로 browser_page_act 를 불러 사람에게 넘긴다"));
            case UNKNOWN_ELEMENT, PAGE_CHANGED -> McpToolService.jsonFailure(Map.of("status", status, "message",
                "그 요소가 지금 화면에 없거나 읽는 사이 화면이 바뀌어 누르지 않았다."),
                ToolFailureText.alternative(status, "browser_page_read 로 다시 읽고 그 ref 로 다시 부른다"));
            case OWNED_SITE -> ownedSites.refusal(caller, "https://" + click.site() + "/").orElseGet(McpBrowserActPlan::unavailable);
            case BROWSER_STOPPED, UNKNOWN_TAB, NON_PUBLIC_ADDRESS, PAGE_UNREACHABLE -> McpBrowserActPlan.readFailure(PageReadStatus.valueOf(click.status().name()));
            case TAKEN_OVER -> humanHeld("누르지 않았다");
        };
    }


    /** 그 주소를 지금 화면에 연다. 공개 웹 주소가 아니면 열지 않는다. 먼저 살펴보기 트리에서는 꺼진 브라우저를 켜지 않는다. */
    public Map<String, Object> open(McpCaller caller, String url) {
        try {
            BrowserTabControl.requireWebAddress(url);
        } catch (IllegalArgumentException ex) {
            return McpToolService.jsonFailure(
                Map.of("status", "invalid_url", "message", "http 나 https 의 공개 웹 주소만 열 수 있다. 내부 주소와 파일 주소는 열지 않는다."),
                ToolFailureText.askUser("invalid_url"));
        }
        Optional<Map<String, Object>> off = off(caller, url);
        if (off.isPresent()) {
            return off.get();
        }
        toolSites.record(caller.executionId(), caller.context().toolCallId(), WebHosts.host(url));
        Optional<Map<String, Object>> owned = LoginScreenGuard.oauth(url).or(() -> ownedSites.refusal(caller, url.strip()));
        if (owned.isPresent()) {
            return owned.get();
        }
        BrowserStart started = access.start(caller);
        if (started.strained()) {
            return McpBrowserActPlan.strained();
        }
        if (started.failed().isPresent()) {
            return startFailure(started.failed().get());
        }
        try {
            var opened = tabs.navigate(caller.user().id(), url.strip(), access.canStart(caller));
            if (opened.isEmpty()) {
                return McpBrowserActPlan.readFailure(PageReadStatus.BROWSER_STOPPED);
            }
            String arrived = opened.get().url();
            try {
                BrowserTabControl.requireWebAddress(arrived);
            } catch (IllegalArgumentException ex) {
                return McpBrowserActPlan.readFailure(PageReadStatus.NON_PUBLIC_ADDRESS);
            }
            Optional<Map<String, Object>> blocked = LoginScreenGuard.oauth(arrived).or(() -> ownedSites.refusal(caller, arrived));
            if (blocked.isPresent()) {
                return blocked.get();
            }
            String arrivedSite = WebHosts.host(arrived);
            taskKnowledgeTrail.visitScreen(caller.executionId(), arrivedSite);
            runFrames.record(caller.user().id(), caller.originExecution().treeRootId(), opened.get().id(), arrivedSite);
            Map<String, Object> body = new LinkedHashMap<>(Map.of("status", "ok", "site", arrivedSite));
            if (started.restarted()) {
                body.put("browser_restarted", McpBrowserActPlan.RESTARTED_NOTICE);
            }
            return McpToolService.success(JSON.writeValueAsString(body));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_LOGIN_BUSY) {
                return McpBrowserActPlan.loginInProgress();
            }
            if (ex.code() == ErrorCode.BROWSER_CAPACITY) {
                access.post(caller, Reason.BROWSER_CAPACITY);
                return capacity();
            }
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                return humanHeld("열지 않았다");
            }
            log.warn("browser tab open tool failed executionId={} kind={}", caller.executionId(), ex.code());
            return unavailable();
        } catch (RuntimeException ex) {
            log.warn("browser tab open tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), CdpFailure.describe(ex));
            return unavailable();
        }
    }


    public List<Map<String, Object>> definitions() {
        return McpBrowserTabDefinitions.all();
    }


    private Optional<Map<String, Object>> off(McpCaller caller, String address) {
        AgentControlStatus status = control.status(caller.user());
        if (status.allowed()) {
            if (address != null) {
                earlierLogins.siteUsed(caller.originExecution(), address);
            }
            if (tabs.loginInProgress(caller.user().id())) {
                return Optional.of(McpBrowserActPlan.loginInProgress());
            }
            return access.turn(caller); // 쓸 수 있으면 사용자마다 한 건씩 쓰는 차례를 청한다(multi-task-card 「브라우저 차례(PR3)」)
        }
        return Optional.of(McpToolService.jsonFailure(access.refusal(caller, status), ToolFailureText.askUser(status.name().toLowerCase(Locale.ROOT))));
    }


    private Optional<Map<String, Object>> ready(McpCaller caller) {
        return off(caller, null).or(() -> start(caller));
    }


    /** 탭 번호를 받는 도구의 준비다. 다시 켠 브라우저에는 그 탭이 없으므로 하지 않고 다시 켰다고 알린다. */
    private Optional<Map<String, Object>> start(McpCaller caller) {
        BrowserStart started = access.start(caller);
        if (started.strained()) {
            return Optional.of(McpBrowserActPlan.strained());
        }
        if (started.restarted()) {
            return Optional.of(McpBrowserActPlan.restarted());
        }
        return started.failed().map(McpBrowserActPlan::startFailure);
    }


    /** CDP 실패를 자원 부족 신호로 센 뒤 도구 결과로 바꾼다. 탭 종료가 연달아 났으면 멈추라고 안내한다. */
    private Map<String, Object> cdpFailure(McpCaller caller, RuntimeException ex, String done) {
        return McpBrowserActPlan.cdpFailure(ex, done, access.cdpFailed(caller, ex));
    }
}
