package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.memory.application.MemoryOrganizing;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 어느 에이전트든 실행을 요청한 사람의 기억을 신원까지 모든 영역에서 읽고, 다른 사람의 기억은 읽지 못하는 것을 확인한다(ADR-053). 제목 목록과 기억 읽기 도구,
 * 하루 정리가 같은 판정을 쓰는지도 본다.
 */
@BackendIntegrationTest
class AgentMemoryAccessTest {

    private static final CurrentUser DAD = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final CurrentUser KID = new CurrentUser(2L, "kid@example.com", "kid", 1L, UserRole.MEMBER);
    private static final List<String> AREAS = List.of("core", "career", "learning", "health", "finance", "home", "identity");

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryOrganizing organizing;

    @Autowired
    MemoryRepository repository;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    AgentRepository agents;

    @Autowired
    JdbcTemplate jdbc;

    /** 내 비공개 에이전트, 그룹에 공개한 에이전트, 다른 사람이 주인인 공개 에이전트다. */
    private List<Long> agentIds;


    @BeforeEach
    void setUp() {
        repository.deleteAll();
        agentIds = List.of(
            agent("memory-access-mine", AgentVisibility.PRIVATE, DAD.id()),
            agent("memory-access-group", AgentVisibility.GROUP, null),
            agent("memory-access-shared", AgentVisibility.GROUP, KID.id()));
    }


    @Test
    @DisplayName("주인과 공개 범위가 다른 어느 에이전트든 요청자의 모든 영역을 신원까지 제목 목록과 기억 읽기, 검색으로 읽는다")
    void everyAgentReadsAllAreasOfRequester() {
        List<Memory> mine = AREAS.stream().map(area -> remember(DAD, "내표식 " + area, area)).toList();

        for (Long agentId : agentIds) {
            MemoryAccess access = memories.accessOf(DAD, agentId);
            assertThat(refs(assembler.assemble(DAD, agentId))).as("에이전트 %s 의 문맥", agentId)
                .containsExactlyInAnyOrderElementsOf(mine.stream().map(memory -> "memory:" + memory.id()).toList());
            for (Memory memory : mine) {
                assertThat(memories.bodyFor(DAD, access, memory.id()).content()).isEqualTo(memory.title() + " 본문");
            }
            assertThat(memories.searchFor(DAD, access, "내표식 identity", 10, MemorySearchCursor.first("내표식 identity"), Optional.empty()).items()).as("에이전트 %s 의 검색", agentId).isNotEmpty();
        }
    }


    @Test
    @DisplayName("같은 그룹의 다른 사람 기억은 그 사람이 주인인 에이전트로도 목록과 읽기, 검색에 나오지 않는다")
    void noAgentReadsAnotherPersonsMemory() {
        List<Memory> others = AREAS.stream().map(area -> remember(KID, "남의표식 " + area, area)).toList();

        for (Long agentId : agentIds) {
            MemoryAccess access = memories.accessOf(DAD, agentId);
            AssembledContext context = assembler.assemble(DAD, agentId, "남의표식 identity");
            assertThat(refs(context)).isEmpty();
            assertThat(context.instructions()).doesNotContain("남의표식");
            assertThat(memories.searchFor(DAD, access, "남의표식 identity", 10, MemorySearchCursor.first("남의표식 identity"), Optional.empty()).items()).isEmpty();
            for (Memory memory : others) {
                assertThatThrownBy(() -> memories.bodyFor(DAD, access, memory.id()))
                    .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_NOT_FOUND));
            }
        }
    }


    @Test
    @DisplayName("에이전트가 없거나 찾지 못한 실행은 기억을 하나도 받지 않는다")
    void runsWithoutAgentReceiveNothing() {
        Memory identity = remember(DAD, "내표식", "identity");

        for (Long missing : new Long[] {null, 987_654_321L}) {
            MemoryAccess access = memories.accessOf(DAD, missing);
            assertThat(access.isEmpty()).isTrue();
            assertThat(assembler.assemble(DAD, missing)).isEqualTo(AssembledContext.empty());
            assertThatThrownBy(() -> memories.bodyFor(DAD, access, identity.id())).isInstanceOf(ApiException.class);
        }
    }


    @Test
    @DisplayName("하루 정리는 에이전트 실행과 같은 영역을 보고, 그룹 목록에서 빠진 영역은 요청자의 기억이 있을 때만 들며 작업 지식은 들지 않는다")
    void organizeUsesSameAreas() {
        Memory unlisted = remember(DAD, "빠진 영역", "career");
        jdbc.update("UPDATE memory SET collection = 'old-area' WHERE id = ?", unlisted.id());
        Memory taskKnowledge = remember(DAD, "요령", "career");
        jdbc.update("UPDATE memory SET collection = 'task-knowledge' WHERE id = ?", taskKnowledge.id());

        for (Long agentId : agentIds) {
            assertThat(memories.accessOf(DAD, agentId).collections())
                .containsExactlyInAnyOrder("core", "career", "learning", "health", "finance", "home", "identity", "knowledge", "old-area")
                .isEqualTo(organizing.allAreasOf(DAD, agentId));
            assertThat(memories.accessOf(KID, agentId).collections()).doesNotContain("old-area", "task-knowledge");
        }
    }


    private Memory remember(CurrentUser user, String title, String area) {
        return memories.create(user, MemoryScope.USER, title, title + " 본문", area, MemoryRetrieval.SEARCH);
    }


    private Long agent(String code, AgentVisibility visibility, Long ownerId) {
        return agents.findByCode(code)
            .orElseGet(() -> agents.save(Agent.of(
                code, "기억 접근 검사", code, "http://runtime.test/p/" + code, CostMode.API, CredentialScope.DEDICATED, visibility, ownerId)))
            .id();
    }


    private static List<String> refs(AssembledContext context) {
        return context.bundle().items().stream().map(item -> item.ref()).toList();
    }
}
