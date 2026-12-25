package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryKindsCursor;
import com.bifos.assistant.memory.application.dto.MemoryKindsPage;
import com.bifos.assistant.memory.application.dto.MemoryKindsItem;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.application.dto.MemorySearchItem;
import com.bifos.assistant.memory.application.dto.MemorySearchPage;
import com.bifos.assistant.memory.application.dto.RelevanceCandidate;
import com.bifos.assistant.memory.application.dto.RelevanceResult;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.MemorySearchCandidate;
import com.bifos.assistant.memory.infra.MemorySearchCandidates;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 기억을 제목과 일반 본문의 관련도 순으로 찾는다(ADR-20261015 / memory-hybrid-selection). {@link MemoryService} 의 검색 트랜잭션 안에서 돈다.
 *
 * <p>권한 조건만 건 후보를 모두 읽어 점수를 매기고 커서 위치부터 자른다. 질문 벡터는 부르는 쪽이 이 트랜잭션 밖에서 미리 만든다. 앞에서 {@link MemorySearchCursor#MAX_RANK} 번째까지만 낸다.
 */
@Component
@RequiredArgsConstructor
class MemoryRelevanceSearch {

    private final MemorySearchCandidates candidates;
    private final MemoryRelevance relevance;
    private final MemoryExecutionReads executionReads;


    MemorySearchPage searchFor(
        CurrentUser user, MemoryAccess access, String query, int limit, MemorySearchCursor cursor, Optional<float[]> queryVector) {
        String stripped = query == null ? "" : query.strip();
        if (stripped.isEmpty()
            || stripped.codePointCount(0, stripped.length()) > 200
            || limit < 1
            || limit > 50
            || cursor == null
            || !cursor.matches(stripped)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "invalid memory search arguments");
        }
        if (access.isEmpty()) {
            return new MemorySearchPage(List.of(), null, queryVector.isEmpty() ? MemoryRelevance.SEARCH_KEYWORD : MemoryRelevance.SEARCH_HYBRID);
        }
        List<MemorySearchCandidate> found = candidates.candidatesFor(
            user.id(), access.groupScope(user.groupId()), access.unrestricted() ? null : access.collections(),
            memories -> executionReads.forExecution(memories.stream().filter(access::allows).toList(), access.personalOnly()));
        RelevanceResult result = relevance.score(
            stripped,
            queryVector,
            found.stream()
                .map(each -> new RelevanceCandidate(each.id(), each.title(), each.plainContent(), each.scope(), each.ownerId(), each.held()))
                .toList());
        Map<Long, MemorySearchCandidate> byId = found.stream()
            .collect(Collectors.toMap(MemorySearchCandidate::id, Function.identity()));
        int ranked = Math.min(result.ranked().size(), MemorySearchCursor.MAX_RANK);
        int start = Math.min(cursor.offset(), ranked);
        int end = Math.min(start + limit, ranked);
        List<MemorySearchItem> items = result.ranked().subList(start, end).stream()
            .map(score -> byId.get(score.memoryId()))
            .map(each -> new MemorySearchItem(each.id(), each.title(), each.revision(), each.updatedAt(), each.kinds().keys()))
            .toList();
        boolean hybrid = MemoryRelevance.SEARCH_HYBRID.equals(result.selector());
        if (cursor.offset() > 0 && cursor.hybrid() != hybrid) {
            // 앞 페이지와 다른 규칙으로 매기면 순위가 달라져 항목이 빠지거나 겹친다
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "memory search ranking changed between pages");
        }
        String next = end < ranked ? new MemorySearchCursor(cursor.queryFingerprint(), end, hybrid).encode() : null;
        return new MemorySearchPage(items, next, result.selector());
    }


    /**
     * 관련도와 상관없이 종류로만 고른다({@code docs/features/memory/career-doc-types/design.md} 의 「종류로 찾기」). 늘 넣는 기억도 내고 보관한 것은 뺀다.
     */
    MemoryKindsPage findByKinds(CurrentUser user, MemoryAccess access, MemoryKinds kinds, int limit, MemoryKindsCursor cursor) {
        if (access.isEmpty()) {
            return new MemoryKindsPage(List.of(), null);
        }
        // 종류를 먼저 걸러 상관없는 문서를 풀지 않는다
        List<Memory> matched = candidates.personalNewestFirst(user.id(), access.unrestricted() ? null : access.collections()).stream()
            .filter(memory -> memory.kinds().overlaps(kinds) && (cursor.afterId() == null || memory.id() < cursor.afterId()))
            .filter(memory -> access.allows(memory) && memory.readable())
            .toList();
        List<Memory> visible = executionReads.forExecution(matched, access.personalOnly());
        List<MemoryKindsItem> items = visible.stream().limit(limit)
            .map(memory -> new MemoryKindsItem(memory.id(), memory.title(), memory.kinds().keys(), memory.updatedAt()))
            .toList();
        return new MemoryKindsPage(items, visible.size() > limit ? cursor.after(items.getLast().id()).encode() : null);
    }
}
