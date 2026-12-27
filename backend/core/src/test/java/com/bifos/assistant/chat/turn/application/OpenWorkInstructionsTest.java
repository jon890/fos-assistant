package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.delivery.application.dto.DeliveryAttemptRef;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.CheckTurn;
import com.bifos.assistant.chat.turn.application.port.OpenWorkSection;
import com.bifos.assistant.context.application.dto.ContextBodyMode;
import com.bifos.assistant.context.application.dto.ContextItem;
import com.bifos.assistant.context.application.dto.ContextSource;
import com.bifos.assistant.context.application.dto.ContextTrust;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemorySensitivity;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서의 루트 turn 지시에 붙는 작업 보드 구역의 자리와 범위를 고정한다(docs/features/agent/work-tree/design.md 의 「매 실행 구역(PR1)」). */
class OpenWorkInstructionsTest {
    private static final CurrentUser OWNER = new CurrentUser(7L, "a@example.com", "아빠", 1L, UserRole.MEMBER);

    private static final InstructionSet SET = InstructionTestSupport.sets().current();

    private final OpenWorkSection section = mock(OpenWorkSection.class);
    private final OpenWorkInstructions instructions = new OpenWorkInstructions(section);


    @Test
    @DisplayName("대화 turn 과 예약 작업 turn 은 지시 끝에 빈 줄을 두고 작업 보드 구역을 붙인다")
    void appendsToConversationAndScheduledTurns() {
        when(section.section(SET, OWNER, Set.of())).thenReturn("# 지금 맡았거나 챙기는 일\n\n목록");

        assertThat(instructions.appendTo("공통 지시", OWNER, new TurnIntent.Fresh(), SET))
            .isEqualTo("공통 지시\n\n# 지금 맡았거나 챙기는 일\n\n목록");
        assertThat(instructions.appendTo("예약 지시", OWNER, new TurnIntent.Scheduled("예약 작업"), SET))
            .isEqualTo("예약 지시\n\n# 지금 맡았거나 챙기는 일\n\n목록");
        assertThat(instructions.appendTo(null, OWNER, new TurnIntent.Fresh(), SET)).isEqualTo("# 지금 맡았거나 챙기는 일\n\n목록");
    }


    @Test
    @DisplayName("먼저 살펴보기 turn 은 구역을 붙이지 않고 작업 보드도 읽지 않는다")
    void skipsProactiveCheck() {
        assertThat(instructions.appendTo("살펴보기 지시", OWNER, new TurnIntent.ProactiveCheck(mock(CheckTurn.class)), SET))
            .isEqualTo("살펴보기 지시");
        verifyNoInteractions(section);
    }


    @Test
    @DisplayName("구역을 만들다 실패하면 지시를 그대로 두고 turn 을 막지 않는다")
    void keepsInstructionsOnFailure() {
        when(section.section(any(), any(), any())).thenThrow(new IllegalStateException("db down"));

        assertThat(instructions.appendTo("공통 지시", OWNER, new TurnIntent.Fresh(), SET)).isEqualTo("공통 지시");
    }


    @Test
    @DisplayName("결과를 전하는 turn 은 그 turn 이 전하는 맡긴 실행 번호를 넘겨 그 카드를 구역에서 빼게 한다")
    void passesDeliveredExecutions() {
        ContextItem delivered = new ContextItem(ContextSource.DELEGATION_RESULT, "execution:42", MemoryScope.USER, 7L,
            MemorySensitivity.SENSITIVE, ContextTrust.AGENT, null, null, ContextBodyMode.INLINE, List.of(), null, null);
        ContextItem other = new ContextItem(ContextSource.MEMORY_FACTS, "memory:3", MemoryScope.USER, 7L, MemorySensitivity.SENSITIVE,
            ContextTrust.AGENT, null, null, ContextBodyMode.INLINE, List.of(), null, null);
        when(section.section(eq(SET), eq(OWNER), eq(Set.of(42L)))).thenReturn("구역");

        String result = instructions.appendTo("결과 지시", OWNER,
            new TurnIntent.DelegationResults(new DeliveryAttemptRef(1L, 1), false, List.of(delivered, other)), SET);

        assertThat(result).isEqualTo("결과 지시\n\n구역");
    }
}
