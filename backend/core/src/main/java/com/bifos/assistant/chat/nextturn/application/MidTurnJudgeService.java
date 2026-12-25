package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnJudged;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict.Action;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.MidTurnSwitch;
import com.bifos.assistant.chat.turn.application.TurnSteers;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.OpenWork;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.MidTurnJudgeExecutions;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import com.bifos.assistant.chat.turn.application.dto.JudgmentTarget;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 답 중 보낸 글의 의도를 대화마다 하나씩 판단하고, 결과를 도는 답에 넣기(steer), 다음 차례로 두기, 중지, 맡긴 일 그만두기로 보낸다
 * (docs/features/chat/mid-turn-message/design.md 의 「대화마다 하나씩」, 「판단 결과를 보내기」, 「중지」).
 *
 * <p>판단은 요청 스레드와 turn 스레드 밖의 가상 스레드에서 돈다. 대화마다 판단 스레드 하나가 대기 줄에서 가장 앞의 판단 중 글부터 하나씩 판단한다(스펙 DECISION19).
 * 판단 결과는 대화 줄 잠금 안에서 그 글이 아직 판단 중이고 판단을 시작한 시각이 같을 때만 반영한다(rule-68). 그 사이 정리나 취소가 글을 바꿨으면 결과를 버리고 기록의
 * {@code applied} 를 비운다. 판단 결과는 그 글을 보낼 때 돌던 turn 에만 반영하고, 그 turn 이 끝났으면 "답이 끝났다" 쪽으로 반영한다. 같은 글을 두 번 넣지
 * 않는다. 판단 실패는 도는 답에 한 번 넣고 다시 판단하지 않는다. 서버 한 대를 전제로 한다(ADR-048 의 turn 잠금과 같다).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MidTurnJudgeService {

    /** 판단 상한 위에 steer 응답과 중지를 기다리는 여유다. 이 시각을 지나도 판단 스레드가 없으면 남은 표시를 정리한다. */
    static final Duration SETTLE_SLACK = Duration.ofSeconds(45);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 멈추려다 멈추지 못해 도는 답에 넣었다. 기록에는 {@code applied: STEER}, {@code failure: STOP_FAILED} 로 적는다. */
    private static final String STOP_FAILED_STEER = MidTurnJudgeRecord.STOP_FAILED_STEER;

    private final MidTurnSwitch midTurn;
    private final PendingMessageStore pendingMessages;
    private final ConversationRepository conversations;
    private final AppUserRepository users;
    private final TurnSteers steers;
    private final MidTurnJudgeRuns judgeRuns;
    private final MidTurnJudgeInput inputs;
    private final MidTurnJudgeExecutions judgeRecords;
    private final SteerService steer;
    private final SteerLedger ledger;
    private final ObjectProvider<ChatService> chat;
    private final ObjectProvider<OpenWorksSource> works;
    private final ObjectProvider<NextTurnDispatcher> dispatcher;
    private final ConversationEventHub hub;
    private final BackgroundTasks backgroundTasks;
    private final TaskScheduler scheduler;
    private final Clock clock;

    /** 대화마다 도는 판단 스레드다. 살아 있는지는 스레드로 본다. */
    private final Map<Long, Thread> workers = new ConcurrentHashMap<>();


    private record EarlyMessage(Long conversationId, Long pendingId, Instant createdAt) {
    }


    private final Map<EarlyMessage, CompletableFuture<Void>> early = new ConcurrentHashMap<>();


    /** 요약이 끝나고 같은 차례의 질문이 저장되면 대기 글에 번호를 잇는다. 차례가 실패하면 글만 다음 차례로 돌린다. */
    void whenRootReady(Long conversationId, PendingMessage item, JudgmentTarget target) {
        EarlyMessage key = new EarlyMessage(conversationId, item.id(), item.createdAt());
        early.put(key, target.judged());
        target.rootReady().thenAccept(root -> {
            try {
                PendingMessages changed = pendingMessages.change(conversationId, queue -> queue.find(item.id())
                    .filter(item::equals)
                    .map(found -> queue.withJudgment(item.id(), root == null ? PendingJudgment.LATER : PendingJudgment.JUDGING, root, null))
                    .orElse(queue));
                if (root != null && changed.find(item.id()).filter(found -> root.equals(found.judgedExecutionId())).isPresent()) {
                    // 판단 스레드가 저장소 오류로 중단돼도 원래 질문을 계속 붙잡지 않는다.
                    target.judged().completeOnTimeout(null, limit().toMillis(), TimeUnit.MILLISECONDS)
                        .thenRun(() -> early.remove(key, target.judged()));
                    start(conversationId);
                    return;
                }
            } catch (RuntimeException ex) {
                log.warn("판단할 글에 실행 번호를 잇지 못했다 conversationId={}", conversationId, ex);
                scheduleSweep(conversationId, clock.instant());
            }
            finishEarly(conversationId, item);
            dispatcher.getObject().tryNext(conversationId);
        });
    }


    private void finishEarly(Long conversationId, PendingMessage item) {
        CompletableFuture<Void> done = early.remove(new EarlyMessage(conversationId, item.id(), item.createdAt()));
        if (done != null) {
            done.complete(null);
        }
    }


    /** 그 대화에 판단 스레드가 없으면 띄운다. 띄우지 못하면 기다리는 글을 판단 실패로 보고 도는 답에 넣는다. */
    public void start(Long conversationId) {
        synchronized (workers) {
            Thread running = workers.get(conversationId);
            if (running != null && running.isAlive()) {
                return;
            }
            try {
                Thread worker = backgroundTasks.unstarted("mid-turn-judge-" + conversationId, () -> drain(conversationId));
                workers.put(conversationId, worker);
                worker.start();
                return;
            } catch (RuntimeException | Error ex) {
                workers.remove(conversationId);
                log.warn("답 중 글 판단 스레드를 띄우지 못했다 conversationId={}", conversationId, ex);
            }
        }
        failWaiting(conversationId);
    }


    /** 그 대화에 이 프로세스의 판단 스레드가 살아 있다. */
    public boolean judging(Long conversationId) {
        Thread running = workers.get(conversationId);
        return running != null && running.isAlive();
    }


    private void drain(Long conversationId) {
        try {
            for (Optional<PendingMessage> next = claimNext(conversationId); next.isPresent(); next = claimNext(conversationId)) {
                try {
                    judgeOne(conversationId, next.get());
                } finally {
                    finishEarly(conversationId, next.get());
                }
            }
        } finally {
            synchronized (workers) {
                workers.remove(conversationId, Thread.currentThread());
            }
        }
        // 비운 사이에 들어온 글이 있으면 이어서 판단한다
        if (nextReady(pendingMessages.read(conversationId)).isPresent()) {
            start(conversationId);
        }
    }


    /** 번호를 잇는 순서가 달라도 요약 중 도착한 앞 글을 건너뛰지 않는다. */
    private static Optional<PendingMessage> nextReady(PendingMessages queue) {
        return queue.items().stream().filter(MidTurnJudgeService::waitingForJudge).findFirst()
            .filter(item -> item.judgedExecutionId() != null);
    }


    private static boolean waitingForJudge(PendingMessage item) {
        return item.judgment() == PendingJudgment.JUDGING && item.judgedSince() == null;
    }


    /** 가장 앞의 판단 차례를 기다리는 글을 잡고, 판단 스레드가 멈췄을 때를 위해 정리를 예약한다. */
    private Optional<PendingMessage> claimNext(Long conversationId) {
        Instant now = clock.instant();
        Optional<PendingMessage> claimed = claim(conversationId, now, MidTurnJudgeService::nextReady);
        if (claimed.isPresent()) {
            scheduleSweep(conversationId, now);
        }
        return claimed.map(item -> item.withDirectQuestion(item.beforeRun() && inputs.directQuestion(item.judgedExecutionId())));
    }


    /** 대화 줄 잠금 안에서 고른 글에 판단을 시작한 시각을 찍고 그 글을 돌려준다(rule-68). 고른 글이 없으면 빈 값이다. */
    private Optional<PendingMessage> claim(Long conversationId, Instant now, Function<PendingMessages, Optional<PendingMessage>> pick) {
        AtomicReference<PendingMessage> claimed = new AtomicReference<>();
        pendingMessages.change(conversationId, queue -> pick.apply(queue)
            .map(item -> {
                claimed.set(item.withJudgment(PendingJudgment.JUDGING, item.judgedExecutionId(), now));
                return queue.withJudgment(item.id(), PendingJudgment.JUDGING, item.judgedExecutionId(), now);
            })
            .orElse(queue));
        return Optional.ofNullable(claimed.get());
    }


    private void judgeOne(Long conversationId, PendingMessage item) {
        Conversation conversation = conversations.findById(conversationId).orElse(null);
        CurrentUser owner = conversation == null ? null : ownerOf(conversation);
        MidTurnJudged judged = null;
        String applied = null;
        try {
            if (owner == null) {
                return;
            }
            Long root = item.judgedExecutionId();
            List<OpenWork> open = openWorks(owner, conversationId, root);
            String input = inputs.build(root, pendingMessages.read(conversationId), item, open);
            judged = judgeRuns.judge(owner, root, input, open.stream().map(OpenWork::key).collect(Collectors.toSet()));
            applied = apply(conversation, owner, item, judged.verdict());
        } catch (RuntimeException ex) {
            log.warn("답 중 글 판단을 반영하지 못했다 conversationId={} pendingId={}", conversationId, item.id(), ex);
        } finally {
            if (applied == null && conversation != null && owner != null) {
                // 반영하지 못하고 끝났다. 아직 그 판단의 표시가 남았으면 판단 실패와 같이 처리한다
                applied = applyFailure(conversation, owner, item);
            }
            record(conversationId, judged, item, applied);
            dispatcher.getObject().tryNext(conversationId);
        }
    }


    /** 판단 결과를 반영하고 실제로 한 것을 돌려준다. 그 사이 글이 바뀌었으면 null 이다. */
    private String apply(Conversation conversation, CurrentUser owner, PendingMessage item, MidTurnVerdict verdict) {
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
        return "STEER";
    }


    /** 표시를 적은 결과다. {@code done} 이면 {@code applied} 가 판단을 반영한 결과이고, 아니면 표시만 적었고 보내기가 남았다. */
    private record Marked(String applied, boolean done) {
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
                return verdict.action() == Action.STOP_ANSWER ? new Marked(null, false) : new Marked("LATER", true);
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
    private String stopAnswer(Conversation conversation, CurrentUser owner, PendingMessage item) {
        try {
            chat.getObject().stopByMessage(owner, item.judgedExecutionId(), item.beforeRun());
            return "STOP_ANSWER";
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.HERMES_UNAVAILABLE) {
                // 그 사이 답이 먼저 끝났다. turn 끝의 정리가 그 글을 「답이 끝났다」 쪽으로 바꾼다
                return "STOP_ANSWER";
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
            return STOP_FAILED_STEER;
        }
        return "STOP_ANSWER";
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
    private String applyWorkStop(Conversation conversation, CurrentUser owner, PendingMessage item, MidTurnVerdict verdict) {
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
                queue -> sameJudgment(queue, item) ? SteerState.STOPPED : null).map(state -> "STOP_WORK").orElse(null);
        }
        String applied = apply(conversation, owner, item, new MidTurnVerdict(MidTurnVerdict.Intent.STEER, false, null, null, false, null));
        if (applied == null) {
            return null;
        }
        return stopped ? "STOP_WORK" : applied + MidTurnJudgeRecord.STOP_FAILED_SUFFIX;
    }


    /**
     * 그 글을 보낼 때 돌던 turn 이 끝났다. 중지로 끝났거나 줄이 멈췄으면 보통 글로 두고, 아니면 「답이 끝나서 이어서 할게요」 로 다음 차례에 넘긴다. 멈추지
     * 않은 줄의 보통 글은 판단을 마친 뒤 다음 차례로 간다(스펙 DECISION28). 제출하지 않은 질문의 후속 요청이면 보낼 때 앞 질문을 붙이도록 그 실행 번호를 남긴다.
     *
     * <p>순수한 중지는 보내지 않고 「멈췄어요」 나 「이미 답이 끝났어요」 행만 남긴다(스펙 DECISION26).
     *
     * @param verdict 이 글의 판단. 맡긴 일을 멈추라는 글이면 null
     */
    private String applyEnded(Conversation conversation, CurrentUser owner, PendingMessage item, MidTurnVerdict verdict) {
        boolean turnStopped = ledger.stopped(item.judgedExecutionId());
        // 줄이 멈췄는지는 대화 줄 잠금 안에서 판단 표시와 함께 다시 읽는다(rule-68)
        if (verdict != null && verdict.action() == Action.STOP_ANSWER && !verdict.followUp()) {
            return ledger.recordUnsent(conversation, item.id(), item.content(), owner.id(), item.judgedExecutionId(),
                queue -> !sameJudgment(queue, item) ? null : turnStopped || queue.held() ? SteerState.STOPPED : SteerState.ALREADY_DONE)
                .map(state -> state == SteerState.STOPPED ? "STOP_ANSWER" : "ALREADY_DONE")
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
        return marked ? "CARRY" : null;
    }


    /** 반영하지 못한 판단이다. 아직 그 판단의 표시가 남았으면 판단 실패와 같이 도는 답에 넣거나 넘긴다. 같은 글을 두 번 넣지 않는다. */
    private String applyFailure(Conversation conversation, CurrentUser owner, PendingMessage item) {
        if (!stillJudging(conversation.id(), item)) {
            return null;
        }
        try {
            return apply(conversation, owner, item, MidTurnVerdict.failed("APPLY_FAILED"));
        } catch (RuntimeException ex) {
            log.warn("판단 실패도 반영하지 못해 나중에로 둔다 conversationId={}", conversation.id(), ex);
            mark(conversation.id(), item, queue -> queue.withJudgment(item.id(), PendingJudgment.LATER, item.judgedExecutionId(), null));
            return "LATER";
        }
    }


    /** 판단 스레드를 띄우지 못했다. 판단 차례를 기다리던 글을 판단 실패로 보고 도는 답에 넣는다. */
    private void failWaiting(Long conversationId) {
        Conversation conversation = conversations.findById(conversationId).orElse(null);
        CurrentUser owner = conversation == null ? null : ownerOf(conversation);
        if (owner == null) {
            return;
        }
        Instant now = clock.instant();
        for (PendingMessage item : pendingMessages.read(conversationId).items()) {
            if (waitingForJudge(item) && item.judgedExecutionId() != null) {
                try {
                    claim(conversationId, now, queue -> queue.find(item.id()).filter(MidTurnJudgeService::waitingForJudge)).ifPresent(claimed -> {
                        MidTurnVerdict failed = MidTurnVerdict.failed("THREAD_FAILED");
                        record(conversationId, new MidTurnJudged(failed, null, 0L), claimed, apply(conversation, owner, claimed, failed));
                    });
                } finally {
                    finishEarly(conversationId, item);
                }
            }
        }
    }


    /**
     * 판단 스레드가 없는데 오래 남은 판단 표시를 정리한다(mid-turn-message 설계 「오래 남은 표시의 정리」). 판단 차례를 기다리는 글은 판단을 다시 띄우고,
     * 판단 중으로 오래 남은 글은 「나중에」, 멈추는 중으로 오래 남은 글은 멈춘 줄의 보통 글이다. {@code NextTurnDispatcher.tryPending} 과 지연 작업이 부른다.
     */
    public void sweepStale(Long conversationId) {
        if (judging(conversationId)) {
            return;
        }
        PendingMessages queue = pendingMessages.read(conversationId);
        if (nextReady(queue).isPresent()) {
            start(conversationId);
            return;
        }
        Instant cutoff = clock.instant().minus(limit());
        boolean[] changed = {false};
        pendingMessages.change(conversationId, current -> {
            PendingMessages next = current;
            for (PendingMessage item : current.items()) {
                // 번호 저장에 실패한 글에는 판단 시작 시각이 없다. 아직 요약 중인 차례의 글은 건드리지 않는다.
                boolean orphan = waitingForJudge(item) && item.judgedExecutionId() == null && !item.createdAt().isAfter(cutoff)
                    && !early.containsKey(new EarlyMessage(conversationId, item.id(), item.createdAt()));
                if (!orphan && (item.judgedSince() == null || item.judgedSince().isAfter(cutoff))) {
                    continue;
                }
                if (item.judgment() == PendingJudgment.JUDGING) {
                    next = next.withJudgment(item.id(), PendingJudgment.LATER, item.judgedExecutionId(), null);
                    changed[0] = true;
                } else if (item.stopping()) {
                    next = next.withJudgment(item.id(), null, null, null).withHeld(true);
                    changed[0] = true;
                }
            }
            return next;
        });
        if (changed[0]) {
            conversations.findById(conversationId).ifPresent(conversation -> hub.publish(conversationId, ChatEvent.pending(conversation.publicId())));
        }
    }


    private Duration limit() {
        return midTurn.properties().judgeTimeout().plus(SETTLE_SLACK);
    }


    /** 판단을 시작한 시각에 상한을 더한 때 한 번 정리를 본다. 판단 스레드가 살아 있으면 아무것도 하지 않는다. */
    private void scheduleSweep(Long conversationId, Instant since) {
        try {
            scheduler.schedule(() -> {
                try {
                    sweepStale(conversationId);
                    dispatcher.getObject().tryNext(conversationId);
                } catch (RuntimeException ex) {
                    log.warn("남은 판단 표시를 정리하지 못했다 conversationId={}", conversationId, ex);
                }
            }, since.plus(limit()).plusSeconds(1));
        } catch (RuntimeException ex) {
            log.warn("판단 표시 정리를 예약하지 못했다 conversationId={}", conversationId, ex);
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


    private List<OpenWork> openWorks(CurrentUser owner, Long conversationId, Long root) {
        OpenWorksSource source = works.getIfAvailable();
        if (source == null) {
            return List.of();
        }
        try {
            return source.openWorks(owner, conversationId, root);
        } catch (RuntimeException ex) {
            log.warn("맡긴 일 목록을 읽지 못해 빼고 판단한다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
            return List.of();
        }
    }


    private CurrentUser ownerOf(Conversation conversation) {
        return users.findById(conversation.userId())
            .map(user -> new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()))
            .orElse(null);
    }


    /**
     * 판단 줄에 {@code INTENT_JUDGED} 를 적고 같은 값을 숫자와 정해진 값만 담은 로그 한 줄로 남긴다. 줄이 없으면(판단 실행 전에 실패) 로그만 남는다.
     * 실행 기록의 {@code detail} 은 본문 칸이라 운영 조회 계정이 읽지 못해, 판단 시간과 결과는 이 로그로 센다(mid-turn-message README 「운영 확인」).
     */
    private void record(Long conversationId, MidTurnJudged judged, PendingMessage item, String applied) {
        log.info("답 중 글을 판단했다 {}", MidTurnJudgeRecord.summary(conversationId, item.id(), judged, applied));
        if (judged == null || judged.executionId() == null) {
            return;
        }
        try {
            judgeRecords.recordVerdict(judged.executionId(), JSON.writeValueAsString(MidTurnJudgeRecord.detail(item.id(), judged, applied)));
        } catch (RuntimeException ex) {
            log.warn("판단 기록을 남기지 못했다 executionId={}", judged.executionId(), ex);
        }
    }

}
