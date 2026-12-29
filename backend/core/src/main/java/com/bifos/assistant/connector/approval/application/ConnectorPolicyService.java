package com.bifos.assistant.connector.approval.application;

import java.time.Duration;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.connector.approval.application.port.DirectedWrites;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import static com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies.confirmedTool;
import static com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies.ownServerTool;
import static com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies.servesTool;

import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.connector.action.application.ConnectorApprovalRows;
import com.bifos.assistant.connector.action.application.RestoredTargets;
import com.bifos.assistant.connector.action.application.dto.RestoredCheck;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.config.ConnectorPolicyProperties;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionKey;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision.CheckBoundary;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.worklog.domain.WorkLogUnavailable;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import com.bifos.assistant.connector.approval.application.dto.DirectedGrant;
import com.bifos.assistant.connector.connection.domain.TargetArgument;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 커넥터 도구 호출 하나를 판정하고 {@code connector_action} 에 한 줄을 남긴다(ADR-049).
 *
 * <p>순서는 {@code docs/features/connectors/connector-policy/flow.md} 의 「도구 호출 판정」 이 갖는다. 줄을 남기지 않는 호출은 두 가지다. 실행이나 연결을
 * 찾지 못한 호출은 줄에 적을 사용자와 에이전트를 알 수 없어서이고, 같은 키로 다른 도구나 다른 인자를 보낸 호출은 키가
 * 유니크라 새 줄을 만들 수 없어서다.
 *
 * <p>연결은 그 실행의 에이전트에 붙은 바인딩에서 고른다(ADR-20261204 / connector-binding). 한 에이전트에 연결이 여럿이므로 등록 이름의 서버 앞부분이
 * 맞는 바인딩 하나를 쓴다.
 *
 * <p>통과로 답하는 것은 판정이 허용일 때뿐이다. 승인이 필요한 호출은 막고 인자 원문과 함께 {@code PENDING} 으로
 * 저장한다(ADR-050). 실행은 주인이 승인한 뒤 {@link ConnectorActionService} 가 한다. 그 밖의 줄은 인자 원문을 저장하지 않고
 * 해시만 남긴다.
 *
 * <p>{@code mcp} 패키지의 인증 주체를 모르게 하려고 profile 이름과 session 값을 문자열로 받는다.
 */
@Slf4j
@Service
public class ConnectorPolicyService {
    static final ToolFailureText CONTEXT_MESSAGE = ToolFailureText.askUser("이 도구 호출의 실행 맥락을 확인하지 못해 실행하지 않았다.");

    /** 브라우저 차례가 아니라 막은 답의 요약이다. */
    static final String BROWSER_TURN_NOTE = "브라우저 차례가 아니라 막았다";
    private static final ToolFailureText POLICY_UNAVAILABLE_MESSAGE = ToolFailureText.alternative("이 도구의 사용 정책을 지금 확인하지 못해 실행하지 않았다.", "다른 도구가 있으면 그것으로 해 보고, 없으면 잠시 뒤 다시 해 달라고 알린다");
    private static final ToolFailureText NOT_READY_MESSAGE = ToolFailureText.askUser("이 연결이 준비되지 않아 실행하지 않았다. 사용자에게 외부 서비스 연결에서 연결을 확인하라고 알린다.");
    /** 별도 대기 도구 없이 다음 호출까지 기다릴 수 있는 짧은 시간만 재시도를 안내한다. */
    private static final Duration BINDING_RETRY_WINDOW = Duration.ofSeconds(2);
    private final RunRetryBudget bindingRetries = new RunRetryBudget();
    /** 재시작이 필요한 바인딩이다. 저절로 풀리지 않고 관리자 반영 완료가 있어야 풀린다. */
    static final ToolFailureText BINDING_RESTART_MESSAGE = ToolFailureText.askUser("이 에이전트에 붙인 연결은 관리자가 반영을 마쳐야 쓸 수 있다. 지금은 실행하지 않았으니 사용자에게 관리자의 반영을 기다리라고 알린다.");

    private static final ToolFailureText UNDECLARED_MESSAGE = ToolFailureText.askUser("이 도구는 사용이 허락되지 않아 실행하지 않았다. 다시 부르지 않는다.");
    private static final ToolFailureText RISK_NOT_OPEN_MESSAGE = ToolFailureText.askUser("이 도구는 아직 열리지 않아 실행하지 않았다. 다시 부르지 않는다.");
    private static final ToolFailureText ARGS_TOO_LARGE_MESSAGE = ToolFailureText.alternative("인자가 너무 커서 실행하지 않았다.", "인자를 나눠서 다시 부른다");
    private static final ToolFailureText FORMULA_REFUSED_MESSAGE = ToolFailureText.alternative(
        "넣으려는 값에 수식으로 읽힐 수 있는 글(= 이나 + 로 시작하거나, - 로 시작하는데 수나 전화번호가 아닌 글)이 있거나 값의 모양을 읽지 못해 하나도 쓰지 않았다.",
        "전화번호처럼 글 그대로 남겨야 하는 값은 앞에 작은따옴표(')를 붙이고, 증가율처럼 수면 + 를 빼고 다시 부른다. 수식을 넣으려던 것이면 넣지 않고 사용자에게 알린다. 그런 글이 없는데 막혔으면 값을 줄마다의 배열로 고쳐 다시 부른다");
    private static final ToolFailureText READ_ONLY_RUN_MESSAGE = ToolFailureText.askUser("사용자가 맡기지 않은 실행에서는 승인이 필요한 도구를 쓸 수 없습니다.");
    /** 쓰기를 거절당한 실행이 다음에 할 일이다. 맡은 실행은 할 일을 남길 수 없어 결과로 제안한다. */
    private static final String PROPOSE_NEXT = "이 도구를 다시 부르지 않고, 하려던 일을 follow_up_propose 로 할 일에 남겨 사용자에게 카드로 제안한다. "
        + "그 도구를 쓸 수 없거나 맡은 일이면 하려던 일을 결과에 적어 제안한다. 나머지 일은 이어 간다";
    private static final ToolFailureText PROPOSE_WRITE_MESSAGE = ToolFailureText.alternative(
        "이 실행에서는 바깥 서비스에 쓰는 이 도구를 쓸 수 없어 실행하지 않았다.", PROPOSE_NEXT);
    /** 플러그인이 도구를 선언하지 않았다. 읽기일 수도 있어 쓰기라고 하지 않는다. */
    private static final ToolFailureText UNKNOWN_TOOL_MESSAGE = ToolFailureText.alternative(
        "플러그인이 이 도구를 읽기라고 알리지 않아 읽기인지 알 수 없어 막았다.", PROPOSE_NEXT);
    private static final ToolFailureText ATTENDED_WRITE_MESSAGE = ToolFailureText.alternative(
        "사람이 연 대화에서만 쓸 수 있는 도구라 실행하지 않았다.", PROPOSE_NEXT);
    private static final ToolFailureText ATTENDED_ONLY_MESSAGE = ToolFailureText.askUser("사람이 연 대화에서만 쓸 수 있는 도구입니다. 예약 작업과 먼저 살펴보기에서는 부르지 않습니다.");

    /** 예약에 정한 곳이 아니라 막은 답의 요약이다. */
    static final String OTHER_TARGET_NOTE = "예약에 정한 곳이 아니라 막았다";
    private static final ToolFailureText OTHER_TARGET_MESSAGE = ToolFailureText.alternative(
        "이 예약 작업에 정해 둔 곳이 아니라 쓰지 않았다. 정해 둔 번호와 똑같은 번호를 줄 때만 쓴다.",
        "정해 둔 곳에 쓰려던 것이면 이번 실행의 지시에 적힌 번호를 그대로 넣어 다시 부른다. 다른 곳에 쓰려던 것이면 이 도구를 다시 부르지 않고, 하려던 일을 follow_up_propose 로 할 일에 남긴다. 나머지 일은 이어 간다");
    /** 되살린 대상 때문에 막은 답의 요약이다. */
    static final String RESTORED_NOTE = "사용자가 되살린 대상이라 막았다";
    /** 되살린 대상인지 읽지 못해 막은 답의 요약이다. */
    static final String RESTORED_UNREADABLE_NOTE = "되살린 대상인지 확인하지 못해 막았다";
    private static final String SKIP_RESTORED_NEXT = "그 번호와 그 이름을 빼고 나머지만 다시 부른다. 남는 것이 없으면 부르지 않는다. "
        + "되살린 것은 그대로 두었다고 결과에 적는다";
    private static final ToolFailureText RESTORED_UNREADABLE_MESSAGE = ToolFailureText.alternative(
        "사용자가 되살린 대상인지 확인하지 못해 쓰지 않았다.", PROPOSE_NEXT);
    /** 번호를 알 수 없는 되살린 기록 때문에 막은 답이다. 그 기록이 남아 있는 동안 계속 막히므로 사용자가 할 수 있는 길을 함께 알린다. */
    private static final ToolFailureText RESTORED_RECORD_UNREADABLE_MESSAGE = ToolFailureText.alternative(
        "사용자가 되살린 대상인지 확인하지 못해 쓰지 않았다. 전에 되살리기를 부른 기록 가운데 어느 대상을 되살렸는지 알 수 없는 것이 있다.",
        PROPOSE_NEXT + ". 대화에서 직접 시키면 된다고 결과에 까닭과 함께 적는다");

    private final PurchaseRequests purchaseRequests;
    private final ConnectorActionRepository actions;
    private final ConnectorBindingRepository bindings;
    private final SessionOwnerResolver owners;
    private final ConnectorCatalogCache catalog;
    private final LiveProperties<ConnectorPolicyProperties> properties;
    private final ApplicationEventPublisher events;
    private final ConnectorActionSignals signals;
    private final ProactiveCheckGuard checkGuard;
    private final CheckNotificationPolicy checkNotifications;
    private final DecisionFeedbackRecorder feedback;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final ConnectorApprovalRows approvalRows;
    private final ConnectorFinancialIntake financial;
    private final ConnectorPaymentContexts paymentContexts;
    private final TaskKnowledgeTrail taskKnowledgeTrail;
    private final BrowserTurnRequests browserTurns;
    private final UnattendedOrigins unattendedOrigins;
    private final DirectedWrites directedWrites;
    private final RestoredTargets restoredTargets;


    // 생성자를 직접 쓴다. TransactionTemplate 은 transaction manager 로 만들고, 검사가 시각을 고정하게 Clock 을 받는 생성자를 따로 둔다.
    @Autowired
    public ConnectorPolicyService(
        PurchaseRequests purchaseRequests,
        ConnectorActionRepository actions,
        ConnectorBindingRepository bindings,
        SessionOwnerResolver owners,
        ConnectorCatalogCache catalog,
        LiveProperties<ConnectorPolicyProperties> properties,
        ApplicationEventPublisher events,
        ConnectorActionSignals signals,
        ProactiveCheckGuard checkGuard,
        CheckNotificationPolicy checkNotifications,
        DecisionFeedbackRecorder feedback,
        ConnectorApprovalRows approvalRows,
        ConnectorFinancialIntake financial,
        ConnectorPaymentContexts paymentContexts,
        TaskKnowledgeTrail taskKnowledgeTrail,
        BrowserTurnRequests browserTurns,
        UnattendedOrigins unattendedOrigins,
        DirectedWrites directedWrites,
        RestoredTargets restoredTargets,
        PlatformTransactionManager transactionManager) {
        this(
            purchaseRequests,
            actions,
            bindings,
            owners,
            catalog,
            properties,
            events,
            signals,
            checkGuard,
            checkNotifications,
            feedback,
            approvalRows,
            financial,
            paymentContexts,
            taskKnowledgeTrail,
            browserTurns,
            unattendedOrigins,
            directedWrites,
            restoredTargets,
            transactionManager,
            Clock.systemUTC());
    }


    public ConnectorPolicyService(
        PurchaseRequests purchaseRequests,
        ConnectorActionRepository actions,
        ConnectorBindingRepository bindings,
        SessionOwnerResolver owners,
        ConnectorCatalogCache catalog,
        LiveProperties<ConnectorPolicyProperties> properties,
        ApplicationEventPublisher events,
        ConnectorActionSignals signals,
        ProactiveCheckGuard checkGuard,
        CheckNotificationPolicy checkNotifications,
        DecisionFeedbackRecorder feedback,
        ConnectorApprovalRows approvalRows,
        ConnectorFinancialIntake financial,
        ConnectorPaymentContexts paymentContexts,
        TaskKnowledgeTrail taskKnowledgeTrail,
        BrowserTurnRequests browserTurns,
        UnattendedOrigins unattendedOrigins,
        DirectedWrites directedWrites,
        RestoredTargets restoredTargets,
        PlatformTransactionManager transactionManager,
        Clock clock) {
        this.purchaseRequests = purchaseRequests;
        this.actions = actions;
        this.bindings = bindings;
        this.owners = owners;
        this.catalog = catalog;
        this.properties = properties;
        this.events = events;
        this.signals = signals;
        this.checkGuard = checkGuard;
        this.checkNotifications = checkNotifications;
        this.feedback = feedback;
        this.approvalRows = approvalRows;
        this.financial = financial;
        this.paymentContexts = paymentContexts;
        this.taskKnowledgeTrail = taskKnowledgeTrail;
        this.browserTurns = browserTurns;
        this.unattendedOrigins = unattendedOrigins;
        this.directedWrites = directedWrites;
        this.restoredTargets = restoredTargets;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }


    /**
     * @param profileName 토큰이 증명한 profile
     * @param rootSessionId 서명을 확인한 루트 session
     * @param sessionId 서명을 확인한, 도구를 부른 session
     * @param toolCallId 서명을 확인한 도구 호출 id
     * @param hermesTool 서명을 확인한 등록 이름
     * @param toolName hook 이 대응 파일에서 찾은 원래 도구 이름. 서명하지 않은 값이라 그대로 믿지 않는다. 없으면 null
     * @param argsJson 서명을 확인한 인자 글
     */
    public ConnectorPolicyAnswer decide(
        String profileName,
        String rootSessionId,
        String sessionId,
        String toolCallId,
        String hermesTool,
        String toolName,
        String argsJson) {
        Instant receivedAt = Instant.now(clock);
        if (RunSession.synthetic(rootSessionId) || RunSession.synthetic(sessionId)) {
            return blockedWithoutRecord("합성 평가에서는 플러그인을 사용할 수 없습니다.");
        }
        if (RunSession.withoutTools(rootSessionId) || RunSession.withoutTools(sessionId)) {
            return blockedWithoutRecord("이번 판단 실행은 도구를 쓸 수 없다. 입력만 보고 답한다.");
        }
        String dedupeKey = ConnectorActionKey.of(profileName, rootSessionId, sessionId, toolCallId)
            .value();
        String argsSha256 = Sha256.hex(argsJson);
        Optional<ConnectorAction> recorded = actions.findByDedupeKey(dedupeKey);
        if (recorded.filter(row -> ConnectorManifests.unavailable(row.connectorId())).isPresent()) {
            return retired();
        }
        if (recorded.isPresent() && !ConnectorFinancialIntake.owns(recorded.get())) {
            var internal = readManifest(recorded.get().connectorId()).flatMap(value -> internalTool(value, hermesTool));
            if (internal.isPresent()) {
                return internal.get();
            }
            return replayed(recorded.get(), hermesTool, argsSha256);
        }
        final AgentExecution origin;
        try {
            origin = owners.resolve(profileName, rootSessionId, sessionId);
        } catch (ApiException ex) {
            // 까닭은 찾는 쪽이 이미 로그에 남겼다.
            return blockedWithoutRecord("origin 실행을 찾지 못했다");
        }
        if (checkGuard.restrictedMemoryTree(origin)) {
            // 프로필 처음 나누기 트리는 플러그인 도구를 읽기도 쓰지 않는다(ADR-20261204 / memory-job-runs)
            return blockedWithoutRecord("기억 작업 트리다");
        }
        purchaseRequests.beforeRead(origin);
        List<ConnectorBinding> attached = origin.agentId() == null ? List.of() : bindings.findByAgentId(origin.agentId());
        // 등록 이름의 서버 앞부분으로 그 호출의 연결을 고른다. 대시보드가 한 profile 에서 서버 이름이 겹치지 않게 막으므로
        // 맞는 바인딩은 하나다. 둘 이상이면 어느 연결의 정책으로 판정할지 정할 수 없어 막는다.
        ConnectorBinding binding = null;
        Optional<ConnectorManifest> manifest = Optional.empty();
        int matches = 0;
        for (ConnectorBinding candidate : attached) {
            Optional<ConnectorManifest> declared = readManifest(candidate.connection().connectorId());
            if (servesTool(candidate, declared, hermesTool)) {
                binding = candidate;
                manifest = declared;
                matches++;
            }
        }
        if (matches == 0) {
            return blockedWithoutRecord("그 실행의 에이전트에 그 도구의 서버를 붙인 연결이 없다");
        }
        if (matches > 1) {
            return blockedWithoutRecord("등록 이름에 맞는 연결이 둘 이상이다");
        }
        ConnectorConnection connection = binding.connection();
        if (!connection.userId().equals(origin.userId())) {
            return blockedWithoutRecord("연결의 주인이 실행의 사용자와 다르다");
        }
        if (!binding.agent().hermesProfile().equals(profileName)) {
            return blockedWithoutRecord("바인딩의 에이전트 profile 이 토큰의 profile 과 다르다");
        }
        if (ConnectorManifests.unavailable(connection.connectorId())) {
            return retired();
        }
        ConnectionStatus usable = usableStatus(connection, binding);
        boolean bindingPending = connection.status() == ConnectionStatus.READY && binding.status() != BindingStatus.READY;

        Instant now = Instant.now(clock);
        // 등록 이름과 맞는 것을 확인한 원래 이름만 쓴다. manifest 가 없으면 확인할 수 없어 비운다.
        String confirmedTool = manifest.map(value -> confirmedTool(value, hermesTool, toolName))
            .orElse(null);
        var internal = manifest.flatMap(value -> internalTool(value, hermesTool));
        if (internal.isPresent()) {
            return internal.get();
        }
        Optional<ToolPolicy> declared = manifest.flatMap(value -> ConnectorToolPolicies.find(value, confirmedTool)); // 카드와 알림, 기록이 같은 제목을 쓴다
        boolean unattended = owners.unattendedTree(origin);
        // 금융 준비 도구의 호출과 같은 키의 금융 줄은 금융 준비가 맡는다(ADR-20261013 / financial-order-opening).
        // 사람이 연 대화에서만 부르라고 선언한 준비 도구를 사람이 없는 실행이 부르면 넘기지 않고 아래 판정이 ATTENDED_ONLY 로
        // 거절한다(ADR-20261113 / purchase-checkout). 같은 키의 금융 줄이 이미 있는 다시 오기는 지금처럼 금융 준비가 맡는다.
        boolean attendedOnlyDenied = recorded.isEmpty() && unattended && declared.map(ToolPolicy::attendedOnly).orElse(false);
        if (!attendedOnlyDenied) {
            Optional<ConnectorPolicyAnswer> financialAnswer = financial.intercept(recorded, manifest, confirmedTool, binding, origin,
                profileName, rootSessionId, sessionId, toolCallId, argsJson, Duration.between(receivedAt, Instant.now(clock)));
            if (financialAnswer.isPresent()) {
                return financialAnswer.get();
            }
        }
        // 살펴보기인지는 직접 부른 호출도 위임 자식의 호출도 같은 트리 루트로 정해진다(ADR-080). 보기만 하는지는 실행 줄이 갖는다.
        // Hermes 내장 위임(delegate_task)의 자식은 서명한 루트와 다른 session 으로 부르므로 시킨 쓰기를 물려받지 않는다.
        boolean askable = sessionId.equals(rootSessionId) && declared.filter(ToolPolicy::opensForDirectedRun).isPresent();
        Optional<DirectedGrant> grant = askable ? directedGrant(origin, hermesTool) : Optional.empty();
        // 쓸 곳을 선언한 도구는 예약에 저장한 번호와 같은 호출만 시킨 쓰기로 본다. 다르면 보기만 하는 실행의 쓰기로 거절해 줄을 남긴다.
        boolean otherTarget = grant.isPresent() && !aimsAtTarget(declared.get(), argsJson, grant.get());
        CheckBoundary boundary = checkBoundary(origin, grant.isPresent() && !otherTarget);
        ToolPolicyDecision decision = manifest.map(value -> ToolPolicyDecision.decide(
            usable,
            ownServerTool(value, hermesTool),
            ConnectorToolPolicies.decisionSchema(value),
            declared,
            false,
            false,
            false,
            argsJson.getBytes(StandardCharsets.UTF_8).length,
            boundary,
            unattended).refusingFormula(declared, argsJson))
            .orElseGet(ToolPolicyDecision::policyUnavailable);
        // 허용만 통과시킨다. 승인이 필요한 호출을 통과시키면 사람의 확인 없이 쓰기가 나간다.
        boolean passed = decision.decision() == ActionDecision.ALLOWED;
        boolean needsApproval = decision.decision() == ActionDecision.NEEDS_APPROVAL;
        // 사용자 브라우저를 쓰는 플러그인은 한 건씩 쓴다. 차례가 아니면 줄 없이 막는다.
        Optional<String> notTurn = passed && manifest.get().ownerBrowser() ? browserTurns.refusal(origin) : Optional.empty();
        if (notTurn.isPresent()) {
            return ConnectorPolicyAnswer.blocked(notTurn.get(), BROWSER_TURN_NOTE);
        }
        // 사용자가 되살린 대상이 섞인 시킨 쓰기는 통째로 막는다. 모델이 그것을 빼고 새로 부르므로 줄을 남기지 않는다.
        if (passed && boundary == CheckBoundary.DIRECTED_WRITE) {
            Optional<ConnectorPolicyAnswer> restored = restoredRefusal(origin.userId(), manifest.get(), declared.get(), argsJson);
            if (restored.isPresent()) {
                return restored.get();
            }
        }
        if (needsApproval) {
            // 같은 실행이 같은 도구를 같은 인자로 다시 불렀다. 새 줄을 만들지 않고 앞선 요청의 번호로 답한다.
            Optional<ConnectorAction> waiting = actions.findFirstByOriginExecutionIdAndHermesToolAndArgsSha256AndStatusOrderByIdAsc(
                origin.id(), hermesTool, argsSha256, ActionStatus.PENDING);
            if (waiting.isPresent()) {
                return answer(waiting.get());
            }
        }
        ConnectorAction action = ConnectorAction.decided(
            connection,
            origin.agentId(),
            origin,
            hermesTool,
            confirmedTool,
            decision,
            passed,
            dedupeKey,
            argsSha256,
            now);
        if (boundary == CheckBoundary.READ_ONLY || boundary == CheckBoundary.READ_RISK_ONLY) {
            action.markCheckTree();
        }
        if (needsApproval) {
            action.awaitApproval(now.plus(properties.current().approvalTtl()));
        }
        try {
            ConnectorAction saved = transactions.execute(status -> {
                // 승인 줄은 인자 원문을 봉인해 저장하고, 앞 카드를 닫는 도구면 같은 트랜잭션에서 앞 카드를 닫는다.
                ConnectorAction stored = needsApproval
                    ? approvalRows.storePending(action, argsJson, declared, now)
                    : approvalRows.storeDecided(action, origin, declared, argsJson);
                // 알림은 승인 줄과 한 트랜잭션이다. 알림 저장이 실패하면 승인 줄도 남지 않는다(ADR-070).
                if (needsApproval && stored.conversationId() != null && checkNotifications.allows(origin)) {
                    signals.notifyRequested(stored, ConnectorActionView.titleOf(declared));
                }
                return stored;
            });
            if (needsApproval) {
                recordSurfaced(saved, now);
            }
            // 사건은 커밋한 뒤에 낸다. 받은 쪽이 읽었을 때 줄이 있어야 한다.
            if (needsApproval && saved.conversationId() != null) {
                events.publishEvent(new ConnectorActionChanged(saved.conversationId(), saved.publicId()));
            }
            if (bindingPending && saved.denyReason() == ActionDenyReason.NOT_READY) {
                return ConnectorPolicyAnswer.blocked(bindingPendingMessage(binding, origin.id(), now).text(), ConnectorPolicyAnswer.CONNECTION_NOTE);
            }
            if (otherTarget && saved.denyReason() == ActionDenyReason.READ_ONLY_RUN) {
                return ConnectorPolicyAnswer.blocked(OTHER_TARGET_MESSAGE.text(), OTHER_TARGET_NOTE);
            }
            // 결제 넘기기 맥락을 선언한 도구는 허용할 때 그 대화의 마지막 결제 넘기기를 싣는다. 다시 오기(replayed)는 싣지 않는다.
            if (passed) {
                taskKnowledgeTrail.visitConnector(origin.id(), connection.connectorId());
            }
            return paymentContexts.attach(answer(saved), declared, origin, manifest);
        } catch (DataIntegrityViolationException ex) {
            // 같은 호출이 동시에 와 유니크 제약에 걸렸다. 먼저 저장된 줄의 판정을 그대로 돌려준다.
            return actions.findByDedupeKey(dedupeKey)
                .map(first -> replayed(first, hermesTool, argsSha256))
                .orElseThrow(() -> ex);
        } catch (WorkLogUnavailable ex) {
            log.warn("작업 기록을 남기지 못해 판정 줄과 함께 되돌리고 막았다(DECISION30) reason={}", ex.getMessage());
            return new ConnectorPolicyAnswer(false, POLICY_UNAVAILABLE_MESSAGE.text(), null);
        }
    }


    /** 승인 줄을 보인 판단 피드백 사건이다. 커밋한 뒤에 부르므로 바로 남는다. */
    private void recordSurfaced(ConnectorAction saved, Instant now) {
        feedback.record(FeedbackEntry.of(
            saved.userId(),
            FeedbackSubjectType.CONNECTOR_ACTION,
            saved.publicId(),
            FeedbackEventType.SURFACED,
            FeedbackActor.AGENT,
            now)
            .conversation(saved.conversationId())
            .originExecution(saved.originExecutionId())
            .version(saved.argsSha256()));
    }


    /**
     * 사람이 시작하지 않은 실행은 승인 방식과 관계없이 쓰기를 막는다. 그 값은 실행을 시작할 때 서버가 실행 줄에 적은 것이라 요청 본문이나 모델이 바꾸지 못한다. 살펴보기 트리는
     * 거기에 더해 승인이 필요한 도구를 읽기도 막는다. 사용자가 단추로 연 살펴보기의 승인 없는 쓰기는 도구 자체의 정책을 따른다.
     *
     * @param directed 사용자의 지시가 시킨 쓰기를 발화의 루트가 정한 곳에 부른 호출인가
     */
    private CheckBoundary checkBoundary(AgentExecution origin, boolean directed) {
        boolean viewOnly = unattendedOrigins.viewOnly(origin.id());
        if (checkGuard.checkOf(origin).isPresent()) {
            return viewOnly ? CheckBoundary.READ_RISK_ONLY : CheckBoundary.READ_ONLY;
        }
        if (!viewOnly) {
            return CheckBoundary.NOT_CHECK;
        }
        return directed ? CheckBoundary.DIRECTED_WRITE : CheckBoundary.VIEW_ONLY;
    }


    /** 쓸 곳을 선언하지 않은 도구는 번호를 보지 않는다. */
    private static boolean aimsAtTarget(ToolPolicy policy, String argsJson, DirectedGrant grant) {
        String argument = policy.scheduledWrite().target();
        return argument == null || TargetArgument.matches(argsJson, argument, grant.targetId());
    }


    /** 되살린 대상에 쓰려는 호출의 거절이다. 겹치지 않으면 빈 값이다. 되살린 기록을 읽지 못하면 쓰지 않는다. */
    private Optional<ConnectorPolicyAnswer> restoredRefusal(Long userId, ConnectorManifest manifest, ToolPolicy policy, String argsJson) {
        RestoredCheck restored;
        try {
            restored = restoredTargets.among(userId, manifest, policy.scheduledWrite(), argsJson);
        } catch (RuntimeException ex) {
            log.warn("되살린 기록을 읽지 못해 쓰지 않았다 connector={} kind={}", manifest.id(), ex.getClass().getSimpleName());
            restored = RestoredCheck.UNREADABLE_CALL;
        }
        if (!restored.readable()) {
            ToolFailureText message = restored.unreadableRecord() ? RESTORED_RECORD_UNREADABLE_MESSAGE : RESTORED_UNREADABLE_MESSAGE;
            return Optional.of(ConnectorPolicyAnswer.blocked(message.text(), RESTORED_UNREADABLE_NOTE));
        }
        return Optional.of(restored.restored()).filter(ids -> !ids.isEmpty()).map(ids -> ConnectorPolicyAnswer.blocked(ToolFailureText.alternative(
            "사용자가 되살린 대상이 섞여 있어 하나도 쓰지 않았다. 되살린 번호: " + String.join(", ", ids), SKIP_RESTORED_NEXT).text(), RESTORED_NOTE));
    }


    /** 보기만 하는 실행에서 사용자의 지시가 시킨 쓰기면 그 답이다. 읽지 못하면 쓰지 않는다. */
    private Optional<DirectedGrant> directedGrant(AgentExecution origin, String openTool) {
        if (!unattendedOrigins.viewOnly(origin.id())) {
            return Optional.empty();
        }
        try {
            return directedWrites.grant(origin.id(), openTool);
        } catch (RuntimeException ex) {
            log.warn("시킨 쓰기인지 읽지 못해 읽기만 하게 했다 executionId={} kind={}", origin.id(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 읽지 못했거나 카탈로그에 없으면 빈 값이다. 예외 종류만 남긴다. 예외 메시지에는 원격 응답이 섞일 수 있다. */
    private Optional<ConnectorManifest> readManifest(String connectorId) {
        try {
            return catalog.find(connectorId);
        } catch (RuntimeException ex) {
            log.warn(
                "connector {} policy catalog read failed: {}",
                connectorId,
                ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /**
     * 같은 session 의 {@code tool_call_id} 는 키가 같아 새 줄을 만들지 않는다. 등록 이름이나 인자 해시가 다르면 앞의 판정을 주지 않고 막는다.
     * 허용한 줄은 연결이 여전히 그 에이전트에 붙어 있고 연결과 바인딩이 모두 {@code READY} 일 때만 다시 허용한다.
     * 막은 줄과 승인 줄은 연결 상태와 상관없이 처음 답을 돌려준다.
     */
    private ConnectorPolicyAnswer replayed(ConnectorAction recorded, String hermesTool, String argsSha256) {
        if (!recorded.hermesTool().equals(hermesTool)) {
            return blockedWithoutRecord("같은 키의 줄과 등록 이름이 다르다");
        }
        if (!recorded.argsSha256().equals(argsSha256)) {
            return blockedWithoutRecord("같은 키의 줄과 인자가 다르다");
        }
        if (recorded.passed() && !stillReady(recorded.agentId(), recorded.connectorId())) {
            log.warn("connector policy replay blocked: 허용한 줄의 연결이 지금은 READY 가 아니다");
            return new ConnectorPolicyAnswer(false, NOT_READY_MESSAGE.text(), null);
        }
        return answer(recorded);
    }


    private boolean stillReady(Long agentId, String connectorId) {
        return bindings.findByAgentId(agentId).stream()
            .filter(binding -> binding.connection().connectorId().equals(connectorId))
            .anyMatch(binding -> usableStatus(binding.connection(), binding) == ConnectionStatus.READY);
    }


    /**
     * 연결과 바인딩이 모두 {@code READY} 일 때만 판정에 {@code READY} 를 넘긴다.
     * 값 확인뿐 아니라 공유 gateway 의 MCP 서버 반영도 필요하며 승인한 호출의 실행에도 같은 규칙을 쓴다.
     */
    static ConnectionStatus usableStatus(ConnectorConnection connection, ConnectorBinding binding) {
        return connection.status() == ConnectionStatus.READY && binding.status() == BindingStatus.READY
            ? ConnectionStatus.READY
            : ConnectionStatus.PENDING;
    }


    private static ConnectorPolicyAnswer retired() {
        return new ConnectorPolicyAnswer(false, "이 플러그인의 접수가 끝났어요. 기본 비서에게 새 대화에서 다시 부탁해 주세요.", null);
    }


    static ConnectorPolicyAnswer blockedWithoutRecord(String reason) {
        log.warn("커넥터 도구 호출을 줄 없이 막았다 reason={}", reason);
        return new ConnectorPolicyAnswer(false, CONTEXT_MESSAGE.text(), null);
    }


    /** 시스템만 부르는 도구를 모델이 직접 불렀을 때의 거절이다. 구매 준비 도구면 상품 고르기 카드로 안내한다. */
    private static Optional<ConnectorPolicyAnswer> internalTool(ConnectorManifest manifest, String hermesTool) {
        var guard = manifest.executionGuard();
        boolean offerPreparation = guard != null && guard.path("offer_tool").isString() && guard.path("prepare_tool").isString()
            && HermesToolName.of(manifest.mcpServer(), guard.path("prepare_tool").stringValue()).equals(hermesTool);
        if (offerPreparation) {
            return Optional.of(ConnectorPolicyAnswer.blocked(ToolFailureText.alternative(
                "이 도구는 시스템만 부를 수 있다.", "구매를 시작하려면 상품 고르기 카드를 띄운다").text(), null));
        }
        boolean internal = manifest.tools().stream().anyMatch(tool -> tool.controlPlaneOnly()
            && HermesToolName.of(manifest.mcpServer(), tool.name()).equals(hermesTool));
        return internal ? Optional.of(ConnectorPolicyAnswer.blocked(ToolFailureText.askUser("이 도구는 시스템만 부를 수 있다.").text(), null)) : Optional.empty();
    }


    /** 승인 줄은 지금 상태와 상관없이 승인을 기다리라는 글과 그 번호로 답한다. 같은 호출이 다시 와도 답이 같다. */
    private static ConnectorPolicyAnswer answer(ConnectorAction action) {
        if (action.status() != null) {
            return ConnectorApprovalReply.of(action);
        }
        if (action.passed()) {
            return ConnectorPolicyAnswer.allowedBy(action.id());
        }
        String note = action.denyReason() == ActionDenyReason.NOT_READY ? ConnectorPolicyAnswer.CONNECTION_NOTE : null;
        return ConnectorPolicyAnswer.blocked(message(action).text(), note);
    }


    private static ToolFailureText message(ConnectorAction action) {
        ActionDenyReason reason = action.denyReason();
        if (reason == null) {
            return CONTEXT_MESSAGE;
        }
        return switch (reason) {
            case POLICY_UNAVAILABLE -> POLICY_UNAVAILABLE_MESSAGE;
            case NOT_READY -> NOT_READY_MESSAGE;
            case UNDECLARED -> UNDECLARED_MESSAGE;
            case RISK_NOT_OPEN -> RISK_NOT_OPEN_MESSAGE;
            case ARGS_TOO_LARGE -> ARGS_TOO_LARGE_MESSAGE;
            case FORMULA_REFUSED -> FORMULA_REFUSED_MESSAGE;
            // 쓰기는 카드로 제안하게 하고, 읽기는 대신할 길이 없어 사용자에게 알리게 한다
            case READ_ONLY_RUN -> action.risk() == null ? UNKNOWN_TOOL_MESSAGE
                : action.risk() == ToolRisk.READ ? READ_ONLY_RUN_MESSAGE : PROPOSE_WRITE_MESSAGE;
            case ATTENDED_ONLY -> action.risk() == ToolRisk.READ ? ATTENDED_ONLY_MESSAGE : ATTENDED_WRITE_MESSAGE;
        };
    }


    /** 재시작 대기는 관리자를, 반영 예정이 남았으면 잠시 뒤를 기다린다. 예정 없이 남은 바인딩은 저절로 풀리지 않아 연결 확인을 안내한다. */
    private ToolFailureText bindingPendingMessage(ConnectorBinding binding, Long executionId, Instant now) {
        if (binding.restartRequired()) {
            return BINDING_RESTART_MESSAGE;
        }
        if (binding.applyDueAt() == null) {
            return NOT_READY_MESSAGE;
        }
        String message = "이 에이전트에 붙인 연결이 아직 반영되지 않아 실행하지 않았다.";
        Duration wait = Duration.between(now, binding.applyDueAt());
        if (wait.compareTo(BINDING_RETRY_WINDOW) > 0 || !bindingRetries.take(executionId, binding.connection().connectorId())) {
            return ToolFailureText.askUser(message);
        }
        long seconds = Math.max(1, wait.toSeconds() + (wait.getNano() > 0 ? 1 : 0));
        return ToolFailureText.alternative(message, "반영 예정까지 " + seconds + "초 기다린 뒤 한 번만 다시 부른다");
    }
}
