package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.dto.BrowserTurnHold;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.nextturn.application.port.HeldContinuations;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 비서 turn 이 띄운 카드를 종류와 상관없이 사람이 마쳤거나 저장한 로그인으로 다시 로그인하면, 대화 종류와 상관없이 같은 대화에서 사용자 메시지 없이
 * 이어 간다. 정해 둔 글은 Hermes 입력에만 쓰고, 답은 카드가 있던 답의 이어짐으로 저장한다(multi-task-card 설계 「비서의 먼저 로그인(PR4)」,
 * 스펙 DECISION26, DECISION35). 하위 작업 실행의 넘기기는 여기를 거치지 않고 그 하위 작업이 다시 실행된다.
 *
 * <p>카드를 마쳤는데 그 카드를 띄운 turn 이 아직 돌거나 배포가 새 실행을 받지 않으면 이어 가는 turn 을 열 수 없다. 미뤄 두고, 그 대화의
 * 다음 turn 을 정하는 자리({@code NextTurnDispatcher})가 turn 이 닫히거나 받지 않기가 풀릴 때 대기 메시지보다 먼저 연다({@link #resumeWhenIdle},
 * {@link HeldContinuations}). 미룬 것은 메모리에만 있어 서버가 다시 뜨면 사라지고, 열린 카드가 남아 사람이 「다 했어요」 로 이어 간다.
 */
@Slf4j
@Service
public class HandoffLoginContinuation implements HeldContinuations {

    private static final String RESUME_FAILED = "작업을 이어 가지 못했어요. 다시 맡겨 주세요.";

    private final ConversationAccess access;
    private final AgentService agents;
    private final TurnCancellation turns;
    private final ChatService chat;
    private final ConversationEventHub events;
    private final ConversationNotices notices;
    private final BackgroundTasks tasks;
    private final DeployIntake intake;
    private final HandoffLoginTurns loginTurns;
    /** 대화가 바쁘거나 배포 중이라 미룬 이어 가기다. 같은 대화에서 다른 사이트의 카드가 함께 미뤄질 수 있어 대화마다 미룬 순서대로 둔다. 큐는 맵의 그 칸을 잡고만 고친다. */
    private final Map<Long, Deque<Deferred>> deferred = new ConcurrentHashMap<>();
    /** 사람이나 서버가 마쳤고 닫기만 남은 카드다. 이어 가거나 열지 못할 때까지 둔다. */
    private final Set<UUID> finished = ConcurrentHashMap.newKeySet();
    private final ApplicationEventPublisher publisher;


    /**
     * 미룬 이어 가기와 그것이 끝내 열리지 못했을 때 할 일이다.
     *
     * @param held 열 때까지 붙잡은 브라우저 차례 자리의 표
     */
    private record Deferred(LoginContinuationRequest continuation, Runnable onClosed, Optional<BrowserTurnHold> held) {
    }


    HandoffLoginContinuation(
        ConversationAccess access,
        AgentService agents,
        TurnCancellation turns,
        ChatService chat,
        ConversationEventHub events,
        ConversationNotices notices,
        BackgroundTasks tasks,
        DeployIntake intake,
        HandoffLoginTurns loginTurns,
        ApplicationEventPublisher publisher) {
        this.access = access;
        this.agents = agents;
        this.turns = turns;
        this.chat = chat;
        this.events = events;
        this.notices = notices;
        this.tasks = tasks;
        this.intake = intake;
        this.loginTurns = loginTurns;
        this.publisher = publisher;
    }


    /**
     * 카드를 닫고 같은 대화에서 이어 간다. 이어 가기는 돌던 일에서 이어지는 실행이라, 배포가 끊길 일이 없다고 답한 뒤면 카드를 닫기 전에
     * {@code SERVICE_UPDATING} 으로 거절해 카드를 남긴다(무중단 배포 스펙 REQ4). 입장권은 이어 가기가 끝날 때까지 쥐어 배포가 기다리게 한다.
     *
     * @throws ApiException 그 대화에 도는 turn 이 있으면 {@code CONVERSATION_BUSY}. 카드는 닫지 않는다
     */
    public HandoffCloseResult resume(LoginContinuationRequest continuation) {
        CurrentUser user = continuation.user();
        Long conversationId = continuation.conversationId();
        var conversation = access.requireOwn(user, conversationId);
        var agent = agents.requireById(conversation.agentId());
        agents.requireStartable(user, agent.code());
        Admission admission = intake.admitFollowUp()
            .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_UPDATING, "the service is updating"));
        boolean started = false;
        boolean closed = false;
        try {
            TurnHandle handle = turns.open(user.id(), conversationId);
            // 카드를 닫은 뒤 이어 가는 turn 의 루트 실행이 생길 때까지 카드를 띄운 실행의 브라우저 차례 자리를 붙잡는다
            Optional<BrowserTurnHold> held = loginTurns.hold(user.id(), continuation.originExecutionId());
            try {
                if (!continuation.close().getAsBoolean()) {
                    return HandoffCloseResult.ALREADY_CLOSED;
                }
                closed = true;
                tasks.start("login-continuation-" + conversationId, () -> run(continuation, handle, admission, held));
                started = true;
                return HandoffCloseResult.RESUMED;
            } finally {
                if (!started) {
                    if (closed) {
                        // 자리를 놓기 전에 카드를 되돌린다. 먼저 놓으면 카드도 실행도 없는 사이에 다음 일이 자리를 받는다
                        giveBack(continuation);
                    }
                    held.ifPresent(hold -> loginTurns.release(user.id(), hold));
                    turns.close(handle);
                }
            }
        } finally {
            if (!started) {
                admission.close();
            }
        }
    }


    /**
     * 카드 없이 서버가 같은 대화에서 정해 둔 글로 이어 간다. 결제 넘기기의 묶음이 내역 읽기와 다시 맞추기를 비서에게 시킬 때 쓴다
     * (docs/features/connectors/payment-handoff/design.md 의 「두 경계」). 그 대화에 도는 turn 이 있으면 닫힐 때 연다.
     *
     * @param ready 열기 직전에 묻는다. 미뤘다가 여는 때도 다시 묻고, 거짓이면 열지 않고 버린다
     * @param started 이어 가는 실행이 생기면 그 번호를 받는다
     * @return 이어 가는 turn 을 열었거나 미뤘으면 참
     */
    public boolean continueQuietly(CurrentUser user, Long conversationId, Long originExecutionId, String text, BooleanSupplier ready,
        LongConsumer started) {
        return resumeWhenIdle(new LoginContinuationRequest(user, conversationId, originExecutionId, text, ready).whenStarted(started), () -> {
        });
    }


    /** 열기 직전에 물을 조건이 없는 이어 가기다. */
    public boolean continueQuietly(CurrentUser user, Long conversationId, Long originExecutionId, String text) {
        return continueQuietly(user, conversationId, originExecutionId, text, () -> true, executionId -> {
        });
    }


    /**
     * 그 대화에 도는 turn 이 있으면 닫힐 때 이어 간다. 카드는 그때 닫는다. 같은 카드의 이어 가기를 이미 미뤘으면 더 미루지 않는다.
     *
     * @param onClosed 그 사이 카드가 닫히지 않았는데 이어 가지 못하면 부른다. 카드를 띄워 사람이 이어 가게 한다
     * @return 이어 가는 turn 을 열었거나 미뤘으면 참. 카드가 이미 닫혔거나 열 수 없으면 거짓이다
     */
    public boolean resumeWhenIdle(LoginContinuationRequest continuation, Runnable onClosed) {
        try {
            if (resume(continuation) == HandoffCloseResult.ALREADY_CLOSED) {
                return false;
            }
            return true;
        } catch (ApiException ex) {
            if (!deferrable(ex)) {
                throw ex;
            }
            Deferred waiting = new Deferred(continuation, onClosed,
                loginTurns.holdDeferred(continuation.user().id(), continuation.originExecutionId()));
            if (!defer(continuation.conversationId(), waiting, false)) {
                release(waiting);
            }
            // 넣는 사이에 turn 이 닫혔거나 받지 않기가 풀렸으면 다음 turn 을 정하는 자리가 이미 지나갔다. 도는 turn 이 없으면 한 번 더 연다.
            // 아직 바쁘거나 배포 중이면 start 가 그대로 다시 미룬다
            if (!turns.markOf(continuation.conversationId()).running()) {
                start(continuation.conversationId());
            }
            return true;
        }
    }


    /**
     * 마침을 받아 두고 답이 끝나기를 기다리는 카드인가. 줄은 아직 열려 있지만 사람이 더 할 것이 없으므로 사람 차지로 세지 않는다. 세면 같은 대화의 도는 답이 그 카드를
     * 기다리고, 카드는 그 답이 끝나야 닫혀 서로 기다린다.
     */
    public boolean finished(UUID card) {
        return card != null && finished.contains(card);
    }


    @Override
    public Set<Long> conversations() {
        return Set.copyOf(deferred.keySet());
    }


    /**
     * 그 대화에 미룬 이어 가기가 있으면 미룬 순서대로 하나를 연다. 남은 것은 그 turn 이 닫힌 뒤 다음 차례에 연다. 그사이 카드가 닫힌 것은 건너뛴다. 다시 바쁘거나
     * 배포 중이면 맨 앞에 되돌려 다음 차례까지 둔다. 그 밖의 까닭으로 열지 못하면 카드를 띄우는 일을 부르고 다음 것을 본다.
     */
    @Override
    public boolean start(Long conversationId) {
        for (Deferred waiting = take(conversationId); waiting != null; waiting = take(conversationId)) {
            try {
                boolean resumed = resume(waiting.continuation()) == HandoffCloseResult.RESUMED;
                settled(waiting);
                release(waiting);
                if (resumed) {
                    return true;
                }
                continue;
            } catch (ApiException ex) {
                if (deferrable(ex)) {
                    if (!defer(conversationId, waiting, true)) {
                        release(waiting);
                    }
                    return true;
                }
                log.warn("미룬 로그인 뒤 이어 가기를 열지 못했다 conversationId={} code={}", conversationId, ex.code());
            } catch (RuntimeException ex) {
                log.warn("미룬 로그인 뒤 이어 가기를 열지 못했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
            }
            settled(waiting);
            release(waiting);
            waiting.onClosed().run();
            ownerChanged(waiting);
        }
        return false;
    }


    /** 미룬 이어 가기를 열었거나 끝내 열지 못했다. 카드가 열린 채 남으면 다시 사람 차지로 센다. */
    private void settled(Deferred waiting) {
        if (waiting.continuation().card() != null) {
            finished.remove(waiting.continuation().card());
        }
    }


    /** 카드 줄은 바뀌지 않았지만 사람 차지인지가 달라졌다. 차례 줄이 다시 읽게 한다. */
    private void ownerChanged(Deferred waiting) {
        if (waiting.continuation().card() != null) {
            publisher.publishEvent(new BrowserOwnerChanged(waiting.continuation().user().id()));
        }
    }


    /** 미루는 동안 붙잡은 자리를 놓는다. 이어 가기를 열었으면 그 이어 가기가 따로 붙잡고 있어 자리는 남는다. */
    private void release(Deferred waiting) {
        waiting.held().ifPresent(hold -> loginTurns.release(waiting.continuation().user().id(), hold));
    }


    /** @return 미뤘으면 참. 같은 카드의 이어 가기가 이미 기다리면 거짓이다 */
    private boolean defer(Long conversationId, Deferred waiting, boolean first) {
        boolean[] added = new boolean[1];
        UUID card = waiting.continuation().card();
        deferred.compute(conversationId, (id, queue) -> {
            Deque<Deferred> next = queue == null ? new ArrayDeque<>() : queue;
            if (card != null && next.stream().anyMatch(other -> card.equals(other.continuation().card()))) {
                return next;
            }
            added[0] = true;
            if (card != null) {
                finished.add(card);
            }
            if (first) {
                next.addFirst(waiting);
            } else {
                next.addLast(waiting);
            }
            return next;
        });
        if (added[0]) {
            ownerChanged(waiting);
        }
        return added[0];
    }


    /** 그 대화에서 가장 먼저 미룬 이어 가기를 꺼낸다. 비면 칸을 지운다. */
    private Deferred take(Long conversationId) {
        Deferred[] taken = new Deferred[1];
        deferred.computeIfPresent(conversationId, (id, queue) -> {
            taken[0] = queue.pollFirst();
            return queue.isEmpty() ? null : queue;
        });
        return taken[0];
    }


    /** 대화가 바쁘거나 배포가 새 실행을 받지 않는 동안이라 뒤에 다시 열 수 있는 거절이다. */
    private static boolean deferrable(ApiException ex) {
        return ex.code() == ErrorCode.CONVERSATION_BUSY || ex.code() == ErrorCode.SERVICE_UPDATING;
    }


    /** 닫은 넘기기를 되돌린다. 되돌리지 못해도 대화의 자리와 입장권은 놓아야 하므로 로그만 남긴다. */
    private static void giveBack(LoginContinuationRequest continuation) {
        if (continuation.giveBack() == null) {
            return;
        }
        try {
            continuation.giveBack().reopen().run();
        } catch (RuntimeException ex) {
            log.warn("이어 가지 못한 넘기기를 되돌리지 못했다 conversationId={} kind={}", continuation.conversationId(), ex.getClass().getSimpleName());
        }
    }


    private void run(LoginContinuationRequest continuation, TurnHandle handle, Admission admission, Optional<BrowserTurnHold> held) {
        Long conversationId = continuation.conversationId();
        Long userId = continuation.user().id();
        boolean[] started = new boolean[1];
        try (admission) {
            // 카드 로그인이 잠금을 놓은 뒤에 비서를 깨운다. 먼저 깨우면 첫 화면 도구가 로그인 진행 중으로 거절된다
            loginTurns.awaitLoginSettled(userId, continuation.originExecutionId());
            chat.runContinuation(continuation.user(), conversationId, handle, continuation.text(), continuation.originExecutionId(),
                event -> {
                    // 루트 실행이 생기면 Hermes 로 보내기 전에 카드를 띄운 turn 의 브라우저 차례 자리를 물려받는다
                    if (ChatEvent.STARTED.equals(event.type())) {
                        started[0] = true;
                        if (continuation.started() != null) {
                            continuation.started().accept(event.executionId());
                        }
                        loginTurns.continued(continuation.user().id(), continuation.originExecutionId(), event.executionId());
                    }
                    events.publish(conversationId, event);
                });
        } catch (RuntimeException ex) {
            log.warn("로그인 뒤 이어 가기에 실패했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
            ErrorCode code = ex instanceof ApiException api ? api.code() : ErrorCode.INTERNAL_ERROR;
            String failed = continuation.giveBack() != null && !started[0] ? continuation.giveBack().notice()
                : continuation.failedNotice() != null ? continuation.failedNotice() : RESUME_FAILED;
            events.publish(conversationId, ChatEvent.error(code.name(), failed));
            notices.post(conversationId, failed);
        } finally {
            if (!started[0]) {
                giveBack(continuation);
            }
            // 넘기기 전에 끝났으면 붙잡은 자리를 놓는다. 이미 넘겼으면 놓을 것이 없다
            held.ifPresent(hold -> loginTurns.release(userId, hold));
            turns.close(handle);
        }
    }
}
