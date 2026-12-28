package com.bifos.assistant.orchestration.subtask.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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


    @Test
    @DisplayName("제안을 눌러 시작한 구매는 비서가 쓴 시작 글을 사용자의 요청 원문으로 적지 않고, 비서가 쓴 글이라고 알려 전한다")
    void tellsProposalTextFromUsersRequest() {
        String written = "탄산수 500ml 20개를 주문해 줘\n지난번과 같은 것으로";
        String input = questionInput(written, new SentParts(List.of(proposal(1L, written))));

        assertThat(input).doesNotContain("이번 사용자의 구매 요청 원문", "이번 요청 원문")
            .contains("이번 구매를 시작한 글:", "비서가 쓴 시작 글이고 사용자가 직접 쓴 글이 아니다", "> 탄산수 500ml 20개를 주문해 줘\n> 지난번과 같은 것으로",
                "purchase_candidates 로 후보 카드를 띄우고");
    }


    @Test
    @DisplayName("제안을 누른 글과 사용자가 직접 쓴 글이 합쳐지면 사용자의 글만 원문 그대로 두고 비서의 글은 표시한다")
    void keepsTypedTextNextToProposal() {
        String written = "탄산수를 주문해 줘";
        String typed = "라임 맛으로 부탁해";
        String input = questionInput(written + PendingMessages.SEPARATOR + typed,
            new SentParts(List.of(proposal(1L, written), new SentParts.Part(2L, typed.length(), Instant.now()))));

        assertThat(input).contains("이번 사용자의 구매 요청 원문:", "> " + written + PendingMessages.SEPARATOR + typed).doesNotContain("> " + typed);
    }


    @Test
    @DisplayName("비서가 쓴 글의 경계를 알 수 없으면 그 본문을 전하지 않고, 사지 말고 사용자에게 다시 물으라고 한다")
    void asksAgainWhenProposalTextIsUnreadable() {
        String input = questionInput("경계와 맞지 않는 본문", new SentParts(List.of(proposal(1L, "탄산수"))));

        assertThat(input).doesNotContain("경계와 맞지 않는 본문").contains("아무것도 잡거나 사지 않고");
    }


    private String questionInput(String content, SentParts parts) {
        DelegatedSubtask row = mock(DelegatedSubtask.class);
        Agent agent = mock(Agent.class);
        when(row.purchaseQuestionId()).thenReturn(7L);
        when(row.userId()).thenReturn(5L);
        when(row.conversationId()).thenReturn(2L);
        when(row.purchaseScope()).thenReturn(PurchaseScope.BUY);
        when(agent.acceptsAttachmentsFrom(5L)).thenReturn(true);
        when(messages.findById(7L)).thenReturn(Optional.of(ChatMessage.fromUser(2L, 5L, content, Instant.now()).withSentParts(parts)));
        return runner.purchaseQuestion(row, agent);
    }


    private static SentParts.Part proposal(long pendingId, String text) {
        return new SentParts.Part(pendingId, text.length(), Instant.now(), null, ResumeRef.proposal(UUID.randomUUID()));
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
