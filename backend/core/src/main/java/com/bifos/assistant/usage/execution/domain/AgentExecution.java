package com.bifos.assistant.usage.execution.domain;

import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.usage.pricing.domain.ExecutionCost;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.usage.execution.domain.type.CostBasis;
import com.bifos.assistant.usage.execution.domain.type.EventObservation;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.domain.type.ReasoningEffortSource;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.ColumnDefault;

/**
 * 사용량과 비용 보고를 위해 남기는 에이전트 turn 하나다.
 *
 * <p>토큰 수는 실행마다 남긴다. 비용은 가격표가 그 모델을 알 때 공개된 API 가격으로 환산해 적고,
 * 모르면 비워 둔다. 구독형 바인딩도 같은 환산값을 받는다. 사용자가 그것을 구독료와 견주기 위해서다.
 * 금액은 데이터베이스에서 반올림이 일어나지 않도록 마이크로 단위 정수로 둔다.
 */
@Entity
@Table(name = "agent_execution")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Accessors(fluent = true)
public class AgentExecution {

    /** 신규 질문과 모델에 보여 주는 도구를 같은 배포에서 전환한다. 이미 받은 질문은 저장한 값을 쓴다. */
    public static final boolean LAST_CHOICE_INTAKE = true;
    /** 하위 작업이 쓰는 브라우저의 일 열쇠 앞머리다. 뒤에 하위 작업 번호가 온다. */
    public static final String SUBTASK_WORK = "subtask:";
    /** 하위 작업이 아닌 실행 트리가 쓰는 브라우저의 일 열쇠 앞머리다. 뒤에 루트 실행 번호가 온다. */
    public static final String TURN_WORK = "turn:";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 이 실행이 속한 대화. 추천 질문을 만드는 실행처럼 대화 없이 돈 실행은 비어 있다. */
    @Column(name = "conversation_id")
    private Long conversationId;

    @Column(name = "agent_id")
    private Long agentId;

    @Column(name = "parent_execution_id")
    private Long parentExecutionId;

    @Column(name = "root_execution_id")
    private Long rootExecutionId;

    /** 막혀서 다음 모델로 넘어갈 때 만든 직전 실행. 같은 turn 의 재시도라 {@code parentExecutionId} 를 쓰지 않고 첫 시도는 비어 있다. */
    @Column(name = "retry_of_execution_id")
    private Long retryOfExecutionId;

    @Column(name = "profile_name", nullable = false, length = 64)
    private String profileName;

    /** 이 실행이 돈 런타임이다. {@code profileName} 은 그 런타임의 격리 단위다. */
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'HERMES'")
    @Column(nullable = false, length = 20, updatable = false)
    private RuntimeKind runtime = RuntimeKind.HERMES;

    @Column(name = "hermes_run_id", length = 128)
    private String hermesRunId;

    /** 제출 전 정한 상관 session 이다. 압축 뒤에도 MCP 가 서명한 루트 session 으로 실행을 찾는다(ADR-031). */
    @Column(name = "hermes_session_id", length = 128)
    private String hermesSessionId;

    /** 맡긴 실행이 끝날 때 반환한 실제 session 이다. 상관 관계를 찾는 session 은 따로 유지한다. */
    @Column(name = "runtime_session_id", length = 128)
    private String runtimeSessionId;

    /** 다른 에이전트에게 맡겨 만든 실행만 채운다. 같은 호출이 다시 와도 실행을 하나만 만든다. */
    @Column(name = "delegation_key", unique = true, length = 64)
    private String delegationKey;

    /** 맡겨 만든 실행이 끝났을 때의 답. {@link #outputKeyId} 가 있으면 암호문이라 읽는 곳은 {@code ExecutionOutputs#open} 을 쓴다. */
    @Column(name = "output_text", columnDefinition = "MEDIUMTEXT")
    private String outputText;

    /** {@code output_text} 를 암호화한 사용자 데이터 key 번호. 비어 있으면 평문이다. */
    @Column(name = "output_key_id")
    private Long outputKeyId;

    @Column(name = "provider", length = 64)
    private String provider;

    @Column(name = "model", length = 128)
    private String model;

    @ColumnDefault("false")
    @Column(name = "model_confirmed", nullable = false)
    private boolean modelConfirmed;

    /** 이 실행에 요청한 reasoning effort. 기본값으로 보냈으면 비어 있다. */
    @Column(name = "reasoning_effort", length = 16)
    private String reasoningEffort;

    @Enumerated(EnumType.STRING)
    @Column(name = "reasoning_effort_source", length = 20)
    private ReasoningEffortSource reasoningEffortSource;

    /** 그때 고른 단계의 이름이다. 지난 단계 이름(FAST 등)도 그대로 남아 있어 enum 으로 읽지 않는다. */
    @Column(name = "model_tier", length = 16)
    private String modelTier;

    @Enumerated(EnumType.STRING)
    @Column(name = "cost_mode", nullable = false, length = 20)
    private CostMode costMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ExecutionStatus status;

    /** 과거 실행은 UNKNOWN 이다. 새 제출은 비수집을 먼저 표시하고 수집 경로가 OBSERVING 으로 바꾼다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "event_observation", nullable = false, length = 20)
    private EventObservation eventObservation = EventObservation.UNKNOWN;
    @Column(name = "error_code", length = 64)
    private String errorCode;

    /** 사람이 없는 실행인가. 저장소 쿼리로만 쓰고 읽어 엔티티 저장이 덮지 않는다(data-schema 의 「agent_execution」). */
    @ColumnDefault("false")
    @Column(name = "unattended", nullable = false, insertable = false, updatable = false)
    private boolean unattended;

    /**
     * 사람이 시작하지 않은 일에서 나온 실행인가. 시작할 때 앞 실행의 값을 물려받아 한 번만 적는다. 이 칸이 생기기 전의 실행은 비어 있어, 읽는 곳은
     * {@link #startedFromUnattendedWork} 를 쓴다.
     */
    @Getter(AccessLevel.NONE)
    @Column(name = "from_unattended_work", updatable = false)
    private Boolean fromUnattendedWork;

    /**
     * 사용자가 없을 때 돌아 바깥 서비스를 보기만 하는 실행인가. 시작할 때 앞 실행의 값을 물려받아 한 번만 적는다. 이 칸이 생기기 전의 실행은 비어 있어, 읽는 곳은
     * {@code UnattendedOrigins.viewOnly} 를 쓴다. 지시문을 고르고, 연결 도구의 쓰기를 막는 데 쓴다.
     */
    @Column(name = "view_only", updatable = false)
    private Boolean viewOnly;

    /** 하루 한도의 어느 쪽에 드는 실행인가. 시작할 때 한 번만 적는다. 이 칸이 생기기 전의 실행은 비어 있고 한도에 세지 않는다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "quota_scope", length = 16, updatable = false)
    private QuotaScope quotaScope;

    /** 앞 일의 브라우저를 이어 쓰는 실행이면 그 일의 열쇠다. 시작할 때 한 번만 적고, 자기 일의 브라우저를 쓰면 비어 있다. 읽는 곳은 {@link #browserWork} 를 쓴다. */
    @Column(name = "browser_work_key", length = 80, updatable = false)
    private String browserWorkKey;

    /** 맡긴 실행의 마지막 중간 안내와 그 key. 암호문일 수 있어 {@code ExecutionProgress} 의 쿼리로만 쓰고 읽는다. */
    @Column(name = "progress_line", length = 1024, insertable = false, updatable = false)
    private String progressLine;
    @Column(name = "progress_key_id", insertable = false, updatable = false)
    private Long progressKeyId;

    /** 맡긴 일 카드의 작업 이름과 그 key. 암호문일 수 있어 {@code ExecutionProgress} 의 쿼리로만 쓰고 읽는다. 테스트 스키마가 엔티티로 만들어져 읽기 전용으로 매핑한다. */
    @Column(name = "task_title", length = 1024, insertable = false, updatable = false)
    private String taskTitle;
    @Column(name = "task_title_key_id", insertable = false, updatable = false)
    private Long taskTitleKeyId;

    /** 속한 하위 작업(multi-task-card 설계). 시작할 때 {@code SubtaskExecutionRepository} 가 적고 엔티티 저장은 덮지 않는다. */
    @Column(name = "subtask_id", insertable = false, updatable = false)
    private Long subtaskId;

    @Embedded
    private ExecutionAsk ask;

    /** 구매 일 판정 JSON 글과 그 일이 끝난 시각. 판정 작업({@code quality.taskoutcome})의 조건부 UPDATE 로만 쓰고 엔티티 저장은 덮지 않는다. */
    @Column(name = "task_outcome", length = 1024, insertable = false, updatable = false)
    private String taskOutcome;
    @Column(name = "task_ended_at", insertable = false, updatable = false)
    private Instant taskEndedAt;

    // 토큰, 금액, 통화, 가격표 버전, 정산 근거는 ExecutionCostSettlement 의 전용 UPDATE 로만 바꾼다. 먼저 읽어 둔 엔티티의 저장이 늦게 온
    // 왕복으로 고친 금액을 옛 값으로 덮지 않게 한다(ADR-20261224 / cost-settlement).
    @Column(name = "input_tokens", updatable = false)
    private Long inputTokens;

    @Column(name = "cached_input_tokens", updatable = false)
    private Long cachedInputTokens;

    @Column(name = "output_tokens", updatable = false)
    private Long outputTokens;

    @Column(name = "total_tokens", updatable = false)
    private Long totalTokens;

    @Column(name = "latency_ms")
    private Long latencyMs;

    @Column(name = "context_chars")
    private Long contextChars;

    /** 자리가 없어 문맥에서 빠진 기억 수다. 문맥을 조립하지 않았거나 옛 실행이면 비어 있다. */
    @Column(name = "context_omitted_items")
    private Integer contextOmittedItems;

    /** 실행 당시 Hermes 의 고정 프롬프트 구성 지문이다. 값을 주는 HTTP 경로가 아직 없어 늘 비어 있고, 값을 얻는 날 칸을 다시 만들지 않으려 미리 둔다. */
    @Column(name = "runtime_fingerprint", length = 64)
    private String runtimeFingerprint;

    /**
     * 이 실행에 넣은 {@code instructions} 의 SHA-256 앞 16바이트를 16진수로 적은 값이다. {@code context_chars} 가 길이를,
     * 이 칸이 내용이 같은지를 말한다. 본문에 개인 Memory 가 있어 본문은 저장하지 않는다. 넣은 문맥이 없으면 비운다.
     */
    @Column(name = "instructions_hash", length = 64)
    private String instructionsHash;

    /** 통화 단위의 100만분의 1로 적은 환산 금액. 가격을 찾지 못했으면 null 이다. */
    @Column(name = "estimated_cost_micros", updatable = false)
    private Long estimatedCostMicros;

    @Column(name = "actual_cost_micros", updatable = false)
    private Long actualCostMicros;

    @Column(name = "cost_currency", length = 3, columnDefinition = "CHAR(3)", updatable = false)
    private String costCurrency;

    /** 계산에 쓴 가격표를 적는다. 나중에 가격이 바뀌어도 지난 기록이 다시 쓰이지 않게 한다. */
    @Column(name = "pricing_version", length = 32, updatable = false)
    private String pricingVersion;

    /** 금액을 무엇으로 셌는지. 도는 중이거나 이 칸이 생기기 전에 끝난 실행은 비어 있다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "cost_basis", length = 20, updatable = false)
    private CostBasis costBasis;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "request_received_at")
    private Instant requestReceivedAt;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "first_delta_at")
    private Instant firstDeltaAt;

    /** profile 기본 모델 설정을 정상으로 읽어 이 실행의 기본 강도를 확인한 시각이다. */
    @Column(name = "reasoning_defaults_checked_at")
    private Instant reasoningDefaultsCheckedAt;

    /** 위임 결과를 전한 첫 시각이다. 엔티티 저장이 전달 표시를 덮지 않게 저장소에서만 갱신한다. */
    @Column(name = "result_delivered_at", updatable = false)
    private Instant resultDeliveredAt;

    /** 이 위임 결과를 도구로 받은 실행 번호다. 저장소의 조건부 update 로만 쓴다. */
    @Column(insertable = false, updatable = false)
    private Long resultReceivedByExecutionId;

    /** 사람이 보낸 turn 의 질문 메시지 번호다. 조건부 UPDATE 로만 채우고 비운다(ADR-20261202 / table-drop-steps). */
    @Column(name = "question_message_id", updatable = false)
    private Long questionMessageId;

    /** 최초 실행만 이 접수 방식을 결정한다. 신규 접수 전환 전에는 이전 방식이다. */
    @Column(name = "last_choice", nullable = false, updatable = false)
    @ColumnDefault("false")
    private boolean lastChoice = LAST_CHOICE_INTAKE;

    @Column(name = "external_read_at", updatable = false)
    private Instant externalReadAt;

    @Column(name = "purchase_registered", nullable = false, updatable = false)
    @ColumnDefault("false")
    private boolean purchaseRegistered;


    private AgentExecution(Builder builder) {
        this.userId = builder.userId;
        this.conversationId = builder.conversationId;
        this.agentId = builder.agentId;
        this.parentExecutionId = builder.parentExecutionId;
        this.rootExecutionId = builder.rootExecutionId;
        this.retryOfExecutionId = builder.retryOfExecutionId;
        this.profileName = builder.profileName;
        this.runtime = builder.runtime == null ? RuntimeKind.HERMES : builder.runtime;
        this.hermesRunId = builder.hermesRunId;
        this.hermesSessionId = builder.hermesSessionId;
        this.delegationKey = builder.delegationKey;
        this.provider = builder.provider;
        this.model = builder.model;
        this.reasoningEffort = builder.reasoningEffort;
        this.reasoningEffortSource = builder.reasoningEffortSource;
        this.modelTier = builder.modelTier;
        this.costMode = builder.costMode;
        this.status = builder.status;
        this.errorCode = builder.errorCode;
        this.inputTokens = builder.inputTokens;
        this.cachedInputTokens = builder.cachedInputTokens;
        this.outputTokens = builder.outputTokens;
        this.totalTokens = builder.totalTokens;
        this.latencyMs = builder.latencyMs;
        this.contextChars = builder.contextChars;
        this.contextOmittedItems = builder.contextOmittedItems;
        this.runtimeFingerprint = builder.runtimeFingerprint;
        this.instructionsHash = builder.instructionsHash;
        this.estimatedCostMicros = builder.estimatedCostMicros;
        this.actualCostMicros = builder.actualCostMicros;
        this.costCurrency = builder.costCurrency;
        this.pricingVersion = builder.pricingVersion;
        this.startedAt = builder.startedAt;
        this.finishedAt = builder.finishedAt;
        this.requestReceivedAt = builder.requestReceivedAt;
        this.submittedAt = builder.submittedAt;
        this.firstDeltaAt = builder.firstDeltaAt;
        this.fromUnattendedWork = builder.fromUnattendedWork;
        this.viewOnly = builder.viewOnly;
        this.quotaScope = builder.quotaScope;
        this.browserWorkKey = builder.browserWorkKey;
    }


    /** 실행 줄에 적힌 토큰이다. */
    public TokenUsage tokens() {
        return new TokenUsage(inputTokens, cachedInputTokens, outputTokens, totalTokens);
    }


    /** 실행 줄에 적힌 금액이다. */
    public ExecutionCost cost() {
        return new ExecutionCost(estimatedCostMicros, actualCostMicros, costCurrency, pricingVersion);
    }


    public static Builder builder() {
        return new Builder();
    }


    /** 실행 트리의 루트 번호다. 루트 자신은 {@code rootExecutionId} 가 비어 자기 번호다. 자식을 열 때와 위임을 물을 때 같은 규칙이다. */
    public Long treeRootId() {
        return rootExecutionId == null ? id : rootExecutionId;
    }


    /**
     * 그 실행이 쓰는 브라우저의 일 열쇠다. 하위 작업 안의 실행은 그 하위 작업, 앞 일을 이어 가는 실행은 앞 일, 그 밖에는 자기 트리다
     * (docs/features/browser/browser-per-subtask/design.md 의 「호출과 소유권」).
     */
    public static String browserWork(AgentExecution execution) {
        if (execution.subtaskId() != null) {
            return SUBTASK_WORK + execution.subtaskId();
        }
        return execution.browserWorkKey() != null ? execution.browserWorkKey() : TURN_WORK + execution.treeRootId();
    }


    /** 사람이 카드를 마친 뒤 앞 답을 이어 가는 루트 실행인가. 그런 실행만 앞 일의 브라우저를 물려받는다. */
    public boolean continuesEarlierTurn() {
        return parentExecutionId == null && browserWorkKey != null;
    }


    /**
     * 사람이 시작하지 않은 일(예약 작업, 먼저 살펴보기, 하루 정리)에서 나온 실행인가. {@link #unattended} 와 달리 질문을 올려 따로 도는 일과 로그인 뒤 이어 가는
     * 답도 안다. 적어 둔 값이 없으면 무인 표시와 트리 루트로 정하고, 루트 줄이 없으면 참이다
     * ({@code docs/features/proactive/next-step-habit/design.md} 의 「사람이 시작한 일인지 판정하기」).
     *
     * <p>습관 문서와 묶음을 다루는 범위, 예약 제안이 세는 부탁, 결과 답에서 묶음 쓰기를 여는 예외, 비서가 적은 예약 지시의 근거, 사용자가 부탁해야 하는 도구를 받고 멈춘 예약 작업을 켜도 되는지에만 쓴다. 결제, 연결 도구, 기억 쓰기 금지는 {@link #unattended} 를 그대로 본다.
     *
     * @param lookup 실행 번호로 실행을 읽는 함수
     */
    public boolean startedFromUnattendedWork(Function<Long, Optional<AgentExecution>> lookup) {
        if (fromUnattendedWork != null) {
            return fromUnattendedWork;
        }
        if (unattended) {
            return true;
        }
        return rootExecutionId != null && !rootExecutionId.equals(id)
            && lookup.apply(rootExecutionId).map(root -> root.fromUnattendedWork == null ? root.unattended : root.fromUnattendedWork).orElse(true);
    }


    private void closeInterruptedObservation() {
        eventObservation = eventObservation.interrupted();
    }


    public void beginEventObservation() {
        eventObservation = EventObservation.OBSERVING;
    }


    /** 실패 표시는 뒤늦은 정상 스트림 종료로 지우지 않는다. */
    public boolean finishEventObservation(boolean complete) {
        EventObservation before = eventObservation;
        eventObservation = before.finished(complete);
        return eventObservation != before;
    }


    /** 실행을 제출한 직후 Hermes 가 준 run 번호를 적는다. */
    public void attachRunId(String hermesRunId) {
        this.hermesRunId = hermesRunId;
        if (hermesRunId != null && eventObservation == EventObservation.UNKNOWN) {
            eventObservation = EventObservation.INCOMPLETE;
        }
    }


    /** Hermes 에 제출하기 직전 시각은 한 번만 적는다. */
    public void markSubmitted(Instant at) {
        if (submittedAt == null) {
            submittedAt = at;
            eventObservation = EventObservation.INCOMPLETE;
        }
    }


    /** 적어 둔 제출 시각을 되돌린다. Hermes 에 보내지 못한 실행이 보낸 것으로 남지 않게 한다. */
    public void undoSubmitted() {
        submittedAt = null;
        eventObservation = EventObservation.UNKNOWN;
    }


    /** 첫 assistant delta를 받은 시각만 보존한다. 본문은 실행 기록에 두지 않는다. */
    public boolean markFirstDelta(Instant at) {
        if (firstDeltaAt == null) {
            firstDeltaAt = at;
            return true;
        }
        return false;
    }


    /** profile 설정에서 읽은 기본값으로 요청 effort의 출처를 보완한다. */
    public void recordProfileReasoningDefault(String effort) {
        if (reasoningEffortSource != ReasoningEffortSource.UNKNOWN || effort == null || effort.isBlank()) {
            return;
        }
        reasoningEffortSource = ReasoningEffortSource.PROFILE_DEFAULT;
        if (reasoningEffort == null) {
            reasoningEffort = effort;
        }
    }


    /** profile 기본 모델 설정의 정상 응답을 확인했음을 적어 빈 effort를 다시 조회하지 않는다. */
    public void markReasoningDefaultsChecked(Instant at) {
        if (reasoningDefaultsCheckedAt == null) {
            reasoningDefaultsCheckedAt = at;
        }
    }


    /** 끝난 답을 적는다. 다른 에이전트에게 맡겨 만든 실행만 쓴다. */
    public void recordOutput(String outputText) {
        this.outputText = outputText;
        this.outputKeyId = null;
    }


    /** 암호화한 답과 그것을 연 데이터 key 의 번호를 함께 적는다. */
    public void recordSealedOutput(String sealed, Long keyId) {
        recordOutput(sealed);
        this.outputKeyId = keyId;
    }


    /** 실행을 끝낼 때 비용 계산용 모델의 출처를 함께 남긴다. ACP 의 실행 설정은 실제 호출 결과가 아니다. */
    public void recordModelConfirmation(boolean confirmed) {
        modelConfirmed = runtime == RuntimeKind.HERMES && confirmed;
    }


    /** 실제로 돈 모델과 끝난 시각을 채우고 SUCCEEDED 로 옮긴다. 토큰과 금액은 {@link #settled} 가 채운다. */
    public void markSucceeded(String provider, String model, Instant finishedAt, String sessionId) {
        if (delegationKey != null && sessionId != null && !sessionId.isBlank() && sessionId.length() <= 128) {
            runtimeSessionId = sessionId;
        }
        recordModel(provider, model);
        finish(finishedAt, ExecutionStatus.SUCCEEDED);
    }


    /** 실패 응답의 모델을 보존하고 FAILED 로 옮긴다. */
    public void markFailed(String provider, String model, String errorCode, Instant finishedAt) {
        recordModel(provider, model);
        markFailed(errorCode, finishedAt);
    }


    /** 끝난 시각과 오류 코드를 채우고 FAILED 로 옮긴다. */
    public void markFailed(String errorCode, Instant finishedAt) {
        this.errorCode = errorCode;
        finish(finishedAt, ExecutionStatus.FAILED);
    }


    /**
     * 취소로 옮기기 전에 사람이 아니라 상한이 멈춘 까닭을 적는다. 사람이 멈췄으면 {@code reason} 은 null 이고 오류 코드가 비어 있다. 상태는 {@code CANCELLED}
     * 로 둔다. 멈춘 뒤에 늦게 온 도구 호출은 그 상태를 보고 거절한다.
     */
    public void stoppedBy(String reason) {
        this.errorCode = reason;
    }


    /** 실제로 돈 모델과 끝난 시각을 채우고 CANCELLED 로 옮긴다. */
    public void markCancelled(String provider, String model, Instant finishedAt) {
        recordModel(provider, model);
        markCancelled(finishedAt);
    }


    /** 이미 토큰을 적은 실행의 상태만 CANCELLED 로 옮긴다. */
    public void markCancelled(Instant finishedAt) {
        // Chief 가 끝난 뒤 자식 단계에서 취소되면 Chief 의 소요 시간과 토큰·비용은 확정됐으므로 상태만 바꾼다.
        if (this.finishedAt == null) {
            this.finishedAt = finishedAt;
            this.latencyMs = finishedAt.toEpochMilli() - startedAt.toEpochMilli();
        }
        closeInterruptedObservation();
        this.status = ExecutionStatus.CANCELLED;
    }


    private void finish(Instant at, ExecutionStatus terminal) {
        this.finishedAt = at;
        this.latencyMs = at.toEpochMilli() - startedAt.toEpochMilli();
        closeInterruptedObservation();
        this.status = terminal;
    }


    private void recordModel(String provider, String model) {
        this.provider = provider;
        this.model = model;
    }


    /**
     * 정산한 토큰과 금액을 메모리의 값에 맞춘다. 저장은 되지 않는다. DB 에는 {@code AgentExecutionRepository.updateSettlement} 가 적는다.
     */
    public void settled(CostBasis basis, TokenUsage usage, ExecutionCost cost) {
        this.costBasis = basis;
        this.inputTokens = usage.inputTokens();
        this.cachedInputTokens = usage.cachedInputTokens();
        this.outputTokens = usage.outputTokens();
        this.totalTokens = usage.totalTokens();
        this.estimatedCostMicros = cost.estimatedMicros();
        this.actualCostMicros = cost.actualMicros();
        this.costCurrency = cost.currency();
        this.pricingVersion = cost.pricingVersion();
    }


    public static final class Builder {
        private Long userId;
        private Long conversationId;
        private Long agentId;
        private Long parentExecutionId;
        private Long rootExecutionId;
        private Long retryOfExecutionId;
        private String profileName;
        private RuntimeKind runtime;
        private String hermesRunId;
        private String hermesSessionId;
        private String delegationKey;
        private String provider;
        private String model;
        private String reasoningEffort;
        private ReasoningEffortSource reasoningEffortSource;
        private String modelTier;
        private CostMode costMode;
        private ExecutionStatus status;
        private String errorCode;
        private Long inputTokens;
        private Long cachedInputTokens;
        private Long outputTokens;
        private Long totalTokens;
        private Long latencyMs;
        private Long contextChars;
        private Integer contextOmittedItems;
        private String runtimeFingerprint;
        private String instructionsHash;
        private Long estimatedCostMicros;
        private Long actualCostMicros;
        private String costCurrency;
        private String pricingVersion;
        private Instant startedAt;
        private Instant finishedAt;
        private Instant requestReceivedAt;
        private Instant submittedAt;
        private Instant firstDeltaAt;
        private Boolean fromUnattendedWork;
        private Boolean viewOnly;
        private QuotaScope quotaScope;
        private String browserWorkKey;


        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }


        public Builder conversationId(Long conversationId) {
            this.conversationId = conversationId;
            return this;
        }


        public Builder agentId(Long agentId) {
            this.agentId = agentId;
            return this;
        }


        public Builder parentExecutionId(Long parentExecutionId) {
            this.parentExecutionId = parentExecutionId;
            return this;
        }


        public Builder rootExecutionId(Long rootExecutionId) {
            this.rootExecutionId = rootExecutionId;
            return this;
        }


        public Builder retryOfExecutionId(Long retryOfExecutionId) {
            this.retryOfExecutionId = retryOfExecutionId;
            return this;
        }


        public Builder runtime(RuntimeKind runtime) {
            this.runtime = runtime;
            return this;
        }


        public Builder profileName(String profileName) {
            this.profileName = profileName;
            return this;
        }


        public Builder hermesRunId(String hermesRunId) {
            this.hermesRunId = hermesRunId;
            return this;
        }


        public Builder hermesSessionId(String hermesSessionId) {
            this.hermesSessionId = hermesSessionId;
            return this;
        }


        public Builder delegationKey(String delegationKey) {
            this.delegationKey = delegationKey;
            return this;
        }


        public Builder provider(String provider) {
            this.provider = provider;
            return this;
        }


        public Builder model(String model) {
            this.model = model;
            return this;
        }


        public Builder reasoningEffort(String reasoningEffort) {
            this.reasoningEffort = reasoningEffort;
            return this;
        }


        public Builder reasoningEffortSource(ReasoningEffortSource reasoningEffortSource) {
            this.reasoningEffortSource = reasoningEffortSource;
            return this;
        }


        public Builder modelTier(String modelTier) {
            this.modelTier = modelTier;
            return this;
        }


        public Builder requestReceivedAt(Instant requestReceivedAt) {
            this.requestReceivedAt = requestReceivedAt;
            return this;
        }


        public Builder costMode(CostMode costMode) {
            this.costMode = costMode;
            return this;
        }


        public Builder status(ExecutionStatus status) {
            this.status = status;
            return this;
        }


        public Builder errorCode(String errorCode) {
            this.errorCode = errorCode;
            return this;
        }


        public Builder tokens(Long input, Long cachedInput, Long output, Long total) {
            this.inputTokens = input;
            this.cachedInputTokens = cachedInput;
            this.outputTokens = output;
            this.totalTokens = total;
            return this;
        }


        /** 환산액과 실제 청구액을 함께 채운다. 구독 경로는 실제 청구액이 null 로 남는다. */
        public Builder cost(ExecutionCost cost) {
            this.estimatedCostMicros = cost.estimatedMicros();
            this.actualCostMicros = cost.actualMicros();
            this.costCurrency = cost.currency();
            this.pricingVersion = cost.pricingVersion();
            return this;
        }


        public Builder timing(Instant startedAt, Instant finishedAt) {
            this.startedAt = startedAt;
            this.finishedAt = finishedAt;
            this.latencyMs = finishedAt.toEpochMilli() - startedAt.toEpochMilli();
            return this;
        }


        public Builder contextChars(Long contextChars) {
            this.contextChars = contextChars;
            return this;
        }


        public Builder contextOmittedItems(Integer contextOmittedItems) {
            this.contextOmittedItems = contextOmittedItems;
            return this;
        }


        public Builder runtimeFingerprint(String runtimeFingerprint) {
            this.runtimeFingerprint = runtimeFingerprint;
            return this;
        }


        public Builder instructionsHash(String instructionsHash) {
            this.instructionsHash = instructionsHash;
            return this;
        }


        public Builder startedAt(Instant startedAt) {
            this.startedAt = startedAt;
            return this;
        }


        /** 사람이 시작하지 않은 일에서 나온 실행인가. 모르면 null 이다. */
        public Builder fromUnattendedWork(Boolean fromUnattendedWork) {
            this.fromUnattendedWork = fromUnattendedWork;
            return this;
        }


        /** 바깥 서비스를 보기만 하는 실행인가. 모르면 null 이다. */
        public Builder viewOnly(Boolean viewOnly) {
            this.viewOnly = viewOnly;
            return this;
        }


        /** 하루 한도의 어느 쪽에 드는 실행인가. 모델을 정하지 못했으면 null 이다. */
        public Builder quotaScope(QuotaScope quotaScope) {
            this.quotaScope = quotaScope;
            return this;
        }


        /** 앞 일의 브라우저를 이어 쓰면 그 일의 열쇠다. 자기 일의 브라우저를 쓰면 null 이다. */
        public Builder browserWorkKey(String browserWorkKey) {
            this.browserWorkKey = browserWorkKey;
            return this;
        }


        public AgentExecution build() {
            return new AgentExecution(this);
        }
    }
}
