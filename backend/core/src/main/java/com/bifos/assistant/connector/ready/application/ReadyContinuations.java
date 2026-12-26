package com.bifos.assistant.connector.ready.application;

import com.bifos.assistant.chat.turn.application.ContinuedRuns;
import com.bifos.assistant.connector.site.application.ConnectedPlugins;
import com.bifos.assistant.connector.handoff.domain.ConnectedTexts;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionAwaitingReady;
import com.bifos.assistant.connector.handoff.application.HandoffSiteNames;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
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
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Objects;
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
 * 바꾸는 조건부 갱신이 하나만 통과시켜 두 번 이어 가지 않는다. 기다리는 동안 실행을 열지 않으므로 실행이 비기를 기다리는 껐다 켜기를 막지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReadyContinuations {

    private final ConnectorHandoffRepository rows;
    private final ConnectorHandoffs handoffs;
    private final ConnectedPlugins plugins;
    private final HandoffSiteNames siteNames;
    private final ContinuedRuns runs;
    private final HandoffLoginContinuation continuation;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ChatMessageRepository messages;
    private final ConversationNotices notices;
    private final AppUserRepository users;
    private final BackgroundTasks tasks;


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
        if (!subtask && movedOn(action)) {
            // 그 글에 답하는 비서가 기다리던 일을 이미 안내받았다(WaitingConnections)
            handoffs.endWaiting(action, HandoffOutcome.MOVED_ON);
            return;
        }
        switch (plugins.readinessOf(action.userId(), ServiceConnectArgs.connectorOf(action), action.agentId())) {
            case PREPARING -> {
            }
            // 하위 작업은 그 단계를 마치지 못했다는 글을 받아야 마무리한다
            case GONE -> handoffs.endWaiting(action, subtask ? HandoffOutcome.UNAVAILABLE : HandoffOutcome.STOPPED);
            case FAILED -> {
                if (handoffs.endWaiting(action, HandoffOutcome.UNAVAILABLE)) {
                    notices.post(action.conversationId(), ConnectedTexts.failed(handoffs.titleOf(ServiceConnectArgs.connectorOf(action))));
                }
            }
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


    private void resume(ConnectorAction action) {
        CurrentUser owner = users.findById(action.userId())
            .map(user -> new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role())).orElseThrow();
        try {
            // 대화의 차례를 잡은 뒤에 다시 본다. 그사이 사용자가 글을 보냈으면 이어 가지 않고 다음 확인이 끝낸다
            continuation.resume(new LoginContinuationRequest(owner, action.conversationId(), action.originExecutionId(), ConnectedTexts.resume(action, siteNames.reference(action),
                runs.firstRequest(action.originExecutionId(), action.userId())),
                () -> !movedOn(action) && handoffs.endWaiting(action, HandoffOutcome.DONE)));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.CONVERSATION_BUSY || ex.code() == ErrorCode.SERVICE_UPDATING) {
                // 미루지 않고 기다림으로 둔다. 미룬 것은 메모리에만 있어 서버가 내려가면 사라진다
                return;
            }
            log.warn("준비가 끝난 연결을 이어 가지 못했다 handoffId={} code={}", action.publicId(), ex.code());
            handoffs.endWaiting(action, HandoffOutcome.UNAVAILABLE);
        }
    }


    /** 카드를 마친 뒤 주인이 그 대화에 메시지를 보냈는가. */
    boolean movedOn(ConnectorAction action) {
        return messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(
            action.conversationId(), MessageRole.USER, action.userId(), action.handoff().closedAt());
    }
}
