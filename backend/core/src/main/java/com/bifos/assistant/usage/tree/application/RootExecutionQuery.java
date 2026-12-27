package com.bifos.assistant.usage.tree.application;

import com.bifos.assistant.usage.execution.application.port.ConversationPublicIds;
import com.bifos.assistant.usage.tree.application.dto.ExecutionCursor;
import com.bifos.assistant.usage.tree.application.dto.FailedRoot;
import com.bifos.assistant.usage.tree.application.dto.RecentFailures;
import com.bifos.assistant.usage.tree.application.dto.RootExecutionPage;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.FailedRootExecutionRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자의 루트 실행 목록을 읽는다.
 *
 * <p>트랜잭션을 열지 않는다. 세 조회가 각자 자기 트랜잭션으로 돈다.
 */
@Service
@RequiredArgsConstructor
public class RootExecutionQuery {

    private final AgentExecutionRepository executions;
    private final FailedRootExecutionRepository failedRoots;
    private final ConversationPublicIds conversations;


    /** 가장 최근 루트 실행을 {@code size} 개까지 읽고, 자식 여부와 대화의 공개 식별자를 붙인다. */
    public RootExecutionPage page(Long userId, int size) {
        List<AgentExecution> page = executions.findByUserIdAndRootExecutionIdIsNullOrderByIdDesc(userId, PageRequest.of(0, size));
        return new RootExecutionPage(page, idsHavingChildren(page), conversationPublicIds(page));
    }


    /** 커서 다음의 루트 실행을 {@code size} 개까지 읽고, 다음 쪽이 있으면 마지막 줄의 커서를 싣는다. */
    public RootExecutionPage page(Long userId, int size, String cursor) {
        ExecutionCursor decoded = cursor == null ? null : ExecutionCursor.decode(cursor);
        List<AgentExecution> fetched = executions.findRootExecutionsBefore(
            userId,
            decoded == null ? null : decoded.startedAt(),
            decoded == null ? Long.MAX_VALUE : decoded.id(),
            PageRequest.of(0, size + 1));
        boolean hasNext = fetched.size() > size;
        List<AgentExecution> page = hasNext ? fetched.subList(0, size) : fetched;
        String nextCursor = hasNext ? ExecutionCursor.of(page.getLast()).encode() : null;
        return new RootExecutionPage(page, idsHavingChildren(page), conversationPublicIds(page), nextCursor);
    }


    /**
     * 사용자들의 실패한 루트 실행 수와 가장 최근 {@code limit} 건을 읽는다.
     *
     * <p>수와 목록을 한 트랜잭션에서 읽는다. 따로 읽으면 사이에 생긴 실패로 수보다 많은 줄이 보일 수 있다.
     * 사용자가 없으면 질의하지 않는다. 빈 {@code in} 절은 데이터베이스마다 다르게 동작한다.
     */
    @Transactional(readOnly = true)
    public RecentFailures recentFailures(Collection<Long> userIds, Instant since, int limit) {
        if (userIds.isEmpty()) {
            return new RecentFailures(0, List.of());
        }
        long total = failedRoots.countFailedRootsSince(userIds, since);
        List<FailedRoot> recent = failedRoots.findFailedRootsSince(userIds, since, PageRequest.of(0, limit)).stream()
            .map(row -> new FailedRoot(row.id(), row.userId(), row.agentName(), row.startedAt(), row.errorCode()))
            .toList();
        return new RecentFailures(total, recent);
    }


    /**
     * 목록의 대화 번호를 공개 식별자로 한 번에 바꾼다.
     *
     * <p>실행마다 읽으면 질의가 목록 길이만큼 늘어난다. 대화 번호가 하나도 없으면 부르지 않는다.
     */
    private Map<Long, UUID> conversationPublicIds(List<AgentExecution> page) {
        Set<Long> ids = page.stream()
            .map(AgentExecution::conversationId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        return conversations.publicIdsOf(ids);
    }


    /**
     * 목록의 실행 중 자식을 가진 것을 한 번에 읽는다.
     *
     * <p>실행마다 세면 질의가 목록 길이만큼 늘어난다. 목록이 비면 부르지 않는다. 빈 {@code in} 절은
     * 데이터베이스마다 다르게 동작한다.
     */
    private Set<Long> idsHavingChildren(List<AgentExecution> page) {
        if (page.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(executions.findParentIdsHavingChildren(
            page.stream().map(AgentExecution::id).toList()));
    }
}
