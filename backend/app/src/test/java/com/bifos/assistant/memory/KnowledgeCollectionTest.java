package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.application.AgentMemoryCollectionService;
import com.bifos.assistant.agent.application.dto.AgentMemoryGrants;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentMemoryCollection;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentMemoryCollectionRepository;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 개인 지식 collection 을 모든 에이전트가 받고, 지식 문서가 사용자마다 갈리며 그룹 범위로 생기지 않는 것을 확인한다
 * (docs/features/proactive/personal-knowledge/spec.md 의 REQ1, REQ4, REQ5).
 */
@BackendIntegrationTest
class KnowledgeCollectionTest {

    private static final CurrentUser DAD = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final CurrentUser KID = new CurrentUser(2L, "kid@example.com", "kid", 1L, UserRole.MEMBER);
    private static final String AGENT_CODE = "knowledge-collection-test";

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryRepository repository;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentMemoryCollectionRepository grants;

    @Autowired
    AgentMemoryCollectionService agentCollections;

    /** 받는 collection 줄을 모두 뗀 전문 에이전트다. */
    private Long agentId;


    @BeforeEach
    void setUp() {
        repository.deleteAll();
        Agent agent = agents.findByCode(AGENT_CODE).orElseGet(() -> agents.save(Agent.of(
            AGENT_CODE, "지식 검사", AGENT_CODE, "http://runtime.test/p/" + AGENT_CODE,
            CostMode.API, CredentialScope.DEDICATED, AgentVisibility.GROUP, null)));
        agentId = agent.id();
        grants.deleteAll(grants.findByIdAgentId(agentId));
    }


    private Memory knowledge(CurrentUser user, String key, String title) {
        return memories.createDocument(user, MemoryCollection.KNOWLEDGE.key(), key, title, title + " 본문");
    }


    private static void assertCode(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run)
            .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(code));
    }


    @Test
    @DisplayName("knowledge 를 붙이지 않은 에이전트도 그 사용자의 지식 문서를 받고 같은 그룹의 다른 사용자 문서는 받지 않는다")
    void everyAgentReceivesOnlyItsUsersKnowledge() {
        knowledge(DAD, "moving", "이사 준비");
        knowledge(KID, "exam", "기말 시험");

        assertThat(assembler.assemble(DAD, agentId).instructions()).contains("이사 준비").doesNotContain("기말 시험");
        assertThat(assembler.assemble(KID, agentId).instructions()).contains("기말 시험").doesNotContain("이사 준비");
    }


    @Test
    @DisplayName("지식 문서는 주인만 문서 목록과 memory_read 로 읽는다")
    void otherUsersCannotReadKnowledgeDocuments() {
        Memory moving = knowledge(DAD, "moving", "이사 준비");

        assertThat(memories.documentsOf(DAD)).extracting(Memory::id).containsExactly(moving.id());
        assertThat(memories.bodyFor(DAD, memories.accessOf(agentId), moving.id()).id()).isEqualTo(moving.id());

        assertThat(memories.documentsOf(KID)).isEmpty();
        assertCode(() -> memories.documentFor(KID, moving.id()), ErrorCode.MEMORY_NOT_FOUND);
        assertCode(() -> memories.bodyFor(KID, memories.accessOf(agentId), moving.id()), ErrorCode.MEMORY_NOT_FOUND);
    }


    @Test
    @DisplayName("그룹 목록 끝에 개인 지식 collection 이 늘 한 번 붙는다")
    void collectionsEndWithKnowledge() {
        assertThat(memories.collectionsFor(DAD)).last().isEqualTo(MemoryCollection.KNOWLEDGE);
        assertThat(memories.collectionsFor(DAD)).filteredOn(collection -> collection.key().equals("knowledge")).hasSize(1);
    }


    @Test
    @DisplayName("관리자의 저장은 knowledge 를 붙이거나 떼지 않고 에이전트는 계속 받는다")
    void adminReplaceIgnoresKnowledge() {
        Set<String> listed = Set.of("core", AgentMemoryGrants.KNOWLEDGE);

        agentCollections.replace(agentId, Set.of("core", AgentMemoryGrants.KNOWLEDGE), listed, DAD.id());
        assertThat(grants.findByIdAgentId(agentId)).extracting(AgentMemoryCollection::collection).containsExactly("core");

        agentCollections.replace(agentId, Set.of(), listed, DAD.id());
        assertThat(grants.findByIdAgentId(agentId)).isEmpty();
        assertThat(agentCollections.recentChangesOf(agentId))
            .noneMatch(change -> change.collection().equals(AgentMemoryGrants.KNOWLEDGE));
        assertThat(agentCollections.grantsOf(agentId).collections()).containsExactly(AgentMemoryGrants.KNOWLEDGE);
    }


    @Test
    @DisplayName("knowledge collection 에는 그룹 범위 항목도 일반 기억 항목도 만들지 않는다")
    void knowledgeHoldsNoGroupOrPlainMemories() {
        assertCode(
            () -> memories.create(DAD, MemoryScope.GROUP, "그룹 지식", "본문", "knowledge", MemoryRetrieval.SEARCH),
            ErrorCode.VALIDATION_FAILED);
        assertCode(
            () -> memories.create(DAD, MemoryScope.USER, "개인 항목", "본문", "knowledge", MemoryRetrieval.SEARCH),
            ErrorCode.VALIDATION_FAILED);
        assertThat(repository.findAll()).isEmpty();
    }
}
