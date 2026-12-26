package com.bifos.assistant.connector.action.domain;

import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * 커넥터 도구 호출 하나의 판정과, 승인이 필요했던 호출의 승인 줄이다(ADR-049, ADR-050).
 *
 * <p>칸의 뜻은 {@code backend/docs/data-schema.md} 의 「connector_action」 이 갖는다. 사용자와 에이전트는 번호로만 두고 외래 키를 걸지 않는다.
 * 승인하면서 준 허락도 이 줄의 {@code grant_*} 칸이 갖는다(ADR-20261202 / table-drop-steps). 허락은 다른 트랜잭션이 허락 칸만
 * 바꾸는 갱신으로 거두므로, 바꾼 칸만 쓰는 {@code @DynamicUpdate} 로 그 사이 읽어 둔 엔티티의 저장이 거둔 시각을 지우지 않게 한다.
 */
@Entity
@DynamicUpdate
@Table(
    name = "connector_action",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_connector_action_dedupe_key", columnNames = "dedupe_key"),
        @UniqueConstraint(name = "uk_connector_action_public_id", columnNames = "public_id")
    })
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ConnectorAction {

    /**
     * 승인은 받았으나 연결이나 바인딩이 준비되지 않았거나, 정책을 읽지 못했거나, 인자 본문을 풀지 못해 실행하지 않고 끝낸 줄의 {@code errorCode} 다. 다시
     * 시도로 풀릴 수 있다. 2026-12 전의 줄은 정책 막음과 원고 바뀜도 이 값이다.
     */
    public static final String NOT_EXECUTABLE = "not_executable";
    /** 승인은 받았으나 지금 정책이 그 도구를 막아 실행하지 않고 끝낸 줄의 {@code errorCode} 다. 다시 시도해도 같은 자리에서 막힌다. */
    public static final String POLICY_DENIED = "policy_denied";
    /** 저장을 시작하기 전에 원고가 바뀌어 저장하지 않고 끝낸 줄의 {@code errorCode} 다. 바뀐 원고는 새 미리보기가 필요하다. */
    public static final String DRAFT_STALE = "draft_stale";
    /** 그 줄을 만든 맡긴 일이나 하위 작업을 그만둬 실행하지 않고 끝냈다. */
    public static final String TASK_STOPPED = "task_stopped";

    /** 원고 저장 줄의 등록 이름이다. 승인 없이 시작하므로 시작 전 상태({@code PENDING})여도 사람의 답을 기다리지 않는다. */
    public static final String CONTENT_DRAFT_SAVE = "fos_content_draft_save";

    /** 연결을 해제하거나 값을 다시 등록해 끝낸 줄의 {@code errorCode} 다. */
    public static final String CONNECTION_CHANGED = "connection_changed";

    /** 상시 허락을 닫은 도구의 인자에 화면에서 가려지는 글이 있어 실행하지 않고 끝낸 줄의 {@code errorCode} 다(ADR-065). */
    public static final String HIDDEN_ARGS = "hidden_args";

    /**
     * 시스템이 실행하지 못하고 닫은 승인 줄의 까닭이다. 사람이 「다시 시도」 나 「닫기」 로 확인할 때까지 보드의 대기 열에 실패로 남는다
     * (docs/features/agent/work-tree/design.md 의 「끝난 승인 줄의 자리」). 그만두기({@link #TASK_STOPPED}), 새 카드가 닫은 줄, 원고 바뀜은 들지 않는다.
     */
    public static final Set<String> UNEXECUTED_CODES = Set.of(NOT_EXECUTABLE, HIDDEN_ARGS, CONNECTION_CHANGED, POLICY_DENIED);

    public static final String UNREADABLE_ARGS = "읽을 수 없는 인자입니다.";
    public static final String UNREADABLE_RESULT = "읽을 수 없는 결과입니다.";
    public static final String BODY_ERASED = "본문 삭제됨";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 화면과 모델에 보이는 승인 요청 번호다(ADR-025). 넣을 때 Hibernate 가 v7 을 채우고 {@code BINARY} 로 못 박아 H2 와 MySQL 이 같은 16바이트로 저장한다.
     */
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "public_id", nullable = false, updatable = false, columnDefinition = "BINARY(16)")
    private UUID publicId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 판정한 실행의 에이전트다. 승인한 호출은 그 profile 에서 실행하고, 옛 줄은 옛 커넥터 에이전트를, 정리한 줄은 빈 값이다(ADR-20261009 / agent-purge). */
    @Column(name = "agent_id")
    private Long agentId;

    @Column(name = "connector_id", nullable = false, length = 64)
    private String connectorId;

    /** MCP 서버의 원래 도구 이름이다. 등록 이름과 맞는 원래 이름을 확인하지 못한 호출은 비운다. */
    @Column(name = "tool_name", length = 128)
    private String toolName;

    /** hook 이 받은 등록 이름이다. */
    @Column(name = "hermes_tool", nullable = false, length = 128)
    private String hermesTool;

    @Enumerated(EnumType.STRING)
    @Column(name = "risk", length = 16)
    private ToolRisk risk;

    @Enumerated(EnumType.STRING)
    @Column(name = "approval_mode", length = 16)
    private ToolApproval approvalMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision", nullable = false, length = 20)
    private ActionDecision decision;

    @Enumerated(EnumType.STRING)
    @Column(name = "deny_reason", length = 40)
    private ActionDenyReason denyReason;

    /** hook 에 통과로 답했는가. */
    @Column(name = "passed", nullable = false)
    private boolean passed;

    /** 먼저 살펴보기 트리의 실행에서 나온 줄인가. 그 트리의 쓰기는 허락과 상관없이 늘 승인을 받아 대화 허락을 주지 않는다. */
    @ColumnDefault("false")
    @Column(name = "check_tree", nullable = false)
    private boolean checkTree;

    /** 이 승인 줄을 만든 예약 작업 발화({@code task_run.id})다. 예약 작업의 승인 줄이 아니면 비어 있다. 한 발화의 줄을 카드 한 장으로 묶는다. */
    @Column(name = "scheduled_run_id", updatable = false)
    private Long scheduledRunId;

    /** 그 발화의 예약 작업이다. {@code SCHEDULED_TASK} 허용이 통하는 범위다. */
    @Column(name = "scheduled_task_id", updatable = false)
    private Long scheduledTaskId;

    /** 승인 줄만 채운다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20)
    private ActionStatus status;

    @Column(name = "origin_execution_id", nullable = false)
    private Long originExecutionId;

    /** 그 실행의 대화다. 대화 없이 돈 실행이면 비운다. */
    @Column(name = "conversation_id")
    private Long conversationId;

    /** 최종 구매 승인에서 시작한 시도가 속한 상품 카드다. 카드가 새 개정으로 열려도 남긴다. */
    @Column(name = "product_offer_id", updatable = false)
    private Long productOfferId;

    @Column(name = "dedupe_key", nullable = false, length = 64)
    private String dedupeKey;

    /** 승인 줄만 채운다. hook 이 보낸 글자 그대로다. */
    @Convert(converter = StoredActionBodyConverter.class)
    @Column(name = "args_json", columnDefinition = "MEDIUMTEXT")
    private StoredActionBody storedArgsJson;

    @Column(name = "args_key_id")
    private Long argsKeyId;

    /** 인자 글의 SHA-256 이다. 원문을 두지 않는 줄에서도 무엇을 불렀는지 맞춰 볼 수 있다. */
    @Column(name = "args_sha256", nullable = false, length = 64)
    private String argsSha256;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "executed_at")
    private Instant executedAt;

    @Column(name = "result_text", columnDefinition = "MEDIUMTEXT")
    private String storedResultText;

    @Column(name = "result_key_id")
    private Long resultKeyId;

    @Transient
    @Getter(AccessLevel.NONE)
    private ConnectorActionBodyOpener opener;

    @Transient
    @Getter(AccessLevel.NONE)
    private String plainArgs;

    @Transient
    @Getter(AccessLevel.NONE)
    private String plainResult;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "result_delivered_at")
    private Instant resultDeliveredAt;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    /** 대화 purge에서 인자와 결과 및 실행 snapshot 본문을 지운 시각이다. 감사 칸은 남긴다. */
    @Column(name = "body_erased_at")
    private Instant bodyErasedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** 플러그인이 사람에게 화면을 넘긴 기록이다. 넘기지 않은 줄은 null 이다. */
    @Embedded
    private ActionHandoff handoff;

    /** 현재 열린 로그인 카드에서 처음 고른 공개 이름과 그림이다. */
    @Column(name = "login_site_display", columnDefinition = "MEDIUMTEXT")
    private String loginSiteDisplay;

    /** 승인한 실행이 사람 화면에서 멈춰 이어 갈 표식이다. 멈춘 적 없는 줄은 null 이다. */
    @Embedded
    private ActionWaiting waiting;

    /** 승인하면서 함께 준 허락이다. 허락을 주지 않은 줄은 null 이다(ADR-20261202 / table-drop-steps). */
    @Embedded
    private ActionGrant grant;

    /** 결제 묶음의 첫 줄 번호다. 첫 줄은 자기 번호를 적고, 결제 넘기기가 아닌 줄은 null 이다(docs/features/connectors/payment-handoff/design.md). */
    @Column(name = "payment_root_id")
    private Long paymentRootId;

    /** 첫 줄에만 있는 결제 묶음 상태의 암호문이다. 대화 purge 가 지운다. */
    @Column(name = "payment_flow", columnDefinition = "TEXT")
    private String paymentFlow;

    @Column(name = "payment_flow_key_id")
    private Long paymentFlowKeyId;

    /** 묶음이 서버나 비서, 새 승인 카드를 기다리기 시작한 시각이다. 기다리는 상태가 아니면 null 이다. */
    @Column(name = "payment_wait_since")
    private Instant paymentWaitSince;

    /** 첫 줄에만 있다. 다시 알림 시계가 센 시작 시각이다. 사람이 화면을 연 동안과 넘기기가 닫힌 뒤는 null 이다. */
    @Column(name = "payment_clock_from")
    private Instant paymentClockFrom;

    /** 첫 줄에만 쓴다. 지금 시계로 보낸 다시 알림 수다. */
    @ColumnDefault("0")
    @Column(name = "payment_reminded", nullable = false, columnDefinition = "TINYINT")
    private int paymentReminded;

    @Column(name = "login_activity_at", updatable = false)
    private Instant loginActivityAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "login_replacement_id", updatable = false, columnDefinition = "BINARY(16)")
    private UUID loginReplacementId;

    @Column(name = "login_dispatch", updatable = false, length = 16)
    private String loginDispatch;

    /** 봉인한 인자에 사이트가 없는 로그인 카드의 사이트(등록 도메인)다. 저장한 뒤에는 조건부 갱신으로만 채운다. */
    @Column(name = "login_site", updatable = false, length = 253)
    private String loginSite;


    public Instant loginActivityAt() {
        return loginActivityAt == null ? handoff.at() : loginActivityAt;
    }


    /** 카드를 낼 때 아는 로그인 사이트를 적는다. 저장하기 전에만 부른다. 모르면 null 이다. */
    public void rememberLoginSite(String site) {
        this.loginSite = site;
    }


    /** 승인 상태를 만들지 않는 내부 선택 카드다. */
    public void siteChoiceUntil(Instant deadline) {
        expiresAt = deadline;
    }


    /**
     * 판정 한 줄이다. 인자 원문과 승인 상태는 담지 않는다.
     *
     * @param agentId 판정한 실행의 에이전트. 그 에이전트에 붙은 연결로 판정했다
     * @param toolName 등록 이름과 맞는 것을 확인한 원래 도구 이름. 확인하지 못했으면 null
     * @param passed hook 에 통과로 답했는가
     */
    public static ConnectorAction decided(ConnectorConnection connection, Long agentId, AgentExecution origin, String hermesTool,
        String toolName, ToolPolicyDecision decision, boolean passed, String dedupeKey, String argsSha256, Instant now) {
        return decided(connection.userId(), connection.connectorId(), agentId, origin, hermesTool, toolName, decision, passed, dedupeKey,
            argsSha256, now);
    }


    /** 연결 대신 주인과 연결 번호를 받는 판정 줄이다. Control Plane 동작의 승인 줄({@link ControlPlaneActions})이 쓴다. */
    public static ConnectorAction decided(Long userId, String connectorId, Long agentId, AgentExecution origin, String hermesTool,
        String toolName, ToolPolicyDecision decision, boolean passed, String dedupeKey, String argsSha256, Instant now) {
        ConnectorAction action = new ConnectorAction();
        action.userId = userId;
        action.agentId = agentId;
        action.connectorId = connectorId;
        action.toolName = toolName;
        action.hermesTool = hermesTool;
        action.risk = decision.risk();
        action.approvalMode = decision.approval();
        action.decision = decision.decision();
        action.denyReason = decision.denyReason();
        action.passed = passed;
        action.originExecutionId = origin.id();
        action.conversationId = origin.conversationId();
        action.dedupeKey = dedupeKey;
        action.argsSha256 = argsSha256;
        action.createdAt = now;
        return action;
    }


    /** 먼저 살펴보기 트리의 실행에서 나온 줄이라고 적는다. 저장하기 전에만 부른다. */
    public void markCheckTree() {
        this.checkTree = true;
    }


    /** 예약 작업의 발화가 만든 승인 줄이라고 적는다. 저장하기 전에만 부른다. */
    public void markScheduledRun(Long runId, Long taskId) {
        this.scheduledRunId = Objects.requireNonNull(runId);
        this.scheduledTaskId = Objects.requireNonNull(taskId);
    }


    /** 판정 줄을 승인 줄로 만든다. 저장하기 전에만 부른다. 인자는 번호를 받은 뒤 같은 트랜잭션에서 암호화해 적는다. */
    public void awaitApproval(Instant expiresAt) {
        if (decision != ActionDecision.NEEDS_APPROVAL || passed || status != null) {
            throw new IllegalStateException("only a blocked NEEDS_APPROVAL action can await approval");
        }
        this.status = ActionStatus.PENDING;
        this.expiresAt = expiresAt;
    }


    /** 같은 상품 카드를 다시 승인해도 각 시도가 어느 카드에 속했는지 보존한다. */
    public void awaitPurchaseApproval(Long productOfferId, Instant expiresAt) {
        Objects.requireNonNull(productOfferId);
        awaitApproval(expiresAt);
        this.productOfferId = productOfferId;
    }


    /** 승인했다. 이 전이를 커밋한 뒤에만 실행을 보낸다. */
    public void beginExecution(Instant now) {
        require(ActionStatus.PENDING);
        this.status = ActionStatus.EXECUTING;
        this.decidedAt = now;
    }


    /** 저장용 본문과 key를 함께 받는다. 평문 봉인은 호출 전에 끝나야 한다. */
    public void succeed(String storedResult, Long keyId, Instant now) {
        require(ActionStatus.EXECUTING);
        this.status = ActionStatus.SUCCEEDED;
        sealResult(storedResult, keyId);
        this.executedAt = now;
    }


    /** 실행이나 사람 기다림을 실패로 끝낸다. {@code storedResult} 는 봉인한 오류 계약이고 없으면 null 이다. */
    public void fail(String errorCode, String storedResult, Long keyId, Instant now) {
        require(status == ActionStatus.WAITING ? ActionStatus.WAITING : ActionStatus.EXECUTING);
        this.status = ActionStatus.FAILED;
        this.errorCode = errorCode;
        sealResult(storedResult, keyId);
        this.executedAt = now;
    }


    /** 실행을 보냈으나 결과를 모른다. 다시 실행하지 않는다. */
    public void unknown(Instant now) {
        require(ActionStatus.EXECUTING);
        this.status = ActionStatus.UNKNOWN;
        this.executedAt = now;
    }


    /** 결과를 모르는 줄에 커넥터가 선언한 코드와 재시도 식별자를 함께 남긴다(ADR-20261013 unknown-retry-key). 글은 봉인한 것이다. */
    public void unknown(String storedResult, Long keyId, Instant now) {
        unknown(now);
        sealResult(storedResult, keyId);
    }


    /** 결과 판정이 사람에게 화면을 넘긴다(ADR-20261113 / purchase-checkout). 열린 넘기기는 그대로 두고 닫힌 것은 바꾼다. 알림은 부르는 쪽이 낸다. */
    public void handOff(ActionHandoff next) {
        if (handoff == null || handoff.need() == null || handoff.closedAt() != null) {
            handoff = next;
            loginSiteDisplay = null;
        }
    }


    /** 사람이 답해 닫은 넘기기에서 로그인 카드 표시도 비운다. */
    public void closeHandoffByReply(Instant now) {
        handoff.closeByReply(now);
        if (handoff.closedAt() != null) {
            loginSiteDisplay = null;
        }
    }


    /** 사람 화면에서 멈췄다. 승인을 끝내지 않고 기다린다. {@code expiresAt} 은 처음 멈춘 때부터 {@code life} 뒤로 표식이 끝나는 시각이다. */
    public void awaitHuman(String step, Duration life, Instant now) {
        require(ActionStatus.EXECUTING);
        this.status = ActionStatus.WAITING;
        this.waiting = ActionWaiting.stopped(waiting, step, now);
        this.expiresAt = waiting.since().plus(life);
        this.executedAt = now;
    }


    /**
     * 다시 누르기가 다시 본인 확인을 요구받았다. 기다림을 이 시각부터 다시 센다. 다시 누르기 결과 처리에서만 쓴다
     * (docs/features/connectors/payment-handoff/design.md 의 「두 번째 인증 넘기기의 수명」).
     */
    public void awaitHumanAgain(Duration life, Instant now) {
        require(ActionStatus.WAITING);
        this.waiting = ActionWaiting.restarted(waiting, now);
        this.expiresAt = now.plus(life);
    }


    /** 같은 승인으로 한 번 더 실행한다. 멈출 때마다 한 번이다(spec REQ9). */
    public void resume(Instant now) {
        require(ActionStatus.WAITING);
        this.status = ActionStatus.EXECUTING;
        this.waiting = waiting.resumed(now);
    }


    public void reject(Instant now) {
        require(ActionStatus.PENDING);
        this.status = ActionStatus.REJECTED;
        this.decidedAt = now;
    }


    /** 시스템이 실행하지 않고 끝냈다. 상태는 거절과 같고 까닭({@link #NOT_EXECUTABLE} 등)을 {@code errorCode} 에 남긴다. */
    public void refuse(String reason, Instant now) {
        reject(now);
        this.errorCode = reason;
    }


    /** 시스템이 실행하지 못하고 닫은 승인 줄인가({@link #UNEXECUTED_CODES}). */
    public static boolean unexecuted(ActionStatus status, String errorCode) {
        return status == ActionStatus.REJECTED && errorCode != null && UNEXECUTED_CODES.contains(errorCode);
    }


    /**
     * 실행 직전의 다시 판정이 막은 까닭을 까닭 코드로 바꾼다. 연결이나 바인딩 미비와 카탈로그를 읽지 못한 일시 장애는 다시 시도로 풀릴 수 있어
     * {@link #NOT_EXECUTABLE}, 그 밖은 지금 정책이 그 도구를 막은 것이라 {@link #POLICY_DENIED} 다(docs/features/agent/work-tree/design.md 의
     * 「까닭 코드 나누기(PR1)」).
     */
    public static String refusalOf(ActionDenyReason reason) {
        return reason == null || reason == ActionDenyReason.NOT_READY || reason == ActionDenyReason.POLICY_UNAVAILABLE
            ? NOT_EXECUTABLE
            : POLICY_DENIED;
    }


    public void expire(Instant now) {
        require(ActionStatus.PENDING);
        this.status = ActionStatus.EXPIRED;
        this.decidedAt = now;
    }


    /** 결과나 거절, 만료를 대화에 전했다. */
    public void markDelivered(Instant now) {
        this.resultDeliveredAt = now;
    }


    /** 이 도구에 상시 허락을 줄 수 있는가. 늘 승인을 받는 도구와 원래 이름을 모르는 호출에는 주지 못한다. */
    public boolean grantAllowed() {
        return bodyErasedAt == null && approvalMode == ToolApproval.REQUIRED && toolName != null;
    }


    /** 본문 접근은 모두 이 두 접근자를 거친다. 암호문은 처음 꺼낼 때만 푼다. */
    public String argsJson() {
        if (bodyErasedAt != null) {
            return BODY_ERASED;
        }
        if (argsKeyId == null) {
            return storedArgsText();
        }
        if (plainArgs == null) {
            String opened = opener == null ? null : opener.open(this, "args_json", argsKeyId, storedArgsText());
            plainArgs = opened == null ? UNREADABLE_ARGS : opened;
        }
        return plainArgs;
    }


    private String storedArgsText() {
        return storedArgsJson == null ? null : storedArgsJson.text();
    }


    /** 풀 수 있고 저장 해시와 일치하는 실행 인자만 준다. 화면은 argsJson을 쓴다. */
    public Optional<String> executableArgs() {
        return executableArgs(Sha256::hex);
    }


    /** 금융 줄처럼 저장 해시를 keyed hash 로 적은 줄은 그 함수로 대조한다. */
    public Optional<String> executableArgs(UnaryOperator<String> hash) {
        if (bodyErasedAt != null) {
            return Optional.empty();
        }
        String plain = argsJson();
        if (plain == null || UNREADABLE_ARGS.equals(plain) || !hash.apply(plain).equals(argsSha256)) {
            return Optional.empty();
        }
        return Optional.of(plain);
    }


    public String resultText() {
        if (bodyErasedAt != null) {
            return BODY_ERASED;
        }
        if (resultKeyId == null) {
            return storedResultText;
        }
        if (plainResult == null) {
            String opened = opener == null ? null : opener.open(this, "result_text", resultKeyId, storedResultText);
            plainResult = opened == null ? UNREADABLE_RESULT : opened;
        }
        return plainResult;
    }


    public void attachOpener(ConnectorActionBodyOpener opener) {
        this.opener = opener;
    }


    /** key가 null이면 암호화를 쓰지 않은 저장이다. 푼 글은 저장할 때마다 버린다. */
    public void sealArgs(String stored, Long keyId) {
        this.storedArgsJson = StoredActionBody.of(stored);
        this.argsKeyId = keyId;
        this.plainArgs = null;
    }


    public void sealResult(String stored, Long keyId) {
        this.storedResultText = stored;
        this.resultKeyId = keyId;
        this.plainResult = null;
    }


    /** 이 대화에서 계속 허용할 수 있는가(ADR-20261012 / conversation-grant). 상시 허락 조건에 대화와 에이전트가 있고 살펴보기 줄이 아니어야 한다. */
    public boolean conversationGrantAllowed() {
        return grantAllowed() && conversationId != null && agentId != null && !checkTree;
    }


    /** 함께 준 대화 허락을 거둔다. 그 실행이 실패했거나 결과를 모를 때 부른다. 상시 허락은 건드리지 않는다. */
    public void revokeConversationGrant(Instant now) {
        ActionGrant.revokeConversation(grant, now);
    }


    /** 함께 준 대화 허락이 {@code now} 에 아직 유효하면 끝나는 시각이고 아니면 null 이다. */
    public Instant activeConversationGrantExpiresAt(Instant now) {
        return ActionGrant.conversationExpiresAt(grant, now);
    }


    /** 결제 묶음에 넣는다. {@code rootId} 가 null 이면 이 줄이 첫 줄이라 자기 번호를 적는다. 이미 다른 묶음에 든 줄은 옮기지 않는다. */
    public void joinPayment(Long rootId) {
        Long target = rootId == null ? Objects.requireNonNull(id) : rootId;
        if (paymentRootId != null && !paymentRootId.equals(target)) {
            throw new IllegalStateException("payment root already set");
        }
        paymentRootId = target;
    }


    /** 결제 묶음 상태를 봉인해 둔다. key 가 null 이면 암호화를 쓰지 않은 저장이다. 기다리는 상태가 아니면 {@code waitSince} 가 null 이다. */
    public void sealPaymentFlow(String stored, Long keyId, Instant waitSince) {
        if (paymentRootId == null || !paymentRootId.equals(id)) {
            throw new IllegalStateException("payment flow belongs to the first row");
        }
        paymentFlow = Objects.requireNonNull(stored);
        paymentFlowKeyId = keyId;
        paymentWaitSince = waitSince;
    }


    /** 결과를 모르는 줄을 주인이 확인한 것으로 둔다. 결제 할 일로 옮긴 인증 승인 줄처럼 카드와 확인할 일 셈에서 뺄 때 쓴다. 이미 적힌 시각은 덮지 않는다. */
    public void acknowledgeUnknown(Instant now) {
        if (acknowledgedAt == null) {
            acknowledgedAt = now;
        }
    }


    /** 다시 알림 시계를 {@code from} 부터 다시 센다. null 이면 시계를 멈춘다. 어느 쪽이든 보낸 다시 알림 수를 0 으로 둔다. */
    public void restartPaymentClock(Instant from) {
        paymentClockFrom = from;
        paymentReminded = 0;
    }


    /** 다시 알림 시계를 멈춘다. 보낸 수는 그대로 둔다. */
    public void stopPaymentClock() {
        paymentClockFrom = null;
    }


    /** 다시 알림 하나를 보냈다고 센다. */
    public void markPaymentReminded(int count) {
        paymentReminded = count;
    }


    private void require(ActionStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("connector action must be " + expected + " but is " + status);
        }
    }
}
