package com.bifos.assistant.proactive.check.domain;

import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 먼저 살펴보기 한 번이다(ADR-080). 시작할 때 만들고 끝날 때 갱신한다.
 *
 * <p>실행별 토큰과 금액은 {@code agent_execution} 이 갖는다. 살펴보기 한 번의 비용은 {@code rootExecutionId} 로 그 트리의 실행 줄을 합쳐 얻는다.
 *
 * <p>도구 호출 수와 위임 수는 실행 중에 이 엔티티에서 세지 않는다. 스트림 스레드와 작업 스레드가 같은 엔티티를 고치지 않게, 실행 중의 셈은
 * 부르는 쪽이 들고 끝날 때 넘긴다.
 */
@Entity
@Table(name = "proactive_check")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Accessors(fluent = true)
public class ProactiveCheck {

    /** 시간 상한으로 멈췄을 때 {@code errorCode} 와 실행 줄의 오류 코드다. */
    public static final String TIME_LIMIT = "CHECK_TIME_LIMIT";

    /** 도구 호출 상한으로 멈췄을 때 {@code errorCode} 와 실행 줄의 오류 코드다. */
    public static final String TOOL_LIMIT = "CHECK_TOOL_LIMIT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 살펴보기를 연 사용자. 점검 대화의 주인이다. */
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "agent_id", nullable = false)
    private Long agentId;

    /** 결과가 남는 점검 대화. */
    @Column(name = "conversation_id", nullable = false)
    private Long conversationId;

    /** 살펴보기 turn 의 실행 줄. 실행 줄을 만들기 전에 실패하면 비어 있다. 살펴보기 트리를 가리는 기준이라 실행 줄 하나가 두 살펴보기에 속하지 않게 유일하다. */
    @Column(name = "root_execution_id", unique = true)
    private Long rootExecutionId;

    /** 이 살펴보기를 보낸 점검 대화의 루트 session. session 을 바꿀지 셀 때 쓴다. */
    @Column(name = "hermes_root_session_id", length = 128)
    private String hermesRootSessionId;

    /** {@code trigger} 는 MySQL 의 예약어라 칸 이름을 {@code trigger_type} 으로 둔다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, updatable = false, length = 16)
    private CheckTrigger trigger;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private CheckStatus status;

    /** {@code SUCCEEDED} 일 때만 채운다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", length = 16)
    private CheckOutcome outcome;

    /** 결과 블록을 읽지 못한 까닭. {@code outcome} 이 {@code INVALID_RESULT} 일 때만 채운다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "invalid_reason", length = 32)
    private CheckInvalidReason invalidReason;

    /** {@code FAILED} 와 {@code STOPPED} 의 까닭. 사용자가 멈추면 비어 있다. */
    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "tool_calls", nullable = false)
    private int toolCalls;

    @Column(name = "delegations", nullable = false)
    private int delegations;

    /**
     * 시작할 때 시작 종류로 정한 쓰기 허용 값이다. 사건 감지와 처음 채우기만 거짓이다. 한 살펴보기 안에서 경계가 바뀌지 않도록 줄에 적어 둔다.
     */
    @Column(name = "writes_allowed", nullable = false, updatable = false)
    private boolean writesAllowed;

    /** 브리핑이 시작될 때 고른 전문 에이전트다. 이전 브리핑과 다른 계기는 null 이다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "delegate_agent_ids", columnDefinition = "JSON", updatable = false)
    private List<Long> delegateAgentIds;

    /**
     * Control Plane 이 검사해 다시 쓴 다섯 칸 보고다. 사용자 데이터 key 로 봉인한 글이고 KEK 가 없는 설치는 평문이다. 엔티티 저장이 덮거나 대화 삭제가 지운 보고를 되살리지 않게
     * 읽기만 하고, 쓰기와 읽기, 지우기는 {@code CheckReports} 가 맡는다(rule-68).
     */
    @Column(name = "report_json", columnDefinition = "MEDIUMTEXT", insertable = false, updatable = false)
    private String reportText;

    /** {@link #reportText} 를 봉인한 데이터 key 번호다. 평문이면 비어 있다. */
    @Column(name = "report_key_id", insertable = false, updatable = false)
    private Long reportKeyId;

    /**
     * 아침 브리핑이 짚은 멈춘 일이다. 지켜보기(계기 {@code WATCH})의 줄에서는 그 결과를 이어서 하기로 시작한 기록 한 항목이다. 엔티티 저장이 덮지 않게 읽기만 하고
     * 저장소의 전용 갱신으로 적는다.
     */
    @Convert(converter = ResumeItemsJsonConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "resume_items", columnDefinition = "JSON", insertable = false, updatable = false)
    private ResumeItems resumeItems;

    /** 모델을 부르지 않고 끝난 까닭이다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "skipped_reason", length = 32)
    private CheckSkippedReason skippedReason;

    /** 하루 정리 실행을 열 때 정한 그 실행의 collection 집합이다. 연 뒤 바꾸지 않는다. 다른 계기는 null 이다(ADR-20261214 / memory-organize-all-areas). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "target_collections", columnDefinition = "JSON")
    private List<String> targetCollections;

    /**
     * 비서 제안 실행(계기 {@code TASK_SUGGEST})이 받은 카드 목록이거나 지켜보기(계기 {@code WATCH})가 확인한 결과다. 다른 계기는 null 이다. 사용자 데이터 key 로 봉인한 글이고 KEK 가 없는 설치는 평문이다. 엔티티 저장이 덮지 않게 읽기만 하고 저장소의
     * 전용 조건부 갱신으로 한 번 적는다(rule-68, docs/features/agent/task-catalog/design.md 의 「제안 결과 받기(PR3)」).
     */
    @Column(name = "result_text", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String resultText;

    /** {@link #resultText} 를 봉인한 데이터 key 번호다. 평문이면 비어 있다. */
    @Column(name = "result_key_id", insertable = false, updatable = false)
    private Long resultKeyId;

    /** 사용자가 보고 카드를 연 시각이다. */
    @Column(name = "report_opened_at")
    private Instant reportOpenedAt;

    /** 매일 깨우기나 사건 감지가 결과를 알리기로 한 시각이다. 하루에 알린 횟수를 이 칸으로 센다. 엔티티 저장이 덮지 않게 읽기만 하고 저장소의 전용 갱신으로 적는다(rule-68). */
    @Column(name = "announced_at", insertable = false, updatable = false)
    private Instant announcedAt;

    /** 알리지 않고 아침 브리핑에 넘기려고 남겨 둔 결과인가. 브리핑이 받으면 거짓으로 되돌린다. 넣을 때는 거짓이고 저장소의 전용 갱신으로만 바꾼다(rule-68). */
    @Column(name = "held_for_briefing", nullable = false, updatable = false)
    private boolean heldForBriefing;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;


    private ProactiveCheck(
        Long userId, Long agentId, Long conversationId, CheckTrigger trigger, boolean writesAllowed, Instant now) {
        this.userId = userId;
        this.agentId = agentId;
        this.conversationId = conversationId;
        this.trigger = trigger;
        this.writesAllowed = writesAllowed;
        this.status = CheckStatus.RUNNING;
        this.startedAt = now;
    }


    /**
     * 서비스 데이터를 바로 바꾸는 Control Plane 도구(예약 작업, 할 일 끝내기)를 받는가. 쓰기를 허용한 살펴보기만 받는다. 아침 브리핑은 쓰기를
     * 제안으로만 남기므로 받지 않는다(spec open-agent-tools REQ11).
     */
    public boolean directWritesAllowed() {
        return writesAllowed && trigger != CheckTrigger.BRIEFING;
    }


    /**
     * 하루 정리 실행인가. 하루 정리와 그 하위 실행은 바깥 서비스를 읽기만 한다. 플러그인 쓰기, 로그인 부탁, 예약 작업 바꾸기처럼 쓰기로 이어지는 길을 막는 곳이
     * 모두 이 판정을 쓴다({@code docs/features/proactive/linked-change/design.md} 의 「하루 정리의 플러그인 쓰기」).
     */
    public boolean organizesMemory() {
        return trigger == CheckTrigger.MEMORY_ORGANIZE;
    }


    /** 하루 정리 실행의 collection 집합을 적는다. 줄을 저장한 같은 트랜잭션에서 한 번 부르고 그 뒤에는 바꾸지 않는다. */
    public void recordTargetCollections(Collection<String> collections) {
        targetCollections = collections.stream().distinct().sorted().toList();
    }


    /**
     * 하루 정리 실행이 읽고 쓰는 collection 집합이다. 하루 정리인지는 계기로 정한다. 적힌 집합이 없으면 빈 집합이라 그 실행의 기억 쓰기는 모두 거절된다. 하루 정리가 아니면 null 이다.
     */
    public Set<String> organizeCollections() {
        if (!organizesMemory()) {
            return null;
        }
        return targetCollections == null ? Set.of() : Set.copyOf(targetCollections);
    }


    /** 시작할 때 고른 맡길 곳이다. 아침 브리핑과 비서 제안이 적는다. */
    public void recordBriefingDelegates(List<Long> agentIds) {
        delegateAgentIds = List.copyOf(agentIds);
    }


    /** @param writesAllowed 시작 종류로 정한 쓰기 허용 값 */
    public static ProactiveCheck started(
        Long userId, Long agentId, Long conversationId, CheckTrigger trigger, boolean writesAllowed, Instant now) {
        return new ProactiveCheck(userId, agentId, conversationId, trigger, writesAllowed, now);
    }


    /** 살펴보기 turn 의 실행 줄과 그 turn 을 보낸 루트 session 을 적는다. */
    public void attachRoot(Long rootExecutionId, String hermesRootSessionId) {
        this.rootExecutionId = rootExecutionId;
        this.hermesRootSessionId = hermesRootSessionId;
    }


    /** 보고를 남겼는가. 봉인을 풀지 않고 본다. */
    public boolean hasReport() {
        return reportText != null;
    }


    /** 결과 블록을 읽었다. 남길 보고는 {@code CheckReports} 가 따로 적는다. */
    public void succeed(CheckOutcome outcome, int toolCalls, int delegations, Instant now) {
        this.status = CheckStatus.SUCCEEDED;
        this.outcome = outcome;
        finish(null, toolCalls, delegations, now);
    }


    /** turn 은 끝났지만 결과 블록을 읽지 못했다. 읽지 못한 까닭을 함께 적는다. */
    public void succeedInvalid(CheckInvalidReason invalidReason, int toolCalls, int delegations, Instant now) {
        this.status = CheckStatus.SUCCEEDED;
        this.outcome = CheckOutcome.INVALID_RESULT;
        this.invalidReason = invalidReason;
        finish(null, toolCalls, delegations, now);
    }


    /** 예약 실행이 모델을 부르지 않고 끝난 기록이다. */
    public void skip(CheckSkippedReason reason, Instant now) {
        this.status = CheckStatus.SUCCEEDED;
        this.skippedReason = reason;
        finish(null, 0, 0, now);
    }


    /** 보고를 처음 연 시각만 남긴다. */
    public void openReport(Instant now) {
        if (reportOpenedAt == null) {
            reportOpenedAt = now;
        }
    }


    /** 시간이나 도구 호출 상한으로 멈췄는가. */
    public boolean stoppedByLimit() {
        return TIME_LIMIT.equals(errorCode) || TOOL_LIMIT.equals(errorCode);
    }


    /** 상한에 닿았거나 사용자가 멈췄다. 사용자가 멈추면 {@code errorCode} 는 null 이다. */
    public void stop(String errorCode, int toolCalls, int delegations, Instant now) {
        this.status = CheckStatus.STOPPED;
        finish(errorCode, toolCalls, delegations, now);
    }


    public void fail(String errorCode, int toolCalls, int delegations, Instant now) {
        this.status = CheckStatus.FAILED;
        finish(errorCode, toolCalls, delegations, now);
    }


    private void finish(String errorCode, int toolCalls, int delegations, Instant now) {
        this.errorCode = errorCode;
        this.toolCalls = toolCalls;
        this.delegations = delegations;
        this.finishedAt = now;
    }

}
