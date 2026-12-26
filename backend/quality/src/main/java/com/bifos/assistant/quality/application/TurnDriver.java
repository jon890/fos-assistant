package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.nextturn.application.MidTurnJudgeService;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.nextturn.application.SteerService;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.quality.application.dto.MidTurnSend;
import com.bifos.assistant.quality.application.dto.TurnOutcome;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.TurnMark;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.chat.reply.application.dto.ReplyPick;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.function.Consumer;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 평가 대화에 문항 하나를 보내고 끝나기를 기다린다. 배포 뒤 확인과 묶음 평가가 함께 쓴다(docs/features/admin/agent-quality/design.md 의 「확인 한 번의 흐름」).
 *
 * <p>{@link ChatService#stream} 은 끝날 때까지 막히고, turn 취소 표시는 Hermes run 을 멈추지 않는다. 그래서 문항은 별도 작업에서 보내고 부른 스레드는
 * 끝남 조건을 {@code poll-interval} 마다 본다. 마감이 지나면 도는 turn 과 위임 자식을 멈춘다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class TurnDriver {

    /** 마감 뒤 멈춘 turn 이 닫히기를 기다리는 상한이다. 넘으면 다음으로 넘어간다. */
    static final Duration STOP_GRACE = Duration.ofMinutes(2);

    static final int FIRST_STARTED_LIMIT = 200;

    private static final Set<ErrorCode> BUSY = Set.of(ErrorCode.USER_BUSY, ErrorCode.CONVERSATION_BUSY);

    private final ChatService chat;
    private final AttachmentService attachments;
    private final PendingMessageService pending;
    private final SteerService steer;
    private final MidTurnJudgeService judge;
    private final TurnCancellation turns;
    private final AgentDelegationService delegations;
    private final DeployCheckObserver observer;
    private final BackgroundTasks background;
    private final LiveProperties<QualityProperties> properties;
    private final Clock clock;
    /** 대화마다 처음 시작한 실행 번호다. 배포 뒤 확인과 시나리오는 꺼내 가지 않으므로 최근 {@value #FIRST_STARTED_LIMIT} 대화만 둔다. */
    private final Map<Long, Long> firstStarted = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Long> eldest) {
            return size() > FIRST_STARTED_LIMIT;
        }
    });


    /** 문항 하나를 보내고 끝나기를 기다린다. 마감이 지나면 도는 turn 을 멈추고 시간 초과다. */
    TurnOutcome send(CurrentUser evaluation, Long conversationId, String text, List<Long> attachmentIds, Instant deadline) {
        return send(evaluation, conversationId, text, attachmentIds, null, deadline);
    }


    /** {@link #send(CurrentUser, Long, String, List, Instant)} 와 같고, {@code replyTo} 가 있으면 그 메시지를 가리키는 답장으로 보낸다. */
    TurnOutcome send(
        CurrentUser evaluation, Long conversationId, String text, List<Long> attachmentIds, Long replyTo, Instant deadline) {
        return send(evaluation, conversationId, text, attachmentIds, replyTo, deadline, null);
    }


    /**
     * {@link #send(CurrentUser, Long, String, List, Long, Instant)} 와 같고, 차례가 도는 동안 {@code during} 을 되풀이해 부른다. {@code during} 이 참이 되면
     * 더 부르지 않고 차례가 끝나기를 기다린다.
     */
    TurnOutcome send(
        CurrentUser evaluation, Long conversationId, String text, List<Long> attachmentIds, Long replyTo, Instant deadline, BooleanSupplier during) {
        // 실제 사용과 같은 흐르는 경로로 보내야 답 글이 흐른 시각이 남는다(응답 시간 추이 스펙 DECISION30)
        ReplyPick reply = replyTo == null ? null : new ReplyPick(replyTo, null, null);
        return drive(evaluation, conversationId, deadline,
            () -> chat.streamEvaluation(evaluation, conversationId, text, attachmentIds, reply, started(conversationId)), during);
    }


    /**
     * 앞 차례를 보내는 동안 {@link #send(CurrentUser, Long, String, List, Long, Instant, BooleanSupplier)} 의 도중 할 일로 쓸 답 중 보내기다. 답이 판단 대상
     * turn(Hermes run 이 붙은 turn)으로 돌면 그 글을 사람이 답 중에 입력창에 쓴 글과 같이 대기 줄 서비스에 한 번 넣는다. 그 전에 답이 끝나면 넣지 않는다.
     */
    BooleanSupplier whileRunning(CurrentUser evaluation, Long conversationId, MidTurnSend midTurn) {
        return () -> {
            if (!midTurn.sent() && steer.runningRoot(conversationId).isPresent()) {
                midTurn.markSent(pending.enqueueEvaluation(evaluation, conversationId, midTurn.text()).added().judgment() != null);
            }
            return midTurn.sent();
        };
    }


    /**
     * 답 중에 보낸 글의 판단이 끝났다. 대기 줄이 비었고 판단 스레드도 끝났다. 판단은 대기 글을 반영해 줄에서 뺀 뒤 판단 기록({@code INTENT_JUDGED})을 따로 저장하므로
     * 줄만 보면 기록 전에 판정할 수 있다.
     */
    boolean midTurnSettled(CurrentUser evaluation, Long conversationId) {
        return pending.queue(evaluation, conversationId).items().isEmpty() && !judge.judging(conversationId);
    }


    /** 차례와 함께 보낼 {@code quality/} 아래 리소스 파일을 사람이 올리는 것과 같은 첨부 서비스로 그 대화에 올리고 첨부 번호를 돌려준다. */
    Long upload(CurrentUser evaluation, Long conversationId, String name) {
        byte[] bytes;
        try (InputStream in = new ClassPathResource("quality/" + name).getInputStream()) {
            bytes = in.readAllBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("cannot read the eval attachment " + name, ex);
        }
        // 문서(xlsx, pptx, csv 등)는 서버가 올린 이름의 확장자로 형식을 정하므로 이 형식은 사진에만 쓰인다
        String type = name.endsWith(".png") ? "image/png" : "image/jpeg";
        return attachments.upload(evaluation, conversationId, name, type, bytes.length, new ByteArrayResource(bytes)).id();
    }


    /** 평가 전용 대화에서 예약 작업의 turn 으로 지시를 한 번 보낸다. */
    TurnOutcome sendScheduled(CurrentUser evaluation, Long conversationId, String text, Instant deadline) {
        return drive(evaluation, conversationId, deadline, () -> {
            TurnHandle handle = turns.open(evaluation.id(), conversationId);
            try {
                chat.runScheduledTurn(evaluation, conversationId, handle, text,
                    new TurnIntent.Scheduled("예약 작업을 시작했어요", null, null, false, true, null), started(conversationId));
            } finally {
                turns.close(handle);
            }
        }, null);
    }


    private TurnOutcome drive(CurrentUser evaluation, Long conversationId, Instant deadline, Runnable action, BooleanSupplier during) {
        int rootsBefore = observer.roots(conversationId).size();
        CompletableFuture<Void> sent = new CompletableFuture<>();
        background.start("quality-send-" + conversationId, () -> {
            try {
                action.run();
                sent.complete(null);
            } catch (RuntimeException ex) {
                sent.completeExceptionally(ex);
            }
        });
        if (during != null) {
            waitUntil(deadline, () -> sent.isDone() || during.getAsBoolean());
        }
        if (!waitUntil(deadline, sent::isDone)) {
            // 마감 때 아직 turn 을 열지 않았거나 실행 번호가 붙기 전일 수 있다. 끝날 때까지 되풀이해 멈춰, 늦게 열린 turn 도 제출 즉시 멈춘다.
            waitUntil(clock.instant().plus(STOP_GRACE), () -> {
                if (sent.isDone()) {
                    return true;
                }
                stopConversation(evaluation, conversationId);
                return false;
            });
            return TurnOutcome.TIMED_OUT;
        }
        try {
            sent.join();
            return TurnOutcome.DONE;
        } catch (RuntimeException ex) {
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            // 실행 실패는 실행 줄에 남아 판정이 그 줄의 오류 코드로 읽는다. 실행 줄이 생기기 전의 거절은 BUSY 가 아니면 REJECTED 다.
            log.info("평가 문항이 예외로 끝났다 conversationId={} cause={}", conversationId, cause.toString());
            if (cause instanceof ApiException api && BUSY.contains(api.code())) {
                return TurnOutcome.BUSY;
            }
            return observer.roots(conversationId).size() == rootsBefore ? TurnOutcome.REJECTED : TurnOutcome.DONE;
        }
    }


    /**
     * 도는 turn 을 멈추고, 대화의 루트마다 부모 없이 맡긴 실행과 도는 위임 자식을 멈춘다. 이미 끝났으면 아무것도 하지 않는다.
     *
     * <p>중지한 뒤에는 대기하던 글이 저절로 가므로, 남은 대기 글이 새 turn 을 열지 않게 먼저 대기 줄을 멈춘다.
     *
     * <p>turn 을 열었지만 실행 번호가 붙기 전이면 취소 표시만 켠다. Hermes run 이 제출되는 즉시 그 표시를 보고 멈춘다.
     */
    void stopConversation(CurrentUser evaluation, Long conversationId) {
        try {
            pending.hold(evaluation, conversationId);
        } catch (RuntimeException ex) {
            log.warn("평가 대화의 대기 줄을 멈추지 못했다 conversationId={}", conversationId, ex);
        }
        TurnMark mark = turns.markOf(conversationId);
        if (mark.running() && mark.executionId() == null) {
            turns.findByConversation(conversationId).ifPresent(turns::cancel);
        }
        if (mark.executionId() != null) {
            try {
                chat.stop(evaluation, mark.executionId());
            } catch (ApiException ignored) {
                // 그 사이 끝났다.
            }
        }
        for (AgentExecution root : observer.roots(conversationId)) {
            try {
                delegations.stopUnparented(root.id());
                delegations.stopRunningChildrenOf(root.id());
            } catch (RuntimeException ex) {
                log.warn("평가 대화의 위임 자식을 멈추지 못했다 rootExecutionId={}", root.id(), ex);
            }
        }
    }


    /** 대화에 도는 turn 이 없어질 때까지 기다린다. 사용자 실행 자리를 다음 문항과 겹쳐 쓰지 않게 한다. */
    void settle(CurrentUser evaluation, Long conversationId) {
        settle(evaluation, conversationId, false);
    }


    /**
     * 대화에 도는 turn 이 없어질 때까지 기다린다. {@code stopWork} 가 참이면 그 뒤 아직 도는 맡긴 일도 멈춘다. 마지막 차례가 답만 기다린 문항은 맡긴 일이
     * 질문 카드나 승인 카드로 멈춰 끝나지 않을 수 있어, 끝나기를 기다리지 않고 멈춰 비용을 줄인다(mid-turn-message 설계 「품질 묶음」).
     */
    void settle(CurrentUser evaluation, Long conversationId, boolean stopWork) {
        if (!waitUntil(clock.instant().plus(STOP_GRACE), () -> !turns.markOf(conversationId).running())) {
            log.warn("평가 대화에 turn 이 아직 돈다 conversationId={}", conversationId);
            stopConversation(evaluation, conversationId);
        } else if (stopWork) {
            stopConversation(evaluation, conversationId);
        }
    }


    /** 동작 거절로 멈춘 문항의 사용량을 읽기 전에 루트와 맡긴 일의 종료 기록을 기다린다. */
    boolean awaitStopped(Long conversationId) {
        return waitUntil(clock.instant().plus(STOP_GRACE), () -> !running(conversationId)
            && observer.roots(conversationId).stream().noneMatch(root -> root.status() == ExecutionStatus.RUNNING)
            && observer.delegationSettled(conversationId));
    }


    /** 그 대화에서 처음 시작한 실행 번호를 한 번 꺼낸다. 문항 첫 차례의 응답 시간을 읽는 데 쓴다. 실행 전에 거절됐으면 null 이다. */
    Long takeFirstStarted(Long conversationId) {
        return conversationId == null ? null : firstStarted.remove(conversationId);
    }


    /** {@code started} 사건에서 그 대화의 첫 실행 번호를 받아 둔다. 뒤 차례와 자동 turn 의 번호는 덮지 않는다. */
    private Consumer<ChatEvent> started(Long conversationId) {
        return event -> {
            if (conversationId != null && ChatEvent.STARTED.equals(event.type()) && event.executionId() != null) {
                firstStarted.putIfAbsent(conversationId, event.executionId());
            }
        };
    }


    /** 대화에 도는 turn 이 있는가. */
    boolean running(Long conversationId) {
        return turns.markOf(conversationId).running();
    }


    /** 조건이 참이 되면 참, 마감까지 참이 되지 않으면 거짓이다. */
    boolean waitUntil(Instant deadline, BooleanSupplier condition) {
        Duration interval = properties.current().pollInterval();
        while (true) {
            if (condition.getAsBoolean()) {
                return true;
            }
            if (!clock.instant().isBefore(deadline)) {
                return false;
            }
            try {
                Thread.sleep(interval);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }
}
