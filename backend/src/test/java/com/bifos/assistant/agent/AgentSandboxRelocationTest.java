package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentDefaultToolsets;
import com.bifos.assistant.agent.application.AgentSandboxRelocation;
import com.bifos.assistant.agent.application.port.AgentRunningExecutions;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.hermes.application.port.HermesProfileRunGate;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 그룹 공개를 비공개로 되돌릴 때 끝나지 않은 실행이 주인 공간을 이어받지 않게 거절하는지 본다(스펙 open-agent-tools REQ4). */
class AgentSandboxRelocationTest {

    private static final List<String> WITH_TERMINAL = List.of("terminal", "fos-assistant");

    private final AgentDefaultToolsets defaultToolsets = mock(AgentDefaultToolsets.class);
    private final HermesProfileRunGate runGate = mock(HermesProfileRunGate.class);
    private final AgentRunningExecutions running = mock(AgentRunningExecutions.class);
    private final AgentSandboxRelocation relocation = new AgentSandboxRelocation(defaultToolsets, runGate, running);


    @BeforeEach
    void startTransactionSynchronization() {
        TransactionSynchronizationManager.initSynchronization();
    }


    @AfterEach
    void clearTransactionSynchronization() {
        TransactionSynchronizationManager.clearSynchronization();
    }


    @Test
    @DisplayName("에이전트 공간에서 주인 공간으로 옮길 때 끝나지 않은 실행이 있으면 Hermes 를 쓰지 않고 AGENT_BUSY 로 거절한다")
    void refusesLeavingAgentSpaceWhileRunning() {
        Agent agent = agent(AgentVisibility.PRIVATE);
        when(defaultToolsets.sandboxRewriteList(agent)).thenReturn(WITH_TERMINAL);
        when(running.anyRunning(42L, "relocate")).thenReturn(true);

        assertThatThrownBy(() -> relocation.rewriteSandboxForOwner(agent, "a42"))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_BUSY);

        verify(runGate, never()).close("relocate");
        verify(defaultToolsets, never()).writeSandbox(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("실행 공간 도구가 꺼져 있어도 에이전트 공간에서 나갈 때 끝나지 않은 실행이 있으면 거절한다")
    void refusesLeavingAgentSpaceWhileRunningEvenWithoutSandboxToolsets() {
        Agent agent = agent(AgentVisibility.PRIVATE);
        when(defaultToolsets.sandboxRewriteList(agent)).thenReturn(List.of());
        when(running.anyRunning(42L, "relocate")).thenReturn(true);

        assertThatThrownBy(() -> relocation.rewriteSandboxForOwner(agent, "a42"))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_BUSY);
    }


    @Test
    @DisplayName("끝나지 않은 실행이 없으면 주인 공간으로 다시 저장한다")
    void rewritesIntoOwnerSpaceWhenIdle() {
        Agent agent = agent(AgentVisibility.PRIVATE);
        when(defaultToolsets.sandboxRewriteList(agent)).thenReturn(WITH_TERMINAL);
        when(defaultToolsets.writeSandbox("relocate", WITH_TERMINAL, "u7")).thenReturn(true);

        relocation.rewriteSandboxForOwner(agent, "a42");

        verify(defaultToolsets).writeSandbox("relocate", WITH_TERMINAL, "u7");
    }


    @Test
    @DisplayName("주인 공간에서 에이전트 공간으로 옮길 때는 실행 중이어도 막지 않는다")
    void doesNotCheckRunsWhenEnteringAgentSpace() {
        Agent agent = agent(AgentVisibility.GROUP);
        when(defaultToolsets.sandboxRewriteList(agent)).thenReturn(WITH_TERMINAL);
        when(defaultToolsets.writeSandbox("relocate", WITH_TERMINAL, "a42")).thenReturn(true);
        when(running.anyRunning(42L, "relocate")).thenReturn(true);

        relocation.rewriteSandboxForOwner(agent, "u7");

        verify(defaultToolsets).writeSandbox("relocate", WITH_TERMINAL, "a42");
        assertThat(agent.sandboxOwner()).isEqualTo("a42");
    }


    @Test
    @DisplayName("이미 있는 profile 을 그룹 공개로 등록하면 키가 같아도 에이전트 전용 공간으로 다시 저장하고, 옮기지 못하면 거절한다")
    void rewritesRegisteredGroupAgentIntoAgentSpace() {
        Agent agent = agent(AgentVisibility.GROUP);
        when(defaultToolsets.sandboxRewriteList(agent)).thenReturn(WITH_TERMINAL);
        when(defaultToolsets.writeSandbox("relocate", WITH_TERMINAL, "a42")).thenReturn(true, false);

        relocation.rewriteSandbox(agent, "a42");

        verify(defaultToolsets).writeSandbox("relocate", WITH_TERMINAL, "a42");
        assertThatThrownBy(() -> relocation.rewriteSandbox(agent, "a42"))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_SANDBOX_UNAVAILABLE);
    }


    @Test
    @DisplayName("실행 공간 도구가 꺼진 profile 은 트랜잭션 밖에서도 아무것도 쓰지 않는다")
    void skipsWithoutSandboxToolsets() {
        TransactionSynchronizationManager.clearSynchronization();
        Agent agent = agent(AgentVisibility.GROUP);
        when(defaultToolsets.sandboxRewriteList(agent)).thenReturn(List.of());

        relocation.rewriteSandbox(agent, "a42");

        verify(defaultToolsets, never()).writeSandbox(anyString(), anyList(), anyString());
        TransactionSynchronizationManager.initSynchronization();
    }


    private static Agent agent(AgentVisibility visibility) {
        Agent agent = Agent.of(
            "relocate",
            "옮기기",
            "relocate",
            "http://agent-runtime.test/p/relocate",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            visibility,
            7L);
        ReflectionTestUtils.setField(agent, "id", 42L);
        return agent;
    }
}
