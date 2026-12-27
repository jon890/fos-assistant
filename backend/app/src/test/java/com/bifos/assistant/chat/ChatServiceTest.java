package com.bifos.assistant.chat;

import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.chat.turn.application.ContinuedRuns;
import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.testsupport.ConversationTierChoice;

import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.memory.application.MemoryTexts;
import com.bifos.assistant.memory.MemorySummaryRows;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentIntroduction;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.ArtifactService;
import com.bifos.assistant.chat.artifact.application.WorkFolderNotice;
import com.bifos.assistant.chat.turn.domain.AskFormat;
import com.bifos.assistant.chat.turn.application.dto.TaskStepsGuide;
import com.bifos.assistant.chat.turn.application.dto.ActivityUse;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.turn.application.dto.SkillCommand;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.user.domain.GroupSetting;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.user.infra.repository.GroupSettingRepository;
import com.bifos.assistant.chat.turn.presentation.ChatController;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.context.application.AssistantNameInstructions;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.library.application.dto.SkillList;
import com.bifos.assistant.skill.library.application.dto.SkillListItem;
import com.bifos.assistant.skill.library.application.service.SkillService;
import com.bifos.assistant.skill.library.application.dto.SkillSource;
import com.bifos.assistant.skill.library.application.dto.SkillsChanged;
import com.bifos.assistant.skill.usage.domain.entity.ExecutionSkillUse;
import com.bifos.assistant.skill.usage.domain.type.SkillUseSource;
import com.bifos.assistant.skill.usage.infra.repository.ExecutionSkillUseRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.worktree.application.WorkTreeSection;
import com.bifos.assistant.context.application.TurnDate;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.application.ToolTraceWriter;
import com.bifos.assistant.usage.execution.application.dto.ToolTrace;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionContextSource;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.EventObservation;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionContextSourceRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.Timestamp;

@BackendIntegrationTest
class ChatServiceTest {
    /** 작업이 없는 사용자의 turn 전용 지시에 붙는 작업 보드 구역이다(work-tree 설계 「매 실행 구역(PR1)」). */
    private static final String EMPTY_WORK = WorkTreeSection.TITLE + "\n\n" + WorkTreeSection.EMPTY;

    private static final String STEPS_GUIDE = TaskStepsGuide.appendTo(null, InstructionTestSupport.sets().current());

    /** turn 을 열 때 낸 사건을 본다. 화면 넘기기 카드가 이 사건으로 닫힌다. */
    @Autowired
    TestPrimaryAgents primaries;

    /** 켜진 스킬 캐시의 보관 시간을 검사가 옮긴다. */
    @Autowired
    TestClock clock;

    @Autowired
    ChatService chat;

    @Autowired
    ToolTraceWriter toolTraces;
    /** 결과물 폴더 단락의 문구는 {@code ArtifactTest} 가 글자 그대로 견준다. 여기서는 그 단락을 받아 쓴다. */
    @Autowired
    ArtifactService artifactService;

    @Autowired
    ChatController controller;

    @Autowired
    ConversationAccess access;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ConversationWriter conversationWriter;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ModelSettingStore modelSettings;

    @Autowired
    GroupSettingRepository groupSettings;

    @Autowired
    ModelTierService modelTiers;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionContextSourceRepository contextSources;

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryRepository memoryRepository;

    @Autowired
    HermesRunsClient hermes;

    /** 실행 사건을 검사하려면 스트림을 우리가 열어 주어야 한다. */
    @Autowired
    HermesRunEventStream eventStream;

    /** 저장이 실패해도 대화가 이어지는지 보려면 저장소가 던지게 만들 수 있어야 한다. */
    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    ExecutionSkillUseRepository skillUses;

    /** 스킬 커맨드가 확인하는 켜진 스킬 목록을 테스트가 정한다. Hermes 대시보드를 부르지 않는다. */
    @Autowired
    SkillService skillService;

    @Autowired
    ApplicationEventPublisher applicationEvents;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ExecutionQuestions executionQuestions;

    @Autowired
    ContinuedRuns continuedRuns;

    @Autowired
    TaskKnowledgeTrail knowledgeTrail;

    @Autowired
    MemoryTexts memoryTexts;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    /** 사건 스트림이 {@code skill_view} 시작 사건에 가리기 전 미리보기에서 꺼낸 이름을 실어 보낸 것처럼 만든다. */
    private static HermesRunEvent skillViewStarted(String detail, String skillName) {
        return new HermesRunEvent(
            "tool.started",
            null,
            "skill_view",
            detail,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            skillName);
    }


    /** Hermes 가 스트림으로 이 사건들을 차례로 보낸 것처럼 만든다. */
    private void hermesStreams(HermesRunEvent... events) {
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            for (HermesRunEvent event : events) {
                onEvent.accept(event);
            }
            return null;
        })
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
    }


    private List<ExecutionEvent> eventsOf(Long executionId) {
        return executionEvents.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(executionId));
    }


    private static List<ExecutionEventType> typesOf(List<ExecutionEvent> events) {
        return events.stream().map(ExecutionEvent::eventType).toList();
    }


    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
        deleteRows();
        ConversationTierChoice.clear(groupSettings, transactions, 1L);
    }


    @BeforeEach
    void reset() {
        stub().reset();
        deleteRows();
    }


    private static CurrentUser asAdmin(CurrentUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), UserRole.ADMIN);
    }


    private CurrentUser member(String email, String profileName) {
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        if (profileName != null) {
            primaries.make(user, agents.save(Agent.of(
                profileName,
                profileName,
                profileName,
                "http://agent-runtime.test/p/" + profileName,
                CostMode.SUBSCRIPTION,
                CredentialScope.SHARED_HOUSEHOLD,
                AgentVisibility.PRIVATE,
                user.id())));
        }
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    /** dad 의 기본 대화 하나를 새로 둔다. 같은 사용자의 기본 대화는 번호가 큰 것을 쓰므로 앞 기본 대화와 섞이지 않는다. */
    private Long freshRoom(CurrentUser user) {
        Long agentId = agents.findByCode("dad").orElseThrow().id();
        return conversations.save(Conversation.startedForRoom(user.id(), "", agentId, Instant.now())).id();
    }


    @Test
    @DisplayName("대화 단계 저장은 TIER 와 단계가 함께 올 때만 받고 모드나 단계가 빠지면 거절한다")
    void chooseModelTierAcceptsOnlyTierModeWithTier() {
        CurrentUser dad = member("dad@example.com", "dad");
        Agent agent = agents.findByCode("dad").orElseThrow();
        Conversation conversation = conversations.save(Conversation.startedForRoom(dad.id(), "대화", agent.id(), Instant.now()));

        for (var invalid : List.of(
            new ModelTierSelection(null, ModelTier.INSTANT),
            new ModelTierSelection(ModelSelectionMode.TIER, null))) {
            assertThatThrownBy(() -> chat.chooseModelTier(dad, conversation.id(), invalid.mode(), invalid.tier(), null))
                .as("%s", invalid)
                .isInstanceOfSatisfying(
                    ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        }
        assertThat(conversations.findById(conversation.id()).orElseThrow().modelSelectionMode()).isNull();
        assertThat(users.findById(dad.id()).orElseThrow().modelDefaultTier()).as("거절한 뒤의 사용자 기본 칸").isNull();
    }


    @Test
    @DisplayName("대화에 칸을 고르면 그 칸이 사용자 기본 칸이 되어 다음 새 대화가 그 칸으로 돈다")
    void choosingTierAlsoBecomesUserDefaultForNextNewConversation() {
        CurrentUser dad = member("dad@example.com", "dad");
        Agent agent = agents.findByCode("dad").orElseThrow();
        Conversation first = conversations.save(Conversation.startedForRoom(dad.id(), "첫 대화", agent.id(), Instant.now()));
        Conversation second = conversations.save(Conversation.startedForRoom(dad.id(), "다음 대화", agent.id(), Instant.now()));

        ConversationTierChoice.define(modelSettings, dad.groupId(), ModelTier.HIGH, ModelChoice.of("example-provider", "example-model", null));

        chat.chooseModelTier(dad, first.id(), ModelSelectionMode.TIER, ModelTier.HIGH, null);

        assertThat(users.findById(dad.id()).orElseThrow().modelDefaultTier()).isEqualTo(ModelTier.HIGH.name());
        assertThat(conversations.findById(second.id()).orElseThrow().modelSelectionMode())
            .as("고르지 않은 대화는 선택 없음 그대로")
            .isNull();
        assertThat(modelTiers.resolve(dad, conversations.findById(second.id()).orElseThrow(), agent).tier())
            .as("고르지 않은 다음 대화가 도는 칸")
            .isEqualTo(ModelTier.HIGH);
    }


    @Test
    @DisplayName("범주와 칸은 대화와 사용자 기본에 한 쌍으로 저장되고 공용 범주를 고르면 두 곳의 범주가 함께 비워진다")
    void categoryIsStoredWithTierInConversationAndUserDefault() {
        CurrentUser dad = member("dad@example.com", "dad");
        Agent agent = agents.findByCode("dad").orElseThrow();
        Conversation conversation = conversations.save(Conversation.startedForRoom(dad.id(), "범주 대화", agent.id(), Instant.now()));
        transactions.executeWithoutResult(status -> conversations.chooseModelIfActive(
            conversation.id(), dad.id(), ModelSelectionMode.TIER, ModelTier.MEDIUM, "personal-sub"));
        Instant at = Instant.parse("2026-12-02T00:00:00Z");
        transactions.executeWithoutResult(status -> {
            assertThat(users.updateModelDefault(dad.id(), "MEDIUM", "personal-sub", at)).isEqualTo(1);
            assertThat(users.updateModelDefault(dad.id(), "MEDIUM", "personal-sub", at.plusSeconds(1))).as("같은 쌍").isZero();
        });
        assertThat(conversations.findById(conversation.id()).orElseThrow().modelCategory()).isEqualTo("personal-sub");
        assertThat(users.findById(dad.id()).orElseThrow().modelDefaultCategory()).isEqualTo("personal-sub");

        // 이 그룹은 개인 구독 범주를 켜지 않아 대화의 범주는 공용으로 보인다. 공용 범주를 고르면 칸을 이어 쓰고 범주를 비운다.
        chat.chooseModelTier(dad, conversation.id(), ModelSelectionMode.TIER, ModelTier.HIGH, "");

        Conversation saved = conversations.findById(conversation.id()).orElseThrow();
        assertThat(saved.modelCategory()).isNull();
        assertThat(saved.modelTier()).isEqualTo(ModelTier.HIGH);
        assertThat(users.findById(dad.id()).orElseThrow().modelDefaultCategory()).isNull();
        assertThat(users.findById(dad.id()).orElseThrow().modelDefaultTier()).isEqualTo(ModelTier.HIGH.name());
    }


    private record ModelTierSelection(ModelSelectionMode mode, ModelTier tier) {
    }


    @Test
    @DisplayName("깨진 그룹 모델 설정으로 모델 해석이 실패해도 질문과 FAILED 실행을 남기고 Hermes에는 제출하지 않는다")
    void recordsFailedExecutionWhenStoredTierDefinitionIsMalformed() {
        CurrentUser dad = member("dad@example.com", "dad");
        Agent agent = agents.findByCode("dad").orElseThrow();
        Conversation conversation = conversations.save(Conversation.startedForRoom(dad.id(), "대화", agent.id(), Instant.now()));
        transactions.executeWithoutResult(status -> conversations.chooseModelIfActive(
            conversation.id(), dad.id(), ModelSelectionMode.TIER, ModelTier.INSTANT, null));
        groupSettings.save(GroupSetting.of(
            dad.groupId(), GroupSetting.MODEL, "{\"version\":99}", Instant.parse("2026-11-01T00:00:00Z")));

        assertThatThrownBy(() -> chat.send(dad, conversation.id(), "질문", null))
            .isInstanceOf(IllegalStateException.class);

        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id())).singleElement();
        assertThat(executions.findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 10)))
            .singleElement()
            .satisfies(execution -> {
                assertThat(execution.status()).isEqualTo(ExecutionStatus.FAILED);
                assertThat(execution.errorCode()).isEqualTo("MODEL_TIER_RESOLVE_FAILED");
                assertThat(eventsOf(execution.id())).singleElement().satisfies(event -> {
                    assertThat(event.eventType()).isEqualTo(ExecutionEventType.RUN_FAILED);
                    assertThat(event.detail()).isEqualTo("MODEL_TIER_RESOLVE_FAILED");
                });
            });
        assertThat(stub().received()).isEmpty();
        assertThat(chat.running(dad, conversation.id()).running()).isFalse();
    }


    @Test
    @DisplayName("routes the turn to the caller own profile and records what it used")
    void routesTheTurnToTheCallerOwnProfileAndRecordsWhatItUsed() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-1",
            "sess-1",
            "completed",
            "저녁은 김치찌개가 좋겠어요.",
            "example-model-large",
            "anthropic",
            new TokenUsage(120L, 80L, 40L, 160L)));
        stub().willReportSessionRuntime(new SessionRuntime("example-model-large", "anthropic"));
        stub().beforeAwait(() -> assertThat(executions.findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 10)))
            .singleElement()
            .satisfies(execution -> {
                assertThat(execution.status()).isEqualTo(ExecutionStatus.RUNNING);
                assertThat(execution.hermesRunId()).isEqualTo("run-1");
            }));

        ChatTurn turn = chat.send(dad, null, "오늘 저녁 뭐 먹을까?", "dad");

        assertThat(executions.count()).isOne();

        assertThat(stub().received()).singleElement().satisfies(command -> {
            assertThat(command.profileName()).isEqualTo("dad");
            assertThat(command.apiBaseUrl()).isEqualTo("http://agent-runtime.test/p/dad");
            // 사용자가 쓴 글 앞에 결과물 폴더 단락이 매 turn 붙는다.
            assertThat(command.input())
                .isEqualTo(
                    artifactService.agentPreamble(conversations
                        .findById(turn.conversationId())
                        .orElseThrow(), false) + WorkFolderNotice.UNREADABLE + "오늘 저녁 뭐 먹을까?");
            // Memory 가 없어도 묻는 형식 안내와 단계가 붙은 부탁의 안내는 늘 붙는다(맡길 일 설계 「시작 글과 비서의 지시」).
            assertThat(command.instructions())
                .contains("GFM", "| --- | --- |")
                .endsWith(AskFormat.GUIDE + "\n\n" + STEPS_GUIDE + "\n\n" + EMPTY_WORK + "\n\n"
                    + new TurnDate(clock, new ServiceTimeProperties("Asia/Seoul")).line());
            // 새 대화도 Control Plane 이 정한 session 으로 첫 turn 을 보낸다.
            assertThat(command.sessionId()).startsWith("fos-");
        });
        assertThat(turn.assistantText()).isEqualTo("저녁은 김치찌개가 좋겠어요.");

        AgentExecution execution = executions.findById(turn.executionId()).orElseThrow();
        assertThat(execution.userId()).isEqualTo(dad.id());
        assertThat(execution.profileName()).isEqualTo("dad");
        assertThat(execution.provider()).isEqualTo("anthropic");
        assertThat(execution.model()).isEqualTo("example-model-large");
        assertThat(execution.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(execution.inputTokens()).isEqualTo(120);
        assertThat(execution.cachedInputTokens()).isEqualTo(80);
        assertThat(execution.outputTokens()).isEqualTo(40);
        assertThat(execution.totalTokens()).isEqualTo(160);
        assertThat(execution.costMode()).isEqualTo(CostMode.SUBSCRIPTION);
        assertThat(execution.estimatedCostMicros()).isNull();
        assertThat(execution.latencyMs()).isGreaterThanOrEqualTo(0);
        String sentInstructions = stub().received().getFirst().instructions();
        String commonInstructions = sentInstructions.substring(0, sentInstructions.indexOf("\n\n" + AskFormat.GUIDE));
        // 대화 turn 도 서비스 개념 목록을 받는다(스펙 service-concepts REQ1)
        assertThat(sentInstructions).contains("# 이 서비스의 기능", "/tasks/new", "/connections").doesNotContain("/usage");
        assertThat(execution.contextChars()).isEqualTo(commonInstructions.length());
        assertThat(execution.instructionsHash())
            .isEqualTo(new AssembledContext(commonInstructions, commonInstructions.length()).instructionsHash());

        assertThat(messages.findByConversationIdOrderByIdAsc(turn.conversationId()))
            .satisfiesExactly(
                message -> {
                    assertThat(message.role()).isEqualTo(MessageRole.USER);
                    assertThat(message.senderUserId()).isEqualTo(dad.id());
                },
                message -> {
                    assertThat(message.role()).isEqualTo(MessageRole.ASSISTANT);
                    assertThat(message.senderUserId()).isNull();
                });
    }


    @Test
    @DisplayName("카드 단추가 보낸 글은 Hermes 에 그대로 가고 저장한 질문에 카드 표시가 남는다")
    void keepsCardContinuationMarkOnSavedQuestion() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        String text = "[네이버] 로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. 다른 일은 그대로 두세요.";

        chat.stream(dad, null, text, "dad", List.of(), null, null, PlanEdit.NONE, TextSource.CARD, 7L, null, event -> {
        });

        assertThat(stub().received().getFirst().input()).endsWith(text);
        ChatMessage question = messages.findAll().stream()
            .filter(message -> message.role() == MessageRole.USER)
            .findFirst()
            .orElseThrow();
        assertThat(question.content()).isEqualTo(text);
        assertThat(question.sentParts().parts()).singleElement()
            .satisfies(part -> assertThat(part.card()).isTrue());
        assertThat(question.continuedExecutionIds()).as("그 카드를 띄운 실행").containsExactly(7L);
    }


    @Test
    @DisplayName("질문 없는 답이 띄운 카드에서 이어 간 실행은 앞 실행을 남기고, 질문이 있으면 그 질문을 잇는다")
    void continuationKeepsOriginWithoutQuestion() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        ChatTurn asked = chat.send(dad, null, "주문해 줘", "dad");
        Long question = executions.findById(asked.executionId()).orElseThrow().questionMessageId();

        AgentExecution linked = continueFrom(dad, asked);
        assertThat(linked.questionMessageId()).isNotNull().isEqualTo(question);
        assertThat(executionQuestions.continuedFrom(linked.id())).isEmpty();

        jdbc.update("update agent_execution set question_message_id = null where id = ?", asked.executionId());
        AgentExecution unasked = continueFrom(dad, asked);
        assertThat(unasked.questionMessageId()).isNull();
        assertThat(executionQuestions.continuedFrom(unasked.id())).contains(asked.executionId());
        assertThat(executionQuestions.stopped(unasked.id())).isFalse();
    }


    @Test
    @DisplayName("로그인 카드를 마치고 이어 간 실행은 질문이 있든 없든 앞 실행이 읽은 작업 지식을 이어받고, 다른 질문과 다른 사용자의 실행 것은 받지 않는다")
    void continuationCarriesKnowledgeReadsOfItsOwnRequest() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        ChatTurn asked = chat.send(dad, null, "주문해 줘", "dad");
        knowledgeTrail.read(asked.executionId(), "proposal:1", "r1", "INLINE", "call-1");

        AgentExecution linked = continueFrom(dad, asked);
        assertThat(continuedRuns.before(linked)).as("같은 질문을 이은 실행").containsExactly(asked.executionId());
        assertThat(knowledgeTrail.readsCarriedFrom(linked, continuedRuns.before(linked))).containsExactly("proposal:1@r1");

        ChatTurn other = chat.send(dad, asked.conversationId(), "다른 일도 해 줘", "dad");
        assertThat(continuedRuns.before(executions.findById(other.executionId()).orElseThrow())).as("다른 질문").isEmpty();

        jdbc.update("update agent_execution set question_message_id = null where id = ?", asked.executionId());
        AgentExecution unasked = continueFrom(dad, asked);
        assertThat(knowledgeTrail.readsCarriedFrom(unasked, continuedRuns.before(unasked))).as("질문 없이 이어 간 실행").containsExactly("proposal:1@r1");

        jdbc.update("update agent_execution set user_id = ? where id = ?", member("mom@example.com", "mom").id(), asked.executionId());
        assertThat(continuedRuns.before(unasked)).as("다른 사용자의 실행").isEmpty();
    }


    @Test
    @DisplayName("다른 대화의 실행이 앞 실행으로 적혀 있어도 이어받지 않는다")
    void continuationIgnoresRunOfAnotherConversation() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        ChatTurn first = chat.send(dad, null, "주문해 줘", "dad");
        ChatTurn second = chat.send(dad, null, "일정 알려 줘", "dad");
        jdbc.update("update agent_execution set question_message_id = null where id = ?", second.executionId());
        executionQuestions.continueFrom(second.executionId(), first.executionId());
        AgentExecution continued = executions.findById(second.executionId()).orElseThrow();
        assertThat(continuedRuns.before(continued)).as("같은 대화면 이어받는다").containsExactly(first.executionId());

        Conversation elsewhere = conversations.save(Conversation.startedBy(dad.id(), "다른 대화", continued.agentId(), Instant.now()));
        jdbc.update("update agent_execution set conversation_id = ? where id = ?", elsewhere.id(), first.executionId());

        assertThat(continuedRuns.before(continued)).isEmpty();
    }


    @Test
    @DisplayName("카드를 그만둔 뒤의 마무리 답은 질문을 잇지 않고, 그만둔 실행으로 앞 실행을 남긴다")
    void stopReplyIsMarkedAsStopped() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        ChatTurn asked = chat.send(dad, null, "주문해 줘", "dad");

        assertThat(chat.runStopReply(dad, asked.conversationId(), null, "이 일을 그만뒀어요", asked.executionId(), event -> {
        })).isTrue();

        AgentExecution closing = executions.findAll().stream().max(Comparator.comparing(AgentExecution::id)).orElseThrow();
        assertThat(closing.questionMessageId()).isNull();
        assertThat(executionQuestions.stopped(closing.id())).isTrue();
        assertThat(executionQuestions.continuedFrom(closing.id())).contains(asked.executionId());
    }


    @Test
    @DisplayName("카드를 마치고 이어 가는 답은 카드를 띄운 답이 쓰던 브라우저의 열쇠를 그대로 쓰고, 여러 번 이어 가도 첫 답의 열쇠다")
    void continuationKeepsBrowserOfTheAnswerThatOpenedTheCard() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        ChatTurn asked = chat.send(dad, null, "주문해 줘", "dad");

        AgentExecution next = continueFrom(dad, asked);
        chat.runContinuation(dad, asked.conversationId(), null, "인증을 마쳤어요. 이어 가세요", next.id(), event -> {
        });
        AgentExecution last = executions.findAll().stream().max(Comparator.comparing(AgentExecution::id)).orElseThrow();

        assertThat(last.id()).isNotEqualTo(next.id());
        assertThat(AgentExecution.browserWork(next)).isEqualTo("turn:" + asked.executionId());
        assertThat(AgentExecution.browserWork(last)).isEqualTo("turn:" + asked.executionId());
    }


    private AgentExecution continueFrom(CurrentUser user, ChatTurn turn) {
        chat.runContinuation(user, turn.conversationId(), null, "로그인을 마쳤어요. 이어 가세요", turn.executionId(), event -> {
        });
        return executions.findAll().stream().max(Comparator.comparing(AgentExecution::id)).orElseThrow();
    }


    @Test
    @DisplayName("단추가 대신 넣은 글을 바로 보내면 Hermes 입력은 글 그대로이고, 저장한 질문은 단추 표시를 가져 직접 쓴 글로 세지 않는다")
    void keepsButtonMarkOnDirectSend() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        String text = "살 물건을 찾아 비교해 줘";

        chat.stream(dad, null, text, "dad", List.of(), null, null, PlanEdit.NONE, TextSource.BUTTON, null, null, event -> {
        });

        assertThat(stub().received().getFirst().input()).endsWith(text);
        ChatMessage question = messages.findAll().stream().filter(message -> message.role() == MessageRole.USER).findFirst().orElseThrow();
        assertThat(question.content()).isEqualTo(text);
        assertThat(question.typed()).isEmpty();
        assertThat(question.sentParts().parts()).singleElement().satisfies(part -> {
            assertThat(part.button()).isTrue();
            assertThat(part.card()).isNull();
        });
    }


    @Test
    @DisplayName("조립한 Memory를 Hermes에 보내고 실행 기록에도 길이를 남긴다")
    void sendsAssembledMemoryToHermesAndRecordsLengthInRunRecord() {
        CurrentUser dad = member("dad@example.com", "dad");
        memories.create(dad, MemoryScope.USER, "선호", "국수는 맵지 않게 먹는다", true);
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));

        ChatTurn turn = chat.send(dad, null, "저녁 메뉴", "dad");

        String instructions = stub().received().getFirst().instructions();
        String turnOnly = "\n\n" + AskFormat.GUIDE + "\n\n" + STEPS_GUIDE + "\n\n" + EMPTY_WORK + "\n\n"
            + new TurnDate(clock, new ServiceTimeProperties("Asia/Seoul")).line();
        assertThat(instructions).contains("국수는 맵지 않게 먹는다").endsWith(turnOnly);
        // 실행 기록은 공통 지침과 Memory를 세고, turn 전용 지침은 제외한다.
        assertThat(executions.findById(turn.executionId()).orElseThrow().contextChars())
            .isEqualTo((long)(instructions.length() - turnOnly.length()));
    }


    @Test
    @DisplayName("이름을 지은 기본 비서의 turn 은 공통 지시 뒤에 이름 구역을 받고, 이름을 바꾸면 다음 turn 부터 새 이름이며, 기본 이름이면 받지 않는다")
    void primaryWithChosenNameGetsNameSectionAfterCommonInstructions() {
        CurrentUser dad = member("dad@example.com", "dad");
        Agent primary = agents.findByCode("dad").orElseThrow();
        primary.changeIntroduction(AgentIntroduction.of("토리", null, null, null));
        agents.save(primary);
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));

        chat.send(dad, null, "너 이름이 뭐야?", "dad");

        String named = stub().received().getFirst().instructions();
        String section = "\n\n" + AssistantNameInstructions.section("토리") + "\n\n" + AskFormat.GUIDE;
        assertThat(named).contains(section);
        // 모든 사용자에게 같은 공통 지시는 이름 구역 앞에 그대로 있다
        assertThat(named.indexOf("# 이 서비스의 기능")).isLessThan(named.indexOf(AssistantNameInstructions.HEADER));

        // 이름을 바꾸면 다음 turn 부터 새 이름이다
        primary.changeIntroduction(AgentIntroduction.of("모모", null, null, null));
        agents.save(primary);
        stub().willReturn(HermesRunResult.of("run-2", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));

        chat.send(dad, null, "너 이름이 뭐야?", "dad");

        assertThat(stub().received().get(1).instructions()).contains(AssistantNameInstructions.section("모모")).doesNotContain("「토리」");

        primary.changeIntroduction(AgentIntroduction.of(AgentIntroduction.PRIMARY_NAME, null, null, null));
        agents.save(primary);
        stub().willReturn(HermesRunResult.of("run-3", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));

        chat.send(dad, null, "너 이름이 뭐야?", "dad");

        assertThat(stub().received().get(2).instructions()).doesNotContain(AssistantNameInstructions.HEADER);
    }


    @Test
    @DisplayName("대화 turn 은 최신 정보와 출처 절과 오늘 날짜를 받고 날짜가 달라도 실행 기록의 지문은 같다")
    void sendsSearchInstructionsAndDateWithoutChangingHash() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        clock.set(Instant.parse("2026-11-18T03:00:00Z"));

        ChatTurn first = chat.send(dad, freshRoom(dad), "오늘 원달러 환율이 얼마야?", "dad");
        clock.set(Instant.parse("2026-11-19T03:00:00Z"));
        // 같은 기본 대화에 다음 날 보내면 날 바뀜 요약 run 이 먼저 돈다. 지침의 날짜만 보려고 새 기본 대화로 보낸다.
        ChatTurn second = chat.send(dad, freshRoom(dad), "오늘 원달러 환율이 얼마야?", "dad");

        List<HermesRunCommand> received = stub().received();
        assertThat(received.get(0).instructions())
            .contains("# 최신 정보와 출처", "web_search 도구가 있으면", "출처 링크를 단다", "검색으로 확인하지 못했다는 것")
            .endsWith("오늘은 2026년 11월 18일 수요일이다(한국 시간). " + TurnDate.NO_SEARCH);
        assertThat(received.get(1).instructions()).endsWith("오늘은 2026년 11월 19일 목요일이다(한국 시간). " + TurnDate.NO_SEARCH);
        assertThat(executions.findById(second.executionId()).orElseThrow().instructionsHash())
            .isNotNull()
            .isEqualTo(executions.findById(first.executionId()).orElseThrow().instructionsHash());
    }


    @Test
    @DisplayName("대화 turn 은 날짜 줄 바로 앞에 요청자의 열린 할 일을 바깥 글로 감싼 작업 보드 구역을 받고, 작업이 생겨도 실행 기록의 지문은 같다")
    void sendsOpenWorkSectionBeforeDate() {
        CurrentUser dad = member("dad@example.com", "dad");
        CurrentUser mom = member("mom@example.com", "mom");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        clock.set(Instant.parse("2026-11-18T03:00:00Z"));
        try {
            ChatTurn empty = chat.send(dad, freshRoom(dad), "진행 중인 거 있어?", "dad");
            openFollowUp(dad, "병원 예약하기");
            openFollowUp(mom, "엄마의 할 일");
            ChatTurn withWork = chat.send(dad, freshRoom(dad), "진행 중인 거 있어?", "dad");

            List<HermesRunCommand> received = stub().received();
            assertThat(received.get(0).instructions()).contains(EMPTY_WORK);
            String instructions = received.get(1).instructions();
            assertThat(instructions)
                .contains("# 지금 맡았거나 챙기는 일", "<external-data>", "- [대기] 병원 예약하기(할 일) key=follow-up:")
                .doesNotContain("엄마의 할 일")
                .endsWith("</external-data>\n\n오늘은 2026년 11월 18일 수요일이다(한국 시간). " + TurnDate.NO_SEARCH);
            assertThat(executions.findById(withWork.executionId()).orElseThrow().instructionsHash())
                .isEqualTo(executions.findById(empty.executionId()).orElseThrow().instructionsHash());
        } finally {
            jdbc.update("DELETE FROM follow_up");
        }
    }


    @Test
    @DisplayName("제거한 네이버 쇼핑 연결이 확인 대기로 남은 사용자도 기본 비서와 대화하고 연결이 그대로 남는다")
    void chatsWithUnavailableShoppingConnection() {
        CurrentUser dad = member("dad@example.com", "dad");
        var connection = connections.save(ConnectorConnection.pending(dad.id(), "naver-shopping", clock.instant()));
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "상품을 찾아볼게요.", "dad", null, TokenUsage.empty()));

        ChatTurn turn = chat.send(dad, null, "무선 마우스 찾아 줘", "dad");

        assertThat(turn.assistantText()).isEqualTo("상품을 찾아볼게요.");
        assertThat(connections.findById(connection.id())).isPresent();
    }


    @Test
    @DisplayName("예약 작업 turn 도 작업 보드 구역을 받는다. 예약 작업도 일을 맡길 수 있어 같은 일을 두 번 맡기지 않게 한다")
    void sendsOpenWorkSectionToScheduledTurn() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        ChatTurn turn = chat.send(dad, null, "안녕", "dad");

        chat.runScheduledTurn(dad, turn.conversationId(), null, "예약 작업", "오늘 할 일을 정리해 줘", null, event -> {
        });

        assertThat(stub().received().getLast().instructions()).contains(TurnIntent.SCHEDULED_INSTRUCTION + "\n\n# 지금 맡았거나 챙기는 일");
    }


    @Test
    @DisplayName("네이버 블로그 연결 두 건이 남아도 기본 비서 대화와 예약 작업이 완료된다")
    void runsChatAndScheduledWorkWithRemovedBlogConnections() {
        CurrentUser dad = member("dad@example.com", "dad");
        CurrentUser mom = member("mom@example.com", "mom");
        Instant now = clock.instant();
        for (CurrentUser owner : List.of(dad, mom)) {
            String code = owner.id().equals(dad.id()) ? "dad" : "mom";
            var connection = ConnectorConnection.pending(owner.id(), "naver-blog", now);
            connection.ready(now);
            var binding = ConnectorBinding.pending(agents.findByCode(code).orElseThrow(),
                connections.save(connection), "naver-blog", now);
            binding.ready(now);
            bindings.save(binding);
        }
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));

        ChatTurn turn = chat.send(dad, null, "안녕", "dad");
        ChatTurn scheduled = chat.runScheduledTurn(dad, turn.conversationId(), null, "예약 작업",
            "오늘 할 일을 정리해 줘", null, event -> {
            });

        assertThat(turn.executionId()).isNotEqualTo(scheduled.executionId());
        assertThat(stub().received()).hasSize(2);
        assertThat(stub().waitOf("run-1")).isEqualTo(RunWait.BACKGROUND);
        assertThat(connections.count()).isEqualTo(2);
    }


    private void openFollowUp(CurrentUser owner, String title) {
        jdbc.update("INSERT INTO follow_up (public_id, user_id, title, title_key, waiting, status, open_marker, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, FALSE, 'OPEN', 1, ?, ?)", FinishedWorkFixture.bytes(UUID.randomUUID()), owner.id(), title,
            UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""), Timestamp.from(clock.instant()), Timestamp.from(clock.instant()));
    }


    @Test
    @DisplayName("아침 8시의 예약 작업 turn 은 보기만 하는 기준을 받고 지시가 한국 날짜로 끝나며 날짜가 달라도 지문이 같고, 최신 정보와 출처 절과 단계가 붙은 부탁의 안내는 받지 않는다")
    void endsScheduledTurnWithKoreanDateWithoutSearchInstructions() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        ChatTurn turn = chat.send(dad, null, "안녕", "dad");

        // 한국 시간 아침 8시는 UTC 로 전날 23시다. Hermes 가 스스로 넣는 날짜는 이때 전날이다
        clock.set(Instant.parse("2026-11-17T23:00:00Z"));
        ChatTurn first = chat.runScheduledTurn(dad, turn.conversationId(), null, "예약 작업", "오늘 원달러 환율이 얼마야?", null, event -> {
        });
        String morning = stub().received().getLast().instructions();
        clock.set(Instant.parse("2026-11-18T23:00:00Z"));
        ChatTurn next = chat.runScheduledTurn(dad, turn.conversationId(), null, "예약 작업", "오늘 원달러 환율이 얼마야?", null, event -> {
        });

        assertThat(stub().received().getFirst().instructions()).as("같은 대화에서 사용자가 보낸 turn")
            .doesNotContain(UnattendedInstructions.SECTION);
        assertThat(morning)
            .contains("GFM", "memory_remember", TurnIntent.SCHEDULED_INSTRUCTION, UnattendedInstructions.SECTION)
            .doesNotContain("# 최신 정보와 출처", STEPS_GUIDE)
            .endsWith("\n\n오늘은 2026년 11월 18일 수요일이다(한국 시간). " + TurnDate.NO_SEARCH);
        assertThat(stub().received().getLast().instructions())
            .endsWith("\n\n오늘은 2026년 11월 19일 목요일이다(한국 시간). " + TurnDate.NO_SEARCH);
        assertThat(executions.findById(next.executionId()).orElseThrow().instructionsHash())
            .isNotNull()
            .isEqualTo(executions.findById(first.executionId()).orElseThrow().instructionsHash());
    }


    @Test
    @DisplayName("사람이 보낸 turn 은 대화 한도로, 예약 작업 turn 은 긴 한도로 결과를 기다린다")
    void scheduledTurnWaitsWithBackgroundLimit() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));

        ChatTurn turn = chat.send(dad, null, "안녕", "dad");
        assertThat(stub().waitOf("run-1")).as("사람이 보낸 turn").isEqualTo(RunWait.CONVERSATION);

        chat.runScheduledTurn(dad, turn.conversationId(), null, "예약 작업", "오늘 할 일을 정리해 줘", null, event -> {
        });
        assertThat(stub().waitOf("run-1")).as("예약 작업 turn").isEqualTo(RunWait.BACKGROUND);
    }


    @Test
    @DisplayName("대화 turn 의 지시문에 요청자가 맡길 수 있는 다른 에이전트와 맡기는 규칙을 넣고 지금 에이전트는 넣지 않는다")
    void sendsDelegationTargetsOtherThanCurrentAgent() {
        CurrentUser dad = member("dad@example.com", "dad");
        Agent shopping = agents.save(Agent.of(
            "dad-shop",
            "쇼핑 담당",
            "dad-shop",
            "http://agent-runtime.test/p/dad-shop",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            dad.id()));
        shopping.changeIntroduction(AgentIntroduction.of("쇼핑 담당", "쇼핑 일을 맡아요", null, null));
        agents.save(shopping);
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));

        chat.send(dad, null, "무선 마우스 찾아 줘", "dad");

        String instructions = stub().received().getFirst().instructions();
        assertThat(instructions)
            .contains("# 맡길 수 있는 에이전트", "- [dad-shop] 쇼핑 담당: 쇼핑 일을 맡아요", "mcp__fos_assistant__agent_delegate")
            .doesNotContain("- [dad] ");
    }


    @Test
    @DisplayName("turn 에 실은 항상 층과 개인 사실과 색인 항목의 참조를 제목과 본문 없이 실행에 남긴다")
    void recordsAlwaysAndIndexSourcesOfTurnWithoutTitleOrBody() {
        CurrentUser dad = member("dad@example.com", "dad");
        Memory always = memories.create(dad, MemoryScope.USER, "자전거 보관", "자전거는 지하 2층 보관대에 둔다", true);
        Memory fact = memories.create(dad, MemoryScope.USER, "아침 음료", "사실-표식-5208 아침에는 보리차를 마신다", false);
        MemorySummaryRows.summarizeAsContent(memoryTexts, jdbc, fact);
        // 그룹 기억은 요약 구역의 후보가 아니라 색인에만 오른다
        Memory indexed = memories.create(asAdmin(dad), MemoryScope.GROUP, "화분 물 주기", "평문-표식-7391 화분은 열흘마다 물을 준다.", false);
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));

        ChatTurn turn = chat.send(dad, null, "주말 계획", "dad");

        assertThat(contextSources.findByIdExecutionIdOrderByIdPositionAsc(turn.executionId()))
            .as("실행 %s 에 남은 문맥 참조", turn.executionId())
            .filteredOn(row -> !row.source().equals(AssembledContext.INSTRUCTION_SET))
            .extracting(
                ExecutionContextSource::position,
                ExecutionContextSource::source,
                ExecutionContextSource::sourceRef,
                ExecutionContextSource::bodyMode)
            .containsExactly(
                tuple(0, "MEMORY_ALWAYS", "memory:" + always.id(), "INLINE"),
                tuple(1, "MEMORY_FACTS", "memory:" + fact.id(), "INLINE"),
                tuple(2, "MEMORY_INDEX", "memory:" + indexed.id(), "TITLE_ONLY"));
        // 표의 모든 칸을 읽어 어느 칸에도 제목과 본문이 없는지 본다.
        List<Map<String, Object>> rows = jdbc.queryForList("select * from execution_context_source where execution_id = ?", turn.executionId());
        assertThat(rows).as("기억 셋과 지시문의 판 한 줄").hasSize(4);
        assertThat(rows.stream().flatMap(row -> row.values().stream()).map(String::valueOf))
            .as("실행 %s 의 문맥 참조 줄의 칸 값", turn.executionId())
            .noneSatisfy(value -> assertThat(value)
                .containsAnyOf("자전거 보관", "자전거는 지하 2층 보관대에 둔다", "아침 음료", "사실-표식-5208", "화분 물 주기", "평문-표식-7391"));
    }


    @Test
    @DisplayName("사용자 turn 은 질문과 관련된 기억 줄과 근거를 실행에 남기고 예약 작업 turn 은 남기지 않는다")
    void recordsSearchSourceOnlyForUserTurn() {
        CurrentUser dad = member("dad@example.com", "dad");
        // 그룹 기억은 요약 구역의 후보가 아니라 색인과 질문 관련 구역의 후보다
        Memory tires = memories.create(asAdmin(dad), MemoryScope.GROUP, "자동차 관리", "타이어는 작년 11월에 네 짝을 모두 갈았다.", false);
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));

        ChatTurn turn = chat.send(dad, null, "타이어 언제 갈았지", "dad");

        assertThat(contextSources.findByIdExecutionIdOrderByIdPositionAsc(turn.executionId()))
            .filteredOn(row -> row.source().equals("MEMORY_SEARCH"))
            .extracting(ExecutionContextSource::sourceRef, ExecutionContextSource::bodyMode, ExecutionContextSource::selector)
            .containsExactly(tuple("memory:" + tires.id(), "INLINE", "search-keyword-v1"));
        // 관련 기억 본문은 지침이 아니라 질문 글 바로 앞에 붙는다. 지침이 질문마다 바뀌면 대화 기록이 prompt cache 를 벗어난다
        assertThat(stub().received().getFirst().instructions()).doesNotContain(tires.content());
        assertThat(stub().received().getFirst().input())
            .contains("[질문과 관련된 기억]")
            .containsSubsequence(tires.content(), "[사용자 메시지]\n타이어 언제 갈았지");

        ChatTurn scheduled = chat.runScheduledTurn(dad, turn.conversationId(), null, "예약 작업", "타이어 언제 갈았지", null, event -> {
        });

        assertThat(contextSources.findByIdExecutionIdOrderByIdPositionAsc(scheduled.executionId()))
            .extracting(ExecutionContextSource::source)
            .doesNotContain("MEMORY_SEARCH")
            .contains("MEMORY_INDEX");
    }


    @Test
    @DisplayName("일반 에이전트의 turn 은 붙은 커넥터 서버의 도구만 가리는 범위로 사건 스트림을 연다")
    void opensEventStreamHidingOnlyAttachedConnectorTools() {
        CurrentUser dad = member("dad@example.com", "dad");
        Agent agent = agents.findByCode("dad").orElseThrow();
        ConnectorConnection connection = connections.save(ConnectorConnection.pending(dad.id(), "demo-notes", Instant.now()));
        bindings.save(ConnectorBinding.pending(agent, connection, "demo", Instant.now()));
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        hermesStreams(new HermesRunEvent("run.completed", null, null, null, null, null));

        chat.stream(dad, null, "메모 찾아 줘", "dad", event -> {
        });

        verify(eventStream, timeout(5000))
            .open(
                any(),
                any(),
                any(),
                any(),
                any(),
                argThat(scope -> !scope.hideAll() && scope.hiddenPrefixes().equals(Set.of("mcp__demo__"))));
    }


    @Test
    @DisplayName("대화 turn 이 저장한 실패한 도구 완료 줄에 나중에 온 plugin 기록의 오류가 옮겨진다")
    void laterToolTraceReachesCompletedRowSavedByTurn() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        hermesStreams(
            new HermesRunEvent("tool.started", null, "terminal", "ls", null, null, null, null, null, null, null, null, null,
                null, null, null, null, "call_turn_1"),
            new HermesRunEvent("tool.completed", null, "terminal", null, 1_200L, true, null, null, null, null, null, null,
                null, null, null, null, null, "call_turn_1"),
            new HermesRunEvent("run.completed", null, null, null, null, null));

        ChatTurn turn = chat.send(dad, null, "목록 보여 줘", "dad");
        toolTraces.receive(turn.executionId(), "call_turn_1", new ToolTrace("terminal", 900L, "tool_error", "명령 실패"));

        ExecutionEvent completed = eventsOf(turn.executionId()).get(2);
        assertThat(completed.toolCallId()).isEqualTo("call_turn_1");
        assertThat(completed.errorType()).isEqualTo("tool_error");
        assertThat(completed.errorSummary()).isEqualTo("명령 실패");
        assertThat(completed.durationMs()).as("사건 값이 hook 값보다 먼저다").isEqualTo(1_200L);
    }


    @Test
    @DisplayName("중계 도구 tool_call 의 완료 줄에 plugin 기록이 본 실제 도구 이름이 남고, 다른 도구 줄에는 남지 않는다")
    void laterToolTraceRecordsCalledToolOfBridge() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        hermesStreams(
            new HermesRunEvent("tool.started", null, "tool_call", null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, "call_bridge_1"),
            new HermesRunEvent("tool.completed", null, "tool_call", null, 300L, false, null, null, null, null, null, null,
                null, null, null, null, null, "call_bridge_1"),
            new HermesRunEvent("tool.started", null, "terminal", null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, "call_plain_1"),
            new HermesRunEvent("tool.completed", null, "terminal", null, 300L, false, null, null, null, null, null, null,
                null, null, null, null, null, "call_plain_1"),
            new HermesRunEvent("run.completed", null, null, null, null, null));

        ChatTurn turn = chat.send(dad, null, "메일 읽어 줘", "dad");
        toolTraces.receive(turn.executionId(), "call_bridge_1", new ToolTrace("mcp__mail__read_message", 300L, null, null));
        toolTraces.receive(turn.executionId(), "call_plain_1", new ToolTrace("terminal", 300L, null, null));

        List<ExecutionEvent> rows = eventsOf(turn.executionId());
        assertThat(rows.get(2).calledToolName()).isEqualTo("mcp__mail__read_message");
        assertThat(rows.get(4).calledToolName()).isNull();
    }


    @Test
    @DisplayName("한 번에 받는 경로도 붙은 커넥터 서버의 도구 사건을 실행 기록에 남기되 첫 조각 시각은 비운다")
    void sendRecordsBoundConnectorToolEventsWithoutFirstDelta() {
        CurrentUser dad = member("dad@example.com", "dad");
        Agent agent = agents.findByCode("dad").orElseThrow();
        ConnectorConnection connection = connections.save(ConnectorConnection.pending(dad.id(), "demo-notes", Instant.now()));
        bindings.save(ConnectorBinding.pending(agent, connection, "demo", Instant.now()));
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        // 사건 스트림이 붙은 서버의 도구 내용을 이미 가린 채로 넘기는 모양이다. 가리는 판정은 스트림 쪽 시험이 본다.
        hermesStreams(
            new HermesRunEvent("message.delta", "조각", null, null, null, null),
            new HermesRunEvent("tool.started", null, "mcp__demo__list_notes", "[연결 도구 내용 가림]", null, null),
            new HermesRunEvent("tool.completed", null, "mcp__demo__list_notes", "[연결 도구 내용 가림]", 50L, false),
            new HermesRunEvent("run.completed", null, null, null, null, null));

        ChatTurn turn = chat.send(dad, null, "메모 찾아 줘", "dad");

        verify(eventStream)
            .open(
                any(),
                any(),
                any(),
                any(),
                any(),
                argThat(scope -> !scope.hideAll() && scope.hiddenPrefixes().equals(Set.of("mcp__demo__"))));
        List<ExecutionEvent> recorded = eventsOf(turn.executionId());
        assertThat(typesOf(recorded))
            .containsExactly(
                ExecutionEventType.RUN_STARTED,
                ExecutionEventType.TOOL_STARTED,
                ExecutionEventType.TOOL_COMPLETED,
                ExecutionEventType.RUN_COMPLETED);
        assertThat(recorded).extracting(ExecutionEvent::sequence).containsExactly(1, 2, 3, 4);
        assertThat(recorded.get(1).toolName()).isEqualTo("mcp__demo__list_notes");
        assertThat(recorded.get(2).durationMs()).isEqualTo(50L);
        assertThat(recorded.get(2).failed()).isFalse();
        assertThat(recorded).extracting(ExecutionEvent::detail).containsSequence("[연결 도구 내용 가림]", "[연결 도구 내용 가림]");
        assertThat(executions.findById(turn.executionId()).orElseThrow().firstDeltaAt())
            .as("한 번에 받는 경로는 첫 반응 시간 통계에 들지 않는다")
            .isNull();
    }


    @Test
    @DisplayName("한 번에 받는 경로에서 사건 스트림이 닫히지 않아도 실행 한도 뒤에는 결과 조회로 넘어가 답을 남긴다")
    void sendMovesOnToResultLookupWhenEventStreamStaysOpen() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        CountDownLatch neverClosed = new CountDownLatch(1);
        doAnswer(invocation -> {
            neverClosed.await(30, TimeUnit.SECONDS);
            return null;
        })
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
        try {
            long startedAt = System.nanoTime();

            ChatTurn turn = chat.send(dad, null, "안녕", "dad");

            // 시험 설정의 hermes.run-timeout 은 1초다. 스트림을 끝까지 기다렸다면 30초가 걸린다.
            assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(10));
            assertThat(turn.assistantText()).isEqualTo("네");
            assertThat(executions.findById(turn.executionId()).orElseThrow().eventObservation())
                .isEqualTo(EventObservation.INCOMPLETE);
        } finally {
            neverClosed.countDown();
        }
    }


    @Test
    @DisplayName("한 번에 받는 경로에서 사건 스트림을 읽지 못해도 답은 남고 시작과 끝 사건은 남는다")
    void sendSucceedsWhenEventStreamCannotBeRead() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stream down"))
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));

        ChatTurn turn = chat.send(dad, null, "안녕", "dad");

        assertThat(turn.assistantText()).isEqualTo("네");
        assertThat(executions.findById(turn.executionId()).orElseThrow().eventObservation())
            .isEqualTo(EventObservation.INCOMPLETE);
        assertThat(typesOf(eventsOf(turn.executionId())))
            .containsExactly(ExecutionEventType.RUN_STARTED, ExecutionEventType.RUN_COMPLETED);
    }


    @Test
    @DisplayName("message history includes the user display name only on user messages")
    void messageHistoryIncludesTheUserDisplayNameOnlyOnUserMessages() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "반가워요", "m", "p", TokenUsage.empty()));
        ChatTurn turn = chat.send(dad, null, "안녕", "dad");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(dad, null));

        assertThat(controller.page(turn.conversationPublicId(), null, null, null, null).messages())
            .satisfiesExactly(
                message -> {
                    assertThat(message.role()).isEqualTo("USER");
                    assertThat(message.senderName()).isEqualTo("dad@example.com");
                },
                message -> {
                    assertThat(message.role()).isEqualTo("ASSISTANT");
                    assertThat(message.senderName()).isNull();
                });
    }


    /**
     * 압축 교체로 Hermes 가 보낸 것과 다른 session 을 돌려준 경우다.
     *
     * <p>다음 turn 은 돌려받은 session 을 보내지만, 대화의 루트와 실행 줄에는 처음 정한 session 이 남는다.
     */
    @Test
    @DisplayName("continues the same hermes session on the next turn")
    void continuesTheSameHermesSessionOnTheNextTurn() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "m", "p", TokenUsage.empty()));
        ChatTurn first = chat.send(dad, null, "안녕", "dad");

        stub().willReturn(HermesRunResult.of("run-2", "sess-1", "completed", "네", "m", "p", TokenUsage.empty()));
        ChatTurn second = chat.send(dad, first.conversationId(), "하나 더", "mom");

        String root = stub().received().get(0).sessionId();
        assertThat(root).startsWith("fos-");
        assertThat(stub().received().get(1).sessionId()).isEqualTo("sess-1");
        var conversation = conversations.findById(first.conversationId()).orElseThrow();
        assertThat(conversation.hermesSessionId()).as("다음에 보낼 session").isEqualTo("sess-1");
        assertThat(conversation.hermesRootSessionId()).as("루트 session").isEqualTo(root);
        assertThat(executions.findById(second.executionId()).orElseThrow().hermesSessionId())
            .as("둘째 실행 줄의 session")
            .isEqualTo(root);
    }


    @Test
    @DisplayName("사용자가 질문을 보내면 질문 없이 연 turn 의 수가 0 이 된다")
    void resetsAutoTurnCountWhenUserSendsQuestion() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "m", "p", TokenUsage.empty()));
        ChatTurn first = chat.send(dad, null, "안녕", "dad");
        jdbc.update("UPDATE conversation SET auto_turn_count = 3 WHERE id = ?", first.conversationId());
        assertThat(conversations.findById(first.conversationId()).orElseThrow().autoTurnCount())
            .isEqualTo(3);

        stub().willReturn(HermesRunResult.of("run-2", "sess-1", "completed", "네", "m", "p", TokenUsage.empty()));
        chat.send(dad, first.conversationId(), "하나 더", "dad");

        assertThat(conversations.findById(first.conversationId()).orElseThrow().autoTurnCount())
            .isZero();
    }


    @Test
    @DisplayName("목록에서 숨긴 대화에 사용자가 질문을 보내면 숨김이 풀려 다시 목록에 보인다")
    void showsHiddenConversationAgainWhenUserSendsQuestion() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "m", "p", TokenUsage.empty()));
        // 사람이 보낼 수 있는 보통 대화는 평가 전용 사용자의 것뿐이다. 보관함 목록 규칙은 같다.
        transactions.executeWithoutResult(status -> users.markEvaluation(dad.id(), Instant.now()));
        ChatTurn first = chat.send(dad, chat.startEmpty(dad, null).id(), "안녕", "dad");
        assertThat(conversationWriter.hideFromList(first.conversationId(), Instant.parse("2026-11-01T00:00:00Z")))
            .as("숨긴 대화 수")
            .isEqualTo(1);

        stub().willReturn(HermesRunResult.of("run-2", "sess-1", "completed", "네", "m", "p", TokenUsage.empty()));
        chat.send(dad, first.conversationId(), "하나 더", "dad");

        assertThat(conversations.findById(first.conversationId()).orElseThrow().hiddenAt())
            .as("질문 뒤의 숨긴 시각")
            .isNull();
    }


    /** Hermes 가 받은 session 을 그대로 돌려주게 한다. 실제 Hermes 가 모르는 id 를 받았을 때와 같다. */
    private void hermesEchoesSession() {
        stub().willAnswer(command -> HermesRunResult.of(
            "run-" + stub().received().size(),
            command.sessionId(),
            "completed",
            "네",
            "m",
            "p",
            TokenUsage.empty()));
    }


    @Test
    @DisplayName("새 대화의 첫 turn은 정한 session을 보내고 대화의 두 칸과 실행 줄에 제출 전에 적는다")
    void firstTurnSendsChosenSessionAndRecordsItBeforeSubmit() {
        CurrentUser dad = member("dad@example.com", "dad");
        AtomicReference<String> recordedAtSubmit = new AtomicReference<>();
        stub().willAnswer(command -> {
            // 제출하는 순간 이미 실행 줄에 session 이 적혀 있어야 한다.
            recordedAtSubmit.set(executions
                .findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 10))
                .getFirst()
                .hermesSessionId());
            return HermesRunResult.of("run-1", command.sessionId(), "completed", "네", "m", "p", TokenUsage.empty());
        });

        ChatTurn turn = chat.send(dad, null, "안녕", "dad");

        String sent = stub().received().getFirst().sessionId();
        assertThat(sent).startsWith("fos-");
        assertThat(recordedAtSubmit.get()).as("제출할 때 실행 줄의 session").isEqualTo(sent);
        var conversation = conversations.findById(turn.conversationId()).orElseThrow();
        assertThat(conversation.hermesSessionId()).isEqualTo(sent);
        assertThat(conversation.hermesRootSessionId()).isEqualTo(sent);
        assertThat(executions.findById(turn.executionId()).orElseThrow().hermesSessionId())
            .isEqualTo(sent);
    }


    @Test
    @DisplayName("둘째 turn은 같은 session을 보내고 새로 만들지 않는다")
    void secondTurnSendsSameSessionWithoutCreatingNew() {
        CurrentUser dad = member("dad@example.com", "dad");
        hermesEchoesSession();

        ChatTurn first = chat.send(dad, null, "안녕", "dad");
        ChatTurn second = chat.send(dad, first.conversationId(), "하나 더", "dad");

        String sent = stub().received().get(0).sessionId();
        assertThat(stub().received().get(1).sessionId()).isEqualTo(sent);
        assertThat(conversations.findById(first.conversationId()).orElseThrow().hermesRootSessionId())
            .isEqualTo(sent);
        assertThat(executions.findById(second.executionId()).orElseThrow().hermesSessionId())
            .isEqualTo(sent);
    }


    @Test
    @DisplayName("루트가 없는 옛 대화는 Hermes가 정한 session을 보내고 실행 줄에도 그 값을 적는다")
    void oldConversationWithoutRootSendsSessionChosenByHermesAndRecordsIt() {
        CurrentUser dad = member("dad@example.com", "dad");
        Long agentId = agents.findByCode("dad").orElseThrow().id();
        Conversation legacy = conversations.save(Conversation.startedForRoom(dad.id(), "옛 대화", agentId, Instant.now()));
        conversationWriter.touchSession(legacy.id(), "hermes-made-session", Instant.now());
        hermesEchoesSession();

        ChatTurn turn = chat.send(dad, legacy.id(), "이어서", "dad");

        assertThat(stub().received().getFirst().sessionId()).isEqualTo("hermes-made-session");
        assertThat(executions.findById(turn.executionId()).orElseThrow().hermesSessionId())
            .isEqualTo("hermes-made-session");
        assertThat(conversations.findById(legacy.id()).orElseThrow().hermesRootSessionId())
            .isNull();
    }


    @Test
    @DisplayName("고르지 않고 보냈고 세션이 답하지 못하면 요청한 profile 기본 provider와 모델을 적는다")
    void recordsRequestedDefaultWhenSessionCannotAnswer() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));

        ChatTurn turn = chat.send(dad, null, "안녕", "dad");

        AgentExecution execution = executions.findById(turn.executionId()).orElseThrow();
        assertThat(execution.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(execution.model()).as("model").isEqualTo("example-model");
        assertThat(execution.provider()).as("provider").isEqualTo("example-provider");
    }


    @Test
    @DisplayName("refuses a member with no profile bound and never calls the runtime")
    void refusesAMemberWithNoProfileBoundAndNeverCallsTheRuntime() {
        CurrentUser kid = member("kid@example.com", null);

        assertThatThrownBy(() -> chat.send(kid, null, "숙제 도와줘", "missing"))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.AGENT_NOT_FOUND);
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("refuses to read another member conversation")
    void refusesToReadAnotherMemberConversation() {
        CurrentUser dad = member("dad@example.com", "dad");
        CurrentUser mom = member("mom@example.com", "mom");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "m", "p", TokenUsage.empty()));
        ChatTurn dadTurn = chat.send(dad, null, "비밀 얘기", "dad");

        assertThatThrownBy(() -> chat.history(mom, dadTurn.conversationId(), MessageCursor.ALL).messages())
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND);
    }


    @Test
    @DisplayName("records a failed run so the usage view still shows it")
    void recordsAFailedRunSoTheUsageViewStillShowsIt() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willFail(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        assertThatThrownBy(() -> chat.send(dad, null, "안녕", "dad")).isInstanceOf(ApiException.class);

        var recorded = executions.findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 10));
        assertThat(recorded).singleElement().satisfies(execution -> {
            assertThat(execution.status()).isEqualTo(ExecutionStatus.FAILED);
            assertThat(execution.errorCode()).isEqualTo("HERMES_UNAVAILABLE");
        });
    }


    @Test
    @DisplayName("Hermes가 실패 결과를 돌려줘도 실행 줄 하나를 FAILED로 갱신한다")
    void updatesSingleRunRowToFailedWhenHermesReturnsFailure() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "failed", null, "dad", null, TokenUsage.empty()));

        assertThatThrownBy(() -> chat.send(dad, null, "안녕", "dad"))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_RUN_FAILED);

        assertThat(executions.findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 10)))
            .singleElement()
            .satisfies(execution -> {
                assertThat(execution.status()).isEqualTo(ExecutionStatus.FAILED);
                assertThat(execution.hermesRunId()).isEqualTo("run-1");
                assertThat(execution.errorCode()).isEqualTo("FAILED");
            });
    }


    /**
     * 모델이 {@code skill_view} 로 스킬을 읽으면 그 실행에 {@code MODEL} 호출 이력이 남는다. 같은 스킬을 참고
     * 파일까지 두 번 읽어도 한 줄이다. 도구 사건 자체는 다른 도구와 같이 남는다.
     */
    @Test
    @DisplayName("스트림에서 skill view 도구 사건이 오면 그 실행에 MODEL 이력이 하나 생긴다")
    void skillViewToolEventInStreamCreatesOneModelHistoryForRun() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(
            HermesRunResult.of("run-1", "sess-1", "completed", "장을 봤어요", "dad", null, TokenUsage.empty()));
        hermesStreams(
            skillViewStarted("shopping", "shopping"),
            new HermesRunEvent("tool.completed", null, "skill_view", null, 50L, false),
            skillViewStarted("shopping → references/list.md", "shopping"),
            new HermesRunEvent("tool.completed", null, "skill_view", null, 50L, false),
            new HermesRunEvent("run.completed", null, null, null, null, null));

        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "장보기 스킬을 써 줘", "dad", relayed::add);

        Long executionId = relayed.getLast().executionId();
        assertThat(skillUses.findByExecutionIdInOrderByExecutionIdAscSkillNameAsc(List.of(executionId)))
            .singleElement()
            .satisfies(use -> {
                assertThat(use.skillName()).isEqualTo("shopping");
                assertThat(use.source()).isEqualTo(SkillUseSource.MODEL);
            });
        assertThat(typesOf(eventsOf(executionId)))
            .containsExactly(
                ExecutionEventType.RUN_STARTED,
                ExecutionEventType.TOOL_STARTED,
                ExecutionEventType.TOOL_COMPLETED,
                ExecutionEventType.TOOL_STARTED,
                ExecutionEventType.TOOL_COMPLETED,
                ExecutionEventType.RUN_COMPLETED);
    }


    @Test
    @DisplayName("스트리밍 한 번이 RUN STARTED로 시작해 RUN COMPLETED로 끝나는 사건을 남긴다")
    void oneStreamLeavesEventsFromRunStartedToRunCompleted() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        hermesStreams(
            new HermesRunEvent("message.delta", "조각", null, null, null, null),
            new HermesRunEvent("tool.started", null, "web_search", "started", null, null),
            new HermesRunEvent("tool.completed", null, "web_search", null, 1500L, false),
            new HermesRunEvent("subagent.start", null, "researcher", "찾는다", null, null),
            new HermesRunEvent("subagent.complete", null, "researcher", "찾았다", 2000L, false),
            new HermesRunEvent("run.completed", null, null, null, null, null));

        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "도구를 써 줘", "dad", relayed::add);

        Long executionId = relayed.getLast().executionId();
        List<ExecutionEvent> recorded = eventsOf(executionId);
        assertThat(typesOf(recorded))
            .containsExactly(
                ExecutionEventType.RUN_STARTED,
                ExecutionEventType.TOOL_STARTED,
                ExecutionEventType.TOOL_COMPLETED,
                ExecutionEventType.SUBAGENT_STARTED,
                ExecutionEventType.SUBAGENT_COMPLETED,
                ExecutionEventType.RUN_COMPLETED);
        assertThat(recorded).extracting(ExecutionEvent::sequence).containsExactly(1, 2, 3, 4, 5, 6);
        assertThat(recorded.get(2).toolName()).isEqualTo("web_search");
        assertThat(recorded.get(2).durationMs()).isEqualTo(1500L);
        assertThat(recorded.get(3).subagentName()).isEqualTo("researcher");
        assertThat(recorded.get(3).toolName()).isNull();
        assertThat(relayed.stream().filter(it -> "tool".equals(it.type())).toList())
            .extracting(ChatEvent::phase)
            .containsExactly("started", "completed");
        assertThat(relayed.stream().filter(it -> "subagent".equals(it.type())).toList())
            .extracting(ChatEvent::phase)
            .containsExactly("started", "completed");
        var summary = chat.activitySummaries(chat.history(
            dad, access.requireOwnId(dad, relayed.getLast().conversationId()), MessageCursor.ALL).messages())
            .get(executionId);
        assertThat(summary.toolCount()).isEqualTo(1);
        assertThat(summary.subagentCount()).isEqualTo(1);
        assertThat(summary.durationMs()).isNotNull();
        assertThat(summary.uses())
            .extracting(ActivityUse::kind, ActivityUse::toolName)
            .containsExactly(tuple(ActivityUse.TOOL, "web_search"), tuple(ActivityUse.SUBAGENT, null));
    }


    @Test
    @DisplayName("원본 도구의 실패가 대화 사건에도 실패로 전달된다")
    void attachmentInspectionFailureIsRelayedAsFailure() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-1", "sess-1", "completed", "사진을 판독하지 못했다", "dad", null, TokenUsage.empty()));
        hermesStreams(new HermesRunEvent("tool.completed", null, "attachment_inspect", "원본 조회 실패", 500L, true));
        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "사진의 작은 글자는?", "dad", relayed::add);
        assertThat(relayed.stream().filter(event -> "tool".equals(event.type())).toList())
            .extracting(ChatEvent::failed)
            .containsExactly(true);
    }


    @Test
    @DisplayName("사건이 없는 자손은 작업 과정에 세지 않는다")
    void descendantWithoutEventsDoesNotCountAsWorkProcess() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        ChatTurn turn = chat.send(dad, null, "안녕", "dad");
        AgentExecution root = executions.findById(turn.executionId()).orElseThrow();
        executions.save(AgentExecution.builder()
            .userId(dad.id())
            .conversationId(turn.conversationId())
            .agentId(root.agentId())
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .profileName(root.profileName())
            .costMode(root.costMode())
            .status(ExecutionStatus.RUNNING)
            .startedAt(root.startedAt())
            .build());

        assertThat(chat.activitySummaries(chat.history(dad, turn.conversationId(), MessageCursor.ALL).messages()))
            .isEmpty();
    }


    /**
     * Hermes 도 실행이 끝났다는 사건을 보내므로 두 줄이 되기 쉽다. 이 검사가 그것을 막는다. 실행의 끝을
     * 적는 자리는 {@code ChatService} 하나여야 한다.
     */
    @Test
    @DisplayName("스트리밍 한 번이 RUN COMPLETED를 한 줄만 남긴다")
    void oneStreamLeavesExactlyOneRunCompletedRow() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        hermesStreams(
            new HermesRunEvent("tool.started", null, "web_search", "started", null, null),
            new HermesRunEvent("run.completed", null, null, null, null, null));

        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "안녕", "dad", relayed::add);

        assertThat(typesOf(eventsOf(relayed.getLast().executionId())))
            .filteredOn(ExecutionEventType.RUN_COMPLETED::equals)
            .hasSize(1);
    }


    @Test
    @DisplayName("글자 조각은 사건으로 저장하지 않는다")
    void doesNotStoreTextChunksAsEvents() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        hermesStreams(
            new HermesRunEvent("message.delta", "조각 하나", null, null, null, null),
            new HermesRunEvent("message.delta", "조각 둘", null, null, null, null));

        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "안녕", "dad", relayed::add);

        assertThat(relayed).filteredOn(event -> event.type().equals("delta")).hasSize(2);
        assertThat(typesOf(eventsOf(relayed.getLast().executionId())))
            .containsExactly(ExecutionEventType.RUN_STARTED, ExecutionEventType.RUN_COMPLETED);
    }


    @Test
    @DisplayName("자식 시작 사건만 저장하지 못해도 답은 남고 관측 누락 표시가 정상 종료 뒤에도 남는다")
    void keepsObservationGapWhenOnlyChildStartCannotBeSaved() {
        CurrentUser user = member("observer@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        hermesStreams(
            new HermesRunEvent(
                "subagent.start",
                null,
                null,
                "도우미 시작",
                null,
                null,
                "child-1",
                null,
                null,
                "child-session",
                null,
                null,
                null,
                null),
            new HermesRunEvent("run.completed", null, null, null, null, null));
        doThrow(new DataIntegrityViolationException("시작 사건 저장 실패"))
            .when(executionEvents)
            .save(argThat(event -> event.eventType() == ExecutionEventType.SUBAGENT_STARTED));

        ChatTurn turn = chat.send(user, null, "안녕", "dad");

        assertThat(turn.assistantText()).isEqualTo("네");
        AgentExecution execution = executions.findById(turn.executionId()).orElseThrow();
        assertThat(execution.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(execution.eventObservation()).isEqualTo(EventObservation.INCOMPLETE);
        assertThat(typesOf(eventsOf(turn.executionId())))
            .containsExactly(ExecutionEventType.RUN_STARTED, ExecutionEventType.RUN_COMPLETED);
    }


    @Test
    @DisplayName("사건 저장이 예외를 던져도 대화는 성공하고 중계도 이어진다")
    void conversationSucceedsAndRelayContinuesEvenIfEventSaveThrows() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-1", "sess-1", "completed", "저녁은 김치찌개", "dad", null, TokenUsage.empty()));
        hermesStreams(
            new HermesRunEvent("message.delta", "저녁은 ", null, null, null, null),
            new HermesRunEvent("tool.started", null, "web_search", "started", null, null));
        doThrow(new DataIntegrityViolationException("사건을 저장할 수 없다"))
            .when(executionEvents)
            .save(any(ExecutionEvent.class));

        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "오늘 저녁 뭐 먹을까?", "dad", relayed::add);

        ChatEvent done = relayed.getLast();
        assertThat(done.type()).isEqualTo("done");
        assertThat(relayed).extracting(ChatEvent::type).containsExactly("started", "delta", "tool", "done");
        assertThat(executions.findById(done.executionId()).orElseThrow().status())
            .isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(messages.findByConversationIdOrderByIdAsc(access.requireOwnId(dad, done.conversationId())))
            .last()
            .satisfies(message -> assertThat(message.content()).isEqualTo("저녁은 김치찌개"));
    }


    @Test
    @DisplayName("종료 사건 없이 스트림이 정상 EOF 로 닫혀도 답은 남고 관측 누락으로 기록한다")
    void keepsObservationGapWhenStreamClosesBeforeTerminalEvent() {
        CurrentUser user = member("eof@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        hermesStreams(new HermesRunEvent("message.delta", "네", null, null, null, null));

        ChatTurn turn = chat.send(user, null, "안녕", "dad");

        assertThat(turn.assistantText()).isEqualTo("네");
        AgentExecution saved = executions.findById(turn.executionId()).orElseThrow();
        assertThat(saved.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(saved.eventObservation()).isEqualTo(EventObservation.INCOMPLETE);
    }


    @Test
    @DisplayName("중단 종료 사건까지 정상적으로 읽으면 관측 완료로 기록한다")
    void interruptedTerminalEventCompletesObservation() {
        CurrentUser user = member("interrupted@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        hermesStreams(new HermesRunEvent("run.interrupted", null, null, null, null, null));

        ChatTurn turn = chat.send(user, null, "안녕", "dad");

        assertThat(executions.findById(turn.executionId()).orElseThrow().eventObservation())
            .isEqualTo(EventObservation.OBSERVED);
    }


    @Test
    @DisplayName("한 번에 받는 경로로 돈 실행이 도구를 부르지 않았으면 RUN STARTED와 RUN COMPLETED 둘만 남긴다")
    void nonStreamPathWithoutToolCallsLeavesOnlyRunStartedAndRunCompleted() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        hermesStreams(new HermesRunEvent("run.completed", null, null, null, null, null));

        ChatTurn turn = chat.send(dad, null, "안녕", "dad");

        List<ExecutionEvent> recorded = eventsOf(turn.executionId());
        assertThat(typesOf(recorded)).containsExactly(ExecutionEventType.RUN_STARTED, ExecutionEventType.RUN_COMPLETED);
        assertThat(recorded).extracting(ExecutionEvent::sequence).containsExactly(1, 2);
        assertThat(executions.findById(turn.executionId()).orElseThrow().eventObservation())
            .isEqualTo(EventObservation.OBSERVED);
    }


    @Test
    @DisplayName("넘어간 모델의 라벨은 ADMIN 역할에게만 주고 MEMBER 역할에게는 빈 묶음을 준다")
    void switchedLabelsGoOnlyToAdmin() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "dad", null, TokenUsage.empty()));
        ChatTurn turn = chat.send(dad, null, "안녕", "dad");
        executionEvents.save(ExecutionEvent.builder()
            .executionId(turn.executionId())
            .sequence(99)
            .eventType(ExecutionEventType.PROVIDER_SWITCHED)
            .detail("example-provider/example-model-small")
            .occurredAt(Instant.now())
            .build());
        List<ChatMessage> history = chat.history(dad, turn.conversationId(), MessageCursor.ALL).messages();
        CurrentUser asAdmin = new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), UserRole.ADMIN);

        assertThat(chat.switchedLabels(dad, history)).isEmpty();
        assertThat(chat.switchedLabels(asAdmin, history))
            .containsExactly(Map.entry(turn.executionId(), "example-provider/example-model-small"));
    }


    @Test
    @DisplayName("실행이 없는 대화의 넘어간 모델 라벨은 ADMIN 역할에게도 빈 묶음이다")
    void switchedLabelsOfHistoryWithoutExecutionsAreEmptyForAdmin() {
        CurrentUser asAdmin = new CurrentUser(1L, "admin@example.com", "admin", 1L, UserRole.ADMIN);

        assertThat(chat.switchedLabels(asAdmin, List.of())).isEmpty();
    }


    @Test
    @DisplayName("막히면 넘기지 않고 PROVIDER BLOCKED 로 실패한다")
    void blockedFailsAsProviderBlockedWithoutFallback() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturnInOrder(
            new HermesRunResult(
                "run-blocked",
                "sess-1",
                "failed",
                null,
                null,
                null,
                HermesRunResult.PROVIDER_AUTH_FAILED_PREFIX + " no account",
                TokenUsage.empty()),
            HermesRunResult.of("run-answer", "sess-1", "completed", "답", null, null, TokenUsage.empty()));

        List<ChatEvent> relayed = new ArrayList<>();
        assertThatThrownBy(() -> chat.stream(dad, null, "찾아 줘", "dad", relayed::add))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.PROVIDER_BLOCKED);

        assertThat(stub().received()).as("Hermes 를 부른 횟수").hasSize(1);
        assertThat(relayed).extracting(ChatEvent::type).doesNotContain("switched", "reset");
        assertThat(executions.findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 10)))
            .singleElement()
            .satisfies(execution -> {
                assertThat(execution.status()).isEqualTo(ExecutionStatus.FAILED);
                assertThat(execution.errorCode()).isEqualTo("PROVIDER_BLOCKED");
            });
    }


    @Test
    @DisplayName("Hermes가 실패로 끝나면 RUN FAILED가 남고 예외는 그대로 올라간다")
    void leavesRunFailedAndRethrowsWhenHermesEndsInFailure() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "failed", null, "dad", null, TokenUsage.empty()));

        assertThatThrownBy(() -> chat.send(dad, null, "안녕", "dad"))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_RUN_FAILED);

        Long executionId = executions
            .findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 10))
            .getFirst()
            .id();
        assertThat(eventsOf(executionId))
            .satisfiesExactly(
                started -> assertThat(started.eventType()).isEqualTo(ExecutionEventType.RUN_STARTED),
                failed -> {
                    assertThat(failed.eventType()).isEqualTo(ExecutionEventType.RUN_FAILED);
                    assertThat(failed.detail()).isEqualTo("FAILED");
                    assertThat(failed.sequence()).isEqualTo(2);
                });
    }


    @Test
    @DisplayName("제출이 실패하면 RUN FAILED 하나만 남는다")
    void leavesOnlyOneRunFailedWhenSubmitFails() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willFail(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        assertThatThrownBy(() -> chat.send(dad, null, "안녕", "dad")).isInstanceOf(ApiException.class);

        Long executionId = executions
            .findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 10))
            .getFirst()
            .id();
        assertThat(eventsOf(executionId)).singleElement().satisfies(event -> {
            assertThat(event.eventType()).isEqualTo(ExecutionEventType.RUN_FAILED);
            assertThat(event.detail()).isEqualTo("HERMES_UNAVAILABLE");
            assertThat(event.sequence()).isEqualTo(1);
        });
    }


    /** 그 에이전트의 스킬 목록을 이렇게 답하게 한다. 이름 뒤에 {@code :off} 를 붙이면 꺼진 스킬이다. */
    private void skillsOf(String agentCode, boolean skillsToolsetEnabled, String... names) {
        List<SkillListItem> items = Arrays.stream(names)
            .map(name -> name.endsWith(":off")
                ? new SkillListItem(name.substring(0, name.length() - 4), "", SkillSource.UPLOADED, false, null)
                : new SkillListItem(name, "", SkillSource.UPLOADED, true, null))
            .toList();
        doReturn(new SkillList(items, false, skillsToolsetEnabled, 30))
            .when(skillService)
            .commandList(argThat(agent -> agent != null && agentCode.equals(agent.code())));
    }


    private List<ExecutionSkillUse> skillUsesOf(Long executionId) {
        return skillUses.findByExecutionIdInOrderByExecutionIdAscSkillNameAsc(List.of(executionId));
    }


    private static void assertCode(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(expected);
    }


    private static HermesRunResult answered(String runId, String output) {
        return HermesRunResult.of(runId, "sess-1", "completed", output, "dad", null, TokenUsage.empty());
    }


    @Test
    @DisplayName("켜진 스킬의 커맨드는 Hermes 입력만 바꾸고 메시지는 원문으로 저장하며 COMMAND 이력을 남긴다")
    void enabledSkillCommandChangesOnlyHermesInputAndRecordsCommandHistory() {
        CurrentUser dad = member("dad@example.com", "dad");
        skillsOf("dad", true, "shopping", "cooking:off");
        stub().willReturn(answered("run-1", "장보기 목록이에요"));

        ChatTurn turn = chat.send(dad, freshRoom(dad), "/shopping 이번 주", "dad");

        Conversation conversation = conversations.findById(turn.conversationId()).orElseThrow();
        assertThat(stub().received()).singleElement().satisfies(command -> {
            assertThat(command.input())
                .isEqualTo(artifactService.agentPreamble(conversation, false) + WorkFolderNotice.UNREADABLE
                    + new SkillCommand("shopping", "이번 주").hermesInput())
                .contains("skill_view(name=\"shopping\")", "이번 주")
                .doesNotContain("/shopping");
        });
        assertThat(conversation.title()).as("대화 제목").isEqualTo("/shopping 이번 주");
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .first()
            .satisfies(message -> {
                assertThat(message.role()).isEqualTo(MessageRole.USER);
                assertThat(message.content()).isEqualTo("/shopping 이번 주");
            });
        assertThat(skillUsesOf(turn.executionId())).singleElement().satisfies(use -> {
            assertThat(use.skillName()).isEqualTo("shopping");
            assertThat(use.source()).isEqualTo(SkillUseSource.COMMAND);
        });
    }


    @Test
    @DisplayName("켜진 스킬이 아닌 커맨드는 SKILL COMMAND UNKNOWN 이고 대화도 메시지도 실행도 만들지 않는다")
    void commandOfDisabledSkillIsSkillCommandUnknownAndCreatesNothing() {
        CurrentUser dad = member("dad@example.com", "dad");
        skillsOf("dad", true, "shopping", "cooking:off");
        stub().willReturn(answered("run-1", "네"));

        assertCode(() -> chat.send(dad, null, "/nope 해 줘", "dad"), ErrorCode.SKILL_COMMAND_UNKNOWN);
        assertCode(() -> chat.send(dad, null, "/cooking", "dad"), ErrorCode.SKILL_COMMAND_UNKNOWN);
        List<ChatEvent> relayed = new ArrayList<>();
        assertCode(() -> chat.stream(dad, null, "/nope 해 줘", "dad", relayed::add), ErrorCode.SKILL_COMMAND_UNKNOWN);

        assertThat(messages.count()).as("메시지 수").isZero();
        assertThat(executions.count()).as("실행 수").isZero();
        assertThat(stub().received()).as("Hermes 에 보낸 것").isEmpty();
        assertThat(relayed).as("스트림 사건").isEmpty();
    }


    @Test
    @DisplayName("이어 쓰는 대화에서도 없는 이름이면 거절하고 메시지를 더하지 않는다")
    void unknownNameInContinuedConversationIsRejectedWithoutAddingMessage() {
        CurrentUser dad = member("dad@example.com", "dad");
        skillsOf("dad", true, "shopping");
        stub().willReturn(answered("run-1", "네"));
        ChatTurn first = chat.send(dad, null, "안녕", "dad");

        assertCode(() -> chat.send(dad, first.conversationId(), "/nope", null), ErrorCode.SKILL_COMMAND_UNKNOWN);

        assertThat(messages.findByConversationIdOrderByIdAsc(first.conversationId()))
            .as("메시지")
            .hasSize(2);
        assertThat(executions.count()).as("실행 수").isOne();
    }


    @Test
    @DisplayName("skills toolset 이 꺼진 에이전트는 켜진 스킬이어도 SKILL COMMAND UNKNOWN 이다")
    void skillsToolsetOffGivesSkillCommandUnknownEvenForEnabledSkill() {
        CurrentUser dad = member("dad@example.com", "dad");
        skillsOf("dad", false, "shopping");
        stub().willReturn(answered("run-1", "네"));

        assertCode(() -> chat.send(dad, null, "/shopping 이번 주", "dad"), ErrorCode.SKILL_COMMAND_UNKNOWN);

        assertThat(stub().received()).isEmpty();
        assertThat(executions.count()).isZero();
    }


    @Test
    @DisplayName("다시 시도도 바꾼 입력을 보내고 그 실행에 COMMAND 이력을 남긴다")
    void regenerationAlsoSendsChangedInputAndRecordsCommandHistory() {
        CurrentUser dad = member("dad@example.com", "dad");
        skillsOf("dad", true, "shopping");
        stub().willReturnInOrder(new HermesRunResult("first", "session", "failed", "", null, null, "failed", TokenUsage.empty()), answered("second", "새 답"));
        assertCode(() -> chat.send(dad, null, "/shopping 이번 주", "dad"), ErrorCode.HERMES_RUN_FAILED);
        Long conversationId = messages.findAll().getFirst().conversationId();
        Long firstExecutionId = executions.findAll().getFirst().id();

        List<ChatEvent> relayed = new ArrayList<>();
        chat.retryQuestion(dad, conversationId, relayed::add);

        String expected = artifactService.agentPreamble(
            conversations.findById(conversationId).orElseThrow(), false)
            + WorkFolderNotice.UNREADABLE + new SkillCommand("shopping", "이번 주").hermesInput();
        assertThat(stub().received()).extracting(command -> command.input()).containsExactly(expected, expected);
        Long retried = relayed.getLast().executionId();
        assertThat(retried).isNotEqualTo(firstExecutionId);
        assertThat(skillUsesOf(retried)).singleElement().satisfies(use -> {
            assertThat(use.skillName()).isEqualTo("shopping");
            assertThat(use.source()).isEqualTo(SkillUseSource.COMMAND);
        });
    }


    @Test
    @DisplayName("켜진 스킬 목록은 에이전트마다 캐시하고 SkillsChanged 를 받으면 다시 읽는다")
    void cachesEnabledSkillListPerAgentAndRereadsOnSkillsChanged() {
        // 캐시가 읽은 시각부터 재도록 시계를 멈춘다. 흐르는 시계에서는 아래 29초가 보관 시간을 넘길 수 있다.
        // 한국 시각 정오에 멈춘다. 자정 직전이면 아래 29초가 날을 넘겨 어제 대화를 요약하는 실행이 하나 더 간다
        clock.set(Instant.parse("2026-11-18T03:00:00Z"));
        CurrentUser dad = member("dad@example.com", "dad");
        Long agentId = agents.findByCode("dad").orElseThrow().id();
        skillsOf("dad", true, "shopping");
        stub().willReturn(answered("run-1", "네"));
        ChatTurn first = chat.send(dad, null, "/shopping 하나", "dad");
        chat.send(dad, first.conversationId(), "/shopping 둘", null);
        verify(skillService, times(1)).commandList(argThat(agent -> "dad".equals(agent.code())));

        // 목록이 바뀌어도 사건 전에는 들고 있던 목록으로 판별한다. 캐시 시간 안이다.
        skillsOf("dad", true, "shopping:off");
        clock.advance(Duration.ofSeconds(29));
        chat.send(dad, first.conversationId(), "/shopping 셋", null);

        applicationEvents.publishEvent(new SkillsChanged(agentId));

        assertCode(() -> chat.send(dad, first.conversationId(), "/shopping 넷", null), ErrorCode.SKILL_COMMAND_UNKNOWN);
        assertThat(stub().received()).as("Hermes 에 보낸 것").hasSize(3);
    }


    /** 이 검사가 쓰는 표를 비운다. 컨텍스트를 함께 쓰는 다음 검사에 행을 남기지 않게 검사 뒤에도 부른다. */
    private void deleteRows() {
        skillUses.deleteAll();
        contextSources.deleteAll();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        groupSettings.deleteAll();
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        memoryRepository.deleteAll();
        users.deleteAll();
    }
}
