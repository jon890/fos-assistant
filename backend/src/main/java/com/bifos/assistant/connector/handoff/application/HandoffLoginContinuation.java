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
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Map;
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
class HandoffLoginContinuation implements HeldContinuations {

    private static final String RESUME_FAILED = "로그인 뒤 작업을 이어 가지 못했어요. 다시 맡겨 주세요.";
    /** 웹 {@code handoff.ts} 의 {@code LOGIN} 「다 했어요」 글의 가운데 문장과 같다. */
    private static final String LOGIN_DONE = "「내 브라우저」에서 로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.";
    /** 웹 {@code handoff.ts} 의 {@code CONNECTION} 「다 했어요」 글의 가운데 문장과 같다. */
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
    /** 대화가 바빠 미룬 이어 가기다. 대화마다 하나만 둔다. 같은 대화의 넘기기는 한 번에 하나만 열려 있다. */
    private final Map<Long, Deferred> deferred = new ConcurrentHashMap<>();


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
        HandoffLoginTurns loginTurns) {
        this.access = access;
        this.agents = agents;
        this.turns = turns;
        this.chat = chat;
        this.events = events;
        this.notices = notices;
        this.tasks = tasks;
        this.intake = intake;
        this.loginTurns = loginTurns;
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
            try {
                if (!continuation.close().getAsBoolean()) {
                    return HandoffCloseResult.ALREADY_CLOSED;
                }
                tasks.start("login-continuation-" + conversationId, () -> run(continuation, handle, admission));
                started = true;
                return HandoffCloseResult.RESUMED;
            } finally {
                if (!started) {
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
            deferred.put(continuation.conversationId(), new Deferred(continuation, onClosed));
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


    /** 미룬 이어 가기가 있으면 연다. 다시 바쁘거나 배포 중이면 다음 차례까지 그대로 둔다. 그 밖의 까닭으로 열지 못하면 카드를 띄우는 일을 부르고 버린다. */
    @Override
    public boolean start(Long conversationId) {
        Deferred waiting = deferred.remove(conversationId);
        if (waiting == null) {
            return false;
        }
        try {
            return resume(waiting.continuation()) == HandoffCloseResult.RESUMED;
        } catch (ApiException ex) {
            if (deferrable(ex)) {
                deferred.putIfAbsent(conversationId, waiting);
                return true;
            }
            log.warn("미룬 로그인 뒤 이어 가기를 열지 못했다 conversationId={} code={}", conversationId, ex.code());
        } catch (RuntimeException ex) {
            log.warn("미룬 로그인 뒤 이어 가기를 열지 못했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
        }
        waiting.onClosed().run();
        return false;
    }


    /**
     * 카드를 마친 뒤 이어 가는 글이다. 웹 {@code handoffDoneText} 처럼 사이트 이름을 앞에 두고 다른 일은 두라는 말로 끝낸다. 대화에 멈춘 일이 여럿이어도
     * 비서가 그 사이트의 일만 이어 가게 한다.
     */
    static String doneText(String site, HandoffNeed need) {
        return "[" + site + "] " + (need == HandoffNeed.CONNECTION ? CONNECTION_DONE : LOGIN_DONE) + " " + OTHERS_KEPT;
    }


    /** 대화가 바쁘거나 배포가 새 실행을 받지 않는 동안이라 뒤에 다시 열 수 있는 거절이다. */
    private static boolean deferrable(ApiException ex) {
        return ex.code() == ErrorCode.CONVERSATION_BUSY || ex.code() == ErrorCode.SERVICE_UPDATING;
    }


    private void run(LoginContinuationRequest continuation, TurnHandle handle, Admission admission) {
        Long conversationId = continuation.conversationId();
        try (admission) {
            chat.runContinuation(continuation.user(), conversationId, handle, continuation.text(), continuation.originExecutionId(),
                event -> {
                    // 루트 실행이 생기면 Hermes 로 보내기 전에 카드를 띄운 turn 의 브라우저 차례 자리를 물려받는다
                    if (ChatEvent.STARTED.equals(event.type())) {
                        loginTurns.continued(continuation.user().id(), continuation.originExecutionId(), event.executionId());
                    }
                    events.publish(conversationId, event);
                });
        } catch (RuntimeException ex) {
            log.warn("로그인 뒤 이어 가기에 실패했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
            ErrorCode code = ex instanceof ApiException api ? api.code() : ErrorCode.INTERNAL_ERROR;
            events.publish(conversationId, ChatEvent.error(code.name(), RESUME_FAILED));
            notices.post(conversationId, RESUME_FAILED);
        } finally {
            turns.close(handle);
        }
    }
}
