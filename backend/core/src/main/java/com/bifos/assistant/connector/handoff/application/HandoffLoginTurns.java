package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.handoff.application.port.ContinuedRoots;
import com.bifos.assistant.connector.handoff.config.WorkLoopSettings;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.plan.application.WorkPlanStarts;
import com.bifos.assistant.orchestration.plan.application.dto.LoginStart;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 로그인 카드와 브라우저 차례 줄을 연결한다. 사람이 로그인 카드에서 요청을 보내면 주인을 다시 읽게 하고, 카드를 닫고 이어 가는 turn 이 카드를 띄운 일의
 * 자리를 물려받게 한다(docs/features/browser/browser-lock/design.md 의 「차례 줄의 바뀜」). 카드가 되풀이해 부르는 상태 읽기는 사람이 손댄 것이
 * 아니라 알리지 않는다.
 *
 * <p>대화가 넘어간 로그인 카드도 닫는다(같은 설계의 「대화가 넘어간 로그인 카드」). 비서 turn 이 로그인 카드를 띄운 뒤 사람이 대화로 넘어가 뒤 turn 이 같은
 * 사이트를 쓰기 시작하면, 앞 카드는 이어 가지 않고 {@link HandoffOutcome#MOVED_ON} 으로 닫고 그 카드가 쥔 브라우저 차례와 로그인 탭, 로그인 잠금을 그 자리에서
 * 놓는다. 같은 사이트인지는 카드의 사이트 키(로그인 화면의 등록 도메인)로만 정한다. 하위 작업이 띄운 카드와 카드를 띄운 turn 트리가 아직 돌 때는 닫지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HandoffLoginTurns implements EarlierLoginCards {

    private static final Duration LOGIN_CARD_LIFETIME = Duration.ofMinutes(10);

    private final AgentExecutionRepository executions;
    private final BrowserTurns turns;
    private final ConnectorHandoffRepository handoffs;
    private final ConnectorHandoffs closer;
    private final CardLoginFinish loginFinish;
    private final BrowserLogins logins;
    private final BrowserLeftTabs tabs;
    private final ConnectorCatalogCache catalog;
    private final AgentRepository agents;
    private final ConnectorBindingRepository bindings;
    private final WorkPlanStarts plans;
    private final ApplicationEventPublisher events;
    private final ContinuedRoots continuedRoots;
    private final Clock clock;
    private final LiveProperties<WorkLoopSettings> settings;
    private final BrowserHumanCharge humanCharge;
    private final BrowserLoginHold loginHold;
    private final CardBrowserKeys keys;


    /** 제출 성공을 확인하면 화면이 닫히거나 서버가 재시작돼도 만료보다 먼저 처리한다. */
    @Transactional
    public void confirmed(UUID card, Long userId) {
        if (settings.current().enabled()) {
            handoffs.confirmLogin(card, userId);
        }
    }


    @Transactional
    public boolean claimConfirmed(UUID card, Long userId) {
        return handoffs.changeLoginDispatch(card, userId, "CONFIRMED", "CLOSING") == 1;
    }


    /** 기존 이어 가기가 카드를 열어 뒀으면 다음 점검에서 다시 본다. 이미 닫혔으면 변경하지 않는다. */
    @Transactional
    public void releaseConfirmed(UUID card, Long userId) {
        handoffs.changeLoginDispatch(card, userId, "CLOSING", "CONFIRMED");
    }


    /** 넘기기 뒤 다른 일이 화면을 썼으면 이어 갈 때 필요한 안내를 낸다. */
    Optional<String> resumeNote(ConnectorAction card) {
        return turns.resumeNote(card.userId(), card.handoff().at());
    }


    /** 넘기기가 자식 실행에서 나왔어도 카드를 띄운 루트 turn 으로 계획을 찾는다. */
    Optional<LoginStart> planForCard(Long userId, Long conversationId, Long originExecutionId) {
        if (originExecutionId == null) {
            return Optional.empty();
        }
        return executions.findById(originExecutionId)
            .filter(origin -> userId.equals(origin.userId()) && conversationId.equals(origin.conversationId()))
            .map(AgentExecution::treeRootId)
            .flatMap(rootId -> plans.forLoginCard(userId, conversationId, rootId));
    }


    public void finishPlan(Long userId, LoginStart start, Long executionId) {
        if (start != null && (executionId == null || !handoffs.existsOpenInTree(executionId, HandoffNeed.LOGIN)
            && !handoffs.existsOpenInTree(executionId, HandoffNeed.CONNECTION))) {
            plans.reset(userId, start);
        }
    }


    private boolean touchCurrent(ConnectorAction card, Instant now) {
        Instant cutoff = now.minus(LOGIN_CARD_LIFETIME);
        if (!card.loginActivityAt().isAfter(cutoff)) {
            // 카드 요청 없이 원격 화면에서 로그인하고 있을 때도 같은 브라우저 회차의 마지막 입력부터 센다.
            var charge = humanCharge.read(card.userId());
            if (!charge.human() || charge.activeAt() == null || !charge.activeAt().isAfter(cutoff)
                || charge.startedAt() == null || card.handoff().at().isBefore(charge.startedAt())) {
                return false;
            }
        }
        return handoffs.touchLogin(card.id(), card.userId(), card.loginActivityAt(), now) == 1;
    }


    /**
     * 사람이 그 로그인 카드에서 요청을 보냈다. 로그인 카드의 사람 차지(마지막 요청부터 10분)가 이어지거나 다시 시작될 수 있어 주인을 다시 읽게 한다
     * (docs/features/browser/browser-lock/design.md 의 「주인 판정」). 수명 정리나 동시 닫힘으로 갱신하지 못하면 원격 입력을 시작하지 않는다.
     */
    @Transactional
    public boolean touched(ConnectorAction handoff) {
        if (handoff.handoff() == null || handoff.handoff().need() != HandoffNeed.LOGIN) {
            return false;
        }
        try {
            Instant now = clock.instant();
            // 준비 스위치가 꺼진 동안에는 기존 카드 동작을 유지한다. 켜진 뒤에도 기한을 넘긴 카드를 조작으로 되살리지는 않는다.
            if (settings.current().enabled() && !touchCurrent(handoff, now)) {
                var latest = handoffs.findByPublicId(handoff.publicId())
                    .filter(card -> handoff.userId().equals(card.userId()) && card.handoff() != null
                        && card.handoff().need() == HandoffNeed.LOGIN && card.handoff().closedAt() == null);
                if (latest.isEmpty() || !touchCurrent(latest.get(), clock.instant())) {
                    return false;
                }
            }
            events.publishEvent(new BrowserOwnerChanged(handoff.userId()));
            return true;
        } catch (RuntimeException ex) {
            log.warn("로그인 카드 요청 뒤 브라우저 주인을 다시 읽게 하지 못했다 kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /**
     * 로그인을 마치고 이어 가는 turn 이 그 카드를 띄운 실행의 차례 자리를 물려받게 한다(multi-task-card 설계 「비서의 먼저 로그인(PR4)」). 이어 가는 turn 은 루트
     * 실행이 새로 생겨 열쇠가 다르다. 물려받지 않으면 카드를 띄운 turn 의 열쇠가 쓰지 않는 것으로 풀리고, 이어 가는 turn 은 그사이 줄에 선 일의 뒤에 선다.
     * 실패해도 이어 가기는 그대로 한다.
     */
    public void continued(Long userId, Long originExecutionId, Long executionId) {
        boolean judged = false;
        try {
            if (originExecutionId == null || executionId == null) {
                return;
            }
            var origin = executions.findById(originExecutionId).filter(execution -> userId.equals(execution.userId()));
            var next = executions.findById(executionId).filter(execution -> userId.equals(execution.userId()));
            if (origin.isPresent() && next.isPresent()) {
                // 브리핑 웹 서비스의 읽기 turn 이 띄운 카드면 이어 가는 turn 도 같은 브라우저 범위다
                continuedRoots.continued(userId, origin.get().treeRootId(), next.get().treeRootId());
                judged = true;
                turns.handOver(userId, BrowserTurnKeys.of(origin.get()), BrowserTurnKeys.of(next.get()));
            } else {
                // 앞 실행이 읽기 turn 이었는지 알 수 없다. 범위 없이 돌지 않게 새 루트를 막는다
                continuedRoots.unknown(next.map(AgentExecution::treeRootId).orElse(executionId));
                judged = true;
            }
        } catch (RuntimeException ex) {
            log.warn("이어 가는 turn 에 브라우저 차례 자리를 넘기지 못했다 kind={}", ex.getClass().getSimpleName());
            if (!judged) {
                continuedRoots.unknown(executionId);
            }
        }
    }


    /**
     * 그 사용자의 로그인 잠금이 풀리기를 상한까지 기다린다. 로그인 카드가 끝난 뒤의 이어 가기가 잠금이 풀리기 전에 비서를 깨워 화면 도구가 "로그인 진행 중" 으로
     * 거절되던 것을 막는다(2026-12-16 실측). 상한이 지나도 이어 간다. 그때 도구는 다시 기다린다.
     */
    void awaitLoginSettled(Long userId) {
        if (loginHold.held(userId) && !loginHold.awaitReleased(userId, BrowserLoginHold.SETTLE)) {
            log.info("로그인 잠금이 풀리기 전에 이어 간다 userId={}", userId);
        }
    }


    /**
     * 카드를 닫기 전에 그 카드를 띄운 실행의 차례 자리를 붙잡는다. 닫은 뒤 이어 가는 turn 의 루트 실행이 생기기 전에 줄을 다시 보면 카드도 실행도 없어 자리를 잃는다.
     * {@link #continued} 가 넘기면 풀리고, 이어 가기가 넘기기 전에 끝나면 {@link #release} 로 놓는다.
     *
     * @return 붙잡은 열쇠. 붙잡지 않았으면 비었다
     */
    public Optional<String> hold(Long userId, Long originExecutionId) {
        try {
            if (originExecutionId == null) {
                return Optional.empty();
            }
            Optional<String> key = executions.findById(originExecutionId)
                .filter(execution -> userId.equals(execution.userId()))
                .map(BrowserTurnKeys::of);
            key.ifPresent(held -> turns.holdForHandOver(userId, held, true));
            return key;
        } catch (RuntimeException ex) {
            log.warn("이어 가기 전에 브라우저 차례 자리를 붙잡지 못했다 kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** {@link #hold} 로 붙잡은 자리를 놓고 줄을 다시 본다. 이미 넘긴 열쇠면 놓을 것이 없다. */
    public void release(Long userId, String key) {
        try {
            turns.holdForHandOver(userId, key, false);
            turns.refresh(userId);
        } catch (RuntimeException ex) {
            log.warn("붙잡은 브라우저 차례 자리를 놓지 못했다 kind={}", ex.getClass().getSimpleName());
        }
    }


    @Override
    public void siteUsed(AgentExecution caller, String address) {
        try {
            close(caller, siteOf(address).stream().collect(Collectors.toSet()));
        } catch (RuntimeException ex) {
            log.warn("대화가 넘어간 로그인 카드를 닫지 못했다 kind={}", ex.getClass().getSimpleName());
        }
    }


    @Override
    public void tabUsed(AgentExecution caller, String tabId) {
        try {
            if (tabId == null || tabId.isBlank()) {
                return;
            }
            close(caller, action -> tabId.equals(action.handoff().tab()));
        } catch (RuntimeException ex) {
            log.warn("남긴 탭을 다시 쓰기 전에 대화가 넘어간 로그인 카드를 닫지 못했다 kind={}", ex.getClass().getSimpleName());
        }
    }


    @Override
    public void delegating(AgentExecution caller, Collection<String> agentCodes) {
        try {
            if (caller == null || caller.conversationId() == null || agentCodes.isEmpty()) {
                return;
            }
            Set<String> sites = agentCodes.stream()
                .filter(Objects::nonNull)
                .distinct()
                .map(agents::findByCode)
                .flatMap(Optional::stream)
                .flatMap(agent -> bindings.findByAgentId(agent.id()).stream())
                .map(binding -> binding.connection().connectorId())
                .distinct()
                .map(this::pluginSite)
                .flatMap(Optional::stream)
                .collect(Collectors.toSet());
            close(caller, sites);
        } catch (RuntimeException ex) {
            log.warn("맡기기 전에 대화가 넘어간 로그인 카드를 닫지 못했다 kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 그 사이트들 가운데 하나인 앞 turn 의 열린 로그인 카드를 닫는다. */
    private void close(AgentExecution caller, Set<String> sites) {
        if (!sites.isEmpty()) {
            close(caller, action -> siteOf(action).filter(sites::contains).isPresent());
        }
    }


    /**
     * 앞 turn 의 열린 로그인 카드 가운데 {@code same} 인 것을 닫고, 닫았으면 로그인 기록과 브라우저 차례를 바로 놓는다. 승인한 주문서 채우기가 로그인에서 멈춘 줄
     * ({@code WAITING})은 닫으면 그 승인이 「다 했어요」 없이 이어 가므로 닫지 않는다. 남긴 탭은 뒤 turn 이 읽고 있을 수 있어 닫지 않는다. 로그인 탭과 잠금은
     * 로그인 기록을 끝내며 놓는다.
     */
    private void close(AgentExecution caller, Predicate<ConnectorAction> same) {
        if (settings.current().enabled() || caller == null || caller.conversationId() == null) {
            return;
        }
        List<ConnectorAction> closed = handoffs.findOpen(caller.conversationId(), caller.userId()).stream()
            .filter(action -> action.handoff().need() == HandoffNeed.LOGIN && action.status() != ActionStatus.WAITING)
            .filter(action -> earlierTurn(caller, action))
            .filter(same)
            .filter(action -> closer.close(action, false, HandoffOutcome.MOVED_ON))
            .toList();
        if (closed.isEmpty()) {
            return;
        }
        // 닫기가 커밋 뒤에 예약한 끝내기를 기다리지 않고 지금 로그인 탭과 잠금을 놓는다. 예약된 끝내기는 기록이 없어 아무것도 하지 않는다
        closed.forEach(action -> loginFinish.release(action.publicId(), false));
        // 카드를 띄운 turn 열쇠가 로그인을 기다리지 않게 됐다. 다음 훑기를 기다리지 않고 차례를 넘긴다
        turns.refresh(caller.userId());
        log.info("대화가 넘어간 로그인 카드를 닫았다 executionId={} count={}", caller.id(), closed.size());
    }


    /** 그 카드가 다른 turn 트리의 비서 실행이 띄운 것이고 그 트리가 이제 돌지 않는가. */
    private boolean earlierTurn(AgentExecution caller, ConnectorAction action) {
        if (action.originExecutionId() == null) {
            return false;
        }
        AgentExecution origin = executions.findById(action.originExecutionId()).orElse(null);
        return origin != null && origin.subtaskId() == null && !Objects.equals(origin.treeRootId(), caller.treeRootId())
            && !executions.existsRunningInTree(origin.userId(), origin.treeRootId());
    }


    /** 카드의 사이트 키다. 탭 주소는 CDP 를 부르므로 다른 길로 알 수 없을 때만 읽는다. */
    private Optional<String> siteOf(ConnectorAction action) {
        if (!ControlPlaneActions.CONNECTOR_ID.equals(action.connectorId())) {
            return pluginSite(action.connectorId());
        }
        Optional<ServiceConnectArgs> args = ServiceConnectArgs.of(action);
        if (args.filter(ServiceConnectArgs::forPlugin).isPresent()) {
            return pluginSite(args.get().connector());
        }
        return args.map(ServiceConnectArgs::site).flatMap(HandoffLoginTurns::siteOf)
            .or(() -> logins.site(keys.of(action), action.publicId()).flatMap(HandoffLoginTurns::siteOf))
            .or(() -> tabSite(action, action.handoff().tab()));
    }


    private Optional<String> tabSite(ConnectorAction action, String tab) {
        if (tab == null) {
            return Optional.empty();
        }
        return tabs.url(keys.of(action), tab, action.handoff().at()).flatMap(HandoffLoginTurns::siteOf);
    }


    /**
     * 방금 뜬 플러그인의 로그인 카드에 사이트를 적는다. 뒤에 같은 사이트가 막혔는지 알아야 만료된 카드를 다시 열 수 있다. 플러그인이 선언한 로그인 주소를 먼저
     * 보고, 없으면 넘긴 탭의 지금 주소를 읽는다. 탭 주소는 CDP 로 읽으므로 트랜잭션 밖에서 부른다. 적지 못해도 카드는 그대로 뜬다.
     *
     * @param tab 넘긴 탭. 없으면 null
     */
    public void noteSite(ConnectorAction card, String tab) {
        try {
            if (ServiceConnectArgs.loginSiteOf(card).isPresent()) {
                return;
            }
            pluginSite(ServiceConnectArgs.connectorOf(card)).or(() -> tabSite(card, tab)).ifPresent(site -> closer.noteLoginSite(card, site));
        } catch (RuntimeException ex) {
            log.warn("로그인 카드의 사이트를 적지 못했다 handoffId={} kind={}", card.publicId(), ex.getClass().getSimpleName());
        }
    }


    /** 플러그인이 선언한 로그인 주소의 사이트다. 선언하지 않았으면 비어 있다. */
    private Optional<String> pluginSite(String connectorId) {
        return catalog.find(connectorId).map(ConnectorManifest::ownerBrowserLoginUrl).flatMap(HandoffLoginTurns::siteOf);
    }


    /** 주소나 호스트의 사이트 키(등록 도메인)다. */
    static Optional<String> siteOf(String address) {
        if (address == null || address.isBlank()) {
            return Optional.empty();
        }
        String host = address.contains("://") ? WebHosts.host(address) : address.strip();
        return LoginSites.site(host);
    }
}
