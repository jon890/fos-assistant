package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.action.application.dto.SiteLoggedIn;
import com.bifos.assistant.connector.action.application.port.SiteChangeRequests;
import com.bifos.assistant.connector.action.application.port.ServiceConnectResumes;
import com.bifos.assistant.connector.site.application.ServiceConnectTabs;
import com.bifos.assistant.connector.site.application.dto.RememberedConnect;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.browser.login.application.LoginWaits;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.HandoffGuides;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.mcp.application.dto.LoginCardResult;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 에이전트 브라우저 도구가 만난 로그인 화면을 Control Plane 동작 줄의 {@code LOGIN} 넘기기로 적는다(docs/features/browser/in-chat-login/design.md 의
 * 「PR1 에이전트 도구의 로그인 신호」). 승인 카드가 아니라 통과한 줄에 넘기기만 적어, 웹은 플러그인의 {@code need: login} 과 같은 로그인 카드를 그린다.
 * 넘기기 칸은 화면 조작의 사람 몫 멈춤처럼 같은 트랜잭션이 직접 적는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class BrowserLoginRequester implements BrowserLoginRequests, ServiceConnectResumes {

    /** 줄의 판정이다. 승인 없이 지난 줄이고 상시 허락과 대화 허락이 없다. */
    static final ToolPolicyDecision DECISION = new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE);
    private final ConnectorActionRepository actions;
    private final AgentExecutionRepository executions;
    private final ConnectorActionSignals signals;
    private final ConversationNotices conversations;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final BrowserRelogin relogin;
    private final BrowserLogins logins;
    private final SavedLoginAlerts alerts;
    private final TransactionTemplate transactions;
    private final ConnectorActionBodies bodies;
    private final ServiceConnectTabs connectTabs;
    private final LoginPages pages;
    private final LoginWaits waits;
    private final HandoffOpenings openings;
    private final SiteChangeRequests siteChanges;
    private final CardBrowserKeys keys;


    /**
     * {@inheritDoc}
     *
     * <p>줄을 적기 전에 저장한 로그인으로 다시 로그인한다(in-chat-login 설계 「PR3 같은 실행 안에서 이어 가기」 의 에이전트 도구, 설계 DECISION11). 마치면 줄을
     * 적지 않고 대화에 알림 줄을 남긴 뒤 탭을 새로 고친다. 새로 연 탭에 로그인 칸이 없었으면 줄도 알림 줄도 없이 탭만 새로 고친다. 끝나지 않았으면 같은 대화와
     * 사이트의 열린 카드를 가리키거나, 없으면 줄을 적고 카드가 남은 로그인 탭을 이어받는다. CDP 를 부르므로 트랜잭션 밖에서 돈다.
     *
     * <p>비서 글은 {@link HandoffGuides#clean} 으로 다듬어 경로마다 이렇게 둔다(handoff-screen 설계 「서버의 비서 글(3번)」 3). 새 줄은 그 글을 두고,
     * 같은 실행과 탭의 줄은 앞 글을 그대로 두며, 다시 쓰는 열린 카드는 새 글로 덮고(없으면 지운다), 다시 로그인으로 끝나면 버린다.
     */
    @Override
    public LoginCardResult requestLogin(CurrentUser user, Long originExecutionId, String tabId, String guide) {
        return requestLogin(user, originExecutionId, tabId, guide, false, false);
    }


    @Override
    public LoginCardResult requestLogin(CurrentUser user, Long originExecutionId, String tabId, String guide, boolean loginRequested, boolean siteBlocked) {
        var origin = executions.findById(originExecutionId)
            .filter(execution -> user.id().equals(execution.userId()))
            .orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null) {
            return LoginCardResult.of(NO_CONVERSATION);
        }
        String cleaned = HandoffGuides.clean(guide).orElse(null);
        Optional<RememberedConnect> connecting = connectTabs.take(user, origin, tabId);
        if (connecting.isPresent()) {
            // 사이트 연결이 연 탭에서 비서가 로그인 화면으로 옮겼다. 연결 카드로 적고 연결의 then 을 이어받는다(chat-service-connection 설계 「PR2 연결 도구」 의 3)
            LoginCardResult connected = request(user, origin, tabId, connectKey(user, origin, connecting.get().site()), ControlPlaneActions.SERVICE_CONNECT,
                new ServiceConnectArgs(connecting.get().site(), connecting.get().then()), cleaned, loginRequested, siteBlocked);
            // 다시 로그인하려던 새 탭에 로그인 칸이 없어 탭만 새로 고쳤다. 브라우저 도구는 그 탭을 다시 읽는다
            return connected.is(ServiceConnectRequests.NOT_LOGIN_PAGE) ? LoginCardResult.of(REFRESHED) : connected;
        }
        return request(user, origin, tabId, loginKey(user.id(), originExecutionId, tabId), ControlPlaneActions.BROWSER_LOGIN, null, cleaned, loginRequested, siteBlocked);
    }


    /**
     * {@inheritDoc}
     *
     * <p>저장한 로그인이 있으면 {@link BrowserRelogin#attemptAtLoginUrl} 로 그 탭을 판단하고 해 본 뒤 지금 길과 같게 끝낸다(설계 「PR10 저장한 로그인 먼저」 의
     * 3). 첫 판단이 로그인 화면이 아니면 줄 없이 {@link #NOT_LOGIN} 이다. 없으면 같은 대화와 사이트의 열린 카드를 가리키거나, 판단 없이 줄을 적고 진행 기록을
     * "판단 전" 으로 둔다(같은 절의 4). CDP 를 부르므로 트랜잭션 밖에서 돈다.
     */
    @Override
    public LoginCardResult requestLoginAt(CurrentUser user, Long originExecutionId, String tabId, String site, String guide, boolean siteBlocked) {
        var origin = executions.findById(originExecutionId)
            .filter(execution -> user.id().equals(execution.userId()))
            .orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null) {
            return LoginCardResult.of(NO_CONVERSATION);
        }
        String cleaned = HandoffGuides.clean(guide).orElse(null);
        String dedupeKey = siteLoginKey(user.id(), originExecutionId, site);
        Optional<ConnectorAction> existing = actions.findByDedupeKey(dedupeKey);
        if (existing.isPresent()) {
            return markBlocked(origin, tabId, site, siteBlocked, cardOf(existing.get()));
        }
        var choice = siteChanges.offer(user, origin, site, tabId, cleaned, siteBlocked);
        if (choice.isPresent()) {
            return new LoginCardResult(SITE_CHANGE_PENDING, choice.get());
        }
        // 카드를 내기 전의 판단 가운데 하나라도 막힘이면, 아래의 어느 길로 낸 카드든 막힘을 남긴다
        boolean blocked = siteBlocked;
        if (relogin.worthTrying(user.id(), site)) {
            Relogin result = relogin.attemptAtLoginUrl(BrowserTurnKeys.browser(origin), tabId, origin.id());
            if (result.reason() == SavedLoginReason.JUDGED_NOT_LOGIN) {
                // 쿠키로 이미 로그인된 화면이다. 값을 꺼내지 않았고 비서가 화면을 다시 읽어 이어 간다
                relogin.discard(BrowserTurnKeys.browser(origin), result);
                return LoginCardResult.of(NOT_LOGIN);
            }
            blocked |= result.siteBlocked();
            boolean untried = result.outcome() == ReloginOutcome.SKIPPED && result.tries().isEmpty() && result.tab() == null;
            if (!untried || relogin.siteSaved(user.id(), site)) {
                return markBlocked(origin, tabId, site, blocked,
                    markRequested(origin, settle(user, origin, tabId, dedupeKey, ControlPlaneActions.BROWSER_LOGIN, null, cleaned, site, result)));
            }
            // 다른 사이트의 저장 줄만 있어 이 사이트에서 저장한 로그인으로 해 보지 못했다. 저장한 로그인이 없을 때처럼 정보부터 받는다
        }
        Optional<ConnectorAction> open = openCard(user, origin, tabId, site, true);
        if (open.isPresent() && siteChanges.enabled()) {
            var next = replaceSameSite(user, origin, tabId, dedupeKey, cleaned, open.get(), site, null);
            logins.unjudged(next.publicId(), BrowserTurnKeys.browser(origin), site);
            logins.loginRequested(next.publicId(), BrowserTurnKeys.browser(origin));
            return markBlocked(origin, tabId, site, blocked, new LoginCardResult(REQUESTED, next.publicId()));
        }
        if (open.isPresent() && touch(open.get(), cleaned)) {
            logins.loginRequested(open.get().publicId(), keys.of(open.get()));
            waitOn(origin, tabId, site, open.get());
            return markBlocked(origin, tabId, site, blocked, new LoginCardResult(REQUESTED, open.get().publicId()));
        }
        Optional<ConnectorAction> leader = openCard(user, origin, tabId, site, false);
        ServiceConnectArgs args = screenArgs(loginArgs(site), BrowserTurnKeys.browser(origin), tabId, site);
        ConnectorAction written = transactions.execute(status -> write(user, origin, dedupeKey, tabId, ControlPlaneActions.BROWSER_LOGIN, args, cleaned,
            leader.isEmpty()));
        if (leader.isPresent()) {
            follow(origin, written, leader.get(), tabId, site);
            logins.loginRequested(written.publicId(), BrowserTurnKeys.browser(origin));
            return markBlocked(origin, tabId, site, blocked, new LoginCardResult(REQUESTED, written.publicId()));
        }
        // 카드가 판단 없이 아이디와 비밀번호 칸을 먼저 받는다(설계 「PR10 저장한 로그인 먼저」 의 기본 칸 카드)
        logins.unjudged(written.publicId(), BrowserTurnKeys.browser(origin), site);
        logins.loginRequested(written.publicId(), BrowserTurnKeys.browser(origin));
        return markBlocked(origin, tabId, site, blocked, new LoginCardResult(REQUESTED, written.publicId()));
    }


    @Override
    public String reloginOnly(CurrentUser user, Long originExecutionId, String tabId) {
        try {
            BrowserKey browserKey = keys.ofExecution(user.id(), originExecutionId)
                .orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
            Relogin result = relogin.attemptUnattended(browserKey, tabId, originExecutionId);
            if (result.done()) {
                relogin.reload(browserKey, tabId);
                return RELOGGED;
            }
            // 카드가 이어받지 않는다. 사람 단계에서 멈춘 로그인 탭을 닫고 잠금을 놓는다
            relogin.discard(browserKey, result);
            if (result.outcome() == ReloginOutcome.NO_LOGIN_SCREEN) {
                relogin.reload(browserKey, tabId);
                return REFRESHED;
            }
            alerts.blocked(user.id(), result);
            return UNATTENDED;
        } catch (RuntimeException ex) {
            log.warn("unattended relogin failed kind={}", ex.getClass().getSimpleName());
            return UNATTENDED;
        }
    }


    @Override
    public Optional<LoginCardResult> existingAt(CurrentUser user, Long originExecutionId, String site) {
        try {
            return actions.findByDedupeKey(siteLoginKey(user.id(), originExecutionId, site)).map(BrowserLoginRequester::cardOf);
        } catch (RuntimeException ex) {
            log.warn("browser login row lookup failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /**
     * {@inheritDoc}
     *
     * <p>사이트 연결이 연 탭에서 알리면 줄이 {@code service_connect} 키로 적히므로, 같은 실행과 탭의 열린 {@code service_connect} 로그인 카드도 찾는다.
     */
    @Override
    public Optional<LoginCardResult> existing(CurrentUser user, Long originExecutionId, String tabId) {
        try {
            Optional<LoginCardResult> own = actions.findByDedupeKey(loginKey(user.id(), originExecutionId, tabId)).map(BrowserLoginRequester::cardOf);
            if (own.isPresent()) {
                return own;
            }
            return actions.findOpenHandoffsOfTool(user.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT).stream()
                .filter(action -> Objects.equals(action.originExecutionId(), originExecutionId) && action.handoff().need() == HandoffNeed.LOGIN
                    && tabId.equals(action.handoff().tab()))
                .findFirst().map(BrowserLoginRequester::cardOf);
        } catch (RuntimeException ex) {
            log.warn("browser login row lookup failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    @Override
    public Optional<UUID> blockingLogin(CurrentUser user, Long conversationId) {
        if (conversationId == null) {
            return Optional.empty();
        }
        try {
            return Stream.of(ControlPlaneActions.BROWSER_LOGIN, ControlPlaneActions.SERVICE_CONNECT)
                .flatMap(tool -> actions.findOpenHandoffsOfTool(user.id(), ControlPlaneActions.CONNECTOR_ID, tool).stream())
                .filter(action -> conversationId.equals(action.conversationId()) && action.handoff().need() == HandoffNeed.LOGIN)
                .map(ConnectorAction::publicId).findFirst();
        } catch (RuntimeException ex) {
            log.warn("open login card lookup failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    @Override
    public boolean waiting(Long userId, String tabId) {
        try {
            // 간편인증 카드가 열린 탭도 같다. 카드가 값을 받는 동안 비서가 그 화면을 다루지 않는다
            return Stream.of(ControlPlaneActions.BROWSER_LOGIN, ControlPlaneActions.BROWSER_SIMPLE_AUTH)
                .flatMap(tool -> actions.findOpenHandoffsOfTool(userId, ControlPlaneActions.CONNECTOR_ID, tool).stream())
                .anyMatch(action -> action.handoff().need().signIn() && tabId.equals(action.handoff().tab()));
        } catch (RuntimeException ex) {
            log.warn("open browser login lookup failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 이미 적은 줄의 카드다. 열려 있으면 그 카드를 가리키고 닫혔으면 닫혔다고 한다. */
    private static LoginCardResult cardOf(ConnectorAction action) {
        ActionHandoff handoff = action.handoff();
        return new LoginCardResult(handoff != null && handoff.closedAt() == null ? REQUESTED : CLOSED, action.publicId());
    }


    /** 에이전트 도구가 낸 로그인 넘기기 줄의 {@code dedupe_key} 다. 동작, 사용자, origin 실행, 탭의 SHA-256 이다. */
    private static String loginKey(Long userId, Long originExecutionId, String tabId) {
        return Sha256.hex("fos-control-plane:" + ControlPlaneActions.BROWSER_LOGIN + ":" + userId + ":" + originExecutionId + ":" + tabId);
    }


    /**
     * 대화에서 부탁한 사이트 연결의 로그인 카드다. 같은 실행과 사이트면 줄은 하나다. 줄을 적기 전에 저장한 로그인으로 다시 로그인해 보고, 마치면 줄을 적지
     * 않는다. {@code then} 이 거짓이면 그때 연결 알림 줄도 남긴다. 연결 도구는 비서 글을 받지 않는다. CDP 를 부르므로 트랜잭션 밖에서 돈다.
     */
    LoginCardResult requestConnect(CurrentUser user, AgentExecution origin, String tabId, String site, boolean then, boolean siteBlocked) {
        return request(user, origin, tabId, connectKey(user, origin, site), ControlPlaneActions.SERVICE_CONNECT, new ServiceConnectArgs(site, then), null,
            false, siteBlocked);
    }


    /** 비서가 로그인 주소로 알린 넘기기 줄의 {@code dedupe_key} 다. 같은 실행과 사이트면 줄은 하나다. 동작, 사용자, origin 실행, 사이트의 SHA-256 이다. */
    private static String siteLoginKey(Long userId, Long originExecutionId, String site) {
        return Sha256.hex("fos-control-plane:" + ControlPlaneActions.BROWSER_LOGIN + ":" + userId + ":" + originExecutionId + ":site:" + site);
    }


    private static String connectKey(CurrentUser user, AgentExecution origin, String site) {
        return Sha256.hex("fos-control-plane:" + ControlPlaneActions.SERVICE_CONNECT + ":" + user.id() + ":" + origin.id() + ":" + site);
    }


    @Override
    public LoginCardResult resumeConnect(CurrentUser user, AgentExecution origin, String tabId, ServiceConnectArgs connect, String guide, boolean siteBlocked) {
        return request(user, origin, tabId, connectKey(user, origin, connect.site()), ControlPlaneActions.SERVICE_CONNECT, connect, guide, true, siteBlocked);
    }


    @Override
    public boolean hasConnect(CurrentUser user, AgentExecution origin, String site) {
        return actions.findByDedupeKey(connectKey(user, origin, site)).isPresent();
    }


    private LoginCardResult request(CurrentUser user, AgentExecution origin, String tabId, String dedupeKey, String toolName, ServiceConnectArgs connect,
        String guide, boolean loginRequested, boolean siteBlocked) {
        Optional<ConnectorAction> existing = actions.findByDedupeKey(dedupeKey);
        if (existing.isPresent()) {
            return markBlocked(origin, tabId, null, siteBlocked, cardOf(existing.get()));
        }
        String requestedSite = connect == null ? "" : connect.site();
        if (siteChanges.enabled()) {
            requestedSite = connect == null ? site(BrowserTurnKeys.browser(origin), tabId).orElseThrow(BrowserLogins::busy) : connect.site();
            var choice = siteChanges.offer(user, origin, requestedSite, tabId, guide, connect, siteBlocked);
            if (choice.isPresent()) {
                return new LoginCardResult(SITE_CHANGE_PENDING, choice.get());
            }
        }
        Relogin result = loginRequested ? relogin.attemptRequested(BrowserTurnKeys.browser(origin), tabId, origin.id()) : relogin.attempt(BrowserTurnKeys.browser(origin), tabId, origin.id());
        LoginCardResult requested = markBlocked(origin, tabId, null, siteBlocked || result.siteBlocked(),
            settle(user, origin, tabId, dedupeKey, toolName, connect, guide, requestedSite, result));
        return loginRequested ? markRequested(origin, requested) : requested;
    }


    /**
     * 카드를 내기 전에 한 판단이 사이트가 막은 화면이었으면 카드에 남긴다. 값을 넣거나 화면을 열지 않고 만료되는 카드는 카드 쪽의 판단이 없어, 여기서
     * 남기지 않으면 막힌 카드에 "다시 열기" 가 보인다(docs/features/browser/login-card-reopen/design.md 의 "사이트가 막은 카드").
     *
     * @param known 도구의 판단이나 저장한 로그인을 해 보던 판단이 이미 막힘으로 나왔는가. 거짓이면 그 탭의 지금 화면을 앞서 판단한 기억을 찾는다. 참이면 그사이
     * 만료된 카드에도 적는다
     */
    private LoginCardResult markBlocked(AgentExecution origin, String tabId, String site, boolean known, LoginCardResult requested) {
        if (requested.cardId() != null && (known || REQUESTED.equals(requested.status()) && pages.siteBlocked(BrowserTurnKeys.browser(origin), tabId, site))) {
            logins.siteBlocked(requested.cardId(), origin.userId());
        }
        return requested;
    }


    /** 카드가 남았으면 그 카드도 비서가 로그인을 요청한 맥락으로 판단하게 한다. */
    private LoginCardResult markRequested(AgentExecution origin, LoginCardResult requested) {
        if (REQUESTED.equals(requested.status()) && requested.cardId() != null) {
            logins.loginRequested(requested.cardId(), BrowserTurnKeys.browser(origin));
        }
        return requested;
    }


    /**
     * 다시 로그인의 결과로 끝낸다. 마쳤으면 탭을 새로 고치고, 새로 연 탭에 로그인 칸이 없었으면 탭만 새로 고치며, 그 밖에는 열린 카드를
     * 이어받거나 줄을 적는다.
     *
     * @param requestedSite 다시 로그인을 해 보기 전에 정한 사이트. 다시 로그인이 사이트를 알리지 않아도 카드에 사이트가 남게 한다. 모르면 빈 글이다
     */
    private LoginCardResult settle(CurrentUser user, AgentExecution origin, String tabId, String dedupeKey, String toolName, ServiceConnectArgs connect,
        String guide, String requestedSite, Relogin result) {
        if (result.done()) {
            if (siteChanges.enabled()) {
                siteChanges.loggedIn(user, result.site());
            }
            if (connect != null && !connect.then()) {
                notice(origin, ServiceConnectArgs.connectedNoticeOf(LoginSites.withAddress(LoginSites.name(connect.site()), connect.site())));
            }
            relogin.reload(BrowserTurnKeys.browser(origin), tabId);
            if (!result.site().isBlank()) {
                events.publishEvent(new SiteLoggedIn(user.id(), origin.id(), List.of(), result.site()));
            }
            return new LoginCardResult(RELOGGED, null);
        }
        if (result.outcome() == ReloginOutcome.NO_LOGIN_SCREEN) {
            // 같은 주소로 새로 연 탭에 로그인 칸이 없었다. 멈춘 탭을 새로 고쳐 다시 읽게 하고, 로그인됐는지는 모델이 그 화면으로 판단한다
            relogin.discard(BrowserTurnKeys.browser(origin), result);
            relogin.reload(BrowserTurnKeys.browser(origin), tabId);
            if (connect != null) {
                connectTabs.remember(user.id(), origin.id(), tabId, connect.site(), connect.then());
                return new LoginCardResult(ServiceConnectRequests.NOT_LOGIN_PAGE, null);
            }
            return new LoginCardResult(REFRESHED, null);
        }
        alerts.blocked(user.id(), result);
        String site = connect != null ? connect.site() : result.site().isBlank() ? requestedSite : result.site();
        if (connect == null || siteChanges.enabled()) {
            Optional<ConnectorAction> open;
            try {
                open = openCard(user, origin, tabId, site, true);
            } catch (RuntimeException ex) {
                // 이어받을 카드를 찾지 못한 채 끝난다. 남은 로그인 탭의 잠금이 다른 일의 브라우저 사용을 막지 않게 한다
                relogin.discard(BrowserTurnKeys.browser(origin), result);
                throw ex;
            }
            // 고르는 사이 사람이 카드를 닫았으면 넘기기 시각을 바꾸지 못한다. 그때는 아래에서 새 카드를 만든다(rule-68)
            if (open.isPresent() && siteChanges.enabled()) {
                ConnectorAction next;
                try {
                    next = replaceSameSite(user, origin, tabId, dedupeKey, guide, open.get(), site, connect);
                } catch (RuntimeException ex) {
                    // 앞 카드를 바꾸지 못하면 로그인 탭을 이어받을 카드가 없다. 남기면 로그인 잠금이 다른 일의 브라우저 사용을 막는다
                    relogin.discard(BrowserTurnKeys.browser(origin), result);
                    throw ex;
                }
                logins.adopt(next.publicId(), BrowserTurnKeys.browser(origin), result);
                return new LoginCardResult(REQUESTED, next.publicId());
            }
            if (open.isPresent() && touch(open.get(), guide)) {
                // 다시 로그인이 남긴 로그인 탭(인증번호 단계 등)은 그 카드가 이어받는다. 카드가 이미 로그인 탭을 가졌으면 adopt 가 닫는다
                logins.adopt(open.get().publicId(), BrowserTurnKeys.browser(origin), result);
                waitOn(origin, tabId, result.site(), open.get());
                return new LoginCardResult(REQUESTED, open.get().publicId());
            }
        }
        // 다시 로그인이 로그인 탭을 남겼으면 이 카드가 그 탭으로 로그인을 받아야 하므로 따라가지 않는다
        Optional<ConnectorAction> leader = connect == null && result.tab() == null ? openCard(user, origin, tabId, result.site(), false) : Optional.empty();
        ServiceConnectArgs args = screenArgs(connect == null ? loginArgs(site) : connect, BrowserTurnKeys.browser(origin), tabId, site);
        ConnectorAction written;
        try {
            written = transactions.execute(status -> write(user, origin, dedupeKey, tabId, toolName, args, guide, leader.isEmpty()));
        } catch (RuntimeException ex) {
            relogin.discard(BrowserTurnKeys.browser(origin), result);
            throw ex;
        }
        if (leader.isPresent()) {
            follow(origin, written, leader.get(), tabId, result.site());
            return new LoginCardResult(REQUESTED, written.publicId());
        }
        logins.adopt(written.publicId(), BrowserTurnKeys.browser(origin), result);
        return new LoginCardResult(REQUESTED, written.publicId());
    }


    /**
     * 그 대화에서 같은 사이트의 열린 로그인 카드다. 이어 간 실행이 같은 로그인 화면을 다시 만나도 카드를 하나로 둔다(in-chat-login 설계 「PR1 에이전트 도구의
     * 로그인 신호」). 같은 탭이면 바로 맞고, 다른 탭이면 그 카드의 탭을 지금 읽어 등록 도메인이 같을 때만 맞는다. 탭이 없어진 카드는 이어받지 않는다. 어느
     * 쪽이든 카드가 이미 다른 사이트에 로그인하는 중이면 맞지 않는다. 같은 탭이 그사이 다른 사이트의 로그인 화면으로 옮겨 갔을 때다.
     *
     * @param own 참이면 같은 하위 작업의 카드만 찾는다. 이어받을 카드다({@link #sameSubtask}). 거짓이면 다른 하위 작업이 띄운 카드만 찾는다. 이어받지 못해
     * 따라갈 카드다({@link #follow}). 하위 작업의 실행만 따라간다. 다른 카드를 따라가는 넘기기는 로그인을 받지 않으므로 어느 쪽에도 맞지 않는다
     */
    private Optional<ConnectorAction> openCard(CurrentUser user, AgentExecution origin, String tabId, String knownSite, boolean own) {
        if (!own && origin.subtaskId() == null) {
            // 따라가는 넘기기는 앞 카드가 닫힐 때 하위 작업의 다시 실행으로만 이어 간다. 대화 turn 의 넘기기는 따라가지 않는다
            return Optional.empty();
        }
        boolean enabled = siteChanges.enabled();
        Stream<String> tools = enabled ? Stream.of(ControlPlaneActions.BROWSER_LOGIN, ControlPlaneActions.SERVICE_CONNECT)
            : Stream.of(ControlPlaneActions.BROWSER_LOGIN);
        List<ConnectorAction> open = tools.flatMap(tool -> actions.findOpenHandoffsOfTool(user.id(), ControlPlaneActions.CONNECTOR_ID, tool).stream())
            .filter(action -> enabled ? action.status() == null : Objects.equals(action.conversationId(), origin.conversationId()))
            .filter(action -> action.handoff().need() == HandoffNeed.LOGIN && action.handoff().tab() != null)
            .filter(action -> (enabled ? own : sameSubtask(action, origin) == own) && waits.following(action.publicId()).isEmpty()).toList();
        if (open.isEmpty()) {
            return Optional.empty();
        }
        Optional<String> site = knownSite.isEmpty() ? site(BrowserTurnKeys.browser(origin), tabId) : Optional.of(knownSite);
        if (enabled && site.isPresent()) {
            return open.stream().filter(action -> {
                action.attachOpener(bodies);
                return logins.site(keys.of(action), action.publicId()).or(() -> ServiceConnectArgs.loginSiteOf(action))
                    .filter(site.get()::equals).isPresent();
            }).max(Comparator.comparing(ConnectorAction::id));
        }
        Predicate<ConnectorAction> sameLogin = action -> site.isEmpty()
            || logins.site(keys.of(action), action.publicId()).filter(working -> !working.equals(site.get())).isEmpty();
        Optional<ConnectorAction> sameTab = open.stream().filter(action -> action.handoff().tab().equals(tabId)).filter(sameLogin)
            .reduce((first, second) -> second);
        if (sameTab.isPresent() || site.isEmpty()) {
            return sameTab;
        }
        return open.stream().filter(action -> !action.handoff().tab().equals(tabId))
            .filter(action -> site(keys.of(action), action.handoff().tab()).filter(site.get()::equals).isPresent()).filter(sameLogin)
            .reduce((first, second) -> second);
    }


    /**
     * 카드를 만든 실행과 지금 실행이 같은 하위 작업에 속하는가(둘 다 하위 작업 밖이어도 같다). 하위 작업의 로그인 기다림과 로그인 뒤 다시 깨우기는 카드를
     * 만든 실행의 하위 작업으로만 찾으므로, 다른 하위 작업의 카드를 이어받으면 지금 하위 작업은 기다리지도 깨어나지도 않는다.
     */
    private boolean sameSubtask(ConnectorAction card, AgentExecution origin) {
        return Objects.equals(card.originExecutionId(), origin.id()) || card.originExecutionId() != null && executions
            .findById(card.originExecutionId()).filter(cardOrigin -> Objects.equals(cardOrigin.subtaskId(), origin.subtaskId())).isPresent();
    }


    /**
     * 새로 적은 넘기기가 다른 하위 작업의 로그인 카드를 따라가게 둔다(in-chat-login 설계 「같은 로그인을 기다리는 다른 하위 작업」). 사람은 앞 카드에서 한 번만
     * 로그인한다. 이 넘기기는 하위 작업이 멈추고 다시 깨어나는 근거로만 열려 있고, 앞 카드가 로그인을 마치면 함께 닫힌다. 지금 탭은 로그인이 끝나면 주소가
     * 그대로일 때 새로 고친다.
     */
    private void follow(AgentExecution origin, ConnectorAction written, ConnectorAction leader, String tabId, String knownSite) {
        Optional<String> site = knownSite == null || knownSite.isEmpty() ? site(BrowserTurnKeys.browser(origin), tabId) : Optional.of(knownSite);
        waits.follow(written.publicId(), leader.publicId(), site.orElse(""));
        site.ifPresent(found -> waits.waitOn(BrowserTurnKeys.browser(origin), found, tabId));
        log.info("browser login follows an open card site={}", site.orElse(""));
        // 줄을 적는 사이 앞 카드가 닫혔으면 그 닫힘 사건은 따라가기 기록보다 먼저 지나가 다시 오지 않는다. 같은 사건을 한 번 더 내어, 로그인으로 끝난 카드면
        // 이 넘기기도 닫히고 그만둔 카드면 따라가기가 풀리게 한다
        Optional<ConnectorAction> closed = actions.findById(leader.id()).filter(now -> now.handoff() != null && now.handoff().closedAt() != null);
        if (closed.isPresent()) {
            if (HandoffOutcome.continues(closed.get().handoff().outcome())) {
                // 앞 카드가 닫히며 한 탭 새로 고침도 이 탭의 기록보다 먼저 지나갔다. 옛 로그인 화면으로 이어 가지 않게 여기서 새로 고친다
                site.ifPresent(found -> waits.reloadLate(BrowserTurnKeys.browser(origin), found));
            }
            events.publishEvent(new ConnectorActionChanged(leader.conversationId(), leader.publicId()));
        }
    }


    /** 그 탭의 지금 등록 도메인이다. 읽지 못하면 빈 값이다. */
    private Optional<String> site(BrowserKey browserKey, String tab) {
        return pages.read(browserKey, tab).map(page -> LoginSites.site(page.host()).orElse(page.host()));
    }


    /**
     * 다른 탭의 카드를 이어받았으면 지금 탭과 카드의 탭이 그 사이트의 카드 로그인을 기다리게 둔다. 로그인을 마치면 주소가 그대로인 두 탭을 새로
     * 고친다({@link LoginWaits}). 카드의 탭도 두는 까닭은, 다시 로그인이 남긴 로그인 탭을 카드가 이어받으면 카드의 멈춘 탭이 지금 탭으로 바뀌기 때문이다.
     */
    private void waitOn(AgentExecution origin, String tabId, String knownSite, ConnectorAction card) {
        String cardTab = card.handoff().tab();
        if (cardTab.equals(tabId)) {
            return;
        }
        Optional<String> site = knownSite.isEmpty() ? site(BrowserTurnKeys.browser(origin), tabId) : Optional.of(knownSite);
        site.ifPresent(found -> {
            waits.waitOn(BrowserTurnKeys.browser(origin), found, tabId);
            waits.waitOn(keys.of(card), found, cardTab);
        });
    }


    private ServiceConnectArgs loginArgs(String site) {
        return siteChanges.enabled() && site != null && !site.isBlank() ? new ServiceConnectArgs(site, true) : null;
    }


    /**
     * 로그인 화면의 호스트를 인자에 붙인다. 사이트의 등록 도메인과 같을 때만 붙이고, 없으면 인자를 그대로 둔다. 탭을 읽으므로 트랜잭션 밖에서 부른다.
     */
    private ServiceConnectArgs screenArgs(ServiceConnectArgs args, BrowserKey browserKey, String tabId, String site) {
        if (args == null || !args.loginHost().isBlank() || tabId == null || tabId.isBlank() || site == null || site.isBlank()) {
            return args;
        }
        return args.withLoginHost(screenHost(browserKey, tabId, site));
    }


    private String screenHost(BrowserKey browserKey, String tabId, String site) {
        return pages.read(browserKey, tabId).map(LoginPage::host).filter(host -> LoginSites.site(host).filter(site::equals).isPresent()).orElse("");
    }


    /** 새 카드를 먼저 저장해 공개 번호를 만든 뒤 앞 카드와 그 카드만 기다리던 작업을 한 트랜잭션에서 옮긴다. */
    private ConnectorAction replaceSameSite(CurrentUser user, AgentExecution origin, String tabId, String dedupeKey, String guide, ConnectorAction earlier, String site, ServiceConnectArgs connect) {
        ServiceConnectArgs args = screenArgs(connect == null ? loginArgs(site) : connect, BrowserTurnKeys.browser(origin), tabId, site);
        return transactions.execute(status -> {
            String tool = connect == null ? ControlPlaneActions.BROWSER_LOGIN : ControlPlaneActions.SERVICE_CONNECT;
            ConnectorAction replacement = write(user, origin, dedupeKey, tabId, tool, args, guide, true);
            if (!siteChanges.replaceSameSite(user, earlier, replacement)) {
                throw new ApiException(ErrorCode.PLAN_CHANGED, "login card changed");
            }
            return replacement;
        });
    }


    /**
     * 이어받은 카드의 넘기기 시각을 새로 적어 웹이 그 카드를 다시 펼치게 한다. 화면의 비서 글은 이번 글로 덮고, 없으면 지워 앞 실행의 안내가 남지 않게
     * 한다. 그사이 카드가 닫혔거나 적지 못했으면 거짓이고, 부르는 쪽이 새 카드를 만든다.
     */
    private boolean touch(ConnectorAction card, String guide) {
        try {
            return Boolean.TRUE.equals(transactions.execute(status -> {
                if (actions.touchHandoff(card.id(), clock.instant()) != 1) {
                    return false;
                }
                // 위 갱신이 줄을 잠갔다. 다시 읽은 줄의 비서 글을 덮으면 커밋 때 함께 적힌다
                actions.findById(card.id()).ifPresent(locked -> bodies.guideHandoff(locked, guide));
                signals.publishAfterCommit(List.of(card));
                return true;
            }));
        } catch (RuntimeException ex) {
            log.warn("open login card touch failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 알림 줄을 남긴다. 남기지 못해도 다시 로그인은 끝났으므로 로그만 남긴다. */
    private void notice(AgentExecution origin, String text) {
        try {
            conversations.post(origin.conversationId(), text);
        } catch (RuntimeException ex) {
            log.warn("relogin notice failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** @param announce 로그인 알림을 내는가. 다른 카드의 로그인을 따라가는 넘기기는 사람이 할 것이 없어 알리지 않는다 */
    private ConnectorAction write(CurrentUser user, AgentExecution origin, String dedupeKey, String tabId, String toolName,
        ServiceConnectArgs connect, String guide, boolean announce) {
        Instant now = clock.instant();
        String argsJson = connect == null ? null : connect.json();
        ConnectorAction action = ConnectorAction.decided(user.id(), ControlPlaneActions.CONNECTOR_ID, origin.agentId(), origin,
            ControlPlaneActions.hermesTool(toolName), toolName, DECISION, true, dedupeKey, Sha256.hex(argsJson == null ? tabId : argsJson), now);
        openings.open(action, ActionHandoff.open(HandoffNeed.LOGIN, tabId, now),
            announce ? HandoffNotice.of(ControlPlaneActions.TITLE) : HandoffNotice.quiet());
        if (argsJson != null) {
            bodies.sealArgs(action, argsJson);
        }
        bodies.guideHandoff(action, guide);
        return action;
    }
}
