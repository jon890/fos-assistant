package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.login.application.SimpleAuthEntries;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthVerdict;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.HandoffGuides;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.orchestration.application.SessionOwnerResolver;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 비서가 읽은 간편인증 화면을 Control Plane 동작 줄의 {@code SIMPLE_AUTH} 넘기기로 적는다(docs/features/connectors/chat-service-connection/design.md 의
 * 「PR8 간편인증 카드」). 로그인 넘기기처럼 승인 없이 지난 줄에 넘기기만 적고, 판정한 요소(서명과 화면 글)를 암호문 인자 칸에 둔다. 값은 없다. CDP 를
 * 부르므로 트랜잭션 밖에서 돈다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class BrowserSimpleAuthRequester implements SimpleAuthRequests {

    private final ConnectorActionRepository actions;
    private final AgentExecutionRepository executions;
    private final NotificationService notifications;
    private final ConversationNotices conversations;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final ConnectorActionBodies bodies;
    private final SimpleAuthScreens screens;
    private final SimpleAuthEntries entries;
    private final SimpleAuths auths;
    private final BrowserLoginRequests logins;
    private final SessionOwnerResolver owners;


    @Override
    public String request(CurrentUser user, Long originExecutionId, String tabId, SimpleAuthRequest request, String guide) {
        AgentExecution origin = executions.findById(originExecutionId).orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null) {
            return NO_CONVERSATION;
        }
        String dedupeKey = Sha256.hex("fos-control-plane:" + ControlPlaneActions.BROWSER_SIMPLE_AUTH + ":" + user.id() + ":" + originExecutionId + ":" + tabId);
        Optional<ConnectorAction> existing = actions.findByDedupeKey(dedupeKey);
        if (existing.isPresent()) {
            ActionHandoff handoff = existing.get().handoff();
            return handoff != null && handoff.closedAt() == null ? REQUESTED : CLOSED;
        }
        if (entryOnly(request)) {
            return open(user, originExecutionId, tabId, request.entry(), guide);
        }
        SimpleAuthVerdict verdict = screens.judge(user.id(), tabId, request);
        switch (verdict.kind()) {
            case INVALID :
                return INVALID;
            case BLOCKED :
                return BLOCKED;
            case UNREADABLE :
                return UNREADABLE;
            case REMOTE :
                return remote(user, originExecutionId, tabId, guide);
            default :
                break;
        }
        SimpleAuthPlan plan = withPressedEntry(user.id(), tabId, verdict.plan());
        String cleaned = HandoffGuides.clean(guide).orElse(null);
        ConnectorAction written = transactions.execute(status -> write(user, origin, dedupeKey, tabId, plan, cleaned));
        if (owners.unattendedTree(origin)) {
            // 루트로 판정한다. 예약 작업이나 먼저 살펴보기가 맡긴 자식 실행은 자기 줄에 사람 없음 표시가 없다.
            // 사람이 없는 트리에서는 저장한 본인 정보를 꺼내지 않는다. 카드가 남고 사람이 「인증 요청」 을 누르면 채운다
            return REQUESTED;
        }
        if (!auths.auto(user.id(), written.publicId(), verdict.site(), plan, tabId, originExecutionId)) {
            return REQUESTED;
        }
        try {
            conversations.post(origin.conversationId(), "저장한 본인 정보로 " + LoginSites.name(verdict.site()) + " 간편인증을 요청했어요");
        } catch (RuntimeException ex) {
            log.warn("simple auth notice failed kind={}", ex.getClass().getSimpleName());
        }
        return APPROVAL;
    }


    /** 앱과 칸, 요청 단추 없이 여는 항목만 적은 요청인가. 간편인증 칸 앞의 화면에서 비서가 칸을 아직 볼 수 없을 때다. */
    private static boolean entryOnly(SimpleAuthRequest request) {
        return request.entry() != null && request.apps().isEmpty() && request.fields().isEmpty() && request.submit() == null;
    }


    /** 여는 항목을 누른다(설계 DECISION14). 새 칸이 나오지 않았거나 이미 누른 탭이면 다시 누르지 않고 원격 화면으로 넘긴다. */
    private String open(CurrentUser user, Long originExecutionId, String tabId, String entry, String guide) {
        return switch (entries.open(user.id(), tabId, entry)) {
            case OPENED -> ENTRY_OPENED;
            case NO_FIELDS, ALREADY -> remote(user, originExecutionId, tabId, guide);
            case INVALID -> INVALID;
            case BLOCKED -> BLOCKED;
            case UNREADABLE -> UNREADABLE;
        };
    }


    /** 화면이 묻는 칸을 카드로 다 받지 못한다. 사람이 원격 화면에서 한다(스펙 DECISION87). */
    private String remote(CurrentUser user, Long originExecutionId, String tabId, String guide) {
        String status = logins.requestLogin(user, originExecutionId, tabId, guide);
        return BrowserLoginRequests.REQUESTED.equals(status) ? REMOTE : status;
    }


    /** 비서가 여는 항목을 적지 않았고 이 도구가 그 탭에서 여는 항목을 눌렀으면, 새로 연 인증 탭에서 같은 화면을 만들 때 그 항목을 누르게 한다. */
    private SimpleAuthPlan withPressedEntry(Long userId, String tabId, SimpleAuthPlan plan) {
        if (plan.entry() != null) {
            return plan;
        }
        return entries.entry(userId, tabId, plan.host())
            .map(entry -> new SimpleAuthPlan(plan.host(), plan.apps(), plan.fields(), plan.submit(), entry)).orElse(plan);
    }


    private ConnectorAction write(CurrentUser user, AgentExecution origin, String dedupeKey, String tabId, SimpleAuthPlan plan, String guide) {
        Instant now = clock.instant();
        String argsJson = plan.json();
        String toolName = ControlPlaneActions.BROWSER_SIMPLE_AUTH;
        ConnectorAction action = ConnectorAction.decided(user.id(), ControlPlaneActions.CONNECTOR_ID, origin.agentId(), origin,
            ControlPlaneActions.hermesTool(toolName), toolName, BrowserLoginRequester.DECISION, true, dedupeKey, Sha256.hex(argsJson), now);
        action.handOff(ActionHandoff.open(HandoffNeed.SIMPLE_AUTH, tabId, now));
        actions.saveAndFlush(action);
        bodies.sealArgs(action, argsJson);
        bodies.guideHandoff(action, guide);
        conversations.publicIdOf(action.conversationId()).ifPresent(conversation -> notifications.notify(user.id(),
            NotificationKind.HANDOFF_REQUESTED, HandoffNeed.SIMPLE_AUTH.title(), NoticeBody.label("「" + ControlPlaneActions.TITLE + "」"),
            new NotificationTarget(NotificationTargetType.CONVERSATION, conversation), action.publicId()));
        new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(action));
        return action;
    }
}
