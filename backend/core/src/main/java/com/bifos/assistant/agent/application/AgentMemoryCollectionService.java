package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.application.dto.AgentMemoryGrants;
import com.bifos.assistant.agent.application.port.GroupMemoryCollections;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.AgentCreated;
import com.bifos.assistant.agent.domain.AgentMemoryCollection;
import com.bifos.assistant.agent.domain.AgentMemoryCollectionChange;
import com.bifos.assistant.agent.domain.type.AgentMemoryCollectionChangeType;
import com.bifos.assistant.agent.infra.AgentMemoryCollectionChangeRepository;
import com.bifos.assistant.agent.infra.AgentMemoryCollectionRepository;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 에이전트가 받는 Memory collection 을 읽고, 새 에이전트에 기본 collection 을 주고, 관리자가 고른 목록으로 바꾸고 변경을 기록한다
 * (ADR-053, ADR-20261008 / agent-memory-grants-admin).
 *
 * <p>커넥터 에이전트와 찾지 못한 에이전트는 아무것도 받지 않는다. 커넥터 에이전트는 줄이 있어도 같다(ADR-045).
 *
 * <p>찾은 에이전트는 줄과 상관없이 {@link AgentMemoryGrants#KNOWLEDGE} 를 받는다. 그 collection 은 줄로 두지 않고 관리자의 저장도 바꾸지 않는다
 * (ADR-20261203 / personal-knowledge).
 *
 * <p>주인의 기본 비서는 줄과 상관없이 주인 그룹의 collection 목록에서 신원을 뺀 전부를 받는다. 줄을 넣지 않고 읽을 때 계산해 이미 있는 기본 비서와 나중에 생긴
 * 영역도 같고, 관리자 저장은 그 영역을 바꾸지 않는다. 신원은 관리자가 붙인 줄이 있을 때만 받는다
 * ({@code docs/features/memory/memory-topic-thread/design.md} 의 「기본 비서가 받는 영역(PR1)」).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentMemoryCollectionService {

    private final AgentMemoryCollectionRepository grants;
    private final AgentMemoryCollectionChangeRepository changes;
    private final AgentRepository agents;
    private final PrimaryAgents primaryAgents;
    private final GroupMemoryCollections groupCollections;
    private final AppUserRepository users;
    private final Clock clock;


    /**
     * 그 에이전트의 실행이 받는 collection 이다.
     *
     * @param agentId 실행의 에이전트 번호. 없는 실행이면 null 이다
     */
    @Transactional(readOnly = true)
    public AgentMemoryGrants grantsOf(Long agentId) {
        Optional<Agent> agent = agentId == null ? Optional.empty() : agents.findById(agentId);
        if (agent.isEmpty()) {
            return AgentMemoryGrants.none();
        }
        Set<String> collections = grants.findByIdAgentId(agentId).stream()
            .map(AgentMemoryCollection::collection)
            .collect(Collectors.toSet());
        collections.addAll(fixedOf(agent.get()));
        return new AgentMemoryGrants(collections);
    }


    /**
     * 그 에이전트가 줄과 상관없이 늘 받는 collection 이다. 관리자가 떼지 못한다. 모든 에이전트는 개인 지식을, 주인만 쓰는({@code PRIVATE}) 기본 비서는 주인 그룹의
     * 목록에서 신원을 뺀 전부를 더 받는다. 그룹에 연 기본 비서는 같은 그룹의 다른 사람도 써서 그 사람의 건강, 재무 같은 영역이 관리자 선택 없이 들어가므로 일반 에이전트처럼
     * 관리자가 고른 영역만 받는다.
     */
    @Transactional(readOnly = true)
    public Set<String> fixedOf(Agent agent) {
        Set<String> fixed = new TreeSet<>(Set.of(AgentMemoryGrants.KNOWLEDGE));
        if (agent.isDeleted() || agent.visibility() != AgentVisibility.PRIVATE
            || !primaryAgents.ownersPrimaryIds(List.of(agent)).contains(agent.id())) {
            return fixed;
        }
        users.findById(agent.ownerUserId())
            .map(AppUser::groupId)
            .ifPresent(groupId -> groupCollections.keysOf(groupId).stream()
                .filter(key -> !AgentMemoryGrants.IDENTITY.equals(key))
                .forEach(fixed::add));
        return fixed;
    }


    /**
     * 새로 저장한 에이전트에 기본 collection 을 준다.
     *
     * <p>저장을 부른 쪽의 트랜잭션 안에서 돈다. 에이전트 저장이 되돌려지면 이 줄도 함께 되돌려진다.
     */
    @EventListener
    @Transactional
    public void grantDefaultCollection(AgentCreated created) {
        Agent agent = created.agent();
        grants.save(
            AgentMemoryCollection.of(agent.id(), AgentMemoryCollection.DEFAULT_COLLECTION));
    }


    /**
     * 관리자가 받는 collection 을 바꿀 수 있는 에이전트를 찾는다.
     *
     * @throws ApiException 없거나 지운 에이전트면 {@code AGENT_NOT_FOUND}
     */
    @Transactional(readOnly = true)
    public Agent requireEditableAgent(String code) {
        return requireEditable(agents.findByCode(code));
    }


    /** 그 에이전트가 지금 받는 collection 줄이다. 순서는 정하지 않는다. */
    @Transactional(readOnly = true)
    public List<AgentMemoryCollection> rowsOf(Long agentId) {
        return grants.findByIdAgentId(agentId);
    }


    /** 그 에이전트의 받는 collection 을 붙이고 뗀 최근 기록 10줄이다. 새것부터 낸다. 없어진 민감 허용을 바꾼 옛 기록은 내지 않는다. */
    @Transactional(readOnly = true)
    public List<AgentMemoryCollectionChange> recentChangesOf(Long agentId) {
        return changes.findTop10ByAgentIdAndChangeTypeNotOrderByIdDesc(
            agentId, AgentMemoryCollectionChangeType.SENSITIVE_CHANGED);
    }


    /**
     * 에이전트가 받는 collection 을 관리자가 고른 목록으로 바꾸고, 바뀐 collection 마다 기록을 한 줄 남긴다.
     *
     * <p>에이전트 행을 쓰기 잠금으로 읽어 같은 에이전트의 저장을 하나씩 돌린다. <b>이 잠금 읽기가 트랜잭션의 첫 읽기여야 한다.</b>
     * 그래서 바깥 트랜잭션 안에서 부르지 않는다. 잠금 전에 읽은 줄이 영속성 문맥과 REPEATABLE READ 스냅샷에 남으면, 잠금을 기다린
     * 뒤에도 다른 저장이 커밋한 줄을 보지 못해 같은 key 를 다시 넣다 기본 키 충돌이 난다.
     *
     * <p>목록에 없는 key 의 거절은 잠금 뒤에 지금 줄을 읽고 한다. 잠금 전에 판정하면 다른 저장이 동시에 뗀 줄을 기준으로 받아들인다.
     * 바뀐 것이 없으면 아무것도 쓰지 않는다.
     *
     * @param next 받을 collection 전체다. 비어 있으면 모두 뗀다. 늘 받는 collection({@link #fixedOf})은 붙이거나 떼지 않고 기록도 남기지 않는다
     * @param listedCollections 그룹의 collection 목록 key 다. 지금 받는 줄의 key 는 목록에 없어도 둘 수 있다
     * @param changedByUserId 바꾸는 관리자다
     * @throws ApiException 없거나 지운 에이전트면 {@code AGENT_NOT_FOUND}, 목록에도 지금
     * 줄에도 없는 collection 이 있으면 {@code VALIDATION_FAILED}
     */
    @Transactional
    public void replace(Long agentId, Set<String> requested, Set<String> listedCollections, Long changedByUserId) {
        Set<String> fixed = fixedOf(requireEditable(agents.findByIdForUpdate(agentId)));
        Map<String, AgentMemoryCollection> current = grants.findByIdAgentId(agentId).stream()
            .filter(row -> !fixed.contains(row.collection()))
            .collect(Collectors.toMap(AgentMemoryCollection::collection, Function.identity()));
        Set<String> next = requested.stream().filter(key -> !fixed.contains(key)).collect(Collectors.toSet());
        for (String key : next) {
            if (!listedCollections.contains(key) && !current.containsKey(key)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "no such memory collection");
            }
        }

        Instant now = clock.instant();
        SortedSet<String> keys = new TreeSet<>(current.keySet());
        keys.addAll(next);
        List<String> granted = new ArrayList<>();
        List<String> revoked = new ArrayList<>();
        for (String key : keys) {
            AgentMemoryCollection row = current.get(key);
            if (row == null) {
                grants.save(AgentMemoryCollection.of(agentId, key));
                record(agentId, key, AgentMemoryCollectionChangeType.GRANTED, changedByUserId, now);
                granted.add(key);
            } else if (!next.contains(key)) {
                grants.delete(row);
                record(agentId, key, AgentMemoryCollectionChangeType.REVOKED, changedByUserId, now);
                revoked.add(key);
            }
        }
        if (granted.isEmpty() && revoked.isEmpty()) {
            return;
        }
        log.info(
            "agent memory collections changed agentId={} by={} granted={} revoked={}",
            agentId,
            changedByUserId,
            granted,
            revoked);
    }


    private void record(
        Long agentId,
        String collection,
        AgentMemoryCollectionChangeType type,
        Long changedByUserId,
        Instant now) {
        changes.save(AgentMemoryCollectionChange.of(agentId, collection, type, changedByUserId, now));
    }


    private static Agent requireEditable(Optional<Agent> found) {
        Agent agent = found.filter(a -> !a.isDeleted())
            .orElseThrow(() -> new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent"));
        return agent;
    }
}
