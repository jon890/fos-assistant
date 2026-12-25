package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 개인 구독 범주 실행이 Hermes 실패 글로 끝나면 실행 줄은 실패이고 대화에 종류별 안내가 남으며 다시 보내지 않는다(Claude 구독 스펙 REQ7).
 *
 * <p>실패 글은 고정 Hermes 와 provider 플러그인에서 잰 글(hermes/docs/contract/upgrade.md 「보조 호출과 하위 에이전트의 provider」)이고, 가짜
 * Hermes 는 실제처럼 그 글을 {@code output} 에 담아 실패로 답한다(rule-63). 패턴과 안내는 저장소의 선언 파일 그대로다.
 */
@BackendIntegrationTest
class ChatTurnRunnerPersonalFailureTest {

    private static final Path DECLARATION = Path.of("..", "hermes", "model-providers", "claude-subscription", "provider.json");

    @Autowired
    ChatService chat;

    @Autowired
    ModelTierService modelTiers;

    @Autowired
    ModelProviderDeclarations declarations;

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

    @Autowired
    ExecutionEventRepository executionEvents;

    private CurrentUser dad;


    @BeforeEach
    void setUp() throws IOException {
        stub().reset();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        AppUser user = users.save(AppUser.of("personal-failure@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        primaries.make(dad, agents.save(Agent.of("dad", "dad", "dad", "http://agent-runtime.test/p/dad",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id())));
        ModelProviderDeclaration declaration = repositoryDeclaration();
        doReturn(Optional.of(declaration)).when(declarations).find(declaration.id());
        doReturn(new ResolvedModelTier(ModelChoice.of(declaration.hermesProvider(), "sonnet", null), ModelTier.MEDIUM, declaration.id()))
            .when(modelTiers).resolve(any(), any(), any());
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
        한도와 재설정 시각 | Claude plan limit reached: a plan window has reached the 95% extra_usage_reserve_percent. The plan limit resets at 2100-01-01T00:00:00Z. | Claude 구독 한도를 다 썼어요. 1월 1일 09:00 뒤에 다시 쓸 수 있어요.
        괄호 안의 재설정 시각 | Claude plan limit reached (resets at 2100-01-01T00:00:00Z): a plan window has reached the 95% extra_usage_reserve_percent, so the request was not sent. | Claude 구독 한도를 다 썼어요. 1월 1일 09:00 뒤에 다시 쓸 수 있어요.
        HTTP 번호 없이 온 로그인 없음 | Claude Code isn't signed in where Hermes runs it. Sign in with `claude auth login`, then send your message again. | Claude 구독 토큰이 끝났거나 맞지 않아요. 설정의 AI 구독에서 다시 넣어 주세요.
        세션 한도 | rate-limited every one of 3 attempts. Provider said: HTTP 429: Native API error: You've hit your session limit | Claude 구독 한도를 다 썼어요. 한도가 다시 채워진 뒤에 써 주세요.
        결제 | Billing or credits exhausted: HTTP 402: Native API error: Your credit balance is too low | Claude 결제 상태를 확인해 주세요.
        인증 | rejected your sign-in. Provider said: HTTP 401: Claude Code is installed but has no usable login | Claude 구독 토큰이 끝났거나 맞지 않아요. 설정의 AI 구독에서 다시 넣어 주세요.
        과부하 | overloaded on all 3 attempts. Provider said: HTTP 529: Native API error: Overloaded | Claude 가 지금 붐벼요. 잠시 뒤 다시 보내 주세요.
        로그인 격리, 토큰 없는 사용자라 알리지 않음 | rejected your sign-in. Provider said: HTTP 401: This profile has no Claude login of its own, and this Hermes install is set to isolate profile logins (isolate_profile_logins), so it may not use the login of the profile this Hermes process was started for. | Claude 구독을 지금 쓸 수 없어요.
        원인을 가리지 못한 연결 실패 | ⚠️ I couldn't connect to the AI model service, so this message wasn't processed. Use /login to sign in again, or /model to pick a different model. If it keeps failing, run `hermes doctor` on the host. | Claude 구독에 연결하지 못했어요. 잠시 뒤 다시 보내 보고, 계속되면 관리자에게 알려 주세요.
        """)
    @DisplayName("개인 구독 실행의 실패 글마다 대화에 그 안내가 남고 실행은 실패이며 Hermes 요청은 한 번이다")
    void personalFailureLeavesKindNotice(String name, String output, String notice) {
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "failed", output, "sonnet", null, TokenUsage.empty()));
        Long conversationId = freshRoom().id();

        assertThatThrownBy(() -> chat.send(dad, conversationId, "안녕", null, List.of()))
            .isInstanceOf(ApiException.class)
            .satisfies(ex -> assertThat(((ApiException)ex).code()).isEqualTo(ErrorCode.HERMES_RUN_FAILED));

        assertThat(stub().received()).hasSize(1);
        assertThat(executions.findAll()).extracting(AgentExecution::status).containsExactly(ExecutionStatus.FAILED);
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId)).extracting(ChatMessage::content).contains(notice);
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
        맞는 패턴 없음 | Native request failed: error_max_turns
        """)
    @DisplayName("맞는 패턴이 없는 실패는 지금 일반 실패 그대로이고 안내 줄을 더하지 않는다")
    void unmatchedFailureAddsNoNotice(String name, String output) {
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "failed", output, "sonnet", null, TokenUsage.empty()));
        Long conversationId = freshRoom().id();
        int before = messages.findByConversationIdOrderByIdAsc(conversationId).size();

        assertThatThrownBy(() -> chat.send(dad, conversationId, "안녕", null, List.of())).isInstanceOf(ApiException.class);

        // 질문 한 줄만 늘고 안내 줄은 없다
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId)).hasSize(before + 1);
    }


    /** 저장소의 선언 파일에서 Control Plane 이 읽는 칸을 그대로 옮긴다. */
    private static ModelProviderDeclaration repositoryDeclaration() throws IOException {
        JsonNode root = JsonMapper.builder().build().readTree(Files.readString(DECLARATION));
        List<ModelProviderDeclaration.Failure> failures = new ArrayList<>();
        for (JsonNode failure : root.get("failures")) {
            failures.add(new ModelProviderDeclaration.Failure(
                ModelProviderDeclaration.FailureKind.valueOf(failure.get("kind").asText()),
                failure.get("pattern").asText(), failure.get("notice").asText()));
        }
        return new ModelProviderDeclaration(root.get("id").asText(), root.get("categoryName").asText(),
            root.get("providerLabel").asText(), root.get("hermesProvider").asText(),
            List.of(new ModelProviderDeclaration.Model("sonnet", "Sonnet", List.of("low"))), List.of(), true, null, null, failures);
    }


    private Conversation freshRoom() {
        Conversation room = chat.openRoom(dad);
        return conversations.save(Conversation.startedForRoom(dad.id(), "", room.agentId(), Instant.now()));
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
