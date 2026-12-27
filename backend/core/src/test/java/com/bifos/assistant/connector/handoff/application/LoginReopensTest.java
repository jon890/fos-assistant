package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.dto.LoginReopen;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 뒤에 뜬 같은 사이트의 막힌 카드를 앞 카드에 물려주는 규칙이다. DB 에서 읽는 길은 WorkTaskCardsTest 가 본다. */
@DisplayName("뒤에 막힌 카드가 있는 로그인 카드")
class LoginReopensTest {

    private static final Long OWNER = 7L;
    private static final Instant BLOCKED_AT = Instant.parse("2026-12-24T00:00:00Z");

    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final SavedLogins saved = mock(SavedLogins.class);
    private final SubtaskExecutionRepository executions = mock(SubtaskExecutionRepository.class);
    private final LoginReopens reopens = new LoginReopens(handoffs, mock(DelegatedSubtaskRepository.class), executions, saved);


    private static ConnectorAction card(Long id, String site) {
        ConnectorAction card = mock(ConnectorAction.class);
        when(card.id()).thenReturn(id);
        when(card.userId()).thenReturn(OWNER);
        when(card.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(card.toolName()).thenReturn(ControlPlaneActions.BROWSER_LOGIN);
        when(card.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_LOGIN));
        when(card.argsJson()).thenReturn(new ServiceConnectArgs(site, true).json());
        when(card.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "T", BLOCKED_AT));
        return card;
    }


    @Test
    @DisplayName("카드 없이 저장한 로그인으로 그 사이트에 로그인했으면 앞 카드에 막힘을 물려주지 않는다")
    void savedLoginAfterBlockLiftsIt() {
        ConnectorAction older = card(1L, "example.org");
        ConnectorAction blocked = card(2L, "example.org");
        when(handoffs.findBlockedLoginsAfter(OWNER, 1L)).thenReturn(List.of(blocked));
        assertThat(reopens.siteBlocked(older)).isTrue();

        when(saved.usedSince(OWNER, "example.org", BLOCKED_AT)).thenReturn(true);
        assertThat(reopens.siteBlocked(older)).isFalse();
    }


    @Test
    @DisplayName("다른 사이트의 막힘은 물려주지 않고, 막힌 카드가 없으면 성공 기록을 읽지 않는다")
    void otherSiteDoesNotBlock() {
        ConnectorAction older = card(1L, "example.org");
        assertThat(reopens.siteBlocked(older)).isFalse();
        verify(handoffs, never()).findConfirmedLoginsSince(anyLong(), any());
        verify(saved, never()).usedSince(anyLong(), anyString(), any());

        ConnectorAction elsewhere = card(2L, "example.net");
        when(handoffs.findBlockedLoginsAfter(OWNER, 1L)).thenReturn(List.of(elsewhere));
        assertThat(reopens.siteBlocked(older)).isFalse();
    }


    @Test
    @DisplayName("한 서비스가 쓰는 다른 도메인의 카드가 막혀도 앞 카드에 막힘을 물려주고, 어느 도메인으로 로그인을 확인해도 막힘이 풀린다")
    void serviceDomainsShareBlock() {
        ConnectorAction older = card(1L, "wanted.co.kr");
        ConnectorAction blocked = card(2L, "wanted.jobs");
        when(handoffs.findBlockedLoginsAfter(OWNER, 1L)).thenReturn(List.of(blocked));
        assertThat(reopens.siteBlocked(older)).isTrue();

        ConnectorAction confirmed = card(3L, "wanted.co.kr");
        when(handoffs.findConfirmedLoginsSince(OWNER, BLOCKED_AT)).thenReturn(List.of(confirmed));
        assertThat(reopens.siteBlocked(older)).isFalse();

        when(handoffs.findConfirmedLoginsSince(OWNER, BLOCKED_AT)).thenReturn(List.of());
        when(saved.usedSince(OWNER, "wanted.co.kr", BLOCKED_AT)).thenReturn(true);
        assertThat(reopens.siteBlocked(older)).isFalse();
    }


    private static ConnectorAction connectCard(ServiceConnectArgs args) {
        ConnectorAction card = card(1L, "");
        when(card.toolName()).thenReturn(ControlPlaneActions.SERVICE_CONNECT);
        when(card.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT));
        when(card.argsJson()).thenReturn(args.json());
        return card;
    }


    @Test
    @DisplayName("연결 카드를 다시 열면 같은 플러그인이나 사이트와 같은 then 으로 연결 도구를 다시 부르게 하고, 로그인 카드에는 지금 글을 준다")
    void connectCardConnectsAgain() {
        assertThat(LoginReopens.instruction(connectCard(ServiceConnectArgs.plugin("sample-shopping", false)), false))
            .contains("service_connect 를 connector_id=sample-shopping, then=false").doesNotContain("이 일의 계정 화면 주소");
        assertThat(LoginReopens.instruction(connectCard(new ServiceConnectArgs("example.org", true)), false))
            .contains("url=example.org 의 로그인 주소, then=true");
        assertThat(LoginReopens.instruction(connectCard(new ServiceConnectArgs("example.org", false)), true)).as("함께 기다리던 줄은 일을 이어 간다").contains("then=true");
        assertThat(LoginReopens.instruction(card(2L, "example.org"), false)).isEqualTo(LoginReopens.INSTRUCTION);
    }


    @Test
    @DisplayName("연결한 뒤 할 일이 있거나 함께 기다리던 줄이면 연결한 뒤 멈춘 일을 이어서 하라고 하고, 연결만 부탁한 카드에는 그 말이 없다")
    void connectCardContinuesWork() {
        ServiceConnectArgs only = new ServiceConnectArgs("example.org", false);
        assertThat(LoginReopens.instruction(connectCard(new ServiceConnectArgs("example.org", true)), false)).contains("연결한 뒤 멈춘 일을 이어서 한다");
        assertThat(LoginReopens.instruction(connectCard(only), true)).contains("연결한 뒤 멈춘 일을 이어서 한다");
        assertThat(LoginReopens.instruction(connectCard(only), false)).doesNotContain("멈춘 일을 이어서");
    }


    @Test
    @DisplayName("봉인한 인자를 풀지 못해 연결할 대상을 모르면 빈 대상 대신 로그인 카드의 글을 준다")
    void unknownConnectTargetFallsBack() {
        assertThat(LoginReopens.instruction(connectCard(new ServiceConnectArgs("", true)), false)).isEqualTo(LoginReopens.INSTRUCTION);
    }


    /** 플러그인이나 구매 준비가 낸 카드다. 사이트가 인자에 없고 줄의 칸에만 있다. */
    private static ConnectorAction plugin(ConnectorAction card, String site) {
        when(card.connectorId()).thenReturn("sample-shopping");
        when(card.toolName()).thenReturn("prepare_checkout");
        when(card.hermesTool()).thenReturn("mcp_sample_prepare_checkout");
        when(card.argsJson()).thenReturn("{}");
        when(card.loginSite()).thenReturn(site);
        return card;
    }


    @Test
    @DisplayName("플러그인이 낸 뒤 카드가 막히면 같은 사이트의 앞 카드도 막히고, 플러그인이 낸 앞 카드도 뒤 카드의 막힘을 물려받는다")
    void pluginCardSharesBlock() {
        ConnectorAction assistant = card(1L, "example.org");
        ConnectorAction plugin = plugin(card(2L, ""), "example.org");
        when(handoffs.findBlockedLoginsAfter(OWNER, 1L)).thenReturn(List.of(plugin));
        assertThat(reopens.siteBlocked(assistant)).isTrue();

        ConnectorAction newer = card(3L, "example.org");
        when(handoffs.findBlockedLoginsAfter(OWNER, 2L)).thenReturn(List.of(newer));
        assertThat(reopens.siteBlocked(plugin)).isTrue();
    }


    @Test
    @DisplayName("플러그인이 낸 카드도 사이트가 적혀 있으면 시간이 지나 닫힌 뒤 다시 열 수 있다")
    void pluginCardWithSiteIsReopenable() {
        ConnectorAction plugin = plugin(expired(1L, ""), "example.org");
        when(executions.findSubtaskId(any())).thenReturn(null);
        when(handoffs.findReopenable(any())).thenReturn(Set.of(1L));

        assertThat(reopens.of(plugin)).isEqualTo(LoginReopen.AVAILABLE);
        assertThat(reopens.of(List.of(plugin))).containsOnly(Map.entry(1L, LoginReopen.AVAILABLE));
    }


    @Test
    @DisplayName("사이트가 적히지 않은 카드는 시간이 지나 닫혀도 다시 열기를 내지 않는다")
    void unknownSiteIsNotReopenable() {
        ConnectorAction known = expired(1L, "example.org");
        ConnectorAction unknown = expired(2L, "");
        when(executions.findSubtaskId(any())).thenReturn(null);
        when(handoffs.findReopenable(any())).thenAnswer(call -> Set.copyOf(call.<Collection<Long>>getArgument(0)));

        assertThat(reopens.of(known)).isEqualTo(LoginReopen.AVAILABLE);
        assertThat(reopens.of(unknown)).isNull();
        assertThat(reopens.of(List.of(known, unknown))).containsOnly(Map.entry(1L, LoginReopen.AVAILABLE));
    }


    private static ConnectorAction expired(Long id, String site) {
        ConnectorAction card = card(id, site);
        card.handoff().close(BLOCKED_AT.plusSeconds(600), HandoffOutcome.LOGIN_EXPIRED);
        when(card.loginDispatch()).thenReturn("REOPENABLE");
        return card;
    }
}
