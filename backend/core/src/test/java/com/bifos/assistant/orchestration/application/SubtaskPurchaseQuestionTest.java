package com.bifos.assistant.orchestration.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.PurchaseScope;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SubtaskPurchaseQuestionTest {

    @Mock
    private ChatMessageRepository messages;
    @Mock
    private UnattendedOrigins origins;
    @InjectMocks
    private SubtaskRunner runner;


    @ParameterizedTest
    @CsvSource({"2,5,true", "3,5,false", "2,6,false"})
    @DisplayName("구매 담당은 같은 사용자와 대화에 속한 질문 원문만 전달받는다")
    void conveysOnlyRequestersQuestion(long conversationId, long senderId, boolean allowed) {
        DelegatedSubtask row = mock(DelegatedSubtask.class);
        Agent agent = mock(Agent.class);
        when(row.purchaseQuestionId()).thenReturn(7L);
        when(row.userId()).thenReturn(5L);
        lenient().when(row.conversationId()).thenReturn(2L);
        when(agent.acceptsAttachmentsFrom(5L)).thenReturn(true);
        String original = "탄산수 제일 괜찮은 걸로 찾아서 사 줘";
        when(messages.findById(7L)).thenReturn(Optional.of(ChatMessage.fromUser(conversationId, senderId, original, Instant.now())));

        String input = runner.purchaseQuestion(row, agent);

        if (allowed) {
            assertThat(input).contains(original, "실제 이전 구매 품목과 구성은 비교 후보로 확인한다");
        } else {
            assertThat(input).isEmpty();
        }
    }


    @Test
    @DisplayName("다른 사용자의 비서나 공유 비서에게는 저장된 구매 원문을 읽어 주지 않는다")
    void doesNotReadForAnotherAgent() {
        DelegatedSubtask row = mock(DelegatedSubtask.class);
        when(row.purchaseQuestionId()).thenReturn(7L);

        assertThat(runner.purchaseQuestion(row, mock(Agent.class))).isEmpty();
        verifyNoInteractions(messages);
    }


    @Test
    @DisplayName("구매 요청으로 등록되지 않은 일반 위임은 원문을 추가로 읽지 않는다")
    void leavesOtherTasksUnchanged() {
        assertThat(runner.purchaseQuestion(mock(DelegatedSubtask.class), mock(Agent.class))).isEmpty();
        verifyNoInteractions(messages);
    }


    @ParameterizedTest
    @CsvSource({"BUY,false,true", "PREPARE,false,true", "LOOKUP,false,false", ",false,false", "BUY,true,false"})
    @DisplayName("이번 달 예산을 직접 한 번 읽는 지시는 사람이 구매나 주문서 준비를 맡긴 일에만 붙고 맡기는 도구를 말하지 않으며, 찾기만 맡긴 일과 사람이 시작하지 않은 일에는 붙지 않는다")
    void readsMonthlyBudgetOnlyWhenBuying(PurchaseScope scope, boolean unattended, boolean attached) {
        DelegatedSubtask row = mock(DelegatedSubtask.class);
        when(row.purchaseScope()).thenReturn(scope);
        lenient().when(row.startedFromUnattendedWork(any())).thenReturn(unattended);

        String input = runner.monthlyBudgetRead(row);

        if (attached) {
            assertThat(input).contains("지금 내 도구에 있으면", "직접 한 번 불러", "아무것도 쓰거나 고치지 않는다", "예산 이야기 없이 그대로 진행한다", "다시 부르지 않는다")
                .doesNotContain("agent_list", "agent_delegate", "agent_status");
        } else {
            assertThat(input).isEmpty();
        }
    }
}
