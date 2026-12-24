package com.bifos.assistant.context.eval;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentMemoryCollection;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentMemoryCollectionRepository;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.context.eval.MemoryEvalDataset.Case;
import com.bifos.assistant.context.eval.MemoryEvalDataset.Filler;
import com.bifos.assistant.context.eval.MemoryEvalDataset.MemorySeed;
import com.bifos.assistant.memory.MemorySupersedeRows;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.application.MemoryTexts;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사례 묶음의 사용자, 에이전트, Memory 를 데이터베이스에 넣고 지운다. 조립 측정({@link MemoryRecallEvalTest})과 답 판정
 * ({@link MemoryJudgeEvalTest})이 함께 쓴다.
 */
final class MemoryEvalFixture {

    private static final String AGENT_CODE_PREFIX = "memory-eval-";

    /** 에이전트와 collection 줄을 만든 시각이다. 측정 값에 영향이 없다. */
    private static final Instant AGENT_CREATED_AT = Instant.parse("2026-11-02T00:00:00Z");

    /** 사용자 번호와 그룹 번호가 다른 시험이나 운영 줄과 겹치지 않게 큰 수에서 시작한다. */
    private static final long USER_ID_BASE = 910_000L;

    private static final long GROUP_ID_BASE = 920_000L;

    private final MemoryEvalDataset dataset;
    private final MemoryRepository memories;
    private final AgentRepository agents;
    private final AgentMemoryCollectionRepository grants;
    private final JdbcTemplate jdbc;
    private final TestClock clock;
    private final List<Long> createdAgentIds = new ArrayList<>();
    private final MemoryTexts texts;
    private final TransactionTemplate transactions;


    MemoryEvalFixture(
        MemoryEvalDataset dataset,
        MemoryRepository memories,
        AgentRepository agents,
        AgentMemoryCollectionRepository grants,
        JdbcTemplate jdbc,
        TestClock clock,
        MemoryTexts texts,
        PlatformTransactionManager transactionManager) {
        this.texts = texts;
        this.transactions = new TransactionTemplate(transactionManager);
        this.dataset = dataset;
        this.memories = memories;
        this.agents = agents;
        this.grants = grants;
        this.jdbc = jdbc;
        this.clock = clock;
    }


    /** 넣은 Memory 와 만든 에이전트를 지운다. */
    void tearDown() {
        memories.deleteAll();
        for (Long agentId : createdAgentIds) {
            jdbc.update("DELETE FROM agent_memory_collection WHERE agent_id = ?", agentId);
            agents.deleteById(agentId);
        }
        createdAgentIds.clear();
    }


    /** 사례의 Memory 와 대체를 새로 넣고 사례 안의 key 마다 저장된 번호를 돌려준다. */
    Map<String, Long> seed(Case each) {
        return seed(each, true);
    }


    /**
     * 사례의 Memory 를 새로 넣는다. {@code supersedes} 가 참이면 {@code supersedes} 마다 옛 항목의 {@code superseded_by_memory_id} 에 새 항목을
     * 적는다. 거짓이면 대체가 없는 구조다(ADR-20261202 / table-drop-steps).
     */
    Map<String, Long> seed(Case each, boolean supersedes) {
        memories.deleteAll();
        Instant now = clock.instant();
        if (each.filler() != null) {
            transactions.executeWithoutResult(status -> fillerOf(each.filler(), now).forEach(texts::insert));
        }
        Map<String, Long> ids = new HashMap<>();
        for (MemorySeed seed : each.memories()) {
            ids.put(seed.key(), transactions.execute(status -> texts.insert(memoryOf(seed, now)).id()));
        }
        if (supersedes) {
            for (MemorySeed seed : each.memories()) {
                if (seed.supersedes() != null) {
                    MemorySupersedeRows.supersede(jdbc, ids.get(seed.supersedes()), ids.get(seed.key()));
                }
            }
        }
        // 측정은 운영과 같이 암호문을 푸는 길을 지나야 한다(ADR-20261103 / memory-encryption)
        if (jdbc.queryForObject("SELECT COUNT(*) FROM memory WHERE data_key_id IS NULL", Long.class) != 0L) {
            throw new IllegalStateException("측정할 기억이 모두 데이터 key 로 암호화되지 않았다");
        }
        return ids;
    }


    /** 보조 항목은 사례 항목보다 먼저 넣는다. 번호가 작은 쪽이 먼저 실리므로 사례 항목이 가장 불리한 자리에 선다. */
    private List<Memory> fillerOf(Filler filler, Instant now) {
        Instant at = now.minus(Duration.ofDays(filler.updatedDaysAgo()));
        Long owner = userOf(filler.owner()).id();
        List<Memory> rows = new ArrayList<>();
        for (int n = 1; n <= filler.count(); n++) {
            rows.add(withSummary(Memory.accepted(
                MemoryScope.USER,
                owner,
                null,
                "보조 사실 " + n,
                "가".repeat(filler.contentChars()),
                MemoryPlacement.core(MemoryRetrieval.SEARCH),
                owner,
                at), null));
        }
        return rows;
    }


    private Memory memoryOf(MemorySeed seed, Instant now) {
        Instant at = now.minus(Duration.ofDays(seed.updatedDaysAgo()));
        String body = seed.content();
        MemoryPlacement placement = new MemoryPlacement(seed.collection(), seed.retrieval());
        boolean group = seed.scope() == MemoryScope.GROUP;
        Long ownerId = group ? null : userOf(seed.owner()).id();
        Long groupId = group ? groupIdOf(seed.group()) : null;
        if (seed.entryType() == MemoryEntryType.DOCUMENT) {
            return Memory.document(
                ownerId, seed.collection(), seed.documentKey(), seed.title(), body, at);
        }
        return switch (seed.status()) {
            case ACCEPTED -> withSummary(
                Memory.accepted(
                    seed.scope(),
                    ownerId,
                    groupId,
                    seed.title(),
                    body,
                    placement,
                    group ? firstUserIdOfGroup(seed.group()) : ownerId,
                    at),
                seed.summary());
            case PROPOSED -> Memory.proposed(ownerId, seed.title(), body, placement, null, null, at);
            case REJECTED -> {
                Memory proposed = Memory.proposed(ownerId, seed.title(), body, placement, null, null, at);
                proposed.reject(at);
                yield proposed;
            }
            case FORGOTTEN -> throw new IllegalArgumentException("평가 문항은 지우기 대기 기억을 심지 않는다");
        };
    }


    /**
     * 사례가 적은 요약을 적는다. 적지 않았으면 운영의 요약 규칙(설계 「요약 규칙」)과 같이, 꺼내는 방식이 {@code SEARCH} 인 개인 사실의
     * 본문이 200자 이하일 때 요약 = 본문으로 둔다. 넣을 때 본문과 함께 암호화한다.
     */
    private static Memory withSummary(Memory memory, String summary) {
        if (summary != null) {
            memory.fillSummary(summary);
        } else if (memory.scope() == MemoryScope.USER
            && memory.entryType() == MemoryEntryType.MEMORY
            && memory.retrieval() == MemoryRetrieval.SEARCH
            && memory.content().length() <= Memory.SUMMARY_MAX) {
            memory.fillSummary(memory.content());
        }
        return memory;
    }


    /** 에이전트를 저장하고 사례 묶음이 적은 collection 만 받게 한다. 저장하면 딸려 오는 core 줄은 지우고 다시 넣는다. */
    Map<String, Long> createAgents() {
        Map<String, Long> agentIds = new LinkedHashMap<>();
        for (MemoryEvalDataset.Agent each : dataset.agents()) {
            String code = AGENT_CODE_PREFIX + each.key();
            Long agentId = agents.findByCode(code)
                .orElseGet(() -> agents.save(Agent.of(
                    code,
                    "회수 측정 " + each.key(),
                    code,
                    "http://runtime.test/p/" + code,
                    CostMode.API,
                    CredentialScope.DEDICATED,
                    AgentVisibility.GROUP,
                    null)))
                .id();
            createdAgentIds.add(agentId);
            jdbc.update("DELETE FROM agent_memory_collection WHERE agent_id = ?", agentId);
            each.collections()
                .forEach(grant -> grants.save(
                    AgentMemoryCollection.of(agentId, grant.collection())));
            agentIds.put(each.key(), agentId);
        }
        return agentIds;
    }


    CurrentUser userOf(String key) {
        MemoryEvalDataset.User user = dataset.user(key);
        int index = dataset.users().indexOf(user);
        return new CurrentUser(USER_ID_BASE + index, key + "@example.com", key, groupIdOf(user.group()), user.role());
    }


    private Long groupIdOf(String group) {
        List<String> groups = dataset.users().stream()
            .map(MemoryEvalDataset.User::group)
            .distinct()
            .toList();
        return GROUP_ID_BASE + groups.indexOf(group);
    }


    private Long firstUserIdOfGroup(String group) {
        return dataset.users().stream()
            .filter(user -> user.group().equals(group))
            .findFirst()
            .map(user -> userOf(user.key()).id())
            .orElseThrow();
    }
}
