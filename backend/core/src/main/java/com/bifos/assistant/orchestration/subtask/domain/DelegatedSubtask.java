package com.bifos.assistant.orchestration.subtask.domain;

import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.domain.CreatedAtEntity;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;
import java.util.UUID;
import java.util.stream.Collectors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import lombok.AccessLevel;
import org.hibernate.annotations.ColumnDefault;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 비서가 일 하나를 나눠 맡긴 하위 작업 한 줄이다(docs/features/agent/multi-task-card/design.md 의 「하위 작업 줄」).
 *
 * <p>일(카드)의 값은 같은 일의 줄마다 적는다. 처음 저장할 때 적는 칸 말고는 엔티티 저장으로 바꾸지 않는다. 상태와 실행 칸, 일의 두 시각은
 * {@code DelegatedSubtaskRepository} 의 조건부 update 로만 바꾼다(rule-68). 그래서 그 칸들은 {@code updatable = false} 다.
 *
 * <p>{@code name_text}, {@code task_text}, {@code work_title_text}, {@code delegation_guidance_text} 는 모델이 쓴 글이라 사용자 데이터 key 로 암호화한다. AAD 에 줄 번호가 들어가
 * 저장한 뒤 {@link #sealTexts} 로 바꾼다. 맡은 에이전트의 보고({@code report_text})는 {@code DelegatedSubtaskRepository} 의 조건부 update 로만
 * 적는다.
 */
@Entity
@Table(name = "delegated_subtask")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Accessors(fluent = true)
public class DelegatedSubtask extends CreatedAtEntity {

    /** 질문을 계기로 올라온 일의 {@code create_key} 앞머리다. 뒤에 질문을 올린 실행의 번호가 온다. */
    private static final String ASK_KEY_PREFIX = "ask:";

    /** 고친 요청의 키를 남기는 수다. 같은 요청이 다시 오는 것은 그 요청 바로 뒤라 이 정도면 충분하다. */
    public static final int EDIT_KEYS_KEPT = 8;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 그 일의 첫 줄 번호다. 첫 줄은 저장한 뒤 같은 트랜잭션에서 {@link #joinWork} 로 적는다. */
    @Column(name = "work_id", nullable = false)
    private Long workId;

    @Column(name = "seq", nullable = false, updatable = false)
    private int seq;

    @Column(name = "create_key", nullable = false, length = 128, updatable = false)
    private String createKey;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "conversation_id", nullable = false, updatable = false)
    private Long conversationId;

    @Column(name = "origin_execution_id", updatable = false)
    private Long originExecutionId;

    @Column(name = "question_message_id", updatable = false)
    private Long questionMessageId;

    @Column(name = "purchase_question_id", updatable = false)
    private Long purchaseQuestionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "purchase_scope", length = 16)
    private PurchaseScope purchaseScope;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private Long agentId;

    @Column(name = "name_text", nullable = false, length = 1024)
    private String nameText;

    @Column(name = "task_text", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String taskText;

    /** 선택 안내는 원래 지시와 분리하고 같은 사용자 key 로 감싼다. 옛 줄에는 null 이다. */
    @Column(name = "delegation_guidance_text", columnDefinition = "TEXT")
    private String delegationGuidanceText;

    @Column(name = "text_key_id")
    private Long textKeyId;

    /** 비서가 붙인 일 이름이다. 같은 일의 줄마다 같은 값이고 이름, 지시와 같은 {@link #textKeyId} 로 감싼다. */
    @Column(name = "work_title_text", length = 1024)
    private String workTitleText;

    /** 맡은 에이전트가 {@code agent_report} 로 남긴 마지막 보고 JSON 이다. 가린 뒤 {@link #reportKeyId} 로 감싼다. */
    @Column(name = "report_text", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String reportText;

    @Column(name = "report_key_id", insertable = false, updatable = false)
    private Long reportKeyId;

    /** 쉼표로 이은 번호를 대괄호로 감싼 JSON 배열이다. {@link #dependsOn()} 이 읽는다. */
    @Column(name = "depends_on", nullable = false, length = 1024)
    private String dependsOnJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16, updatable = false)
    private SubtaskStatus status;

    @Column(name = "queued_at", nullable = false, updatable = false)
    private Instant queuedAt;

    @Column(name = "resumed_at", updatable = false)
    private Instant resumedAt;

    @Column(name = "paused_at", updatable = false)
    private Instant pausedAt;

    /** 카드를 맨 아래로 옮길 기준 시각이다. 실행이 끝나 사람 손을 기다리며 멈춘 마지막 시각이고 지우지 않는다(work-in-view 설계 "인터페이스와 데이터"). */
    @Column(name = "moved_at", updatable = false)
    private Instant movedAt;

    @Column(name = "current_execution_id", updatable = false)
    private Long currentExecutionId;

    @Column(name = "result_execution_id", updatable = false)
    private Long resultExecutionId;

    @Column(name = "runtime_session_id", nullable = false, length = 128, updatable = false)
    private String runtimeSessionId;

    @Column(name = "correlation_session_id", nullable = false, length = 128, updatable = false)
    private String correlationSessionId;

    /** 이 줄을 고쳐 다시 하게 한 요청의 키와 순번이다. 최근 것부터 쉼표로 잇고 {@link #EDIT_KEYS_KEPT} 개까지 둔다. 같은 고침 요청이 다시 오면 알아본다. */
    @Column(name = "edit_keys", length = 1024)
    private String editKeys;

    /**
     * 사람이 시작하지 않은 실행이 열린 일에 이 줄을 더하거나 다시 하게 했거나, 이 줄의 질문에 대신 답했다. {@link #originExecutionId} 는 처음 맡긴 실행만 가리켜 따로 적는다. 한 번 참이면
     * 되돌리지 않는다. {@code DelegatedSubtaskRepository.markUnattendedEdit} 만 바꾼다.
     */
    @ColumnDefault("false")
    @Column(name = "unattended_edit", nullable = false, updatable = false)
    private boolean unattendedEdit;

    /**
     * 바깥 서비스를 보기만 하는 실행이 이 줄을 더하거나 다시 하게 했거나, 이 줄의 질문에 대신 답했다. {@link #unattendedEdit} 는 사용자가 단추로 연 살펴보기에서 이어 간 답도 참이라 나눠
     * 적는다. 한 번 참이면 되돌리지 않는다. {@code DelegatedSubtaskRepository.markViewOnlyEdit} 만 바꾼다.
     */
    @ColumnDefault("false")
    @Column(name = "view_only_edit", nullable = false, updatable = false)
    private boolean viewOnlyEdit;

    /**
     * 이 일을 받을 때 정한 하루 한도 구분이다. 품질 평가에서 나온 일, 사람이 맡긴 스킬, 사람이 시작한 계획만 적고 같은 일의 줄마다 같다. 비서가 답 안에서 맡긴 일과 이 규칙이 생기기 전의 줄은
     * 비어 있다. 계획은 저장한 뒤 시작할 때 {@code DelegatedSubtaskRepository.acceptPlan} 이 한 번 적는다.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "quota_scope", length = 16, updatable = false)
    private QuotaScope quotaScope;

    /** 받을 때 정한 계정이 자기 구독이면 그 범주 id 다. {@link #quotaScope} 와 함께 적는다. */
    @Column(name = "model_category", length = 64, updatable = false)
    private String modelCategory;

    /** 비서가 이 줄을 맡기며 고른 모델 단계다. 다시 시도하거나 이어 갈 때도 이 단계로 돈다. 비어 있으면 부모 실행의 단계를 따른다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "model_tier", length = 16)
    private ModelTier modelTier;

    /** 로그인 넘기기의 「그만할래요」 로 이 줄만 그만뒀다. 참이면 뒤 줄이 이 줄을 끝난 앞 작업으로 보고 시작한다({@link #statusForDependents()}). */
    @ColumnDefault("false")
    @Column(name = "continue_dependents", nullable = false, updatable = false)
    private boolean continueDependents;

    /**
     * 실패하거나 목표를 이루지 못한 시도 뒤에 까닭을 받아 다시 한 횟수다. 조건부 update 가 상한 아래일 때만 올리고, 사람의 고침으로 처음 시작처럼 다시 줄 서면
     * 0 으로 되돌린다(docs/features/agent/multi-task-card/design.md 의 「실패한 하위 작업 다시 하기」).
     */
    @ColumnDefault("0")
    @Column(name = "retry_count", nullable = false, updatable = false)
    private int retryCount;

    /** 실행 기록이 없는 실패는 일의 첫 줄에만 전달 대기 표시를 둔다. */
    @ColumnDefault("false")
    @Column(name = "start_failure_pending", nullable = false, updatable = false)
    private boolean startFailurePending;

    /** 실행 전 실패를 도구로 받은 실행이다. 자동 전달과 기존 일은 비어 있다. */
    @Column(name = "start_failure_receiver_id", updatable = false)
    private Long startFailureReceiverId;

    @Column(name = "work_stopped_at", updatable = false)
    private Instant workStoppedAt;

    @Column(name = "work_finished_at", updatable = false)
    private Instant workFinishedAt;

    /** 로그인 만료로 이 줄이 끝났거나 시작하지 못했을 때 원인이 된 하위 작업 번호다. */
    @Column(name = "login_expired_subtask_id", updatable = false)
    private Long loginExpiredSubtaskId;

    /** 로그인 기다림을 만든 넘기기와 실행이다. 같은 사이트의 새 로그인과 만료 전이가 최신 기다림만 고른다. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "login_wait_handoff_id", updatable = false, columnDefinition = "BINARY(16)")
    private UUID loginWaitHandoffId;

    @Column(name = "login_wait_execution_id", updatable = false)
    private Long loginWaitExecutionId;

    /** 일이 마지막으로 끝난 까닭이다. 로그인 만료는 결과 답을 만들지 않는다. */
    @Column(name = "work_finish_reason", length = 32, updatable = false)
    private String workFinishReason;

    @Column(name = "updated_at", nullable = false, updatable = false)
    private Instant updatedAt;

    @Column(name = "ended_at", updatable = false)
    private Instant endedAt;

    /**
     * 계획 JSON 이다({@link WorkPlan}). 모델이 쓴 글이라 이름, 지시와 같은 {@link #textKeyId} 로 감싼다. 계획을 고치면 엔티티 저장으로 다시 적는다. 계획 없이
     * 만든 일은 null 이다(docs/features/agent/plan-preview/design.md 의 「계획 저장」).
     */
    @Column(name = "work_plan_text", columnDefinition = "TEXT")
    private String workPlanText;

    /** 계획을 마지막으로 만들거나 고친 시각이다. 기한의 기준이고 시작한 뒤에도 남아 계획으로 시작한 일인지 알린다. */
    @Column(name = "planned_at", updatable = false)
    private Instant plannedAt;

    /** 계획을 시작해 대기열에 넣은 시각이다. */
    @Column(name = "start_requested_at", updatable = false)
    private Instant startRequestedAt;


    /**
     * 차례 대기로 새 줄을 만든다. 일 번호는 비어 있으면 저장한 뒤 {@link #joinWork} 로 적는다. 이름과 지시는 평문으로 두고 저장한 뒤
     * {@link #sealTexts} 가 바꾼다.
     *
     * @param sessionId 이 하위 작업이 쓰는 새 Hermes session. 두 session 칸에 같이 적는다
     * @param workTitle 비서가 붙인 일 이름. 없으면 null
     */
    public static DelegatedSubtask waiting(
        Long workId, int seq, String createKey, Long userId, Long conversationId, Long originExecutionId,
        Long questionMessageId, Long agentId, String name, String task, List<Long> dependsOn, String sessionId,
        String workTitle, Instant now) {
        DelegatedSubtask subtask = new DelegatedSubtask();
        subtask.workId = workId == null ? 0L : workId;
        subtask.seq = seq;
        subtask.createKey = createKey;
        subtask.userId = userId;
        subtask.conversationId = conversationId;
        subtask.originExecutionId = originExecutionId;
        subtask.questionMessageId = questionMessageId;
        subtask.agentId = agentId;
        subtask.nameText = name;
        subtask.taskText = task;
        subtask.workTitleText = workTitle == null || workTitle.isBlank() ? null : workTitle;
        subtask.dependsOnJson = dependsOn.stream().map(String::valueOf).collect(Collectors.joining(",", "[", "]"));
        subtask.status = SubtaskStatus.WAITING;
        subtask.queuedAt = now;
        subtask.updatedAt = now;
        subtask.runtimeSessionId = sessionId;
        subtask.correlationSessionId = sessionId;
        return subtask;
    }


    /** 저장하기 전에 그 일을 받을 때 정한 계정을 적는다. */
    public DelegatedSubtask onAccount(QuotaScope scope, String category) {
        if (id != null) {
            throw new IllegalStateException("accepted account is written once");
        }
        quotaScope = scope;
        modelCategory = category;
        return this;
    }


    /**
     * 이번 시도가 사람이 시켰을 때 정한 계정으로 도는가. 고쳐 다시 줄 세운 줄과 나중에 더한 줄은 고친 답이 새로 맡긴 일이라 거짓이다. 계획은 시작한 뒤 줄 선 시각이 바뀌었는지로, 스킬은 고친
     * 적이 없는 첫 줄인지로 안다.
     */
    public boolean runsAsAccepted() {
        if (quotaScope == null || evaluation()) {
            return false;
        }
        return startRequestedAt != null ? queuedAt.equals(startRequestedAt) : seq == 0 && editKeys().isEmpty();
    }


    /** 비서가 고른 모델 단계를 적는다. null 이면 부모 실행을 따른다. */
    public DelegatedSubtask onTier(ModelTier tier) {
        modelTier = tier;
        return this;
    }


    /** 이 줄의 모델 범주를 정하는 실행이다. 맡긴 실행이고, 질문을 계기로 올라온 일이면 질문을 올린 실행이다. 사람이 스킬로 맡긴 일은 null 이고 대화의 범주를 따른다. */
    public Long categoryExecutionId() {
        return originExecutionId != null ? originExecutionId : askedExecutionId();
    }


    /**
     * 그 일의 모델 범주를 정하는 실행이다. 첫 줄의 것을 모든 줄이 따른다. 질문으로 올라온 일에 나중에 더한 줄에는 질문을 올린 실행이 남지 않는다.
     *
     * @param rows 한 일의 줄. 순번 차례
     */
    public static Long categoryExecutionIdOf(List<DelegatedSubtask> rows) {
        return rows.getFirst().categoryExecutionId();
    }


    /** 품질 평가에서 나온 일인가. 이 줄의 실행과 결과 답은 하루 한도에서 빠진다. */
    public boolean evaluation() {
        return quotaScope == QuotaScope.EVALUATION;
    }


    public void registerPurchase(Long questionId, PurchaseScope scope) {
        if (id != null || questionId == null || scope == null) {
            throw new IllegalStateException("invalid purchase registration");
        }
        purchaseQuestionId = questionId;
        purchaseScope = scope;
    }


    public void narrowPurchase(PurchaseScope scope) {
        if (purchaseScope != null) {
            purchaseScope = purchaseScope.narrow(scope);
        }
    }


    /** 그 일의 첫 줄이 저장된 뒤 일 번호를 적는다. 같은 트랜잭션 안에서만 부른다. */
    public void joinWork(Long firstId) {
        this.workId = firstId;
    }


    /** 예약 작업이나 아침 브리핑에서 이미 도는 위임을 질문 카드가 있는 일로 올린다. */
    public static DelegatedSubtask promoted(Long userId, Long conversationId, Long agentId, Long executionId,
        String name, String task, String sessionId, Instant startedAt) {
        DelegatedSubtask subtask = waiting(null, 0, ASK_KEY_PREFIX + executionId, userId, conversationId, null, null, agentId,
            name, task, List.of(), sessionId, null, startedAt);
        subtask.status = SubtaskStatus.RUNNING;
        subtask.currentExecutionId = executionId;
        return subtask;
    }


    /** 사람이 보낸 스킬 메시지나 맡긴 답 없이 질문을 계기로 올라온 일이다. */
    public boolean promoted() {
        return originExecutionId == null && questionMessageId == null;
    }


    /**
     * 이 일이 사람이 시작하지 않은 일에서 나왔는가. 맡긴 실행이 있으면 그 실행의 값이고, 사람이 보낸 스킬 메시지로 맡긴 일은 거짓이다. 질문을 계기로 올라온 일은 처음
     * 맡긴 실행의 값이다. 그 실행은 {@code create_key} 에만 남아 있다. 사람이 시작하지 않은 실행이 이 줄을 더하거나 다시 하게 하거나 질문에 대신 답했으면 처음 맡긴 쪽과 상관없이 참이다.
     *
     * @param byExecution 실행 번호로 그 실행의 값을 내는 함수. 번호를 모르면 null 을 넘기고, 그때는 참을 내야 한다
     */
    public boolean startedFromUnattendedWork(Predicate<Long> byExecution) {
        return unattendedEdit || startedFrom(byExecution);
    }


    /**
     * 이 줄의 실행이 바깥 서비스를 보기만 하는가. 처음 맡긴 실행이나 이 줄을 고친 실행이 보기만 하면 참이다.
     *
     * @param byExecution 실행 번호로 그 실행이 보기만 하는지를 내는 함수. 번호를 모르면 null 을 넘긴다
     */
    public boolean viewOnly(Predicate<Long> byExecution) {
        return viewOnlyEdit || startedFrom(byExecution);
    }


    private boolean startedFrom(Predicate<Long> byExecution) {
        if (originExecutionId != null) {
            return byExecution.test(originExecutionId);
        }
        return questionMessageId == null && byExecution.test(askedExecutionId());
    }


    /** 질문을 올려 이 일이 된 실행의 번호다. {@code create_key} 가 그 모양이 아니면 null 이다. */
    private Long askedExecutionId() {
        if (createKey == null || !createKey.startsWith(ASK_KEY_PREFIX)) {
            return null;
        }
        try {
            return Long.valueOf(createKey.substring(ASK_KEY_PREFIX.length()));
        } catch (NumberFormatException ex) {
            return null;
        }
    }


    /** 새 줄에만 모델의 별도 안내를 넣는다. 다른 일로 고쳐 쓰면 이전 안내를 잇지 않는다. */
    public DelegatedSubtask withGuidance(DelegationGuidance guidance) {
        this.delegationGuidanceText = guidance == null ? null : guidance.text();
        return this;
    }


    /** 저장한 뒤 별도 안내를 같은 key 로 감싼 값으로 바꾼다. */
    public void sealGuidance(String sealedGuidance) {
        this.delegationGuidanceText = sealedGuidance;
    }


    /** 저장한 뒤 이름, 지시, 일 이름을 암호문으로 바꾼다. 같은 트랜잭션 안에서만 부른다. */
    public void sealTexts(String sealedName, String sealedTask, String sealedTitle, Long keyId) {
        this.nameText = sealedName;
        this.taskText = sealedTask;
        this.workTitleText = sealedTitle;
        this.textKeyId = keyId;
    }


    /**
     * 사람의 고침으로 다시 하는 줄의 이름, 지시, 앞 하위 작업을 평문으로 바꾸고 고친 요청의 키를 적는다. 일 이름과 계획 JSON 은 그대로여도 같은 key 로 감싸
     * 있어 평문으로 받아 함께 바꾼다. 감싼 칸을 남긴 채 key 만 비우면 다시 감쌀 때 두 번 암호화되기 때문이다. 같은 트랜잭션에서 {@link #sealTexts} 와
     * {@link #sealPlan} 으로 다시 감싼다.
     */
    public void rewrite(String name, String task, String workTitle, String planJson, List<Long> dependsOn, String editKey) {
        List<String> keys = new ArrayList<>(List.of(editKey));
        editKeys().stream().limit(EDIT_KEYS_KEPT - 1).forEach(keys::add);
        this.editKeys = String.join(",", keys);
        this.nameText = name;
        this.taskText = task;
        this.workTitleText = workTitle;
        this.workPlanText = planJson;
        this.delegationGuidanceText = null;
        this.textKeyId = null;
        this.dependsOnJson = dependsOn.stream().map(String::valueOf).collect(Collectors.joining(",", "[", "]"));
    }


    /**
     * 저장하기 전의 새 줄을 시작하지 않는 계획 줄로 바꾼다. 처음부터 {@code PLANNED} 로 저장해 차례 정하기가 {@code WAITING} 으로 보는 틈이 없다
     * (docs/features/agent/plan-preview/design.md 의 「계획 저장」).
     *
     * @return 이 줄
     */
    public DelegatedSubtask planned(String planJson, Instant now) {
        this.status = SubtaskStatus.PLANNED;
        this.plannedAt = now;
        this.workPlanText = planJson;
        return this;
    }


    /** 감싼 계획 JSON 을 적는다. 같은 트랜잭션 안에서만 부른다. */
    public void sealPlan(String sealedPlan) {
        this.workPlanText = sealedPlan;
    }


    /** 이 줄을 고친 요청의 키와 순번이다. 최근 것이 앞이다. */
    public List<String> editKeys() {
        return editKeys == null || editKeys.isBlank() ? List.of() : List.of(editKeys.split(","));
    }


    /** 뒤에 이어지는 줄이 앞 줄로 보는 이 줄의 상태다. 규칙은 {@link SubtaskStatus#forDependents} 가 갖는다. */
    public SubtaskStatus statusForDependents() {
        return SubtaskStatus.forDependents(status, continueDependents);
    }


    /** 먼저 {@code SUCCEEDED} 가 되어야 하는 같은 일의 하위 작업 번호다. */
    public List<Long> dependsOn() {
        String inner = dependsOnJson.substring(1, dependsOnJson.length() - 1).trim();
        if (inner.isEmpty()) {
            return List.of();
        }
        return Arrays.stream(inner.split(",")).map(String::trim).map(Long::valueOf).toList();
    }
}
