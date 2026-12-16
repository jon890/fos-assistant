package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.nextturn.application.port.HeldContinuations;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.orchestration.plan.application.WorkPlanStarts;
import com.bifos.assistant.orchestration.plan.application.dto.LoginStart;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 비서 turn 이 띄운 로그인이나 연결 카드를 사람이 마쳤거나 저장한 로그인으로 다시 로그인하면, 대화 종류와 상관없이 같은 대화에서 사용자 메시지 없이
 * 이어 간다. 정해 둔 글은 Hermes 입력에만 쓰고, 답은 카드가 있던 답의 이어짐으로 저장한다(multi-task-card 설계 「비서의 먼저 로그인(PR4)」,
 * 스펙 DECISION26, DECISION35). 하위 작업 실행의 넘기기는 여기를 거치지 않고 그 하위 작업이 다시 실행된다.
 *
 * <p>다시 로그인이 뒤에서 끝났는데 카드를 띄운 turn 이 아직 돌거나 배포가 새 실행을 받지 않으면 이어 가는 turn 을 열 수 없다. 미뤄 두고, 그 대화의
 * 다음 turn 을 정하는 자리({@code NextTurnDispatcher})가 turn 이 닫히거나 받지 않기가 풀릴 때 대기 메시지보다 먼저 연다({@link #resumeWhenIdle},
 * {@link HeldContinuations}). 미룬 것은 메모리에만 있어 서버가 다시 뜨면 사라지고, 열린 카드가 남아 사람이 「다 했어요」 로 이어 간다.
 */
@Slf4j
@Service
public class HandoffLoginContinuation implements HeldContinuations {

    private static final String RESUME_FAILED = "로그인 뒤 작업을 이어 가지 못했어요. 다시 맡겨 주세요.";
    /** 웹 {@code handoff.ts} 의 {@code LOGIN} 「다 했어요」 글의 가운데 문장과 같다. */
    private static final String LOGIN_DONE = "로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.";
    /** 웹 {@code handoff.ts} 의 {@code CONNECTION} 「다 했어요」 글의 가운데 문장과 같다. */
    /** 간편인증을 마친 화면은 새로 연 인증 탭에 남는다. 비서가 지금 화면을 다시 읽고 이어 가게 한다. */
    private static final String SIMPLE_AUTH_DONE = "간편인증을 마쳤어요. 지금 화면을 다시 읽고 멈춘 단계부터 이어서 해 주세요.";
    private static final String CONNECTION_DONE = "연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.";
    /** 웹 {@code handoffDoneText} 의 끝 말과 같다. */
    private static final String OTHERS_KEPT = "다른 일은 그대로 두세요.";

    private final ConversationAccess access;
    private final AgentService agents;
    private final TurnCancellation turns;
    private final ChatService chat;
    private final ConversationEventHub events;
    private final ConversationNotices notices;
    private final BackgroundTasks tasks;
    private final DeployIntake intake;
    private final HandoffLoginTurns loginTurns;
    private final WorkPlanStarts plans;
    /** 대화가 바쁘거나 배포 중이라 미룬 이어 가기다. 같은 대화에서 다른 사이트의 카드가 함께 미뤄질 수 있어 대화마다 미룬 순서대로 둔다. 큐는 맵의 그 칸을 잡고만 고친다. */
    private final Map<Long, Deque<Deferred>> deferred = new ConcurrentHashMap<>();


    /** 미룬 이어 가기와 그것이 끝내 열리지 못했을 때 할 일이다. */
    private record Deferred(LoginContinuationRequest continuation, Runnable onClosed) {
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
        HandoffLoginTurns loginTurns, WorkPlanStarts plans) {
        this.access = access;
        this.agents = agents;
        this.turns = turns;
        this.chat = chat;
        this.events = events;
        this.notices = notices;
        this.tasks = tasks;
        this.intake = intake;
        this.loginTurns = loginTurns;
        this.plans = plans;
    }


    /**
     * 카드를 닫고 같은 대화에서 이어 간다. 이어 가기는 돌던 일에서 이어지는 실행이라, 배포가 끊길 일이 없다고 답한 뒤면 카드를 닫기 전에
     * {@code SERVICE_UPDATING} 으로 거절해 카드를 남긴다(무중단 배포 스펙 REQ4). 입장권은 이어 가기가 끝날 때까지 쥐어 배포가 기다리게 한다.
     *
     * @throws ApiException 그 대화에 도는 turn 이 있으면 {@code CONVERSATION_BUSY}. 카드는 닫지 않는다
     */
    HandoffCloseResult resume(LoginContinuationRequest continuation) {
        CurrentUser user = continuation.user();
        Long conversationId = continuation.conversationId();
        var conversation = access.requireOwn(user, conversationId);
        var agent = agents.requireById(conversation.agentId());
        agents.requireStartable(user, agent.code());
        Admission admission = intake.admitFollowUp()
            .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_UPDATING, "the service is updating"));
        boolean started = false;
        try {
            TurnHandle handle = turns.open(user.id(), conversationId);
            // 카드를 닫은 뒤 이어 가는 turn 의 루트 실행이 생길 때까지 카드를 띄운 실행의 브라우저 차례 자리를 붙잡는다
            Optional<String> held = loginTurns.hold(user.id(), continuation.originExecutionId());
            try {
                if (!continuation.close().getAsBoolean()) {
                    return HandoffCloseResult.ALREADY_CLOSED;
                }
                tasks.start("login-continuation-" + conversationId, () -> run(continuation, handle, admission, held));
                started = true;
                return HandoffCloseResult.RESUMED;
            } finally {
                if (!started) {
                    held.ifPresent(key -> loginTurns.release(user.id(), key));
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
     * 돌려주기로 닫은 읽기 전용 대화(예약 작업, 먼저 살펴보기, 보관함)의 카드를 이어 가는 turn 으로 이어 간다(browser-lock 설계의 「돌려주기와 이어 가기」).
     * 카드는 이미 닫혔다. 그 대화에 도는 turn 이 있으면 닫힐 때 다시 열어 본다.
     *
     * @return 이어 가는 turn 을 열었거나 미뤘으면 참
     */
    /**
     * 카드 없이 서버가 같은 대화에서 정해 둔 글로 이어 간다. 결제 넘기기의 묶음이 내역 읽기와 다시 맞추기를 비서에게 시킬 때 쓴다
     * (docs/features/connectors/payment-handoff/design.md 의 「두 경계」). 그 대화에 도는 turn 이 있으면 닫힐 때 연다.
     *
     * @return 이어 가는 turn 을 열었거나 미뤘으면 참
     */
    public boolean continueQuietly(CurrentUser user, Long conversationId, Long originExecutionId, String text) {
        return resumeWhenIdle(new LoginContinuationRequest(user, conversationId, originExecutionId, text, () -> true), () -> {
        });
    }


    /** 계획을 만든 답이 닫히면 그 답에 이어서 로그인 상태를 확인한다. */
    public void startPlanWhenIdle(CurrentUser user, Long conversationId, LoginStart plan, String text) {
        Runnable reset = () -> plans.reset(user.id(), plan);
        try {
            if (!resumeWhenIdle(new LoginContinuationRequest(user, conversationId, plan.originExecutionId(), text,
                () -> plans.awaitsLogin(user, conversationId, plan), plan), reset)) {
                reset.run();
            }
        } catch (RuntimeException ex) {
            reset.run();
            throw ex;
        }
    }


    boolean continueAfterGiveBack(CurrentUser user, Long conversationId, Long originExecutionId, String text) {
        return resumeWhenIdle(new LoginContinuationRequest(user, conversationId, originExecutionId, text, () -> true), () -> {
        });
    }


    /**
     * 뒤에서 끝난 다시 로그인처럼 기다리는 사람이 없을 때 이어 간다. 그 대화에 도는 turn 이 있으면 닫힐 때 다시 열어 본다.
     *
     * @param onClosed 그 사이 카드가 닫히지 않았는데 이어 가지 못하면 부른다. 카드를 띄워 사람이 이어 가게 한다
     * @return 이어 가는 turn 을 열었거나 미뤘으면 참. 카드가 이미 닫혔거나 열 수 없으면 거짓이다
     */
    boolean resumeWhenIdle(LoginContinuationRequest continuation, Runnable onClosed) {
        try {
            if (resume(continuation) == HandoffCloseResult.ALREADY_CLOSED) {
                return false;
            }
            return true;
        } catch (ApiException ex) {
            if (!deferrable(ex)) {
                throw ex;
            }
            defer(continuation.conversationId(), new Deferred(continuation, onClosed), false);
            // 넣는 사이에 turn 이 닫혔거나 받지 않기가 풀렸으면 다음 turn 을 정하는 자리가 이미 지나갔다. 도는 turn 이 없으면 한 번 더 연다.
            // 아직 바쁘거나 배포 중이면 start 가 그대로 다시 미룬다
            if (!turns.markOf(continuation.conversationId()).running()) {
                start(continuation.conversationId());
            }
            return true;
        }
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
                if (resume(waiting.continuation()) == HandoffCloseResult.RESUMED) {
                    return true;
                }
                continue;
            } catch (ApiException ex) {
                if (deferrable(ex)) {
                    defer(conversationId, waiting, true);
                    return true;
                }
                log.warn("미룬 로그인 뒤 이어 가기를 열지 못했다 conversationId={} code={}", conversationId, ex.code());
            } catch (RuntimeException ex) {
                log.warn("미룬 로그인 뒤 이어 가기를 열지 못했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
            }
            waiting.onClosed().run();
        }
        return false;
    }


    private void defer(Long conversationId, Deferred waiting, boolean first) {
        deferred.compute(conversationId, (id, queue) -> {
            Deque<Deferred> next = queue == null ? new ArrayDeque<>() : queue;
            if (first) {
                next.addFirst(waiting);
            } else {
                next.addLast(waiting);
            }
            return next;
        });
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


    /**
     * 카드를 마친 뒤 이어 가는 글이다. 웹 {@code handoffDoneText} 처럼 사이트 이름을 앞에 두고 다른 일은 두라는 말로 끝낸다. 대화에 멈춘 일이 여럿이어도
     * 비서가 그 사이트의 일만 이어 가게 한다.
     */
    static String doneText(String site, HandoffNeed need) {
        String done = need == HandoffNeed.CONNECTION ? CONNECTION_DONE : need == HandoffNeed.SIMPLE_AUTH ? SIMPLE_AUTH_DONE : LOGIN_DONE;
        return "[" + site + "] " + done + " " + OTHERS_KEPT;
    }


    /** 대화가 바쁘거나 배포가 새 실행을 받지 않는 동안이라 뒤에 다시 열 수 있는 거절이다. */
    private static boolean deferrable(ApiException ex) {
        return ex.code() == ErrorCode.CONVERSATION_BUSY || ex.code() == ErrorCode.SERVICE_UPDATING;
    }


    private void run(LoginContinuationRequest continuation, TurnHandle handle, Admission admission, Optional<String> held) {
        Long conversationId = continuation.conversationId();
        Long userId = continuation.user().id();
        LoginStart plan = null;
        Long[] execution = new Long[1];
        ChatEvent[] completion = new ChatEvent[1];
        try (admission) {
            // 카드 로그인이 잠금을 놓은 뒤에 비서를 깨운다. 먼저 깨우면 첫 화면 도구가 로그인 진행 중으로 거절된다
            loginTurns.awaitLoginSettled(userId);
            plan = continuation.initialPlan() != null ? continuation.initialPlan()
                : loginTurns.planForCard(userId, conversationId, continuation.originExecutionId()).orElse(null);
            LoginStart resumedPlan = plan;
            String text = resumedPlan == null || continuation.initialPlan() != null ? continuation.text() : continuation.text() + " 계획 카드(work_id=" + resumedPlan.workId()
                + ")의 로그인 확인을 마쳤으면 같은 번호로 agent_plan_start 를 부른다.";
            chat.runContinuation(continuation.user(), conversationId, handle, text, continuation.originExecutionId(),
                event -> {
                    // 루트 실행이 생기면 Hermes 로 보내기 전에 카드를 띄운 turn 의 브라우저 차례 자리를 물려받는다
                    if (ChatEvent.STARTED.equals(event.type())) {
                        if (resumedPlan != null) {
                            execution[0] = event.executionId();
                            plans.loginExecution(userId, resumedPlan, execution[0]);
                        }
                        loginTurns.continued(continuation.user().id(), continuation.originExecutionId(), event.executionId());
                    }
                    if (resumedPlan != null && event.completesTurn()) {
                        completion[0] = event;
                    } else {
                        events.publish(conversationId, event);
                    }
                });
        } catch (RuntimeException ex) {
            log.warn("로그인 뒤 이어 가기에 실패했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
            ErrorCode code = ex instanceof ApiException api ? api.code() : ErrorCode.INTERNAL_ERROR;
            ChatEvent error = ChatEvent.error(code.name(), RESUME_FAILED);
            if (plan == null) {
                events.publish(conversationId, error);
            } else {
                completion[0] = error;
            }
            notices.post(conversationId, RESUME_FAILED);
        } finally {
            // 넘기기 전에 끝났으면 붙잡은 자리를 놓는다. 이미 넘겼으면 놓을 것이 없다
            try {
                loginTurns.finishPlan(userId, plan, execution[0]);
                if (completion[0] != null) {
                    events.publish(conversationId, completion[0]);
                }
            } finally {
                held.ifPresent(key -> loginTurns.release(userId, key));
                turns.close(handle);
            }
        }
    }
}
