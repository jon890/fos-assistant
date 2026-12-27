package com.bifos.assistant.orchestration.trace.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.orchestration.trace.application.dto.ShellArgs;
import com.bifos.assistant.orchestration.trace.application.dto.ToolGuardAnswer;
import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 도구 판정의 허용 답이 푼 실행의 모델 단계와 이름을 싣는지 본다. 부모 실행은 다시 찾지 않는다. */
class EventToolGuardModelTest {
    private final HermesSessionBindingRepository bindings = mock(HermesSessionBindingRepository.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ModelProviderDeclarations providers = mock(ModelProviderDeclarations.class);
    private final RunWorkLogs shellLogs = mock(RunWorkLogs.class);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final EventToolGuard guard = new EventToolGuard(bindings, executions, mock(ConversationRepository.class),
        mock(ProactiveCheckGuard.class), mock(SessionOwnerResolver.class), shellLogs, mock(LoginJudgeExecutions.class), providers);


    @BeforeEach
    void runningRoot() {
        when(execution.modelTier()).thenReturn("HIGH");
        when(execution.model()).thenReturn("claude-sonnet-4-5");
        when(execution.provider()).thenReturn("anthropic");
        when(bindings.findByProfileNameAndSessionId("profile", "root-1")).thenReturn(Optional.empty());
        when(executions.findTop2ByHermesSessionIdAndStatusAndProfileName("root-1", ExecutionStatus.RUNNING, "profile"))
            .thenReturn(List.of(execution));
    }


    @Test
    @DisplayName("루트에서 도는 실행의 허용 답은 선언이 만든 모델 이름을 싣는다")
    void allowCarriesDeclaredModelLabel() {
        ModelProviderDeclaration declaration = mock(ModelProviderDeclaration.class);
        when(declaration.modelLabel("claude-sonnet-4-5")).thenReturn("Sonnet 4.5");
        when(providers.cachedByHermesProvider("anthropic")).thenReturn(Optional.of(declaration));

        ToolGuardAnswer answer = guard.decide("profile", "root-1", "root-1", "delegate_task", "call-1", null);

        assertThat(answer.allowed()).isTrue();
        assertThat(answer.modelTier()).isEqualTo("HIGH");
        assertThat(answer.modelLabel()).isEqualTo("Sonnet 4.5");
        verify(providers, never()).byHermesProvider(any());
    }


    @Test
    @DisplayName("선언이 없거나 이름을 만들지 못하면 저장된 모델 이름을 준다")
    void fallsBackToStoredModelName() {
        when(providers.cachedByHermesProvider("anthropic")).thenReturn(Optional.empty());

        assertThat(guard.decide("profile", "root-1", "root-1", "delegate_task", "call-1", null).modelLabel())
            .isEqualTo("claude-sonnet-4-5");

        ModelProviderDeclaration declaration = mock(ModelProviderDeclaration.class);
        when(declaration.modelLabel("claude-sonnet-4-5")).thenReturn(null);
        when(providers.cachedByHermesProvider("anthropic")).thenReturn(Optional.of(declaration));

        assertThat(guard.decide("profile", "root-1", "root-1", "delegate_task", "call-1", null).modelLabel())
            .isEqualTo("claude-sonnet-4-5");
    }


    @Test
    @DisplayName("단계가 없는 실행의 허용 답은 모델 칸이 비어 있다")
    void blankTierOmitsModel() {
        when(execution.modelTier()).thenReturn("  ");

        ToolGuardAnswer answer = guard.decide("profile", "root-1", "root-1", "delegate_task", "call-1", null);

        assertThat(answer.allowed()).isTrue();
        assertThat(answer.modelTier()).isNull();
        assertThat(answer.modelLabel()).isNull();
    }


    @Test
    @DisplayName("등록된 자식은 origin 실행의 모델을 쓰고 부모 실행을 다시 찾지 않는다")
    void childUsesOriginExecutionModel() {
        HermesSessionBinding binding = mock(HermesSessionBinding.class);
        when(binding.rootSessionId()).thenReturn("root-1");
        when(binding.originExecutionId()).thenReturn(9L);
        when(execution.parentExecutionId()).thenReturn(3L);
        when(bindings.findByProfileNameAndSessionId("profile", "child-1")).thenReturn(Optional.of(binding));
        when(executions.findById(9L)).thenReturn(Optional.of(execution));
        when(providers.cachedByHermesProvider("anthropic")).thenReturn(Optional.empty());

        ToolGuardAnswer answer = guard.decide("profile", "root-1", "child-1", "delegate_task", "call-1", null);

        assertThat(answer.modelTier()).isEqualTo("HIGH");
        assertThat(answer.modelLabel()).isEqualTo("claude-sonnet-4-5");
        verify(executions).findById(9L);
        verify(executions, never()).findById(3L);
    }


    @Test
    @DisplayName("실행을 풀지 못한 운영자 경로는 모델 칸 없이 허용한다")
    void unresolvedOperatorOmitsModel() {
        when(executions.findTop2ByHermesSessionIdAndStatusAndProfileName("root-1", ExecutionStatus.RUNNING, "profile"))
            .thenReturn(List.of());

        ToolGuardAnswer answer = guard.decide("profile", "root-1", "root-1", "delegate_task", "call-1", null);

        assertThat(answer.allowed()).isTrue();
        assertThat(answer.modelTier()).isNull();
        assertThat(answer.modelLabel()).isNull();
    }


    @Test
    @DisplayName("허용한 셸의 작업 기록은 요청 인자 그대로이고 답에는 실행의 모델이 있다")
    void shellLogKeepsRequestArgs() {
        when(providers.cachedByHermesProvider("anthropic")).thenReturn(Optional.empty());
        ShellArgs args = new ShellArgs("{\"command\":\"node prepare.js --run-model \\\"$FOS_RUN_MODEL\\\"\"}", null, null);

        ToolGuardAnswer answer = guard.decide("profile", "root-1", "root-1", "terminal", "call-1", args);

        assertThat(answer.modelTier()).isEqualTo("HIGH");
        assertThat(answer.modelLabel()).isEqualTo("claude-sonnet-4-5");
        verify(shellLogs).record(eq(execution), eq("profile"), eq("root-1"), eq("root-1"), eq("call-1"), eq(args));
    }
}
