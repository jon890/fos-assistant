package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.usage.execution.application.dto.RootTurn;
import com.bifos.assistant.usage.execution.domain.ExecutionAgentRef;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 다른 기능이 실행 줄에서 알고 싶은 것(돈 에이전트, 루트 실행, 자식이 있는지, 처음 시작한 시각)을 읽는다.
 *
 * <p>기억 목록이 「누가 남겼는지」 를, 기본 대화의 할 일이 「어느 답에서 나왔는지」 를 보이려고 부른다. 다른 패키지가 이 패키지의
 * 저장소를 바로 import 하지 않게 읽기 메서드만 둔다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ExecutionAgentQuery {

    private final AgentExecutionRepository executions;


    /** 실행 번호별 에이전트 번호다. 행이 없거나 에이전트에 묶이지 않은 실행은 맵에 없다. */
    public Map<Long, Long> agentIdsOf(Collection<Long> executionIds) {
        List<Long> present = executionIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, Long> result = new HashMap<>();
        if (present.isEmpty()) {
            return result;
        }
        for (ExecutionAgentRef ref : executions.findAgentRefs(present)) {
            if (ref.agentId() != null) {
                result.put(ref.executionId(), ref.agentId());
            }
        }
        return result;
    }


    /** 실행 번호별 루트 실행 번호다. 루트 자신은 자기 번호다. 행이 없는 번호는 맵에 없다. */
    public Map<Long, Long> treeRootIdsOf(Collection<Long> executionIds) {
        List<Long> present = executionIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, Long> result = new HashMap<>();
        if (present.isEmpty()) {
            return result;
        }
        executions.findAllById(present).forEach(execution -> result.put(execution.id(), execution.treeRootId()));
        return result;
    }


    /**
     * 그 루트 번호들 가운데 줄이 있고 사람이 있는(unattended 가 거짓인) 루트다. 줄이 없는 번호는 사람이 없는 쪽으로 보아 들지 않는다
     * ({@code SessionOwnerResolver.unattendedTree} 와 같은 규칙).
     */
    public Set<Long> attendedRoots(Collection<Long> rootIds) {
        List<Long> present = rootIds.stream().filter(Objects::nonNull).distinct().toList();
        Set<Long> result = new HashSet<>();
        if (!present.isEmpty()) {
            executions.findAllById(present).forEach(execution -> {
                if (!execution.unattended()) {
                    result.add(execution.id());
                }
            });
        }
        return result;
    }


    /** 루트 번호마다 그 실행의 대화와 질문, 성공 여부다. 행이 없는 번호는 맵에 없다. */
    public Map<Long, RootTurn> rootTurns(Collection<Long> rootIds) {
        List<Long> present = rootIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, RootTurn> result = new HashMap<>();
        if (!present.isEmpty()) {
            executions.findAllById(present).forEach(execution -> result.put(execution.id(), new RootTurn(execution.conversationId(),
                execution.questionMessageId(), execution.status() == ExecutionStatus.SUCCEEDED)));
        }
        return result;
    }


    /** 그 사용자의 그 대화에 속한 실행이면 그 트리의 루트 번호다. 남의 실행이나 다른 대화의 실행은 비어 있다. */
    public Optional<Long> treeRootIn(Long userId, Long conversationId, Long executionId) {
        return executions.findById(executionId)
            .filter(execution -> conversationId.equals(execution.conversationId()) && userId.equals(execution.userId()))
            .map(execution -> execution.treeRootId());
    }


    /**
     * 그 사용자의 가장 이른 실행 시작 시각이다. 실행이 없으면 비어 있다. 완료한 일이 더 거슬러 볼 기록이 있는지 본다
     * (docs/features/agent/work-tree/design.md 의 「완료 열 넓히기(PR1)」).
     */
    public Optional<Instant> firstStartedAt(Long userId) {
        return Optional.ofNullable(executions.findFirstStartedAt(userId));
    }


    /**
     * 이 번호들 중 자식을 가진 것만 낸다.
     *
     * <p>대화 이력이 어느 답에 실행 트리로 가는 길을 붙일지 정하는 데 쓴다. 실행마다 세지 않고 한 번에
     * 읽는다.
     */
    public List<Long> idsHavingChildren(Collection<Long> executionIds) {
        return executions.findParentIdsHavingChildren(executionIds);
    }
}
