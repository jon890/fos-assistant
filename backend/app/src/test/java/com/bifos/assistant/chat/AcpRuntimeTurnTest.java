package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.infra.client.HermesModelClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeAcpAgent;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 런타임이 Hermes 가 아닌 에이전트의 대화 turn 이 ACP 구현으로 돌고 기록되는지 가짜 런타임으로 본다(런타임 추상화 스펙 REQ4, REQ5, REQ12). */
@BackendIntegrationTest
class AcpRuntimeTurnTest {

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
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    FakeAcpAgent acp;

    @Autowired
    StubHermesRunsClient hermes;

    @Autowired
    HermesModelClient hermesModels;

    private CurrentUser dad;


    @BeforeEach
    void setUp() {
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        AppUser user = users.save(AppUser.of("acp-dad@example.com", "acp-dad@example.com", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        Agent agent = Agent.of(
            "acp-dad", "acp-dad", "acp-dad", "http://agent-runtime.test/p/acp-dad", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id());
        agent.changeRuntime(RuntimeKind.ACP);
        primaries.make(dad, agents.save(agent));
    }


    /** 런타임 연결을 읽는 작업은 프로세스가 살아 있는 동안 돈다. 공통 확장이 남은 작업을 기다리기 전에 프로세스를 끝낸다. */
    @AfterEach
    void stopRuntime() {
        acp.killAll();
    }


    @Test
    @DisplayName("새 런타임의 turn 은 ACP 로 돌아 답하고 실행 기록에 런타임과 격리 단위와 모델이 남는다")
    void runsTurnOnAcpRuntimeAndRecordsRuntime() {
        Conversation conversation = chat.openRoom(dad);

        ChatTurn turn = chat.send(dad, conversation.id(), "안녕", null);

        assertThat(turn.assistantText()).isEqualTo("답");
        AgentExecution execution = executions.findById(turn.executionId()).orElseThrow();
        assertThat(execution.runtime()).isEqualTo(RuntimeKind.ACP);
        assertThat(execution.profileName()).isEqualTo("user-" + dad.id());
        assertThat(execution.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(execution.model()).isEqualTo("test-runtime-model");
        assertThat(acp.launchedUnits()).containsExactly("user-" + dad.id());
        assertThat(hermes.received()).isEmpty();
    }


    @Test
    @DisplayName("단계표가 모두 비고 Hermes profile 에 실제 기본 모델이 없어도 ACP turn 은 거절되지 않고 런타임의 모델로 답한다")
    void runsWithoutHermesDefaultModel() {
        HermesModelCatalog empty = new HermesModelCatalog(null, null, List.of());
        when(hermesModels.readCatalog(any(), any())).thenReturn(empty);
        when(hermesModels.readCatalog(any(), any(), anyBoolean())).thenReturn(empty);
        Conversation conversation = chat.openRoom(dad);

        ChatTurn turn = chat.send(dad, conversation.id(), "안녕", null);

        assertThat(turn.assistantText()).isEqualTo("답");
        assertThat(executions.findById(turn.executionId()).orElseThrow().model()).isEqualTo("test-runtime-model");
        assertThat(hermes.received()).isEmpty();
    }


    @Test
    @DisplayName("지침은 런타임에 보낸 첫 메시지 앞에 들어가고 사용자가 쓴 글로 끝난다")
    void sendsInstructionsInFirstPrompt() {
        Conversation conversation = chat.openRoom(dad);

        chat.send(dad, conversation.id(), "타이어 언제 갈았지", null);

        String prompt = acp.received("session/prompt").getFirst().path("prompt").get(0).path("text").asString();
        assertThat(prompt).startsWith("[지침]\n").contains("\n\n[메시지]\n").endsWith("타이어 언제 갈았지");
    }


    @Test
    @DisplayName("같은 대화의 다음 turn 은 앞 turn 의 세션으로 간다")
    void continuesSessionOnNextTurn() {
        Conversation conversation = chat.openRoom(dad);

        chat.send(dad, conversation.id(), "첫 질문", null);
        chat.send(dad, conversation.id(), "둘째 질문", null);

        assertThat(acp.received("session/new")).hasSize(1);
        assertThat(acp.received("session/prompt")).extracting(params -> params.path("sessionId").asString())
            .containsExactly("session-1", "session-1");
        assertThat(systemLines(conversation)).isEmpty();
    }


    @Test
    @DisplayName("런타임이 앞 세션을 불러오지 못하면 새 세션으로 답하고 대화에 알림 줄을 남긴다")
    void leavesNoticeWhenSessionIsLost() {
        Conversation conversation = chat.openRoom(dad);
        chat.send(dad, conversation.id(), "첫 질문", null);
        acp.killAll();
        acp.forgetSessions();

        ChatTurn turn = chat.send(dad, conversation.id(), "둘째 질문", null);

        assertThat(turn.assistantText()).isEqualTo("답");
        assertThat(systemLines(conversation)).containsExactly("에이전트가 앞 대화를 불러오지 못해 앞 내용을 이어받지 못했어요.");
    }


    @Test
    @DisplayName("런타임 프로세스가 죽으면 실행을 실패로 기록하고 Hermes 로 바꿔 돌리지 않으며 다음 메시지는 다시 띄워 돈다")
    void recordsFailureWithoutFallingBackToHermes() {
        Conversation conversation = chat.openRoom(dad);
        acp.scenario(turn -> turn.chunk("쓰다가").die());

        assertThatThrownBy(() -> chat.send(dad, conversation.id(), "질문", null)).isInstanceOf(ApiException.class);

        AgentExecution failed = executions.findAll().getFirst();
        assertThat(failed.status()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(failed.errorCode()).isEqualTo("INTERRUPTED");
        assertThat(hermes.received()).isEmpty();

        acp.scenario(turn -> turn.chunk("다시 답").end("end_turn"));
        assertThat(chat.send(dad, conversation.id(), "다시 질문", null).assistantText()).isEqualTo("다시 답");
    }


    @Test
    @DisplayName("런타임을 Hermes 로 바꿨다가 되돌리면 옛 세션을 잇지 않고 새 세션으로 돈다")
    void startsNewSessionAfterSwitchingRuntimeBackAndForth() {
        Conversation conversation = chat.openRoom(dad);
        chat.send(dad, conversation.id(), "첫 질문", null);
        changeRuntime(RuntimeKind.HERMES);
        hermes.willReturn(HermesRunResult.of("run-1", "sess-run-1", "completed", "헤르메스 답", "m", "p", TokenUsage.empty()));

        chat.send(dad, conversation.id(), "둘째 질문", null);
        changeRuntime(RuntimeKind.ACP);
        chat.send(dad, conversation.id(), "셋째 질문", null);

        assertThat(hermes.received()).singleElement()
            .satisfies(command -> assertThat(command.sessionId()).doesNotStartWith("acp:"));
        assertThat(acp.received("session/new")).hasSize(2);
        assertThat(acp.received("session/prompt")).extracting(params -> params.path("sessionId").asString())
            .containsExactly("session-1", "session-2");
        assertThat(systemLines(conversation)).isEmpty();
    }


    private void changeRuntime(RuntimeKind runtime) {
        Agent agent = agents.findByCode("acp-dad").orElseThrow();
        agent.changeRuntime(runtime);
        agents.save(agent);
    }


    private List<String> systemLines(Conversation conversation) {
        return messages.findAll().stream()
            .filter(message -> message.conversationId().equals(conversation.id()))
            .filter(message -> "SYSTEM".equals(message.role().name()))
            .map(ChatMessage::content)
            .toList();
    }
}
