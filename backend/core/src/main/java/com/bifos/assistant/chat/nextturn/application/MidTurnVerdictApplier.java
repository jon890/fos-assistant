package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict.Action;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnApplied;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnApplied.Step;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.TurnSteers;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.util.Objects;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 판단 결과 하나를 그 글에 반영한다. 도는 답에 넣기(steer), 다음 차례로 두기, 답 멈추기, 맡긴 일 그만두기 가운데 하나를 한다
 * (docs/features/chat/mid-turn-message/design.md 의 「판단 결과를 보내기」, 「중지」).
 *
 * <p>대화 줄 잠금 안에서 그 글이 아직 판단 중이고 판단을 시작한 시각이 같을 때만 반영한다(rule-68). 그 사이 정리나 취소가 글을 바꿨으면 결과를 버린다. 그 글을 보낼
 * 때 돌던 turn 에만 반영하고, 그 turn 이 끝났으면 "답이 끝났다" 쪽으로 반영한다. 같은 글을 두 번 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class MidTurnVerdictApplier {

    private final PendingMessageStore pendingMessages;
    private final TurnSteers steers;
    private final SteerService steer;
    private final SteerLedger ledger;
    private final ObjectProvider<ChatService> chat;
    private final ObjectProvider<OpenWorksSource> works;
    private final ConversationEventHub hub;
    private final Clock clock;


    /** 판단 결과를 반영하고 실제로 한 것을 돌려준다. 그 사이 글이 바뀌었으면 null 이다. */
    MidTurnApplied apply(Conversation conversation, CurrentUser owner, PendingMessage item, MidTurnVerdict verdict) {
        Action action = verdict.action();
        if (action == Action.STOP_WORK) {
            return applyWorkStop(conversation, owner, item, verdict);
        }
        // 표시는 turn 끝의 정리와 겹치지 않게 적는다. 끝났거나 정리한 turn 이면 끝난 turn 의 길로 간다
        Marked marked = steers.whileOpen(conversation.id(), item.judgedExecutionId(),
            () -> markOpen(conversation, item, verdict),
            () -> new Marked(applyEnded(conversation, owner, item, verdict), true));
        if (marked.done()) {
            return marked.applied();
        }
        hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
        if (action == Action.STOP_ANSWER) {
            return stopAnswer(conversation, owner, item);
        }
        steer.steer(conversation, item.id(), item.content(), owner.id(), item.judgedExecutionId());
        return MidTurnApplied.of(Step.STEER);
    }


    /** 표시를 적은 결과다. {@code done} 이면 {@code applied} 가 판단을 반영한 결과이고, 아니면 표시만 적었고 보내기가 남았다. */
    private record Marked(MidTurnApplied applied, boolean done) {
    }


    /** 도는 turn 의 대기 글에 판단 결과의 표시를 적는다. {@code TurnSteers#whileOpen} 안에서 부른다. */
    private Marked markOpen(Conversation conversation, PendingMessage item, MidTurnVerdict verdict) {
        // 제출 전에 보탠 글은 판단하는 사이 제출이 끝나도 자동으로 끼워 넣지 않는다.
        Action action = verdict.action();
        if (item.beforeRun() && action == Action.STEER) {
            boolean uncertain = verdict.failure() != null || verdict.ambiguous();
            if (!uncertain || steers.acceptingRoot(conversation.id()).filter(item.judgedExecutionId()::equals).isEmpty()) {
                action = Action.LATER;
            }
        }
        // 중지 단추가 먼저 눌렸다. 멈춘 답에 끼우거나, 이어서 할 요청을 「먼저 보낼 글」 로 두어 새 실행을 열지 않는다. 순수한 중지는 지금 길로 간다
        boolean pureStop = action == Action.STOP_ANSWER && !verdict.followUp();
        boolean stopRequested = !pureStop && steers.stopRequested(item.judgedExecutionId());
        if (stopRequested) {
            action = Action.LATER;
        }
        boolean keepsQuestion = stopRequested && followsQuestion(item, verdict);
        switch (action) {
            case LATER -> {
                if (!mark(conversation.id(), item, queue -> keepsQuestion
                    ? queue.keepingStoppedQuestion(item.id(), item.judgedExecutionId(), item.directQuestion())
                    : queue.withJudgment(item.id(), PendingJudgment.LATER, item.judgedExecutionId(), null))) {
                    return new Marked(null, true);
                }
                // 대기 글 보기가 판단 중에서 나중에로 바뀐 것을 구독 중인 창이 다시 읽게 알린다
                hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
                // 누른 단추의 중지가 실패했을 수 있다. 글은 보내지 않는 채로 두고 중지는 다시 요청한다
                return verdict.action() == Action.STOP_ANSWER ? new Marked(null, false) : new Marked(MidTurnApplied.of(Step.LATER), true);
            }
            case STOP_ANSWER -> {
                Long root = item.judgedExecutionId();
                if (!mark(conversation.id(), item, queue -> verdict.followUp()
                    ? queue.stoppingThenSend(item.id(), root, clock.instant(), item.directQuestion())
                    : queue.withJudgment(item.id(), PendingJudgment.STOPPING, root, clock.instant()))) {
                    return new Marked(null, true);
                }
            }
            default -> {
                if (!mark(conversation.id(), item, queue -> queue.withJudgment(item.id(), null, null, null).withSteering(item.id(), true))) {
                    return new Marked(null, true);
                }
            }
        }
        return new Marked(null, false);
    }


    /** 그 turn 을 멈춘다. 멈추지 못하면 도는 답에 넣는다(설계 DECISION9). 끝난 turn 의 정리가 그 글을 바꾼다. */
    private MidTurnApplied stopAnswer(Conversation conversation, CurrentUser owner, PendingMessage item) {
        try {
            chat.getObject().stopByMessage(owner, item.judgedExecutionId(), item.beforeRun());
            return MidTurnApplied.of(Step.STOP_ANSWER);
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.HERMES_UNAVAILABLE) {
                // 그 사이 답이 먼저 끝났다. turn 끝의 정리가 그 글을 「답이 끝났다」 쪽으로 바꾼다
                return MidTurnApplied.of(Step.STOP_ANSWER);
            }
        } catch (RuntimeException ex) {
            // 중지가 Hermes 연결 실패가 아닌 까닭으로 깨졌다. 멈췄는지 모르므로 Hermes 를 쓰지 못할 때와 같이 도는 답에 넣는다
            log.warn("답 중 글의 중지 요청이 실패했다 conversationId={} kind={}", conversation.id(), ex.getClass().getSimpleName());
        }
        boolean steering = pendingMessages.change(conversation.id(), queue -> queue.find(item.id())
            .filter(found -> waitsForStop(found, item.judgedExecutionId()))
            // 순수한 중지였다는 사실을 남긴다. 끼우기가 거절된 뒤 답이 중지로 끝나면 이 글을 질문으로 보내지 않는다
            .map(found -> (found.judgment() == PendingJudgment.STOPPING
                ? queue.withJudgment(item.id(), null, item.judgedExecutionId(), found.judgedSince())
                : queue.withJudgment(item.id(), null, null, null)).withSteering(item.id(), true))
            .orElse(queue)).find(item.id()).map(PendingMessage::steering).orElse(false);
        if (steering) {
            steer.steer(conversation, item.id(), item.content(), owner.id(), item.judgedExecutionId());
            return MidTurnApplied.of(Step.STEER).afterStopFailed();
        }
        return MidTurnApplied.of(Step.STOP_ANSWER);
    }


    /** 제출하지 않은 질문에 이어지는 글이다. 같은 글도 「보탠 말」 이나 「그만하고 다른 요청」 으로 판단이 달라져, 별개의 새 요청으로 본 글만 뺀다. */
    private static boolean followsQuestion(PendingMessage item, MidTurnVerdict verdict) {
        return item.beforeRun() && verdict.action() != Action.LATER;
    }


    /** 멈추기를 기다리는 글이다. 중지 단추가 먼저 눌려 보통 글로 둔 후속 요청도 그렇다. 그 사이 끼우기 시작한 글은 아니다. */
    private static boolean waitsForStop(PendingMessage found, Long root) {
        if (found.stopping()) {
            return true;
        }
        PendingJudgment judgment = found.judgment();
        return !found.steering() && root.equals(found.judgedExecutionId()) && (judgment == null || judgment == PendingJudgment.LATER);
    }


    /**
     * 맡긴 일 하나를 그만둔다. 그만뒀고 이어서 할 요청이 없으면 그 turn 안의 「멈췄어요」 행이다. 이어서 할 요청이 있거나 그만두지 못했으면 같은 글을 도는 답에
     * 넣는다(스펙 DECISION24, DECISION27). 답이 끝났으면 넘기고 새 차례의 비서가 맡긴 일 구역을 보고 정한다.
     */
    private MidTurnApplied applyWorkStop(Conversation conversation, CurrentUser owner, PendingMessage item, MidTurnVerdict verdict) {
        if (!steers.isOpen(conversation.id(), item.judgedExecutionId())) {
            return applyEnded(conversation, owner, item, null);
        }
        boolean stopped;
        try {
            stopped = works.getObject().stop(owner, conversation.id(), verdict.card());
        } catch (RuntimeException ex) {
            log.warn("맡긴 일을 그만두지 못했다 conversationId={} kind={}", conversation.id(), ex.getClass().getSimpleName());
            stopped = false;
        }
        if (stopped && !verdict.followUp()) {
            return ledger.recordUnsent(conversation, item.id(), item.content(), owner.id(), item.judgedExecutionId(),
                queue -> sameJudgment(queue, item) ? SteerState.STOPPED : null).map(state -> MidTurnApplied.of(Step.STOP_WORK)).orElse(null);
        }
        MidTurnApplied applied = apply(conversation, owner, item, new MidTurnVerdict(MidTurnVerdict.Intent.STEER, false, null, null, false, null));
        if (applied == null) {
            return null;
        }
        return stopped ? MidTurnApplied.of(Step.STOP_WORK) : applied.afterStopFailed();
    }


    /**
     * 그 글을 보낼 때 돌던 turn 이 끝났다. 중지로 끝났거나 줄이 멈췄으면 보통 글로 두고, 아니면 「답이 끝나서 이어서 할게요」 로 다음 차례에 넘긴다. 멈추지
     * 않은 줄의 보통 글은 판단을 마친 뒤 다음 차례로 간다(스펙 DECISION28). 제출하지 않은 질문의 후속 요청이면 보낼 때 앞 질문을 붙이도록 그 실행 번호를 남긴다.
     *
     * <p>순수한 중지는 보내지 않고 「멈췄어요」 나 「이미 답이 끝났어요」 행만 남긴다(스펙 DECISION26).
     *
     * @param verdict 이 글의 판단. 맡긴 일을 멈추라는 글이면 null
     */
    private MidTurnApplied applyEnded(Conversation conversation, CurrentUser owner, PendingMessage item, MidTurnVerdict verdict) {
        boolean turnStopped = ledger.stopped(item.judgedExecutionId());
        // 줄이 멈췄는지는 대화 줄 잠금 안에서 판단 표시와 함께 다시 읽는다(rule-68)
        if (verdict != null && verdict.action() == Action.STOP_ANSWER && !verdict.followUp()) {
            return ledger.recordUnsent(conversation, item.id(), item.content(), owner.id(), item.judgedExecutionId(),
                queue -> !sameJudgment(queue, item) ? null : turnStopped || queue.held() ? SteerState.STOPPED : SteerState.ALREADY_DONE)
                .map(state -> MidTurnApplied.of(state == SteerState.STOPPED ? Step.STOP_ANSWER : Step.ALREADY_DONE))
                .orElse(null);
        }
        boolean marked = mark(conversation.id(), item, current -> {
            boolean halted = turnStopped || current.held();
            if (halted && verdict != null && followsQuestion(item, verdict)) {
                return current.keepingStoppedQuestion(item.id(), item.judgedExecutionId(), item.directQuestion());
            }
            PendingJudgment next = halted ? null : PendingJudgment.CARRY;
            return current.withJudgment(item.id(), next, next == null ? null : item.judgedExecutionId(), null);
        });
        if (marked) {
            hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
        }
        return marked ? MidTurnApplied.of(Step.CARRY) : null;
    }


    /** 반영하지 못한 판단이다. 아직 그 판단의 표시가 남았으면 판단 실패와 같이 도는 답에 넣거나 넘긴다. 같은 글을 두 번 넣지 않는다. */
    MidTurnApplied applyFailure(Conversation conversation, CurrentUser owner, PendingMessage item) {
        if (!stillJudging(conversation.id(), item)) {
            return null;
        }
        try {
            return apply(conversation, owner, item, MidTurnVerdict.failed("APPLY_FAILED"));
        } catch (RuntimeException ex) {
            log.warn("판단 실패도 반영하지 못해 나중에로 둔다 conversationId={}", conversation.id(), ex);
            mark(conversation.id(), item, queue -> queue.withJudgment(item.id(), PendingJudgment.LATER, item.judgedExecutionId(), null));
            return MidTurnApplied.of(Step.LATER);
        }
    }


    /**
     * 그 글이 아직 이 판단의 표시(판단 중이고 같은 시작 시각)를 가졌을 때만 바꾼다. 대화 줄 잠금 안에서 보고 바꾼다(rule-68).
     *
     * @return 바꿨다
     */
    private boolean mark(Long conversationId, PendingMessage item, UnaryOperator<PendingMessages> change) {
        boolean[] done = {false};
        pendingMessages.change(conversationId, queue -> {
            if (!sameJudgment(queue, item)) {
                return queue;
            }
            done[0] = true;
            return change.apply(queue);
        });
        return done[0];
    }


    private boolean stillJudging(Long conversationId, PendingMessage item) {
        return sameJudgment(pendingMessages.read(conversationId), item);
    }


    private static boolean sameJudgment(PendingMessages queue, PendingMessage item) {
        return queue.find(item.id())
            .filter(found -> found.judgment() == PendingJudgment.JUDGING && Objects.equals(found.judgedSince(), item.judgedSince()))
            .isPresent();
    }
}
