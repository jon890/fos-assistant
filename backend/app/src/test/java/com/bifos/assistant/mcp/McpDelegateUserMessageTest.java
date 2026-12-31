package com.bifos.assistant.mcp;

import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.chat.attachment.config.AttachmentProperties;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateArguments;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code agent_delegate} 의 {@code with_user_message} 가 사용자가 보낸 글을 원문 그대로 파일로 넘기는지 실제 {@code /mcp} 경계에서
 * 확인한다(docs/features/connectors/career-evidence/design.md 의 「근거를 맡기는 길」).
 */
@BackendIntegrationTest
class McpDelegateUserMessageTest {
    private static final String SHARED = "original-shared";
    private static final String MINE = "original-mine";
    private static final String THEIRS = "original-theirs";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AgentTokenRepository tokenRepository;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    ChatAttachmentRepository attachments;

    @Autowired
    AttachmentProperties properties;

    @Autowired
    HermesRunsClient hermes;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser user;
    private String token;


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willAnswer(McpDelegateUserMessageTest::completed);
        for (String code : List.of(MINE, THEIRS)) {
            agents.findByCode(code).ifPresent(agents::delete);
        }
        attachments.deleteAll();
        tokenRepository.deleteAll();
        users.deleteAll();
        user = users.save(AppUser.of("original-a@example.com", "가", 1L, UserRole.MEMBER));
        AppUser other = users.save(AppUser.of("original-b@example.com", "나", 1L, UserRole.MEMBER));
        token = tokens.issue(SHARED, "shared").rawToken();
        agents.save(agent(MINE, user.id()));
        agents.save(agent(THEIRS, other.id()));
    }


    @Test
    @DisplayName("8,000자 사용자 메시지를 바이트 그대로 보낸 글.txt 로 저장하고 맡은 실행 입력에 그 경로를 적는다")
    void storesTheUserMessageVerbatimAndPassesItsPath() throws Exception {
        String original = ("경력 근거  \t첫 줄\r\n둘째 줄 🙂 ").repeat(1000).substring(0, AgentDelegateArguments.TASK_MAX_CHARS);
        String root = McpCallSigner.newRoot();
        AgentExecution parent = turn(root, original);

        JsonNode first = result(delegate(root, MINE, "근거로 받아 줘", true));
        JsonNode again = result(delegate(root, MINE, "한 번 더 받아 줘", true));

        List<ChatAttachment> saved = attachments.findByConversationIdOrderByIdAsc(parent.conversationId());
        assertThat(saved).singleElement().satisfies(row -> {
            assertThat(row.originalName()).isEqualTo(SentTextAttachments.NAME);
            assertThat(row.contentType()).isEqualTo("text/plain");
            assertThat(row.messageId()).isEqualTo(questions.messageIdOf(parent.id()).orElseThrow());
            assertThat(Files.readAllBytes(fileOf(row))).isEqualTo(original.getBytes(StandardCharsets.UTF_8));
        });
        String path = AttachmentStore.agentConversationDirectory(properties.agentRoot(), user.id(), parent.conversationId())
            + "/" + saved.getFirst().storedName();
        List<HermesRunCommand> received = awaitReceived(2);
        assertThat(received).allSatisfy(command -> assertThat(command.input()).contains("사용자가 보낸 글의 원문 파일: " + path));
        assertThat(first.path("execution_id").asLong()).isNotEqualTo(again.path("execution_id").asLong());
    }


    @Test
    @DisplayName("상한 길이의 지시도 원문 파일 안내를 붙여 맡긴다. 상한은 모델이 쓴 지시로만 잰다")
    void measuresOnlyTheWrittenTask() throws Exception {
        String root = McpCallSigner.newRoot();
        turn(root, "붙여 넣은 이력서");
        String task = "근".repeat(AgentDelegateArguments.TASK_MAX_CHARS);

        JsonNode delegated = result(delegate(root, MINE, task, true));

        assertThat(delegated.path("status").asString()).isIn("RUNNING", "SUCCEEDED");
        assertThat(awaitReceived(1)).singleElement()
            .satisfies(command -> assertThat(command.input()).contains("사용자가 보낸 글의 원문 파일: ").contains(task));
    }


    @Test
    @DisplayName("다른 사용자의 에이전트로는 첨부를 만들지 않고, 이미 있어도 경로를 넘기지 않고 거절한다")
    void rejectsTargetsThatCannotReceiveAttachments() throws Exception {
        String root = McpCallSigner.newRoot();
        AgentExecution parent = turn(root, "붙여 넣은 이력서");
        for (String target : List.of(THEIRS)) {
            assertRejected(delegate(root, target, "받아 줘", true), "NOT_ALLOWED");
        }
        assertThat(attachments.findByConversationIdOrderByIdAsc(parent.conversationId())).isEmpty();

        result(delegate(root, MINE, "받아 줘", true));
        awaitReceived(1);
        for (String target : List.of(THEIRS)) {
            assertRejected(delegate(root, target, "받아 줘", true), "NOT_ALLOWED");
        }
        assertThat(attachments.findByConversationIdOrderByIdAsc(parent.conversationId())).hasSize(1);
        assertThat(executions.countByRootExecutionIdAndDelegationKeyIsNotNull(parent.id())).isEqualTo(1);
    }


    @Test
    @DisplayName("사용자 메시지가 없는 루트는 거절하고, 인자를 끄거나 빼면 지금처럼 맡기며, boolean 이 아니면 인자 오류다")
    void rejectsRootsWithoutQuestionAndKeepsTheOldPath() throws Exception {
        String root = McpCallSigner.newRoot();
        Long agentId = agents.findByCode(MINE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "살펴보기", agentId, Instant.now()));
        AgentExecution parent = McpCallSigner.running(executions, user.id(), conversation.id(), SHARED, root);

        assertRejected(delegate(root, MINE, "받아 줘", true), "INVALID_INPUT");
        assertThat(executions.countByRootExecutionIdAndDelegationKeyIsNotNull(parent.id())).isZero();

        // 사람이 있는 대화의 맡김은 하위 작업 하나인 일이 되고, 가짜 Hermes 가 곧 끝내므로 끝났을 수도 있다.
        assertThat(result(delegate(root, MINE, "그냥 맡김", false)).path("status").asString()).isIn("RUNNING", "SUCCEEDED");
        ObjectNode plain = json.createObjectNode().put("agent_code", MINE).put("task", "빼고 맡김");
        assertThat(result(send(toolCall(plain, root))).path("status").asString()).isIn("RUNNING", "SUCCEEDED");
        assertThat(attachments.findByConversationIdOrderByIdAsc(conversation.id())).isEmpty();

        ObjectNode wrong = json.createObjectNode().put("agent_code", MINE).put("task", "잘못").put("with_user_message", "yes");
        JsonNode error = json.readTree(send(toolCall(wrong, root)).body());
        assertThat(McpInvalidParams.is(error)).as(error.toString()).isTrue();
    }


    @Test
    @DisplayName("비서가 쓴 제안을 눌러 시작한 글은 사용자의 원문 파일로 넘기지 않고, 함께 보낸 사용자의 글만 담는다")
    void leavesOutTextWrittenByTheAssistant() throws Exception {
        String written = "탄산수를 주문해 줘";
        String typed = "라임 맛으로 부탁해";
        SentParts.Part proposal = new SentParts.Part(1L, written.length(), Instant.now(), null, ResumeRef.proposal(UUID.randomUUID()));
        String pressed = McpCallSigner.newRoot();
        AgentExecution only = turn(pressed, written, new SentParts(List.of(proposal)));

        assertRejected(delegate(pressed, MINE, "받아 줘", true), "INVALID_INPUT");
        assertThat(attachments.findByConversationIdOrderByIdAsc(only.conversationId())).isEmpty();
        assertThat(result(delegate(pressed, MINE, "그냥 맡김", false)).path("status").asString()).isIn("RUNNING", "SUCCEEDED");

        String merged = McpCallSigner.newRoot();
        AgentExecution both = turn(merged, written + PendingMessages.SEPARATOR + typed,
            new SentParts(List.of(proposal, new SentParts.Part(2L, typed.length(), Instant.now()))));
        result(delegate(merged, MINE, "받아 줘", true));
        assertThat(attachments.findByConversationIdOrderByIdAsc(both.conversationId())).singleElement()
            .satisfies(row -> assertThat(Files.readString(fileOf(row))).isEqualTo(typed));
    }


    private AgentExecution turn(String root, String text) {
        return turn(root, text, null);
    }


    private AgentExecution turn(String root, String text, SentParts parts) {
        Long agentId = agents.findByCode(MINE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "근거", agentId, Instant.now()));
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), user.id(), text, Instant.now()).withSentParts(parts));
        AgentExecution parent = McpCallSigner.running(executions, user.id(), conversation.id(), SHARED, root);
        questions.link(parent.id(), question.id());
        return parent;
    }


    @Test
    @DisplayName("HTTP 단일 위임의 선택 브리프는 대기하지 않고 원문을 넘길 권한도 얻지 않는다")
    void optionalBriefThroughSignedHttpCall() throws Exception {
        String root = McpCallSigner.newRoot();
        AgentExecution parent = turn(root, "합성 사용자의 원문");
        ObjectNode arguments = json.createObjectNode().put("agent_code", MINE).put("task", "합성 조회").put("wait", false);
        arguments.putObject("brief").put("goal", "합성 목표").put("constraints", "외부 변경 금지");
        JsonNode result = result(send(toolCall(arguments, root)));
        assertThat(result.path("status").asString()).isIn("RUNNING", "SUCCEEDED");
        assertThat(awaitReceived(1)).singleElement().satisfies(command -> assertThat(command.input())
            .contains("합성 조회", "합성 목표", "외부 변경 금지").doesNotContain("사용자가 보낸 글의 원문 파일"));
        assertThat(attachments.findByConversationIdOrderByIdAsc(parent.conversationId())).isEmpty();
        ObjectNode invalid = json.createObjectNode().put("agent_code", MINE).put("task", "합성 조회");
        invalid.putObject("brief").put("authorization", true);
        assertThat(McpInvalidParams.is(json.readTree(send(toolCall(invalid, root)).body()))).isTrue();
    }


    private Agent agent(String code, Long owner) {
        return Agent.of(code, code, "profile-of-" + code, "http://agent-runtime.test/p/" + code, CostMode.API,
            CredentialScope.DEDICATED, owner);
    }


    private Path fileOf(ChatAttachment row) {
        return Path.of(properties.root()).toAbsolutePath().resolve("users")
            .resolve(AttachmentStore.userDirectoryKey(row.uploadedByUserId()))
            .resolve(row.conversationId().toString())
            .resolve(row.storedName());
    }


    private HttpResponse<String> delegate(String root, String code, String task, boolean withUserMessage) throws Exception {
        ObjectNode arguments = json.createObjectNode().put("agent_code", code).put("task", task).put("with_user_message", withUserMessage);
        return send(toolCall(arguments, root));
    }


    private String toolCall(ObjectNode arguments, String root) {
        arguments.set("_fos_ctx", McpCallSigner.context(token, "agent_delegate", root, root, "call_" + UUID.randomUUID()));
        ObjectNode params = json.createObjectNode();
        params.put("name", "agent_delegate");
        params.set("arguments", arguments);
        ObjectNode request = json.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        request.set("params", params);
        return json.writeValueAsString(request);
    }


    private HttpResponse<String> send(String request) throws Exception {
        return client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(request))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    }


    private JsonNode result(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("HTTP 상태, 본문: %s", response.body()).isEqualTo(200);
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", result).isFalse();
        return json.readTree(result.path("content").get(0).path("text").asString());
    }


    private void assertRejected(HttpResponse<String> response, String code) {
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", result).isTrue();
        assertThat(json.readTree(result.path("content").get(0).path("text").asString()).path("code").asString()).isEqualTo(code);
    }


    /** 맡긴 실행은 가상 스레드에서 Hermes 에 제출된다. 제출이 그 수만큼 쌓일 때까지만 본다. */
    private List<HermesRunCommand> awaitReceived(int count) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (stub().received().size() < count) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("제출이 " + count + " 건 쌓이지 않았다: " + stub().received().size());
            }
            Thread.sleep(10);
        }
        return stub().received();
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    private static HermesRunResult completed(HermesRunCommand command) {
        return HermesRunResult.of("run-" + UUID.randomUUID(), command.sessionId(), "completed", "받았다", "example-model",
            "example-provider", new TokenUsage(3L, 0L, 2L, 5L));
    }
}
