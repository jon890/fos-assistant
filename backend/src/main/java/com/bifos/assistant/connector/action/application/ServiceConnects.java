package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.site.application.ServiceConnectTabs;
import com.bifos.assistant.connector.action.application.dto.ConnectRequested;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 대화에서 부탁한 사이트 연결이다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」 전반 1~4).
 *
 * <p>같은 사용자와 사이트의 연결은 JVM 잠금 아래에서 하나씩 돈다. 열린 연결 카드가 있으면 새 탭을 열지 않고 그 카드를 다시 펼치며 {@code then} 은 참으로만
 * 바뀐다. 없으면 그 실행의 탭으로 열고, 옮겨 간 주소를 다시 판정한 뒤 로그인 화면이면 로그인 카드를 적는다. 사이트 이름은 서버가 정한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class ServiceConnects implements ServiceConnectRequests {

    private static final int LOCK_STRIPES = 64;

    private final AgentExecutionRepository executions;
    private final ConnectorActionRepository actions;
    private final ConnectorActionBodies bodies;
    private final BrowserTabControl tabs;
    private final BrowserLeftTabs leftTabs;
    private final BrowserSiteBlocks siteBlocks;
    private final LoginPages pages;
    private final ConnectorSiteOwners owners;
    private final ServiceConnectTabs connectTabs;
    private final BrowserLoginRequester requester;
    private final ConversationNotices conversations;
    private final NotificationService notifications;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final Clock clock;
    /** 사용자와 사이트 열쇠를 나눠 거는 고정 잠금이다. 잠금을 지우지 않아 같은 열쇠에 서로 다른 잠금이 함께 쓰이지 않는다. */
    private final ReentrantLock[] locks = IntStream.range(0, LOCK_STRIPES).mapToObj(ignored -> new ReentrantLock()).toArray(ReentrantLock[]::new);


    @Override
    public Map<String, Object> connect(CurrentUser user, Long originExecutionId, String url, boolean then, boolean start) {
        AgentExecution origin = executions.findById(originExecutionId)
            .orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null) {
            return status(NO_CONVERSATION);
        }
        String host = BlockedSites.host(url);
        String site = LoginSites.site(host).orElse(host);
        if (siteBlocks.forUser(user.id()).test(url)) {
            return status(BLOCKED_SITE);
        }
        ReentrantLock lock = locks[Math.floorMod((user.id() + ":" + site).hashCode(), LOCK_STRIPES)];
        lock.lock();
        try {
            Optional<ConnectorAction> open = openCard(user, origin, site);
            Optional<Map<String, Object>> reopened = open.flatMap(card -> reopen(card, site, then));
            return reopened.orElseGet(() -> open(user, origin, url, site, then, start));
        } finally {
            lock.unlock();
        }
    }


    /**
     * 그 대화에서 같은 사이트의 열린 연결 카드다. 다른 대화(예약 작업이 남긴 카드 등)의 카드는 지금 대화에 보이지 않으므로 다시 쓰지 않는다. 인자가 암호문이라
     * 줄을 읽어 사이트로 맞춘다.
     */
    private Optional<ConnectorAction> openCard(CurrentUser user, AgentExecution origin, String site) {
        return actions.findOpenHandoffsOfTool(user.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT).stream()
            .filter(action -> Objects.equals(action.conversationId(), origin.conversationId()))
            .filter(action -> ServiceConnectArgs.of(action).filter(args -> args.site().equals(site)).isPresent())
            .findFirst();
    }


    /**
     * 열린 카드를 다시 펼친다. 줄을 잠그고 {@code then} 이 참으로 바뀌면 인자와 해시를 함께 고친다. 넘기기 시각을 새로 적어 웹이 그 카드를 새로 펼칠 카드로 보게
     * 하고, 늘 변경 사건을 낸다.
     */
    private Optional<Map<String, Object>> reopen(ConnectorAction found, String site, boolean then) {
        ConnectorAction action = transactions.execute(status -> {
            ConnectorAction locked = actions.findByPublicIdForUpdate(found.publicId()).orElse(null);
            if (locked == null || locked.handoff() == null || locked.handoff().closedAt() != null) {
                // 찾은 뒤 사람이 그 카드를 닫았다. 다시 펼칠 카드가 없으므로 새로 연다
                return null;
            }
            ServiceConnectArgs args = ServiceConnectArgs.of(locked).orElse(new ServiceConnectArgs(site, true));
            if (then && !args.then()) {
                ServiceConnectArgs next = new ServiceConnectArgs(args.site().isEmpty() ? site : args.site(), true);
                bodies.sealArgs(locked, next.json());
                actions.saveAndFlush(locked);
                actions.replaceArgsHash(locked.id(), Sha256.hex(next.json()));
            }
            actions.touchHandoff(locked.id(), clock.instant());
            new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(locked));
            return locked;
        });
        if (action == null) {
            return Optional.empty();
        }
        Map<String, Object> body = status(LOGIN_REQUESTED);
        body.put("handoff_id", action.publicId().toString());
        body.put("reused", true);
        return Optional.of(body);
    }


    private Map<String, Object> open(CurrentUser user, AgentExecution origin, String url, String site, boolean then, boolean start) {
        Optional<String> opened = tabs.open(user.id(), url, start);
        if (opened.isEmpty()) {
            return status(BROWSER_STOPPED);
        }
        String tab = opened.get();
        Optional<LoginPage> page = pages.settle(user.id(), tab);
        if (page.isPresent()) {
            Optional<Map<String, Object>> moved = moved(user, tab, page.get().url());
            if (moved.isPresent()) {
                return moved.get();
            }
        }
        Map<String, Object> body;
        if (page.isEmpty() || !page.get().asksLogin()) {
            connectTabs.remember(user.id(), origin.id(), tab, site, then);
            body = status(NOT_LOGIN_PAGE);
        } else {
            ConnectRequested requested = requester.requestConnect(user, origin, tab, site, then);
            body = status(requested.status());
            if (requested.handoffId() != null) {
                body.put("handoff_id", requested.handoffId().toString());
            }
            body.put("then", then);
        }
        body.put("tab_id", tab);
        body.put("site", site);
        return body;
    }


    /** 옮겨 간 주소가 공개 웹이 아니거나, 관리자가 막았거나, 플러그인이 맡으면 그 탭을 닫고 까닭이다. 맡는지 알 수 없으면 닫고 판정하지 못했다고 한다. */
    private Optional<Map<String, Object>> moved(CurrentUser user, String tab, String now) {
        Map<String, Object> body;
        try {
            BrowserTabControl.requireWebAddress(now);
            if (siteBlocks.forUser(user.id()).test(now)) {
                body = status(BLOCKED_SITE);
            } else {
                Optional<SiteOwner> owner = owners.owner(user, now);
                if (owner.isEmpty()) {
                    return Optional.empty();
                }
                body = status(PLUGIN_SITE);
                body.put("connector", owner.get().connectorId());
                body.put("title", owner.get().title());
                body.put("connected", owner.get().connected());
                body.put("link", owner.get().link());
            }
        } catch (IllegalArgumentException ex) {
            body = status(INVALID_URL);
        } catch (RuntimeException ex) {
            log.warn("service connect moved check failed kind={}", ex.getClass().getSimpleName());
            body = status(UNAVAILABLE);
        }
        close(user, tab);
        return Optional.of(body);
    }


    /** 이 연결 요청이 연 탭을 닫는다. 막는 사이트로 옮겨 간 탭도 닫아야 하므로 일반 닫기(막는 사이트를 건너뜀)가 아니라 연 쪽이 회수하는 길을 쓴다. */
    private void close(CurrentUser user, String tab) {
        leftTabs.close(user.id(), tab, clock.instant());
    }


    private static Map<String, Object> status(String status) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        return body;
    }
}
