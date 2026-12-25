package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.application.dto.JudgedConversation;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.quality.expect.domain.EvalObservation;
import com.bifos.assistant.quality.expect.domain.ExpectSource;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.quality.domain.MidTurnJudgment;
import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 평가 관찰({@code EvalObservations.open})이 실행 트리와 사건 줄에서 판정 값을 모으는지 본다. 옛 서비스 개념 판정 테스트
 * ({@code test/model-eval/concepts/concepts-eval-score.test.ts})의 「도구는 트리 전체의 끝난 Control Plane 도구만 이름으로 센다」 사례를 DB 의 실행
 * 줄과 사건 줄로 옮겼다.
 */
@BackendIntegrationTest
class EvalObservationTest {

    private static final Instant NOW = Instant.parse("2026-11-28T01:00:00Z");

    @Autowired
    EvalObservations observations;

    @Autowired
    DeployCheckObserver observer;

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
    ExecutionEventRepository events;

    @Autowired
    LoginJudgeExecutions judges;

    @Autowired
    JdbcTemplate jdbc;

    private CurrentUser owner;
    private Agent assistant;
    private Conversation conversation;
    private AgentExecution root;


    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        AppUser user = users.save(AppUser.of("eval-observe-" + suffix + "@example.com", "평가", 1L, UserRole.MEMBER));
        owner = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        assistant = agents.save(Agent.of(
            "eval-observe-" + suffix,
            "비서",
            "eval-observe-" + suffix,
            "http://agent-runtime.test/p/eval-observe-" + suffix,
            CostMode.API,
            CredentialScope.DEDICATED,
            AgentVisibility.PRIVATE,
            user.id()));
        conversation = conversations.save(Conversation.startedBy(user.id(), "평가 관찰", assistant.id(), NOW));
        root = executions.save(AgentExecution.builder()
            .userId(user.id())
            .conversationId(conversation.id())
            .agentId(assistant.id())
            .profileName(assistant.hermesProfile())
            .costMode(CostMode.API)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(NOW, NOW.plusSeconds(11))
            .build());
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE root_execution_id = ? OR id = ?)",
            root.id(), root.id());
        jdbc.update("DELETE FROM agent_execution WHERE root_execution_id = ? AND id <> ?", root.id(), root.id());
        jdbc.update("DELETE FROM agent_execution WHERE id = ?", root.id());
        jdbc.update("DELETE FROM chat_message WHERE conversation_id = ?", conversation.id());
        jdbc.update("DELETE FROM conversation WHERE id = ?", conversation.id());
        jdbc.update("DELETE FROM agent WHERE id = ?", assistant.id());
        jdbc.update("DELETE FROM app_user WHERE id = ?", owner.id());
    }


    @Test
    @DisplayName("끝나지 않은 도구 사건은 빼고 위임 자식 실행의 사건까지 세며, Hermes 내장 도구도 이름으로 모은다")
    void countsCompletedToolsAcrossTree() {
        AgentExecution child = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(assistant.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .delegationKey("eval-observe-" + UUID.randomUUID())
            .profileName("eval-observe-child")
            .costMode(CostMode.API)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(NOW.plusSeconds(2))
            .build());
        event(root, 1, ExecutionEventType.TOOL_COMPLETED, "mcp__fos_assistant__connector_list", false);
        event(root, 2, ExecutionEventType.TOOL_STARTED, "write_file", null);
        event(child, 1, ExecutionEventType.TOOL_COMPLETED, "mcp__fos_assistant__agent_list", false);
        event(child, 2, ExecutionEventType.TOOL_COMPLETED, "web_search", false);
        messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "연결된 플러그인 알려 줘", NOW));
        messages.save(ChatMessage.fromAssistant(conversation.id(), "연결된 플러그인은 없어요", root.id(), NOW.plusSeconds(11)));

        EvalObservation observation = observations.open(JudgedConversation.whole(owner, conversation.id(), null, null)).conversation();

        assertThat(observation.tools()).containsExactlyInAnyOrder(new ToolObservation("mcp__fos_assistant__connector_list", false),
            new ToolObservation("mcp__fos_assistant__agent_list", false), new ToolObservation("web_search", false));
        assertThat(observation.answer()).isEqualTo("연결된 플러그인은 없어요");
        assertThat(observation.answers()).containsExactly("연결된 플러그인은 없어요");
    }


    @Test
    @DisplayName("루트와 위임 자식의 도구 사건은 적힌 순서로 섞여, 자식이 실패한 뒤 루트가 다시 부른 호출이 실패 뒤에 온다")
    void ordersTreeToolsByEventOrder() {
        AgentExecution child = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(assistant.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .delegationKey("eval-observe-" + UUID.randomUUID())
            .profileName("eval-observe-child")
            .costMode(CostMode.API)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(NOW.plusSeconds(2))
            .build());
        event(child, 1, ExecutionEventType.TOOL_COMPLETED, "mcp__fos_assistant__browser_page_open", true);
        event(root, 1, ExecutionEventType.TOOL_COMPLETED, "mcp__fos_assistant__browser_page_open", false);

        EvalObservation observation = observations.open(JudgedConversation.whole(owner, conversation.id(), null, null)).conversation();

        assertThat(observation.tools()).containsExactly(new ToolObservation("mcp__fos_assistant__browser_page_open", true),
            new ToolObservation("mcp__fos_assistant__browser_page_open", false));
    }


    @Test
    @DisplayName("마지막 차례의 도구는 그 차례부터 연 루트의 도구만 따로 모으고, 대화 전체의 도구에는 앞 차례도 남긴다")
    void collectsLastTurnToolsFromLaterRoots() {
        AgentExecution second = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(assistant.id())
            .profileName(assistant.hermesProfile())
            .costMode(CostMode.API)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(NOW.plusSeconds(20), NOW.plusSeconds(30))
            .build());
        try {
            event(root, 1, ExecutionEventType.TOOL_COMPLETED, "mcp__fos_assistant__agent_delegate_steps", false);
            event(second, 1, ExecutionEventType.TOOL_COMPLETED, "mcp__fos_assistant__agent_status", false);

            EvalObservation observation = observations.open(new JudgedConversation(owner, conversation.id(), null, null, 0, 1, null, null)).conversation();

            assertThat(observation.tools()).containsExactly(new ToolObservation("mcp__fos_assistant__agent_delegate_steps", false),
                new ToolObservation("mcp__fos_assistant__agent_status", false));
            assertThat(observation.lastTurnTools()).containsExactly(new ToolObservation("mcp__fos_assistant__agent_status", false));
        } finally {
            jdbc.update("DELETE FROM execution_event WHERE execution_id = ?", second.id());
            jdbc.update("DELETE FROM agent_execution WHERE id = ?", second.id());
        }
    }


    @Test
    @DisplayName("동작 뒤 도구는 동작 직전 마지막 사건 번호 뒤에 적힌 것만 모으고, 새 루트 없이 기존 트리의 하위 작업이 이어 간 호출도 든다")
    void collectsToolsAfterActionInExistingTree() {
        AgentExecution child = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(assistant.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .delegationKey("eval-observe-" + UUID.randomUUID())
            .profileName("eval-observe-child")
            .costMode(CostMode.API)
            .status(ExecutionStatus.RUNNING)
            .startedAt(NOW.plusSeconds(2))
            .build());
        long lastWorkEvent = event(child, 1, ExecutionEventType.TOOL_COMPLETED, "mcp__fos_assistant__browser_page_read", false);
        event(child, 2, ExecutionEventType.MODEL_TURN_END, null, null);
        long beforeGiveBack = observer.lastEventId(conversation.id());
        event(child, 3, ExecutionEventType.TOOL_COMPLETED, "mcp__fos_assistant__browser_page_open", false);

        EvalActionTrail trail = new EvalActionTrail();
        trail.acted(beforeGiveBack);
        EvalObservation observation = observations.open(new JudgedConversation(owner, conversation.id(), null, null, 0, 0, trail, null)).conversation();

        assertThat(beforeGiveBack).as("마지막 사건 번호는 모델 측정 줄을 빼고 찾는다").isEqualTo(lastWorkEvent);
        assertThat(observation.afterActionTools()).containsExactly(new ToolObservation("mcp__fos_assistant__browser_page_open", false));
        assertThat(observations.open(JudgedConversation.whole(owner, conversation.id(), null, null)).conversation().afterActionTools()).isEmpty();
    }


    @Test
    @DisplayName("답 중 글 판단은 에이전트 번호가 있거나 없는 기록을 모두 읽고 대화 답과 다른 판단은 제외한다")
    void collectsOnlyMidTurnJudgments() {
        AgentExecution legacyJudge = judgmentChild(null);
        AgentExecution currentJudge = judgmentChild(assistant.id());
        AgentExecution loginJudge = judgmentChild(assistant.id());
        event(root, 1, ExecutionEventType.TOOL_COMPLETED, "web_search", false);
        event(loginJudge, 1, ExecutionEventType.RUN_COMPLETED, null, null);
        judgmentEvent(currentJudge, "steer");
        judgmentEvent(legacyJudge, "stop");

        ExpectSource source = observations.open(JudgedConversation.whole(owner, conversation.id(), null, null));

        assertThat(source.midTurnJudgments()).containsExactly(
            new MidTurnJudgment("stop", null), new MidTurnJudgment("steer", null));
    }


    @Test
    @DisplayName("판단 표시가 있는 실행은 실제로 돈 모델에서 빠지고, 표시가 없는 하위 작업은 다른 모델로 돌았어도 남는다")
    void servedModelsLeaveOutOnlyMarkedJudges() {
        AgentExecution judge = childOn("judge-model");
        AgentExecution delegated = childOn("other-model");
        judges.markJudge(judge.id());

        List<AgentExecution> tree = observer.descendants(List.of(root.id()));

        assertThat(tree).extracting(AgentExecution::id).containsExactlyInAnyOrder(judge.id(), delegated.id());
        assertThat(observer.judgeIds(List.of(root.id(), judge.id(), delegated.id()))).containsExactly(judge.id());
        assertThat(observer.servedModels(tree)).containsExactly(new ServedModel("other-provider", "other-model", null));
    }


    private AgentExecution childOn(String model) {
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(assistant.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .profileName(assistant.hermesProfile())
            .costMode(CostMode.API)
            .provider("other-provider")
            .model(model)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(NOW.plusSeconds(2))
            .build());
    }


    private AgentExecution judgmentChild(Long agentId) {
        AgentExecution execution = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agentId)
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .profileName(assistant.hermesProfile())
            .costMode(CostMode.API)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(NOW.plusSeconds(2))
            .build());
        judges.markJudge(execution.id());
        return execution;
    }


    private void judgmentEvent(AgentExecution execution, String intent) {
        events.save(ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(0)
            .eventType(ExecutionEventType.INTENT_JUDGED)
            .detail("{\"intent\":\"%s\"}".formatted(intent))
            .occurredAt(NOW)
            .build());
    }


    private long event(AgentExecution execution, int sequence, ExecutionEventType type, String toolName, Boolean failed) {
        return events.save(ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(sequence)
            .eventType(type)
            .toolName(toolName)
            .failed(failed)
            .occurredAt(NOW.plusSeconds(sequence))
            .build()).id();
    }
}
