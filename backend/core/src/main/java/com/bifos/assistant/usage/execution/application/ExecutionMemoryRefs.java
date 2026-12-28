package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.usage.execution.application.dto.ExecutionMemoryRead;
import com.bifos.assistant.usage.execution.application.dto.ExecutionMemoryRef;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionContextSource;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionContextSourceRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실행들이 {@code memory_read} 로 본문을 읽은 Memory 항목을 실행 기록에서 모은다.
 *
 * <p>{@code execution_context_source} 가운데 {@code memory_read} 처리가 읽은 뒤에 덧붙인 {@code MEMORY_READ} 줄만 읽는다. 조립이 넣은
 * 줄(항상 층, 요약 구역, 질문과 관련된 기억 구역)은 넣지 않는다. 답마다 같은 기억이 길게 나열되기 때문이다(사용자 결정 2026-11-21).
 *
 * <p>{@code usage} 는 {@code context} 와 {@code memory} 를 쓰지 못하므로 출처 이름은 문자열로 비교한다.
 */
@Component
@RequiredArgsConstructor
public class ExecutionMemoryRefs {

    private static final String MEMORY_REF_PREFIX = "memory:";
    /** 비슷한 주제 막기가 돌려보낸 사용자 프로필 칸의 참조 앞자리다. 뒤에 칸 키가 온다. */
    public static final String PROFILE_FIELD_REF_PREFIX = "profile_field:";
    private static final String INLINE = "INLINE";
    private static final Set<String> READ_SOURCES = Set.of("MEMORY_READ");
    /** 비슷한 주제 막기가 돌려보내며 보인 문서의 줄이다. {@code ContextSource.MEMORY_SIMILAR} 와 같은 이름이다. */
    public static final String SIMILAR_SOURCE = "MEMORY_SIMILAR";

    private final ExecutionContextSourceRepository contextSources;
    private final AgentExecutionRepository executions;
    private final ExecutionEventRepository events;


    /**
     * 실행마다 읽은 순서로 참조를 낸다. 같은 실행이 같은 항목을 여러 번 읽었으면 하나로 합치고 그 호출 id 를 모두 담는다. 실행 번호
     * 오름차순이다.
     * 실행 번호가 비면 아무것도 읽지 않는다. 빈 {@code in} 절은 데이터베이스마다 다르게 동작한다.
     */
    @Transactional(readOnly = true)
    public List<ExecutionMemoryRef> readOf(Collection<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return List.of();
        }
        Map<Long, Map<Long, List<String>>> readByExecution = new LinkedHashMap<>();
        for (ExecutionContextSource source : contextSources.findByIdExecutionIdInAndSourceInAndBodyModeOrderByIdExecutionIdAscIdPositionAsc(
            executionIds, READ_SOURCES, INLINE)) {
            Long memoryId = memoryIdOf(source.sourceRef());
            if (memoryId != null) {
                List<String> calls = readByExecution
                    .computeIfAbsent(source.executionId(), id -> new LinkedHashMap<>())
                    .computeIfAbsent(memoryId, id -> new ArrayList<>());
                if (source.toolCallId() != null) {
                    calls.add(source.toolCallId());
                }
            }
        }
        Map<Long, Long> agentIds = executions.findAllById(readByExecution.keySet()).stream()
            .filter(execution -> execution.agentId() != null)
            .collect(Collectors.toMap(AgentExecution::id, AgentExecution::agentId));
        List<ExecutionMemoryRef> refs = new ArrayList<>();
        readByExecution.forEach((executionId, reads) -> reads.forEach((memoryId, calls) -> refs.add(
            new ExecutionMemoryRef(executionId, agentIds.get(executionId), memoryId, List.copyOf(calls)))));
        return refs;
    }


    /** 실행들이 본문을 읽은 기록을 실행 번호, 읽은 순서대로 낸다. 같은 항목을 여러 번 읽었으면 읽은 만큼 든다. */
    @Transactional(readOnly = true)
    public List<ExecutionMemoryRead> readsOf(Collection<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return List.of();
        }
        List<ExecutionContextSource> rows = new ArrayList<>();
        for (ExecutionContextSource source : contextSources.findByIdExecutionIdInAndSourceInAndBodyModeOrderByIdExecutionIdAscIdPositionAsc(
            executionIds, READ_SOURCES, INLINE)) {
            if (memoryIdOf(source.sourceRef()) != null) {
                rows.add(source);
            }
        }
        List<ExecutionEvent> started = events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(executionIds, ExecutionEventType.TOOL_STARTED);
        List<ExecutionEvent> completed = events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(executionIds, ExecutionEventType.TOOL_COMPLETED);
        return rows.stream()
            .map(row -> new ExecutionMemoryRead(
                row.executionId(), memoryIdOf(row.sourceRef()), row.createdAt(), followed(row, rows, started, completed)))
            .toList();
    }


    /**
     * 그 읽기가 끝난 뒤 같은 실행이 다른 도구를 불렀는가. 모델이 한 번에 여러 도구를 부르면 시작 사건이 모두 먼저 오므로 완료 사건보다 뒤에 시작한 것만 센다. 완료 사건을 받지
     * 못했으면 시각과 뒤의 읽은 기록으로 정한다.
     */
    private static boolean followed(
        ExecutionContextSource read,
        List<ExecutionContextSource> reads,
        List<ExecutionEvent> started,
        List<ExecutionEvent> completed) {
        String call = read.toolCallId();
        OptionalInt ended = completed.stream()
            .filter(event -> event.executionId().equals(read.executionId()) && call != null && call.equals(event.toolCallId()))
            .mapToInt(ExecutionEvent::sequence).max();
        if (ended.isPresent()) {
            return started.stream().anyMatch(event -> event.executionId().equals(read.executionId()) && event.sequence() > ended.getAsInt());
        }
        return started.stream().anyMatch(event -> event.executionId().equals(read.executionId())
            && (call == null || !call.equals(event.toolCallId())) && event.occurredAt().isAfter(read.createdAt()))
            || reads.stream().anyMatch(other -> other.executionId().equals(read.executionId())
                && (call == null || !call.equals(other.toolCallId())) && other.createdAt().isAfter(read.createdAt()));
    }


    /**
     * 그 실행에서 비슷한 주제로 이미 보인 기억의 번호다. 비슷한 주제 막기가 같은 답에서 같은 문서로 다시 돌려보내지 않게 한다
     * (docs/features/memory/memory-capture-rules/design.md 의 「비슷한 주제 막기(PR2)」).
     */
    @Transactional(readOnly = true)
    public Set<Long> similarShown(Long executionId) {
        return contextSources.findByIdExecutionIdOrderByIdPositionAsc(executionId).stream()
            .filter(source -> SIMILAR_SOURCE.equals(source.source()))
            .map(source -> memoryIdOf(source.sourceRef()))
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    }


    /**
     * 그 실행에서 비슷한 사용자 프로필 칸으로 이미 돌려보낸 칸 키다. 같은 답의 두 번째 호출은 모델이 칸이 아니라고 본 것으로 보고 만들게 둔다
     * (docs/features/memory/user-profile/design.md 의 「기억 저장 기준의 변경(PR1)」).
     */
    @Transactional(readOnly = true)
    public Set<String> similarProfileFieldsShown(Long executionId) {
        return contextSources.findByIdExecutionIdOrderByIdPositionAsc(executionId).stream()
            .filter(source -> SIMILAR_SOURCE.equals(source.source()) && source.sourceRef().startsWith(PROFILE_FIELD_REF_PREFIX))
            .map(source -> source.sourceRef().substring(PROFILE_FIELD_REF_PREFIX.length()))
            .collect(Collectors.toSet());
    }


    /** 그때 뒤에 한 번이라도 실리거나 읽힌 기억의 번호다. 제목만 실린 줄도 센다. */
    @Transactional(readOnly = true)
    public Set<Long> loadedSince(Instant since) {
        return contextSources.findMemoryRefsLoadedSince(since).stream()
            .map(ExecutionMemoryRefs::memoryIdOf)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    }


    private static Long memoryIdOf(String sourceRef) {
        if (!sourceRef.startsWith(MEMORY_REF_PREFIX)) {
            return null;
        }
        try {
            return Long.parseLong(sourceRef.substring(MEMORY_REF_PREFIX.length()));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
