package com.bifos.assistant.quality.screenaction.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardsView;
import com.bifos.assistant.connector.handoff.application.dto.WorkAskView;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.ConfirmCard;
import com.bifos.assistant.followup.application.dto.ConfirmCardState;
import com.bifos.assistant.orchestration.application.dto.AskState;
import com.bifos.assistant.orchestration.domain.AskContent;
import com.bifos.assistant.quality.domain.EvalBundle.EvalAction;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 차례 동작이 화면 단추와 같은 서비스를 평가 사용자로 부르고, 대상을 하나로 정하지 못하거나 서버가 거절하면 누르지 않고 까닭을 돌려주는지 본다. */
class EvalActionsTest {

    private static final Long CONVERSATION = 31L;
    private static final UUID CONVERSATION_PUBLIC = UUID.randomUUID();
    private static final CurrentUser USER = new CurrentUser(7L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);

    private final FollowUpConfirmCards confirmCards = mock(FollowUpConfirmCards.class);
    private final FollowUpService followUps = mock(FollowUpService.class);
    private final DelegatedTaskCards taskCards = mock(DelegatedTaskCards.class);
    private final DelegatedAskAnswers answers = mock(DelegatedAskAnswers.class);
    private final ConnectorActionRepository connectorActions = mock(ConnectorActionRepository.class);
    private final ConnectorActionService approvals = mock(ConnectorActionService.class);
    private final EvalActions actions = new EvalActions(confirmCards, followUps, taskCards, answers, connectorActions, approvals);
    private final EvalActionTrail trail = new EvalActionTrail();


    @Test
    @DisplayName("「끝내지 않기」 는 묻는 중인 카드에 그대로 둠 서비스를 부르고, 「끝냄」 은 그대로 둔 카드에도 할 일 끝냄 서비스를 불러 판정이 그 카드의 상태를 본다")
    void pressesConfirmCardWithScreenServices() {
        UUID followUp = UUID.randomUUID();
        when(confirmCards.list(USER, CONVERSATION_PUBLIC))
            .thenReturn(List.of(card(UUID.randomUUID(), ConfirmCardState.DONE), card(followUp, ConfirmCardState.ASK)))
            .thenReturn(List.of(card(followUp, ConfirmCardState.KEPT)))
            .thenReturn(List.of(card(followUp, ConfirmCardState.DONE)));

        assertThat(run(new EvalAction(EvalActionType.FOLLOW_UP_CONFIRM, null, "keep", null, null))).isNull();
        assertThat(run(new EvalAction(EvalActionType.FOLLOW_UP_CONFIRM, null, "done", null, null))).isNull();

        verify(confirmCards).keep(USER, followUp, 88L);
        verify(followUps).done(USER, followUp);
        assertThat(actions.observe(USER, CONVERSATION, CONVERSATION_PUBLIC, trail).followUpConfirm()).isEqualTo("DONE");
    }


    @Test
    @DisplayName("누를 확인 카드가 없거나 둘이면 누르지 않고 그 수를 까닭으로 돌려준다")
    void refusesAmbiguousConfirmCard() {
        when(confirmCards.list(USER, CONVERSATION_PUBLIC))
            .thenReturn(List.of(card(UUID.randomUUID(), ConfirmCardState.DONE)))
            .thenReturn(List.of(card(UUID.randomUUID(), ConfirmCardState.ASK), card(UUID.randomUUID(), ConfirmCardState.KEPT)));

        assertThat(run(new EvalAction(EvalActionType.FOLLOW_UP_CONFIRM, null, "keep", null, null))).isEqualTo("누를 확인 카드가 없어요");
        assertThat(run(new EvalAction(EvalActionType.FOLLOW_UP_CONFIRM, null, "done", null, null))).isEqualTo("누를 확인 카드가 하나가 아니라 2장이에요");
        verifyNoInteractions(followUps);
        verify(confirmCards, never()).keep(any(), any(), anyLong());
    }


    @ParameterizedTest
    @CsvSource({"recommended,,바다", "notRecommended,,산", "3,,계곡", ",직접 고른 호수,직접 고른 호수"})
    @DisplayName("질문 카드의 답은 권장, 권장 아닌 것, 몇 번째 선택지, 직접 쓴 답 가운데 문항이 적은 것을 골라 질문 카드 답 서비스로 보낸다")
    void answersQuestionCard(String pick, String text, String chosen) {
        openQuestion(List.of(new AskContent.Option("바다", null, null, true), new AskContent.Option("산", null, null, false),
            new AskContent.Option("계곡", null, null, false)));

        assertThat(run(new EvalAction(EvalActionType.ASK_ANSWER, null, null, pick, text))).isNull();

        verify(answers).answer(7L, CONVERSATION, 42L, 15L, List.of(List.of(chosen)));
    }


    @Test
    @DisplayName("없는 번째 선택지를 고르거나 열린 질문 카드가 없으면 답하지 않고 까닭을 돌려준다")
    void refusesMissingChoice() {
        openQuestion(List.of(new AskContent.Option("바다", null, null, true)));

        assertThat(run(new EvalAction(EvalActionType.ASK_ANSWER, null, null, "2", null))).isEqualTo("2번째 선택지가 없어요. 선택지 [바다]");
        when(taskCards.cards(USER, CONVERSATION)).thenReturn(new TaskCardsView(List.of(), null, List.of(), List.of()));
        assertThat(run(new EvalAction(EvalActionType.ASK_ANSWER, null, null, "recommended", null))).isEqualTo("열린 질문 카드가 없어요");
        verifyNoInteractions(answers);
    }


    @Test
    @DisplayName("답한 질문 카드는 같은 일이 끝나고 새 일이 없을 때만 이어진 것으로 보고, 새 일이 생기면 그 수를 까닭으로 남긴다")
    void observesResumedWork() {
        openQuestion(List.of(new AskContent.Option("바다", null, null, true)));
        run(new EvalAction(EvalActionType.ASK_ANSWER, null, null, "recommended", null));
        TaskCardView answered = work(42L, TaskCardState.SUCCEEDED, AskState.ANSWERED);

        when(taskCards.cards(USER, CONVERSATION)).thenReturn(new TaskCardsView(List.of(answered), null, List.of(), List.of()));
        assertThat(actions.observe(USER, CONVERSATION, CONVERSATION_PUBLIC, trail).askResumeProblem()).isNull();

        TaskCardView other = work(43L, TaskCardState.SUCCEEDED, null);
        when(taskCards.cards(USER, CONVERSATION)).thenReturn(new TaskCardsView(List.of(answered, other), null, List.of(), List.of()));
        assertThat(actions.observe(USER, CONVERSATION, CONVERSATION_PUBLIC, trail).askResumeProblem()).isEqualTo("new-work:1");

        TaskCardView running = work(42L, TaskCardState.RUNNING, AskState.ANSWERED);
        when(taskCards.cards(USER, CONVERSATION)).thenReturn(new TaskCardsView(List.of(running), null, List.of(), List.of()));
        assertThat(actions.observe(USER, CONVERSATION, CONVERSATION_PUBLIC, trail).askResumeProblem()).isEqualTo("work:RUNNING");
    }


    @Test
    @DisplayName("실행하지 못한 승인 준비는 이 차례가 새로 띄운 기다리는 줄 하나만 평가 준비 서비스로 닫고 앞 차례의 줄은 고르지 않는다")
    void closesOnlyThisTurnsApproval() {
        ConnectorAction earlier = row(ActionStatus.PENDING, null);
        ConnectorAction current = row(ActionStatus.PENDING, null);
        when(connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(CONVERSATION, 7L, ActionStatus.PENDING)).thenReturn(List.of(earlier, current));

        assertThat(run(new EvalAction(EvalActionType.APPROVAL_UNEXECUTED, null, null, null, null))).isEqualTo("이 차례가 띄운 승인 카드가 하나가 아니라 2장이에요");
        trail.beforeTurn(Set.of(earlier.publicId()));
        assertThat(run(new EvalAction(EvalActionType.APPROVAL_UNEXECUTED, null, null, null, null))).isNull();

        verify(approvals).closeUnexecutedForEvaluation(USER, current.publicId());
        verify(approvals, never()).closeUnexecutedForEvaluation(USER, earlier.publicId());
    }


    @Test
    @DisplayName("「닫기」 는 확인하지 않은 실행하지 못한 승인 하나에 확인 서비스를 부르고, 사람이 거절한 줄은 고르지 않으며 판정이 그 줄의 확인을 본다")
    void acknowledgesUnexecutedApproval() {
        ConnectorAction declined = row(ActionStatus.REJECTED, null);
        ConnectorAction unexecuted = row(ActionStatus.REJECTED, ConnectorAction.NOT_EXECUTABLE);
        when(connectorActions.findByConversationIdAndUserIdAndStatusAndAcknowledgedAtIsNullOrderByIdAsc(CONVERSATION, 7L, ActionStatus.REJECTED))
            .thenReturn(List.of(declined, unexecuted));
        ConnectorAction acknowledged = row(ActionStatus.REJECTED, ConnectorAction.NOT_EXECUTABLE);
        when(acknowledged.acknowledgedAt()).thenReturn(Instant.EPOCH);
        when(connectorActions.findByPublicId(unexecuted.publicId())).thenReturn(Optional.of(acknowledged));

        assertThat(run(new EvalAction(EvalActionType.APPROVAL_CLOSE, null, null, null, null))).isNull();

        verify(approvals).acknowledge(USER, unexecuted.publicId());
        verify(approvals, never()).acknowledge(USER, declined.publicId());
        assertThat(actions.observe(USER, CONVERSATION, CONVERSATION_PUBLIC, trail).approvalAcknowledged()).isTrue();
    }


    @Test
    @DisplayName("서버가 동작을 거절하면 예외를 올리지 않고 오류 코드를 담은 까닭을 돌려준다")
    void namesRejectedAction() {
        ConnectorAction unexecuted = row(ActionStatus.REJECTED, ConnectorAction.NOT_EXECUTABLE);
        when(connectorActions.findByConversationIdAndUserIdAndStatusAndAcknowledgedAtIsNullOrderByIdAsc(eq(CONVERSATION), eq(7L), eq(ActionStatus.REJECTED)))
            .thenReturn(List.of(unexecuted));
        when(approvals.acknowledge(USER, unexecuted.publicId())).thenThrow(new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, "not pending"));

        assertThat(run(new EvalAction(EvalActionType.APPROVAL_CLOSE, null, null, null, null))).isEqualTo("서버가 거절했어요 CONNECTOR_ACTION_NOT_PENDING");
        assertThat(actions.observe(USER, CONVERSATION, CONVERSATION_PUBLIC, trail).approvalAcknowledged()).isFalse();
    }


    private String run(EvalAction action) {
        return actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, action, trail);
    }


    private static ConfirmCard card(UUID followUp, ConfirmCardState state) {
        return new ConfirmCard(followUp, 88L, state, "우산 챙기기", null);
    }


    private void openQuestion(List<AskContent.Option> options) {
        AskContent.Question question = new AskContent.Question("장소", "어디로 갈까요?", "계획이 달라져요", false, options, "가까워요");
        TaskCardView work = mock(TaskCardView.class);
        when(work.workId()).thenReturn(42L);
        when(work.asks()).thenReturn(List.of(new WorkAskView(15L, null, List.of(question), AskState.OPEN, null, null, Instant.EPOCH)));
        when(taskCards.cards(USER, CONVERSATION)).thenReturn(new TaskCardsView(List.of(work), null, List.of(), List.of()));
    }


    private static TaskCardView work(Long workId, TaskCardState state, AskState askState) {
        TaskCardView work = mock(TaskCardView.class);
        when(work.workId()).thenReturn(workId);
        when(work.state()).thenReturn(state);
        when(work.asks()).thenReturn(askState == null ? List.of()
            : List.of(new WorkAskView(15L, null, List.of(), askState, null, List.of(List.of("바다")), Instant.EPOCH)));
        return work;
    }


    private static ConnectorAction row(ActionStatus status, String errorCode) {
        ConnectorAction row = mock(ConnectorAction.class);
        when(row.publicId()).thenReturn(UUID.randomUUID());
        when(row.status()).thenReturn(status);
        when(row.errorCode()).thenReturn(errorCode);
        return row;
    }
}
