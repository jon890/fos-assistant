package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.chat.conversation.application.service.FirstRequests;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Followed;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.UnreadablePendingMessagesException;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 카드를 띄운 실행에서 사용자가 쓴 글을 모으는 길이다. */
class ContinuedRunsTest {

    private static final Long DAD = 7L;
    private static final Long ROOM = 40L;
    private static final Instant OPENED = Instant.parse("2026-12-03T00:00:00Z");
    private static final Instant CLOSED = OPENED.plusSeconds(60);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ExecutionQuestions executionQuestions = mock(ExecutionQuestions.class);
    private final TurnQuestions questions = mock(TurnQuestions.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final TypedMessages typed = mock(TypedMessages.class);
    private final PendingMessageStore pending = mock(PendingMessageStore.class);
    private final FirstRequests origins = new FirstRequests(executionQuestions, messages, executions);
    private final ContinuedRuns runs = new ContinuedRuns(origins, executionQuestions, messages, executions, questions, typed, pending);


    private void run(Long id, Long root, Long userId, Long... before) {
        AgentExecution run = mock(AgentExecution.class);
        when(run.id()).thenReturn(id);
        when(run.treeRootId()).thenReturn(root);
        when(run.userId()).thenReturn(userId);
        when(executions.findById(id)).thenReturn(Optional.of(run));
        if (before.length == 1) {
            when(run.questionMessageId()).thenReturn(null);
            when(executionQuestions.continuedFrom(id)).thenReturn(Optional.of(before[0]));
            return;
        }
        // 사용자가 보낸 글이 연 실행이다. 카드 글이면 앞 실행들이 그 글에 적혀 있다
        ChatMessage message = mock(ChatMessage.class);
        when(message.continuedExecutionIds()).thenReturn(Set.of(before));
        when(run.questionMessageId()).thenReturn(id);
        when(messages.findById(id)).thenReturn(Optional.of(message));
    }


    private List<String> requests(Long executionId) {
        return runs.requests(executionId, DAD, ROOM, OPENED, CLOSED);
    }


    private ChatMessage said(Long id, Long conversationId, Instant at, String text) {
        ChatMessage message = mock(ChatMessage.class);
        when(message.id()).thenReturn(id);
        when(message.conversationId()).thenReturn(conversationId);
        when(message.senderUserId()).thenReturn(DAD);
        when(message.createdAt()).thenReturn(at);
        when(message.typed()).thenReturn(List.of(text));
        when(messages.findById(id)).thenReturn(Optional.of(message));
        return message;
    }


    @Test
    @DisplayName("처음 글 뒤로 카드를 닫을 때까지 사용자가 쓴 글을 보낸 순서로 함께 주고, 닫은 뒤의 글은 넣지 않는다")
    void collectsMessagesUntilClosed() {
        run(1L, 1L, DAD);
        ChatMessage first = said(31L, ROOM, OPENED.minusSeconds(60), "Gmail 연결해 줘");
        ChatMessage added = said(32L, ROOM, OPENED.plusSeconds(5), "이번 주 청구서 찾아 줘");
        ChatMessage late = said(33L, ROOM, CLOSED.plusSeconds(1), "오늘 날씨는?");
        when(executionQuestions.messageIdOf(1L)).thenReturn(Optional.of(31L));
        when(questions.saidByUser(1L, DAD)).thenReturn(Optional.of("Gmail 연결해 줘"));
        when(typed.since(DAD, ROOM, OPENED.minusSeconds(60))).thenReturn(List.of(first, added, late));

        assertThat(requests(1L)).containsExactly("Gmail 연결해 줘", "이번 주 청구서 찾아 줘");
        assertThat(runs.requests(1L, DAD, ROOM, OPENED, null)).as("지금 닫는 중이면 지금까지의 글이다").hasSize(3);
    }


    @Test
    @DisplayName("처음 글이 다른 대화에 있으면 그 글과 카드가 열린 뒤 이 대화에 쓴 글만 준다")
    void requestFromAnotherConversation() {
        run(1L, 1L, DAD);
        said(31L, 99L, OPENED.minusSeconds(600), "메일 정리해 줘");
        ChatMessage added = said(32L, ROOM, OPENED.plusSeconds(5), "청구서부터 봐 줘");
        when(executionQuestions.messageIdOf(1L)).thenReturn(Optional.of(31L));
        when(questions.saidByUser(1L, DAD)).thenReturn(Optional.of("메일 정리해 줘"));
        when(typed.since(DAD, ROOM, OPENED)).thenReturn(List.of(added));

        assertThat(requests(1L)).containsExactly("메일 정리해 줘", "청구서부터 봐 줘");
    }


    @Test
    @DisplayName("맡긴 실행이 띄운 카드이고 앞서 다른 카드로 이어 간 답이어도, 거슬러 올라가 사용자가 처음 보낸 글을 찾는다")
    void followsDelegationAndContinuations() {
        run(1L, 1L, DAD);
        run(2L, 2L, DAD, 1L);
        run(3L, 2L, DAD);
        when(questions.saidByUser(1L, DAD)).thenReturn(Optional.of("메일 연결하고 정리해 줘"));

        assertThat(requests(3L)).containsExactly("메일 연결하고 정리해 줘");
    }


    @Test
    @DisplayName("부탁한 글의 시각은 카드를 마친 뒤 이어 간 실행이면 처음 부탁까지 거슬러 찾고, 카드에서 그만둔 일이면 거슬러 가지 않는다")
    void asksWhenWorkWasRequested() {
        run(1L, 1L, DAD);
        run(2L, 2L, DAD, 1L);
        run(3L, 3L, DAD, 2L);
        said(31L, ROOM, OPENED, "구매하기는 내가 누를게");
        when(executionQuestions.messageIdOf(1L)).thenReturn(Optional.of(31L));

        assertThat(origins.askedBy(3L, DAD, ROOM).map(ChatMessage::createdAt)).contains(OPENED);
        assertThat(origins.askedBy(3L, DAD, 99L).map(ChatMessage::createdAt)).as("다른 대화의 글").isEmpty();

        when(executionQuestions.stopped(2L)).thenReturn(true);
        assertThat(origins.askedBy(2L, DAD, ROOM).map(ChatMessage::createdAt)).as("그만둔 뒤의 마무리 답").isEmpty();
        assertThat(origins.askedBy(3L, DAD, ROOM).map(ChatMessage::createdAt)).as("그만둔 일을 이어 간 실행").isEmpty();
    }


    @Test
    @DisplayName("처음 부탁을 하나로 정하지 못하면 지금 실행을 연 글의 시각을 준다")
    void asksCurrentQuestionWhenFirstIsUnclear() {
        run(1L, 1L, DAD);
        run(2L, 2L, DAD);
        run(3L, 3L, DAD, 1L, 2L);
        said(33L, ROOM, CLOSED, "이어서 해 줘");
        when(executionQuestions.messageIdOf(3L)).thenReturn(Optional.of(33L));

        assertThat(origins.askedBy(3L, DAD, ROOM).map(ChatMessage::createdAt)).contains(CLOSED);
    }


    @Test
    @DisplayName("다른 사용자의 실행이거나 앞 실행이 여럿이거나 서로 맴돌면 처음 글을 정하지 않는다")
    void doesNotGuess() {
        run(1L, 1L, 8L);
        run(2L, 2L, DAD, 1L);
        run(3L, 3L, DAD, 1L, 2L);
        run(4L, 4L, DAD, 5L);
        run(5L, 5L, DAD, 4L);

        assertThat(requests(2L)).isEmpty();
        assertThat(requests(3L)).isEmpty();
        assertThat(requests(4L)).isEmpty();
        assertThat(requests(null)).isEmpty();
    }


    @Test
    @DisplayName("다음 차례를 기다리는 글 가운데 사용자가 직접 쓴 것만 보낸 순서로 준다. 카드가 만든 글은 넣지 않는다")
    void waitingKeepsOnlyTyped() {
        when(pending.read(ROOM)).thenReturn(new PendingMessages(false, List.of(
            waiting(1L, "어디까지 했어?", TextSource.PERSON, Followed.NONE),
            waiting(2L, "카드 글", TextSource.CARD, Followed.NONE),
            waiting(4L, "그만해", TextSource.PERSON, Followed.NONE))));

        assertThat(runs.waiting(ROOM)).containsExactly("어디까지 했어?", "그만해");
    }


    @Test
    @DisplayName("대기 줄이 깨져 읽지 못해도 이어 가기를 막지 않고 기다리는 글이 없는 것으로 본다")
    void unreadableWaitingIsEmpty() {
        when(pending.read(ROOM)).thenThrow(new UnreadablePendingMessagesException("broken"));

        assertThat(runs.waiting(ROOM)).isEmpty();
    }


    private static PendingMessage waiting(Long id, String text, TextSource source, Followed followed) {
        return new PendingMessage(id, text, OPENED, null, false, null, null, null, null, null, PlanEdit.NONE, false, false, source, null, false, followed);
    }


    private AgentExecution answered(Long id, Long messageId, ExecutionStatus status) {
        AgentExecution run = mock(AgentExecution.class);
        when(run.id()).thenReturn(id);
        when(run.questionMessageId()).thenReturn(messageId);
        when(run.status()).thenReturn(status);
        return run;
    }


    @Test
    @DisplayName("사용자가 답을 멈춘 글에는 멈췄다고 적는다. 함께 넘어온 글과 멈춘 답에 끼워 넣은 글도 같고, 다시 시도해 답을 받은 글에는 적지 않는다")
    void marksStoppedMessages() {
        run(1L, 1L, DAD);
        ChatMessage first = said(31L, ROOM, OPENED.minusSeconds(60), "메일함 정리해 줘");
        ChatMessage stopped = said(32L, ROOM, OPENED.plusSeconds(1), "항공권 찾아 줘");
        ChatMessage carried = said(33L, ROOM, OPENED.plusSeconds(2), "숙소도");
        ChatMessage steered = said(34L, ROOM, OPENED.plusSeconds(3), "창가로");
        ChatMessage retried = said(35L, ROOM, OPENED.plusSeconds(4), "날씨 알려 줘");
        when(steered.steerExecutionId()).thenReturn(12L);
        List<AgentExecution> runsOfLater = List.of(answered(12L, 32L, ExecutionStatus.CANCELLED),
            answered(13L, 35L, ExecutionStatus.CANCELLED), answered(14L, 35L, ExecutionStatus.SUCCEEDED));
        when(executions.findByConversationIdAndQuestionMessageIdIn(ROOM, List.of(32L, 33L, 34L, 35L))).thenReturn(runsOfLater);
        when(executions.findById(12L)).thenReturn(Optional.of(runsOfLater.getFirst()));
        when(executionQuestions.carriedInto(List.of(12L))).thenReturn(List.of(33L));
        when(executionQuestions.messageIdOf(1L)).thenReturn(Optional.of(31L));
        when(questions.saidByUser(1L, DAD)).thenReturn(Optional.of("메일함 정리해 줘"));
        when(typed.since(DAD, ROOM, OPENED.minusSeconds(60))).thenReturn(List.of(first, stopped, carried, steered, retried));

        assertThat(runs.requestsWithStops(1L, DAD, ROOM, OPENED)).containsExactly("메일함 정리해 줘", ContinuedRuns.STOPPED + " 항공권 찾아 줘", ContinuedRuns.STOPPED + " 숙소도",
            ContinuedRuns.STOPPED + " 창가로", "날씨 알려 줘");
        assertThat(runs.requests(1L, DAD, ROOM, OPENED, null)).as("표시를 설명하는 지시문이 없는 연결 카드에는 붙이지 않는다")
            .containsExactly("메일함 정리해 줘", "항공권 찾아 줘", "숙소도", "창가로", "날씨 알려 줘");
    }


    @Test
    @DisplayName("답이 나오는 중에 「그만해」 로 멈추면 멈춘 답을 부른 글에만 표시하고, 멈추게 한 「그만해」 에는 표시하지 않는다")
    void doesNotMarkStoppingMessage() {
        run(1L, 1L, DAD);
        ChatMessage asked = said(32L, ROOM, OPENED.plusSeconds(1), "어디까지 했어?");
        ChatMessage stop = said(33L, ROOM, OPENED.plusSeconds(2), "그만해");
        when(stop.steerState()).thenReturn(SteerState.STOPPED);
        when(stop.steerExecutionId()).thenReturn(12L);
        AgentExecution cancelled = answered(12L, 32L, ExecutionStatus.CANCELLED);
        when(executions.findByConversationIdAndQuestionMessageIdIn(ROOM, List.of(32L, 33L))).thenReturn(List.of(cancelled));
        when(executions.findById(12L)).thenReturn(Optional.of(cancelled));
        when(typed.since(DAD, ROOM, OPENED)).thenReturn(List.of(asked, stop));

        assertThat(runs.requestsWithStops(1L, DAD, ROOM, OPENED)).containsExactly(ContinuedRuns.STOPPED + " 어디까지 했어?", "그만해");
    }


    @ParameterizedTest(name = "{0}, 넘어간 답 {1}")
    @CsvSource({"RESENT,SUCCEEDED,false", "RESENT,CANCELLED,true", "CARRIED_OVER,SUCCEEDED,false", "CARRIED_OVER,CANCELLED,true"})
    @DisplayName("멈춘 답에 끼워 넣었다가 다음 차례로 넘어간 글은 앞 답이 아니라 넘어간 답을 멈췄을 때만 표시한다")
    void followsRunItMovedTo(SteerState state, ExecutionStatus next, boolean marked) {
        run(1L, 1L, DAD);
        ChatMessage moved = said(33L, ROOM, OPENED.plusSeconds(2), "올해 메일만 정리해");
        ChatMessage opening = said(34L, ROOM, OPENED.plusSeconds(3), "제목도 적어 줘");
        when(moved.steerState()).thenReturn(state);
        when(moved.steerExecutionId()).thenReturn(12L);
        AgentExecution before = answered(12L, 32L, ExecutionStatus.CANCELLED);
        AgentExecution after = answered(13L, 34L, next);
        when(executions.findById(12L)).thenReturn(Optional.of(before));
        when(executions.findByConversationIdAndQuestionMessageIdIn(ROOM, List.of(33L, 34L))).thenReturn(List.of(after));
        when(executionQuestions.carriedInto(List.of(13L))).thenReturn(List.of(33L));
        when(typed.since(DAD, ROOM, OPENED)).thenReturn(List.of(moved, opening));

        String mark = marked ? ContinuedRuns.STOPPED + " " : "";
        assertThat(runs.requestsWithStops(1L, DAD, ROOM, OPENED)).containsExactly(mark + "올해 메일만 정리해", mark + "제목도 적어 줘");
    }


    @Test
    @DisplayName("마지막 글이, 카드를 닫은 뒤 시작한 답이 끝난 뒤에야 중지로 판단된 글일 때만 늦은 중지다")
    void findsLateStop() {
        ChatMessage asked = said(41L, ROOM, CLOSED.plusSeconds(1), "그대로 이어서 해 줘");
        ChatMessage stop = lateStop(42L, 9L, CLOSED.plusSeconds(1));
        ChatMessage again = said(43L, ROOM, CLOSED.plusSeconds(3), "아니다, 해 줘");
        when(typed.since(DAD, ROOM, CLOSED)).thenReturn(List.of(asked, stop), List.of(asked, stop, again), List.of(asked), List.of());

        assertThat(runs.stoppedLate(DAD, ROOM, CLOSED)).isTrue();
        assertThat(runs.stoppedLate(DAD, ROOM, CLOSED)).as("뒤에 다시 쓴 글이 있다").isFalse();
        assertThat(runs.stoppedLate(DAD, ROOM, CLOSED)).as("중지 글이 없다").isFalse();
        assertThat(runs.stoppedLate(DAD, ROOM, CLOSED)).isFalse();
    }


    @Test
    @DisplayName("카드를 닫을 때 이미 돌던 답의 중지는 늦은 중지가 아니다. 닫은 뒤 온 글이 아니라 멈추려던 실행의 시작 시각으로 가른다")
    void lateStopFollowsRunNotQuestion() {
        ChatMessage steered = said(44L, ROOM, CLOSED.plusSeconds(1), "서울로");
        when(steered.steerState()).thenReturn(SteerState.DELIVERED);
        ChatMessage stopBefore = lateStop(45L, 9L, CLOSED.minusSeconds(1));
        ChatMessage stopAfter = lateStop(46L, 10L, CLOSED.plusSeconds(1));
        when(typed.since(DAD, ROOM, CLOSED)).thenReturn(List.of(steered, stopBefore), List.of(steered, stopAfter), List.of(stopAfter));

        assertThat(runs.stoppedLate(DAD, ROOM, CLOSED)).as("닫을 때 돌던 답").isFalse();
        assertThat(runs.stoppedLate(DAD, ROOM, CLOSED)).as("닫은 뒤 시작한 답에 글을 끼운 뒤 멈췄다").isTrue();
        assertThat(runs.stoppedLate(DAD, ROOM, CLOSED)).as("닫은 뒤 시작한 답을 바로 멈췄다").isTrue();
    }


    @Test
    @DisplayName("맡긴 결과를 전하는 답이나 다른 로그인 카드를 이어 간 답처럼 기다리던 일을 안내받지 않은 답을 멈추려 한 글은 늦은 중지가 아니다")
    void lateStopOfUntoldRunIsIgnored() {
        ChatMessage stop = lateStop(47L, 9L, CLOSED.plusSeconds(1));
        when(executionQuestions.wasToldWaiting(9L)).thenReturn(false);
        when(typed.since(DAD, ROOM, CLOSED)).thenReturn(List.of(stop));

        assertThat(runs.stoppedLate(DAD, ROOM, CLOSED)).isFalse();
    }


    @Test
    @DisplayName("연결 준비를 기다리는 동안 다른 답을 멈추려고 쓴 글에는 그렇다고 적는다. 기다리던 일을 안내받은 답이나 카드를 닫을 때 이미 돌던 답을 멈추려 한 글에는 적지 않는다")
    void marksStopOfOtherAnswer() {
        run(1L, 1L, DAD);
        ChatMessage before = lateStop(48L, 9L, CLOSED.minusSeconds(1));
        ChatMessage other = lateStop(49L, 10L, CLOSED.plusSeconds(1));
        ChatMessage told = lateStop(50L, 11L, CLOSED.plusSeconds(1));
        ChatMessage plain = said(51L, ROOM, CLOSED.plusSeconds(3), "서울로 해 줘");
        when(executionQuestions.wasToldWaiting(9L)).thenReturn(false);
        when(executionQuestions.wasToldWaiting(10L)).thenReturn(false);
        when(typed.since(DAD, ROOM, OPENED)).thenReturn(List.of(before, other, told, plain));

        assertThat(runs.requestsAfterWaiting(1L, DAD, ROOM, OPENED, CLOSED))
            .containsExactly("아니 됐어", ContinuedRuns.OTHER_STOP + " 아니 됐어", "아니 됐어", "서울로 해 줘");
    }


    @ParameterizedTest(name = "그때 돌던 답 {0}, 맡긴 일만 그만둠 {1}")
    @CsvSource({"CANCELLED,false", "SUCCEEDED,false", "FAILED,false", "SUCCEEDED,true", "RUNNING,true", "CANCELLED,true"})
    @DisplayName("다른 답을 멈춘 글에는 그 답이 중지와 엇갈려 성공이나 실패로 끝났어도 그렇다고 적고, 맡긴 일만 그만둔 글에는 그 답을 나중에 단추로 멈췄어도 적지 않는다")
    void marksStopByRecordNotRunStatus(ExecutionStatus status, boolean workOnly) {
        run(1L, 1L, DAD);
        ChatMessage stop = lateStop(52L, 10L, CLOSED.plusSeconds(1));
        when(stop.steerState()).thenReturn(SteerState.STOPPED);
        AgentExecution running = executions.findById(10L).orElseThrow();
        when(running.status()).thenReturn(status);
        when(executionQuestions.wasToldWaiting(10L)).thenReturn(false);
        when(executionQuestions.workStopsDuring(List.of(10L))).thenReturn(workOnly ? List.of(52L) : List.of());
        when(typed.since(DAD, ROOM, OPENED)).thenReturn(List.of(stop));

        assertThat(runs.requestsAfterWaiting(1L, DAD, ROOM, OPENED, CLOSED)).containsExactly((workOnly ? "" : ContinuedRuns.OTHER_STOP + " ") + "아니 됐어");
    }


    private ChatMessage lateStop(Long id, Long executionId, Instant startedAt) {
        ChatMessage stop = said(id, ROOM, CLOSED.plusSeconds(2), "아니 됐어");
        when(stop.steerState()).thenReturn(SteerState.ALREADY_DONE);
        when(stop.steerExecutionId()).thenReturn(executionId);
        AgentExecution run = mock(AgentExecution.class);
        when(run.id()).thenReturn(executionId);
        when(run.startedAt()).thenReturn(startedAt);
        when(executionQuestions.wasToldWaiting(executionId)).thenReturn(true);
        when(executions.findById(executionId)).thenReturn(Optional.of(run));
        return stop;
    }
}
