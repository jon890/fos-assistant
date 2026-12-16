package com.bifos.assistant.agent;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentDefaultToolsets;
import com.bifos.assistant.agent.application.AgentPendingToolsets;
import com.bifos.assistant.agent.application.dto.PendingToolsetOutcome;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** 비밀값 요청 스킬이 있는 에이전트의 기다리는 셸 계열을 알리지 않고 비우는지 본다(스펙 open-agent-tools REQ8). */
class AgentPendingSkipShellTest {

    private final AgentRepository agents = mock(AgentRepository.class);
    private final AgentDefaultToolsets defaults = mock(AgentDefaultToolsets.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final AgentPendingToolsets pending = new AgentPendingToolsets(
        agents, defaults, users, mock(SignInRevocation.class), notifications, transactions, true);
    private final Agent agent = mock(Agent.class);


    @BeforeEach
    void setUp() {
        doAnswer(call -> {
            call.<Consumer<TransactionStatus>>getArgument(0).accept(null);
            return null;
        }).when(transactions).executeWithoutResult(any());
        when(agent.id()).thenReturn(7L);
        when(agent.code()).thenReturn("a7");
        when(agents.findByIdForUpdate(7L)).thenReturn(Optional.of(agent));
    }


    @Test
    @DisplayName("셸 계열만 비우고 남은 그림과 동영상 만들기는 다음 차례에 켜도록 둔다. 관리자에게 알리지 않는다")
    void dropsOnlyShellNamesWithoutNotice() {
        List<String> names = List.of("terminal", "file", "code_execution", "image_gen", "video_gen");
        when(agent.pendingToolsets()).thenReturn(names);
        when(defaults.enablePending(agent, names)).thenReturn(PendingToolsetOutcome.SKILL_REQUESTS_SECRETS);

        pending.attempt(7L);

        verify(agents).writePendingDefaultToolsets(7L, "image_gen,video_gen");
        verifyNoInteractions(notifications);
    }


    @Test
    @DisplayName("셸 계열만 기다리고 있었으면 칸을 비운다")
    void clearsWhenOnlyShellNamesWereWaiting() {
        List<String> names = List.of("terminal", "file");
        when(agent.pendingToolsets()).thenReturn(names);
        when(agent.ownerUserId()).thenReturn(null);
        when(defaults.enablePending(agent, names)).thenReturn(PendingToolsetOutcome.SKILL_REQUESTS_SECRETS);

        pending.attempt(7L);

        verify(agents).writePendingDefaultToolsets(7L, null);
        verifyNoInteractions(notifications);
    }


    @Test
    @DisplayName("실행 공간을 두지 않는 스택은 기존 대기 목록에서 웹 검색만 켜고 실행 공간 도구를 계속 기다리지 않는다")
    void enablesSafePendingToolsWithoutWaitingForSandbox() {
        AgentPendingToolsets localPending = new AgentPendingToolsets(
            agents, defaults, users, mock(SignInRevocation.class), notifications, transactions, false);
        when(agent.pendingToolsets()).thenReturn(List.of("web", "image_gen", "terminal"));
        when(defaults.enablePending(agent, List.of("web"))).thenReturn(PendingToolsetOutcome.ENABLED);

        localPending.attempt(7L);

        verify(defaults).enablePending(agent, List.of("web"));
        verify(agents).writePendingDefaultToolsets(7L, null);
        verifyNoInteractions(notifications);
    }


    @Test
    @DisplayName("실행 공간을 두지 않는 스택에서 첫 비서가 그림 만들기만 기다리면 Hermes 호출과 실패 알림 없이 대기를 끝낸다")
    void settlesSandboxOnlyDefaultsWithoutSendingARequest() {
        AgentPendingToolsets localPending = new AgentPendingToolsets(
            agents, defaults, users, mock(SignInRevocation.class), notifications, transactions, false);
        when(agent.pendingToolsets()).thenReturn(List.of("image_gen", "video_gen"));

        localPending.attempt(7L);

        verify(agents).writePendingDefaultToolsets(7L, null);
        verifyNoInteractions(defaults, notifications);
    }
}
