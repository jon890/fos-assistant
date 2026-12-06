package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 모든 주제 문서가 key 를 갖고 {@code [[key]]} 로 가리켜지는지 확인한다(docs/features/memory/memory-capture-rules/spec.md 의 REQ9).
 */
@BackendIntegrationTest
class MemoryTopicKeyTest {

    private static final CurrentUser DAD = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final MemoryAccess ACCESS = MemoryAccess.of(Set.of("core", MemoryCollection.KNOWLEDGE.key()));
    private static final AtomicLong EXECUTIONS = new AtomicLong(930_000L);

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    MemoryService memories;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    MemoryRepository repository;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    JdbcTemplate jdbc;


    @BeforeEach
    void setUp() {
        captures.deleteAll();
        repository.deleteAll();
    }


    private Long remember(String title, String content) {
        return captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            title, content, null, null, null, EXECUTIONS.incrementAndGet(), 77L, false, false, List.of(), List.of())).memoryId();
    }


    private Memory memory(Long id) {
        return repository.findById(id).orElseThrow();
    }


    @Test
    @DisplayName("memory_remember 로 새로 기억하면 그 번호로 memory-<번호> key 를 받는다")
    void rememberedMemoryGetsKey() {
        Long id = remember("아들 이름", "아들 이름은 홍길동이다");

        assertThat(memory(id).documentKey()).isEqualTo("memory-" + id);
    }


    @Test
    @DisplayName("화면에서 만든 개인 기억도 key 를 받고 그룹 기억은 받지 않는다")
    void screenMemoryGetsKeyButGroupDoesNot() {
        Memory own = memories.create(DAD, MemoryScope.USER, "취미", "주말마다 등산한다", false);
        Memory shared = memories.create(DAD, MemoryScope.GROUP, "가족 규칙", "저녁은 7시에 먹는다", false);

        assertThat(memory(own.id()).documentKey()).isEqualTo("memory-" + own.id());
        assertThat(memory(shared.id()).documentKey()).isNull();
    }


    @Test
    @DisplayName("화면에서 받아들인 옛 제안도 key 를 받는다")
    void acceptedProposalGetsKey() {
        Memory proposal = repository.save(Memory.proposed(DAD.id(), "좋아하는 색", "파란색을 좋아한다",
            new MemoryPlacement("core", MemoryRetrieval.SEARCH), 1L, null, Instant.now()));

        memories.accept(DAD, proposal.id());

        assertThat(memory(proposal.id()).documentKey()).isEqualTo("memory-" + proposal.id());
    }


    @Test
    @DisplayName("마이그레이션이 건너뛴 기억은 memory_remember 로 고칠 때 꼬리를 붙인 key 를 받는다")
    void skippedMemoryGetsTailWhenRevised() {
        Long id = remember("산책", "저녁마다 산책한다");
        jdbc.update("update memory set document_key = null where id = ?", id);
        Memory holder = memories.createDocument(DAD, "core", "holder", "자리", "자리 문서");
        jdbc.update("update memory set document_key = ? where id = ?", "memory-" + id, holder.id());

        captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            "산책", "저녁마다 한 시간 산책한다", null, null, id, EXECUTIONS.incrementAndGet(), 77L, false, false, List.of(), List.of()));

        assertThat(memory(id).documentKey()).startsWith("memory-" + id + "-").hasSize(("memory-" + id + "-").length() + 6);
    }


    @Test
    @DisplayName("memory- 로 시작하는 key 는 문서 API 가 모양 오류로 거절한다")
    void reservedKeyRejectedByDocumentApi() {
        assertThatThrownBy(() -> memories.createDocument(DAD, MemoryCollection.KNOWLEDGE.key(), "memory-12", "제목", "본문"))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException) ex).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }


    @Test
    @DisplayName("지식 문서의 [[memory-<번호>]] 는 제목이 아니라 key 로 그 기억에 풀리고, 없는 key 는 없음이다")
    void linkToMemoryResolvesAfterRename() {
        Long fact = remember("아들 학교", "아들은 초등학교 3학년이다");
        knowledge.write(DAD, new KnowledgeWriteRequest("school-plan", "학교 준비", "[[memory-" + fact + "]] 와 [[nothing-here]] 를 본다",
            null, EXECUTIONS.incrementAndGet(), 77L, false, List.of()));
        Memory plan = repository.findAll().stream().filter(row -> "school-plan".equals(row.documentKey())).findFirst().orElseThrow();

        String appendix = knowledge.appendixOf(DAD, ACCESS, plan);

        assertThat(appendix).contains("[[memory-" + fact + "]] 번호 " + fact + ": 아들 학교").contains("[[nothing-here]] 없음");
    }


    @Test
    @DisplayName("기억 본문의 [[key]] 도 풀고, 그 실행이 받지 않는 collection 의 문서는 없음이다")
    void memoryBodyLinksResolveWithinAccess() {
        knowledge.write(DAD, new KnowledgeWriteRequest("moving", "이사 준비", "다음 달 15일까지 이사", null,
            EXECUTIONS.incrementAndGet(), 77L, false, List.of()));
        Long fact = remember("이사 동네", "[[moving]] 의 새 집은 판교다");

        assertThat(knowledge.appendixOf(DAD, ACCESS, memory(fact))).contains("[[moving]] 번호");
        assertThat(knowledge.appendixOf(DAD, MemoryAccess.of(Set.of("core")), memory(fact))).contains("[[moving]] 없음");
    }


    @Test
    @DisplayName("key 마이그레이션은 key 없는 개인 기억에 memory-<번호> 를 넣고 같은 key 가 이미 있는 줄은 건너뛴다")
    void migrationSkipsTakenKeys() throws Exception {
        Long plain = remember("첫 사실", "첫 번째 사실이다");
        Long clash = remember("둘째 사실", "두 번째 사실이다");
        jdbc.update("update memory set document_key = null where id in (?, ?)", plain, clash);
        Memory holder = memories.createDocument(DAD, "core", "holder", "자리", "자리 문서");
        jdbc.update("update memory set document_key = ? where id = ?", "memory-" + clash, holder.id());

        String sql = new ClassPathResource("db/migration/V20261206142726__memory_topic_keys.sql").getContentAsString(StandardCharsets.UTF_8);
        jdbc.execute(sql);

        assertThat(memory(plain).documentKey()).isEqualTo("memory-" + plain);
        assertThat(memory(clash).documentKey()).isNull();
        assertThat(memory(clash).status()).isEqualTo(MemoryStatus.ACCEPTED);
    }
}
