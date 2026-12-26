package com.bifos.assistant.followup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.followup.application.service.FollowUpService;
import com.bifos.assistant.followup.application.service.FollowUpSuggestions;
import com.bifos.assistant.followup.application.support.ProposalHomes;
import com.bifos.assistant.followup.application.dto.ProposalHome;
import com.bifos.assistant.followup.application.dto.FollowUpProposalOutcome;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.infra.FollowUpRepository;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 제안을 저장하다 실패했을 때 다시 읽어 같은 할 일인지 가리는지 본다. 동시 삽입의 교착은 H2 에서 재현되지 않으므로 저장소를 대역으로 둔다.
 */
class FollowUpProposalSaveFailureTest {

    private static final Instant NOW = Instant.parse("2026-10-05T09:00:00Z");
    private static final String TITLE = "할 일 검사 7391";
    private static final CurrentUser DAD = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);

    private FollowUpRepository repository;
    private FollowUpService followUps;


    @BeforeEach
    void setUp() {
        repository = mock(FollowUpRepository.class);
        ConversationAccess conversations = mock(ConversationAccess.class);
        when(conversations.requireOwn(DAD, 11L)).thenReturn(Conversation.startedBy(DAD.id(), "대화", 1L, NOW));
        ProposalHomes homes = mock(ProposalHomes.class);
        when(homes.of(DAD.id(), 11L, 33L)).thenReturn(Optional.of(new ProposalHome(11L, null)));
        followUps = new FollowUpService(
            repository,
            conversations,
            mock(ConversationPublicIdLookup.class),
            mock(DecisionFeedbackRecorder.class),
            mock(FollowUpSuggestions.class),
            homes,
            mock(PlatformTransactionManager.class),
            Clock.fixed(NOW, ZoneOffset.UTC),
            mock(ApplicationEventPublisher.class),
            mock(ObjectProvider.class),
            mock(FollowUpStartDetails.class),
            mock(AppUserRepository.class));
    }


    @Test
    @DisplayName("저장이 교착으로 끊겨도 다시 읽어 같은 제목의 줄이 있으면 DUPLICATE 다")
    void answersDuplicateWhenLockFailureLeavesSameTitleRow() {
        FollowUp winner = FollowUp.proposed(DAD.id(), 11L, 22L, TITLE, FollowUpService.titleKey(TITLE), null, false, NOW);
        when(repository.findByUserIdAndTitleKeyAndOpenMarker(anyLong(), anyString(), any()))
            .thenReturn(Optional.of(winner));
        when(repository.saveAndFlush(any())).thenThrow(new CannotAcquireLockException("deadlock"));

        FollowUpProposalOutcome outcome = followUps.propose(DAD, 11L, 33L, TITLE, null, false, null);

        assertThat(outcome).isEqualTo(FollowUpProposalOutcome.DUPLICATE);
    }


    @Test
    @DisplayName("저장이 교착으로 끊긴 뒤 다시 읽은 같은 제목의 줄이 만료된 제안이면 이미 있다고 답하지 않고 저장 실패를 던진다")
    void rethrowsWhenOnlyExpiredSameTitleRowRemains() {
        FollowUp expired = FollowUp.suggested(
            DAD.id(), 11L, 22L, TITLE, FollowUpService.titleKey(TITLE), "dedupe", NOW.minusSeconds(1), NOW.minusSeconds(60));
        CannotAcquireLockException failure = new CannotAcquireLockException("deadlock");
        when(repository.findByUserIdAndTitleKeyAndOpenMarker(anyLong(), anyString(), any())).thenReturn(Optional.of(expired));
        when(repository.saveAndFlush(any())).thenThrow(failure);

        assertThatThrownBy(() -> followUps.propose(DAD, 11L, 33L, TITLE, null, false, null)).isSameAs(failure);
    }


    @Test
    @DisplayName("유일 제약에 걸렸는데 다시 읽어도 같은 제목의 줄이 없으면 저장 실패를 그대로 던진다")
    void rethrowsWhenNoSameTitleRowAfterIntegrityViolation() {
        DataIntegrityViolationException failure = new DataIntegrityViolationException("public_id");
        when(repository.findByUserIdAndTitleKeyAndOpenMarker(anyLong(), anyString(), any()))
            .thenReturn(Optional.empty());
        when(repository.saveAndFlush(any())).thenThrow(failure);

        assertThatThrownBy(() -> followUps.propose(DAD, 11L, 33L, TITLE, null, false, null))
            .isSameAs(failure);
    }
}
