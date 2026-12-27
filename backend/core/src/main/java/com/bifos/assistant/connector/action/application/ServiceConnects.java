package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.action.application.port.YieldedLoginCards;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.site.application.ServiceConnectTabs;
import com.bifos.assistant.mcp.application.dto.LoginCardResult;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
    /** 로그인 화면인지 답을 얻지 못한 결과다. 로그인 화면이 아니라는 답과 다르다. */
    private static final Set<ScreenVerdict> UNJUDGED = EnumSet.of(ScreenVerdict.FAILED, ScreenVerdict.LIMIT, ScreenVerdict.UNREADABLE);

    private final AgentExecutionRepository executions;
    private final ConnectorActionRepository actions;
    private final ConnectorActionBodies bodies;
    private final BrowserTabControl tabs;
    private final BrowserLeftTabs leftTabs;
    private final LoginPages pages;
    private final ConnectorSiteOwners owners;
    private final ServiceConnectTabs connectTabs;
    private final BrowserLoginRequester requester;
    private final ConnectorActionSignals signals;
    private final ConversationNotices conversations;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final HandoffOpenings openings;
    private final YieldedLoginCards yields;
    /** 사용자와 사이트 열쇠를 나눠 거는 고정 잠금이다. 잠금을 지우지 않아 같은 열쇠에 서로 다른 잠금이 함께 쓰이지 않는다. */
    private final ReentrantLock[] locks = IntStream.range(0, LOCK_STRIPES).mapToObj(ignored -> new ReentrantLock()).toArray(ReentrantLock[]::new);


    @Override
    public Map<String, Object> connect(CurrentUser user, Long originExecutionId, String url, boolean then, boolean start, BiFunction<String, String, Optional<String>> shownCode) {
        AgentExecution origin = executions.findById(originExecutionId)
            .orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null) {
            return status(NO_CONVERSATION);
        }
        if (BrowserTabControl.nonPublicAddress(url)) {
            return status(INVALID_URL);
        }
        String host = WebHosts.host(url);
        String site = LoginSites.site(host).orElse(host);
        ReentrantLock lock = locks[Math.floorMod((user.id() + ":" + site).hashCode(), LOCK_STRIPES)];
        lock.lock();
        try {
            // 비서는 하위 작업의 카드도 다시 쓴다. 그 하위 작업이 아직 도는 중이면 카드를 바꿀 수 없어 연결이 실패하기 때문이다
            Optional<ConnectorAction> open = openCard(user, origin, args -> args.site().equals(site) && !args.forPlugin(),
                card -> origin.subtaskId() == null || sameSubtask(origin, card));
            Optional<Map<String, Object>> reopened = open.flatMap(card -> reopen(card, LOGIN_REQUESTED, then));
            return reopened.orElseGet(() -> open(user, origin, url, site, then, start, shownCode));
        } finally {
            lock.unlock();
        }
    }


    @Override
    public Map<String, Object> connectPlugin(CurrentUser user, Long originExecutionId, String connectorId, boolean then) {
        AgentExecution origin = executions.findById(originExecutionId)
            .orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null) {
            return status(NO_CONVERSATION);
        }
        Optional<SiteOwner> owner = owners.byId(user, connectorId);
        if (owner.isEmpty()) {
            return status(UNKNOWN_CONNECTOR);
        }
        if (owner.get().connected()) {
            conversations.post(origin.conversationId(), "「" + owner.get().title() + "」 은 이미 연결돼 있어요.");
            return named(status(ALREADY_CONNECTED), owner.get());
        }
        ReentrantLock lock = locks[Math.floorMod((user.id() + ":plugin:" + connectorId).hashCode(), LOCK_STRIPES)];
        lock.lock();
        try {
            Optional<ConnectorAction> open = openCard(user, origin, args -> connectorId.equals(args.connector()), card -> sameSubtask(origin, card));
            Optional<Map<String, Object>> reopened = open.flatMap(card -> reopen(card, CONNECTION_REQUESTED, then));
            return named(reopened.orElseGet(() -> requestCard(user, origin, owner.get(), then)), owner.get());
        } finally {
            lock.unlock();
        }
    }


    private static Map<String, Object> named(Map<String, Object> body, SiteOwner owner) {
        body.put("connector", owner.connectorId());
        body.put("title", owner.title());
        return body;
    }


    /**
     * 플러그인 연결 칸 카드의 줄을 적는다. 같은 실행과 플러그인이면 줄은 하나이고, 그 카드가 이미 닫혔으면 {@code closed} 다. 칸이 없는 플러그인의 로그인
     * 확인은 카드 API 가 이어 한다.
     */
    private Map<String, Object> requestCard(CurrentUser user, AgentExecution origin, SiteOwner owner, boolean then) {
        String dedupeKey = Sha256.hex("fos-control-plane:" + ControlPlaneActions.SERVICE_CONNECT + ":" + user.id() + ":" + origin.id()
            + ":connector:" + owner.connectorId());
        Optional<ConnectorAction> existing = actions.findByDedupeKey(dedupeKey);
        if (existing.isPresent()) {
            ActionHandoff handoff = existing.get().handoff();
            Map<String, Object> body = status(handoff != null && handoff.closedAt() == null ? CONNECTION_REQUESTED : CLOSED);
            body.put("handoff_id", existing.get().publicId().toString());
            return body;
        }
        ConnectorAction written = transactions.execute(status -> {
            Instant now = clock.instant();
            ServiceConnectArgs args = ServiceConnectArgs.plugin(owner.connectorId(), then);
            ConnectorAction action = ConnectorAction.decided(user.id(), ControlPlaneActions.CONNECTOR_ID, origin.agentId(), origin,
                ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT), ControlPlaneActions.SERVICE_CONNECT,
                BrowserLoginRequester.DECISION, true, dedupeKey, Sha256.hex(args.json()), now);
            openings.open(action, ActionHandoff.open(HandoffNeed.CONNECTION, null, now), HandoffNotice.of(owner.title()));
            bodies.sealArgs(action, args.json());
            return action;
        });
        Map<String, Object> body = status(CONNECTION_REQUESTED);
        body.put("handoff_id", written.publicId().toString());
        return body;
    }


    /**
     * 그 대화에서 이 실행이 다시 쓸 수 있는 같은 대상의 열린 연결 카드다. 다른 대화(예약 작업이 남긴 카드 등)의 카드는 지금 대화에 보이지 않으므로 다시 쓰지
     * 않는다. 새 부탁에 자리를 내준 카드도 새 화면과 새 코드로 바꿔야 하므로 다시 쓰지 않는다. 인자가 암호문이라 줄을 읽어 대상으로 맞춘다.
     */
    private Optional<ConnectorAction> openCard(CurrentUser user, AgentExecution origin, Predicate<ServiceConnectArgs> sameTarget,
        Predicate<ConnectorAction> sameOwner) {
        return actions.findOpenHandoffsOfTool(user.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT).stream()
            .filter(action -> Objects.equals(action.conversationId(), origin.conversationId()))
            .filter(sameOwner).filter(action -> !yields.yielded(action))
            .filter(action -> ServiceConnectArgs.of(action).filter(sameTarget).isPresent())
            .findFirst();
    }


    /**
     * 열린 연결 카드가 이 실행과 같은 하위 작업의 것인가. 이어 가기는 카드를 낸 실행의 하위 작업만 깨우므로, 다른 하위 작업의 카드를 다시 펼치면 그 작업은 연결 대기가
     * 기록되지 않아 연결을 마쳐도 이어 가지 못한다. 그래서 하위 작업이 다르면 자기 카드를 새로 만든다. 하위 작업이 낸 사이트 카드는
     * 앞 카드를 대신하고, 앞 카드를 기다리던 하위 작업도 새 카드를 기다린다({@link BrowserLoginRequester}).
     */
    private boolean sameSubtask(AgentExecution origin, ConnectorAction card) {
        Long cardSubtask = card.originExecutionId() == null ? null
            : executions.findById(card.originExecutionId()).map(AgentExecution::subtaskId).orElse(null);
        return Objects.equals(cardSubtask, origin.subtaskId());
    }


    /**
     * 열린 카드를 다시 펼친다. 줄을 잠그고 {@code then} 이 참으로 바뀌면 인자와 해시를 함께 고친다. 넘기기 시각을 새로 적어 웹이 그 카드를 새로 펼칠 카드로 보게
     * 하고, 늘 변경 사건을 낸다.
     */
    private Optional<Map<String, Object>> reopen(ConnectorAction found, String resultStatus, boolean then) {
        ConnectorAction action = transactions.execute(status -> {
            ConnectorAction locked = actions.findByPublicIdForUpdate(found.publicId()).orElse(null);
            if (locked == null || locked.handoff() == null || locked.handoff().closedAt() != null) {
                // 찾은 뒤 사람이 그 카드를 닫았다. 다시 펼칠 카드가 없으므로 새로 연다
                return null;
            }
            ServiceConnectArgs args = ServiceConnectArgs.of(locked).orElseThrow();
            if (then && !args.then()) {
                ServiceConnectArgs next = args.withThen();
                bodies.sealArgs(locked, next.json());
                actions.saveAndFlush(locked);
                actions.replaceArgsHash(locked.id(), Sha256.hex(next.json()));
            }
            actions.touchHandoff(locked.id(), clock.instant());
            signals.publishAfterCommit(List.of(locked));
            return locked;
        });
        if (action == null) {
            return Optional.empty();
        }
        Map<String, Object> body = status(resultStatus);
        body.put("handoff_id", action.publicId().toString());
        body.put("reused", true);
        return Optional.of(body);
    }


    private Map<String, Object> open(CurrentUser user, AgentExecution origin, String url, String site, boolean then, boolean start,
        BiFunction<String, String, Optional<String>> shownCode) {
        var opened = tabs.navigate(BrowserTurnKeys.browser(origin), url, start);
        if (opened.isEmpty()) {
            return status(BROWSER_STOPPED);
        }
        String tab = opened.get().id();
        Optional<LoginPage> page = pages.settle(BrowserTurnKeys.browser(origin), tab);
        if (page.isPresent()) {
            Optional<Map<String, Object>> moved = moved(user, origin, tab, page.get().url(), then);
            if (moved.isPresent()) {
                return moved.get();
            }
        }
        final Map<String, Object> body;
        // 로그인 화면인지는 모델의 첫 판단이 정한다. 판단이 실패하면 짐작해 카드를 띄우지 않고, 비서가 그 탭을 읽고 로그인 화면이면 알림 도구를 부르게 한다(in-chat-login 설계
        // 「PR9 비서의 로그인 알림」)
        var check = page.isEmpty() ? null : pages.screen(BrowserTurnKeys.browser(origin), origin.id(), origin.treeRootId(), tab, false);
        if (check == null || UNJUDGED.contains(check.verdict())) {
            connectTabs.remember(user.id(), origin.id(), tab, site, then);
            body = status(SCREEN_UNJUDGED);
            shownCode.apply(tab, site).ifPresent(shown -> body.put("code", shown));
            log.info("service connect screen unjudged executionId={} verdict={}", origin.id(), check == null ? null : check.verdict());
        } else if (check.verdict() != ScreenVerdict.LOGIN) {
            connectTabs.remember(user.id(), origin.id(), tab, site, then);
            body = status(NOT_LOGIN_PAGE);
        } else if (!check.https()) {
            body = status(INVALID_URL);
        } else {
            // 카드를 띄우면 그 탭을 지켜 더 읽지 못하므로 먼저 읽는다
            Optional<String> code = shownCode.apply(tab, site);
            LoginCardResult requested = requester.requestConnect(user, origin, tab, site, then, check.siteBlocked());
            body = status(requested.status());
            if (requested.cardId() != null) {
                body.put(requested.is(BrowserLoginRequests.SITE_CHANGE_PENDING) ? "cardId" : "handoff_id", requested.cardId().toString());
            }
            if (requested.is(LOGIN_REQUESTED)) {
                code.ifPresent(shown -> body.put("code", shown));
            }
            body.put("then", then);
        }
        body.put("tab_id", tab);
        body.put("site", site);
        return body;
    }


    /** 옮겨 간 주소가 공개 웹이 아니거나 플러그인이 맡으면 그 탭을 닫고 까닭이다. 맡는지 알 수 없으면 닫고 판정하지 못했다고 한다. */
    private Optional<Map<String, Object>> moved(CurrentUser user, AgentExecution origin, String tab, String now, boolean then) {
        Map<String, Object> body;
        try {
            BrowserTabControl.requireWebAddress(now);
            Optional<SiteOwner> owner = owners.owner(user, now);
            if (owner.isEmpty()) {
                return Optional.empty();
            }
            body = owner.get().isOwnService() ? status(OWN_SERVICE) : connectPlugin(user, origin.id(), owner.get().connectorId(), then);
        } catch (IllegalArgumentException ex) {
            body = status(INVALID_URL);
        } catch (RuntimeException ex) {
            log.warn("service connect moved check failed kind={}", ex.getClass().getSimpleName());
            body = status(UNAVAILABLE);
        }
        close(origin, tab);
        return Optional.of(body);
    }


    /** 이 연결 요청이 연 탭을 닫는다. 공개 웹이 아닌 주소로 옮겨 간 탭도 닫아야 하므로 일반 닫기(그런 탭을 건너뜀)가 아니라 연 쪽이 회수하는 길을 쓴다. */
    private void close(AgentExecution origin, String tab) {
        leftTabs.close(BrowserTurnKeys.browser(origin), tab, clock.instant());
    }


    private static Map<String, Object> status(String status) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        return body;
    }
}
