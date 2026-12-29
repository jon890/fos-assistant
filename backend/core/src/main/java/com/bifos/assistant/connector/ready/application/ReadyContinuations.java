package com.bifos.assistant.connector.ready.application;

import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ContinuedRuns;
import com.bifos.assistant.connector.site.application.ConnectedPlugins;
import com.bifos.assistant.connector.handoff.domain.ConnectedTexts;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionAwaitingReady;
import com.bifos.assistant.connector.handoff.application.HandoffSiteNames;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.connection.application.dto.ConnectorInstallSettled;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 플러그인을 쓸 준비가 끝나기를 기다리던 연결 카드({@link HandoffOutcome#AWAITING_READY})를 끝내고 멈춘 일을 한 번 이어 간다
 * (docs/features/connectors/chat-service-connection/design.md 의 「준비를 기다렸다가 이어 가기」).
 *
 * <p>준비가 끝났다는 사건, 카드를 닫은 직후의 확인, 30초마다 도는 확인이 모두 {@link #check} 를 부른다. 기다림은 DB 에만 있어 서버가 다시 떠도 남고, 줄을
 * 바꾸는 조건부 갱신이 하나만 통과시켜 두 번 이어 가지 않는다. 사용자가 다른 글을 보내 비서가 기다리던 일을 안내받으면 {@link WaitingConnections} 가 기다림을 끝내고, 그 비서가 이어 가기로 정했을 때만 답이 끝난 뒤 다시 건다. 기다리는 동안 실행을 열지 않으므로 실행이 비기를 기다리는 껐다 켜기를 막지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReadyContinuations {

    /** 붙은 에이전트가 없거나, 연결 확인이 실패했거나, 답을 받지 못한 사용자 글이 남은 채로 기다리는 한도다. 서버가 10분마다 세 번까지 다시 붙여 보는 시간을 덮는다. */
    static final Duration WAIT_LIMIT = Duration.ofMinutes(30);

    /** 조금 뒤에 열 수 있는 거절이다. 그 대화나 사용자의 동시 실행 자리가 찼거나 배포 중이다. */
    private static final Set<ErrorCode> LATER = Set.of(ErrorCode.CONVERSATION_BUSY, ErrorCode.USER_BUSY, ErrorCode.SERVICE_UPDATING);

    private final ConnectorHandoffRepository rows;
    private final ConnectorHandoffs handoffs;
    private final ConnectedPlugins plugins;
    private final HandoffSiteNames siteNames;
    private final ContinuedRuns runs;
    private final ChatService chat;
    private final HandoffLoginContinuation continuation;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ConversationNotices notices;
    private final AppUserRepository users;
    private final BackgroundTasks tasks;
    private final Clock clock;


    /** 바인딩 반영과 같은 주기로 놓친 것을 찾는다. 검사에서는 {@code -} 로 끄고 {@link #checkAll} 을 직접 부른다. */
    @Scheduled(cron = "${assistant.connector.binding.apply-cron}")
    public void runScheduled() {
        checkAll();
    }


    /** 붙이기 결과가 저장됐다. 결과를 저장한 요청을 붙잡지 않게 따로 돈다. */
    @EventListener
    public void onSettled(ConnectorInstallSettled event) {
        tasks.start("ready-continuation-" + event.ownerId(), () -> check(action -> Objects.equals(action.userId(), event.ownerId())));
    }


    public void checkAll() {
        check(action -> true);
    }


    /** 카드를 기다림으로 닫아 커밋했다. 닫는 사이에 준비가 끝난 것을 놓치지 않게 바로 다시 본다. */
    @EventListener
    public void onAwaiting(ConnectionAwaitingReady event) {
        rows.findByPublicId(event.handoffId()).ifPresent(this::checkQuietly);
    }


    private void check(Predicate<ConnectorAction> target) {
        rows.findAwaitingReady().stream().filter(target).forEach(this::checkQuietly);
    }


    /** 한 줄의 실패가 다른 줄과 카드 닫기를 막지 않게 한다. 남은 기다림은 다음 확인이 다시 본다. */
    private void checkQuietly(ConnectorAction action) {
        try {
            check(action);
        } catch (RuntimeException ex) {
            log.warn("준비를 기다리던 연결을 확인하지 못했다 handoffId={} kind={}", action.publicId(), ex.getClass().getSimpleName());
        }
    }


    private void check(ConnectorAction action) {
        if (action.handoff() == null || action.handoff().outcome() != HandoffOutcome.AWAITING_READY) {
            return;
        }
        if (notices.publicIdOf(action.conversationId()).isEmpty()) {
            // 대화를 지웠다
            handoffs.endWaiting(action, HandoffOutcome.STOPPED);
            return;
        }
        boolean subtask = subtaskExecutions.findSubtaskId(action.originExecutionId()) != null;
        switch (plugins.readinessOf(action.userId(), ServiceConnectArgs.connectorOf(action), action.agentId())) {
            case PREPARING -> {
            }
            // 하위 작업은 그 단계를 마치지 못했다는 글을 받아야 마무리한다
            case GONE -> handoffs.endWaiting(action, subtask ? HandoffOutcome.UNAVAILABLE : HandoffOutcome.STOPPED);
            case UNATTACHED, UNVERIFIED -> {
                if (expired(action)) {
                    fail(action, subtask);
                }
            }
            case FAILED -> fail(action, subtask);
            case USABLE -> {
                if (subtask) {
                    // 바뀐 줄의 사건을 받은 쪽이 그 하위 작업을 다시 실행한다
                    handoffs.endWaiting(action, HandoffOutcome.DONE);
                } else {
                    resume(action);
                }
            }
        }
    }


    /** 준비를 마치지 못한 기다림을 끝낸다. 하위 작업은 그 결과로 알리므로 대화에 알림 줄을 남기지 않는다. */
    private void fail(ConnectorAction action, boolean subtask) {
        if (handoffs.endWaiting(action, HandoffOutcome.UNAVAILABLE) && !subtask) {
            notices.post(action.conversationId(), ConnectedTexts.failed(titleOf(action)));
        }
    }


    private String titleOf(ConnectorAction action) {
        return handoffs.titleOf(ServiceConnectArgs.connectorOf(action));
    }


    /** 이어 가기로 정한 답 뒤에 사용자가 그만두라고 했는가. 답이 먼저 끝나 비서에게 가지 않은 중지 글이다. */
    private boolean stoppedLate(ConnectorAction action) {
        return runs.stoppedLate(action.userId(), action.conversationId(), action.handoff().closedAt());
    }


    private boolean expired(ConnectorAction action) {
        return action.handoff().closedAt().plus(WAIT_LIMIT).isBefore(clock.instant());
    }


    /**
     * 대화의 차례를 잡은 뒤 기다림을 끝낸다. 그사이 비서가 기다리던 일을 안내받았으면({@link WaitingConnections}) 이미 끝나 있다.
     *
     * <p>답을 받지 못한 사용자 글이 마지막 줄이거나 차례를 기다리면 이어 가지 않는다. 대화의 차례를 놓을 때 기다리던 글의 차례가 열린다. 그 글이 부탁을 그만두게 했을 수 있고, 이어 간 답이 그 글 뒤에 저장되면 다시 시도도 막힌다. 다시 시도나 새 글의 답이
     * 안내를 받을 때까지 두고, 한도가 지나면 실행하지 않고 알림 줄만 남긴다.
     *
     * @return 이어 가도 되면 참
     */
    private boolean endForResume(ConnectorAction action) {
        if (!chat.hasPendingMessages(action.conversationId()) && !chat.unanswered(action.conversationId())) {
            // 대기 글을 먼저 본다. 대기 줄에서 빠진 글은 함께 대화의 행으로 남아 뒤의 두 확인이 본다
            HandoffOutcome outcome = stoppedLate(action) ? HandoffOutcome.MOVED_ON : HandoffOutcome.DONE;
            return handoffs.endWaiting(action, outcome) && outcome == HandoffOutcome.DONE;
        }
        if (expired(action) && handoffs.endWaiting(action, HandoffOutcome.MOVED_ON)) {
            notices.post(action.conversationId(), ConnectedTexts.notAutomatic(titleOf(action)));
        }
        return false;
    }


    private void resume(ConnectorAction action) {
        CurrentUser owner = users.findById(action.userId())
            .map(user -> new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role())).orElseThrow();
        try {
            continuation.resume(new LoginContinuationRequest(owner, action.conversationId(), action.originExecutionId(), ConnectedTexts.resume(action, siteNames.reference(action),
                () -> runs.requestsAfterWaiting(action.originExecutionId(), action.userId(), action.conversationId(), action.createdAt(), action.handoff().closedAt())),
                () -> endForResume(action)).withFailedNotice(ConnectedTexts.notContinued(titleOf(action))));
        } catch (ApiException ex) {
            if (LATER.contains(ex.code())) {
                // 미루지 않고 기다림으로 둔다. 미룬 것은 메모리에만 있어 서버가 내려가면 사라진다
                return;
            }
            log.warn("준비가 끝난 연결을 이어 가지 못했다 handoffId={} code={}", action.publicId(), ex.code());
            if (handoffs.endWaiting(action, HandoffOutcome.UNAVAILABLE)) {
                notices.post(action.conversationId(), ConnectedTexts.notContinued(titleOf(action)));
            }
        }
    }
}
