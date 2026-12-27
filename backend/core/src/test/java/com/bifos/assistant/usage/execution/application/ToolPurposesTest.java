package com.bifos.assistant.usage.execution.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionStepRepository;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 조작 목적을 가리고 잘라 그 호출의 끝 줄에만 적는지 본다(docs/features/agent/multi-task-card/design.md 의 「작업 과정과 조작 수」).
 */
class ToolPurposesTest {

    private final ExecutionStepRepository steps = mock(ExecutionStepRepository.class);
    private final TextCipher cipher = mock(TextCipher.class);
    private final ToolPurposes purposes = new ToolPurposes(steps, cipher, new TransactionTemplate(mock(PlatformTransactionManager.class)));


    @Test
    @DisplayName("목적은 한 줄로 줄이고 개인 식별 값과 비밀값을 가린 뒤 80자에서 자른다. 금액과 날짜는 남긴다")
    void cleanMasksThenClips() {
        assertThat(ToolPurposes.clean("  소개 수정 창\n 열기 ")).isEqualTo("소개 수정 창 열기");
        assertThat(ToolPurposes.clean("010-1234-5678 로 인증 받기")).isEqualTo("[가림] 로 인증 받기");
        assertThat(ToolPurposes.clean("token=abcdef123456 넣기")).doesNotContain("abcdef123456");
        assertThat(ToolPurposes.clean("2026-12-05 결제 12,800원 확인")).isEqualTo("2026-12-05 결제 12,800원 확인");
        assertThat(ToolPurposes.clean("가".repeat(100))).hasSize(ToolPurposes.LIMIT).endsWith("…");
        assertThat(ToolPurposes.clean("   ")).isNull();
    }


    @Test
    @DisplayName("맡긴 목적은 같은 실행의 같은 호출 번호인 도구 끝 줄에만 한 번 적힌다")
    void writesOnlyToTheMatchingCompletedRow() {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.userId()).thenReturn(7L);
        when(cipher.enabled()).thenReturn(false);
        purposes.record(11L, "call-1", "프로필 열기");

        purposes.afterSaved(execution, event(101L, 11L, ExecutionEventType.TOOL_STARTED, "call-1"));
        purposes.afterSaved(execution, event(102L, 12L, ExecutionEventType.TOOL_COMPLETED, "call-1"));
        purposes.afterSaved(execution, event(103L, 11L, ExecutionEventType.TOOL_COMPLETED, "call-1"));
        purposes.afterSaved(execution, event(104L, 11L, ExecutionEventType.TOOL_COMPLETED, "call-1"));

        verify(steps).recordPurpose(eq(103L), eq("프로필 열기"), isNull());
        verify(steps, never()).recordPurpose(eq(101L), anyString(), any());
        verify(steps, never()).recordPurpose(eq(102L), anyString(), any());
        verify(steps, never()).recordPurpose(eq(104L), anyString(), any());
    }


    @Test
    @DisplayName("주인이 없는 실행의 줄에는 적지 않는다")
    void skipsOwnerlessExecution() {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.userId()).thenReturn(null);
        purposes.record(11L, "call-1", "프로필 열기");

        purposes.afterSaved(execution, event(103L, 11L, ExecutionEventType.TOOL_COMPLETED, "call-1"));

        verify(steps, never()).recordPurpose(anyLong(), anyString(), any());
    }


    private static ExecutionEvent event(Long id, Long executionId, ExecutionEventType type, String callId) {
        ExecutionEvent event = ExecutionEvent.builder()
            .executionId(executionId)
            .sequence(1)
            .eventType(type)
            .toolName("browser_tab_open")
            .toolCallId(callId)
            .occurredAt(Instant.parse("2026-12-05T00:00:00Z"))
            .build();
        ReflectionTestUtils.setField(event, "id", id);
        return event;
    }
}
