package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.dto.MemoryUse;
import com.bifos.assistant.chat.conversation.application.MemoryUseService;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.memory.MemorySupersedeRows;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionContextSource;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionContextSourceRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 대화의 답마다 그 실행이 {@code memory_read} 로 본문을 읽은 기억을 지금 볼 수 있는 것만 내는지 확인한다. 계약은 {@code docs/features/memory/memory/flow.md} 의
 * 「답마다 참고한 기억」 이 갖는다(ADR-20261008 / memory-facts).
 */
@BackendIntegrationTest
class MemoryUseServiceTest {
    private static final String PROFILE = "chat-memory-use";

    @Autowired
    MemoryUseService service;

    @Autowired
    MemoryService memoryService;

    @Autowired
    MemoryRepository memories;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AgentRepository agents;

    @Autowired
    ExecutionContextSourceRepository contextSources;

    @Autowired
    JdbcTemplate jdbc;

    private CurrentUser dad;
    private CurrentUser kid;
    private Conversation conversation;
    private final List<Long> createdMemoryIds = new ArrayList<>();
    private final List<Long> conversationIds = new ArrayList<>();


    @BeforeEach
    void setUp() {
        long suffix = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000L) + 5_000_000L;
        dad = new CurrentUser(suffix, "dad-" + suffix + "@example.com", "아빠", 1L, UserRole.ADMIN);
        kid = new CurrentUser(suffix + 1, "kid-" + suffix + "@example.com", "아이", 1L, UserRole.MEMBER);
        conversation = newConversation(dad);
    }


    @AfterEach
    void tearDown() {
        for (Long conversationId : conversationIds) {
            jdbc.update(
                "DELETE FROM execution_context_source WHERE execution_id IN"
                    + " (SELECT id FROM agent_execution WHERE conversation_id = ?)",
                conversationId);
            jdbc.update("DELETE FROM chat_message WHERE conversation_id = ?", conversationId);
            jdbc.update("DELETE FROM agent_execution WHERE conversation_id = ?", conversationId);
            jdbc.update("DELETE FROM conversation WHERE id = ?", conversationId);
        }
        for (Long memoryId : createdMemoryIds) {
            jdbc.update("DELETE FROM memory_revision WHERE memory_id = ?", memoryId);
        }
        memories.deleteAllById(createdMemoryIds);
    }


    @Test
    @DisplayName("memory_read 로 읽은 항목만 읽은 순서로 나오고 조립이 넣은 줄과 제목만 실은 줄, 빠진 줄은 나오지 않는다")
    void listsOnlyReadItemsInOrder() {
        Memory fact = memory(dad, MemoryScope.USER, "딸 이름", "딸 이름은 하나다", MemoryRetrieval.SEARCH);
        Memory always = memory(dad, MemoryScope.GROUP, "우리 집 규칙", "저녁은 같이 먹는다", MemoryRetrieval.ALWAYS);
        Memory found = memory(dad, MemoryScope.USER, "자동차 관리", "타이어는 작년 11월에 갈았다", MemoryRetrieval.SEARCH);
        Memory neighbor = memory(dad, MemoryScope.USER, "제주 숙소", "숙소는 바닷가 앞이다", MemoryRetrieval.SEARCH);
        Memory indexed = memory(dad, MemoryScope.USER, "색인 항목", "색인 본문", MemoryRetrieval.SEARCH);
        Memory omitted = memory(dad, MemoryScope.USER, "빠진 항목", "빠진 본문", MemoryRetrieval.ALWAYS);
        Memory career = memory(dad, MemoryScope.USER, "경력 요약", "경력 본문", MemoryRetrieval.SEARCH);
        Memory house = memory(dad, MemoryScope.GROUP, "집 계약", "계약은 내년 3월에 끝난다", MemoryRetrieval.SEARCH);
        AgentExecution run = answeredRun(conversation, true);
        source(run, 0, "MEMORY_FACTS", fact, "INLINE");
        source(run, 1, "MEMORY_ALWAYS", always, "INLINE");
        source(run, 2, "MEMORY_SEARCH", found, "INLINE");
        source(run, 3, "MEMORY_LINK", neighbor, "INLINE");
        source(run, 4, "MEMORY_INDEX", indexed, "TITLE_ONLY");
        source(run, 5, "MEMORY_ALWAYS", omitted, "OMITTED");
        source(run, 6, "MEMORY_READ", career, "INLINE");
        source(run, 7, "MEMORY_READ", house, "INLINE");

        List<MemoryUse> uses = service.usesOf(dad, conversation.id());

        assertThat(uses)
            .extracting(MemoryUse::executionId, MemoryUse::memoryId, MemoryUse::title, MemoryUse::scope)
            .containsExactly(
                tuple(run.id(), career.id(), "경력 요약", MemoryScope.USER),
                tuple(run.id(), house.id(), "집 계약", MemoryScope.GROUP));
    }


    @Test
    @DisplayName("요약 구역에 들어가고 memory_read 로도 읽힌 항목은 한 번 나오고, 여러 번 읽어도 한 번이다")
    void listsReadItemOnceEvenWhenAlsoInSummary() {
        Memory fact = memory(dad, MemoryScope.USER, "딸 이름", "딸 이름은 하나다", MemoryRetrieval.SEARCH);
        AgentExecution run = answeredRun(conversation, true);
        source(run, 0, "MEMORY_FACTS", fact, "INLINE");
        source(run, 1, "MEMORY_READ", fact, "INLINE");
        source(run, 2, "MEMORY_READ", fact, "INLINE");

        assertThat(service.usesOf(dad, conversation.id()))
            .extracting(MemoryUse::memoryId)
            .containsExactly(fact.id());
    }


    @Test
    @DisplayName("대체된 항목은 빠지고 대신한 칸을 비우면 다시 나온다")
    void dropsSupersededItemsUntilCleared() {
        Memory old = memory(dad, MemoryScope.USER, "옛 주소", "서울", MemoryRetrieval.SEARCH);
        Memory fresh = memory(dad, MemoryScope.USER, "새 주소", "부산", MemoryRetrieval.SEARCH);
        AgentExecution run = answeredRun(conversation, true);
        source(run, 0, "MEMORY_READ", old, "INLINE");
        source(run, 1, "MEMORY_READ", fresh, "INLINE");
        MemorySupersedeRows.supersede(jdbc, old.id(), fresh.id());

        assertThat(service.usesOf(dad, conversation.id())).extracting(MemoryUse::memoryId).containsExactly(fresh.id());

        jdbc.update("UPDATE memory SET superseded_by_memory_id = NULL WHERE id = ?", old.id());

        assertThat(service.usesOf(dad, conversation.id()))
            .extracting(MemoryUse::memoryId)
            .containsExactly(old.id(), fresh.id());
    }


    @Test
    @DisplayName("답마다 따로 모으고 실행 번호 오름차순으로 낸다")
    void ordersByExecutionIdAscending() {
        Memory first = memory(dad, MemoryScope.USER, "첫째", "첫째 본문", MemoryRetrieval.SEARCH);
        Memory second = memory(dad, MemoryScope.USER, "둘째", "둘째 본문", MemoryRetrieval.SEARCH);
        AgentExecution earlier = answeredRun(conversation, true);
        AgentExecution later = answeredRun(conversation, true);
        source(later, 0, "MEMORY_READ", second, "INLINE");
        source(earlier, 0, "MEMORY_READ", first, "INLINE");

        assertThat(service.usesOf(dad, conversation.id()))
            .extracting(MemoryUse::executionId, MemoryUse::memoryId)
            .containsExactly(tuple(earlier.id(), first.id()), tuple(later.id(), second.id()));
    }


    @Test
    @DisplayName("지운 항목과 다른 사용자의 개인 항목과 제안으로 돌아간 항목은 빠지고 제목은 지금 제목이다")
    void filtersByCurrentVisibilityAndShowsCurrentTitle() {
        Memory deleted = memory(dad, MemoryScope.USER, "지울 항목", "지울 본문", MemoryRetrieval.SEARCH);
        Memory foreign = memory(kid, MemoryScope.USER, "아이 항목", "아이 본문", MemoryRetrieval.SEARCH);
        Memory reverted = memory(dad, MemoryScope.USER, "되돌릴 항목", "되돌릴 본문", MemoryRetrieval.SEARCH);
        Memory renamed = memory(dad, MemoryScope.USER, "옛 제목", "고칠 본문", MemoryRetrieval.SEARCH);
        AgentExecution run = answeredRun(conversation, true);
        source(run, 0, "MEMORY_READ", deleted, "INLINE");
        source(run, 1, "MEMORY_READ", foreign, "INLINE");
        source(run, 2, "MEMORY_READ", reverted, "INLINE");
        source(run, 3, "MEMORY_READ", renamed, "INLINE");
        memoryService.delete(dad, deleted.id());
        Memory proposal = memories.findById(reverted.id()).orElseThrow();
        proposal.restoreProposal(Instant.now());
        memories.save(proposal);
        // 제목은 암호문이라 SQL 로 고치려면 평문 줄로 바꿔 넣는다
        jdbc.update("UPDATE memory SET title = ?, content = ?, data_key_id = NULL WHERE id = ?", "새 제목", "본문", renamed.id());

        assertThat(service.usesOf(dad, conversation.id()))
            .extracting(MemoryUse::memoryId, MemoryUse::title)
            .containsExactly(tuple(renamed.id(), "새 제목"));
    }


    @Test
    @DisplayName("읽은 호출의 도구 호출 id 를 읽은 순서로 함께 내고, 다른 사용자의 항목은 호출 id 가 있어도 제목째 빠진다")
    void carriesToolCallIdsAndNeverLeaksForeignTitles() {
        Memory fact = memory(dad, MemoryScope.USER, "딸 이름", "딸 이름은 하나다", MemoryRetrieval.SEARCH);
        Memory foreign = memory(kid, MemoryScope.USER, "아이 비밀", "아이 본문", MemoryRetrieval.SEARCH);
        Memory legacy = memory(dad, MemoryScope.USER, "옛 기록", "옛 본문", MemoryRetrieval.SEARCH);
        AgentExecution run = answeredRun(conversation, true);
        read(run, 0, fact, "call-1");
        read(run, 1, foreign, "call-2");
        read(run, 2, fact, "call-3");
        source(run, 3, "MEMORY_READ", legacy, "INLINE");

        assertThat(service.usesOf(dad, conversation.id()))
            .extracting(MemoryUse::memoryId, MemoryUse::title, MemoryUse::toolCallIds)
            .containsExactly(
                tuple(fact.id(), "딸 이름", List.of("call-1", "call-3")),
                tuple(legacy.id(), "옛 기록", List.of()));
    }


    @Test
    @DisplayName("MEMORY_READ 이지만 body_mode 가 INLINE 이 아닌 줄과 memory: 가 아닌 ref 는 건너뛴다")
    void skipsReadRowsThatAreNotInlineOrNotMemoryRefs() {
        Memory read = memory(dad, MemoryScope.USER, "읽은 항목", "읽은 본문", MemoryRetrieval.SEARCH);
        Memory titleOnly = memory(dad, MemoryScope.USER, "제목만", "제목만 본문", MemoryRetrieval.SEARCH);
        Memory omitted = memory(dad, MemoryScope.USER, "빠진 읽기", "빠진 본문", MemoryRetrieval.SEARCH);
        AgentExecution run = answeredRun(conversation, true);
        source(run, 0, "MEMORY_READ", titleOnly, "TITLE_ONLY");
        source(run, 1, "MEMORY_READ", omitted, "OMITTED");
        sourceRef(run, 2, "MEMORY_READ", "connector:" + read.id(), "INLINE");
        sourceRef(run, 3, "MEMORY_READ", "memory:x", "INLINE");
        sourceRef(run, 4, "MEMORY_READ", "memory:", "INLINE");
        source(run, 5, "MEMORY_READ", read, "INLINE");

        assertThat(service.usesOf(dad, conversation.id()))
            .extracting(MemoryUse::memoryId)
            .containsExactly(read.id());
    }


    @Test
    @DisplayName("답 메시지가 없는 대화는 빈 목록이고 답이 없는 실행과 다른 대화의 답은 넣지 않는다")
    void returnsEmptyWithoutAnswersAndIgnoresOtherConversations() {
        Memory fact = memory(dad, MemoryScope.USER, "딸 이름", "딸 이름은 하나다", MemoryRetrieval.SEARCH);
        AgentExecution unanswered = answeredRun(conversation, false);
        source(unanswered, 0, "MEMORY_READ", fact, "INLINE");
        Conversation other = newConversation(dad);
        AgentExecution otherRun = answeredRun(other, true);
        source(otherRun, 0, "MEMORY_READ", fact, "INLINE");

        assertThat(service.usesOf(dad, conversation.id())).isEmpty();
        assertThat(service.usesOf(dad, newConversation(dad).id())).isEmpty();
    }


    @Test
    @DisplayName("실행 번호로 좁히면 그 대화 답의 실행 가운데 물은 것만 나오고 다른 대화의 실행 번호는 빠진다")
    void narrowsToAskedExecutionsOfThisConversation() {
        Memory fact = memory(dad, MemoryScope.USER, "딸 이름", "딸 이름은 하나다", MemoryRetrieval.SEARCH);
        AgentExecution asked = answeredRun(conversation, true);
        source(asked, 0, "MEMORY_READ", fact, "INLINE");
        AgentExecution notAsked = answeredRun(conversation, true);
        source(notAsked, 0, "MEMORY_READ", fact, "INLINE");
        AgentExecution otherRun = answeredRun(newConversation(dad), true);
        source(otherRun, 0, "MEMORY_READ", fact, "INLINE");

        assertThat(service.usesOf(dad, conversation.id(), List.of(asked.id(), otherRun.id())))
            .extracting(MemoryUse::executionId)
            .containsExactly(asked.id());
        assertThat(service.usesOf(dad, conversation.id(), List.of())).isEmpty();
    }


    @Test
    @DisplayName("읽은 항목은 지금 작업 지식으로 옮겨졌거나 항상 싣는 항목이면 빠진다")
    void dropsReadItemsTheAgentCannotReadNow() {
        Memory moved = memory(dad, "career", MemoryRetrieval.SEARCH, "옮긴 기억");
        jdbc.update("UPDATE memory SET collection = 'task-knowledge' WHERE id = ?", moved.id());
        Memory always = memory(dad, "core", MemoryRetrieval.ALWAYS, "항상");
        Memory readable = memory(dad, "core", MemoryRetrieval.SEARCH, "읽힘");
        AgentExecution run = answeredRun(conversation, true);
        List<Memory> reads = List.of(moved, always, readable);
        for (int position = 0; position < reads.size(); position++) {
            source(run, position, "MEMORY_READ", reads.get(position), "INLINE");
        }

        assertThat(service.usesOf(dad, conversation.id()))
            .extracting(MemoryUse::memoryId, MemoryUse::title)
            .containsExactly(tuple(readable.id(), "읽힘"));
    }


    @Test
    @DisplayName("에이전트가 없는 실행은 읽은 항목을 내지 않는다")
    void agentlessRunDropsReads() {
        Memory read = memory(dad, MemoryScope.USER, "읽은 항목", "읽은 본문", MemoryRetrieval.SEARCH);
        AgentExecution run = answeredRun(conversation, true, false);
        source(run, 0, "MEMORY_READ", read, "INLINE");

        assertThat(service.usesOf(dad, conversation.id())).isEmpty();
    }


    private Conversation newConversation(CurrentUser owner) {
        Conversation saved = conversations.save(Conversation.startedBy(owner.id(), "참고한 기억 검사", null, Instant.now()));
        conversationIds.add(saved.id());
        return saved;
    }


    private Memory memory(
        CurrentUser owner, MemoryScope scope, String title, String content, MemoryRetrieval retrieval) {
        return memory(owner, scope, "core", title, content, retrieval);
    }


    private Memory memory(
        CurrentUser owner,
        String collection,
        MemoryRetrieval retrieval,
        String title) {
        return memory(owner, MemoryScope.USER, collection, title, title + " 본문", retrieval);
    }


    private Memory memory(
        CurrentUser owner,
        MemoryScope scope,
        String collection,
        String title,
        String content,
        MemoryRetrieval retrieval) {
        Memory saved = memoryService.create(owner, scope, title, content, collection, retrieval);
        createdMemoryIds.add(saved.id());
        return saved;
    }


    private AgentExecution answeredRun(Conversation target, boolean answered) {
        return answeredRun(target, answered, true);
    }


    /** 그 대화에서 도는 실행을 만들고, 답 메시지를 남긴다. 에이전트가 없는 실행이면 {@code withAgent} 가 거짓이다. */
    private AgentExecution answeredRun(Conversation target, boolean answered, boolean withAgent) {
        String root = "fos-" + UUID.randomUUID();
        AgentExecution run = withAgent
            ? McpCallSigner.running(executions, agents, target.userId(), target.id(), PROFILE, root)
            : McpCallSigner.running(executions, target.userId(), target.id(), PROFILE, root);
        if (answered) {
            messages.save(ChatMessage.fromAssistant(target.id(), "답", run.id(), Instant.now()));
        }
        return run;
    }


    private void source(AgentExecution run, int position, String source, Memory memory, String bodyMode) {
        sourceRef(run, position, source, "memory:" + memory.id(), bodyMode);
    }


    /** memory_read 처리가 남기는 줄처럼 도구 호출 id 를 단 줄이다. */
    private void read(AgentExecution run, int position, Memory memory, String toolCallId) {
        contextSources.save(ExecutionContextSource.read(
            run.id(), position, "MEMORY_READ", "memory:" + memory.id(), "INLINE", "UNKNOWN", toolCallId));
    }


    private void sourceRef(AgentExecution run, int position, String source, String ref, String bodyMode) {
        contextSources.save(
            ExecutionContextSource.of(run.id(), position, source, ref, bodyMode, "FRESH"));
    }
}
