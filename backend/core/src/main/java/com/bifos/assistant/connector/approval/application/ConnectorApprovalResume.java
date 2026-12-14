package com.bifos.assistant.connector.approval.application;

import static com.bifos.assistant.connector.approval.application.ConnectorFinancialProducer.require;

import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.action.application.StoppedSubtaskActions;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.approval.application.dto.ReloggedResume;
import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionCurrent;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionGuard;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionSnapshot;
import com.bifos.assistant.connector.financial.application.ConnectorFinancialConflicts;
import com.bifos.assistant.connector.financial.application.ConnectorFinancialGate;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionCatalog;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionReadContext;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.mcp.application.port.ApprovalResumes;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.connector.approval.application.port.OfferApprovals;
import com.bifos.assistant.orchestration.application.SessionOwnerResolver;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사람 화면에서 멈춘 승인한 주문서 채우기를 같은 승인으로 이어 간다(docs/features/browser/browser-cowork/spec.md 의 REQ8, REQ9, 설계의
 * 「PR4 이어 가기」). 에이전트의 MCP 도구가 부른다.
 *
 * <p>그 대화의 {@code WAITING} 줄 하나만 고른다. 사람이 카드의 「다 했어요」 로 넘기기를 닫았어야 하고(이 도구는 플러그인 호출이 아니라 플러그인 성공이 닫지 않는다), 수명과 같은 브라우저인지 다시 본다.
 * 이어 가는 전이({@code WAITING} 에서 {@code EXECUTING})를 행 잠금 아래에서 한 번만 하므로 멈출 때마다 한
 * 번이다. 실행은 처음 승인과 같은 {@link ConnectorFinancialApproval#run} 이고 ticket 을 새로 낸다.
 *
 * <p>로그인 화면에서 멈춘 기다림은 Control Plane 이 저장한 로그인으로 다시 로그인한 뒤 {@link #resumeRelogged} 로 같은 승인을 이어 간다
 * (docs/features/browser/in-chat-login/design.md 의 「PR3 승인한 주문서 채우기」).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorApprovalResume implements ApprovalResumes {
    // 이어 가지 못한 글은 승인이나 사람 손이 필요해 바로 알림으로 끝난다(docs/features/agent/tool-fallback/spec.md 의 REQ2, REQ3). RUNNING 은 실패가 아니다.
    static final String NONE = ToolFailureText.askUser("이 대화에 이어 갈 승인이 없다. 승인이 이미 끝났거나 이어 갈 수 있는 시간이 지났다."
        + " 사용자가 여전히 원하면 처음처럼 준비해 새 승인을 받는다.").text();
    static final String NOT_YET = ToolFailureText.askUser("사용자가 아직 넘기기 카드의 「다 했어요」를 누르지 않았다. 입력창의 답으로는 이어 가지 않는다. 사용자에게 「내 브라우저」에서 마친 뒤 카드의 「다 했어요」를 눌러 달라고 하고, 누른 뒤 다시 부른다.").text();
    static final String HELD = ToolFailureText.askUser("사용자가 「내 브라우저」를 직접 쓰고 있어 이어 가지 않았다. 사용자가 「돌려주기」를 누르고 넘기기 카드의 「다 했어요」를 누른 뒤 다시 부른다.").text();
    /** 끝낸 줄의 결과를 뒤에 붙일 때 쓰는 앞글이다. 뒤에 붙는 복구 안내(ADR-092)는 끝 줄 규칙의 대상이 아니다(docs/features/agent/tool-fallback/design.md 의 DECISION2). */
    static final String ENDED_LEAD = "이어 가지 못하고 승인을 끝냈다. 다시 하려면 처음처럼 준비해 새 승인을 받는다.";
    static final String ENDED = ToolFailureText.askUser(ENDED_LEAD).text();
    static final String RUNNING = "이미 이어 가는 중이다. 새로 준비하지 말고 그 결과를 기다린다.";
    static final String RETRY = ToolFailureText.askUser("지금은 플러그인 상태를 확인하지 못해 이어 가지 않았다. 승인은 그대로다. 사용자에게 잠시 뒤 다시 하겠다고 알리고 새로 준비하지 않는다.").text();
    static final String NOT_ANSWERED = ToolFailureText.askUser("멈춘 단계를 넘긴 카드에 사용자가 아직 답하지 않았다. 사용자가 「내 브라우저」 의 그 탭에서 풀고"
        + " 카드의 「다 했어요」 를 누르거나 이 대화에 답한 뒤 다시 부른다.").text();
    static final String STUCK = ToolFailureText.askUser("멈춘 단계를 적어 「내 브라우저」 의 그 탭을 사용자에게 넘기는 카드를 띄웠다. 승인은 그대로다."
        + " 사용자에게 멈춘 단계를 알리고 다른 판매처로 다시 할지 묻는다. 묻기 전에 다른 판매처로 채우지 않는다. 사용자가 그 탭에서 풀었다고 하면"
        + " approval_resume 을 다시 부른다. 다른 판매처로 하자고 하면 end 를 참으로 불러 이 승인을 끝낸 뒤 새로 준비한다.").text();
    /** 비서를 기다리던 줄이 이어 갈 때 플러그인에 보내는 단계다. 플러그인이 주문서를 읽어 승인과 맞춰 본다. */
    static final String SHEET_STEP = "sheet";
    static final String SENT = ToolFailureText.askUser("같은 승인으로 이어 가기를 보냈지만 결과를 읽지 못했다. 새로 준비하지 말고 사용자에게 승인 카드와 「내 브라우저」 를 확인해 달라고 한다.").text();

    private final ConnectorFinancialApproval approval;
    private final ConnectorFinancialIntake intake;
    private final OfferApprovals offers;
    private final SessionOwnerResolver owners;
    private final ConnectorExecutionCurrent current;
    private final ConnectorExecutionGuard guard;
    private final ConnectorFinancialConflicts conflicts;
    private final ConnectorFinancialGate gate;
    private final HermesConnectorClient hermes;
    private final ConnectorApprovalBrowser browsers;
    private final ConnectorActionResultSource results;
    private final AppUserRepository users;
    private final ConnectorActionRepository actions;
    private final ConnectorActionExecutionRepository contents;
    private final ConnectorActionBodies bodies;
    private final NotificationService notifications;
    private final ConversationNotices conversations;
    private final ChatMessageRepository messages;
    private final ApplicationEventPublisher events;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final ConnectorWorkLogs workLogs;
    private final StoppedSubtaskActions stoppedSubtasks;
    private final PurchasePaymentExecutions finalPayments;


    @Override
    public String resume(CurrentUser user, AgentExecution caller, String stuck, boolean end, UUID offerId) {
        Long conversationId = caller.conversationId();
        if (conversationId == null || owners.unattendedTree(caller)) {
            return NONE;
        }
        var preparation = offers.preparePurchase(user, caller, offerId, stuck, end);
        if (preparation != null && preparation.isPresent()) {
            return preparation.get();
        }
        if (offerId == null) {
            var waiting = actions.findLatestInScope(user.id(), conversationId, ActionStatus.WAITING, caller.subtaskId()).stream().findFirst();
            if (waiting.isPresent()) {
                return resumeWaiting(user, conversationId, stuck, end, waiting.get());
            }
        }
        var selected = offers.find(user.id(), conversationId, offerId, caller.subtaskId(), clock.instant());
        if (selected.isEmpty()) {
            return offerId == null ? resume(user, conversationId, caller.subtaskId(), stuck, end) : NONE;
        }
        var offer = selected.get();
        if (offer.actionId() != null) {
            return actions.findById(offer.actionId())
                .filter(action -> Objects.equals(action.userId(), user.id()) && Objects.equals(action.conversationId(), conversationId))
                .map(action -> action.status() == ActionStatus.WAITING
                    ? resumeWaiting(user, conversationId, stuck, end, action) : render(user, conversationId, action.publicId(), RUNNING))
                .orElse(NONE);
        }
        if (!offer.expiresAt().isAfter(clock.instant()) || stuck != null || end) {
            return NONE;
        }
        var started = intake.open(user, caller, offer);
        return started.actionId() == null ? started.message() : render(user, conversationId, started.actionId(), SENT);
    }


    @Override
    public String suggestPurchase(CurrentUser user, AgentExecution caller, UUID offerId, String pointsMode, UUID card) {
        if (caller.conversationId() == null || owners.unattendedTree(caller)) {
            return NONE;
        }
        return offers.suggestPurchase(user, caller, offerId, pointsMode, card).orElse(NONE);
    }


    @Override
    public String resume(CurrentUser user, Long conversationId, Long subtaskId, String stuck, boolean end) {
        require(!TransactionSynchronizationManager.isActualTransactionActive());
        // 하위 작업 실행은 같은 하위 작업의 승인만, 그 밖의 실행은 하위 작업 밖의 승인만 고른다. 남의 하위 작업이나 그만둔 일의 결제를 이어 가지 않는다
        // (multi-task-card 설계 「멈춤과 조용한 이어 가기」)
        Optional<ConnectorAction> found = conversationId == null ? Optional.empty()
            : actions.findLatestInScope(user.id(), conversationId, ActionStatus.WAITING, subtaskId).stream().findFirst();
        if (found.isEmpty()) {
            // 같은 대화에서 이어 가는 중인 줄이 있으면 다시 부른 것이다. 새로 준비하지 않게 알린다.
            return conversationId != null && actions.findLatestInScope(user.id(), conversationId, ActionStatus.EXECUTING, subtaskId).stream()
                .findFirst().filter(action -> action.waiting() != null).isPresent() ? RUNNING : NONE;
        }
        return resumeWaiting(user, conversationId, stuck, end, found.get());
    }


    private String resumeWaiting(CurrentUser user, Long conversationId, String stuck, boolean end, ConnectorAction waiting) {
        if (waiting.waiting() != null && PurchasePaymentOutcome.AUTH.equals(waiting.waiting().step())) {
            return ToolFailureText.askUser("결제 요청을 이미 보냈어요. 열린 탭과 주문 내역에서 확인해 주세요.").text();
        }
        UUID actionId = waiting.publicId();
        if (waiting.handoff() == null || waiting.handoff().tab() == null) {
            endLocked(user.id(), actionId, clock.instant(), true);
            return "이 카드로는 주문서 준비를 이어 갈 수 없어요. 새 카드에서 다시 준비해 주세요.";
        }
        if (!waiting.expiresAt().isAfter(clock.instant())
            || !browsers.runningSince(user.id(), waiting.waiting().since())) {
            // 수명이 다했거나 남긴 탭이 있던 브라우저가 꺼졌다. 표식과 승인을 함께 끝낸다(spec REQ9).
            return ended(user, conversationId, actionId);
        }
        if (end) {
            // 비서가 이 승인을 그만둔다. 다른 판매처로 하려면 새로 준비한다(purchase-flow 설계 「PR1 구매 탭 허락」).
            return ended(user, conversationId, actionId);
        }
        boolean agent = ActionWaiting.AGENT.equals(waiting.waiting().step());
        if (agent && stuck != null) {
            return stuck(user, conversationId, actionId, stuck);
        }
        // 비서를 기다리는 줄은 사람의 「다 했어요」 를 요구하지 않는다. 멈춘 단계를 넘긴 카드가 열려 있으면 사람이 그 카드를 닫거나 그 뒤 대화로
        // 답했어야 한다(purchase-flow 설계 「실패와 일관성」).
        if (!agent && (waiting.handoff() == null || waiting.handoff().closedAt() == null)
            || agent && stuckOpen(waiting) && !repliedSince(user.id(), conversationId, waiting.handoff().at())) {
            return agent ? NOT_ANSWERED : NOT_YET;
        }
        if (browsers.taken(user.id())) {
            return HELD;
        }
        Prepared prepared;
        try {
            prepared = prepare(actionId);
        } catch (RuntimeException ex) {
            log.warn("이어 가기 맥락 확인 실패 actionId={} kind={}", actionId, ex.getClass().getSimpleName());
            if (FinancialPrepareRejected.temporary(ex)) {
                // 대시보드에 닿지 못했을 수 있다. 기다림을 두면 수명과 일정이 결국 끝낸다. 다시 승인하게 만들지 않는다.
                return RETRY;
            }
            // 연결이나 선언이 바뀌어 같은 승인으로 실행할 수 없다. 기다림을 끝내 새로 준비하게 한다.
            return ended(user, conversationId, actionId);
        }
        Optional<Started> started;
        try {
            started = new TransactionTemplate(transactionManager).execute(status -> begin(user, conversationId, actionId, prepared, false));
        } catch (RuntimeException ex) {
            // 잠근 줄의 snapshot 이나 관문이 같은 승인을 다시 실행하지 못하게 한다. 롤백된 줄을 따로 끝낸다.
            log.warn("이어 가기 확인 실패 actionId={} kind={}", actionId, ex.getClass().getSimpleName());
            return ended(user, conversationId, actionId);
        }
        if (started.isEmpty()) {
            return render(user, conversationId, actionId, RUNNING);
        }
        if (started.get() == Started.SCREEN_PASSED) {
            return render(user, conversationId, actionId, ENDED);
        }
        if (started.get() == Started.NOT_ANSWERED) {
            return NOT_ANSWERED;
        }
        approval.run(user, actionId, prepared.context(), prepared.manifest(), started.get().snapshot(), started.get().resume(), true);
        return render(user, conversationId, actionId, SENT);
    }


    /**
     * 저장한 로그인으로 다시 로그인을 마친 기다림을 같은 승인으로 이어 간다(in-chat-login 설계 「PR3 승인한 주문서 채우기」). 「사람이 「다 했어요」 로
     * 닫았어야 한다」 대신 열린 {@code LOGIN} 넘기기를 잠근 줄에서 {@code RELOGGED} 로 닫으며 이어 간다. 수명, 같은 브라우저, 사람 잠금, 연결 확인과
     * 행 잠금 아래 한 번만 전이하는 것은 사람의 이어 가기와 같다. 기다리는 도구가 없으므로 결과는 자동 turn 으로 전한다. 트랜잭션 밖에서 부른다.
     */
    public ReloggedResume resumeRelogged(Long userId, UUID actionId) {
        require(!TransactionSynchronizationManager.isActualTransactionActive());
        Optional<ConnectorAction> found = actions.findByPublicId(actionId)
            .filter(action -> action.status() == ActionStatus.WAITING && Objects.equals(action.userId(), userId) && openLogin(action));
        Optional<CurrentUser> owner = users.findById(userId)
            .map(user -> new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()));
        if (found.isEmpty() || owner.isEmpty() || stoppedSubtasks.stopped(found.get())) {
            return ReloggedResume.KEPT;
        }
        ConnectorAction waiting = found.get();
        Long conversationId = waiting.conversationId();
        if (waiting.handoff().tab() == null || !waiting.expiresAt().isAfter(clock.instant()) || !browsers.runningSince(userId, waiting.waiting().since())) {
            return endLocked(userId, actionId, clock.instant(), false) ? ReloggedResume.ENDED : ReloggedResume.KEPT;
        }
        if (browsers.taken(userId)) {
            return ReloggedResume.KEPT;
        }
        Prepared prepared;
        try {
            prepared = prepare(waiting.publicId());
        } catch (RuntimeException ex) {
            log.warn("다시 로그인 뒤 이어 가기 맥락 확인 실패 actionId={} kind={}", actionId, ex.getClass().getSimpleName());
            if (FinancialPrepareRejected.temporary(ex)) {
                return ReloggedResume.KEPT;
            }
            return endLocked(userId, actionId, clock.instant(), false) ? ReloggedResume.ENDED : ReloggedResume.KEPT;
        }
        Optional<Started> started;
        try {
            started = new TransactionTemplate(transactionManager).execute(status -> begin(owner.get(), conversationId, actionId, prepared, true));
        } catch (RuntimeException ex) {
            log.warn("다시 로그인 뒤 이어 가기 확인 실패 actionId={} kind={}", actionId, ex.getClass().getSimpleName());
            return endLocked(userId, actionId, clock.instant(), false) ? ReloggedResume.ENDED : ReloggedResume.KEPT;
        }
        if (started.isEmpty()) {
            return ReloggedResume.KEPT;
        }
        if (started.get() == Started.SCREEN_PASSED) {
            return ReloggedResume.ENDED;
        }
        approval.run(owner.get(), actionId, prepared.context(), prepared.manifest(), started.get().snapshot(), started.get().resume(), false);
        return ReloggedResume.STARTED;
    }


    /** 사람이 아직 닫지 않은 로그인 넘기기인가. */
    private static boolean openLogin(ConnectorAction action) {
        return action.handoff() != null && action.handoff().need() == HandoffNeed.LOGIN && action.handoff().closedAt() == null;
    }


    /** 같은 승인으로 실행할 수 있는지 연결과 선언을 다시 본다. 대시보드 호출이 실패하거나 바뀌었으면 던진다. */
    private Prepared prepare(UUID actionId) {
        var context = current.readContext(actionId);
        var catalog = current.readCatalog(context);
        var manifest = ConnectorManifests.find(hermes, context.connectorId()).orElseThrow(ConnectorFinancialProducer::rejected);
        require(catalog.guard().equals(guard.read(manifest)));
        ConnectorFinancialProducer.verified(hermes, manifest, context.profile(), context.bindingId(), context.connectionId(),
            context.connectionUpdatedAt());
        return new Prepared(context, catalog, manifest);
    }


    /**
     * 잠근 줄을 다시 보고 이어 간다. 줄이 바뀌었으면 빈 값이다.
     *
     * @param relogged Control Plane 이 다시 로그인을 마쳤다. 사람이 닫은 넘기기 대신 열린 로그인 넘기기를 {@code RELOGGED} 로 닫고, 새 결과를 자동
     * turn 으로 전하게 한다
     */
    private Optional<Started> begin(CurrentUser user, Long conversationId, UUID actionId, Prepared prepared, boolean relogged) {
        users.findByIdForUpdate(user.id()).orElseThrow(ConnectorActionDetails::notFound);
        var action = actions.findByPublicIdForUpdate(actionId).orElseThrow(ConnectorActionDetails::notFound);
        Instant now = clock.instant();
        boolean agent = action.waiting() != null && ActionWaiting.AGENT.equals(action.waiting().step());
        // 비서를 기다리는 줄은 사람의 닫기 없이 그 탭으로 이어 간다. 그 밖은 사람이 닫았거나 다시 로그인한 넘기기여야 한다
        boolean handoffReady = relogged ? openLogin(action)
            : agent ? action.handoff() != null && action.handoff().tab() != null : action.handoff() != null && action.handoff().closedAt() != null;
        if (action.status() != ActionStatus.WAITING || !Objects.equals(action.userId(), user.id())
            || !Objects.equals(action.conversationId(), conversationId) || !action.expiresAt().isAfter(now) || !handoffReady
            || stoppedSubtasks.stopped(action)) {
            return Optional.empty();
        }
        if (browsers.screenPassedSince(user.id(), action.waiting().since())) {
            bodies.fail(action, "screen_passed", "그사이 다른 작업이 브라우저 화면을 썼어요. 주문서를 다시 준비해 주세요.", now);
            workLogs.settleApproved(action);
            settled(action, now, !relogged);
            return Optional.of(Started.SCREEN_PASSED);
        }
        var row = contents.findByActionIdForUpdate(action.id()).orElseThrow(ConnectorFinancialProducer::rejected);
        ConnectorExecutionSnapshot checked = current.validateLocked(prepared.context(), prepared.catalog(), action, row);
        conflicts.requireAvailable(row.requestKey(), action.id());
        gate.requireOpen();
        require(checked.expectedTotalKrw().isPresent());
        // 잠금 밖 검사 뒤 stuck 이 카드를 열었을 수 있다. 같은 사용자 잠금 아래에서 다시 본다(rule-68).
        if (agent && stuckOpen(action) && !repliedSince(user.id(), conversationId, action.handoff().at())) {
            return Optional.of(Started.NOT_ANSWERED);
        }
        // 비서를 기다리던 줄은 주문서 확인 단계로 간다. 열린 멈춤 넘기기는 사람이 답한 것으로 닫는다(purchase-flow 설계 「PR1 구매 탭 허락」).
        var resume = new ConnectorApprovedExecution.Resume(action.handoff().tab(), agent ? SHEET_STEP : action.waiting().step());
        if (agent) {
            action.handoff().closeByReply(now);
        }
        action.resume(now);
        if (relogged) {
            // 두 갱신은 바꾼 줄을 먼저 내보낸 뒤 영속성 맥락을 비우므로 엔티티를 바꾼 뒤에 부른다
            require(actions.closeAndRedeliver(action.id(), now, HandoffOutcome.RELOGGED) == 1);
            notifications.resolve(user.id(), NotificationKind.HANDOFF_REQUESTED, actionId);
        }
        return Optional.of(new Started(checked, resume));
    }


    /** 멈춘 단계를 사람에게 넘긴 카드가 아직 열려 있는가. */
    private static boolean stuckOpen(ConnectorAction action) {
        return action.handoff() != null && action.handoff().need() != null && action.handoff().closedAt() == null;
    }


    /** 그 시각 뒤에 승인 줄의 주인이 그 대화에 메시지를 보냈는가. */
    private boolean repliedSince(Long userId, Long conversationId, Instant since) {
        return since != null
            && messages.countByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(conversationId, MessageRole.USER, userId, since) > 0;
    }


    /**
     * 비서가 주문서에 닿지 못했다. 플러그인을 부르지 않고 그 탭을 사람에게 넘기며 비서가 쓴 한 줄을 카드에 보인다. 줄은 비서 기다림 그대로다
     * (docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」).
     */
    private String stuck(CurrentUser user, Long conversationId, UUID actionId, String note) {
        boolean opened = Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(user.id()).orElseThrow(ConnectorActionDetails::notFound);
            return actions.findByPublicIdForUpdate(actionId)
                .filter(action -> action.status() == ActionStatus.WAITING && Objects.equals(action.conversationId(), conversationId)
                    && action.waiting() != null && ActionWaiting.AGENT.equals(action.waiting().step()) && action.handoff() != null)
                .map(action -> {
                    action.handOff(ActionHandoff.open(HandoffNeed.UNEXPECTED_PAGE, action.handoff().tab(), clock.instant()));
                    bodies.noteHandoff(action, note);
                    new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(action));
                    return true;
                })
                .orElse(false);
        }));
        return opened ? STUCK : RUNNING;
    }


    /**
     * 수명이 다했거나 남긴 탭이 있던 브라우저가 꺼진 사람 기다림을 끝낸다(spec REQ9). 일정이 1분마다 부른다.
     * 모델은 이미 멈춤을 전해 받았으므로 다시 깨우지 않는다. 다음 이어 가기는 이어 갈 승인이 없다는 답을 받아 새로 준비한다.
     *
     * @return 끝낸 줄 수
     */
    int endStale(Instant now) {
        int ended = 0;
        for (ConnectorAction candidate : actions.findByStatus(ActionStatus.WAITING)) {
            try {
                boolean stale = !candidate.expiresAt().isAfter(now)
                    || !browsers.runningSince(candidate.userId(), candidate.waiting().since());
                if (stale && endLocked(candidate.userId(), candidate.publicId(), now, true, true)) {
                    ended++;
                }
            } catch (RuntimeException ex) {
                log.warn("사람 기다림을 끝내지 못했다 actionId={} kind={}", candidate.publicId(), ex.getClass().getSimpleName());
            }
        }
        return ended;
    }


    /**
     * 그만둔 하위 작업의 사람 기다림을 끝낸다(multi-task-card 설계 「그만두기」). 그만둔 일이라 결과를 전하지 않는다. 트랜잭션 밖에서 부른다.
     *
     * @return 이 호출이 끝냈으면 참. 그 사이 이어 갔거나 끝났으면 거짓
     */
    public boolean endWaiting(Long userId, UUID actionId) {
        require(!TransactionSynchronizationManager.isActualTransactionActive());
        return endLocked(userId, actionId, clock.instant(), true);
    }


    /** 그 줄이 아직 기다림이면 끝내고 모델에게 줄 글을 돌려준다. */
    private String ended(CurrentUser user, Long conversationId, UUID actionId) {
        endLocked(user.id(), actionId, clock.instant(), true);
        return render(user, conversationId, actionId, ENDED);
    }


    /**
     * 사용자와 줄을 잠그고 아직 기다림이면 끝낸다. 그 사이 이어 갔거나 끝났으면 건드리지 않는다. 수명 일정이 아닌 끝내기다.
     *
     * @param delivered 모델이 이미 멈춤을 전해 받았거나 이 도구의 결과로 받는다. 거짓이면 끝낸 결과를 자동 turn 으로 전한다
     */
    private boolean endLocked(Long userId, UUID actionId, Instant now, boolean delivered) {
        return endLocked(userId, actionId, now, delivered, false);
    }


    /** @param stale 수명 일정이 끝낸다(수명이 지났거나 남긴 탭의 브라우저가 꺼짐). 결제 인증은 이때만 할 일로 내릴 수 있다 */
    private boolean endLocked(Long userId, UUID actionId, Instant now, boolean delivered, boolean stale) {
        return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId).orElseThrow(ConnectorActionDetails::notFound);
            if (stale) {
                // 결제 인증을 할 일로 내릴 수 있다. 잠금 순서(사용자, 묶음 첫 줄, 승인 줄)를 지키려고 묶음 첫 줄을 먼저 잠근다
                actions.findByPublicId(actionId).map(ConnectorAction::paymentRootId).ifPresent(actions::findByIdForUpdate);
            }
            return actions.findByPublicIdForUpdate(actionId)
                .filter(action -> action.status() == ActionStatus.WAITING)
                .map(action -> {
                    boolean deferred = false;
                    if (action.waiting() != null && PurchasePaymentOutcome.AUTH.equals(action.waiting().step())) {
                        // 수명 일정이 끝내는 한 번도 열지 않은 결제 인증은 결과 모름 대신 결제 할 일로 내린다(payment-handoff 설계 DECISION33)
                        deferred = stale && finalPayments.deferAuthentication(action, now);
                        if (!deferred) {
                            PurchasePaymentOutcome.endAuthentication(action, bodies, now);
                            finalPayments.authenticationEnded(action);
                        }
                    } else {
                        ConnectorCheckoutOutcome.endWaiting(action, bodies, now);
                    }
                    workLogs.settleApproved(action);
                    settled(action, now, delivered);
                    if (deferred) {
                        finalPayments.resolveDeferred(action);
                    }
                    return true;
                })
                .orElse(false);
        }));
    }


    /** 이어 가기에서 끝낸 줄은 이 도구의 결과로 모델에게 가므로 자동 turn 으로 다시 전하지 않는다. 카드는 사건으로 다시 읽는다. */
    private void settled(ConnectorAction action, Instant now, boolean delivered) {
        if (delivered && action.resultDeliveredAt() == null) {
            action.markDelivered(now);
        } else if (!delivered) {
            // 앞서 전한 기다림이나 다시 로그인 동안 둔 전달 표시가 남아 있으면 끝낸 결과가 전해지지 않는다. 바꾼 줄을 내보낸 뒤 비우고, 열린 로그인
            // 넘기기를 닫아 다음 기동 점검이 같은 결과를 다시 전하지 않게 한다
            actions.closeAndRedeliver(action.id(), now, HandoffOutcome.UNAVAILABLE);
        }
        new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(action));
    }


    /** 그 줄의 결과를 자동 turn 과 같은 글로 준다. 끝나지 않은 줄이면 {@code fallback} 이다. 끝낸 줄이면 안내를 앞에 둔다. */
    private String render(CurrentUser user, Long conversationId, UUID actionId, String fallback) {
        List<AutoTurnResult> rendered = results.resultsFor(conversationId, user.id(), List.of(actionId.toString()));
        if (rendered.isEmpty()) {
            return fallback;
        }
        String input = rendered.get(0).input();
        return Objects.equals(fallback, ENDED) ? ENDED_LEAD + "\n" + input : input;
    }


    private record Prepared(ConnectorExecutionReadContext context, ConnectorExecutionCatalog catalog, ConnectorManifest manifest) {
    }

    private record Started(ConnectorExecutionSnapshot snapshot, ConnectorApprovedExecution.Resume resume) {
        /** 잠근 뒤 보니 멈춤 카드에 사람이 아직 답하지 않았다. 이어 가지 않는다. */
        static final Started SCREEN_PASSED = new Started(null, null);
        static final Started NOT_ANSWERED = new Started(null, null);
    }
}
