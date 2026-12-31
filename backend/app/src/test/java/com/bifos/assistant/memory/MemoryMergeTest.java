package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryRemainder;
import com.bifos.assistant.memory.application.dto.UndoableMerge;
import com.bifos.assistant.memory.application.dto.MemoryCaptureChanges;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.application.dto.MemoryRememberResult;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 합치기({@code replaces})가 옛 문서를 지우기 대기로 두고, 되돌리기 시간 안에는 되돌리며, 시간이 끝나면 옛 문서와 이력의 값을 지우고 다른 문서의 연결을 새 문서로
 * 고치는지 확인한다(docs/features/memory/memory-capture-rules/design.md 의 「합치기(PR2)」, 스펙 REQ8).
 */
@BackendIntegrationTest
class MemoryMergeTest {

    private static final CurrentUser DAD = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final String AGENT_CODE = "memory-merge-test";
    private static final Instant NOW = Instant.parse("2026-12-07T03:00:00Z");
    private static final MemoryAccess ACCESS = MemoryAccess.of(Set.of("core", MemoryCollection.KNOWLEDGE.key()));
    private static final MemoryAccess WIDE = MemoryAccess.of(Set.of("core", "health", MemoryCollection.KNOWLEDGE.key()));
    private static final AtomicLong EXECUTIONS = new AtomicLong(980_000L);

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    MemoryForgetting forgetting;

    @Autowired
    MemoryService memoryService;

    @Autowired
    MemoryMerges merges;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryRevisionRepository revisions;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentRepository agents;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    private Long conversationId;


    @BeforeEach
    void setUp() {
        captures.deleteAll();
        revisions.deleteAll();
        memories.deleteAll();
        clock.set(NOW);
        Long agentId = agents.findByCode(AGENT_CODE).orElseGet(() -> agents.save(Agent.of(
            AGENT_CODE, "합치기 검사", AGENT_CODE, "http://runtime.test/p/" + AGENT_CODE,
            CostMode.API, CredentialScope.DEDICATED, null))).id();
        conversationId = conversations.save(Conversation.startedBy(DAD.id(), "합치기", agentId, NOW.minusSeconds(600))).id();
    }


    @Test
    @DisplayName("기억 둘을 합치면 옛 둘이 지우기 대기가 되어 목록과 조립에서 빠지고, 되돌리면 옛 둘이 돌아오고 새 기억은 남지 않는다")
    void mergeThenUndo() {
        Long first = remember("아침 산책", "아침마다 공원을 걷는다", Kind.EXTERNAL);
        Long second = remember("저녁 산책", "저녁에도 가끔 걷는다");

        MemoryRememberResult merged = merge("산책 습관", "아침마다 걷고 저녁에도 가끔 걷는다", first, second);

        assertThat(merged.replaced()).containsExactly(first, second);
        assertThat(status(first)).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(status(second)).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(memories.findById(merged.memoryId()).orElseThrow().provenance().marks()).extracting(Mark::kind).containsExactly(Kind.EXTERNAL);
        assertThat(memoryService.readableBy(DAD)).extracting(Memory::id).containsExactly(merged.memoryId());
        assertThat(instructions()).contains("산책 습관").doesNotContain("아침 산책", "저녁 산책");

        captureService.undo(DAD, mergeCapture(merged.memoryId()).id());

        assertThat(status(first)).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(status(second)).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(memories.findById(merged.memoryId())).isEmpty();
        assertThat(instructions()).contains("아침 산책", "저녁 산책").doesNotContain("산책 습관");
    }


    @Test
    @DisplayName("옛 기억 셋을 합치면 두 번째 이후 옛 기억에만 있던 출처 표시도 새 기억에 남는다")
    void mergeKeepsMarksOfEveryOldMemory() {
        Long plain = remember("아침 산책", "아침마다 걷는다");
        Long external = remember("저녁 산책", "저녁에도 걷는다", Kind.EXTERNAL);
        Long unattended = remember("주말 산책", "주말에는 오래 걷는다", Kind.UNATTENDED);

        MemoryRememberResult merged = merge("산책 습관", "아침, 저녁, 주말에 걷는다", plain, external, unattended);

        assertThat(merged.replaced()).containsExactly(plain, external, unattended);
        assertThat(memories.findById(merged.memoryId()).orElseThrow().provenance().marks()).extracting(Mark::kind)
            .contains(Kind.EXTERNAL, Kind.UNATTENDED);
    }


    @Test
    @DisplayName("합친 뒤 같은 대화에 메시지를 몇 번 보내도 24시간 안이면 확정하지 않고, 되돌리면 옛 문서 둘이 본문과 key 까지 돌아온다")
    void messagesDoNotEndUndo() {
        Long first = knowledgeWrite("interview", "면접 날짜", "면접은 12월 10일", List.of()).memoryId();
        Long second = knowledgeWrite("interview-place", "면접 장소", "본사 3층", List.of()).memoryId();
        Long merged = knowledgeWrite("interview", "면접 일정", "면접은 12월 10일, 본사 3층", List.of(first, second)).memoryId();
        for (int hour = 1; hour <= 3; hour++) {
            messages.save(ChatMessage.fromUser(conversationId, DAD.id(), "다음 질문", NOW.plus(Duration.ofHours(hour))));
        }
        clock.set(NOW.plus(Duration.ofHours(23)));
        forgetting.settleExpired();

        captureService.undo(DAD, mergeCapture(merged).id());

        assertThat(List.of(status(first), status(second))).containsOnly(MemoryStatus.ACCEPTED);
        assertThat(List.of(key(first), key(second))).containsExactly("interview", "interview-place");
        assertThat(memories.findById(first).orElseThrow().content()).isEqualTo("면접은 12월 10일");
        assertThat(memories.findById(second).orElseThrow().content()).isEqualTo("본사 3층");
        assertThat(memories.findById(merged)).isEmpty();
    }


    @Test
    @DisplayName("합치기 대기 중인 옛 문서의 key 를 새 지식 문서가 쓰려 하면 옛 문서를 확정하지 않고 다른 key 를 쓰게 답한다")
    void reusingOldKeyKeepsMergeUndoable() {
        Long old = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long merged = knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(old)).memoryId();

        assertThat(knowledgeWrite("trip-a", "제주 여행", "제주 여행 계획", List.of()).outcome()).isEqualTo(Outcome.KEY_FORGOTTEN);
        captureService.undo(DAD, mergeCapture(merged).id());

        assertThat(memories.findById(old).orElseThrow().content()).isEqualTo("부산 여행");
        assertThat(key(old)).isEqualTo("trip-a");
    }


    @Test
    @DisplayName("목록의 merge 칸은 되돌릴 수 있는 합치기로 만든 새 기억에만 기록 번호, 합친 수, 24시간 뒤 마감을 내고, 메시지가 와도 그대로이며 시간이 지나면 비운다")
    void listShowsUndoableMerge() {
        Long first = remember("아침 산책", "아침마다 걷는다");
        Long second = remember("저녁 산책", "저녁에도 걷는다");
        Long plain = remember("좋아하는 과일", "사과");
        MemoryRememberResult merged = merge("산책 습관", "아침과 저녁에 걷는다", first, second);
        MemoryCapture capture = mergeCapture(merged.memoryId());

        Map<Long, UndoableMerge> open = merges.undoableMergesOf(DAD, memoryService.readableBy(DAD));

        assertThat(open).containsOnlyKeys(merged.memoryId());
        assertThat(open.get(merged.memoryId())).isEqualTo(new UndoableMerge(capture.id(), 2, capture.createdAt().plus(Duration.ofHours(24))));
        assertThat(merges.replacedKeysOf(DAD)).containsOnlyKeys(merged.memoryId());
        assertThat(merges.replacedKeysOf(DAD).get(merged.memoryId())).containsExactlyInAnyOrder(key(first), key(second));
        assertThat(open).doesNotContainKey(plain);

        messages.save(ChatMessage.fromUser(conversationId, DAD.id(), "다음 질문", NOW.plusSeconds(60)));
        assertThat(merges.undoableMergesOf(DAD, memoryService.readableBy(DAD))).containsOnlyKeys(merged.memoryId());
        clock.set(NOW.plus(Duration.ofHours(24)));
        assertThat(merges.undoableMergesOf(DAD, memoryService.readableBy(DAD))).isEmpty();
    }


    @Test
    @DisplayName("24시간이 지나면 시간 정리가 옛 기억을 지우고, 다른 문서 본문의 [[옛 key]] 를 새 기억의 key 로 고친다")
    void expiryErasesAndRelinks() {
        Long old = remember("커피 취향", "아침에는 라떼를 마신다");
        String oldKey = memories.findById(old).orElseThrow().documentKey();
        Long linking = knowledgeWrite("morning", "아침 습관", "아침에 [[" + oldKey + "]] 를 참고한다", List.of()).memoryId();
        MemoryRememberResult merged = merge("음료 취향", "아침에는 라떼, 오후에는 차를 마신다", old);
        String newKey = memories.findById(merged.memoryId()).orElseThrow().documentKey();

        clock.set(NOW.plus(Duration.ofHours(25)));
        forgetting.settleExpired();

        assertThat(memories.findById(old)).isEmpty();
        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("아침에 [[" + newKey + "]] 를 참고한다");
        assertThatThrownBy(() -> captureService.undo(DAD, mergeCapture(merged.memoryId()).id()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_REVISION_CONFLICT));
    }


    @Test
    @DisplayName("A 를 B 로, B 를 다른 대화에서 C 로 합친 뒤 B 가 먼저 확정되면 다른 문서의 [[A]] 도 C 로 고쳐지고 A 확정 뒤에도 끊기지 않는다")
    void chainedMergeRelinksToFinalDocument() {
        Long first = remember("커피 취향", "아침에는 라떼를 마신다");
        String firstKey = memories.findById(first).orElseThrow().documentKey();
        Long linking = knowledgeWrite("morning", "아침 습관", "아침에 [[" + firstKey + "]] 를 참고한다", List.of()).memoryId();
        Long middle = merge("음료 취향", "아침에는 라떼를 마신다", first).memoryId();
        Long otherConversation = conversations.save(Conversation.startedBy(DAD.id(), "다른 합치기", agents.findByCode(AGENT_CODE)
            .orElseThrow().id(), NOW.minusSeconds(300))).id();
        Long last = captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            "음료 습관", "아침에는 라떼, 오후에는 차를 마신다", null, null, null, EXECUTIONS.incrementAndGet(), otherConversation, false,
            List.of(middle), List.of())).memoryId();
        String lastKey = memories.findById(last).orElseThrow().documentKey();

        forgetting.settle(middle);

        assertThat(memories.findById(middle)).isEmpty();
        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("아침에 [[" + lastKey + "]] 를 참고한다");
        clock.set(NOW.plus(Duration.ofHours(25)));
        forgetting.settleExpired();
        assertThat(memories.findById(first)).isEmpty();
        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("아침에 [[" + lastKey + "]] 를 참고한다");
    }


    @Test
    @DisplayName("지식 문서 A 를 B 로, B 를 다른 대화에서 B 의 key 를 넘겨받는 C 로 합친 뒤 A 가 먼저 확정되면 [[A]] 를 C 의 key 로 고친다")
    void chainedMergeFollowsHandedOverKey() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long linking = knowledgeWrite("plans", "계획", "[[trip-a]] 를 본다", List.of()).memoryId();
        Long middle = knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first)).memoryId();
        Long otherConversation = conversations.save(Conversation.startedBy(DAD.id(), "다른 합치기", agents.findByCode(AGENT_CODE)
            .orElseThrow().id(), NOW.minusSeconds(300))).id();
        Long last = knowledge.write(DAD, new KnowledgeWriteRequest(
            "trip-b", "여행 정리", "부산 여행 2박 3일", null, EXECUTIONS.incrementAndGet(), otherConversation, false, List.of(), null, List.of(middle)))
            .memoryId();
        assertThat(memories.findById(last).orElseThrow().documentKey()).isEqualTo("trip-b");

        forgetting.settle(first);

        assertThat(memories.findById(first)).isEmpty();
        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[trip-b]] 를 본다");
    }


    @Test
    @DisplayName("A 를 B 로, B 를 C 로, C 를 D 로 서로 다른 대화에서 합친 뒤 C 가 먼저 확정되면 [[A]] 와 [[B]] 모두 D 의 key 로 고친다")
    void threeStepChainRelinksEveryEarlierKey() {
        Long first = remember("커피 취향", "아침에는 라떼를 마신다");
        String firstKey = memories.findById(first).orElseThrow().documentKey();
        Long second = merge("음료 취향", "아침에는 라떼", first).memoryId();
        String secondKey = memories.findById(second).orElseThrow().documentKey();
        Long linking = knowledgeWrite("morning", "아침 습관", "[[" + firstKey + "]] 와 [[" + secondKey + "]] 를 본다", List.of()).memoryId();
        Long third = rememberIn(newConversation(), "음료 습관", "아침에는 라떼, 오후에는 차", second);
        Long thirdConversation = newConversation();
        Long last = rememberIn(thirdConversation, "음료 정리", "아침 라떼, 오후 차, 저녁 물", third);
        String lastKey = memories.findById(last).orElseThrow().documentKey();

        forgetting.settle(third);

        assertThat(memories.findById(third)).isEmpty();
        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[" + lastKey + "]] 와 [[" + lastKey + "]] 를 본다");
    }


    private Long newConversation() {
        return conversations.save(Conversation.startedBy(DAD.id(), "다른 합치기", agents.findByCode(AGENT_CODE).orElseThrow().id(), NOW.minusSeconds(300)))
            .id();
    }


    private Long rememberIn(Long conversation, String title, String content, Long replaced) {
        return captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            title, content, null, null, null, EXECUTIONS.incrementAndGet(), conversation, false, List.of(replaced), List.of())).memoryId();
    }


    @Test
    @DisplayName("A 를 B 로, B 를 다른 대화에서 다른 key 의 C 로 합친 뒤 A 가 확정되면 [[A]] 는 B 로 옮겨, 그 뒤 B 에서 C 로의 합치기를 되돌려도 끊기지 않는다")
    void relinkSurvivesUndoOfLaterMerge() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long linking = knowledgeWrite("plans", "계획", "[[trip-a]] 를 본다", List.of()).memoryId();
        Long middle = knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first)).memoryId();
        Long otherConversation = newConversation();
        Long last = knowledge.write(DAD, new KnowledgeWriteRequest(
            "trip-c", "여행 정리", "부산 여행 2박 3일", null, EXECUTIONS.incrementAndGet(), otherConversation, false, List.of(), null, List.of(middle)))
            .memoryId();

        forgetting.settle(first);
        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[trip-b]] 를 본다");

        captureService.undo(DAD, mergeCapture(last).id());

        assertThat(memories.findById(middle).orElseThrow().status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(memories.findById(middle).orElseThrow().documentKey()).isEqualTo("trip-b");
        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[trip-b]] 를 본다");
    }


    @Test
    @DisplayName("[[A]] 를 담은 X 를 다른 대화에서 Y 로 합친 뒤 A 를 B 로 합쳐 확정하면, 대기 중인 X 의 링크도 B 로 고쳐 X 를 되돌렸을 때 끊기지 않는다")
    void relinksPendingDocumentRestoredByUndo() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long linking = knowledgeWrite("plans", "계획", "[[trip-a]] 를 본다", List.of()).memoryId();
        Long otherConversation = newConversation();
        Long merged = knowledge.write(DAD, new KnowledgeWriteRequest(
            "plans-all", "계획 모음", "계획을 모았다", null, EXECUTIONS.incrementAndGet(), otherConversation, false, List.of(), null, List.of(linking)))
            .memoryId();
        knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first));

        forgetting.settle(first);
        assertThat(memories.findById(first)).isEmpty();

        captureService.undo(DAD, mergeCapture(merged).id());

        Memory restored = memories.findById(linking).orElseThrow();
        assertThat(restored.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(restored.content()).isEqualTo("[[trip-b]] 를 본다");
        assertThat(revisions.findByIdMemoryIdOrderByIdRevisionAsc(linking)).allSatisfy(revision -> assertThat(revision.erasedAt()).isNull());
    }


    @Test
    @DisplayName("고치기로 [[A]] 를 뺀 X 를 A 의 합치기가 확정된 뒤 되돌리면, 돌아온 본문의 [[A]] 를 합친 문서의 key 로 잇는다")
    void undoneUpdateFollowsMergedKey() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long linking = remember("계획", "[[trip-a]] 와 [[no-such]] 를 본다");
        Long update = updateWithoutLink(linking);
        Long merged = knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first)).memoryId();
        clock.set(NOW.plus(Duration.ofHours(25)));
        forgetting.settleExpired();
        assertThat(memories.findById(first)).isEmpty();

        captureService.undo(DAD, update);

        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[trip-b]] 와 [[no-such]] 를 본다");
        assertThat(key(merged)).isEqualTo("trip-b");
        // 지운 옛 문서의 버전에는 key 원문이 남지 않는다
        assertThat(revisions.findByIdMemoryIdOrderByIdRevisionAsc(first)).allSatisfy(revision -> {
            assertThat(revision.documentKey()).isNull();
            assertThat(Objects.toString(revision.reason(), "")).doesNotContain("trip-a");
        });
    }


    @Test
    @DisplayName("A 를 B 로 합쳐 확정하고 그 뒤 B 를 C 로 합쳐 확정한 다음 X 의 고치기를 되돌리면 [[A]] 를 C 의 key 로 잇는다")
    void undoneUpdateFollowsSettledChain() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long linking = remember("계획", "[[trip-a]] 를 본다");
        Long update = updateWithoutLink(linking);
        Long middle = knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first)).memoryId();
        clock.set(NOW.plus(Duration.ofHours(25)));
        forgetting.settleExpired();
        knowledgeWrite("trip-c", "여행 정리", "부산 여행 2박 3일", List.of(middle));
        clock.set(NOW.plus(Duration.ofHours(50)));
        forgetting.settleExpired();
        assertThat(memories.findById(middle)).isEmpty();

        captureService.undo(DAD, update);

        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[trip-c]] 를 본다");
    }


    @Test
    @DisplayName("합치기가 확정된 뒤 다른 문서가 옛 key 를 다시 쓰면, 되돌린 본문의 [[옛 key]] 는 그 문서를 가리키게 그대로 둔다")
    void undoneUpdateKeepsReusedKey() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long linking = remember("계획", "[[trip-a]] 를 본다");
        Long update = updateWithoutLink(linking);
        knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first));
        clock.set(NOW.plus(Duration.ofHours(25)));
        forgetting.settleExpired();
        knowledgeWrite("trip-a", "제주 여행", "제주 여행 계획", List.of());

        captureService.undo(DAD, update);

        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[trip-a]] 를 본다");
    }


    @Test
    @DisplayName("X 를 출처별로 지운 사이 A 의 합치기가 확정되면, 지우기를 되돌린 X 의 [[A]] 를 합친 문서의 key 로 잇는다")
    void undoneForgetFollowsMergedKey() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long linking = remember("계획", "[[trip-a]] 를 본다", Kind.EXTERNAL);
        knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first));
        assertThat(forgetting.forgetByProvenance(DAD, Kind.EXTERNAL)).containsExactly(linking);
        clock.set(NOW.plusSeconds(120));
        forgetting.settle(first);
        assertThat(memories.findById(first)).isEmpty();

        assertThat(forgetting.undoByProvenance(DAD, List.of(linking))).containsExactly(linking);

        Memory restored = memories.findById(linking).orElseThrow();
        assertThat(restored.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(restored.content()).isEqualTo("[[trip-b]] 를 본다");
        assertThat(revisions.findByIdMemoryIdOrderByIdRevisionAsc(linking)).allSatisfy(revision -> assertThat(revision.erasedAt()).isNull());
    }


    @Test
    @DisplayName("X 에서 [[A]] 가 든 부분을 대화에서 지운 뒤 A 의 합치기가 확정되면, 지우기를 되돌린 본문의 [[A]] 를 합친 문서의 key 로 잇는다")
    void undonePartialForgetFollowsMergedKey() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long linking = remember("계획", "짐을 싼다. [[trip-a]] 를 본다");
        knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first));
        Long other = newConversation();
        forgetting.forget(DAD, ACCESS, linking, new MemoryRemainder(null, "짐을 싼다", null), EXECUTIONS.incrementAndGet(), other, false);
        clock.set(NOW.plusSeconds(120));
        forgetting.settle(first);
        assertThat(memories.findById(first)).isEmpty();

        captureService.undo(DAD, captures.findByMemoryIdAndKindAndUndoneAtIsNull(linking, MemoryCaptureKind.FORGOTTEN_PART).getFirst().id());

        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("짐을 싼다. [[trip-b]] 를 본다");
    }


    @Test
    @DisplayName("합치기가 확정된 뒤 옛 key 를 다시 쓴 새 문서와 그 문서를 연결한 X 를 출처별로 함께 지웠다가 되돌리면, X 의 [[옛 key]] 를 새 문서를 가리키게 그대로 둔다")
    void undoneForgetKeepsLinkToReusedKeyDocument() {
        Long linking = remember("계획", "연결 없는 계획", Kind.EXTERNAL);
        settleTripAIntoTripB();
        Long reused = knowledge.write(DAD, new KnowledgeWriteRequest(
            "trip-a", "제주 여행", "제주 여행 계획", null, EXECUTIONS.incrementAndGet(), conversationId, true,
            List.of(new Mark(Kind.EXTERNAL, conversationId, EXECUTIONS.get(), NOW)), null, List.of())).memoryId();
        captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            "계획", "[[trip-a]] 를 본다", null, null, linking, EXECUTIONS.incrementAndGet(), conversationId, false, List.of(), List.of()));
        // X 의 번호가 더 작아 새 문서가 아직 지우기 대기일 때 먼저 복원된다
        assertThat(linking).isLessThan(reused);
        clock.set(NOW.plus(Duration.ofHours(27)));
        assertThat(forgetting.forgetByProvenance(DAD, Kind.EXTERNAL)).containsExactly(linking, reused);

        assertThat(forgetting.undoByProvenance(DAD, List.of(linking, reused))).containsExactly(linking, reused);

        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[trip-a]] 를 본다");
        assertThat(key(reused)).isEqualTo("trip-a");
    }


    @Test
    @DisplayName("합치기가 확정된 뒤 옛 key 를 다시 쓴 새 문서를 화면에서 지우고 X 의 고치기를 되돌리면, X 의 [[옛 key]] 를 앞서 합친 문서로 바꾸지 않는다")
    void undoneUpdateKeepsLinkToDeletedReusedKeyDocument() {
        settleTripAIntoTripB();
        Long reused = knowledgeWrite("trip-a", "제주 여행", "제주 여행 계획", List.of()).memoryId();
        Long linking = remember("계획", "[[trip-a]] 를 본다");
        clock.set(NOW.plus(Duration.ofHours(27)));
        Long update = updateWithoutLink(linking);
        memoryService.delete(DAD, reused);

        captureService.undo(DAD, update);

        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[trip-a]] 를 본다");
    }


    @Test
    @DisplayName("옛 key 를 다시 쓴 새 문서까지 다른 문서에 합쳐 확정됐으면, 그 전에 고친 X 를 되돌릴 때 [[옛 key]] 를 X 가 가리키던 처음 문서의 합친 문서로 잇는다")
    void undoneUpdateFollowsFirstMergeAfterContent() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long linking = remember("계획", "[[trip-a]] 를 본다");
        Long update = updateWithoutLink(linking);
        knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first));
        clock.set(NOW.plus(Duration.ofHours(25)));
        forgetting.settleExpired();
        Long reused = knowledgeWrite("trip-a", "제주 여행", "제주 여행 계획", List.of()).memoryId();
        knowledgeWrite("trip-c", "제주 여행 정리", "제주 여행 3박", List.of(reused));
        clock.set(NOW.plus(Duration.ofHours(50)));
        forgetting.settleExpired();
        assertThat(memories.findById(reused)).isEmpty();

        captureService.undo(DAD, update);

        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[trip-b]] 를 본다");
    }


    /** key 가 trip-a 인 문서를 trip-b 로 합쳐 확정하고, 확정보다 한 시간 뒤로 시계를 옮긴다. */
    private void settleTripAIntoTripB() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first));
        clock.set(NOW.plus(Duration.ofHours(25)));
        forgetting.settleExpired();
        assertThat(memories.findById(first)).isEmpty();
        clock.set(NOW.plus(Duration.ofHours(26)));
    }


    /** 본문에서 연결을 빼는 고치기를 남기고 그 기록 번호를 낸다. */
    private Long updateWithoutLink(Long memoryId) {
        captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            "계획", "연결 없는 계획", null, null, memoryId, EXECUTIONS.incrementAndGet(), conversationId, false, List.of(), List.of()));
        return captures.findByMemoryIdAndKindAndUndoneAtIsNull(memoryId, MemoryCaptureKind.UPDATED).getFirst().id();
    }


    @Test
    @DisplayName("합친 문서를 화면에서 지우거나 대화에서 지우면 그 합치기의 옛 문서도 함께 지워져 돌아오지 않는다")
    void deletingMergedErasesOld() {
        Long screenOld = remember("옛 운동", "수영을 배운다");
        MemoryRememberResult screenMerged = merge("운동", "수영과 요가를 한다", screenOld);
        Long chatOld = remember("옛 독서", "소설을 읽는다");
        MemoryRememberResult chatMerged = merge("독서", "소설과 시를 읽는다", chatOld);

        memoryService.delete(DAD, screenMerged.memoryId());
        forgetting.forget(DAD, ACCESS, chatMerged.memoryId(), null, EXECUTIONS.incrementAndGet(), conversationId, false);

        assertThat(memories.findById(screenOld)).isEmpty();
        assertThat(memories.findById(chatOld)).isEmpty();
        assertThat(status(chatMerged.memoryId())).isEqualTo(MemoryStatus.FORGOTTEN);
    }


    @Test
    @DisplayName("A 를 B 로, B 를 C 로 합친 뒤 C 를 화면이나 대화에서 지우거나 대화에서 일부만 지우면 A 와 B 의 줄과 이력 값이 모두 지워진다")
    void deletingTwiceMergedErasesEveryStep() {
        for (String way : List.of("screen", "chat", "part")) {
            Long first = knowledgeWrite(way + "-a", way + " 메모", "수영을 배운다", List.of()).memoryId();
            Long middle = knowledgeWrite(way + "-b", way + " 정리", "수영과 요가", List.of(first)).memoryId();
            Long last = knowledgeWrite(way + "-c", way + " 모음", "수영과 요가. 주말에 쉰다", List.of(middle)).memoryId();

            if ("screen".equals(way)) {
                memoryService.delete(DAD, last);
            } else {
                MemoryRemainder remaining = "part".equals(way) ? new MemoryRemainder(null, "주말에 쉰다", null) : null;
                forgetting.forget(DAD, ACCESS, last, remaining, EXECUTIONS.incrementAndGet(), conversationId, false);
            }

            assertThat(memories.findAllById(List.of(first, middle))).as(way).isEmpty();
            for (Long id : List.of(first, middle)) {
                assertThat(revisions.findByIdMemoryIdOrderByIdRevisionAsc(id)).as(way).isNotEmpty()
                    .allSatisfy(revision -> assertThat(revision.blanked()).isTrue());
            }
        }
    }


    @Test
    @DisplayName("A 를 B 로, B 를 C 로 합친 뒤 C 를 되돌리면 돌아온 B 의 합치기도 이어서 되돌린다. B 를 고쳤으면 merge 칸이 없고 되돌리지 못한다")
    void undoesTwoMergesInARow() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long middle = knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first)).memoryId();
        Long last = knowledgeWrite("trip-c", "여행 정리", "부산 여행 2박 3일", List.of(middle)).memoryId();

        captureService.undo(DAD, mergeCapture(last).id());
        assertThat(merges.undoableMergesOf(DAD, memoryService.readableBy(DAD))).containsOnlyKeys(middle);
        captureService.undo(DAD, mergeCapture(middle).id());

        assertThat(memories.findById(middle)).isEmpty();
        assertThat(memories.findById(first).orElseThrow().content()).isEqualTo("부산 여행");
        assertThat(key(first)).isEqualTo("trip-a");

        Long merged = remember("계획", "짐을 싼다");
        MemoryRememberResult edited = merge("계획 정리", "짐을 싸고 표를 산다", merged);
        captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            "계획 정리", "표를 샀다", null, null, edited.memoryId(), EXECUTIONS.incrementAndGet(), conversationId, false, List.of(), List.of()));
        assertThat(merges.undoableMergesOf(DAD, memoryService.readableBy(DAD))).isEmpty();
        assertThat(captureService.capturesOf(DAD, conversationId)).filteredOn(row -> row.capture().id().equals(mergeCapture(edited.memoryId()).id()))
            .singleElement().satisfies(row -> assertThat(row.undoable()).as("답 아래 단추").isFalse());
        assertThatThrownBy(() -> captureService.undo(DAD, mergeCapture(edited.memoryId()).id())).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("다른 영역의 합치기 대기 문서가 가진 key 로 새 문서를 쓰려 하면 도구는 다른 key 를 쓰게 답하고 화면은 거절하며, 되돌리면 그 문서가 key 와 함께 돌아온다")
    void refusesMergedKeyOfAnotherArea() {
        Long old = knowledgeWrite("ankle", "발목 메모", "점프는 피한다", List.of()).memoryId();
        Long merged = knowledgeWrite("ankle-all", "발목", "점프는 피하고 걷는다", List.of(old)).memoryId();

        assertThat(healthDoc("ankle", "왼쪽 발목", "반깁스 중", List.of()).outcome()).isEqualTo(Outcome.KEY_FORGOTTEN);
        assertThatThrownBy(() -> memoryService.createDocument(DAD, "core", "ankle", "왼쪽 발목", "반깁스 중"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_DOCUMENT_EXISTS));
        captureService.undo(DAD, mergeCapture(merged).id());

        assertThat(memories.findUserDocumentIdsByKey(DAD.id(), "ankle")).containsExactly(old);
    }


    @Test
    @DisplayName("대화에서 지운 다른 영역의 key 는 복구 시간 동안 예약되며 정리한 뒤 다시 쓸 수 있다")
    void reservesForgottenKeyOfAnotherArea() {
        Long old = knowledgeWrite("ankle", "발목 메모", "점프는 피한다", List.of()).memoryId();
        forgetting.forget(DAD, ACCESS, old, null, EXECUTIONS.incrementAndGet(), conversationId, false);
        assertThat(healthDoc("ankle", "왼쪽 발목", "반깁스 중", List.of()).outcome()).isEqualTo(Outcome.KEY_FORGOTTEN);
        assertThatThrownBy(() -> memoryService.createDocument(DAD, "core", "ankle", "합성 제목", "합성 본문"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_DOCUMENT_EXISTS));
        clock.advance(Duration.ofHours(25));
        forgetting.settleExpired();
        assertThat(healthDoc("ankle", "왼쪽 발목", "반깁스 중", List.of()).outcome()).isEqualTo(Outcome.CREATED);
    }


    @Test
    @DisplayName("knowledge_write 의 replaces 가 같은 key 의 옛 문서를 합치면 새 문서가 key 를 넘겨받고, 되돌리면 옛 문서가 key 와 함께 돌아온다")
    void knowledgeMergeHandsOverKey() {
        Long old = knowledgeWrite("moving", "이사 준비", "다음 달 15일 이사", List.of()).memoryId();
        Long other = knowledgeWrite("boxes", "이사 짐", "상자 열 개", List.of()).memoryId();

        KnowledgeResult merged = knowledgeWrite("moving", "이사", "다음 달 15일 이사, 상자 열 개", List.of(old, other));

        assertThat(merged.outcome()).isEqualTo(Outcome.CREATED);
        assertThat(merged.replaced()).containsExactly(old, other);
        assertThat(memories.findById(merged.memoryId()).orElseThrow().documentKey()).isEqualTo("moving");
        assertThat(status(old)).isEqualTo(MemoryStatus.FORGOTTEN);

        captureService.undo(DAD, mergeCapture(merged.memoryId()).id());

        assertThat(memories.findById(old).orElseThrow().documentKey()).isEqualTo("moving");
        assertThat(memories.findById(other).orElseThrow().documentKey()).isEqualTo("boxes");
        assertThat(memories.findById(merged.memoryId())).isEmpty();
    }


    @Test
    @DisplayName("지식 collection 을 받지 않는 에이전트의 knowledge_write 는 replaces 로 준 지식 문서를 합치지 못하고 그 문서는 그대로 쓰는 중이다")
    void knowledgeMergeFollowsCallerAccess() {
        Long old = knowledgeWrite("moving", "이사 준비", "다음 달 이사", List.of()).memoryId();

        KnowledgeResult result = knowledge.write(DAD, MemoryAccess.of(Set.of("core")), new KnowledgeWriteRequest(
            "moving-plan", "이사 계획", "다음 달 15일 이사", null, EXECUTIONS.incrementAndGet(), conversationId, false, List.of(), null, List.of(old), "core"), null);

        assertThat(result.replaced()).isEmpty();
        assertThat(result.notReplaced()).containsExactly(old);
        assertThat(status(old)).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("같은 key 를 쓰는데 그 문서를 replaces 에 주지 않으면 지금처럼 같은 key 가 있다고 답한다")
    void sameKeyWithoutReplacesExists() {
        Long old = knowledgeWrite("moving", "이사 준비", "다음 달 15일 이사", List.of()).memoryId();

        KnowledgeResult again = knowledgeWrite("moving", "이사", "새 본문", List.of());

        assertThat(again.outcome()).isEqualTo(Outcome.KEY_EXISTS);
        assertThat(again.memoryId()).isEqualTo(old);
    }


    @Test
    @DisplayName("딸린 기록 묶음 둘을 합치면 새 묶음이 key 를 넘겨받고, 확정한 뒤에도 지출과 일정 문서가 두 옛 묶음을 가리키던 연결이 모두 새 묶음으로 이어진다")
    void linkedRecordsMergeKeepsEveryLink() {
        Long ledger = knowledgeWrite("ticket-ledger", "예매 지출", "19,000원. 근거는 [[linked-record-a]]", List.of()).memoryId();
        Long schedule = knowledgeWrite("ticket-schedule", "예매 일정", "15시 관람. 근거는 [[linked-record-b]]", List.of()).memoryId();
        Long first = knowledgeWrite("linked-record-a", "딸린 기록: 영화", "지출은 [[ticket-ledger]]", List.of()).memoryId();
        Long second = knowledgeWrite("linked-record-b", "딸린 기록: 영화 일정", "일정은 [[ticket-schedule]]", List.of()).memoryId();

        KnowledgeResult merged = knowledgeWrite("linked-record-a", "딸린 기록: 영화 하나", "지출은 [[ticket-ledger]], 일정은 [[ticket-schedule]]",
            List.of(first, second));

        assertThat(merged.outcome()).isEqualTo(Outcome.CREATED);
        assertThat(merged.replaced()).containsExactly(first, second);
        assertThat(key(merged.memoryId())).isEqualTo("linked-record-a");
        assertThat(knowledge.appendixOf(DAD, ACCESS, memories.findById(schedule).orElseThrow())).contains("[[linked-record-b]] 번호 " + merged.memoryId());

        clock.set(NOW.plus(Duration.ofHours(25)));
        forgetting.settleExpired();

        assertThat(memories.findAllById(List.of(first, second))).isEmpty();
        assertThat(memories.findById(ledger).orElseThrow().content()).contains("[[linked-record-a]]");
        assertThat(memories.findById(schedule).orElseThrow().content()).isEqualTo("15시 관람. 근거는 [[linked-record-a]]");
        assertThat(knowledge.appendixOf(DAD, ACCESS, memories.findById(merged.memoryId()).orElseThrow()))
            .contains("[[ticket-ledger]] 번호 " + ledger, "[[ticket-schedule]] 번호 " + schedule);
    }


    @Test
    @DisplayName("딸린 기록 묶음의 합치기를 되돌리면 옛 묶음 둘이 본문과 key 를 그대로 갖고 돌아온다")
    void linkedRecordsMergeUndoes() {
        Long first = knowledgeWrite("linked-record-a", "딸린 기록: 영화", "지출 19,000원", List.of()).memoryId();
        Long second = knowledgeWrite("linked-record-b", "딸린 기록: 영화 일정", "일정 15시", List.of()).memoryId();
        Long merged = knowledgeWrite("linked-record-a", "딸린 기록: 영화 하나", "지출 19,000원, 일정 15시", List.of(first, second)).memoryId();

        captureService.undo(DAD, mergeCapture(merged).id());

        assertThat(List.of(status(first), status(second))).containsOnly(MemoryStatus.ACCEPTED);
        assertThat(List.of(key(first), key(second))).containsExactly("linked-record-a", "linked-record-b");
        assertThat(memories.findById(first).orElseThrow().content()).isEqualTo("지출 19,000원");
        assertThat(memories.findById(second).orElseThrow().content()).isEqualTo("일정 15시");
    }


    @Test
    @DisplayName("받지 않는 collection 의 기억과 이미 대기 중인 기억은 대신하지 못하고 그대로 둔다")
    void skipsIrreplaceable() {
        Long core = remember("핵심 기억", "고양이를 키운다");
        Long health = remember("건강 기억", "무릎이 아프다");
        jdbc.update("UPDATE memory SET collection = 'health' WHERE id = ?", health);
        Long pending = remember("대기 기억", "강아지도 키웠다");
        merge("반려동물", "강아지를 키웠다", pending);

        MemoryRememberResult merged = merge("동물", "고양이를 키운다, 예전엔 강아지", core, health, pending);

        assertThat(merged.replaced()).containsExactly(core);
        assertThat(merged.notReplaced()).containsExactly(health, pending);
        assertThat(status(health)).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("기본 영역 기억과 건강 영역 문서 둘을 건강 영역 새 문서 하나로 합치면 옛 셋이 지우기 대기가 되고 새 문서는 건강 영역에 있다")
    void mergesAcrossAreas() {
        Long exercise = remember("발목을 고려한 운동", "점프 운동은 피한다");
        Long status = healthDoc("ankle-status", "왼쪽 발목 상태", "반깁스 중이다", List.of()).memoryId();
        Long clinics = healthDoc("ankle-clinics", "발목 병원 후보 정리", "정형외과 두 곳", List.of()).memoryId();

        KnowledgeResult merged = healthDoc("left-ankle", "왼쪽 발목", "반깁스 중이다. 점프 운동은 피한다. 정형외과 두 곳", List.of(exercise, status, clinics));

        assertThat(merged.outcome()).isEqualTo(Outcome.CREATED);
        assertThat(merged.replaced()).containsExactly(exercise, status, clinics);
        assertThat(memories.findById(merged.memoryId()).orElseThrow().collection()).isEqualTo("health");
        assertThat(List.of(exercise, status, clinics)).allSatisfy(id -> assertThat(status(id)).isEqualTo(MemoryStatus.FORGOTTEN));
    }


    @Test
    @DisplayName("다른 영역 옛 문서의 key 를 넘겨받아 [[key]] 가 새 문서로 열리고, 되돌리면 옛 문서가 옛 영역과 key 로 돌아온다")
    void handsOverKeyAcrossAreas() {
        Long old = knowledge.write(DAD, WIDE, request("ankle", "발목 운동", "점프는 피한다", List.of(), "core"), null).memoryId();
        Long linking = knowledgeWrite("plans", "계획", "[[ankle]] 를 본다", List.of()).memoryId();

        KnowledgeResult merged = healthDoc("ankle", "왼쪽 발목", "점프는 피한다. 반깁스 중", List.of(old));

        assertThat(memories.findById(merged.memoryId()).orElseThrow().documentKey()).isEqualTo("ankle");
        assertThat(merged.assignedKey()).isNull();
        assertThat(knowledge.appendixOf(DAD, WIDE, memories.findById(linking).orElseThrow())).contains("[[ankle]] 번호 " + merged.memoryId());

        captureService.undo(DAD, mergeCapture(merged.memoryId()).id());

        Memory back = memories.findById(old).orElseThrow();
        assertThat(back.collection()).isEqualTo("core");
        assertThat(back.documentKey()).isEqualTo("ankle");
        assertThat(back.status()).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("배포 전부터 다른 영역 문서도 쓰던 key 는 넘겨받지 않고 꼬리 key 를 받으며, 확정해도 [[key]] 를 바꾸지 않고 옛 key 목록에도 넣지 않는다")
    void keepsOverlappingOldKey() {
        Long first = knowledge.write(DAD, WIDE, request("ankle", "발목 운동", "점프는 피한다", List.of(), "core"), null).memoryId();
        Long second = healthDoc("ankle-other", "발목 진료", "다음 주 화요일 진료", List.of()).memoryId();
        jdbc.update("UPDATE memory SET document_key = 'ankle' WHERE id = ?", second);
        Long linking = knowledgeWrite("plans", "계획", "[[ankle]] 를 본다", List.of()).memoryId();

        KnowledgeResult merged = knowledge.write(DAD, WIDE, request("ankle", "운동 계획", "점프는 피한다. 걷기", List.of(first), "knowledge"), null);

        assertThat(merged.outcome()).isEqualTo(Outcome.CREATED);
        assertThat(merged.assignedKey()).startsWith("ankle-").isNotEqualTo("ankle");
        assertThat(memories.findById(merged.memoryId()).orElseThrow().documentKey()).isEqualTo(merged.assignedKey());
        assertThat(merges.replacedKeysOf(DAD).values()).noneMatch(keys -> keys.contains("ankle"));
        assertThat(knowledge.appendixOf(DAD, WIDE, memories.findById(linking).orElseThrow())).contains("[[ankle]] 번호 " + second);

        forgetting.settle(first);

        assertThat(memories.findById(first)).isEmpty();
        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[ankle]] 를 본다");
    }


    @Test
    @DisplayName("되돌릴 수 있는 동안 넘겨받지 않은 옛 key 는 목록의 옛 key 와 memory_read 의 가리키는 문서로 합친 문서에 풀리고, 확정하면 본문의 연결이 새 key 로 바뀐다")
    void resolvesOldKeyUntilSettled() {
        Long old = remember("발목 운동", "점프는 피한다");
        String oldKey = key(old);
        Long linking = knowledgeWrite("plans", "계획", "[[" + oldKey + "]] 를 본다", List.of()).memoryId();

        KnowledgeResult merged = healthDoc("left-ankle", "왼쪽 발목", "점프는 피한다. 반깁스 중", List.of(old));

        assertThat(merges.replacedKeysOf(DAD).get(merged.memoryId())).containsExactly(oldKey);
        assertThat(knowledge.appendixOf(DAD, WIDE, memories.findById(linking).orElseThrow()))
            .contains("[[" + oldKey + "]] 번호 " + merged.memoryId() + ": 왼쪽 발목");

        forgetting.settle(old);

        assertThat(memories.findById(linking).orElseThrow().content()).isEqualTo("[[left-ankle]] 를 본다");
        assertThat(merges.replacedKeysOf(DAD)).as("확정하면 본문을 고쳤으므로 옛 key 를 내지 않는다").isEmpty();
    }


    @Test
    @DisplayName("합친 문서를 고쳐 되돌릴 수 없게 된 뒤에도 옛 key 목록은 그대로 내고, 그 문서를 또 합쳤으면 앞 단계의 옛 key 까지 마지막 문서에 낸다")
    void keepsReplacedKeysAfterEdit() {
        Long first = knowledgeWrite("trip-a", "여행 메모", "부산 여행", List.of()).memoryId();
        Long middle = knowledgeWrite("trip-b", "여행", "부산 여행 2박", List.of(first)).memoryId();

        KnowledgeResult edited = knowledge.write(DAD, new KnowledgeWriteRequest(
            null, "여행", "부산 여행 2박. 표를 샀다", middle, EXECUTIONS.incrementAndGet(), conversationId, false, List.of()));
        assertThat(edited.memoryId()).isEqualTo(middle);

        assertThat(merges.undoableMergesOf(DAD, memoryService.readableBy(DAD))).as("되돌리기 단추").isEmpty();
        assertThat(merges.replacedKeysOf(DAD)).isEqualTo(Map.of(middle, List.of("trip-a")));

        Long last = knowledgeWrite("trip-c", "여행 정리", "부산 여행 2박 3일", List.of(middle)).memoryId();
        assertThat(merges.replacedKeysOf(DAD)).isEqualTo(Map.of(last, List.of("trip-a", "trip-b")));
    }


    @Test
    @DisplayName("건강 영역의 옛 문서를 대신하려던 지식 문서 쓰기가 같은 key, 같은 글의 지식 제안을 받아들이는 길로 끝나면 옛 문서는 key 를 잃지 않고 그대로 쓰는 중이며 대신하지 못함으로 알린다")
    void keepsOldKeyWhenProposalAccepted() {
        Long old = healthDoc("ankle", "발목 메모", "점프는 피한다", List.of()).memoryId();
        Long proposal = knowledgeWrite("ankle-proposal", "왼쪽 발목", "점프는 피한다. 반깁스 중", List.of()).memoryId();
        jdbc.update("UPDATE memory SET status = 'PROPOSED', document_key = 'ankle' WHERE id = ?", proposal);

        KnowledgeResult result = knowledge.write(DAD, WIDE, request("ankle", "왼쪽 발목", "점프는 피한다. 반깁스 중", List.of(old), "knowledge"), null);

        assertThat(result.memoryId()).isEqualTo(proposal);
        assertThat(result.notReplaced()).as("합치지 않은 옛 문서는 대신하지 못함으로 알린다").containsExactly(old);
        Memory kept = memories.findById(old).orElseThrow();
        assertThat(kept.documentKey()).isEqualTo("ankle");
        assertThat(kept.status()).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("되돌리기 대기 중에 A 를 다른 key 의 B 로, B 를 또 다른 key 의 C 로 합치면 [[A 의 key]] 는 key 가 남은 B 에서 멈추지 않고 C 로 풀린다")
    void resolvesOldKeyThroughTwoMerges() {
        Long first = knowledgeWrite("ankle-a", "발목 메모", "점프는 피한다", List.of()).memoryId();
        Long linking = knowledgeWrite("week-plan", "이번 주", "[[ankle-a]] 를 본다", List.of()).memoryId();
        Long middle = knowledgeWrite("ankle-b", "발목", "점프는 피한다. 반깁스 중", List.of(first)).memoryId();
        KnowledgeResult last = healthDoc("ankle-c", "왼쪽 발목", "점프는 피한다. 반깁스 중. 다음 주 진료", List.of(middle));

        assertThat(merges.resolveOldKey(DAD.id(), "ankle-a")).map(Memory::id).contains(last.memoryId());
        assertThat(knowledge.appendixOf(DAD, WIDE, memories.findById(linking).orElseThrow()))
            .contains("[[ankle-a]] 번호 " + last.memoryId() + ": 왼쪽 발목");
    }


    @Test
    @DisplayName("고친 기억을 합치면 그 고친 줄이 숨고, 24시간 안에 합치기를 되돌리면 합친 줄은 사라지고 고친 줄이 바뀐 점 한 줄, 바뀐 곳과 함께 다시 보인다")
    void showsUpdatedRowAgainAfterMergeUndo() {
        Long old = remember("산책 습관", "아침에 걷는다");
        update(old, "저녁에 걷는다", "산책 시간을 저녁으로 바꿨어요.");
        Long merged = merge("운동 습관", "저녁에 걷고 주말에 달린다", old).memoryId();
        assertThat(rows()).containsExactly("CREATED 운동 습관 true null");

        captureService.undo(DAD, mergeCapture(merged).id());

        assertThat(rows()).containsExactly("CREATED 산책 습관 true null", "UPDATED 산책 습관 true 산책 시간을 저녁으로 바꿨어요.");
        Long updated = captures.findByMemoryIdAndKindAndUndoneAtIsNull(old, MemoryCaptureKind.UPDATED).getFirst().id();
        assertThat(captureService.changesOf(DAD, updated)).isEqualTo(MemoryCaptureChanges.of("아침에 걷는다", "저녁에 걷는다"));
    }


    @Test
    @DisplayName("합친 문서를 고치면 합친 줄에서 되돌리기만 빠지고 고친 줄은 설명과 함께 보인다. 고치기를 되돌리면 그 줄만 사라진다")
    void showsRowsOfEditedMerge() {
        Long old = remember("산책 습관", "아침에 걷는다");
        Long merged = merge("운동 습관", "아침에 걷고 주말에 달린다", old).memoryId();
        update(merged, "저녁에 걷고 주말에 달린다", "산책 시간을 저녁으로 바꿨어요.");
        assertThat(rows()).containsExactly("CREATED 운동 습관 false null", "UPDATED 운동 습관 true 산책 시간을 저녁으로 바꿨어요.");

        captureService.undo(DAD, captures.findByMemoryIdAndKindAndUndoneAtIsNull(merged, MemoryCaptureKind.UPDATED).getFirst().id());

        assertThat(rows()).containsExactly("CREATED 운동 습관 false null");
        assertThat(memories.findById(merged).orElseThrow().content()).isEqualTo("아침에 걷고 주말에 달린다");
    }


    @Test
    @DisplayName("24시간이 지나면 합친 줄은 되돌리기 없이 남고 합쳐진 기억의 고친 줄은 다시 보이지 않는다")
    void keepsUpdatedRowHiddenAfterWindow() {
        Long old = remember("산책 습관", "아침에 걷는다");
        update(old, "저녁에 걷는다", "산책 시간을 저녁으로 바꿨어요.");
        Long merged = merge("운동 습관", "저녁에 걷고 주말에 달린다", old).memoryId();
        clock.set(NOW.plus(Duration.ofHours(25)));

        assertThat(rows()).containsExactly("CREATED 운동 습관 false null");
        assertThatThrownBy(() -> captureService.undo(DAD, mergeCapture(merged).id())).isInstanceOf(ApiException.class);
        assertThat(rows()).containsExactly("CREATED 운동 습관 false null");
    }


    private void update(Long memoryId, String content, String changeNote) {
        captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            null, content, null, null, memoryId, EXECUTIONS.incrementAndGet(), conversationId, false, List.of(), List.of(), null, changeNote));
    }


    /** 대화 화면에 가는 줄마다의 종류, 제목, 되돌리기를 둘지, 바뀐 점 한 줄이다. */
    private List<String> rows() {
        return captureService.capturesOf(DAD, conversationId).stream()
            .map(row -> row.capture().kind() + " " + row.memory().title() + " " + row.undoable() + " " + row.changeNote())
            .toList();
    }


    private KnowledgeResult healthDoc(String key, String title, String content, List<Long> replaces) {
        return knowledge.write(DAD, WIDE, request(key, title, content, replaces, "health"), null);
    }


    private KnowledgeWriteRequest request(String key, String title, String content, List<Long> replaces, String collection) {
        return new KnowledgeWriteRequest(
            key, title, content, null, EXECUTIONS.incrementAndGet(), conversationId, false, List.of(), null, replaces, collection);
    }


    private String key(Long id) {
        return memories.findById(id).orElseThrow().documentKey();
    }


    private Long remember(String title, String content, Kind... kinds) {
        List<Mark> marks = List.of(kinds).stream().map(kind -> new Mark(kind, conversationId, EXECUTIONS.get(), NOW)).toList();
        return captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            title, content, null, null, null, EXECUTIONS.incrementAndGet(), conversationId, kinds.length > 0, List.of(), marks))
            .memoryId();
    }


    private MemoryRememberResult merge(String title, String content, Long... replaces) {
        return captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            title, content, null, null, null, EXECUTIONS.incrementAndGet(), conversationId, false, List.of(replaces), List.of()));
    }


    private KnowledgeResult knowledgeWrite(String key, String title, String content, List<Long> replaces) {
        return knowledge.write(DAD, new KnowledgeWriteRequest(
            key, title, content, null, EXECUTIONS.incrementAndGet(), conversationId, false, List.of(), null, replaces));
    }


    private MemoryCapture mergeCapture(Long memoryId) {
        return captures.findByMemoryIdAndKindAndUndoneAtIsNull(memoryId, MemoryCaptureKind.CREATED).getFirst();
    }


    private MemoryStatus status(Long id) {
        return memories.findById(id).map(Memory::status).orElse(null);
    }


    private String instructions() {
        return Objects.toString(assembler.assembleForOwner(DAD).instructions(), "");
    }
}
