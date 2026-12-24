package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.skill.usage.application.SkillUseRecorder;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import java.time.Clock;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Hermes 사건을 우리 이름으로 옮겨 적는다.
 *
 * <p>Hermes 의 사건 이름을 아는 곳은 여기 하나다. 이름이 바뀌면 이 클래스만 고친다. 근거는 ADR-013 에
 * 있다.
 *
 * <p>여기가 옮겨 적는 것은 {@code tool.} 과 {@code subagent.} 계열 넷뿐이다. 실행의 시작과 끝은
 * {@code ChatService} 가 직접 적는다. 사건 스트림을 읽지 못한 실행에도 그것이 남아야 하고, 양쪽에서 적으면
 * 스트림을 읽은 실행에만 같은 사건이 두 줄 남는다.
 *
 * <p>이 클래스는 저장하지 않고 엔티티를 만들기만 한다. 저장을 부르는 쪽이 하면 저장 실패를 감싸는
 * 자리가 한 곳으로 모인다. 예외가 하나 있다. {@code skill_view} 도구 호출의 시작 사건은 스킬 호출 이력이기도
 * 해서 {@link SkillUseRecorder} 에 넘겨 그 자리에서 적는다. 넘기는 것은 가린 {@code detail} 이 아니라 사건
 * 스트림이 가리기 전 미리보기에서 꺼내 검증한 {@code skillName} 이다. 근거는 ADR-047 에 있다. 그 저장은 스스로
 * 실패를 감싸므로 여기로 던지지 않는다.
 *
 * <p>도구 완료 사건은 plugin 의 도구 기록과 한 줄에 모은다. 만들 때 먼저 온 기록을 채우고, 저장한 쪽이 {@link #saved} 를 불러
 * 그 사이에 온 기록을 옮기게 한다. 옮기는 일은 {@link ToolTraceWriter} 가 하고 실패를 스스로 감싼다(스펙 run-trace REQ2).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ExecutionEventRecorder {

    /** 모델이 스킬을 읽는 Hermes 도구의 이름이다. */
    private static final String SKILL_VIEW_TOOL = "skill_view";

    private final SkillUseRecorder skillUses;
    private final Clock clock;
    /** 도구 기록을 옮기는 곳이다. 사건 모양만 보는 단위 테스트처럼 없으면 옮기지 않는다. */
    private final ToolTraceWriter toolTraces;
    /** 브라우저 도구가 받은 조작 목적을 끝 줄에 적는 곳이다. 사건 모양만 보는 단위 테스트처럼 없으면 적지 않는다. */
    private final ToolPurposes purposes;
    /** 화면 도구를 막은 규칙의 코드를 찾는 곳이다. 사건 모양만 보는 단위 테스트처럼 없으면 적지 않는다. */
    private final BrowserToolSites browserRules;

    /**
     * Hermes 이름에서 우리 이름으로 가는 표다.
     *
     * <p>Hermes v0.21.0 의 API server 가 실제로 보내는 이름이다. 하위 에이전트 사건의 어미가 도구
     * 사건과 다르다. {@code subagent.start} 는 {@code .started} 가 아니고 {@code subagent.complete} 는
     * {@code .completed} 가 아니다.
     *
     * <p>여기 없는 이름은 저장하지 않는다. {@code message.delta} 와 {@code reasoning.available} 과
     * {@code run.completed} 가 그렇다.
     */
    private static final Map<RunEventKind, ExecutionEventType> OUR_NAMES = Map.of(
        RunEventKind.TOOL_STARTED, ExecutionEventType.TOOL_STARTED,
        RunEventKind.TOOL_COMPLETED, ExecutionEventType.TOOL_COMPLETED,
        RunEventKind.SUBAGENT_STARTED, ExecutionEventType.SUBAGENT_STARTED,
        RunEventKind.SUBAGENT_COMPLETED, ExecutionEventType.SUBAGENT_COMPLETED);


    /**
     * Hermes 사건 하나를 우리 사건으로 옮긴다.
     *
     * <p>옮길 수 없는 사건은 저장하지 않고 {@code null} 을 낸다. 버린 이름은 {@code debug} 로 남긴다.
     * 모르는 사건이 자주 오면 로그가 그것으로 차므로 {@code warn} 으로 올리지 않는다.
     */
    public ExecutionEvent record(AgentExecution execution, RunEvent event, int sequence) {
        ExecutionEventType type = OUR_NAMES.get(event.kind());
        if (type == null) {
            log.debug("옮겨 적을 종류가 없어 런타임 사건을 버린다 event={}", event.kind());
            return null;
        }
        if (type == ExecutionEventType.TOOL_STARTED && SKILL_VIEW_TOOL.equals(event.toolName())) {
            skillUses.recordModel(execution.id(), event.skillName());
        }
        ExecutionEvent built = ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(sequence)
            .eventType(type)
            .toolName(type.isTool() ? event.toolName() : null)
            .subagentName(type.isSubagent() ? subagentName(event) : null)
            .hermesSessionId(type.isSubagent() ? event.childSessionId() : null)
            .durationMs(event.durationMs())
            .failed(
                type == ExecutionEventType.TOOL_COMPLETED || type == ExecutionEventType.SUBAGENT_COMPLETED
                    ? event.failed()
                    : null)
            .detail(type.isSubagent() && event.goal() != null ? event.goal() : event.detail())
            .model(type.isSubagent() ? event.model() : null)
            .inputTokens(type == ExecutionEventType.SUBAGENT_COMPLETED ? event.inputTokens() : null)
            .outputTokens(type == ExecutionEventType.SUBAGENT_COMPLETED ? event.outputTokens() : null)
            .occurredAt(clock.instant())
            .toolCallId(type.isTool() ? event.toolCallId() : null)
            .build();
        if (event.blocked() && type == ExecutionEventType.TOOL_COMPLETED) {
            // 막힘 표시와 까닭 요약은 도구 기록 장부를 거치지 않고 사건에서 바로 남긴다. 뒤에 오는 plugin 기록은 이 두 칸을 덮지 않는다.
            built.recordToolTrace(null, ExecutionEvent.BLOCKED_ERROR_TYPE, event.blockNote().isEmpty() ? null : event.blockNote());
        }
        if (browserRules != null && type == ExecutionEventType.TOOL_COMPLETED && Boolean.TRUE.equals(event.failed())) {
            // 거절한 까닭의 코드를 먼저 적는다. 오류 요약은 먼저 적은 값이 남아 뒤에 옮기는 plugin 기록이 덮지 않는다. 성공한 줄에는 적지 않는다(스펙 run-trace REQ2)
            browserRules.rule(execution.id(), event.toolCallId()).ifPresent(rule -> built.recordToolTrace(null, null, rule));
        }
        if (toolTraces != null) {
            toolTraces.fill(built);
        }
        return built;
    }


    /** 사건을 저장한 직후 부른다. 저장 전에 와서 기다리던 도구 기록이 있으면 그 줄에 옮긴다. 실패해도 던지지 않는다. */
    public void saved(ExecutionEvent event) {
        if (toolTraces != null) {
            toolTraces.afterSaved(event);
        }
    }


    /**
     * 실행의 사건을 저장한 직후 부른다. 도구 기록을 옮기고, 그 호출이 받은 조작 목적이 있으면 실행 주인의 key 로 그 줄에 적는다
     * (docs/features/agent/multi-task-card/design.md 의 「작업 과정과 조작 수」). 실패해도 던지지 않는다.
     */
    public void saved(AgentExecution execution, ExecutionEvent event) {
        saved(event);
        if (purposes != null) {
            purposes.afterSaved(execution, event);
        }
    }


    private static String subagentName(RunEvent event) {
        String name = event.toolName();
        if (name == null || name.isBlank()) {
            name = event.subagentId();
        }
        if (name == null || name.isBlank()) {
            name = event.goal();
        }
        if (name == null) {
            return null;
        }
        return name.length() > 128 ? name.substring(0, 128) : name;
    }


    /**
     * Hermes 사건을 기다리지 않고 우리가 직접 적는 사건이다.
     *
     * <p>실행의 시작과 끝은 사건 스트림을 읽지 못한 실행에서도 남아야 한다.
     */
    public ExecutionEvent record(AgentExecution execution, ExecutionEventType type, String detail, int sequence) {
        return ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(sequence)
            .eventType(type)
            .detail(detail)
            .occurredAt(clock.instant())
            .build();
    }
}
