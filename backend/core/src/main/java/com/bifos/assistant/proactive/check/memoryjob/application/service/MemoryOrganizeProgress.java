package com.bifos.assistant.proactive.check.memoryjob.application.service;

import com.bifos.assistant.memory.application.MemoryOrganizing;
import com.bifos.assistant.memory.application.dto.OrganizeDocument;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.proactive.check.memoryjob.application.dto.OrganizeRemainder;
import com.bifos.assistant.usage.execution.application.ExecutionMemoryRefs;
import com.bifos.assistant.usage.execution.application.dto.ExecutionMemoryRead;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 끝내지 못한 하루 정리가 어디까지 보았는지 낸다. 규칙은 {@code docs/features/memory/memory-capture-rules/design.md} 의 「끝내지 못한 정리 이어 가기」 가 갖는다.
 *
 * <p>진행을 따로 저장하지 않는다. 마지막으로 성공한 정리 뒤에 상한이나 실패로 끝난 실행들이 {@code memory_read} 로 남긴 읽은 기록이 곧 진행이다. 정리가 성공하면
 * 그 앞의 기록은 보지 않아 다음 정리는 처음부터 본다.
 */
@Component
@RequiredArgsConstructor
public class MemoryOrganizeProgress {

    private static final Set<CheckStatus> UNFINISHED = Set.of(CheckStatus.STOPPED, CheckStatus.FAILED);

    private final ProactiveCheckRepository checks;
    private final ExecutionMemoryRefs memoryRefs;
    private final MemoryOrganizing organizing;


    /** 그 실행이 볼 문서를 앞 실행이 읽었는지로 나눈다. 읽은 뒤에 바뀐 문서는 읽지 않은 문서다. */
    public OrganizeRemainder before(ProactiveCheck check) {
        Map<Long, Instant> readAt = readAtOf(unfinishedBefore(check));
        Map<Boolean, List<OrganizeDocument>> split = organizing.documentsOf(check.userId(), check.organizeCollections()).stream()
            .collect(Collectors.partitioningBy(document -> readsCurrent(readAt.get(document.memoryId()), document)));
        return new OrganizeRemainder(split.get(false), split.get(true));
    }


    /** 끝내지 못한 그 실행이 앞 실행이 읽지 않은 문서를 하나라도 읽었는가. 거짓이면 다시 열어도 같은 자리에서 멈춘다. */
    public boolean advanced(ProactiveCheck check) {
        Map<Long, Instant> readBefore = readAtOf(unfinishedBefore(check));
        Map<Long, OrganizeDocument> documents = organizing.documentsOf(check.userId(), check.organizeCollections()).stream()
            .collect(Collectors.toMap(OrganizeDocument::memoryId, document -> document));
        return readAtOf(List.of(check)).keySet().stream().anyMatch(memoryId -> {
            Instant earlier = readBefore.get(memoryId);
            OrganizeDocument document = documents.get(memoryId);
            return earlier == null || document != null && !readsCurrent(earlier, document);
        });
    }


    private static boolean readsCurrent(Instant readAt, OrganizeDocument document) {
        return readAt != null && readAt.isAfter(document.updatedAt());
    }


    private List<ProactiveCheck> unfinishedBefore(ProactiveCheck check) {
        long lastSucceeded = checks.findFirstByUserIdAndTriggerAndStatusAndSkippedReasonIsNullOrderByIdDesc(
            check.userId(), CheckTrigger.MEMORY_ORGANIZE, CheckStatus.SUCCEEDED).map(ProactiveCheck::id).orElse(0L);
        return checks.findByUserIdAndTriggerAndStatusInAndIdGreaterThanAndIdLessThanOrderByIdAsc(
            check.userId(), CheckTrigger.MEMORY_ORGANIZE, UNFINISHED, lastSucceeded, check.id());
    }


    /** 그 실행들이 문서마다 마지막으로 읽은 시각이다. */
    private Map<Long, Instant> readAtOf(Collection<ProactiveCheck> unfinished) {
        List<Long> roots = unfinished.stream().map(ProactiveCheck::rootExecutionId).filter(Objects::nonNull).toList();
        Map<Long, List<ExecutionMemoryRead>> byExecution = memoryRefs.readsOf(roots).stream()
            .collect(Collectors.groupingBy(ExecutionMemoryRead::executionId, Collectors.toCollection(ArrayList::new)));
        Map<Long, Instant> readAt = new HashMap<>();
        byExecution.values().forEach(reads -> withoutLastCall(reads)
            .forEach(read -> readAt.merge(read.memoryId(), read.readAt(), (left, right) -> left.isAfter(right) ? left : right)));
        return readAt;
    }


    /** 멈추거나 실패한 실행의 마지막 읽기 호출은 그 결과를 모델이 받았는지 알 수 없어 읽은 것으로 세지 않는다. */
    private static List<ExecutionMemoryRead> withoutLastCall(List<ExecutionMemoryRead> reads) {
        ExecutionMemoryRead last = reads.getLast();
        return reads.stream()
            .filter(read -> last.toolCallId() == null ? read != last : !last.toolCallId().equals(read.toolCallId()))
            .toList();
    }
}
