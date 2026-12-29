package com.bifos.assistant.usage.execution.domain;

import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 실행 하나가 도는 동안 일어난 일을 우리 이름으로 옮겨 적은 한 줄이다.
 *
 * <p>Hermes 가 보낸 payload 를 통째로 넣지 않고 필요한 칸만 고른다. 도구가 읽어 온 문서 전체가 사건에
 * 실려 오는 것을 그대로 저장하지 않기 위해서다. 근거는 ADR-013 에 있다.
 *
 * <p>문자열 칸의 길이를 마이그레이션과 글자까지 맞춘다. 테스트는 이 엔티티로 스키마를 만들고 운영은
 * Flyway 가 만든 스키마를 검증하므로, 둘이 어긋나면 테스트는 통과하고 배포에서 기동이 실패한다.
 */
@Entity
@Table(
    name = "execution_event",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_execution_completed_child",
            columnNames = {"execution_id", "completed_child_session_id"}),
        @UniqueConstraint(
            name = "uk_execution_model_trace",
            columnNames = {"execution_id", "hermes_session_id", "model_turn_key", "model_request_key"})
    })
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Accessors(fluent = true)
public class ExecutionEvent {

    /** 화면에 한 줄로 보일 만큼만 담는다. 넘으면 자른다. 값은 {@code hermes} 의 {@code ToolDetailRedactor} 가 갖는다. */
    public static final int DETAIL_LIMIT = ToolDetailRedactor.DETAIL_LIMIT;

    /** 도구 호출 번호 칸의 길이다. 넘는 번호는 적지 않는다. 잘라 적으면 다른 호출과 같아질 수 있다. */
    public static final int TOOL_CALL_ID_LIMIT = 128;

    /** 오류 종류 칸의 길이다. 받은 값을 이 길이로만 자른다(스펙 run-trace DECISION17). */
    public static final int ERROR_TYPE_LIMIT = 64;

    /** 도구 등록 이름 칸의 길이다. 넘는 이름은 적지 않는다. 잘라 적으면 다른 도구로 읽힌다. */
    public static final int TOOL_NAME_LIMIT = 128;

    /** Tool Search 가 실제 도구를 대신 부르는 다리 도구다. 사건에는 이 이름이, plugin 기록에는 실제 이름이 온다. */
    public static final String BRIDGE_TOOL = "tool_call";

    /** Tool Search 가 도구 정의를 읽는 다리 도구다. 사건에는 이 이름만 오고, 설명을 요청한 도구 이름은 plugin 기록에만 온다. */
    public static final String DESCRIBE_TOOL = "tool_describe";

    /** 설명을 요청한 도구 이름으로 적는 수다. Hermes 가 {@code tool_describe} 한 번에 받는 수와 같다. */
    public static final int DESCRIBED_TOOL_NAMES_LIMIT = 10;

    /** 설명을 요청한 도구 이름으로 받는 모양이다. 모델이 넣은 인자라 등록 이름에 쓰이는 글자만 받는다. 길이는 도구 이름 칸과 같다. */
    private static final Pattern DESCRIBED_TOOL_NAME = Pattern.compile("[A-Za-z0-9_.:-]{1," + TOOL_NAME_LIMIT + "}");

    /** 오류 요약 칸의 길이다. 가린 요약은 {@link ToolDetailRedactor#ERROR_LIMIT} 를 넘지 않는다. */
    public static final int ERROR_SUMMARY_LIMIT = 255;

    /**
     * Control Plane 이 막아 실행하지 않은 도구 완료 줄의 오류 종류다. 화면은 이 값으로 실패와 막힘을 나눈다. plugin 의 오류 종류와 겹치지
     * 않는 이름이다.
     */
    public static final String BLOCKED_ERROR_TYPE = "policy_blocked";

    /** 모델 왕복 줄의 턴과 요청 키 칸 길이다. SHA-256 소문자 16진수가 들어간다. */
    public static final int MODEL_KEY_LIMIT = 64;

    /** 로그인 유지 줄의 사이트 모양이다. 등록 도메인만 받는다. */
    private static final Pattern LOGIN_KEPT_SITE = Pattern.compile("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+");

    /** 턴 종료 표식 줄의 요청 키다. SHA-256 16진수와 겹치지 않는다. */
    public static final String MODEL_TURN_END_KEY = "end";

    /** 조작 목적 칸의 길이다. 평문 80자를 4바이트 글자로만 채워도 암호문이 이 안에 든다. */
    public static final int PURPOSE_COLUMN_LIMIT = 512;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Getter
    private Long id;

    @Column(name = "execution_id", nullable = false)
    @Getter
    private Long executionId;

    /** 그 실행 안에서의 순서다. 1부터 센다. */
    @Column(name = "sequence", nullable = false)
    @Getter
    private int sequence;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 40)
    @Getter
    private ExecutionEventType eventType;

    @Column(name = "tool_name", length = 128)
    @Getter
    private String toolName;

    @Column(name = "subagent_name", length = 128)
    @Getter
    private String subagentName;

    /** 하위 에이전트가 따로 session 을 가지면 적는다. 그 경로가 없으면 비운다. */
    @Column(name = "hermes_session_id", length = 128)
    @Getter
    private String hermesSessionId;

    /** 같은 자식 완료가 SSE와 재조회에서 겹쳐도 한 번만 기록하는 자연키다. */
    @Column(name = "completed_child_session_id", length = 128)
    private String completedChildSessionId;

    @Column(name = "duration_ms")
    @Getter
    private Long durationMs;

    @Column(name = "failed")
    @Getter
    private Boolean failed;

    @Column(name = "detail", length = DETAIL_LIMIT)
    @Getter
    private String detail;

    @Column(name = "model", length = 128)
    @Getter
    private String model;

    @Column(name = "input_tokens")
    @Getter
    private Long inputTokens;

    @Column(name = "output_tokens")
    @Getter
    private Long outputTokens;

    @Column(name = "occurred_at", nullable = false)
    @Getter
    private Instant occurredAt;

    /** 도구 사건의 Hermes {@code tool_call_id} 다. plugin 의 도구 기록과 맞춘다. */
    @Column(name = "tool_call_id", length = TOOL_CALL_ID_LIMIT)
    @Getter
    private String toolCallId;

    /**
     * 중계 도구 {@code tool_call} 이 실제로 부른 도구의 등록 이름이다. 사건은 다리 이름만 보내므로 plugin 의 도구 기록이 채운다. 작업 과정
     * 줄이 「찾은 도구」 대신 그 도구의 이름을 보이는 데 쓴다.
     */
    @Column(name = "called_tool_name", length = TOOL_NAME_LIMIT)
    @Getter
    private String calledToolName;

    /**
     * 도구 설명 읽기 {@code tool_describe} 가 설명을 요청한 도구 이름의 JSON 배열 글이다. 사건은 다리 이름만 보내므로 plugin 의 도구 기록이
     * 채우고, 실패한 줄에도 남는다. 설명을 읽고도 그 도구를 부르지 않은 횟수를 세는 데 쓴다. 대화를 지우면 비운다. 실제로 부른 도구가 아니라서 {@link #calledToolName} 에 적지 않는다.
     */
    @Column(name = "described_tool_names", columnDefinition = "TEXT")
    @Getter
    private String describedToolNames;

    /** 실패한 도구의 오류 종류다. plugin 의 {@code post_tool_call} 이 준 값이다. */
    @Column(name = "error_type", length = ERROR_TYPE_LIMIT)
    @Getter
    private String errorType;

    /** 실패한 도구의 오류 글을 가린 요약이다. 대화를 지우면 비운다. */
    @Column(name = "error_summary", length = ERROR_SUMMARY_LIMIT)
    @Getter
    private String errorSummary;

    /**
     * 실패한 도구의 인자를 가린 글이다({@code ToolDetailRedactor.redactFailedArguments}). plugin 의 도구 기록이 실패한 완료 줄에만 채운다. 원인을 실행
     * 기록에서 보려는 운영 조회용이라 응답에 넣지 않는다. 대화를 지우면 비운다.
     */
    @Column(name = "failed_arguments", columnDefinition = "TEXT")
    @Getter
    private String failedArguments;

    /**
     * 브라우저 도구가 받은 조작 목적과 그 key 다. 암호문일 수 있고 사건 줄을 저장한 뒤에야 AAD 의 번호가 생겨 {@code ToolPurposes} 의 쿼리로만 쓰고 읽는다.
     * 테스트 스키마가 엔티티로 만들어져 읽기 전용으로 매핑한다.
     */
    @Column(name = "purpose_text", length = PURPOSE_COLUMN_LIMIT, insertable = false, updatable = false)
    private String purposeText;
    @Column(name = "purpose_key_id", insertable = false, updatable = false)
    private Long purposeKeyId;

    /** 모델 왕복과 턴 종료 표식의 Hermes 턴 키다. 그 밖의 줄은 비어 있다. */
    @Column(name = "model_turn_key", length = MODEL_KEY_LIMIT)
    @Getter
    private String modelTurnKey;

    /** 모델 왕복의 요청 키다. 종료 표식은 {@link #MODEL_TURN_END_KEY} 다. */
    @Column(name = "model_request_key", length = MODEL_KEY_LIMIT)
    @Getter
    private String modelRequestKey;

    /** 턴 안의 왕복 순번이다. 1부터 센다. */
    @Column(name = "model_call_sequence")
    @Getter
    private Integer modelCallSequence;

    /** 종료 표식이 알린 그 턴의 고유 응답 수다. */
    @Column(name = "model_calls_expected")
    @Getter
    private Integer modelCallsExpected;

    /** 왕복의 캐시 읽기 토큰이다. null 은 모름이다. */
    @Column(name = "cache_read_tokens")
    @Getter
    private Long cacheReadTokens;

    /** 등록된 Hermes 하위 에이전트 session 의 줄이면 참, 실행의 루트 session 이면 거짓이다. */
    @Column(name = "model_child_session")
    @Getter
    private Boolean modelChildSession;

    /** Control Plane 이 왕복이나 종료 표식을 받은 시각이다. 묶음 마감과 비교한다. */
    @Column(name = "received_at")
    @Getter
    private Instant receivedAt;


    /**
     * 모델 왕복이나 턴 종료 표식 줄을 만든다. {@code sequence} 는 실시간 사건과 겹치지 않는 음수다.
     *
     * @param trace 서명을 확인한 기록
     * @param childSession 등록된 하위 에이전트 session 인가
     */
    public static ExecutionEvent modelTrace(Long executionId, int sequence, ModelTraceFacts trace, boolean childSession,
        Instant receivedAt) {
        ExecutionEvent event = builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(trace.turnEnd() ? ExecutionEventType.MODEL_TURN_END : ExecutionEventType.MODEL_CALL)
            .hermesSessionId(trace.sessionId())
            .durationMs(trace.durationMs())
            .inputTokens(trace.inputTokens())
            .outputTokens(trace.outputTokens())
            .occurredAt(trace.occurredAt())
            .detail(trace.turnEnd() ? null : trace.extras().json())
            .build();
        event.modelTurnKey = trace.turnKey();
        event.modelRequestKey = trace.turnEnd() ? MODEL_TURN_END_KEY : trace.requestKey();
        event.modelCallSequence = trace.callSequence();
        event.modelCallsExpected = trace.expected();
        event.cacheReadTokens = trace.cacheReadTokens();
        event.modelChildSession = childSession;
        event.receivedAt = receivedAt;
        return event;
    }


    /**
     * 로그인 상태 유지를 켠 사이트 줄을 만든다. {@code sequence} 는 실시간 사건과 겹치지 않는 음수다.
     *
     * @param site 등록 도메인. 소문자, 숫자, 점, 하이픈만 받아 JSON 글에 그대로 넣는다
     * @throws IllegalArgumentException 등록 도메인 모양이 아니면
     */
    public static ExecutionEvent loginKept(Long executionId, int sequence, String site, Instant occurredAt) {
        if (site == null || !LOGIN_KEPT_SITE.matcher(site).matches()) {
            throw new IllegalArgumentException("login kept site is not a registrable domain");
        }
        return builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(ExecutionEventType.LOGIN_KEPT)
            .detail("{\"site\":\"" + site + "\"}")
            .occurredAt(occurredAt)
            .build();
    }


    /** 모델 왕복 줄의 추론, 캐시 쓰기 토큰과 도구 설명 읽기 수다. 다른 종류의 줄은 모두 모름이다. */
    public ModelCallExtras modelCallExtras() {
        return eventType == ExecutionEventType.MODEL_CALL ? ModelCallExtras.parse(detail) : ModelCallExtras.UNKNOWN;
    }


    /**
     * 보낸 지침의 지문과 절별 글자 수를 담은 줄을 만든다. {@code sequence} 는 실시간 사건과 겹치지 않는 음수다.
     *
     * @param detail 지침 본문이 없는 JSON 글. {@link #DETAIL_LIMIT} 안이어야 한다
     * @throws IllegalArgumentException 길이를 넘으면. 잘린 JSON 은 읽지 못한다
     */
    public static ExecutionEvent instructionsSent(Long executionId, int sequence, String detail, Instant occurredAt) {
        if (detail.length() > DETAIL_LIMIT) {
            throw new IllegalArgumentException("sent instructions detail is too long");
        }
        return builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(ExecutionEventType.INSTRUCTIONS_SENT)
            .detail(detail)
            .occurredAt(occurredAt)
            .build();
    }


    /** 앞 실행을 이어 연 실행의 줄을 만든다. {@code sequence} 는 실시간 사건과 겹치지 않는 음수다. */
    public static ExecutionEvent continuedFrom(Long executionId, int sequence, Long originExecutionId, Instant occurredAt) {
        return builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(ExecutionEventType.CONTINUED_FROM)
            .detail(originExecutionId.toString())
            .occurredAt(occurredAt)
            .build();
    }


    /** 앞 turn 에서 넘어와 이 실행을 함께 연 말풍선의 줄을 만든다. {@code sequence} 는 실시간 사건과 겹치지 않는 음수다. */
    public static ExecutionEvent carriedMessage(Long executionId, int sequence, Long messageId, Instant occurredAt) {
        return builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(ExecutionEventType.CARRIED_MESSAGE)
            .detail(messageId.toString())
            .occurredAt(occurredAt)
            .build();
    }


    /** 연결 준비를 기다리던 일을 안내받은 실행의 줄을 만든다. {@code sequence} 는 실시간 사건과 겹치지 않는 음수다. */
    public static ExecutionEvent waitingTold(Long executionId, int sequence, Instant occurredAt) {
        return builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(ExecutionEventType.WAITING_TOLD)
            .occurredAt(occurredAt)
            .build();
    }


    /** 답은 두고 맡긴 일 하나만 그만둔 말풍선 하나의 줄을 만든다. {@code sequence} 는 실시간 사건과 겹치지 않는 음수다. */
    public static ExecutionEvent workStopped(Long executionId, int sequence, Long messageId, Instant occurredAt) {
        return builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(ExecutionEventType.WORK_STOPPED)
            .detail(messageId.toString())
            .occurredAt(occurredAt)
            .build();
    }


    /** 카드에서 그만둔 일의 마무리 답을 쓰는 실행의 줄을 만든다. {@code sequence} 는 실시간 사건과 겹치지 않는 음수다. */
    public static ExecutionEvent stoppedFrom(Long executionId, int sequence, Long originExecutionId, Instant occurredAt) {
        return builder()
            .executionId(executionId)
            .sequence(sequence)
            .eventType(ExecutionEventType.STOPPED_FROM)
            .detail(originExecutionId.toString())
            .occurredAt(occurredAt)
            .build();
    }


    private ExecutionEvent(Builder builder) {
        this.executionId = builder.executionId;
        this.sequence = builder.sequence;
        this.eventType = builder.eventType;
        this.toolName = builder.toolName;
        this.subagentName = builder.subagentName;
        this.hermesSessionId = builder.hermesSessionId;
        this.completedChildSessionId = builder.eventType == ExecutionEventType.SUBAGENT_COMPLETED ? builder.hermesSessionId : null;
        this.durationMs = builder.durationMs;
        this.failed = builder.failed;
        this.detail = builder.detail;
        this.model = builder.model;
        this.inputTokens = builder.inputTokens;
        this.outputTokens = builder.outputTokens;
        this.occurredAt = builder.occurredAt;
        this.toolCallId = builder.toolCallId;
    }


    /**
     * plugin 의 도구 기록을 이 완료 줄에 옮긴다.
     *
     * <p>걸린 시간은 사건 시각으로 계산한 값이 없을 때만 채운다(스펙 run-trace DECISION5). 오류 칸은 값이 있을 때만 바꾼다. 오류 요약은
     * 비었을 때만 채워, 서버가 먼저 적은 거절한 까닭의 코드를 plugin 기록이 덮지 않게 한다.
     */
    public void recordToolTrace(Long traceDurationMs, String traceErrorType, String traceErrorSummary) {
        if (durationMs == null && traceDurationMs != null && traceDurationMs >= 0) {
            durationMs = traceDurationMs;
        }
        if (BLOCKED_ERROR_TYPE.equals(errorType)) {
            // Control Plane 이 막은 줄이다. 막은 뒤 plugin 이 보내는 기록(blocked)이 막힘 표시와 까닭 요약을 덮지 않게 한다.
            return;
        }
        if (traceErrorType != null) {
            errorType = traceErrorType.length() <= ERROR_TYPE_LIMIT ? traceErrorType : traceErrorType.substring(0, ERROR_TYPE_LIMIT);
        }
        if (errorSummary == null && traceErrorSummary != null) {
            errorSummary = traceErrorSummary.length() <= ERROR_SUMMARY_LIMIT
                ? traceErrorSummary
                : traceErrorSummary.substring(0, ERROR_SUMMARY_LIMIT);
        }
    }


    /** plugin 기록의 가린 인자를 실패한 완료 줄에 적는다. 성공한 줄과 Control Plane 이 막은 줄, 빈 값은 적지 않는다. */
    public void recordFailedArguments(String redactedArguments) {
        if (redactedArguments == null
            || eventType != ExecutionEventType.TOOL_COMPLETED
            || !Boolean.TRUE.equals(failed)
            || BLOCKED_ERROR_TYPE.equals(errorType)) {
            return;
        }
        failedArguments = redactedArguments.length() <= ToolDetailRedactor.FAILED_ARGUMENTS_LIMIT
            ? redactedArguments
            : redactedArguments.substring(0, ToolDetailRedactor.FAILED_ARGUMENTS_LIMIT);
    }


    /** Control Plane 이 막아 실행하지 않은 도구의 완료 줄인가. */
    public boolean blockedTool() {
        return eventType == ExecutionEventType.TOOL_COMPLETED && BLOCKED_ERROR_TYPE.equals(errorType);
    }


    /** 다리 도구 줄이면 plugin 기록이 본 실제 도구 이름을 적는다. 다른 줄에는 적지 않는다. */
    public void recordCalledTool(String traceToolName) {
        String called = calledToolNameOf(traceToolName);
        if (BRIDGE_TOOL.equals(toolName) && called != null) {
            calledToolName = called;
        }
    }


    /** plugin 기록의 도구 이름 가운데 칸에 적을 것이다. 다리 이름 자체와 칸 길이를 넘는 이름은 null 이다. */
    public static String calledToolNameOf(String traceToolName) {
        return traceToolName == null
            || traceToolName.isBlank()
            || BRIDGE_TOOL.equals(traceToolName)
            || traceToolName.length() > TOOL_NAME_LIMIT
                ? null
                : traceToolName;
    }


    /** 도구 설명 읽기 줄이면 plugin 기록이 본, 설명을 요청한 도구 이름을 적는다. 다른 줄과 이름 목록이 오지 않은 기록에는 적지 않는다. */
    public void recordDescribedTools(List<String> traceNames) {
        String described = describedToolNamesOf(traceNames);
        if (DESCRIBE_TOOL.equals(toolName) && described != null) {
            describedToolNames = described;
        }
    }


    /**
     * plugin 기록의 설명을 요청한 도구 이름 가운데 칸에 적을 JSON 배열 글이다. 목록이 없으면 null 이다.
     *
     * <p>도구 이름 모양이 아닌 글은 버리고 겹친 이름은 한 번만 두며 앞에서부터 {@link #DESCRIBED_TOOL_NAMES_LIMIT} 개까지 둔다. 남은 이름은 따옴표와
     * 역슬래시가 없는 글자뿐이라 그대로 따옴표로 감싼다.
     */
    public static String describedToolNamesOf(List<String> traceNames) {
        if (traceNames == null) {
            return null;
        }
        return traceNames.stream()
            .filter(name -> name != null && DESCRIBED_TOOL_NAME.matcher(name).matches())
            .distinct()
            .limit(DESCRIBED_TOOL_NAMES_LIMIT)
            .map(name -> "\"" + name + "\"")
            .collect(Collectors.joining(",", "[", "]"));
    }


    public static Builder builder() {
        return new Builder();
    }


    public static final class Builder {
        private Long executionId;
        private int sequence;
        private ExecutionEventType eventType;
        private String toolName;
        private String subagentName;
        private String hermesSessionId;
        private Long durationMs;
        private Boolean failed;
        private String detail;
        private String model;
        private Long inputTokens;
        private Long outputTokens;
        private Instant occurredAt;
        private String toolCallId;


        public Builder executionId(Long executionId) {
            this.executionId = executionId;
            return this;
        }


        public Builder sequence(int sequence) {
            this.sequence = sequence;
            return this;
        }


        public Builder eventType(ExecutionEventType eventType) {
            this.eventType = eventType;
            return this;
        }


        public Builder toolName(String toolName) {
            this.toolName = toolName;
            return this;
        }


        public Builder subagentName(String subagentName) {
            this.subagentName = subagentName;
            return this;
        }


        public Builder hermesSessionId(String hermesSessionId) {
            this.hermesSessionId = hermesSessionId;
            return this;
        }


        public Builder durationMs(Long durationMs) {
            this.durationMs = durationMs;
            return this;
        }


        public Builder failed(Boolean failed) {
            this.failed = failed;
            return this;
        }


        /** 길이가 넘으면 자른다. 잘랐다는 표시는 남기지 않는다. */
        public Builder detail(String detail) {
            this.detail = detail == null || detail.length() <= DETAIL_LIMIT ? detail : detail.substring(0, DETAIL_LIMIT);
            return this;
        }


        public Builder model(String model) {
            this.model = model;
            return this;
        }


        public Builder inputTokens(Long inputTokens) {
            this.inputTokens = inputTokens;
            return this;
        }


        public Builder outputTokens(Long outputTokens) {
            this.outputTokens = outputTokens;
            return this;
        }


        public Builder occurredAt(Instant occurredAt) {
            this.occurredAt = occurredAt;
            return this;
        }


        /** 칸 길이를 넘는 번호는 적지 않는다. */
        public Builder toolCallId(String toolCallId) {
            this.toolCallId = toolCallId == null || toolCallId.isBlank() || toolCallId.length() > TOOL_CALL_ID_LIMIT
                ? null
                : toolCallId;
            return this;
        }


        public ExecutionEvent build() {
            return new ExecutionEvent(this);
        }
    }
}
