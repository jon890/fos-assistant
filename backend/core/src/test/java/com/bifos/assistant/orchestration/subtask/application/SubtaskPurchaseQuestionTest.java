package com.bifos.assistant.orchestration.subtask.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SubtaskPurchaseQuestionTest {

    @Mock
    private ChatMessageRepository messages;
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


    @ParameterizedTest
    @CsvSource({"BUY,true", "PREPARE,false", "LOOKUP,false"})
    @DisplayName("결제까지 맡은 담당에게만 예매는 자리를 잡기 전에 후보 카드로 선택을 받고, 이미 잡았으면 화면을 넘기라고 알린다")
    void asksChoiceBeforeHoldingSeats(PurchaseScope scope, boolean told) {
        DelegatedSubtask row = mock(DelegatedSubtask.class);
        Agent agent = mock(Agent.class);
        when(row.purchaseQuestionId()).thenReturn(7L);
        when(row.userId()).thenReturn(5L);
        when(row.conversationId()).thenReturn(2L);
        when(row.purchaseScope()).thenReturn(scope);
        when(agent.acceptsAttachmentsFrom(5L)).thenReturn(true);
        when(messages.findById(7L)).thenReturn(Optional.of(ChatMessage.fromUser(2L, 5L, "토요일 저녁 두 자리 예매해 줘", Instant.now())));

        assertThat(runner.purchaseQuestion(row, agent).contains("좌석이나 자리를 잡기 전에 purchase_candidates")).isEqualTo(told);
    }


    @ParameterizedTest
    @EnumSource(PurchaseScope.class)
    @DisplayName("결제까지 맡은 일에만 마지막 선택 카드로 승인받고 주문서를 넘기지 말라고 알린다")
    void tellsApprovalPathOnlyWhenBuying(PurchaseScope scope) {
        DelegatedSubtask row = mock(DelegatedSubtask.class);
        Agent agent = mock(Agent.class);
        when(row.purchaseQuestionId()).thenReturn(7L);
        when(row.userId()).thenReturn(5L);
        when(row.conversationId()).thenReturn(2L);
        when(row.purchaseScope()).thenReturn(scope);
        when(agent.acceptsAttachmentsFrom(5L)).thenReturn(true);
        when(messages.findById(7L)).thenReturn(Optional.of(ChatMessage.fromUser(2L, 5L, "그 회차 G열 두 자리로 예매해 줘", Instant.now())));

        String input = runner.purchaseQuestion(row, agent);

        if (scope == PurchaseScope.BUY) {
            assertThat(input).contains("purchase_candidates", "후보가 하나뿐이어도", "ask_user 의 답이나 대화의 말은 결제 승인이 아니다");
        } else {
            assertThat(input).doesNotContain("결제 승인이 아니다");
        }
    }


    @ParameterizedTest
    @EnumSource(PurchaseScope.class)
    @DisplayName("주문서 준비나 구매를 맡으면 후보를 고르기 전에 주문서를 열지 말라고 하고, 조회만 맡으면 후보 카드 없이 비교 결과만 알리라고 한다")
    void tellsWhenToOpenOrderSheet(PurchaseScope scope) {
        DelegatedSubtask row = mock(DelegatedSubtask.class);
        Agent agent = mock(Agent.class);
        when(row.purchaseQuestionId()).thenReturn(7L);
        when(row.userId()).thenReturn(5L);
        when(row.conversationId()).thenReturn(2L);
        when(row.purchaseScope()).thenReturn(scope);
        when(agent.acceptsAttachmentsFrom(5L)).thenReturn(true);
        when(messages.findById(7L)).thenReturn(Optional.of(ChatMessage.fromUser(2L, 5L, "탄산수를 찾아 줘", Instant.now())));

        String input = runner.purchaseQuestion(row, agent);

        if (scope == PurchaseScope.LOOKUP) {
            assertThat(input).contains("주문서를 열지 않고 비교 결과만 알린다.").doesNotContain("purchase_candidates");
        } else {
            assertThat(input).contains("purchase_candidates 로 후보 카드를 띄우고 사람이 고르기 전에는 주문서를 열지 않는다. 상품 화면에서 읽지 못한 배송비와 결제 조건은 비워 두고 후보를 올린다.")
                .doesNotContain("비교 결과만 알린다");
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
}
