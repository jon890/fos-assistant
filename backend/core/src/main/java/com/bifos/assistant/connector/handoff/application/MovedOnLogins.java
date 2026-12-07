package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.application.BrowserTurns;
import com.bifos.assistant.browser.domain.BlockedSites;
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
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 대화가 넘어간 로그인 카드를 닫는다(docs/features/agent/multi-task-card/design.md 의 「대화가 넘어간 로그인 카드」). 비서 turn 이 띄운 로그인 카드를 두고 사람이
 * 대화로 넘어가 뒤 turn 이 같은 사이트를 쓰기 시작하면, 앞 카드는 이어 가지 않고 {@link HandoffOutcome#MOVED_ON} 으로 닫는다. 그 카드가 쥔 브라우저 차례와
 * 로그인 탭, 로그인 잠금을 그 자리에서 놓아 뒤 turn 과 그 turn 이 맡긴 하위 작업이 5분에서 10분을 기다리지 않게 한다.
 *
 * <p>같은 사이트인지는 카드의 사이트 키(로그인 화면의 등록 도메인)로만 정한다. 사이트 연결 카드는 인자의 사이트, 에이전트 브라우저 도구의 카드는 카드 로그인 기록의
 * 사이트나 남긴 탭의 지금 주소, 플러그인 카드는 그 플러그인이 선언한 로그인 주소에서 읽는다. 사이트 이름이나 목록으로 나누지 않는다.
 *
 * <p>하위 작업이 띄운 카드는 닫지 않는다. 그 하위 작업이 로그인을 기다리며 멈춰 있고 같은 줄 안에서 이어 간다. 카드를 띄운 turn 트리가 아직 돌면 닫지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MovedOnLogins implements EarlierLoginCards {

    private final ConnectorHandoffRepository handoffs;
    private final AgentExecutionRepository executions;
    private final ConnectorHandoffs closer;
    private final CardLoginFinish loginFinish;
    private final BrowserLogins logins;
    private final BrowserLeftTabs tabs;
    private final ConnectorCatalogCache catalog;
    private final BrowserTurns turns;
    private final AgentRepository agents;
    private final ConnectorBindingRepository bindings;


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
        if (caller == null || caller.conversationId() == null) {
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
        return args.map(ServiceConnectArgs::site).flatMap(MovedOnLogins::siteOf)
            .or(() -> logins.site(action.userId(), action.publicId()).flatMap(MovedOnLogins::siteOf))
            .or(() -> tabSite(action));
    }


    private Optional<String> tabSite(ConnectorAction action) {
        String tab = action.handoff().tab();
        if (tab == null) {
            return Optional.empty();
        }
        return tabs.url(action.userId(), tab, action.handoff().at()).flatMap(MovedOnLogins::siteOf);
    }


    /** 플러그인이 선언한 로그인 주소의 사이트다. 선언하지 않았으면 비어 있다. */
    private Optional<String> pluginSite(String connectorId) {
        return catalog.find(connectorId).map(ConnectorManifest::ownerBrowserLoginUrl).flatMap(MovedOnLogins::siteOf);
    }


    /** 주소나 호스트의 사이트 키(등록 도메인)다. */
    static Optional<String> siteOf(String address) {
        if (address == null || address.isBlank()) {
            return Optional.empty();
        }
        String host = address.contains("://") ? BlockedSites.host(address) : address.strip();
        return LoginSites.site(host);
    }
}
