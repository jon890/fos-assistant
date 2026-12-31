package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.ChatResponseContract;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.presentation.MemoryCaptureController;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.maintenance.application.service.MemoryUserPurge;
import org.springframework.transaction.support.TransactionTemplate;
import com.bifos.assistant.memory.application.dto.MemoryRemainder;
import com.bifos.assistant.memory.application.dto.MemoryRememberOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.application.dto.MemoryRememberResult;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.entity.MemoryRevisionId;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.time.Duration;
import com.bifos.assistant.testsupport.TestClock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 기억 기록 API 가 지우기 기록을 「지웠어요」 줄로 내고, 다음 메시지 뒤에도 되돌리는지 HTTP 경계에서 본다
 * (docs/features/memory/memory-capture-rules/spec.md 의 REQ4). 저장한 기록에는 고칠 때 돌려보낼 버전 번호가 있는지, 고친 기록의 앞뒤 본문을 주인만 읽는지도 본다.
 */
@BackendIntegrationTest
class MemoryCaptureForgetApiTest {
    private static final long GROUP = 4472L;

    @Autowired
    MemoryCaptureController captureController;

    @Autowired
    MemoryForgetting forgetting;

    @Autowired
    TestClock clock;

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    MemoryUserPurge memoryPurge;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryRepository memoryRepository;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    MemoryRevisionRepository revisions;

    @Autowired
    ChatService chat;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    private MockMvc mvc;
    private CurrentUser dad;
    private Conversation conversation;
    private AgentExecution run;


    @BeforeEach
    void setUp() {
        ((StubHermesRunsClient)hermes).reset();
        mvc = MockMvcBuilders.standaloneSetup(captureController).setControllerAdvice(new GlobalExceptionHandler()).alwaysExpect(ChatResponseContract.matches()).build();
        String code = "forget-api-" + UUID.randomUUID().toString().substring(0, 8);
        AppUser dadRow = users.save(AppUser.of(code + "-dad@example.com", "아빠", GROUP, UserRole.MEMBER));
        dad = current(dadRow);
        Agent agent = primaries.make(dadRow, agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, dadRow.id())));
        conversation = conversations.save(Conversation.startedForRoom(dad.id(), "지우기 기록", agent.id(), Instant.now()));
        run = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .agentId(agent.id())
            .conversationId(conversation.id())
            .profileName(code)
            .hermesSessionId("forget-api-session")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build());
        messages.save(ChatMessage.fromAssistant(conversation.id(), "지웠어요", run.id(), Instant.now()));
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    private Memory forgotten(String title, String content) {
        Memory memory = memories.create(dad, MemoryScope.USER, title, content, false);
        forgetting.forget(dad, MemoryAccess.owner(), memory.id(), null, run.id(), conversation.id(), false);
        return memory;
    }


    private String listPath() {
        return "/api/v1/chat/conversations/" + conversation.publicId() + "/memory-captures";
    }


    @Test
    @DisplayName("기억한 기록은 기억의 지금 버전 번호를 싣고, 기억을 고치면 새 본문과 오른 번호를 싣는다")
    void listsCurrentRevision() throws Exception {
        signIn(dad);
        Memory memory = memories.create(dad, MemoryScope.USER, "좋아하는 과일", "사과를 좋아한다", false);
        captures.save(MemoryCapture.of(
            memory.id(), dad.id(), conversation.id(), run.id(), MemoryCaptureKind.CREATED, memory.revision(), null, false));

        mvc.perform(get(listPath()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].content").value("사과를 좋아한다"))
            .andExpect(jsonPath("$[0].revision").value(1));

        memories.update(dad, memory.id(), "배를 좋아한다", false, 1);

        mvc.perform(get(listPath()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].content").value("배를 좋아한다"))
            .andExpect(jsonPath("$[0].revision").value(2));
    }


    @Test
    @DisplayName("지운 뒤 기록 API 는 본문 없는 지웠어요 줄과 되돌리기를 내고, 되돌리기를 두 번 눌러도 한 번만 되돌린다")
    void listsAndUndoesForget() throws Exception {
        signIn(dad);
        Memory memory = forgotten("회사 이야기", "아빠는 4471 회사에 다닌다");

        mvc.perform(get(listPath()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].kind").value("FORGOTTEN"))
            .andExpect(jsonPath("$[0].status").value("FORGOTTEN"))
            .andExpect(jsonPath("$[0].title").value("회사 이야기"))
            .andExpect(jsonPath("$[0].content").value(""))
            .andExpect(jsonPath("$[0].undoable").value(true));
        MemoryCapture capture = captures.findAll().getFirst();

        mvc.perform(post("/api/v1/memory-captures/" + capture.id() + "/undo"))
            .andExpect(status().isOk()).andExpect(matchesContract("memory"));
        int revision = memoryRepository.findById(memory.id()).orElseThrow().revision();
        mvc.perform(post("/api/v1/memory-captures/" + capture.id() + "/undo")).andExpect(status().isOk());

        Memory restored = memoryRepository.findById(memory.id()).orElseThrow();
        assertThat(restored.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(restored.revision()).isEqualTo(revision);
        mvc.perform(get(listPath())).andExpect(jsonPath("$.length()").value(0));
    }


    @Test
    @DisplayName("같은 대화에 다음 메시지를 보내도 지웠어요 줄은 값을 숨기고 되돌릴 수 있다")
    void nextMessageKeepsUndo() throws Exception {
        signIn(dad);
        Memory memory = forgotten("회사 이야기", "아빠는 4471 회사에 다닌다");
        MemoryCapture capture = captures.findAll().getFirst();
        ((StubHermesRunsClient)hermes).willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "x", null, TokenUsage.empty()));
        chat.send(dad, conversation.id(), "고마워", null);

        assertThat(memoryRepository.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
        mvc.perform(get(listPath()))
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].kind").value("FORGOTTEN"))
            .andExpect(jsonPath("$[0].status").value("FORGOTTEN"))
            .andExpect(jsonPath("$[0].title").value("회사 이야기"))
            .andExpect(jsonPath("$[0].content").value(""))
            .andExpect(jsonPath("$[0].undoable").value(true));
        mvc.perform(post("/api/v1/memory-captures/" + capture.id() + "/undo"))
            .andExpect(status().isOk()).andExpect(matchesContract("memory"));
        assertThat(memoryRepository.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("24시간이 지나면 실제 삭제 전에도 지운 제목과 열쇠를 숨기고 복구를 거절한다")
    void expiredBeforeSweep() throws Exception {
        signIn(dad);
        Memory memory = forgotten("합성 제목", "합성 본문");
        MemoryCapture capture = captures.findAll().getFirst();
        clock.advance(Duration.ofHours(25));
        assertThat(memoryRepository.findById(memory.id())).isPresent();
        mvc.perform(get(listPath()))
            .andExpect(jsonPath("$[0].title").value(""))
            .andExpect(jsonPath("$[0].content").value(""))
            .andExpect(jsonPath("$[0].documentKey").value(nullValue()))
            .andExpect(jsonPath("$[0].revision").value(nullValue()))
            .andExpect(jsonPath("$[0].undoable").value(false));
        mvc.perform(post("/api/v1/memory-captures/" + capture.id() + "/undo"))
            .andExpect(status().isConflict()).andExpect(matchesContract("memory"));
    }


    @Test
    @DisplayName("일부를 지운 뒤 통째로 지우면 이전 기록으로 제목과 열쇠를 읽을 수 없고 만료 뒤에는 전체 기록에서도 숨긴다")
    void earlierPartialCannotExposeWholePendingMemory() throws Exception {
        signIn(dad);
        Memory memory = memories.create(dad, MemoryScope.USER, "합성 이전 제목", "합성 이전 본문", false);
        forgetting.forget(dad, MemoryAccess.owner(), memory.id(), new MemoryRemainder("합성 남긴 제목", "합성 남긴 본문", null),
            run.id(), conversation.id(), false);
        clock.advance(Duration.ofHours(1));
        forgetting.forget(dad, MemoryAccess.owner(), memory.id(), null, run.id(), conversation.id(), false);
        mvc.perform(get(listPath()))
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].kind").value("FORGOTTEN_PART"))
            .andExpect(jsonPath("$[0].title").value(""))
            .andExpect(jsonPath("$[0].content").value(""))
            .andExpect(jsonPath("$[0].documentKey").value(nullValue()))
            .andExpect(jsonPath("$[0].revision").value(nullValue()))
            .andExpect(jsonPath("$[0].undoable").value(false))
            .andExpect(jsonPath("$[1].kind").value("FORGOTTEN"))
            .andExpect(jsonPath("$[1].title").value("합성 남긴 제목"))
            .andExpect(jsonPath("$[1].undoable").value(true));
        clock.advance(Duration.ofHours(25));
        assertThat(memoryRepository.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
        mvc.perform(get(listPath()))
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].title").value(""))
            .andExpect(jsonPath("$[0].content").value(""))
            .andExpect(jsonPath("$[0].documentKey").value(nullValue()))
            .andExpect(jsonPath("$[0].revision").value(nullValue()))
            .andExpect(jsonPath("$[0].undoable").value(false))
            .andExpect(jsonPath("$[1].title").value(""))
            .andExpect(jsonPath("$[1].content").value(""))
            .andExpect(jsonPath("$[1].documentKey").value(nullValue()))
            .andExpect(jsonPath("$[1].revision").value(nullValue()))
            .andExpect(jsonPath("$[1].undoable").value(false));
    }


    /** 기억을 만들고 비서가 고친 것처럼 고친 기록을 남긴다. */
    private MemoryCapture updated(String before, String after) {
        Memory memory = memories.create(dad, MemoryScope.USER, "산책 습관", before, false);
        memories.update(dad, memory.id(), after, false, 1);
        return captures.save(MemoryCapture.of(
            memory.id(), dad.id(), conversation.id(), run.id(), MemoryCaptureKind.UPDATED, 1, null, false));
    }


    private static String changesPath(Long captureId) {
        return "/api/v1/memory-captures/" + captureId + "/changes";
    }


    private void expectNotFound(Long captureId) throws Exception {
        mvc.perform(get(changesPath(captureId)))
            .andExpect(status().isNotFound())
            .andExpect(matchesContract("memory"))
            .andExpect(jsonPath("$.code").value("MEMORY_NOT_FOUND"))
            .andExpect(jsonPath("$.message").value("no such memory capture"));
    }


    @Test
    @DisplayName("고친 기록은 목록에 본문 없이 나오고, 바뀐 곳은 따로 읽으며 그 뒤에 다시 고쳐도 그 고치기의 앞뒤를 낸다")
    void readsChangesOfUpdate() throws Exception {
        signIn(dad);
        MemoryCapture capture = updated("아침에 걷는다", "저녁에 걷는다");

        String list = mvc.perform(get(listPath()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].kind").value("UPDATED"))
            .andExpect(jsonPath("$[0].content").value(""))
            .andReturn().getResponse().getContentAsString();
        assertThat(list).doesNotContain("걷는다");
        mvc.perform(get(changesPath(capture.id())))
            .andExpect(status().isOk())
            .andExpect(matchesContract("memory"))
            .andExpect(jsonPath("$.comparable").value(true))
            .andExpect(jsonPath("$.before").value("아침에 걷는다"))
            .andExpect(jsonPath("$.after").value("저녁에 걷는다"));

        memories.update(dad, capture.memoryId(), "주말에만 걷는다", false, 2);

        mvc.perform(get(changesPath(capture.id())))
            .andExpect(jsonPath("$.before").value("아침에 걷는다"))
            .andExpect(jsonPath("$.after").value("저녁에 걷는다"));
    }


    @Test
    @DisplayName("남의 기록과 없는 기록, 고친 기록이 아닌 것, 되돌린 기록의 바뀐 곳은 모두 같은 404 다")
    void hidesChangesOfOthers() throws Exception {
        signIn(dad);
        MemoryCapture capture = updated("아침에 걷는다", "저녁에 걷는다");
        MemoryCapture created = captures.save(MemoryCapture.of(
            capture.memoryId(), dad.id(), conversation.id(), run.id(), MemoryCaptureKind.CREATED, 1, null, false));
        AppUser other = users.save(AppUser.of(UUID.randomUUID() + "@example.com", "엄마", GROUP, UserRole.MEMBER));

        expectNotFound(created.id());
        expectNotFound(Long.MAX_VALUE);
        signIn(current(other));
        expectNotFound(capture.id());

        signIn(dad);
        mvc.perform(post("/api/v1/memory-captures/" + capture.id() + "/undo")).andExpect(status().isOk());
        expectNotFound(capture.id());
    }


    @Test
    @DisplayName("이전 버전의 값을 지웠으면 바뀐 곳은 본문 없이 비교할 수 없다고 답한다")
    void refusesToCompareErasedRevision() throws Exception {
        signIn(dad);
        MemoryCapture capture = updated("아침에 걷는다", "저녁에 걷는다");
        MemoryRevision before = revisions.findById(new MemoryRevisionId(capture.memoryId(), 1)).orElseThrow();
        ReflectionTestUtils.setField(before, "erasedAt", Instant.now());
        revisions.save(before);

        mvc.perform(get(changesPath(capture.id())))
            .andExpect(status().isOk())
            .andExpect(matchesContract("memory"))
            .andExpect(jsonPath("$.comparable").value(false))
            .andExpect(jsonPath("$.before").value(""))
            .andExpect(jsonPath("$.after").value(""));
    }


    /** 비서가 바뀐 점 한 줄과 함께 고친 것처럼 저장한다. */
    private MemoryRememberResult revise(Long memoryId, String content, String note) {
        return captureService.remember(dad, MemoryAccess.owner(), new MemoryRememberRequest("산책 습관", content, null, null, memoryId,
            run.id(), conversation.id(), false, List.of(), List.of(), null, note));
    }


    private String storedNote() {
        return captures.findAll().stream().filter(row -> row.kind() == MemoryCaptureKind.UPDATED).findFirst().orElseThrow().storedChangeNote();
    }


    @Test
    @DisplayName("고친 기록은 비서가 쓴 바뀐 점 한 줄을 암호문으로 두고 풀어서 내며, 설명이 없으면 null 이다")
    void listsChangeNote() throws Exception {
        signIn(dad);
        Memory memory = memories.create(dad, MemoryScope.USER, "산책 습관", "아침에 걷는다", false);

        assertThat(revise(memory.id(), "저녁에 걷는다", "산책 시간을 저녁으로 바꿨어요").outcome()).isEqualTo(MemoryRememberOutcome.UPDATED);
        assertThat(revise(memory.id(), "주말에만 걷는다", null).outcome()).isEqualTo(MemoryRememberOutcome.UPDATED);

        assertThat(storedNote()).isNotBlank().doesNotContain("산책");
        mvc.perform(get(listPath()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].changeNote").value("산책 시간을 저녁으로 바꿨어요"))
            .andExpect(jsonPath("$[1].kind").value("UPDATED"))
            .andExpect(jsonPath("$[1].changeNote").value(nullValue()));
    }


    @Test
    @DisplayName("바뀐 점 한 줄에 비밀값이 있으면 기억도 고치지 않는다")
    void refusesSecretInChangeNote() {
        Memory memory = memories.create(dad, MemoryScope.USER, "산책 습관", "아침에 걷는다", false);

        assertThat(revise(memory.id(), "저녁에 걷는다", "비밀번호는 abcd1234 로 바꿨어요").outcome()).isEqualTo(MemoryRememberOutcome.SECRET_REFUSED);

        assertThat(memoryRepository.findById(memory.id()).orElseThrow().content()).isEqualTo("아침에 걷는다");
        assertThat(captures.findAll()).noneMatch(row -> row.memoryId().equals(memory.id()));
    }


    @Test
    @DisplayName("통째로 지우기가 확정되면 바뀐 점 한 줄도 지워진다")
    void erasesChangeNoteWithMemory() {
        Memory memory = memories.create(dad, MemoryScope.USER, "산책 습관", "아침에 걷는다", false);
        revise(memory.id(), "저녁에 걷는다", "산책 시간을 저녁으로 바꿨어요");
        forgetting.forget(dad, MemoryAccess.owner(), memory.id(), null, run.id(), conversation.id(), false);
        assertThat(storedNote()).as("되돌릴 수 있는 동안은 남는다").isNotNull();

        forgetting.settle(memory.id());

        assertThat(memoryRepository.findById(memory.id())).isEmpty();
        assertThat(storedNote()).isNull();
    }


    @Test
    @DisplayName("일부만 지우면 그 앞 고치기의 설명을 바로 숨기고 확정할 때 지우며, 그 뒤 고치기의 설명은 남긴다")
    void erasesChangeNoteBeforePartialForget() throws Exception {
        signIn(dad);
        Memory memory = memories.create(dad, MemoryScope.USER, "산책 습관", "아침에 걷는다", false);
        revise(memory.id(), "저녁에 걷는다. 강가로 간다", "강가로 간다는 것을 더했어요");
        forgetting.forget(dad, MemoryAccess.owner(), memory.id(), new MemoryRemainder(null, "저녁에 걷는다", null), run.id(), conversation.id(), false);
        mvc.perform(get(listPath())).andExpect(jsonPath("$[0].kind").value("UPDATED")).andExpect(jsonPath("$[0].changeNote").value(nullValue()));
        revise(memory.id(), "밤에 걷는다", "산책 시간을 밤으로 바꿨어요");

        forgetting.settle(memory.id());

        assertThat(storedNote()).isNull();
        mvc.perform(get(listPath())).andExpect(jsonPath("$[2].changeNote").value("산책 시간을 밤으로 바꿨어요"));
    }


    @Test
    @DisplayName("사용자를 정리하면 그 사람의 기록에서만 바뀐 점 한 줄을 비우고 기록과 다른 사람의 설명은 남긴다")
    void purgesChangeNotesOfUserOnly() {
        CurrentUser mom = current(users.save(AppUser.of(UUID.randomUUID() + "@example.com", "엄마", GROUP, UserRole.MEMBER)));
        Long mine = noted(dad);
        Long others = noted(mom);

        transactions.executeWithoutResult(status -> memoryPurge.purgeUser(dad.id()));

        assertThat(captures.findById(mine)).get().extracting(MemoryCapture::storedChangeNote).isNull();
        assertThat(captures.findById(others)).get().extracting(MemoryCapture::storedChangeNote).isEqualTo("설명");
    }


    private Long noted(CurrentUser owner) {
        Memory memory = memories.create(owner, MemoryScope.USER, "산책 습관", "아침에 걷는다", false);
        return captures.save(MemoryCapture.of(memory.id(), owner.id(), conversation.id(), run.id(), MemoryCaptureKind.UPDATED, 1, null, false)
            .noting("설명")).id();
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }
}
