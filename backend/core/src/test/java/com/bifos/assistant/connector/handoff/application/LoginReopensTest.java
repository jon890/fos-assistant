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
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Instant;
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
    @DisplayName("사이트가 적히지 않은 카드는 시간이 지나 닫혀도 다시 열기를 내지 않는다")
    void unknownSiteIsNotReopenable() {
        ConnectorAction known = expired(1L, "example.org");
        ConnectorAction unknown = expired(2L, "");
        when(executions.findSubtaskId(any())).thenReturn(null);
        when(handoffs.findReopenable(any())).thenReturn(Set.of(1L, 2L));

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
