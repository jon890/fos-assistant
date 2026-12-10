package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.PendingTurn;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 성공으로 끝났는데 답 글이 빈 turn 을 같은 세션에 한 번 다시 묻는다(answer-quality 스펙 REQ21, DECISION46부터 DECISION50).
 *
 * <p>다시 묻기는 사람이 연 turn 에서만 한 번 돈다. 같은 실행 줄에 이어 붙고 대화에는 메시지를 남기지 않는다. 다시 물어도 비면 실행을
 * {@link ErrorCode#EMPTY_ANSWER} 로 실패시키고, 화면은 질문 아래 「다시 시도」 를 보인다. 예약 작업과 먼저 살펴보기는 지금 경로를 따른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class EmptyAnswerRetry {

    /** 다시 묻는 run 에 보내는 글이다. 이미 실행한 동작이 되풀이되지 않게 도구를 다시 부르지 말라고 함께 적는다. */
    static final String ASK_AGAIN_INPUT = "방금 한 일을 사용자에게 답해 줘. 같은 도구를 다시 부르지 말고, 지금까지 한 일과 그 결과를 글로 답한다. "
        + "도구가 거절됐거나 실패했으면 그 사실과 사용자가 다음에 할 수 있는 일을 알려 준다.";

    /** 다시 묻는 run 의 시작 사건에 적는 글이다. 실행 기록에서 다시 물은 turn 을 센다. */
    static final String EVENT_DETAIL = "EMPTY_ANSWER_RETRY";

    private final ChatRunEvents chatRunEvents;
    private final TurnCancellation turns;
    private final ExecutionRecorder executions;


    /**
     * 첫 run 의 결과를 받아 필요하면 한 번 다시 묻고 마지막 결과를 돌려준다. 다시 물은 결과는 두 run 의 사용량을 더한 것이다.
     *
     * @param onEvent 화면으로 흘릴 곳. 한 번에 받는 경로면 null 이다
     * @throws ApiException 다시 물어도 답이 비었다. 실행은 {@link ErrorCode#EMPTY_ANSWER} 로 실패로 남는다
     */
    RunResult settle(TurnHandle handle, PendingTurn pending, ModelChoice choice, RunResult first, Consumer<ChatEvent> onEvent) {
        if (!asksAgain(pending.intent(), first) || turns.isStopConfirmed(handle)) {
            return first;
        }
        log.info("empty answer, asking once more executionId={}", pending.execution().id());
        RunCommand command = pending.command();
        String session = first.sessionId() == null || first.sessionId().isBlank() ? command.sessionId() : first.sessionId();
        PendingTurn again = new PendingTurn(
            pending.user(), pending.conversation(), pending.agent(),
            new RunCommand(command.target(), ASK_AGAIN_INPUT, command.instructions(), session, command.provider(),
                command.model(), command.reasoningEffort()),
            pending.execution(), pending.counter(), pending.streamed(), pending.intent(), pending.onEvent());
        String runId = null;
        RunResult second;
        try {
            runId = chatRunEvents.submitAgain(again);
            chatRunEvents.relay(again, runId, handle, onEvent);
            second = chatRunEvents.awaitCompletion(again, runId);
        } finally {
            turns.untrackRun(pending.execution().id(), runId);
        }
        RunResult merged = merge(first, second);
        if (turns.isStopConfirmed(handle) || !merged.succeeded() || !isEmpty(merged)) {
            return merged;
        }
        executions.fail(pending.execution(), pending.agent(), merged, choice, ErrorCode.EMPTY_ANSWER.name());
        chatRunEvents.append(pending, ExecutionEventType.RUN_FAILED, ErrorCode.EMPTY_ANSWER.name());
        throw new ApiException(ErrorCode.EMPTY_ANSWER, "the agent finished twice without an answer");
    }


    /** 사람이 연 turn 이 성공했는데 답 글이 비었거나 공백뿐인가. */
    static boolean asksAgain(TurnIntent intent, RunResult result) {
        return result.outcome() == RunOutcome.SUCCEEDED && isEmpty(result) && !TurnIntent.unattended(intent);
    }


    private static boolean isEmpty(RunResult result) {
        return result.output() == null || result.output().isBlank();
    }


    /** 답과 상태는 다시 물은 run 의 것이고, 사용량은 두 run 을 더한다. 끼워 넣지 못한 글은 나중 run 의 것이 없으면 첫 run 의 것을 둔다. */
    static RunResult merge(RunResult first, RunResult second) {
        String pendingSteer = second.pendingSteer() != null ? second.pendingSteer() : first.pendingSteer();
        return new RunResult(
            second.runId(),
            second.sessionId() == null || second.sessionId().isBlank() ? first.sessionId() : second.sessionId(),
            second.outcome(),
            second.statusLabel(),
            second.output(),
            second.model(),
            second.provider(),
            second.error(),
            add(first.usage(), second.usage()),
            second.runtime() != null ? second.runtime() : first.runtime(),
            pendingSteer,
            first.pendingSteerKnown() && second.pendingSteerKnown(),
            second.providerBlocked(),
            first.sessionLost() || second.sessionLost());
    }


    private static TokenUsage add(TokenUsage a, TokenUsage b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return new TokenUsage(
            add(a.inputTokens(), b.inputTokens()),
            add(a.cachedInputTokens(), b.cachedInputTokens()),
            add(a.outputTokens(), b.outputTokens()),
            add(a.totalTokens(), b.totalTokens()));
    }


    private static Long add(Long a, Long b) {
        if (a == null) {
            return b;
        }
        return b == null ? a : a + b;
    }
}
