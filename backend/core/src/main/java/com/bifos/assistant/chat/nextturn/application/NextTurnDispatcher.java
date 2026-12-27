package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.modelchoice.application.service.FollowedModelTiers;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.nextturn.application.dto.WakeRetryDue;
import com.bifos.assistant.chat.nextturn.application.port.HeldContinuations;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.TurnSteers;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.TurnClosed;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.UnreadablePendingMessagesException;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.deploy.application.dto.DeployIntakeReopened;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

/**
 * turn 이 닫힐 때, 위임이 끝났을 때, 서버가 뜰 때 다음 turn 을 정한다.
 *
 * <p>다음 turn 을 정하는 자리는 이것 하나다(ADR-048). 리스너를 여럿 걸면 같은 순간에 turn 잠금을 다투고 순서가 등록
 * 순서에 달리기 때문이다. 잠금은 {@link TurnCancellation} 의 메모리 맵이라 서버 하나를 전제로 한다.
 *
 * <p>미뤄 둔 로그인 뒤 이어 가기를 먼저 보고, 그다음 대기 메시지, 보낼 것이 없으면 끝난 위임 결과를 본다. 사용자의 말이 위임 결과보다 먼저 간다.
 * 이어 가기는 사람이 마친 로그인에서 이어지는 앞 답의 나머지라 그 뒤에 보낸 말보다 먼저 간다(multi-task-card 설계 「비서의 먼저 로그인(PR4)」).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NextTurnDispatcher {

    /**
     * 보내려다 실패했는데 대기 줄을 멈추지도 못한 대화에서 대기 메시지 turn 을 다시 열지 않고 기다리는 시간이다.
     *
     * <p>행이 멈추지 않은 채 남으므로, 기다리지 않으면 그 turn 을 닫는 자리에서 같은 행으로 곧바로 다시 열어 같은 실패를
     * 쉬지 않고 되풀이한다. 이 시간이 지난 뒤의 turn 닫기, 위임 종료 사건, 더하기, 기동 확인이 다시 시도한다.
     */
    static final Duration FAILURE_BACKOFF = Duration.ofSeconds(30);

    private final TurnCancellation turns;
    private final DelegationWakeService wake;
    private final PendingMessageStore pendingMessages;
    private final ConversationRepository conversations;
    private final AppUserRepository users;
    private final ChatService chat;
    private final ConversationEventHub hub;
    private final BackgroundTasks backgroundTasks;
    private final TurnSteers steers;
    private final FollowedModelTiers followedTiers;
    private final ConversationEntry entry;
    private final DeployIntake intake;
    private final List<HeldContinuations> held;
    /** 판단 서비스가 다음 차례를 열려고 이것을 부르므로 부를 때 꺼낸다. */
    private final ObjectProvider<MidTurnJudgeService> judges;

    private final Clock clock;

    /** 대기 줄을 멈추지 못한 대화와 그 시각이다. 메모리에만 두며 서버가 다시 뜨면 사라진다. */
    private final Map<Long, Instant> unheldFailures = new ConcurrentHashMap<>();


    @PostConstruct
    void listenToTurnClose() {
        turns.addCloseListener(this::onTurnClosed);
    }


    /**
     * turn 이 닫히면 다음 turn 을 정한다. 중지로 닫혔어도 대기하던 글을 여기서 한 번 보낸다(mid-turn-message 스펙 DECISION28).
     *
     * <p>「그만해」 글로 멈췄거나 전달됐는지 모르는 글이 돌아온 줄은 잠금을 풀기 전에 이미 멈췄다. 그때는 멈췄다고 화면에 알린다.
     *
     * <p>알리다 실패해도 다음 turn 은 정한다. 알림 때문에 위임 결과 깨우기까지 건너뛰지 않는다.
     */
    void onTurnClosed(TurnClosed closed) {
        Long conversationId = closed.conversationId();
        if (closed.stopped()) {
            try {
                notifyHeld(conversationId);
            } catch (RuntimeException ex) {
                log.warn("대기 줄이 멈췄다고 알리지 못했다 conversationId={}", conversationId, ex);
            }
        }
        tryNext(conversationId);
    }


    private void notifyHeld(Long conversationId) {
        if (!pendingMessages.read(conversationId).held()) {
            return;
        }
        conversations
            .findById(conversationId)
            .ifPresent(conversation -> hub.publish(conversationId, ChatEvent.pending(conversation.publicId())));
    }


    /**
     * 위임이 끝났으면 다음 turn 을 정한다. 이 사건에서 다음 turn 을 정한 뒤 하위 작업을 마무리해야, 도구 응답을 기다리는 일이 먼저 결과를 받아 간다.
     * 실행 번호가 빈 사건(Hermes 내장 위임의 끝)도 대화 번호만 보고 같게 다룬다.
     */
    @EventListener
    @Order(Ordered.LOWEST_PRECEDENCE - 1)
    public void onDelegationFinished(DelegationFinished event) {
        if (event.conversationId() != null) {
            tryNext(event.conversationId());
        }
    }


    /** 사용자 실행 한도로 미룬 위임 결과 자동 turn 을 다시 시도한다. {@link DelegationWakeService} 가 예약해 낸다. */
    @EventListener
    public void onWakeRetryDue(WakeRetryDue event) {
        if (event.conversationId() != null) {
            tryNext(event.conversationId());
        }
    }


    /**
     * 기동 전에 보내지 못한 대기 메시지나 전하지 못한 결과가 있는 대화를 차례로 이어 준다.
     *
     * <p>{@link RestartReconciler} 의 묻기가 시작한 뒤에 돈다. run 번호가 없어 그때 FAILED 로 적힌 위임 실행의 결과는
     * 이 깨우기가 전한다. {@link RestartReconciler} 가 turn 잠금을 잡은 대화는 건너뛰고, 그 잠금이 풀릴 때 닫기
     * 리스너로 다시 온다. 멈춰 둔 대기 줄은 그대로 둔다.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Order(10)
    public void dispatchAfterStartup() {
        Set<Long> conversationIds = new LinkedHashSet<>(pendingMessages.conversationsReadyToSend());
        conversationIds.addAll(wake.conversationsToWake());
        held.forEach(source -> conversationIds.addAll(source.conversations()));
        for (Long conversationId : conversationIds) {
            try {
                tryNext(conversationId);
            } catch (RuntimeException ex) {
                // 한 대화가 실패해도 나머지 대화는 이어 준다.
                log.warn("기동 뒤 대화를 깨우지 못했다 conversationId={}", conversationId, ex);
            }
        }
    }


    /**
     * 이어지는 실행(대기 메시지, 위임 결과, 승인 결과)을 여는 자리다. 배포가 끊길 일이 없다는 답을 받은 뒤에는 열지 않고 저장된 채 둔다. 받지
     * 않기가 풀리면 {@link #onIntakeReopened} 가 다시 연다(무중단 배포 스펙 REQ4). 입장권은 turn 잠금을 잡을 때까지 쥔다.
     */
    public void tryNext(Long conversationId) {
        Optional<Admission> admitted = intake.admitFollowUp();
        if (admitted.isEmpty()) {
            log.info("배포 중이라 다음 turn 을 풀린 뒤로 미룬다 conversationId={}", conversationId);
            return;
        }
        try (Admission admission = admitted.get()) {
            resettleSteer(conversationId);
            if (startHeld(conversationId) || tryPendingOrSkipUnreadable(conversationId)) {
                return;
            }
            wake.tryWake(conversationId);
        }
    }


    /** 미뤄 둔 이어 가기를 연다. 실패해도 대기 메시지와 결과는 정한다. */
    private boolean startHeld(Long conversationId) {
        for (HeldContinuations source : held) {
            try {
                if (source.start(conversationId)) {
                    return true;
                }
            } catch (RuntimeException ex) {
                log.warn("미뤄 둔 이어 가기를 열지 못했다 conversationId={}", conversationId, ex);
            }
        }
        return false;
    }


    /** 받지 않기가 풀리면 미뤄 둔 대기 메시지와 결과를 기동 뒤와 같은 차례로 이어 준다. 운영 요청 스레드를 붙잡지 않게 따로 돈다. */
    @EventListener
    public void onIntakeReopened(DeployIntakeReopened event) {
        try {
            backgroundTasks.start("deploy-reopened-" + event.pauseId(), this::dispatchAfterStartup);
        } catch (RuntimeException | Error ex) {
            log.warn("받지 않기가 풀린 뒤 대화를 깨우지 못했다 pauseId={}", event.pauseId(), ex);
        }
    }


    /** 정리하다 실패한 steer 말풍선이 있으면 다음 turn 을 정하기 전에 다시 정리한다(ADR-20261116 / run-steer). */
    private void resettleSteer(Long conversationId) {
        try {
            steers.retryFailed(conversationId);
        } catch (RuntimeException ex) {
            log.warn("steer 말풍선을 다시 정리하지 못했다 conversationId={}", conversationId, ex);
        }
    }


    private void sweepJudgments(Long conversationId) {
        try {
            judges.getObject().sweepStale(conversationId);
        } catch (RuntimeException ex) {
            log.warn("남은 판단 표시를 정리하지 못했다 conversationId={}", conversationId, ex);
        }
    }


    /** 대기 줄이 깨졌으면 경고만 남기고 거짓이다. 그 대화의 위임 결과까지 막으면 안 된다. */
    private boolean tryPendingOrSkipUnreadable(Long conversationId) {
        try {
            return tryPending(conversationId);
        } catch (UnreadablePendingMessagesException ex) {
            log.warn("대기 줄을 읽지 못해 보내지 않는다 conversationId={}", conversationId, ex);
            return false;
        }
    }


    /**
     * 보낼 대기 메시지가 있으면 turn 잠금을 잡고 새 가상 스레드에서 보낸다.
     *
     * <p>대기 줄을 멈추지 못한 대화는 {@link #FAILURE_BACKOFF} 동안 열지 않고 거짓을 돌려준다. 그동안에도 위임 결과는
     * 전한다.
     *
     * <p>사용자 실행 한도에 닿으면 기다리지 않는다(ADR-069). 대기 줄을 멈추고 그 대화에 {@code USER_BUSY} 를 알린다. 그대로
     * 두면 이 대화의 turn 이 닫힐 때까지 보낼 계기가 없고, 사용자의 다른 대화가 끝나도 이 대화는 다시 불리지 않는다.
     * 사용자가 화면에서 다시 보낸다.
     *
     * @return 대기 메시지가 이 대화의 다음 turn 을 차지했다. 도는 turn 때문에 잠금을 잡지 못한 때도 참이다. 그
     * turn 이 닫힐 때 다시 온다. 사용자 실행 한도로 대기 줄을 멈춘 때도 참이다
     */
    private boolean tryPending(Long conversationId) {
        PendingMessages waiting = pendingMessages.read(conversationId);
        if (waiting.blockedBySteering()) {
            // 끼우기 답이나 판단, 멈춤을 기다리는 사용자 글이 있다. 위임 결과 turn 이 그 글을 앞지르지 않게 차례를 붙잡는다.
            // 답을 받은 쪽이 다시 이 자리를 부른다(ADR-20261116 / run-steer, mid-turn-message 설계 DECISION7). 판단 스레드가 없는데 오래 남은 표시는 정리한다
            sweepJudgments(conversationId);
            return true;
        }
        if (!waiting.sendable()) {
            return false;
        }
        if (inFailureBackoff(conversationId)) {
            return false;
        }
        Optional<Conversation> found = conversations.findById(conversationId);
        if (found.isEmpty() || found.get().deletedAt() != null) {
            return false;
        }
        Conversation conversation = found.get();
        Optional<AppUser> user = users.findById(conversation.userId());
        if (user.isEmpty()) {
            log.warn("대화 주인이 없어 대기 메시지를 보내지 않는다 conversationId={}", conversationId);
            return false;
        }
        AppUser owner = user.get();
        // 쓸 계정이 다른 글은 줄에 남아 이 turn 이 닫힐 때 다시 여기로 온다. 보내는 쪽(ChatService)도 같은 규칙으로 고른다
        List<Long> ids = waiting.forOneAccount(followedTiers::accountOfRoot).batchIds();
        CurrentUser current = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
        if (!entry.writable(current, conversation)) {
            // 보관함 대화에 배포 전부터 남은 대기 줄은 보내지 않고 멈춘다(single-chat-ui design DECISION31). 사람이 그 대화에서 보고
            // 취소한다. 그 대화의 위임 결과는 막지 않으므로 거짓을 돌려 깨우기로 넘어간다.
            holdUnsent(conversation, ids);
            return false;
        }
        TurnHandle handle;
        try {
            handle = turns.open(owner.id(), conversationId);
            handle.markOpenedAt(clock.instant());
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.CONVERSATION_BUSY) {
                return true;
            }
            if (ex.code() == ErrorCode.USER_BUSY) {
                log.info("사용자 실행 한도에 닿아 대기 줄을 멈췄다 conversationId={}", conversationId);
                holdUnsent(conversation, ids);
                hub.publish(conversationId, ChatEvent.error(ErrorCode.USER_BUSY.name(), ex.getMessage()));
                return true;
            }
            throw ex;
        }
        try {
            backgroundTasks.start(
                "pending-turn-" + conversationId, () -> runQueuedTurn(current, conversation, handle, ids));
        } catch (RuntimeException | Error ex) {
            log.warn("대기 메시지 turn 스레드를 띄우지 못했다 conversationId={}", conversationId, ex);
            turns.close(handle);
        }
        return true;
    }


    /**
     * 대기 메시지 turn 을 돌리고 잠금을 푼다.
     *
     * <p>사용자 메시지를 저장하기 전에 실패하면 대기 글이 그대로 남는다. 잠금을 풀기 전에 그 줄을 멈춰 둔다. 그대로
     * 닫으면 닫기 리스너가 같은 행으로 곧바로 다시 열어 같은 실패를 되풀이한다. 멈추지도 못하면 잠금을 풀기 전에 실패
     * 시각을 적어 한동안 다시 열지 않는다.
     */
    private void runQueuedTurn(CurrentUser owner, Conversation conversation, TurnHandle handle, List<Long> ids) {
        Long conversationId = conversation.id();
        try {
            chat.runPendingMessages(owner, conversationId, handle, event -> hub.publish(conversationId, event));
            unheldFailures.remove(conversationId);
        } catch (ApiException ex) {
            log.warn("대기 메시지 turn 이 실패했다 conversationId={} code={}", conversationId, ex.code(), ex);
            hub.publish(conversationId, ChatEvent.error(ex.code().name(), ex.getMessage()));
            holdUnsent(conversation, ids);
        } catch (RuntimeException ex) {
            log.error("대기 메시지 turn 이 예외로 끝났다 conversationId={}", conversationId, ex);
            hub.publish(conversationId, ChatEvent.error(ErrorCode.INTERNAL_ERROR.name(), "internal error"));
            holdUnsent(conversation, ids);
        } finally {
            turns.close(handle);
        }
    }


    /**
     * 이 turn 이 보내려던 글이 하나라도 남아 있으면 그 대화의 대기 줄을 멈춰 둔다. 보낸 뒤의 실패는 남은 글이 없다.
     *
     * <p>남았는지 보는 것과 멈추는 것은 대화 줄을 잠근 한 트랜잭션이다. 그 사이 모두 취소됐으면 멈추지 않는다.
     */
    private void holdUnsent(Conversation conversation, List<Long> ids) {
        try {
            if (!pendingMessages.holdIfAnyLeft(conversation.id(), ids)) {
                return;
            }
            hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
        } catch (RuntimeException ex) {
            // 남았는지 모르거나 멈추지 못했다. 쉬지 않고 다시 여는 것보다 잠시 늦게 보내는 편이 낫다.
            log.warn("보내지 못한 대기 메시지를 멈춰 두지 못했다 conversationId={}", conversation.id(), ex);
            unheldFailures.put(conversation.id(), Instant.now(clock));
        }
    }


    private boolean inFailureBackoff(Long conversationId) {
        Instant failedAt = unheldFailures.get(conversationId);
        if (failedAt == null) {
            return false;
        }
        if (failedAt.plus(FAILURE_BACKOFF).isAfter(Instant.now(clock))) {
            return true;
        }
        unheldFailures.remove(conversationId, failedAt);
        return false;
    }
}
