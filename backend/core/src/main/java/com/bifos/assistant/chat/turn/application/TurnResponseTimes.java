package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.dto.PendingTurn;
import com.bifos.assistant.chat.turn.application.dto.Routed;
import com.bifos.assistant.chat.turn.application.dto.TaskStepsGuide;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.OpenWorkSection;
import com.bifos.assistant.chat.turn.domain.AskFormat;
import com.bifos.assistant.context.application.InstructionHeadings;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeLedger;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeRecorder;
import com.bifos.assistant.usage.responsetime.domain.ResponseTimeMode;
import com.bifos.assistant.usage.responsetime.domain.ResponseTiming;
import com.bifos.assistant.usage.responsetime.domain.PrepTimer;
import com.bifos.assistant.usage.responsetime.domain.SentInstructions;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 대화 turn 하나의 응답 시간을 잰다(docs/features/admin/response-time-trends/design.md 의 「PR1에서 대화 실행을 기록한다」, 「준비 시간」).
 *
 * <p>turn 을 시작할 때 {@link #begin} 으로 시작 시각과 준비 시계를 열고, 실행 줄이 생기면 {@link #open} 으로 측정을 연다. 중계 지점은 실행 번호로
 * 첫 표시와 첫 글자 후보를 남기고, {@link #end} 가 남은 후보를 적고 묶음에 넣은 뒤 시계를 닫는다. 첫 표시는 되돌리지 않아 바로 적는다. 첫 글자는 안내로 옮겨질 수
 * 있어 끝날 때 적는다. 재지 않는 turn 도 같은 호출을 거치고 아무것도 적지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TurnResponseTimes {

    private final ResponseTimeRecorder recorder;
    private final ResponseTimeLedger ledger;
    private final ChatMessageRepository messages;
    private final InstructionHeadings headings;
    private final Clock clock;
    private final Map<Long, ResponseTiming> running = new ConcurrentHashMap<>();


    /**
     * turn 을 시작하며 측정을 준비한다. 시작은 사용자가 보낸 때다. 대기 글은 합친 글 가운데 가장 먼저 보낸 글, 흘려 넣으려다 돌아온 글은 그 메시지가 저장된
     * 시각까지 보고 가장 이른 것을 고른다. 앞 turn 대기는 대기 줄에서 연 turn 만 센다.
     */
    ResponseTiming begin(Routed routed, TurnIntent intent, TurnHandle handle) {
        ResponseTimeMode mode = TurnIntent.responseTimeMode(intent);
        Instant startedAt = routed.requestReceivedAt();
        Instant seatedAt = null;
        if (intent instanceof TurnIntent.Fresh fresh && !fresh.pendingIds().isEmpty()) {
            startedAt = earliest(fresh.firstSentAt(), fresh);
            seatedAt = handle.openedAt() == null ? clock.instant() : handle.openedAt();
        }
        return new ResponseTiming(mode, startedAt == null ? clock.instant() : startedAt, seatedAt, PrepTimer.begin());
    }


    private Instant earliest(Instant firstSentAt, TurnIntent.Fresh fresh) {
        Instant earliest = firstSentAt;
        if (fresh.carriedMessageIds().isEmpty()) {
            return earliest;
        }
        try {
            for (ChatMessage message : messages.findAllById(fresh.carriedMessageIds())) {
                if (message.createdAt() != null && (earliest == null || message.createdAt().isBefore(earliest))) {
                    earliest = message.createdAt();
                }
            }
        } catch (RuntimeException ex) {
            log.warn("돌아온 글의 보낸 시각을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
        }
        return earliest;
    }


    /** 실행 줄이 생겼다. 재는 turn 이면 측정을 연다. 제출 전에 실패한 실행도 연다. */
    void open(ResponseTiming timing, Long executionId) {
        if (timing == null || executionId == null || timing.mode() == ResponseTimeMode.NONE) {
            return;
        }
        timing.executionId(executionId);
        running.put(executionId, timing);
        quietly("open", executionId, () -> {
            if (timing.mode() == ResponseTimeMode.ANY_USER) {
                recorder.open(executionId, timing.startedAt());
            } else {
                recorder.openEvaluation(executionId, timing.startedAt());
            }
        });
    }


    /** 측정을 적는다. 기록기는 저장 실패만 삼키므로, 트랜잭션을 열거나 커밋하지 못한 실패가 turn 을 막지 않게 여기서 삼킨다. */
    private static void quietly(String what, Long executionId, Runnable write) {
        try {
            write.run();
        } catch (RuntimeException ex) {
            log.warn("응답 시간을 적지 못했다 what={} executionId={}", what, executionId, ex);
        }
    }


    /** Hermes 에 제출했다. 준비 칸을 제출 시각으로 닫아 적고, 보내는 지침의 크기를 적는다. */
    void submitted(PendingTurn pending) {
        ResponseTiming timing = running.get(pending.execution().id());
        Instant submittedAt = pending.execution().submittedAt();
        if (timing == null || submittedAt == null) {
            return;
        }
        quietly("prep", timing.executionId(),
            () -> recorder.prep(timing.executionId(), timing.timer().breakdown(timing.startedAt(), timing.seatedAt(), submittedAt)));
        recordInstructions(timing.executionId(), pending.command().instructions());
    }


    /** 런타임에 보내는 지침 그대로의 지문과 절별 글자 수를 적는다. 어떻게 실패해도 제출은 이어 간다. 로그에 지침 글을 남기지 않는다. */
    private void recordInstructions(Long executionId, String instructions) {
        try {
            recorder.instructions(executionId, SentInstructions.of(instructions, keysByHeading()));
        } catch (RuntimeException ex) {
            log.warn("보낸 지침의 크기를 적지 못했다 executionId={} kind={}", executionId, ex.getClass().getSimpleName());
        }
    }


    /** 문맥 조립이 넣는 절에 대화 turn 이 덧붙이는 절을 더한 표다. */
    private Map<String, String> keysByHeading() {
        Map<String, String> keys = new HashMap<>(headings.keysByHeading());
        keys.put(InstructionHeadings.headingOf(DelegationTargetsInstructions.HEADER), "DELEGATION_TARGETS");
        keys.put(InstructionHeadings.headingOf(WaitingAsksInstructions.HEADER), "WAITING_ASKS");
        keys.put(InstructionHeadings.headingOf(AskFormat.GUIDE), "ASK_FORMAT");
        keys.put(InstructionHeadings.headingOf(TaskStepsGuide.GUIDE), "TASK_STEPS");
        keys.put(OpenWorkSection.HEADING, "OPEN_WORK");
        return keys;
    }


    /** 비서가 낸 표시를 화면에 흘렸다. 처음 한 번만 적는다. */
    void shown(PendingTurn pending) {
        ResponseTiming timing = running.get(pending.execution().id());
        if (timing != null && timing.markDisplayed()) {
            quietly("firstDisplay", timing.executionId(), () -> recorder.firstDisplay(timing.executionId(), clock.instant()));
        }
    }


    /** 답 글 조각을 화면에 흘렸다. 후보가 없을 때만 지금 시각을 후보로 든다. 첫 표시이기도 하다. */
    void streamed(PendingTurn pending) {
        ResponseTiming timing = running.get(pending.execution().id());
        if (timing != null && timing.answerCandidate() == null) {
            timing.answerCandidate(clock.instant());
        }
        shown(pending);
    }


    /** 흐른 답 글이 안내로 옮겨져 남은 답 글이 없다. 첫 글자 후보를 지우고 다음 조각에서 다시 잡는다. */
    void streamedMovedToInterim(PendingTurn pending) {
        ResponseTiming timing = running.get(pending.execution().id());
        if (timing != null) {
            timing.answerCandidate(null);
        }
    }


    /** turn 이 어떻게 끝났든 부른다. 남은 첫 글자 후보를 적고 시계를 닫는다. */
    void end(ResponseTiming timing) {
        if (timing == null) {
            return;
        }
        try {
            Long executionId = timing.executionId();
            if (executionId != null) {
                running.remove(executionId);
                if (timing.answerCandidate() != null) {
                    quietly("firstAnswer", executionId, () -> recorder.firstAnswer(executionId, timing.answerCandidate()));
                }
                settle(executionId);
            }
        } finally {
            timing.timer().close();
        }
    }


    /** 끝난 실행을 묶음에 넣는다. 맡긴 결과를 기다리거나 아직 끝나지 않았으면 마감 작업이 다시 본다. 실패해도 turn 에는 영향이 없다. */
    private void settle(Long executionId) {
        try {
            ledger.settle(executionId);
        } catch (RuntimeException ex) {
            log.warn("응답 시간을 묶음에 넣지 못했다 executionId={}", executionId, ex);
        }
    }


    /** 맡긴 일 카드를 처음 화면에 낸 때다. 그 일을 맡긴 실행의 첫 표시 후보다. */
    public void cardShown(Long delegatedExecutionId) {
        quietly("firstDisplayOfParent", delegatedExecutionId, () -> recorder.firstDisplayOfParent(delegatedExecutionId, clock.instant()));
    }
}
