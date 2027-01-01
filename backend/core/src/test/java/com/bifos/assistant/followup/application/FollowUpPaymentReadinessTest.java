package com.bifos.assistant.followup.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.followup.application.dto.PaymentFollowUpReadiness;
import com.bifos.assistant.followup.application.dto.PaymentTodoReadiness;
import com.bifos.assistant.followup.application.port.ClosedPaymentFacts;
import com.bifos.assistant.followup.application.port.PaymentTodoStates;
import com.bifos.assistant.followup.application.port.ScheduledStartTexts;
import com.bifos.assistant.followup.application.service.FollowUpAnswerFinishes;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

/** 결제 할 일의 화면 상태를 실행 입력에도 쓰되 주인을 확인한 결제만 읽는다. */
class FollowUpPaymentReadinessTest {

    private static final Instant NOW = Instant.parse("2026-12-28T09:00:00Z");
    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final CurrentUser OTHER = new CurrentUser(8L, "other@example.com", "다른 사용자", 1L, UserRole.MEMBER);
    private static final Long ACTION_ID = 77L;

    private FollowUpRepository repository;
    private PaymentTodoStates states;
    private FollowUpAgentRequests requests;
    private FollowUp payment;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repository = mock(FollowUpRepository.class);
        states = mock(PaymentTodoStates.class);
        ObjectProvider<PaymentTodoStates> paymentStates = mock(ObjectProvider.class);
        when(paymentStates.getIfAvailable()).thenReturn(states);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        FollowUpService service = new FollowUpService(repository, mock(ConversationAccess.class), mock(ConversationPublicIdLookup.class),
            mock(DecisionFeedbackRecorder.class), mock(FollowUpSuggestions.class), mock(ProposalHomes.class), mock(PlatformTransactionManager.class),
            clock, mock(ApplicationEventPublisher.class), paymentStates, mock(FollowUpStartDetails.class), mock(AppUserRepository.class));
        ObjectProvider<ClosedPaymentFacts> closedPayments = mock(ObjectProvider.class);
        requests = new FollowUpAgentRequests(repository, service, mock(AppUserRepository.class), mock(DecisionFeedbackRecorder.class),
            mock(PlatformTransactionManager.class), clock, mock(ScheduledStartTexts.class), mock(FollowUpStartDetails.class), mock(FollowUpChatStarts.class),
            mock(FollowUpAnswerFinishes.class), closedPayments);
        payment = FollowUp.payment(OWNER.id(), 11L, "결제 할 일", FollowUpService.titleKey("결제 할 일"), ACTION_ID, NOW);
        when(repository.findByPublicIdAndUserId(payment.publicId(), OWNER.id())).thenReturn(Optional.of(payment));
    }


    @Test
    @DisplayName("주인의 열린 결제 할 일은 화면에서 쓰는 준비 상태 셋을 그대로 읽는다")
    void readsReadinessFromSamePort() {
        for (PaymentTodoReadiness state : List.of(PaymentTodoReadiness.READY, PaymentTodoReadiness.WORK_ENDED, PaymentTodoReadiness.WORK_WAITING)) {
            when(states.readiness(List.of(ACTION_ID))).thenReturn(Map.of(ACTION_ID, state));
            assertThat(requests.paymentReadiness(OWNER, payment.publicId())).contains(new PaymentFollowUpReadiness(state));
        }
    }


    @Test
    @DisplayName("상태가 없거나 조회하지 못한 결제는 이어 갈 수 있다고 단정하지 않는다")
    void cannotPromiseMissingReadiness() {
        when(states.readiness(List.of(ACTION_ID))).thenReturn(Map.of()).thenThrow(new IllegalStateException("synthetic"));
        assertThat(requests.paymentReadiness(OWNER, payment.publicId())).contains(new PaymentFollowUpReadiness(null));
        assertThat(requests.paymentReadiness(OWNER, payment.publicId())).contains(new PaymentFollowUpReadiness(null));
    }


    @Test
    @DisplayName("다른 사람과 보통 할 일에는 결제 상태를 읽지 않는다")
    void excludesOtherOwnersAndOrdinaryFollowUps() {
        FollowUp ordinary = FollowUp.opened(OWNER.id(), 11L, "보통 할 일", FollowUpService.titleKey("보통 할 일"), null, false, NOW);
        when(repository.findByPublicIdAndUserId(ordinary.publicId(), OWNER.id())).thenReturn(Optional.of(ordinary));
        assertThat(requests.paymentReadiness(OTHER, payment.publicId())).isEmpty();
        assertThat(requests.paymentReadiness(OWNER, ordinary.publicId())).isEmpty();
        verifyNoInteractions(states);
    }


    @Test
    @DisplayName("이미 닫힌 결제 할 일은 상태를 다시 읽지 않아도 이어 갈 수 있다고 안내하지 않는다")
    void closedFollowUpRemainsUnknown() {
        payment.drop(NOW.plusSeconds(1));
        assertThat(requests.paymentReadiness(OWNER, payment.publicId())).contains(new PaymentFollowUpReadiness(null));
        verifyNoInteractions(states);
    }
}
