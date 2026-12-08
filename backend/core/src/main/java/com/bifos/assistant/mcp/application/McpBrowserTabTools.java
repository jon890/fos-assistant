package com.bifos.assistant.mcp.application;

import static com.bifos.assistant.mcp.application.McpBrowserActPlan.unavailable;
import static com.bifos.assistant.mcp.domain.BrowserToolNotices.PAGE_NOTICE;
import static com.bifos.assistant.mcp.domain.BrowserToolNotices.SHOT_NOTICE;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.TabCloseResult;
import com.bifos.assistant.browser.application.dto.TabRef;
import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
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
    public static final String TABS = McpBrowserTabDefinitions.TABS;
    public static final String CLOSE = McpBrowserTabDefinitions.CLOSE;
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
    /** 한 번에 닫을 탭 수의 상한이다. */
    public static final int MAX_CLOSE = 20;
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
    private final BrowserSiteBlocks sites;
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


    /**
     * 탭 목록이다. 꺼져 있으면 까닭과 켤 화면이다. 시작이 허용되지 않는 트리에서 브라우저가 꺼져 있으면 빈 목록이다. 응답하지 않던 브라우저를 다시
     * 켰으면 새 브라우저의 목록에 그 사실을 붙인다.
     */
    public Map<String, Object> list(McpCaller caller) {
        Optional<Map<String, Object>> off = off(caller);
        if (off.isPresent()) {
            return off.get();
        }
        BrowserStart started = access.start(caller);
        if (started.strained()) {
            return McpBrowserActPlan.strained();
        }
        if (started.failed().isPresent()) {
            return startFailure(started.failed().get());
        }
        try {
            BrowserTabs found = tabs.list(caller.user().id(), caller.browserTabScope());
            List<Map<String, String>> rows = found.tabs().stream()
                .map(tab -> {
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("tab_id", tab.id());
                    row.put("title", tab.title());
                    row.put("url", tab.url());
                    return row;
                })
                .toList();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", found.running() ? "ok" : "browser_stopped");
            body.put("tabs", rows);
            if (started.restarted()) {
                body.put("browser_restarted", McpBrowserActPlan.RESTARTED_NOTICE);
            }
            return McpToolService.success(JSON.writeValueAsString(body));
        } catch (RuntimeException ex) {
            log.warn("browser tabs tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), CdpFailure.describe(ex));
            return unavailable();
        }
    }


    /** 그 탭의 보이는 글과 누를 수 있는 요소를 읽는다. 화면을 바꾸지 않고 카드를 띄우지 않는다. */
    public Map<String, Object> read(McpCaller caller, String tabId) {
        earlierLogins.tabUsed(caller.originExecution(), tabId); // 앞 turn 로그인 카드가 남긴 탭이면 차례를 청하기 전에 그 카드를 닫는다
        Optional<Map<String, Object>> off = ready(caller);
        if (off.isPresent()) {
            return off.get();
        }
        Map<String, Object> failure = new LinkedHashMap<>();
        PageRead read = readPage(caller, tabId, failure, false);
        if (read == null) {
            return failure;
        }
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
    public Map<String, Object> screenshot(McpCaller caller, String tabId) {
        earlierLogins.tabUsed(caller.originExecution(), tabId); // 앞 turn 로그인 카드가 남긴 탭이면 차례를 청하기 전에 그 카드를 닫는다
        Optional<Map<String, Object>> off = ready(caller);
        if (off.isPresent()) {
            return off.get();
        }
        Map<String, Object> failure = new LinkedHashMap<>();
        PageRead shot = readPage(caller, tabId, failure, true);
        if (shot == null) {
            return failure;
        }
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


    /** 한 탭에서 조작을 하고, 마지막 단계가 사람 몫이면 그 앞에서 멈춘다. */
    public Map<String, Object> act(McpCaller caller, String tabId, List<PageStep> steps) {
        return act(caller, tabId, steps, false);
    }


    public Map<String, Object> act(McpCaller caller, String tabId, List<PageStep> steps, boolean handoff) {
        earlierLogins.tabUsed(caller.originExecution(), tabId); // 앞 turn 로그인 카드가 남긴 탭이면 차례를 청하기 전에 그 카드를 닫는다
        if (access.writeBlocked(caller)) {
            return McpToolService.jsonFailure(Map.of("status", "read_only_run", "message", "이 실행은 화면을 조작할 수 없다. 필요한 조작은 제안으로 남긴다."),
                ToolFailureText.askUser("read_only_run"));
        }
        Optional<Map<String, Object>> refused = off(caller).or(() -> McpBrowserActPlan.noConversation(caller)).or(() -> start(caller));
        if (refused.isPresent()) {
            return refused.get();
        }
        Map<String, Object> failure = new LinkedHashMap<>();
        PageRead read = readPage(caller, tabId, failure, false);
        if (read == null) {
            return failure;
        }
        Optional<Map<String, Object>> invalid = McpBrowserActPlan.refusal(read, steps, handoff);
        if (invalid.isPresent()) {
            return McpToolService.jsonFailure(invalid.get(), ToolFailureText.alternative(String.valueOf(invalid.get().get("status")),
                "browser_page_read 로 화면을 다시 읽고 사람만 할 일은 사용자에게 넘긴다"));
        }
        try {
            // 로그인 화면이면 누르거나 넣지 않는다. 승인 카드 없이 도는 길이라 구매 탭 허락보다 먼저 본다(in-chat-login 설계 「PR9 비서 도구 거절」)
            Optional<Map<String, Object>> login = McpBrowserActPlan.oauthLink(read, steps).or(() -> loginGuard.refusal(caller, tabId));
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
                return McpBrowserActPlan.crashed("조작을 마치지 못했다", true, repeated);
            }
            return McpToolService.jsonFailure(Map.of("status", "act_unavailable", "message", "조작을 어디까지 했는지 화면에서 확인한다."),
                ToolFailureText.alternative("act_unavailable", "browser_page_read 로 확인한 뒤 필요한 단계만 이어서 한다"));
        }
    }


    /** 그 탭을 읽거나 찍는다. 읽지 못하면 {@code failure} 에 도구 결과를 채우고 {@code null} 이다. 읽으면 그 사이트를 도구 줄에 적는다. */
    private PageRead readPage(McpCaller caller, String tabId, Map<String, Object> failure, boolean screenshot) {
        BrowserTabScope scope = caller.browserTabScope();
        if (ownedSites.refuse(caller, tabId, failure, scope)) {
            return null;
        }
        PageRead read;
        try {
            read = screenshot ? tabs.screenshot(caller.user().id(), tabId, scope) : tabs.read(caller.user().id(), tabId, scope);
        } catch (ApiException ex) {
            log.info("browser page read tool stopped executionId={} kind={}", caller.executionId(), ex.code());
            failure.putAll(ex.code() == ErrorCode.BROWSER_HUMAN_HELD ? humanHeld("읽지 않았다") : unavailable());
            return null;
        } catch (RuntimeException ex) {
            log.warn("browser page read tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), CdpFailure.describe(ex));
            failure.putAll(cdpFailure(caller, ex, "읽지 못했다"));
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
            failure.putAll(McpBrowserActPlan.readFailure(read.status()));
            return null;
        }
        toolSites.record(caller.executionId(), caller.context().toolCallId(), read.site());
        taskKnowledgeTrail.visitScreen(caller.executionId(), read.site());
        runFrames.record(caller.user().id(), caller.originExecution().treeRootId(), tabId, read.site());
        return read;
    }


    /** 읽기용 링크와 펼치기 단추만 카드 없이 조작한다. 쓰기가 필요하면 화면 조작 도구를 안내한다. */
    public Map<String, Object> click(McpCaller caller, String tabId, String ref) {
        earlierLogins.tabUsed(caller.originExecution(), tabId); // 앞 turn 로그인 카드가 남긴 탭이면 차례를 청하기 전에 그 카드를 닫는다
        Optional<Map<String, Object>> off = ready(caller);
        if (off.isPresent()) {
            return off.get();
        }
        PageClick click;
        AtomicBoolean oauth = new AtomicBoolean();
        try {
            Optional<Map<String, Object>> login = loginGuard.refusal(caller, tabId);
            if (login.isPresent()) {
                return login.get();
            }
            // 승인 주소로 가는 링크는 맡는 사이트처럼 멈추고 표시를 남긴다
            Predicate<String> authorize = url -> {
                boolean found = OAuthRequests.authorize(url);
                if (found) {
                    oauth.set(true);
                }
                return found;
            };
            click = acts.click(caller.user().id(), tabId, ref, authorize.or(ownedSites.owns(caller)).or(url -> purchase.restrictFreeClick(caller, tabId, url)));
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.BROWSER_HUMAN_HELD) {
                log.warn("browser page click tool failed executionId={} kind={}", caller.executionId(), ex.code());
                return unavailable();
            }
            return humanHeld("누르지 않았다");
        } catch (RuntimeException ex) {
            log.warn("browser page click tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), CdpFailure.describe(ex));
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
            case BROWSER_STOPPED, UNKNOWN_TAB, BLOCKED_SITE -> McpBrowserActPlan.readFailure(PageReadStatus.valueOf(click.status().name()));
            case TAKEN_OVER -> humanHeld("누르지 않았다");
        };
    }


    /** 그 탭들을 바로 닫는다. 번호 하나라도 지금 목록에 없으면 아무것도 닫지 않는다. 쥔 탭과 지킬 탭은 목록에 없다. */
    public Map<String, Object> close(McpCaller caller, List<String> tabIds) {
        Optional<Map<String, Object>> off = ready(caller);
        if (off.isPresent()) {
            return off.get();
        }
        try {
            Map<String, CdpTarget> byId = tabs.list(caller.user().id()).tabs().stream()
                .collect(Collectors.toMap(CdpTarget::id, Function.identity(), (a, b) -> a, LinkedHashMap::new));
            List<CdpTarget> chosen = new ArrayList<>();
            for (String id : tabIds) {
                CdpTarget tab = byId.get(id);
                if (tab == null) {
                    return McpToolService.jsonFailure(
                        Map.of("status", "unknown_tab", "message", "지금 목록에 없는 탭 번호가 있다. 아무것도 닫지 않았다."),
                        ToolFailureText.alternative("unknown_tab", "browser_tabs 로 목록을 다시 읽고 그 tab_id 로 다시 부른다"));
                }
                chosen.add(tab);
            }
            toolSites.record(caller.executionId(), caller.context().toolCallId(),
                chosen.stream().map(tab -> BlockedSites.host(tab.url())).filter(host -> !host.isEmpty()).distinct().limit(3)
                    .collect(Collectors.joining(", ")));
            TabCloseResult closed = tabs.close(caller.user().id(),
                chosen.stream().map(tab -> new TabRef(tab.id(), BrowserTabControl.urlHash(tab.url()))).toList());
            return McpToolService.success(JSON.writeValueAsString(Map.of("status", "ok", "closed", closed.closed(), "skipped", closed.skipped())));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                return humanHeld("닫지 않았다");
            }
            log.warn("browser tab close tool failed executionId={} kind={}", caller.executionId(), ex.code());
            return unavailable();
        } catch (RuntimeException ex) {
            log.warn("browser tab close tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), CdpFailure.describe(ex));
            return unavailable();
        }
    }


    /** 그 주소로 새 탭을 바로 연다. 공개 웹 주소가 아니거나 막는 사이트면 열지 않는다. 먼저 살펴보기 트리에서는 꺼진 브라우저를 켜지 않는다. */
    public Map<String, Object> open(McpCaller caller, String url) {
        // 같은 사이트를 쓰기 시작했다. 앞 turn 이 남긴 로그인 카드가 차례를 쥐고 있으면 차례를 청하기 전에 놓는다(multi-task-card 「대화가 넘어간 로그인 카드」)
        earlierLogins.siteUsed(caller.originExecution(), url);
        Optional<Map<String, Object>> off = off(caller);
        if (off.isPresent()) {
            return off.get();
        }
        try {
            BrowserTabControl.requireWebAddress(url);
        } catch (IllegalArgumentException ex) {
            return McpToolService.jsonFailure(
                Map.of("status", "invalid_url", "message", "http 나 https 의 공개 웹 주소만 열 수 있다. 내부 주소와 파일 주소는 열지 않는다."),
                ToolFailureText.askUser("invalid_url"));
        }
        Optional<Map<String, Object>> oauth = LoginScreenGuard.oauth(url);
        if (oauth.isPresent()) {
            return oauth.get();
        }
        String site = BlockedSites.host(url);
        toolSites.record(caller.executionId(), caller.context().toolCallId(), site);
        if (sites.forUser(caller.user().id()).test(url)) {
            return McpToolService.jsonFailure(
                Map.of("status", "blocked_site", "message", "그룹의 사이트 차단 설정으로 열지 않았다. 사용자가 직접 연다."),
                ToolFailureText.askUser("blocked_site"));
        }
        Optional<Map<String, Object>> owned = ownedSites.refusal(caller, url.strip());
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
            Optional<String> opened = tabs.open(caller.user().id(), url.strip(), access.canStart(caller));
            if (opened.isEmpty()) {
                return McpBrowserActPlan.readFailure(PageReadStatus.BROWSER_STOPPED);
            }
            taskKnowledgeTrail.visitScreen(caller.executionId(), site);
            runFrames.record(caller.user().id(), caller.originExecution().treeRootId(), opened.get(), site);
            Map<String, Object> body = new LinkedHashMap<>(Map.of("status", "ok", "tab_id", opened.get(), "site", site));
            if (started.restarted()) {
                body.put("browser_restarted", McpBrowserActPlan.RESTARTED_NOTICE);
            }
            return McpToolService.success(JSON.writeValueAsString(body));
        } catch (ApiException ex) {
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


    /** 이 도구들의 정의다. 정의는 {@link McpBrowserTabDefinitions} 가 갖는다. */
    public List<Map<String, Object>> definitions() {
        return McpBrowserTabDefinitions.all();
    }


    private Optional<Map<String, Object>> off(McpCaller caller) {
        AgentControlStatus status = control.status(caller.user());
        if (status.allowed()) {
            return access.turn(caller); // 쓸 수 있으면 사용자마다 한 건씩 쓰는 차례를 청한다(multi-task-card 「브라우저 차례(PR3)」)
        }
        return Optional.of(McpToolService.jsonFailure(access.refusal(caller, status), ToolFailureText.askUser(status.name().toLowerCase(Locale.ROOT))));
    }


    private Optional<Map<String, Object>> ready(McpCaller caller) {
        return off(caller).or(() -> start(caller));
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
        return started.failed().map(McpBrowserTabTools::startFailure);
    }


    /** CDP 실패를 자원 부족 신호로 센 뒤 도구 결과로 바꾼다. 탭 종료가 연달아 났으면 멈추라고 안내한다. */
    private Map<String, Object> cdpFailure(McpCaller caller, RuntimeException ex, String done) {
        return McpBrowserActPlan.cdpFailure(ex, done, access.cdpFailed(caller, ex));
    }


    private static Map<String, Object> startFailure(ErrorCode code) {
        return code == ErrorCode.BROWSER_CAPACITY ? capacity() : unavailable();
    }


    private static Map<String, Object> capacity() {
        return McpToolService.jsonFailure(
            Map.of("status", "browser_capacity", "message", "브라우저를 켤 수 없어요. 잠시 뒤 다시 부탁해 주세요"),
            ToolFailureText.askUser("browser_capacity"));
    }


    private static Map<String, Object> humanHeld(String done) {
        return McpToolService.jsonFailure(
            Map.of("status", "human_held", "message", "사용자가 「직접 할게요」 로 브라우저를 쓰는 중이다. " + done + "."),
            ToolFailureText.askUser("human_held"));
    }

}
