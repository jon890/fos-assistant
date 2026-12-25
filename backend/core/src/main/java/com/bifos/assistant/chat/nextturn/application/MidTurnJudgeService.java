package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnApplied;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnJudged;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.MidTurnSwitch;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.OpenWork;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.application.MidTurnJudgeExecutions;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import com.bifos.assistant.chat.turn.application.dto.JudgmentTarget;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 답 중 보낸 글을 언제 어떤 차례로 판단할지 정한다. 대화마다 판단 스레드 하나를 돌리고, 스레드가 죽어 오래 남은 판단 표시를 정리한다
 * (docs/features/chat/mid-turn-message/design.md 의 「대화마다 하나씩」, 「오래 남은 표시의 정리」).
 *
 * <p>판단은 요청 스레드와 turn 스레드 밖의 가상 스레드에서 돈다. 대기 줄에서 가장 앞의 판단 중 글부터 하나씩 판단한다(스펙 DECISION19). 모델에 묻는 일은
 * {@link MidTurnJudgeRuns}, 결과를 글과 도는 답에 반영하는 일은 {@link MidTurnVerdictApplier} 가 한다. 판단 실패는 다시 판단하지 않는다. 서버 한 대를
 * 전제로 한다(ADR-048 의 turn 잠금과 같다).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MidTurnJudgeService {

    /** 판단 상한 위에 steer 응답과 중지를 기다리는 여유다. 이 시각을 지나도 판단 스레드가 없으면 남은 표시를 정리한다. */
    static final Duration SETTLE_SLACK = Duration.ofSeconds(45);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MidTurnSwitch midTurn;
    private final PendingMessageStore pendingMessages;
    private final ConversationRepository conversations;
    private final AppUserRepository users;
    private final MidTurnJudgeRuns judgeRuns;
    private final MidTurnJudgeInput inputs;
    private final MidTurnJudgeExecutions judgeRecords;
    private final MidTurnVerdictApplier applier;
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
        MidTurnApplied applied = null;
        try {
            if (owner == null) {
                return;
            }
            Long root = item.judgedExecutionId();
            List<OpenWork> open = openWorks(owner, conversationId, root);
            String input = inputs.build(root, pendingMessages.read(conversationId), item, open);
            judged = judgeRuns.judge(owner, root, input, open.stream().map(OpenWork::key).collect(Collectors.toSet()));
            applied = applier.apply(conversation, owner, item, judged.verdict());
        } catch (RuntimeException ex) {
            log.warn("답 중 글 판단을 반영하지 못했다 conversationId={} pendingId={}", conversationId, item.id(), ex);
        } finally {
            if (applied == null && conversation != null && owner != null) {
                // 반영하지 못하고 끝났다. 아직 그 판단의 표시가 남았으면 판단 실패와 같이 처리한다
                applied = applier.applyFailure(conversation, owner, item);
            }
            record(conversationId, judged, item, applied);
            dispatcher.getObject().tryNext(conversationId);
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
                        record(conversationId, new MidTurnJudged(failed, null, 0L), claimed, applier.apply(conversation, owner, claimed, failed));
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
    private void record(Long conversationId, MidTurnJudged judged, PendingMessage item, MidTurnApplied applied) {
        String appliedText = recordText(applied);
        log.info("답 중 글을 판단했다 {}", MidTurnJudgeRecord.summary(conversationId, item.id(), judged, appliedText));
        if (judged == null || judged.executionId() == null) {
            return;
        }
        try {
            judgeRecords.recordVerdict(judged.executionId(), JSON.writeValueAsString(MidTurnJudgeRecord.detail(item.id(), judged, appliedText)));
        } catch (RuntimeException ex) {
            log.warn("판단 기록을 남기지 못했다 executionId={}", judged.executionId(), ex);
        }
    }


    /** {@link MidTurnJudgeRecord} 가 받는 글자다. 멈추지 못했으면 그 사실을 뒤에 붙인다. */
    private static String recordText(MidTurnApplied applied) {
        if (applied == null) {
            return null;
        }
        return applied.stopFailed() ? applied.step().name() + MidTurnJudgeRecord.STOP_FAILED_SUFFIX : applied.step().name();
    }

}
