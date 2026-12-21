package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import java.util.Set;
import java.util.EnumSet;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.application.dto.ControlPlaneActionOutcome;
import com.bifos.assistant.connector.action.application.dto.ControlPlaneApprovalRequest;
import com.bifos.assistant.connector.action.application.port.ControlPlaneActionRunner;
import com.bifos.assistant.connector.connection.config.ConnectorPolicyProperties;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Control Plane 동작의 승인 카드를 띄우고, 사용자가 승인하면 그 동작을 한 번 한다(docs/features/connectors/connector-policy/flow.md).
 *
 * <p>카드는 플러그인 승인 줄과 같은 {@code connector_action} 줄이라 자리, 건수, 승인 요청 알림, 만료, 거절 알림 줄을 그대로 쓴다.
 * 상시 허락과 대화 허락이 없다. 승인한 결과는 에이전트를 다시 돌리지 않고 알림 줄로만 남는다(스펙 DECISION21). 예외는 범용 「내 브라우저」 의
 * 승인 카드다. 사람이 연 흐름에서 승인한 결과는 자동 turn 으로 이어 가고, 그 카드를 승인할 때 대화의 자동 turn 수를 0 으로 돌린다
 * ({@link BrowserApprovalWake}, docs/features/browser/profile-browser-sync/design.md 의 「두 번째 PR 승인한 카드로 이어 가기」).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ControlPlaneApprovals {
    /** 동작이 예외로 끝난 줄의 {@code errorCode} 다. */
    static final String FAILED = "control_plane_failed";
    /** 비서가 넘길 수 있는 화면 넘기기 종류다. */
    public static final Set<HandoffNeed> SCREEN_NEEDS = EnumSet.of(HandoffNeed.BOT_CHECK, HandoffNeed.CAPTCHA, HandoffNeed.DEVICE_CHECK,
        HandoffNeed.UNEXPECTED_PAGE);
    /** 같은 실행과 탭, 같은 종류로 넘기는 횟수의 상한이다. 넘긴 뒤 같은 까닭으로 또 막히면 한 번 더 넘기고 그다음은 멈춘다. */
    static final int SCREEN_HANDOFFS = 2;
    /** 같은 화면을 넘긴 횟수를 세는 시간이다. 이어 가기로 실행이 바뀌어도 이 시간 안의 같은 대화, 탭, 종류는 한 일로 센다. */
    static final Duration SCREEN_WINDOW = Duration.ofMinutes(30);
    /** 사용자가 넘기라고 한 넘기기 줄의 인자 해시 머리다. 횟수 세기에서 빠지게 한다. */
    private static final String USER_ASKED_ARGS = "user_asked:";
    /** 사용자가 넘기라고 해서 넘긴 카드의 한 줄이다. 웹의 {@code USER_ASKED_NOTE} 와 같아야 한다. */
    public static final String USER_ASKED_NOTE = "말씀하신 대로 화면을 넘겼어요.";
    private static final String UNREADABLE = "요청 내용을 읽을 수 없어 실행하지 않았어요";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectorActionRepository actions;
    private final ConnectorActionBodies bodies;
    private final AgentExecutionRepository executions;
    private final AppUserRepository users;
    private final ObjectProvider<ControlPlaneActionRunner> runners;
    private final LiveProperties<ConnectorPolicyProperties> policy;
    private final ApplicationEventPublisher events;
    private final NotificationService notifications;
    private final ConversationNotices conversations;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final BrowserApprovalWake wake;
    private final ConversationWriter conversationWriter;
    private final StoppedSubtaskActions stoppedSubtasks;
    private final ConnectorApprovalBrowser approvalBrowser;
    private final HandoffOpenings openings;


    /**
     * 첫 트랜잭션의 결과다. 끝난 동작이면 {@code view} 만 있고, 트랜잭션 밖에서 돌 동작이면 실행기와 인자가 있다.
     */
    private record Begun(ConnectorActionView view, ControlPlaneActionRunner runner, Map<String, String> args, ConnectorAction action) {
    }


    /**
     * 승인 카드를 띄운다. 같은 실행이 같은 대상으로 다시 부르면 새 카드를 만들지 않고 앞 카드의 상태를 돌려준다.
     *
     * @param originExecutionId 호출자가 검증한 현재 실행 번호. 카드는 그 실행의 대화에 뜬다
     * @param target 같은 요청을 알아볼 대상 식별자
     * @param args 카드에 보일 인자. 넣은 순서대로 보인다
     */
    @Transactional
    public ControlPlaneApprovalRequest request(
        CurrentUser user, Long originExecutionId, String toolName, String target, Map<String, String> args) {
        if (ControlPlaneActions.policy(toolName).isEmpty()) {
            throw new IllegalArgumentException("unknown control plane action: " + toolName);
        }
        var origin = executions.findById(originExecutionId)
            .orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        String dedupeKey = Sha256.hex("fos-control-plane:" + toolName + ":" + user.id() + ":" + originExecutionId + ":" + target);
        var existing = actions.findByDedupeKey(dedupeKey);
        if (existing.isPresent()) {
            // 기한이 지났는데 아직 만료 처리 전인 줄은 만료로 알린다. 기다리는 카드처럼 안내하지 않는다.
            ConnectorAction found = existing.get();
            boolean lapsed = found.status() == ActionStatus.PENDING && !found.expiresAt().isAfter(clock.instant());
            return new ControlPlaneApprovalRequest(found.publicId(), false, lapsed ? ActionStatus.EXPIRED : found.status());
        }
        String argsJson = JSON.writeValueAsString(new LinkedHashMap<>(args));
        Instant now = clock.instant();
        var action = ConnectorAction.decided(user.id(), ControlPlaneActions.CONNECTOR_ID, origin.agentId(), origin,
            ControlPlaneActions.hermesTool(toolName), toolName, ControlPlaneActions.DECISION, false, dedupeKey, Sha256.hex(argsJson), now);
        action.awaitApproval(now.plus(policy.current().approvalTtl()));
        actions.saveAndFlush(action);
        bodies.sealArgs(action, argsJson);
        var signals = new ConnectorActionSignals(events, notifications, conversations);
        if (action.conversationId() != null) {
            signals.notifyRequested(action, ControlPlaneActions.policy(toolName).orElseThrow().title());
        }
        signals.publishAfterCommit(List.of(action));
        return new ControlPlaneApprovalRequest(action.publicId(), true, action.status());
    }


    /** 사용자가 누를 단추 앞에서 멈춘 탭을 승인 대기 없이 대화에 넘긴다. */
    @Transactional
    public boolean handOffBrowser(CurrentUser user, Long originExecutionId, String tabId) {
        var origin = executions.findById(originExecutionId)
            .orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null || !origin.userId().equals(user.id())) {
            return false;
        }
        String tool = ControlPlaneActions.BROWSER_PAGE_ACT;
        String dedupeKey = Sha256.hex("fos-browser-handoff:" + user.id() + ":" + originExecutionId + ":" + tabId);
        users.findByIdForUpdate(user.id()).orElseThrow(ConnectorActionDetails::notFound);
        var previous = actions.findByDedupeKey(dedupeKey);
        if (previous.isPresent()) {
            return previous.get().handoff().closedAt() == null;
        }
        Instant now = clock.instant();
        var decision = new ToolPolicyDecision(
            ActionDecision.ALLOWED, null,
            ToolRisk.WRITE,
            ToolApproval.NONE);
        var action = ConnectorAction.decided(user.id(), ControlPlaneActions.CONNECTOR_ID, origin.agentId(), origin,
            ControlPlaneActions.hermesTool(tool), tool, decision, true, dedupeKey, Sha256.hex(tabId), now);
        openings.open(action, ActionHandoff.open(HandoffNeed.HUMAN_STEP, tabId, now), HandoffNotice.of(ControlPlaneActions.TITLE));
        return true;
    }


    /** 그 사용자의 그 탭에 열린 넘기기 카드가 있는가. 종류와 넘긴 쪽을 가리지 않는다. */
    @Transactional(readOnly = true)
    public boolean handedOff(CurrentUser user, String tabId) {
        return actions.existsOpenHandoffOnTab(user.id(), tabId);
    }


    /**
     * 비서가 스스로 진행할 수 없는 화면(사람 확인, 그림 글자, 본인 인증, 모르는 화면, 사람이 넘기라 함)을 대화의 넘기기 카드로 넘긴다
     * (docs/features/browser/agent-browser/design.md 의 「사람에게 화면 넘기기」). 카드는 지금 넘기기 카드이고 "다 했어요" 가 그 실행을 이어 간다.
     * 같은 실행과 탭, 같은 종류로 열린 카드가 있으면 그 카드를 쓰고, 닫힌 뒤 다시 막혔으면 한 번 더 넘긴다. 두 번 넘긴 뒤에는 넘기지 않는다(사용자 결정
     * 2026-12-15 의 멈춤 조건).
     *
     * @param guide 카드의 넘겨받은 화면 한 줄에 보일 비서 글. 없으면 null
     * @param reason 사람이 대화 카드에서 확인할 넘기기 까닭. 없으면 null
     */
    @Transactional
    public BrowserTabRequests.ScreenHandoff handOffScreen(CurrentUser user, Long originExecutionId, String tabId, HandoffNeed need, String guide,
        String reason, boolean userAsked) {
        var origin = executions.findById(originExecutionId)
            .orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null || !origin.userId().equals(user.id())) {
            return BrowserTabRequests.ScreenHandoff.NO_CONVERSATION;
        }
        users.findByIdForUpdate(user.id()).orElseThrow(ConnectorActionDetails::notFound);
        if (actions.existsOpenHandoffOnTab(user.id(), tabId)) {
            // 같은 탭을 이미 사람에게 넘겼다. 종류가 달라도 사람이 보는 카드는 하나라 그 카드를 쓴다
            return BrowserTabRequests.ScreenHandoff.ALREADY_OPEN;
        }
        Instant now = clock.instant();
        // "다 했어요" 뒤 이어 가기는 새 실행이라 실행 번호로 세면 매번 첫 번째가 된다. 같은 대화, 탭, 종류로 최근에 넘긴 카드를 센다.
        // 사용자가 넘기라고 한 것은 세지 않고, 그 줄은 인자 해시를 달리 적어 세는 데서 빠진다
        String argsHash = Sha256.hex(userAsked ? USER_ASKED_ARGS + tabId : tabId);
        if (!userAsked && actions.countScreenHandoffs(user.id(), origin.conversationId(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_PAGE_ACT,
            tabId, need, Sha256.hex(tabId), now.minus(SCREEN_WINDOW)) >= SCREEN_HANDOFFS) {
            return BrowserTabRequests.ScreenHandoff.LIMIT;
        }
        String dedupeKey = Sha256.hex("fos-screen-handoff:" + user.id() + ":" + originExecutionId + ":" + tabId + ":" + need.wire() + ":" + now);
        String tool = ControlPlaneActions.BROWSER_PAGE_ACT;
        var decision = new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.NONE);
        var action = ConnectorAction.decided(user.id(), ControlPlaneActions.CONNECTOR_ID, origin.agentId(), origin,
            ControlPlaneActions.hermesTool(tool), tool, decision, true, dedupeKey, argsHash, now);
        action.handOff(ActionHandoff.open(need, tabId, now));
        actions.saveAndFlush(action);
        // 비서 글은 줄 번호로 봉인하므로 줄을 먼저 저장한 뒤 적는다. 같은 트랜잭션이라 끝날 때 함께 저장된다
        bodies.guideHandoff(action, guide);
        if (userAsked) {
            // 새 종류를 만들지 않고 카드의 한 줄로 사용자가 넘기라고 한 것을 알린다. 웹이 이 글로 카드 문구를 고른다(web 의 USER_ASKED_NOTE)
            bodies.noteHandoff(action, USER_ASKED_NOTE);
        } else if (reason != null) {
            // 모델의 까닭은 사용자가 넘기라고 요청했다는 서버의 고정 문구와 구별한다.
            bodies.noteHandoff(action, "진행 실패 사유: " + reason);
        }
        openings.announce(action, HandoffNotice.of(ControlPlaneActions.TITLE));
        return BrowserTabRequests.ScreenHandoff.OPENED;
    }


    /**
     * 승인하고 그 동작을 한 번 한다. 사용자 행, 승인 줄 순서로 잠근다. 남의 줄이거나 Control Plane 줄이 아니면 없는 줄과 같다.
     * 기다리는 줄이 아니거나 기한이 지났으면 {@code CONNECTOR_ACTION_NOT_PENDING} 이다.
     *
     * <p>이 메서드에 {@code @Transactional} 을 붙이지 않는다. 보통 동작은 승인과 실행, 결과가 한 트랜잭션이다. 실행기가
     * {@link ControlPlaneActionRunner#outsideTransaction()} 으로 알린 동작은 {@code EXECUTING} 을 먼저 커밋하고 트랜잭션 밖에서
     * 실행한 뒤 다른 트랜잭션이 결과를 적는다. 부르는 쪽도 트랜잭션 없이 부른다.
     */
    public ConnectorActionView approve(CurrentUser user, UUID actionId) {
        // 화면 조작 카드는 브라우저 차례 줄에 선다. 사람이 쥐었으면 줄에 서지 않고 지금의 사람이 쥔 결과로 끝낸다
        // (docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」)
        if (usesBrowser(user, actionId) && !approvalBrowser.held(user.id())) {
            return approvalBrowser.approveInTurn(user, actionId, () -> approveNow(user, actionId));
        }
        return approveNow(user, actionId);
    }


    private boolean usesBrowser(CurrentUser user, UUID actionId) {
        return actions.findByPublicId(actionId)
            .filter(action -> Objects.equals(action.userId(), user.id()) && action.status() == ActionStatus.PENDING)
            .filter(action -> ControlPlaneActions.BROWSER_APPROVAL_TOOLS.contains(action.toolName()))
            .isPresent();
    }


    private ConnectorActionView approveNow(CurrentUser user, UUID actionId) {
        Begun begun = transactions.execute(status -> begin(user, actionId));
        if (begun.view() != null) {
            return begun.view();
        }
        ControlPlaneActionOutcome outcome;
        try {
            outcome = begun.runner().run(user, begun.args(), begun.action());
        } catch (RuntimeException ex) {
            // 승인은 이미 커밋됐다. 예외를 내보내면 줄이 EXECUTING 으로 남으므로 실패로 끝내 사용자가 다시 요청하게 한다.
            log.warn("control plane action failed actionId={} tool={} kind={}", actionId, begun.runner().toolName(), ex.getClass().getSimpleName());
            String tool = begun.runner().toolName();
            outcome = ControlPlaneActionOutcome.failed("「" + ControlPlaneActions.policy(tool).orElseThrow().title() + "」 요청을 처리하다 문제가 생겼어요. "
                + ControlPlaneActions.screen(tool) + "에서 상태를 확인한 뒤 다시 요청해 주세요");
        }
        ControlPlaneActionOutcome result = outcome;
        return transactions.execute(status -> finish(user, actionId, result));
    }


    /** 승인의 첫 트랜잭션이다. 트랜잭션 안에서 도는 동작은 여기서 끝내 화면 값을 돌려주고, 밖에서 도는 동작은 실행기와 인자를 돌려준다. */
    private Begun begin(CurrentUser user, UUID actionId) {
        users.findByIdForUpdate(user.id()).orElseThrow(ConnectorActionDetails::notFound);
        var action = actions.findByPublicIdForUpdate(actionId).orElseThrow(ConnectorActionDetails::notFound);
        if (!Objects.equals(action.userId(), user.id()) || !ControlPlaneActions.owns(action)) {
            throw ConnectorActionDetails.notFound();
        }
        Instant now = clock.instant();
        if (action.status() != ActionStatus.PENDING || !action.expiresAt().isAfter(now)) {
            throw new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, "control plane action is not pending");
        }
        if (stoppedSubtasks.stopped(action)) {
            // 그만둔 하위 작업의 승인이 남았다. 실행하지 않고 끝낸다(multi-task-card 설계 「그만두기」)
            action.refuse(ConnectorAction.TASK_STOPPED, now);
            ConnectorAction saved = actions.save(action);
            new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(saved));
            return new Begun(ConnectorActionDetails.view(saved, Optional.empty()), null, null, null);
        }
        action.beginExecution(now);
        if (ControlPlaneActions.BROWSER_PAGE_ACT.equals(action.toolName()) && approvalBrowser.screenPassedSince(user.id(), action.createdAt())) {
            var stale = ControlPlaneActionOutcome.failed("그사이 다른 작업이 브라우저 화면을 썼어요. 지금 화면을 읽고 다시 준비해 주세요.", "screen_passed");
            return new Begun(record(action, stale, now), null, null, null);
        }
        if (ControlPlaneActions.BROWSER_APPROVAL_TOOLS.contains(action.toolName()) && action.conversationId() != null && wake.attended(action)) {
            // 사람이 이어 가는 카드를 승인한 것은 사용자가 메시지를 보낸 것과 같은 행동이라 연속 상한을 새로 센다(설계 DECISION16).
            // 다음 카드도 사람이 승인해야 하므로 사람 없이 끝없이 돌지 않는다
            conversationWriter.resetAutoTurns(action.conversationId());
        }
        Optional<Map<String, String>> args = action.executableArgs().flatMap(ControlPlaneApprovals::parse);
        Optional<ControlPlaneActionRunner> runner = runners.stream()
            .filter(candidate -> candidate.toolName().equals(action.toolName()))
            .findFirst();
        if (args.isPresent() && runner.isPresent() && runner.get().outsideTransaction()) {
            // 상태만 커밋한다. 결과를 적는 트랜잭션이 사건을 낸다.
            actions.save(action);
            return new Begun(null, runner.get(), args.get(), action);
        }
        // 실행기의 저장소 예외는 잡지 않는다. 이 트랜잭션이 되돌림으로 표시돼 실패로 적어도 커밋되지 않는다.
        // 그대로 내보내 승인 전체를 되돌리고 카드는 기다리는 채로 남긴다. 사용자는 다시 승인할 수 있다.
        ControlPlaneActionOutcome outcome = args.isEmpty() || runner.isEmpty()
            ? ControlPlaneActionOutcome.failed(UNREADABLE)
            : runner.get().run(user, args.get(), action);
        return new Begun(record(action, outcome, now), null, null, null);
    }


    /** 트랜잭션 밖에서 돈 동작의 결과를 적는다. 그 사이 정리가 줄을 끝냈으면 건드리지 않고 지금 상태를 돌려준다. */
    private ConnectorActionView finish(CurrentUser user, UUID actionId, ControlPlaneActionOutcome outcome) {
        users.findByIdForUpdate(user.id()).orElseThrow(ConnectorActionDetails::notFound);
        var action = actions.findByPublicIdForUpdate(actionId).orElseThrow(ConnectorActionDetails::notFound);
        if (action.status() != ActionStatus.EXECUTING) {
            return ConnectorActionDetails.view(action, Optional.empty());
        }
        return record(action, outcome, clock.instant());
    }


    private ConnectorActionView record(ConnectorAction action, ControlPlaneActionOutcome outcome, Instant now) {
        if (outcome.succeeded()) {
            bodies.succeed(action, outcome.message(), now);
        } else {
            bodies.fail(action, outcome.errorCode() == null ? FAILED : outcome.errorCode(), outcome.message(), now);
        }
        if (outcome.handoffTab() != null) {
            handOff(action, outcome.handoffTab(), now);
        } else {
            new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(action));
        }
        return ConnectorActionDetails.view(action, Optional.empty());
    }


    /**
     * 화면 조작이 사람만 할 단추 앞에서 멈췄다. 그 승인 줄에 넘기기를 적고 대화의 넘기기 카드와 알림을 낸다(docs/features/browser/agent-browser/design.md
     * 의 「PR3 사람 몫 자동 멈춤」). 카드는 그 카드의 단추가 닫는다. 승인 결과를 적는 트랜잭션이 이미 잠근 줄이라 저장하지 않고, 변경 사건은 알림과 함께 낸다.
     */
    private void handOff(ConnectorAction action, String tab, Instant now) {
        action.handOff(ActionHandoff.open(HandoffNeed.HUMAN_STEP, tab, now));
        openings.announce(action, HandoffNotice.of(ControlPlaneActions.TITLE));
    }


    private static Optional<Map<String, String>> parse(String json) {
        try {
            return Optional.of(JSON.readValue(json, new TypeReference<Map<String, String>>() {
            }));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }
}
