package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.PendingTurn;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.dto.SequenceCounter;
import com.bifos.assistant.deploy.application.DeployIntakeTestSupport;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.application.ExecutionEventRecorder;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LiveRunEvents;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.application.port.ConnectorToolNames;
import com.bifos.assistant.usage.execution.application.port.ExecutionConnectorCalls;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.dto.OpenableConversationLabel;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;

/** 대화 turn 이 막힌 도구 사건을 화면에 막힘 표시로 흘리는지 본다. */
class ChatRunEventsBlockedToolTest {

    private final AgentRuntimes runtimes = mock(AgentRuntimes.class, RETURNS_DEEP_STUBS);
    private final BrowserToolSites sites = new BrowserToolSites();
    private final ConversationAccess conversations = mock(ConversationAccess.class);
    private final LostRunRelease release = mock(LostRunRelease.class);
    private final ExecutionRecorder executions = mock(ExecutionRecorder.class);
    private final TurnCancellation turns = mock(TurnCancellation.class);
    private final BackgroundTasks background = mock(BackgroundTasks.class);
    private final TurnSteers steers = mock(TurnSteers.class);
    @SuppressWarnings("unchecked")
    private final ChatRunEvents events = new ChatRunEvents(
        mock(AgentConnectorBindings.class),
        mock(ExecutionConnectorCalls.class),
        mock(ConnectorToolNames.class),
        runtimes,
        sites,
        conversations,
        release,
        (LiveProperties<HermesProperties>)mock(LiveProperties.class),
        executions,
        mock(ExecutionEventRecorder.class),
        mock(LiveRunEvents.class),
        mock(ExecutionEventRepository.class),
        turns,
        mock(UserExecutionLimiter.class),
        background,
        DeployIntakeTestSupport.receiving(),
        mock(TurnResponseTimes.class),
        steers);


    @Test
    @DisplayName("제출 준비 중 취소되면 실행을 보내지 않고 제출 시각도 기록하지 않는다")
    void stopsDuringPreparation() {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(17L);
        PendingTurn pending = new PendingTurn(null, null, null, null, execution, new SequenceCounter(), new StringBuilder(), null, null);
        doAnswer(call -> {
            when(turns.shouldStopBeforeSubmit(17L)).thenReturn(true);
            return null;
        }).when(release).beforeSubmit(null);

        assertThat(events.submit(pending)).isNull();
        verify(executions, never()).markSubmitted(execution);
    }


    @Test
    @DisplayName("Hermes 에 보내기 전의 저장이 실패하면 실행을 실패로 닫고 원래 오류를 올린다. 닫는 저장도 실패하면 그 까닭을 원래 오류에 붙인다")
    void closesExecutionWhenSaveFailsBeforeSubmission() {
        PendingTurn pending = running();
        RuntimeException lost = new DataAccessResourceFailureException("제출 시각을 저장할 수 없다");
        RuntimeException stillLost = new DataAccessResourceFailureException("실패도 저장할 수 없다");
        doThrow(lost).when(executions).markSubmitted(pending.execution());
        when(executions.fail(pending.execution(), "INTERNAL_ERROR")).thenReturn(pending.execution()).thenThrow(stillLost);

        assertThatThrownBy(() -> events.submit(pending)).isSameAs(lost).hasNoSuppressedExceptions();
        verify(executions).fail(pending.execution(), "INTERNAL_ERROR");

        assertThatThrownBy(() -> events.submit(pending)).isSameAs(lost).hasSuppressedException(stillLost);
        verifyNoInteractions(runtimes);
    }


    @Test
    @DisplayName("제출 시각을 저장한 뒤 보내기 전에 막혀도 보내지 않은 실행에 제출 시각을 남기지 않는다")
    void clearsSubmittedTimeWhenNotSent() {
        AgentExecution execution = AgentExecution.builder().status(ExecutionStatus.RUNNING).build();
        PendingTurn pending = new PendingTurn(null, null, null, mock(RunCommand.class), execution, new SequenceCounter(), new StringBuilder(), null, null);
        doAnswer(call -> {
            execution.markSubmitted(Instant.EPOCH);
            return null;
        }).when(executions).markSubmitted(execution);
        doThrow(new DataAccessResourceFailureException("관측 상태를 저장할 수 없다")).when(executions).beginEventObservation(execution);
        List<Instant> closedWith = new ArrayList<>();
        when(executions.fail(execution, "INTERNAL_ERROR")).thenAnswer(call -> {
            closedWith.add(execution.submittedAt());
            return execution;
        });

        assertThatThrownBy(() -> events.submit(pending)).isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(closedWith).containsExactly((Instant)null);
    }


    @Test
    @DisplayName("Hermes 가 받은 뒤의 저장이 실패하면 원격 실행이 돌 수 있어 실패로 닫지 않는다")
    void leavesSubmittedExecutionOpen() {
        PendingTurn pending = running();
        when(runtimes.of(any()).submit(any())).thenReturn("run-1");
        doThrow(new DataAccessResourceFailureException("실행 번호를 저장할 수 없다")).when(executions).attachRunId(pending.execution(), "run-1");

        assertThatThrownBy(() -> events.submit(pending)).isInstanceOf(DataAccessResourceFailureException.class);

        verify(executions, never()).fail(any(), any());
    }


    private static PendingTurn running() {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(17L);
        when(execution.status()).thenReturn(ExecutionStatus.RUNNING);
        return new PendingTurn(null, null, null, mock(RunCommand.class), execution, new SequenceCounter(), new StringBuilder(), null, null);
    }


    @Test
    @DisplayName("예약 작업 turn 의 답 조각은 끝의 알림용 요약 줄을 화면으로 흘리지 않고, 그 밖의 글은 이어 붙이면 그대로다")
    void scheduledStreamHoldsNoticeLine() {
        PendingTurn pending = new PendingTurn(null, null, null, null, mock(AgentExecution.class), new SequenceCounter(),
            new StringBuilder(), new TurnIntent.Scheduled("시작"), null);
        List<ChatEvent> sent = new ArrayList<>();

        for (String piece : List.of("새 공고를 ", "정리했어요.\n\n<", "noti", "ce>공고 3건</notice>")) {
            events.forward(pending, delta(piece), sent::add);
        }

        assertThat(sent).extracting(ChatEvent::text).containsExactly("새 공고를 ", "정리했어요.\n\n");
        assertThat(pending.streamed()).as("저장할 때 떼도록 받은 글은 모두 남긴다").hasToString("새 공고를 정리했어요.\n\n<notice>공고 3건</notice>");
    }


    @Test
    @DisplayName("예약 작업 turn 이라도 <notice 로 시작하지 않는 것으로 드러난 끝 줄은 보류를 풀어 흘린다")
    void scheduledStreamReleasesNonNoticeLine() {
        PendingTurn pending = new PendingTurn(null, null, null, null, mock(AgentExecution.class), new SequenceCounter(),
            new StringBuilder(), new TurnIntent.Scheduled("시작"), null);
        List<ChatEvent> sent = new ArrayList<>();

        events.forward(pending, delta("<no"), sent::add);
        events.forward(pending, delta("te> 메모"), sent::add);

        assertThat(sent).extracting(ChatEvent::text).containsExactly("<note> 메모");
    }


    @Test
    @DisplayName("맡긴 일의 결과를 전하는 답과 사용자가 물은 질문의 답도 알림용 요약 줄을 흘리지 않고, 코드 블록 안의 예시는 흘린다")
    void everyStreamHoldsNoticeLine() {
        for (TurnIntent intent : List.of(new TurnIntent.DelegationResults(null, false, List.of(), false), new TurnIntent.Fresh())) {
            PendingTurn pending = new PendingTurn(null, null, null, null, mock(AgentExecution.class), new SequenceCounter(),
                new StringBuilder(), intent, null);
            List<ChatEvent> sent = new ArrayList<>();

            for (String piece : List.of("```\n<notice>예시</notice>\n```\n", "정리했어요.\n<not", "ice>공고 3건</notice>")) {
                events.forward(pending, delta(piece), sent::add);
            }

            assertThat(sent).extracting(ChatEvent::text).containsExactly("```\n<notice>예시</notice>\n```\n", "정리했어요.\n");
        }
    }


    @Test
    @DisplayName("흘린 글이 중간 안내로 옮겨지면 화면에 보내지 않은 요약 줄을 뺀 길이만 지우게 한다")
    void interimCutsOnlyShownLength() {
        PendingTurn pending = new PendingTurn(null, null, null, null, mock(AgentExecution.class), new SequenceCounter(),
            new StringBuilder(), new TurnIntent.Fresh(), null);
        List<ChatEvent> sent = new ArrayList<>();
        String moved = "안내\n<notice>요약</notice>";

        events.forward(pending, delta("앞 답\n"), sent::add);
        events.forward(pending, delta(moved), sent::add);
        events.forward(pending, new RunEvent(RunEventKind.MESSAGE_INTERIM, "안내", null, null, null, null, null, null, null, null, null,
            null, null, null, true, moved.length(), "1"), sent::add);

        assertThat(sent.getLast().streamedPrefixLength()).isEqualTo("안내\n".length());
        assertThat(pending.streamed()).hasToString("앞 답\n");
    }


    private static RunEvent delta(String text) {
        return new RunEvent(RunEventKind.MESSAGE_DELTA, text, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null);
    }


    @Test
    @DisplayName("스트림으로 받은 사건과 스트림이 끝난 것을 끼우기에도 넘겨 도구가 도는 중인지 알게 한다")
    void relaysEventsToSteers() {
        PendingTurn pending = new PendingTurn(null, null, mock(Agent.class), mock(RunCommand.class), mock(AgentExecution.class), new SequenceCounter(),
            new StringBuilder(), null, null);
        TurnHandle handle = mock(TurnHandle.class);
        when(handle.cancelled()).thenReturn(new AtomicBoolean());
        AgentRuntime runtime = mock(AgentRuntime.class);
        when(runtimes.of(any())).thenReturn(runtime);
        RunEvent received = delta("답");
        doAnswer(call -> {
            ((Runnable)call.getArgument(1)).run();
            return null;
        }).when(background).start(any(), any());
        doAnswer(call -> {
            call.<Consumer<RunEvent>>getArgument(2).accept(received);
            return null;
        }).when(runtime).openEvents(any(), any(), any(), any(), any());

        events.relay(pending, "run-1", handle, sent -> {
        });

        InOrder order = inOrder(steers);
        order.verify(steers).observed(handle, received);
        order.verify(steers).observationEnded(handle);
    }


    @Test
    @DisplayName("막힌 도구의 끝 사건은 실패 표시와 함께 code 가 blocked 인 도구 사건으로 흘리고 시작 사건에는 붙이지 않는다")
    void forwardsBlockedCompletionWithCode() {
        PendingTurn pending = new PendingTurn(null, null, null, null, mock(AgentExecution.class), new SequenceCounter(),
            new StringBuilder(), null, null);
        List<ChatEvent> sent = new ArrayList<>();

        events.forward(pending, RunEvent.blockedTool(RunEventKind.TOOL_STARTED, "mcp_naver_shopping_prepare_checkout", "call-1", "연결 상태가 맞지 않아 막았다"),
            sent::add);
        events.forward(pending, RunEvent.blockedTool(RunEventKind.TOOL_COMPLETED, "mcp_naver_shopping_prepare_checkout", "call-1", "연결 상태가 맞지 않아 막았다"),
            sent::add);

        assertThat(sent).extracting(ChatEvent::phase).containsExactly(ChatEvent.STARTED, ChatEvent.COMPLETED);
        assertThat(sent.get(0).code()).isNull();
        assertThat(sent.get(1).code()).isEqualTo(ChatEvent.BLOCKED);
        assertThat(sent.get(1).failed()).isTrue();
    }


    @Test
    @DisplayName("사람이 브라우저를 쥐어 기다리는 browser_turn_wait 끝 사건은 적힌 글과 함께 detailKind 가 browser_human 이고, 적힌 것이 없는 도구 사건은 비어 있다")
    void forwardsBrowserWaitKind() {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(7L);
        PendingTurn pending = new PendingTurn(null, null, null, null, execution, new SequenceCounter(), new StringBuilder(), null, null);
        sites.record(7L, "call-wait", "먼저 뜬 카드를 마치시면 이어 할게요", BrowserToolSites.HUMAN);
        List<ChatEvent> sent = new ArrayList<>();

        events.forward(pending, sites.withSite(7L, completed("mcp__fos__browser_turn_wait", "call-wait")), sent::add);
        events.forward(pending, sites.withSite(7L, completed("mcp__fos__browser_page_read", "call-read")), sent::add);

        assertThat(sent).extracting(ChatEvent::detailKind).containsExactly(BrowserToolSites.HUMAN, null);
        assertThat(sent.get(0).detail()).isEqualTo("먼저 뜬 카드를 마치시면 이어 할게요");
    }


    @Test
    @DisplayName("다른 작업이 붙잡은 화면을 기다리는 끝 사건은 detailKind 가 browser_held 이고 요청자가 열 수 있는 대화만 공개 번호로 담는다")
    void forwardsHeldConversation() {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(7L);
        when(execution.userId()).thenReturn(3L);
        UUID publicId = UUID.randomUUID();
        when(conversations.openableLabel(3L, 40L)).thenReturn(Optional.of(new OpenableConversationLabel(publicId, "합성 제목")));
        when(conversations.openableLabel(3L, 41L)).thenReturn(Optional.empty());
        UUID untitled = UUID.randomUUID();
        when(conversations.openableLabel(3L, 42L)).thenReturn(Optional.of(new OpenableConversationLabel(untitled, null)));
        PendingTurn pending = new PendingTurn(null, null, null, null, execution, new SequenceCounter(), new StringBuilder(), null, null);
        sites.record(7L, "call-own", "다른 작업이 확인을 기다리고 있어요", BrowserToolSites.HELD, 40L);
        sites.record(7L, "call-hidden", "다른 작업이 확인을 기다리고 있어요", BrowserToolSites.HELD, 41L);
        sites.record(7L, "call-untitled", "다른 작업이 확인을 기다리고 있어요", BrowserToolSites.HELD, 42L);
        sites.record(7L, "call-human", "먼저 뜬 카드를 마치시면 이어 할게요", BrowserToolSites.HUMAN, 40L);
        List<ChatEvent> sent = new ArrayList<>();

        events.forward(pending, sites.withSite(7L, completed("mcp__fos__browser_turn_wait", "call-own")), sent::add);
        events.forward(pending, sites.withSite(7L, completed("mcp__fos__browser_turn_wait", "call-hidden")), sent::add);
        events.forward(pending, sites.withSite(7L, completed("mcp__fos__browser_turn_wait", "call-untitled")), sent::add);
        events.forward(pending, sites.withSite(7L, completed("mcp__fos__browser_turn_wait", "call-human")), sent::add);

        assertThat(sent).extracting(ChatEvent::detailKind).containsExactly(BrowserToolSites.HELD, BrowserToolSites.HELD, BrowserToolSites.HELD, BrowserToolSites.HUMAN);
        assertThat(sent).extracting(ChatEvent::detailConversationId).containsExactly(publicId, null, untitled, null);
        assertThat(sent).extracting(ChatEvent::detailConversationTitle).containsExactly("합성 제목", null, null, null);
        verify(conversations).openableLabel(3L, 40L);

        // 다른 실행의 같은 호출 번호에는 이전 자리의 이름과 링크가 오지 않는다.
        when(execution.id()).thenReturn(8L);
        events.forward(pending, sites.withSite(8L, completed("mcp__fos__browser_turn_wait", "call-own")), sent::add);
        assertThat(sent.getLast().detailConversationId()).isNull();
        assertThat(sent.getLast().detailConversationTitle()).isNull();
    }


    private static RunEvent completed(String toolName, String toolCallId) {
        return new RunEvent(RunEventKind.TOOL_COMPLETED, null, toolName, null, 10L, false, null, null, null, null, null, null, null, null,
            null, null, null, toolCallId);
    }
}
