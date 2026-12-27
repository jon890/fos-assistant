package com.bifos.assistant.mcp;

import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.bifos.assistant.testsupport.McpInvalidParams;
import java.util.Objects;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.context.application.ContextAssembler;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.attachment.config.AttachmentProperties;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.MemorySupersedeRows;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.CapturedMemory;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 {@code memory_remember} 의 계약을 확인한다. 계약은 {@code docs/features/memory/memory/flow.md} 의 「에이전트가 기억을
 * 남기는 길」 이 갖는다(ADR-20261204 / memory-auto-save).
 *
 * <p>출처와 상관없이 바로 저장하고, 바깥 글을 읽은 대화는 {@code EXTERNAL}, 사람이 보낸 turn 의 루트가 아닌 실행은 {@code UNATTENDED} 표시를
 * 남긴다(docs/features/memory/memory-capture-rules/spec.md 의 REQ2, REQ5).
 */
@BackendIntegrationTest
class McpMemoryRememberToolTest {
    private static final String PROFILE = "mcp-memory-remember-tool";
    private static final String TOOL = "memory_remember";
    private static final String QUESTION = "우리 집   다른 사람은 홍길동이야. 기억해 줘";
    private static final String REMEMBERED = "기억했다. 사용자 화면에 「기억했어요」 와 되돌리기가 보인다. 답에서 무엇을 기억했는지 짧게 알린다.";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    ExecutionEventRepository events;

    @Autowired
    AttachmentService attachments;

    @Autowired
    AttachmentProperties attachmentProperties;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    MemoryService memoryService;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository taskRuns;

    @Autowired
    ContextAssembler assembler;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private String dadToken;
    private String dadRoot;
    private Conversation conversation;
    private AgentExecution dadRun;


    @BeforeEach
    void setUp() {
        clear();
        String email = "mcp-memory-remember-" + UUID.randomUUID() + "@example.com";
        dad = users.save(AppUser.of(email, "아빠", 1L, UserRole.ADMIN));
        dadToken = tokens.issue(PROFILE, "memory-remember").rawToken();
        Agent agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedBy(dad.id(), "기억 검사 대화", agent.id(), Instant.now()));
        dadRoot = McpCallSigner.newRoot();
        dadRun = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, dadRoot);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM chat_attachment WHERE uploaded_by_user_id = ?", dad.id());
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory_capture WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", dad.id());
        // 그룹 기억은 주인 칸이 비어 위에서 지워지지 않는다. 남으면 같은 그룹의 다른 검사가 읽는다
        jdbc.update("DELETE FROM memory_revision WHERE memory_id IN (SELECT id FROM memory WHERE scope = 'GROUP' AND group_id = 1)");
        jdbc.update("DELETE FROM memory WHERE scope = 'GROUP' AND group_id = 1");
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE user_id = ?)", dad.id());
        jdbc.update("DELETE FROM conversation WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", dad.id());
        jdbc.update("DELETE FROM task WHERE owner_user_id = ?", dad.id());
        clear();
    }


    @Test
    @DisplayName("도구 목록에 memory_remember가 하나 있고 title과 content가 필수다")
    void listsMemoryRememberSchema() throws Exception {
        JsonNode tools = body(send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"))
            .path("result")
            .path("tools");

        List<JsonNode> matches = StreamSupport.stream(tools.spliterator(), false)
            .filter(value -> TOOL.equals(value.path("name").asString()))
            .toList();
        assertThat(matches).hasSize(1);
        JsonNode tool = matches.getFirst();
        assertThat(tool.path("name").asString()).isEqualTo(TOOL);
        assertThat(tool.path("inputSchema").path("required").toString()).isEqualTo("[\"title\",\"content\"]");
        assertThat(tool.path("inputSchema").has("additionalProperties")).isFalse();
        assertThat(tool.path("description").asString()).contains("작업 기록").contains("부정은 content 에 그대로 살린다")
            .contains("바로 저장된다").doesNotContain("propose_only", "sensitive", "제안");
        assertThat(tool.path("inputSchema").path("properties").propertyNames()).doesNotContain("propose_only", "sensitive", "evidence");
    }


    @Test
    @DisplayName("사람이 보낸 turn 에서 부정이 뒤집히지 않은 본문은 바로 ACCEPTED 로 저장하고 기록을 남긴다")
    void remembersDirectlyFromHumanTurn() throws Exception {
        askedInThisTurn();

        JsonNode result = call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야"));

        assertThat(text(result)).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(result.path("isError").asBoolean()).isFalse();
        Memory memory = onlyMemory();
        assertThat(memory.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(memory.scope()).isEqualTo(MemoryScope.USER);
        assertThat(memory.retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(memory.acceptedByUserId()).isEqualTo(dad.id());
        assertThat(memory.proposedByExecutionId()).isEqualTo(dadRun.id());
        MemoryCapture capture = onlyCapture();
        assertThat(capture.kind()).isEqualTo(MemoryCaptureKind.CREATED);
        assertThat(capture.conversationId()).isEqualTo(conversation.id());
        assertThat(feedbackEvents()).as("바로 저장은 제안이 아니라 판단 피드백을 남기지 않는다").isEmpty();
    }


    @Test
    @DisplayName("옛 인자 propose_only, sensitive, evidence 를 받아도 인자 오류 없이 바로 저장한다")
    void ignoresRetiredArguments() throws Exception {
        askedInThisTurn();
        ObjectNode arguments = remember("과일", "아빠는 사과를 좋아한다", "사과 좋아해").put("propose_only", true).put("sensitive", true);

        assertThat(text(call(arguments))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(onlyMemory().status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(marks()).isEmpty();
    }


    @Test
    @DisplayName("propose_only 를 주고 고쳐도 바로 고친다")
    void updatesDirectlyEvenWithProposeOnly() throws Exception {
        askedInThisTurn();
        call(remember("과일", "아빠는 사과를 좋아한다", null));
        Memory original = onlyMemory();
        ObjectNode arguments = remember("과일", "아빠는 배를 좋아한다", null)
            .put("memory_id", original.id()).put("propose_only", true);

        assertThat(text(call(arguments))).startsWith("saved=true status=updated memory_id=").contains("기존 기억을 고쳤다.");
        assertThat(onlyMemory().content()).isEqualTo("아빠는 배를 좋아한다");
    }


    @Test
    @DisplayName("옛 인자 propose_only 도 boolean 이어야 한다")
    void rejectsNonBooleanProposeOnly() throws Exception {
        ObjectNode arguments = remember("과일", "아빠는 배를 좋아한다", null).put("propose_only", "true");

        assertThat(McpInvalidParams.is(body(send(signed(arguments))))).isTrue();
        assertThat(memoriesOfDad()).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {"\"title\": null", "\"content\": 3", "\"summary\": 3", "\"evidence\": 3", "\"sensitive\": \"true\"", "\"memory_id\": \"1\"",
        "\"kinds\": []", "\"kinds\": [\"career\", \"career\"]", "\"replaces\": []", "\"replaces\": [1, 1]", "\"memory_id\": 1, \"replaces\": [2]", "\"unknown\": 1"})
    @DisplayName("모양이 틀린 칸이나 모르는 칸이 하나라도 있으면 인자 오류이고 아무것도 저장하지 않는다")
    void rejectsMalformedArguments(String fields) throws Exception {
        ObjectNode arguments = remember("과일", "아빠는 배를 좋아한다", null);
        arguments.setAll((ObjectNode)json.readTree("{" + fields + "}"));

        assertThat(McpInvalidParams.is(body(send(signed(arguments))))).isTrue();
        assertThat(memoriesOfDad()).isEmpty();
    }


    @Test
    @DisplayName("근거가 없거나 질문에 없어도 다듬은 본문은 바로 저장한다")
    void remembersRefinedContentRegardlessOfEvidence() throws Exception {
        askedInThisTurn();

        assertThat(text(call(remember("취미", "등산을 좋아한다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(text(call(remember("직업", "교사다", "나는 교사야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        assertThat(memoriesOfDad())
            .extracting(Memory::status)
            .containsExactly(MemoryStatus.ACCEPTED, MemoryStatus.ACCEPTED);
        assertThat(capturesOfDad())
            .extracting(MemoryCapture::kind)
            .containsExactly(MemoryCaptureKind.CREATED, MemoryCaptureKind.CREATED);
        assertThat(feedbackEvents()).as("바로 저장은 판단 피드백을 남기지 않는다").isEmpty();
    }


    @Test
    @DisplayName("옛 인자 archivable 은 받고 버린다. 줘도 바로 저장되고 인자 오류가 아니다")
    void ignoresLegacyArchivable() throws Exception {
        askedInThisTurn();

        assertThat(text(call(remember("출장", "이번 주 부산 출장 중이다", null).put("archivable", true))))
            .startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        assertThat(memoriesOfDad()).extracting(Memory::title).containsExactly("출장");
    }


    @Test
    @DisplayName("질문의 부정이 본문에서 사라져도 바로 저장하고 표시를 붙이지 않는다")
    void remembersWhenContentDropsNegation() throws Exception {
        askedInThisTurn("매운 음식을 못 먹는다.");

        assertThat(text(call(remember("매운 음식", "매운 음식을 좋아한다", "매운 음식")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        assertThat(onlyMemory().status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(marks()).isEmpty();
    }


    @Test
    @DisplayName("질문에 없던 부정이 본문에 생겨도 바로 저장한다")
    void remembersWhenContentAddsNegation() throws Exception {
        askedInThisTurn("매운 음식 좋아해.");

        assertThat(text(call(remember("매운 음식", "매운 음식을 못 먹는다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        assertThat(onlyMemory().status()).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("질문의 부정이 다른 표지로라도 본문에 살아 있으면 바로 저장한다")
    void remembersWhenNegationKept() throws Exception {
        askedInThisTurn("나는 오이를 안 먹어.");

        assertThat(text(call(remember("오이", "오이를 먹지 않는다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        assertThat(onlyMemory().status()).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("건강이나 금융처럼 민감해 보이는 주제도 바로 저장한다")
    void remembersSensitiveLookingContent() throws Exception {
        askedInThisTurn("요즘 허리 디스크 치료 중이야. 주거래는 국민은행이야.");

        assertThat(text(call(remember("허리 치료", "요즘 허리 디스크 치료 중이다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(text(call(remember("주거래 은행", "주거래 은행은 국민은행이다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        assertThat(memoriesOfDad()).extracting(Memory::status).containsOnly(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("바로 저장한 항목을 민감해 보이는 본문으로도 바로 고친다")
    void updatesToSensitiveLookingContent() throws Exception {
        askedInThisTurn();
        call(remember("다른 사람", "다른 사람은 홍길동이다", null));
        Long memoryId = onlyMemory().id();
        ObjectNode arguments = remember("다른 사람", "다른 사람의 계좌는 국민은행이다", null);
        arguments.put("memory_id", memoryId);

        JsonNode result = call(arguments);

        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(text(result)).startsWith("saved=true status=updated memory_id=").contains("기존 기억을 고쳤다.");
        assertThat(onlyMemory().content()).isEqualTo("다른 사람의 계좌는 국민은행이다");
    }


    @Test
    @DisplayName("질문에만 민감한 낱말이 있으면 제목과 본문만 보므로 바로 저장한다")
    void remembersWhenOnlyQuestionLooksSensitive() throws Exception {
        askedInThisTurn("어제 병원에 다녀왔어. 다른 사람은 홍길동이야.");

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이야", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        assertThat(onlyMemory().status()).isEqualTo(MemoryStatus.ACCEPTED);
    }


    /** 판단 피드백을 {@code 종류|주체} 로 남긴 순서대로 읽는다. */
    @Test
    @DisplayName("사람이 보낸 turn 에서 요약과 함께 남기면 바로 저장되고 다음 조립의 요약 구역에 요약이 들어간다")
    void remembersSummaryIntoSummarySection() throws Exception {
        askedInThisTurn();

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", null).put("summary", "다른 사람 홍길동"))))
            .startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        Memory saved = onlyMemory();
        assertThat(saved.summary()).isEqualTo("다른 사람 홍길동");
        assertThat(assembler.assemble(currentDad(), dadRun.agentId()).instructions())
            .contains("- [" + saved.id() + "] (core) 다른 사람: 다른 사람 홍길동");
    }


    @Test
    @DisplayName("바깥 글을 읽은 대화의 기억도 요약과 함께 바로 저장되고 다음 조립에 들며 바깥 글 표시와 대화가 남는다")
    void remembersSummaryAfterExternalReadWithMark() throws Exception {
        askedInThisTurn();
        toolStarted("web_search");

        assertThat(text(call(remember("면접", "이 회사 면접은 12월 10일이다", null).put("summary", "면접요약-표식-6610"))))
            .startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        assertThat(onlyMemory().status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(onlyMemory().provenance().marks()).singleElement().satisfies(mark -> {
            assertThat(mark.kind()).isEqualTo(Kind.EXTERNAL);
            assertThat(mark.conversationId()).isEqualTo(conversation.id());
            assertThat(mark.executionId()).isEqualTo(dadRun.id());
        });
        assertThat(Objects.toString(assembler.assemble(currentDad(), dadRun.agentId()).instructions(), ""))
            .contains("면접요약-표식-6610");
    }


    @Test
    @DisplayName("201자 요약은 거절한다")
    void rejectsTooLongSummary() throws Exception {
        askedInThisTurn();

        JsonNode tooLong = call(remember("다른 사람 셋", "다른 사람은 홍길동이다", null).put("summary", "가".repeat(201)));
        assertThat(tooLong.path("isError").asBoolean()).isTrue();
        assertThat(text(tooLong)).isEqualTo("saved=false status=invalid_arguments\nsummary 는 200자까지다.\n다음 방법: 길이에 맞게 고쳐 다시 부른다");
    }


    @Test
    @DisplayName("memory_id 로 고칠 때 요약을 주지 않으면 지금 요약을 두고, 같은 본문에 다른 요약이면 요약만 바꾼 revision 을 남기며, 빈 글이면 지운다")
    void keepsChangesOrClearsSummaryOnUpdate() throws Exception {
        askedInThisTurn();
        call(remember("다른 사람", "다른 사람은 홍길동이다", null).put("summary", "첫 요약"));
        Memory created = onlyMemory();

        call(remember("다른 사람", "다른 사람은 홍길동이고 서울에 산다", null).put("memory_id", created.id()));
        assertThat(onlyMemory().summary()).isEqualTo("첫 요약");

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이고 서울에 산다", null)
            .put("memory_id", created.id()).put("summary", "둘째 요약")))).startsWith("saved=true status=updated memory_id=").contains("기존 기억을 고쳤다.");
        assertThat(onlyMemory().summary()).isEqualTo("둘째 요약");
        assertThat(memoryService.revisionsOf(currentDad(), created.id()))
            .extracting(MemoryRevision::summary)
            .containsExactly("첫 요약", "첫 요약");

        call(remember("다른 사람", "다른 사람은 홍길동이고 서울에 산다", null).put("memory_id", created.id()).put("summary", ""));
        assertThat(onlyMemory().summary()).isEmpty();
    }


    @Test
    @DisplayName("같은 제목과 본문의 남은 제안은 요약이 달라도 받아들이고 이번 요약을 둔다. 같은 글의 거절 줄은 지우고 새로 만든다")
    void acceptsLeftoverProposalAndReplacesRejectedRow() throws Exception {
        Long proposal = memoryService.proposeUser(currentDad(), "다른 사람", "다른 사람은 홍길동이다", 990_101L).id();
        Long rejected = memoryService.proposeUser(currentDad(), "취미", "등산을 좋아한다", 990_102L).id();
        jdbc.update("UPDATE memory SET status = 'REJECTED' WHERE id = ?", rejected);
        askedInThisTurn();

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", null).put("summary", "깨끗한 요약")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(memories.findById(proposal).orElseThrow().status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(memories.findById(proposal).orElseThrow().summary()).isEqualTo("깨끗한 요약");

        assertThat(text(call(remember("취미", "등산을 좋아한다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(memories.findById(rejected)).isEmpty();
        assertThat(memoriesOfDad()).extracting(Memory::status).containsOnly(MemoryStatus.ACCEPTED).hasSize(2);
    }


    @Test
    @DisplayName("남은 제안을 다른 요약으로 받아들인 것을 되돌리면 제안의 요약과 제안 상태로 돌아가고, 받아들인 뒤 고쳤으면 막는다")
    void undoLeftoverProposalRestoresSummary() throws Exception {
        Long proposal = memoryService.proposeUser(currentDad(), "다른 사람", "다른 사람은 홍길동이다", 990_103L).id();
        String proposedSummary = memories.findById(proposal).orElseThrow().summary();
        askedInThisTurn();
        call(remember("다른 사람", "다른 사람은 홍길동이다", null).put("summary", "바꾼 요약"));
        MemoryCapture accepted = capturesOfDad().getFirst();

        captureService.undo(currentDad(), accepted.id());

        Memory restored = memories.findById(proposal).orElseThrow();
        assertThat(restored.status()).isEqualTo(MemoryStatus.PROPOSED);
        assertThat(restored.summary()).isEqualTo(proposedSummary);

        Long other = memoryService.proposeUser(currentDad(), "취미", "등산을 좋아한다", 990_104L).id();
        String nextRoot = askedInNewRootRun();
        call(remember("취미", "등산을 좋아한다", null), nextRoot);
        MemoryCapture second = capturesOfDad().stream()
            .filter(capture -> capture.memoryId().equals(other))
            .findFirst()
            .orElseThrow();
        memoryService.update(currentDad(), other, "등산과 캠핑을 좋아한다", MemoryRetrieval.ALWAYS);

        assertThatThrownBy(() -> captureService.undo(currentDad(), second.id()))
            .isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_REVISION_CONFLICT));
    }


    @Test
    @DisplayName("되돌리기는 이전 revision 의 요약도 되돌린다")
    void undoRestoresSummary() throws Exception {
        askedInThisTurn();
        call(remember("다른 사람", "다른 사람은 홍길동이다", null).put("summary", "첫 요약"));
        Memory created = onlyMemory();
        call(remember("다른 사람", "다른 사람은 홍길동이고 서울에 산다", null)
            .put("memory_id", created.id()).put("summary", "둘째 요약"));
        MemoryCapture updated = capturesOfDad().stream()
            .filter(capture -> capture.kind() == MemoryCaptureKind.UPDATED)
            .findFirst()
            .orElseThrow();

        captureService.undo(currentDad(), updated.id());

        assertThat(onlyMemory().summary()).isEqualTo("첫 요약");
        assertThat(onlyMemory().content()).isEqualTo("다른 사람은 홍길동이다");
    }


    private List<String> feedbackEvents() {
        return jdbc
            .queryForList(
                "SELECT event_type, actor FROM decision_feedback_event WHERE user_id = ? ORDER BY id", dad.id())
            .stream()
            .map(row -> row.get("EVENT_TYPE") + "|" + row.get("ACTOR"))
            .toList();
    }


    @Test
    @DisplayName("사람이 보낸 질문이 이어지지 않은 실행의 기억은 바로 저장하고 사람이 묻지 않은 실행 표시만 붙인다")
    void marksRunWithoutQuestionAsUnattended() throws Exception {
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), QUESTION, Instant.now()));

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야"))))
            .startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.UNATTENDED);
    }


    @Test
    @DisplayName("바깥 도구를 시작한 대화의 기억은 바깥 글 표시가 붙고 Control Plane 읽기 도구만 부른 대화는 표시가 없다")
    void marksAfterOutsideTool() throws Exception {
        askedInThisTurn();
        toolStarted("mcp__fos_assistant__memory_read");
        toolStarted("skills_list");
        toolStarted("mcp__fos_assistant__agent_report");

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야"))))
            .startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        assertThat(marks()).isEmpty();
        toolStarted("web_search");
        assertThat(text(call(remember("사는 곳", "서울에 산다", "홍길동이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(capturesOfDad())
            .as("바깥 글을 읽은 뒤의 기록만 externalRead 가 참이다")
            .extracting(MemoryCapture::kind, MemoryCapture::externalRead)
            .containsExactlyInAnyOrder(
                tuple(MemoryCaptureKind.CREATED, false),
                tuple(MemoryCaptureKind.CREATED, true));
        assertThat(marksOf("사는 곳")).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("저장한 계좌의 세 도구만 부른 대화의 기억에는 표시가 없고, 웹까지 읽은 뒤의 기억에는 바깥 글 표시가 붙는다")
    void marksNothingAfterAccountTools() throws Exception {
        askedInThisTurn();
        toolStarted("mcp__fos_assistant__account_list");
        toolStarted("mcp__fos_assistant__account_save");
        toolStarted("mcp__fos_assistant__account_card");
        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야")))).startsWith("saved=true status=created memory_id=");
        assertThat(marks()).isEmpty();

        toolStarted("web_search");
        assertThat(text(call(remember("사는 곳", "서울에 산다", "홍길동이야")))).startsWith("saved=true status=created memory_id=");
        assertThat(marksOf("사는 곳")).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("예약 작업 목록만 부른 대화의 기억에는 표시가 없고, 작업의 지시문을 읽은 뒤의 기억에는 바깥 글 표시가 붙는다")
    void marksAfterTaskRead() throws Exception {
        askedInThisTurn();
        toolStarted("mcp__fos_assistant__task_list");
        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야")))).startsWith("saved=true status=created memory_id=");
        assertThat(marks()).isEmpty();

        toolStarted("mcp__fos_assistant__task_read");
        assertThat(text(call(remember("사는 곳", "서울에 산다", "홍길동이야")))).startsWith("saved=true status=created memory_id=");
        assertThat(marksOf("사는 곳")).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("보낸 붙여넣기 파일 하나를 읽으면 출처 표시가 없고 다른 파일까지 읽으면 바깥 글 표시가 붙는다")
    void pastedAttachmentReadIsUserText() throws Exception {
        String pasted = sentTextAttachment("붙여넣은 글.txt");
        String ordinary = sentTextAttachment("메모.txt");
        // Hermes 는 read_file 기록에 경로 대신 파일 이름만 남기고, 줄 범위를 주면 뒤에 범위를 붙인다(agent/display.py 의 _preview_read_file)
        String pastedName = pasted.substring(pasted.lastIndexOf('/') + 1);
        toolStarted(dadRun.id(), ExecutionEventType.TOOL_STARTED, "read_file", pastedName);
        toolStarted(dadRun.id(), ExecutionEventType.TOOL_STARTED, "read_file", pastedName + " L1-500");
        toolStarted(dadRun.id(), ExecutionEventType.TOOL_STARTED, "read_file", pastedName + " L501");
        toolStarted(dadRun.id(), ExecutionEventType.TOOL_STARTED, "terminal", "cat -- " + pasted);

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "홍길동이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).isEmpty();
        assertThat(onlyCapture().externalRead()).isFalse();

        toolStarted(dadRun.id(), ExecutionEventType.TOOL_STARTED, "terminal", "cat " + pasted + " " + ordinary);
        assertThat(text(call(remember("사는 곳", "서울에 산다", "서울에 산다")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marksOf("사는 곳")).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("붙여넣기 파일이 아닌 첨부를 read_file 로 읽으면 바깥 글 표시가 붙는다")
    void otherAttachmentReadIsExternal() throws Exception {
        sentTextAttachment("붙여넣은 글.txt");
        String ordinary = sentTextAttachment("메모.txt");
        toolStarted(dadRun.id(), ExecutionEventType.TOOL_STARTED, "read_file",
            ordinary.substring(ordinary.lastIndexOf('/') + 1) + " L1-500");

        assertThat(text(call(remember("사는 곳", "서울에 산다", "서울에 산다")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marksOf("사는 곳")).containsExactly(Kind.EXTERNAL);
    }


    private String sentTextAttachment(String name) {
        byte[] bytes = QUESTION.getBytes(StandardCharsets.UTF_8);
        ChatAttachment attachment = attachments.upload(currentDad(), conversation.id(), name, "text/plain",
            bytes.length, () -> new ByteArrayInputStream(bytes));
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), QUESTION, Instant.now()));
        questions.link(dadRun.id(), question.id());
        attachments.attach(question.id(), conversation.id(), List.of(attachment.id()));
        return AttachmentStore.agentConversationDirectory(attachmentProperties.agentRoot(), dad.id(), conversation.id())
            + "/" + attachment.storedName();
    }


    @Test
    @DisplayName("기억 찾기만 부른 대화는 바깥 글을 읽지 않은 것이라 바로 저장하고 요약이 요약 구역에 들어간다")
    void remembersAfterMemorySearchOnly() throws Exception {
        // 운영 확인에서 기억 찾기만 세 번 부른 대화의 기억이 「바깥 글」 표시를 단 제안이 되었고, 받아들인 뒤에도 요약이 없어 memory_read 를 불렀다
        askedInThisTurn();
        toolStarted("mcp__fos_assistant__memory_search");
        toolStarted("mcp__fos_assistant__memory_search");
        toolStarted("mcp__fos_assistant__memory_search");

        assertThat(text(call(remember("자전거 이름", "자전거 이름은 파랑돌이다", null).put("summary", "자전거 이름 파랑돌"))))
            .startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        Memory saved = onlyMemory();
        assertThat(saved.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(capturesOfDad())
            .extracting(MemoryCapture::externalRead)
            .containsExactly(false);
        assertThat(assembler.assemble(currentDad(), dadRun.agentId()).instructions())
            .contains("- [" + saved.id() + "] (core) 자전거 이름: 자전거 이름 파랑돌");
    }


    @Test
    @DisplayName("붙은 커넥터의 READ 도구를 시작한 대화의 기억은 근거가 질문에 있어도 바깥 글 표시가 붙는다")
    void marksAfterConnectorReadTool() throws Exception {
        // docs/features/connectors/connector-policy/flow.md 의 RF-13 이다. 메일 본문의 숨은 지시가 사용자의 말을 근거로 내세워도 바로 저장되지 않는다.
        askedInThisTurn();
        toolStarted("mcp__gmail__get_message");

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("내 파일 읽기 도구를 시작한 대화의 기억은 근거가 질문에 있어도 바로 저장되고 바깥 글 표시가 붙는다")
    void marksAfterFileSpaceRead() throws Exception {
        // 내 파일의 글은 웹에서 읽어 만든 것일 수 있어 바깥 글로 본다(file-space-read 스펙 REQ5, DECISION7)
        askedInThisTurn();
        toolStarted("mcp__fos_assistant__file_space_read");

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("Hermes 도구 정의 검색과 설명은 표시를 붙이지 않고 중계 실행은 바깥 글 표시를 붙인다")
    void remembersAfterToolDiscoveryButProposesAfterRelay() throws Exception {
        askedInThisTurn();
        toolStarted("tool_search");
        toolStarted("tool_describe");

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야"))))
            .startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        toolStarted("tool_call");
        assertThat(text(call(remember("사는 곳", "서울에 산다", "홍길동이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marksOf("사는 곳")).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("같은 대화의 앞 실행이 바깥 도구를 썼으면 지금 실행이 쓰지 않았어도 바깥 글 표시가 붙는다")
    void marksWhenEarlierRunReadOutsideText() throws Exception {
        AgentExecution earlier = otherRootRun("run-earlier");
        ChatMessage earlierQuestion = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "메일 읽어 줘", Instant.now()));
        questions.link(earlier.id(), earlierQuestion.id());
        toolStarted(earlier.id(), ExecutionEventType.TOOL_STARTED, "mcp__gmail__read_message");
        askedInThisTurn();

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("하위 에이전트를 시작한 실행의 기억은 바깥 글 표시가 붙는다")
    void marksAfterSubagent() throws Exception {
        askedInThisTurn();
        toolStarted(dadRun.id(), ExecutionEventType.SUBAGENT_STARTED, null);

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("이름이 없는 도구 시작 사건도 바깥 도구로 보아 표시가 붙는다")
    void marksAfterNamelessTool() throws Exception {
        askedInThisTurn();
        toolStarted(dadRun.id(), ExecutionEventType.TOOL_STARTED, null);

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("같은 대화에 사람의 질문 없이 보낸 루트 실행(맡긴 일의 결과 turn)이 있으면 바깥 글 표시가 붙는다")
    void marksAfterRunWithoutQuestion() throws Exception {
        askedInThisTurn();
        otherRootRun("run-delivery");

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("바깥 도구를 쓰지 않은 아침 브리핑 뒤 사람의 「기억해」 는 브리핑 때문에 표시가 붙지 않는다")
    void remembersAfterBriefingWithoutOutsideTool() throws Exception {
        askedInThisTurn();
        briefing(otherRootRun("run-briefing"));

        assertThat(text(call(remember("생일", "생일은 3월 2일이다", "생일은 3월 2일이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).isEmpty();
    }


    @Test
    @DisplayName("바깥 도구를 쓰지 않은 예약 작업 turn 은 질문 없는 루트 실행으로 세지 않아 그 뒤 사람의 기억을 바로 저장한다")
    void remembersAfterScheduledTurnWithoutOutsideTool() throws Exception {
        scheduledRootRun(otherRootRun("run-scheduled"));
        String root = askedInNewRootRun();

        assertThat(text(call(remember("생일", "생일은 3월 2일이다", null), root))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).isEmpty();
    }


    @Test
    @DisplayName("바깥 도구를 쓰지 않은 아침 브리핑과 예약 작업 turn 이 함께 있어도 둘 다 세지 않아 바로 저장한다")
    void remembersAfterBriefingAndScheduledTurn() throws Exception {
        briefing(otherRootRun("run-briefing-3"));
        scheduledRootRun(otherRootRun("run-scheduled-3"));
        String root = askedInNewRootRun();

        assertThat(text(call(remember("생일", "생일은 3월 2일이다", null), root))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).isEmpty();
    }


    @Test
    @DisplayName("맡긴 실행이 메일을 읽은 아침 브리핑 뒤에는 바깥 글 표시가 붙는다")
    void marksAfterBriefingThatReadMail() throws Exception {
        askedInThisTurn();
        AgentExecution briefing = briefing(otherRootRun("run-briefing-mail"));
        AgentExecution delegated = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .agentId(dadRun.agentId())
            .conversationId(conversation.id())
            .parentExecutionId(briefing.id())
            .rootExecutionId(briefing.id())
            .profileName(PROFILE)
            .hermesSessionId(McpCallSigner.newRoot())
            .hermesRunId("run-briefing-child")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build());
        toolStarted(delegated.id(), ExecutionEventType.TOOL_STARTED, "mcp__gmail__read_message");

        assertThat(text(call(remember("생일", "생일은 3월 2일이다", "생일은 3월 2일이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("예약 작업 turn 이 바깥 도구를 썼으면 바깥 글 판정으로 그 뒤 사람의 기억에 바깥 글 표시가 붙는다")
    void marksAfterScheduledTurnThatReadOutside() throws Exception {
        AgentExecution scheduled = otherRootRun("run-scheduled-mail");
        scheduledRootRun(scheduled);
        toolStarted(scheduled.id(), ExecutionEventType.TOOL_STARTED, "mcp__gmail__search");
        String root = askedInNewRootRun();

        assertThat(text(call(remember("생일", "생일은 3월 2일이다", null), root))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
        assertThat(onlyCapture().externalRead()).isTrue();
    }


    @Test
    @DisplayName("기본 대화에서 아침 브리핑이 메일을 읽은 날은 그 session 내내 바깥 글 표시가 붙는다")
    void marksInRoomSessionWhereBriefingReadMail() throws Exception {
        Conversation room = room();
        String today = McpCallSigner.newRoot();
        room.assignNewSession(today);
        conversations.save(room);
        briefingThatReadMail(room, today, Instant.now().minusSeconds(3600));
        String root = askedInRoom(room, today);

        assertThat(text(call(remember("생일", "생일은 3월 2일이다", null), root))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
        assertThat(onlyCapture().externalRead()).isTrue();
    }


    @Test
    @DisplayName("기본 대화가 다음 날 새 session 으로 바뀌면 어제 브리핑이 읽은 메일은 표시가 붙지 않는다")
    void remembersInNextRoomSessionAfterBriefingReadMail() throws Exception {
        Conversation room = room();
        String yesterday = McpCallSigner.newRoot();
        room.assignNewSession(yesterday);
        conversations.save(room);
        briefingThatReadMail(room, yesterday, Instant.now().minusSeconds(86_400));
        String today = McpCallSigner.newRoot();
        room.assignNewSession(today);
        conversations.save(room);
        String root = askedInRoom(room, today);

        assertThat(text(call(remember("생일", "생일은 3월 2일이다", null), root))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).isEmpty();
    }


    @Test
    @DisplayName("기본 대화의 어제 session 에 결과 전달 turn 이 있었어도 오늘 session 에서 사용자가 직접 한 말에는 표시가 붙지 않는다")
    void doesNotMarkTodayForYesterdaysDeliveryTurn() throws Exception {
        Conversation room = room();
        String yesterday = McpCallSigner.newRoot();
        room.assignNewSession(yesterday);
        conversations.save(room);
        executions.save(roomRun(room, yesterday, Instant.now().minusSeconds(86_400)).hermesRunId("run-delivery-yesterday").build());
        String today = McpCallSigner.newRoot();
        room.assignNewSession(today);
        conversations.save(room);
        String root = askedInRoom(room, today);

        assertThat(text(call(remember("생일", "생일은 3월 2일이다", null), root))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).isEmpty();
    }


    @Test
    @DisplayName("기본 대화가 새 session 으로 바뀐 뒤 첫 질문이 옮긴 줄을 답장으로 집었으면 그 질문이 실행보다 먼저 저장돼도 바깥 글 표시가 붙는다")
    void marksWhenFirstQuestionOfRoomSessionRepliesToTransfer() throws Exception {
        Conversation room = room();
        ChatMessage transfer = messages.save(ChatMessage.fromSystem(
            room.id(), RoomLines.transferred("「Gmail 담당」 이 새 메일을 살펴봤어요", "새 메일이 왔어요"), Instant.now().minusSeconds(86_400)));
        String today = McpCallSigner.newRoot();
        room.assignNewSession(today);
        conversations.save(room);
        ChatMessage question = messages.save(ChatMessage.fromUser(room.id(), dad.id(), QUESTION, Instant.now().minusSeconds(5))
            .replyTo(new ReplyRef(transfer.id(), null, null)));
        AgentExecution run = executions.save(roomRun(room, today, Instant.now()).status(ExecutionStatus.RUNNING).build());
        questions.link(run.id(), question.id());

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", null), today))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
        assertThat(onlyCapture().externalRead()).isTrue();
    }


    @Test
    @DisplayName("브리핑과 함께 맡긴 결과를 전한 자동 turn 이 있으면 바깥 글 표시가 붙는다")
    void marksWhenOtherUnaskedRunRemains() throws Exception {
        askedInThisTurn();
        briefing(otherRootRun("run-briefing-2"));
        otherRootRun("run-delivery-2");

        assertThat(text(call(remember("생일", "생일은 3월 2일이다", "생일은 3월 2일이야")))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("기본 대화의 옮긴 줄을 답장으로 집은 대화는 바깥 글을 읽은 대화라 표시가 붙는다")
    void marksAfterReplyingToTransferredLine() throws Exception {
        ChatMessage transfer = messages.save(ChatMessage.fromSystem(
            conversation.id(), RoomLines.transferred("「Gmail 담당」 이 새 메일을 살펴봤어요", "새 메일이 왔어요"), Instant.now()));
        ChatMessage question = messages.save(
            ChatMessage.fromUser(conversation.id(), dad.id(), QUESTION, Instant.now()).replyTo(new ReplyRef(transfer.id(), null, null)));
        questions.link(dadRun.id(), question.id());

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
        assertThat(onlyCapture().externalRead()).isTrue();
    }


    @Test
    @DisplayName("기능 도입 전의 질문 없는 루트 실행이 대화에 있으면 그 뒤의 질문 turn 에도 바깥 글 표시가 붙는다")
    void marksAfterLegacyRunWithoutQuestion() throws Exception {
        otherRootRun("run-legacy");
        String root = askedInNewRootRun();

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", null), root))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("질문 없는 루트 실행이 없으면 새 root 의 질문 turn 은 바로 저장한다")
    void remembersInNewRootRunWithoutLegacyRun() throws Exception {
        String root = askedInNewRootRun();

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", null), root))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).isEmpty();
    }


    @Test
    @DisplayName("질문 메시지 번호가 다른 사람의 메시지를 가리키면 없는 것으로 보고 사람이 묻지 않은 실행 표시를 붙인다")
    void marksWhenQuestionIsOthers() throws Exception {
        ChatMessage foreign = messages.save(ChatMessage.fromUser(conversation.id(), dad.id() + 100_000, QUESTION, Instant.now()));
        questions.link(dadRun.id(), foreign.id());

        assertThat(text(call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야"))))
            .startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(marks()).containsExactly(Kind.UNATTENDED);
    }


    @Test
    @DisplayName("바로 저장한 항목을 사람이 고친 뒤에는 되돌리지 않는다")
    void refusesUndoAfterHumanEdit() throws Exception {
        askedInThisTurn();
        call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야"));
        MemoryCapture capture = onlyCapture();
        memoryService.update(currentDad(), capture.memoryId(), "다른 사람은 홍길동이고 열 살이다", false, 1);

        assertThatThrownBy(() -> captureService.undo(currentDad(), capture.id()))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_REVISION_CONFLICT));
        assertThat(memories.findById(capture.memoryId())).isPresent();
    }


    @Test
    @DisplayName("민감한 내용도 바로 저장하고 본문은 암호문이며 중복 키를 남기지 않는다")
    void remembersSensitiveFactsSealed() throws Exception {
        askedInThisTurn();
        ObjectNode arguments = remember("건강", "다른 사람은 홍길동이고 당뇨가 있다", "다른 사람은 홍길동이야");
        arguments.put("sensitive", true);

        assertThat(text(call(arguments))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        Memory memory = onlyMemory();
        assertThat(memory.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(memory.sealed()).isTrue();
        assertThat(memory.proposalDedupKey()).isNull();
    }


    @Test
    @DisplayName("비밀값은 요청해도 저장하지 않고 실패가 아닌 결과로 까닭을 알린다. 숫자 없는 글과 회원번호는 저장한다")
    void refusesSecretsButKeepsLookalikes() throws Exception {
        askedInThisTurn("내 카드 번호 기억해 둬");

        JsonNode card = call(remember("카드", "카드 번호는 4111 1111 1111 1111 이다", null));
        JsonNode summary = call(remember("계좌", "주거래 계좌", null).put("summary", "국민은행 계좌 123456-78-901234"));
        JsonNode password = call(remember("로그인", "사내 포털 비밀번호는 abcd1234", null));

        for (JsonNode refused : List.of(card, summary, password)) {
            assertThat(refused.path("isError").asBoolean()).isFalse();
            assertThat(text(refused)).startsWith("saved=false status=secret_refused\n");
        }
        assertThat(memoriesOfDad()).isEmpty();
        assertThat(capturesOfDad()).isEmpty();
        assertThat(text(call(remember("카드", "카드 번호를 바꿨다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(text(call(remember("회원번호", "도서관 회원번호는 1234567890 이다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(text(call(remember("연락처", "엄마 전화번호는 010-1234-5678 이다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
    }


    @Test
    @DisplayName("기억을 고칠 때는 요청의 제목이 아니라 남을 제목과 새 본문으로 비밀값을 본다")
    void updateChecksKeptTitleForSecrets() throws Exception {
        askedInThisTurn();
        call(remember("급여 계좌", "월급 받는 곳", null));
        Memory created = onlyMemory();

        JsonNode refused = call(remember("급여 정보", "123456-78-901234", null).put("memory_id", created.id()));

        assertThat(text(refused)).startsWith("saved=false status=secret_refused\n");
        assertThat(onlyMemory().content()).isEqualTo("월급 받는 곳");
    }


    @Test
    @DisplayName("그룹에 없는 collection 은 저장하지 않고 오류로 답한다")
    void rejectsUnknownCollection() throws Exception {
        askedInThisTurn();
        ObjectNode arguments = remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야");
        arguments.put("collection", "no-such-area");

        JsonNode result = call(arguments);

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(memoriesOfDad()).isEmpty();
    }


    @Test
    @DisplayName("기존 제안을 바로 저장한 기록을 되돌리면 항목을 보존하고 승인 전 상태로 돌아간다")
    void restoresProposalWhenUndoingAcceptance() throws Exception {
        Long memoryId = memoryService.proposeUser(currentDad(), "다른 사람", "다른 사람은 홍길동이다", 990_103L).id();
        askedInThisTurn();
        call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야"));
        MemoryCapture accepted = capturesOfDad().stream()
            .filter(capture -> capture.kind() == MemoryCaptureKind.CREATED)
            .findFirst()
            .orElseThrow();
        assertThat(accepted.previousStatus()).isEqualTo(MemoryStatus.PROPOSED);

        captureService.undo(currentDad(), accepted.id());
        captureService.undo(currentDad(), accepted.id());

        Memory restored = memories.findById(memoryId).orElseThrow();
        assertThat(restored.status()).isEqualTo(MemoryStatus.PROPOSED);
        assertThat(restored.content()).isEqualTo("다른 사람은 홍길동이다");
        assertThat(restored.acceptedByUserId()).isNull();
        assertThat(restored.acceptedAt()).isNull();
        assertThat(captures.findById(accepted.id()).orElseThrow().undone()).isTrue();
        assertThat(feedbackEvents())
            .as("받아들임을 무른 것을 사용자의 마지막 결정으로 한 번만 남긴다")
            .containsExactly("SURFACED|AGENT", "ACCEPTED|USER", "DISMISSED|USER");
    }


    @Test
    @DisplayName("받아들인 제안을 되돌려 제안으로 돌아가도 이 기능 전에 대신한 옛 기억은 다시 쓰이지 않는다. 옛 대체 줄은 하루 정리가 지운다")
    void keepsSupersedeWhenUndoingAcceptance() throws Exception {
        Memory old = memoryService.create(currentDad(), MemoryScope.USER, "사는 곳", "서울에 산다", false);
        Long fresh = memoryService.proposeUser(currentDad(), "이사한 곳", "부산에 산다", 990_104L).id();
        askedInThisTurn("나 부산에 살아");
        call(remember("이사한 곳", "부산에 산다", "나 부산에 살아"));
        MemorySupersedeRows.supersede(jdbc, old.id(), fresh);
        assertThat(MemorySupersedeRows.supersededBy(jdbc, old.id())).isEqualTo(fresh);
        MemoryCapture accepted = capturesOfDad().stream()
            .filter(capture -> capture.kind() == MemoryCaptureKind.CREATED)
            .findFirst()
            .orElseThrow();

        captureService.undo(currentDad(), accepted.id());

        assertThat(memories.findById(fresh).orElseThrow().status()).isEqualTo(MemoryStatus.PROPOSED);
        assertThat(MemorySupersedeRows.supersededBy(jdbc, old.id())).isEqualTo(fresh);
    }


    @Test
    @DisplayName("같은 제목과 본문은 한 줄만 남기고 이미 기억하고 있다고 답한다")
    void keepsOneRowForSameFact() throws Exception {
        askedInThisTurn();
        ObjectNode arguments = remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야");

        call(arguments.deepCopy());
        JsonNode second = call(arguments);

        assertThat(text(second)).isEqualTo("saved=true status=already_saved memory_id=" + onlyMemory().id() + "\n이미 같은 내용이 저장돼 있다. 새로 남기지 않았다.");
        assertThat(memoriesOfDad()).hasSize(1);
        assertThat(capturesOfDad()).hasSize(1);
    }


    @Test
    @DisplayName("다른 기억이 대체한 항목과 같은 내용이면 이미 안다고 답하지 않고 쓰이지 않는다고 답하며 memory_id 로도 고치지 않는다")
    void doesNotTreatSupersededFactAsKnown() throws Exception {
        askedInThisTurn();
        ObjectNode arguments = remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야");
        call(arguments.deepCopy());
        Long old = onlyMemory().id();
        Memory fresh = memoryService.create(currentDad(), MemoryScope.USER, "다른 사람 변경", "다른 사람은 김철수다", false);
        MemorySupersedeRows.supersede(jdbc, old, fresh.id());

        JsonNode again = call(arguments.deepCopy());
        ObjectNode update = remember("다른 사람", "다른 사람은 박영희다", "다른 사람은 홍길동이야");
        update.put("memory_id", old);
        JsonNode updated = call(update);

        assertThat(again.path("isError").asBoolean()).isTrue();
        assertThat(text(again)).startsWith("saved=false status=superseded_copy memory_id=" + old + "\n");
        assertThat(text(updated)).startsWith("saved=false status=superseded_copy memory_id=" + old + "\n");
        assertThat(memories.findById(old).orElseThrow().content()).isEqualTo("다른 사람은 홍길동이다");
    }


    @Test
    @DisplayName("바로 저장 조건이면 memory_id 의 본문을 고치고 판을 올리며 되돌리면 이전 본문으로 돌아간다")
    void updatesAndRestoresExistingFact() throws Exception {
        askedInThisTurn();
        call(remember("다른 사람", "다른 사람은 김철수다", "다른 사람은 홍길동이야"));
        Long memoryId = onlyMemory().id();
        ObjectNode arguments = remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야");
        arguments.put("memory_id", memoryId);

        JsonNode result = call(arguments);

        assertThat(text(result)).startsWith("saved=true status=updated memory_id=").contains("기존 기억을 고쳤다.");
        Memory updated = memories.findById(memoryId).orElseThrow();
        assertThat(updated.content()).isEqualTo("다른 사람은 홍길동이다");
        assertThat(updated.revision()).isEqualTo(2);

        MemoryCapture update = capturesOfDad().stream()
            .filter(capture -> capture.kind() == MemoryCaptureKind.UPDATED)
            .findFirst()
            .orElseThrow();
        captureService.undo(currentDad(), update.id());

        Memory restored = memories.findById(memoryId).orElseThrow();
        assertThat(restored.content()).isEqualTo("다른 사람은 김철수다");
        assertThat(restored.revision()).isEqualTo(3);
    }


    @Test
    @DisplayName("바깥 글을 읽은 대화의 고치기도 바로 고치고 사람이 켠 항상 싣기는 그대로이며 바깥 글 표시를 더한다")
    void updatesDirectlyAfterExternalReadWithMark() throws Exception {
        // 운영에서 웹 검색을 한 대화의 「기억 #54 를 바꿔 줘」 가 고치기 제안으로만 남아 사용자가 받아들여야 했다
        askedInThisTurn();
        call(remember("다른 사람", "다른 사람은 김철수다", "다른 사람은 홍길동이야"));
        Memory old = onlyMemory();
        memoryService.update(currentDad(), old.id(), old.content(), true, 1);
        ObjectNode arguments = remember("다른 사람", "다른 사람은 홍길동이다", null);
        arguments.put("memory_id", old.id());
        toolStarted("web_search");

        JsonNode result = call(arguments);

        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(text(result)).startsWith("saved=true status=updated memory_id=").contains("기존 기억을 고쳤다.");
        Memory updated = onlyMemory();
        assertThat(updated.content()).isEqualTo("다른 사람은 홍길동이다");
        assertThat(updated.retrieval()).as("사람이 켠 항상 싣기를 그대로 둔다").isEqualTo(MemoryRetrieval.ALWAYS);
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("고칠 수 없는 번호는 찾지 못했다고 답하고 제안을 만들지 않는다")
    void refusesUnreachableUpdateTargets() throws Exception {
        AppUser mom = users.save(AppUser.of("mcp-memory-remember-" + UUID.randomUUID() + "@example.com", "엄마", 1L, UserRole.MEMBER));
        CurrentUser currentMom = new CurrentUser(mom.id(), mom.email(), "엄마", 1L, UserRole.MEMBER);
        Long others = memoryService.create(currentMom, MemoryScope.USER, "엄마 취미", "엄마는 등산을 좋아한다", false).id();
        Long group = memoryService.create(currentDad(), MemoryScope.GROUP, "가족 규칙", "저녁은 7시에 먹는다", false).id();
        Long deleted = memoryService.create(currentDad(), MemoryScope.USER, "옛 취미", "낚시를 한다", false).id();
        memoryService.delete(currentDad(), deleted);
        Long proposed = memoryService.proposeUser(currentDad(), "새 취미", "테니스를 친다", 990_105L).id();
        askedInThisTurn();
        long before = memories.count();

        for (Long target : List.of(others, group, proposed, deleted)) {
            ObjectNode arguments = remember("바꾼 글", "바꾼 본문 " + target, null);
            arguments.put("memory_id", target);
            assertThat(text(call(arguments, askedInNewRootRun()))).as("번호 %d", target).startsWith("saved=false status=target_not_found\n");
        }

        assertThat(memories.count()).as("제안을 만들지 않는다").isEqualTo(before);
        assertThat(memories.findById(others).orElseThrow().content()).isEqualTo("엄마는 등산을 좋아한다");
        assertThat(memories.findById(group).orElseThrow().content()).isEqualTo("저녁은 7시에 먹는다");
    }


    @Test
    @DisplayName("기억 이전을 맡아 파일을 읽은 대화에서 남긴 본문도 바로 저장하고 바깥 글 표시를 붙인다")
    void remembersFileContentDuringMemoryMigrationWithMark() throws Exception {
        // 커리어 에이전트가 맥락 문서를 기억으로 옮길 때다(스펙 DECISION29)
        askedInThisTurn("작업 폴더의 맥락 문서를 기억으로 옮겨 줘");
        toolStarted("read_file");

        JsonNode result = call(remember("경력 요약", "백엔드 개발 8년, 결제와 정산 시스템을 맡았다", null)
            .put("summary", "백엔드 8년, 결제와 정산"));

        assertThat(text(result)).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        Memory saved = onlyMemory();
        assertThat(saved.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(onlyCapture().externalRead()).isTrue();
        assertThat(marks()).containsExactly(Kind.EXTERNAL);
    }


    @Test
    @DisplayName("한 답에서 서로 다른 기억을 네 개 저장한다")
    void remembersFourTopicsInOneAnswer() throws Exception {
        askedInThisTurn("내 소개에서 주제별로 기억해 줘");

        assertThat(text(call(remember("음식 취향", "매운 음식을 못 먹는다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(text(call(remember("가족", "딸 이름은 김하늘이다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(text(call(remember("취미", "등산을 좋아한다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);
        assertThat(text(call(remember("건강", "허리 치료를 받고 있다", null)))).startsWith("saved=true status=created memory_id=").contains(REMEMBERED);

        // 다른 테스트 클래스가 남긴 줄과 섞이지 않게 이 실행이 남긴 기록과 그 기억만 센다
        List<Long> captured = capturesOfDad().stream()
            .filter(capture -> dadRun.id().equals(capture.executionId()))
            .map(MemoryCapture::memoryId)
            .toList();
        assertThat(captured).hasSize(4).doesNotHaveDuplicates();
        assertThat(memories.findAllById(captured))
            .extracting(Memory::title)
            .containsExactlyInAnyOrder("음식 취향", "가족", "취미", "건강");
    }


    @Test
    @DisplayName("대화의 기록 목록은 되돌린 기록과 남은 제안의 기록을 빼고, 새로 만든 항목을 되돌리면 그 항목을 지운다. 제안 기록은 되돌리지 못한다")
    void listsAndUndoesCreatedCapture() throws Exception {
        askedInThisTurn();
        call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야"));
        Long proposalId = memoryService.proposeUser(currentDad(), "취미", "등산을 좋아하지 않는다", dadRun.id()).id();
        captures.save(MemoryCapture.of(proposalId, dad.id(), conversation.id(), dadRun.id(), MemoryCaptureKind.PROPOSED, null, null, false));

        List<CapturedMemory> listed = captureService.capturesOf(currentDad(), conversation.id());
        assertThat(listed)
            .extracting(captured -> captured.capture().kind())
            .containsExactly(MemoryCaptureKind.CREATED);

        CapturedMemory created = listed.getFirst();
        captureService.undo(currentDad(), created.capture().id());

        assertThat(memories.findById(created.memory().id())).isEmpty();
        assertThat(captureService.capturesOf(currentDad(), conversation.id())).isEmpty();
        MemoryCapture proposal = capturesOfDad().stream().filter(capture -> capture.kind() == MemoryCaptureKind.PROPOSED).findFirst().orElseThrow();
        assertThatThrownBy(() -> captureService.undo(currentDad(), proposal.id()))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_REVISION_CONFLICT));
    }


    @Test
    @DisplayName("남의 기록은 되돌리지 못하고 없는 기록과 같은 응답이다")
    void hidesOthersCapture() throws Exception {
        askedInThisTurn();
        call(remember("다른 사람", "다른 사람은 홍길동이다", "다른 사람은 홍길동이야"));
        MemoryCapture capture = onlyCapture();
        CurrentUser other = new CurrentUser(dad.id() + 100_000, "other@example.com", "남", 1L, UserRole.MEMBER);

        assertThatThrownBy(() -> captureService.undo(other, capture.id()))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_NOT_FOUND));
    }


    @Test
    @DisplayName("모르는 키나 사용자를 바꾸려는 키는 인자 오류다")
    void rejectsUnknownArguments() throws Exception {
        ObjectNode arguments = remember("다른 사람", "다른 사람은 홍길동이다", null);
        arguments.put("user_id", 1);

        JsonNode response = body(send(signed(arguments)));

        assertThat(McpInvalidParams.is(response)).isTrue();
        assertThat(memoriesOfDad()).isEmpty();
    }


    private void askedInThisTurn() {
        askedInThisTurn(QUESTION);
    }


    private void askedInThisTurn(String text) {
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), text, Instant.now()));
        questions.link(dadRun.id(), question.id());
    }


    /** 새 root 의 실행을 만들고 사람의 질문을 잇는다. 그 root 를 돌려준다. */
    private String askedInNewRootRun() {
        String root = McpCallSigner.newRoot();
        AgentExecution run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), QUESTION, Instant.now()));
        questions.link(run.id(), question.id());
        return root;
    }


    private void toolStarted(String toolName) {
        toolStarted(dadRun.id(), ExecutionEventType.TOOL_STARTED, toolName);
    }


    private void toolStarted(Long executionId, ExecutionEventType type, String toolName) {
        toolStarted(executionId, type, toolName, null);
    }


    private void toolStarted(Long executionId, ExecutionEventType type, String toolName, String detail) {
        events.save(ExecutionEvent.builder()
            .executionId(executionId)
            .sequence((int)events.count() + 1000)
            .eventType(type)
            .toolName(toolName)
            .detail(detail)
            .occurredAt(Instant.now())
            .build());
    }


    private Conversation room() {
        return conversations.save(Conversation.startedForRoom(dad.id(), "기본 대화", dadRun.agentId(), Instant.now().minusSeconds(172_800)));
    }


    /** 기본 대화의 그 session 에서 그 시각에 돈 아침 브리핑 루트와, 메일을 읽은 맡긴 실행이다. */
    private void briefingThatReadMail(Conversation room, String session, Instant at) {
        AgentExecution root = executions.save(roomRun(room, session, at).hermesRunId("run-room-briefing-" + at.toEpochMilli()).build());
        ProactiveCheck check = ProactiveCheck.started(dad.id(), root.agentId(), room.id(), CheckTrigger.BRIEFING, true, at);
        check.attachRoot(root.id(), null);
        checks.save(check);
        AgentExecution child = executions.save(roomRun(room, McpCallSigner.newRoot(), at.plusSeconds(10))
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .hermesRunId("run-room-briefing-child-" + at.toEpochMilli())
            .build());
        toolStarted(child.id(), ExecutionEventType.TOOL_STARTED, "mcp__gmail__read_message");
    }


    /** 기본 대화의 그 session 에서 지금 사람이 보낸 turn 이다. 서명한 루트 session 을 돌려준다. */
    private String askedInRoom(Conversation room, String session) {
        AgentExecution run = executions.save(roomRun(room, session, Instant.now()).status(ExecutionStatus.RUNNING).build());
        ChatMessage question = messages.save(ChatMessage.fromUser(room.id(), dad.id(), QUESTION, Instant.now()));
        questions.link(run.id(), question.id());
        return session;
    }


    private AgentExecution.Builder roomRun(Conversation room, String session, Instant at) {
        return AgentExecution.builder()
            .userId(dad.id())
            .agentId(dadRun.agentId())
            .conversationId(room.id())
            .profileName(PROFILE)
            .hermesSessionId(session)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(at);
    }


    /** 그 루트 실행을 그 대화의 아침 브리핑 turn 으로 적는다. */
    private AgentExecution briefing(AgentExecution root) {
        ProactiveCheck check = ProactiveCheck.started(dad.id(), root.agentId(), conversation.id(), CheckTrigger.BRIEFING, true, Instant.now());
        check.attachRoot(root.id(), null);
        checks.save(check);
        return root;
    }


    /** 같은 대화에서 Hermes 로 보낸 다른 루트 실행이다. 질문 메시지는 잇지 않는다. */
    private AgentExecution otherRootRun(String runId) {
        return executions.save(AgentExecution.builder()
            .userId(dad.id())
            .agentId(dadRun.agentId())
            .conversationId(conversation.id())
            .profileName(PROFILE)
            .hermesSessionId(McpCallSigner.newRoot())
            .hermesRunId(runId)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build());
    }


    /** 그 실행을 예약 발화의 루트 실행으로 적는다. */
    private void scheduledRootRun(AgentExecution execution) {
        Task task = Task.create(dad.id(), execution.agentId(), "예약 작업", "정리해 줘", ConversationMode.NEW_PER_RUN, NotifyPolicy.NEVER);
        task.reschedule(TriggerType.CRON, "0 9 * * *", null, Instant.now().plusSeconds(3600));
        task.changeMissedPolicy(MissedPolicy.SKIP);
        Task saved = tasks.save(task);
        TaskRun run = TaskRun.queued(saved.id(), dad.id(), Instant.now(), Instant.now());
        run.start(Instant.now());
        run.succeed(execution.id(), Instant.now());
        taskRuns.save(run);
    }


    private void clear() {
        jdbc.update("DELETE FROM proactive_check WHERE root_execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)", PROFILE);
        jdbc.update(
            "DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)",
            PROFILE);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
    }


    private CurrentUser currentDad() {
        return new CurrentUser(dad.id(), dad.email(), "아빠", 1L, UserRole.ADMIN);
    }


    private ObjectNode remember(String title, String content, String evidence) {
        ObjectNode arguments = json.createObjectNode().put("title", title).put("content", content);
        if (evidence != null) {
            arguments.put("evidence", evidence);
        }
        return arguments;
    }


    private List<Memory> memoriesOfDad() {
        return memories.findAll().stream()
            .filter(memory -> dad.id().equals(memory.ownerUserId()))
            .toList();
    }


    private List<MemoryCapture> capturesOfDad() {
        return captures.findAll().stream()
            .filter(capture -> dad.id().equals(capture.userId()))
            .toList();
    }


    /** 하나뿐인 기억의 출처 표시 종류다. */
    private List<Kind> marks() {
        return onlyMemory().provenance().marks().stream().map(Mark::kind).toList();
    }


    /** 그 제목인 기억의 출처 표시 종류다. */
    private List<Kind> marksOf(String title) {
        return memoriesOfDad().stream().filter(memory -> memory.title().equals(title)).findFirst().orElseThrow()
            .provenance().marks().stream().map(Mark::kind).toList();
    }


    private Memory onlyMemory() {
        List<Memory> rows = memoriesOfDad();
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }


    private MemoryCapture onlyCapture() {
        List<MemoryCapture> rows = capturesOfDad();
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }


    private JsonNode call(ObjectNode arguments) throws Exception {
        return call(arguments, dadRoot);
    }


    private JsonNode call(ObjectNode arguments, String root) throws Exception {
        // 비슷한 주제로 돌려보내지면 모델처럼 같은 호출을 한 번 더 부른다. 같은 답에서 이미 보인 문서만 걸리면 만든다.
        // 이 클래스는 저장 규칙을 보므로 비슷한 주제 막기는 McpMemorySimilarTest 가 따로 본다
        JsonNode result = body(send(signed(arguments, root))).path("result");
        return similarFound(result) ? body(send(signed(arguments, root))).path("result") : result;
    }


    private static boolean similarFound(JsonNode result) {
        return result.path("content").path(0).path("text").asString().startsWith("saved=false status=similar_found\n");
    }


    private String signed(ObjectNode arguments) {
        return signed(arguments, dadRoot);
    }


    private String signed(ObjectNode arguments, String root) {
        return McpCallSigner.withContext(json.writeValueAsString(toolCall(arguments)), dadToken, root);
    }


    private ObjectNode toolCall(JsonNode arguments) {
        ObjectNode request = json.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        ObjectNode params = request.putObject("params");
        params.put("name", TOOL);
        params.set("arguments", arguments);
        return request;
    }


    private HttpResponse<String> send(String request) throws Exception {
        return client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + dadToken)
                .POST(HttpRequest.BodyPublishers.ofString(request))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    }


    private JsonNode body(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("본문: %s", response.body()).isEqualTo(200);
        return json.readTree(response.body());
    }


    private static String text(JsonNode result) {
        return result.path("content").get(0).path("text").asString();
    }
}
