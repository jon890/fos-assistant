package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.TestPrimaryAgents;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.ModelVisibilityService;
import com.bifos.assistant.user.infra.repository.GroupSettingRepository;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.hermes.infra.client.HermesModelClient;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.StubHermesRunsClient.SessionLookup;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.dto.ReasoningCapability;
import com.bifos.assistant.hermes.application.dto.ReasoningCapability.Support;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConversationTierChoice;
import com.bifos.assistant.testsupport.SamplePriceCatalog;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 실행이 대화가 고른 칸의 모델과 effort 로 Hermes 를 부르고, 실제로 돈 모델을 적고, 막혀도 넘기지 않는 것을 본다.
 *
 * <p>한 provider 안에서 계정을 돌려 쓰는 것은 Hermes 가 이미 하므로 검사하지 않는다.
 */
@BackendIntegrationTest
@SamplePriceCatalog
class ModelSelectionTest {

    private static final String AGENT_CODE = "selection";

    /** 그 provider 의 계정이 전부 막혔을 때 Hermes 가 돌려주는 글이다. 실측한 문장이다. */
    private static final String BLOCKED_ERROR = HermesRunResult.PROVIDER_AUTH_FAILED_PREFIX
        + " No Codex credentials stored. Run `hermes auth` to authenticate.";

    /** reasoning 끄기를 받는다고 Hermes 가 밝힌 모델이다. */
    private static final String CAN_DISABLE_MODEL = "example-model-off";

    /** reasoning 끄기 지원을 Hermes 가 밝히지 않은 모델이다. */
    private static final String DISABLE_UNKNOWN_MODEL = "example-model-unsaid";

    /** reasoning 끄기를 받지 않는다고 Hermes 가 밝힌 모델이다. */
    private static final String CANNOT_DISABLE_MODEL = "example-model-on";

    /**
     * Hermes 가 늘 답하는 목록이다. profile 의 기본 모델이 {@code example-provider} 의 {@code example-model} 이다.
     *
     * <p>목록은 profile 마다 10분 동안 메모리에 남으므로 끄기 지원이 {@code SUPPORTED}, {@code UNKNOWN},
     * {@code UNSUPPORTED} 인 모델을 한 목록에 모두 둔다. {@code example-model} 은 항목이 없어 {@code UNKNOWN} 으로 읽힌다.
     */
    private static final HermesModelCatalog PROFILE_CATALOG = new HermesModelCatalog(
        "example-provider",
        "example-model",
        List.of(new HermesModelCatalog.Provider(
            "example-provider",
            "example-provider",
            List.of("example-model", CAN_DISABLE_MODEL, DISABLE_UNKNOWN_MODEL, CANNOT_DISABLE_MODEL),
            Map.of(
                CAN_DISABLE_MODEL,
                new ReasoningCapability(Support.SUPPORTED, Support.SUPPORTED),
                DISABLE_UNKNOWN_MODEL,
                new ReasoningCapability(Support.SUPPORTED, Support.UNKNOWN),
                CANNOT_DISABLE_MODEL,
                new ReasoningCapability(Support.SUPPORTED, Support.UNSUPPORTED)))));

    /** 가격표에 있는 모델로 돌았다면 금액이 나오는 사용량이다. */
    private static final TokenUsage PRICED_USAGE = new TokenUsage(1_000L, 0L, 500L, 1_500L);

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    ModelVisibilityService visibility;

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    ModelSettingStore settings;

    @Autowired
    GroupSettingRepository groupSettings;

    @Autowired
    TransactionTemplate transactions;

    /**
     * profile 의 기본 모델을 읽는 길이다. 숨김이 있는 그룹의 기본값 실행만 이 목록을 읽는다.
     *
     * <p>읽은 목록은 Spring context 가 사는 동안 메모리에 남는다. 그래서 검사마다 다른 목록을 주지 않고 늘 같은
     * 목록을 답하게 한다. 어느 검사가 먼저 읽어도 결과가 같다.
     */
    @Autowired
    HermesModelClient modelClient;

    private CurrentUser user;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        when(modelClient.readCatalog(anyString(), anyString())).thenReturn(PROFILE_CATALOG);
        // 칸 모델이 목록에 없으면 실행이 목록을 한 번 다시 읽는다. 다시 읽어도 없으면 그 값 그대로 보낸다.
        when(modelClient.readCatalog(anyString(), anyString(), anyBoolean())).thenReturn(PROFILE_CATALOG);
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        conversations.deleteAll();
        agents.findByCode(AGENT_CODE).ifPresent(agents::delete);
        users.findByEmail("selection@example.com").ifPresent(users::delete);

        AppUser saved = users.save(AppUser.of("selection@example.com", "고름", 1L, UserRole.MEMBER));
        user = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        primaries.make(saved, agents.save(Agent.of(
            AGENT_CODE,
            "고름",
            AGENT_CODE,
            "http://agent-runtime.test/p/" + AGENT_CODE,
            CostMode.API,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            saved.id())));
    }


    @AfterEach
    void tearDown() {
        // 칸 정의는 그룹 설정 줄이라 같은 그룹을 쓰는 다른 검사에 남는다.
        ConversationTierChoice.clear(groupSettings, transactions, user.groupId());
    }


    @Test
    @DisplayName("고르지 않은 대화는 profile 의 기본 provider 와 모델을 적어 보내고 effort 는 뺀다")
    void unchosenConversationNamesProfileDefaultWithoutEffort() {
        stub().willReturn(succeeded("run-1", "sess-1"));

        ChatTurn turn = chat.send(user, null, "안녕", AGENT_CODE);

        assertThat(stub().received()).singleElement().satisfies(command -> {
            assertThat(command.provider()).as("provider").isEqualTo("example-provider");
            assertThat(command.model()).as("model").isEqualTo("example-model");
            assertThat(command.reasoningEffort()).as("reasoning effort").isNull();
        });
        assertThat(executions.findById(turn.executionId()).orElseThrow().reasoningEffort())
            .isNull();
    }


    @Test
    @DisplayName("모델과 effort 를 고르면 요청에 셋이 실리고 실행 줄에 effort 가 남는다")
    void choosingModelAndEffortCarriesAllThreeAndRecordsEffortInRunRow() {
        Long conversationId = conversationChoosing(new ModelChoice("anthropic", "example-model-large", "high"));
        stub().willReturn(succeeded("run-1", "sess-1"));

        ChatTurn turn = chat.send(user, conversationId, "안녕", null);

        assertThat(stub().received()).singleElement().satisfies(command -> {
            assertThat(command.provider()).isEqualTo("anthropic");
            assertThat(command.model()).isEqualTo("example-model-large");
            assertThat(command.reasoningEffort()).isEqualTo("high");
        });
        AgentExecution execution = executions.findById(turn.executionId()).orElseThrow();
        assertThat(execution.reasoningEffort()).isEqualTo("high");
        assertThat(execution.provider()).isEqualTo("anthropic");
        assertThat(execution.model()).isEqualTo("example-model-large");
    }


    /** 실행 조회의 {@code model} 이 아니라 세션 조회의 값이 기록돼야 한다. */
    @Test
    @DisplayName("세션이 고른 것과 다른 모델을 답하면 그 값을 적는다")
    void recordsModelWhenSessionAnswersOtherThanChosen() {
        Long conversationId = conversationChoosing(new ModelChoice("anthropic", "example-model-large", "low"));
        stub().willReturn(succeeded("run-1", "sess-1"));
        stub().willReportSessionRuntime(new SessionRuntime("example-provider/example-model-c", "nvidia"));

        ChatTurn turn = chat.send(user, conversationId, "안녕", null);

        AgentExecution execution = executions.findById(turn.executionId()).orElseThrow();
        assertThat(execution.model()).isEqualTo("example-provider/example-model-c");
        assertThat(execution.provider()).isEqualTo("nvidia");
        assertThat(execution.reasoningEffort()).isEqualTo("low");
        assertThat(stub().sessionLookups()).extracting(SessionLookup::sessionId).containsExactly("sess-1");
    }


    @Test
    @DisplayName("고르지 않고 보냈고 세션이 답하지 못하면 요청한 profile 기본 모델을 적고, 가격을 모르는 모델이라 금액은 비운다")
    void recordsRequestedDefaultWithoutAmountWhenSessionIsSilent() {
        stub().willReturn(succeeded("run-1", "sess-1"));
        stub().willReportSessionRuntime(null);

        ChatTurn turn = chat.send(user, null, "안녕", AGENT_CODE);

        AgentExecution execution = executions.findById(turn.executionId()).orElseThrow();
        assertThat(execution.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(execution.provider()).as("provider").isEqualTo("example-provider");
        assertThat(execution.model()).as("model").isEqualTo("example-model");
        assertThat(execution.estimatedCostMicros()).as("estimated cost").isNull();
    }


    @Test
    @DisplayName("세션이 provider 를 주지 않아도 실행의 runtime 으로 provider 와 모델을 적는다")
    void recordsProviderAndModelFromRuntimeEvenIfSessionGivesNoProvider() {
        // v0.21.5 의 세션 조회는 model 만 주고 provider 를 주지 않는다. 실행 조회의 runtime 이 실제로 돈 값을 준다.
        stub().willReturn(new HermesRunResult(
            "run-1",
            "sess-1",
            "completed",
            "네",
            "dad",
            null,
            null,
            PRICED_USAGE,
            new SessionRuntime("example-model-large", "anthropic")));
        stub().willReportSessionRuntime(new SessionRuntime("example-model-large", null));

        ChatTurn turn = chat.send(user, null, "안녕", AGENT_CODE);

        AgentExecution execution = executions.findById(turn.executionId()).orElseThrow();
        assertThat(execution.provider()).isEqualTo("anthropic");
        assertThat(execution.model()).isEqualTo("example-model-large");
        assertThat(execution.estimatedCostMicros())
            .as("provider 와 모델을 알면 금액을 적는다")
            .isNotNull();
    }


    @Test
    @DisplayName("기본값으로 보냈어도 세션이 답하면 그 모델로 금액을 적는다")
    void recordsAmountByModelWhenSessionAnswersEvenIfSentWithDefault() {
        stub().willReturn(succeeded("run-1", "sess-1"));
        stub().willReportSessionRuntime(new SessionRuntime("example-model-large", "anthropic"));

        ChatTurn turn = chat.send(user, null, "안녕", AGENT_CODE);

        AgentExecution execution = executions.findById(turn.executionId()).orElseThrow();
        assertThat(execution.provider()).isEqualTo("anthropic");
        assertThat(execution.model()).isEqualTo("example-model-large");
        assertThat(execution.estimatedCostMicros()).as("estimated cost").isNotNull();
    }


    @Test
    @DisplayName("provider 가 막히면 넘기지 않고 PROVIDER BLOCKED 로 실패한다")
    void providerBlockedFailsAsProviderBlockedWithoutFallback() {
        Long conversationId = conversationChoosing(new ModelChoice("openai-codex", "example-model", null));
        stub().willReturnInOrder(blocked("run-1", "sess-1"), succeeded("run-2", "sess-1"));

        assertThatThrownBy(() -> chat.send(user, conversationId, "안녕", null))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.PROVIDER_BLOCKED);

        assertThat(stub().received()).as("Hermes 를 부른 횟수").hasSize(1);
        List<AgentExecution> recorded = executions.findByUserIdOrderByIdDesc(user.id(), PageRequest.of(0, 10));
        assertThat(recorded).singleElement().satisfies(failed -> {
            assertThat(failed.status()).isEqualTo(ExecutionStatus.FAILED);
            assertThat(failed.errorCode()).isEqualTo("PROVIDER_BLOCKED");
            assertThat(failed.provider()).isEqualTo("openai-codex");
        });
        List<ExecutionEvent> events = executionEvents.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(
            List.of(recorded.getFirst().id()));
        assertThat(events)
            .extracting(ExecutionEvent::eventType)
            .doesNotContain(ExecutionEventType.PROVIDER_SWITCHED)
            .contains(ExecutionEventType.RUN_FAILED);
    }


    @Test
    @DisplayName("스트리밍에서 막혀도 넘김 알림과 조각 지우기를 보내지 않는다")
    void blockedInStreamingSendsNoFallbackNoticeNorChunkClear() {
        Long conversationId = conversationChoosing(new ModelChoice("openai-codex", "example-model", null));
        stub().willReturn(blocked("run-1", "sess-1"));

        List<ChatEvent> relayed = new ArrayList<>();
        assertThatThrownBy(() -> chat.stream(user, conversationId, "안녕", null, relayed::add))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.PROVIDER_BLOCKED);

        assertThat(relayed).extracting(ChatEvent::type).contains("started").doesNotContain("switched", "reset");
    }


    @Test
    @DisplayName("다른 실패는 넘기지 않고 한 번만 실패한다")
    void otherFailuresFailOnceWithoutFallback() {
        stub().willReturn(new HermesRunResult(
            "run-1",
            "sess-1",
            "failed",
            null,
            "example-model",
            "openai-codex",
            "HTTP 404: 404 page not found",
            TokenUsage.empty()));

        assertThatThrownBy(() -> chat.send(user, null, "안녕", AGENT_CODE))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_RUN_FAILED);

        assertThat(stub().received()).hasSize(1);
    }


    @Test
    @DisplayName("선택을 바꾼 뒤 이어 보내면 바꾼 값이 실린다")
    void changedChoiceIsCarriedWhenContinuingAfterChange() {
        Long conversationId = conversationChoosing(new ModelChoice("anthropic", "example-model-large", "high"));
        stub().willReturn(succeeded("run-1", "sess-1"));
        chat.send(user, conversationId, "안녕", null);

        ConversationTierChoice.defineAndChoose(
            settings, conversations, transactions, user.groupId(), user.id(), conversationId,
            ModelTier.INSTANT, new ModelChoice("openai-codex", "example-model", "low"));
        chat.send(user, conversationId, "하나 더", null);

        assertThat(stub().received()).hasSize(2);
        assertThat(stub().received().getLast()).satisfies(command -> {
            assertThat(command.provider()).isEqualTo("openai-codex");
            assertThat(command.model()).isEqualTo("example-model");
            assertThat(command.reasoningEffort()).isEqualTo("low");
        });
    }


    @Test
    @DisplayName("칸이 모두 비고 profile 에 실제 기본 모델도 없으면 제출하지 않고 MODEL_NOT_CONFIGURED 로 실패한 실행 줄을 남긴다")
    void recordsFailedRunWhenNoModelIsConfigured() {
        HermesModelCatalog empty = new HermesModelCatalog(null, null, List.of());
        when(modelClient.readCatalog(anyString(), anyString())).thenReturn(empty);
        when(modelClient.readCatalog(anyString(), anyString(), anyBoolean())).thenReturn(empty);
        Long conversationId = freshRoom(user).id();

        assertThatThrownBy(() -> chat.send(user, conversationId, "안녕", null))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.MODEL_NOT_CONFIGURED);

        assertThat(stub().received()).as("Hermes 에 제출한 수").isEmpty();
        assertThat(executions.findByUserIdOrderByIdDesc(user.id(), PageRequest.of(0, 10)))
            .singleElement()
            .satisfies(failed -> {
                assertThat(failed.status()).isEqualTo(ExecutionStatus.FAILED);
                assertThat(failed.errorCode()).isEqualTo(ErrorCode.MODEL_NOT_CONFIGURED.name());
            });
    }


    @Test
    @DisplayName("profile 의 기본 모델을 숨기면 칸이 모두 빈 실행을 제출하지 않고 MODEL HIDDEN 으로 남기며 숨김을 비우면 다시 돈다")
    void rejectsDefaultRunWhileProfileDefaultModelIsHiddenAndRunsAgainAfterUnhiding() {
        Long conversationId = freshRoom(user).id();
        stub().willReturn(succeeded("run-1", "sess-1"));
        visibility.save(admin(), List.of(new HiddenModels.Entry("example-provider", "example-model")));
        try {
            assertThatThrownBy(() -> chat.send(user, conversationId, "안녕", null))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.MODEL_HIDDEN);

            assertThat(stub().received()).as("숨긴 동안 Hermes 에 제출한 수").isEmpty();
            assertThat(executions.findByUserIdOrderByIdDesc(user.id(), PageRequest.of(0, 10)))
                .singleElement()
                .satisfies(failed -> {
                    assertThat(failed.status()).isEqualTo(ExecutionStatus.FAILED);
                    assertThat(failed.errorCode()).isEqualTo(ErrorCode.MODEL_HIDDEN.name());
                });
        } finally {
            // 이 그룹은 다른 검사도 쓴다. 숨김이 남으면 그 검사들의 기본값 실행이 막힌다.
            visibility.save(admin(), List.of());
        }

        ChatTurn turn = chat.send(user, conversationId, "안녕", null);

        assertThat(executions.findById(turn.executionId()).orElseThrow().status())
            .isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(stub().received()).singleElement().satisfies(command -> {
            assertThat(command.provider()).as("provider").isEqualTo("example-provider");
            assertThat(command.model()).as("model").isEqualTo("example-model");
        });
    }


    @Test
    @DisplayName("요청 effort 는 none 을 받고 minimal 은 VALIDATION FAILED 로 거절한다")
    void acceptsNoneAndRejectsMinimalAsRequestEffort() {
        assertThat(ModelChoice.of("example-provider", CAN_DISABLE_MODEL, "none").reasoningEffort())
            .isEqualTo("none");
        assertThatThrownBy(() -> ModelChoice.of("example-provider", CAN_DISABLE_MODEL, "minimal"))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }


    /** 빈 대화를 만들고 {@code choice} 를 가리키는 HIGH 칸을 고른다. 화면이 첫 메시지 전에 칸을 고를 때와 같은 상태다. */
    private Long conversationChoosing(ModelChoice choice) {
        Conversation conversation = freshRoom(user);
        ConversationTierChoice.defineAndChoose(
            settings, conversations, transactions, user.groupId(), user.id(), conversation.id(), ModelTier.HIGH, choice);
        return conversation.id();
    }


    private static HermesRunResult succeeded(String runId, String sessionId) {
        return HermesRunResult.of(runId, sessionId, "completed", "네", "example-model", null, PRICED_USAGE);
    }


    private static HermesRunResult blocked(String runId, String sessionId) {
        return new HermesRunResult(
            runId, sessionId, "failed", null, "example-model", null, BLOCKED_ERROR, TokenUsage.empty());
    }


    /** 숨김을 바꾸는 관리자다. 숨김은 그룹 설정이라 같은 그룹이면 된다. */
    private CurrentUser admin() {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), UserRole.ADMIN);
    }


    /**
     * 이 사용자의 기본 대화를 새로 하나 둔다. 사람이 보낼 수 있는 대화는 기본 대화뿐이고, 기본 대화는 번호가 가장 큰 것을 쓰므로
     * 부를 때마다 앞 대화와 섞이지 않는 새 대화가 된다.
     */
    private Conversation freshRoom(CurrentUser user) {
        Conversation room = chat.openRoom(user);
        return conversations.save(Conversation.startedForRoom(user.id(), "", room.agentId(), Instant.now()));
    }
}
