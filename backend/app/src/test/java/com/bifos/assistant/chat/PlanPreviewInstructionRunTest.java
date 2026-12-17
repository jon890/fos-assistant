package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 사람이 보낸 대화 turn 의 실제 실행 지시문에 계획 카드를 먼저 보이라는 구역이 들어가는지 본다(docs/features/agent/plan-preview/design.md 의
 * 「비서의 지시」). 운영 평가에서 비서가 계획 도구를 한 번도 부르지 않고 사이트를 바로 조작한 까닭이 이 규칙이 도구 설명에만 있었기 때문이다.
 * 설정은 운영과 같은 기본값(켜짐)으로 본다. 맡은 하위 작업의 실행에 이 구역이 없는 것은 {@code WorkPlanStartTest} 가 본다.
 */
@BackendIntegrationTest
class PlanPreviewInstructionRunTest {

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    HermesRunsClient hermes;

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


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    @Test
    @DisplayName("사람이 사이트 일을 시키면 맡길 에이전트가 없어도 그 turn 의 실행 지시문에 계획 카드를 먼저 보이라는 구역이 공통 지침 뒤에 들어간다")
    void conversationRunCarriesPlanFirstSection() {
        AppUser saved = users.save(AppUser.of("plan-rule@example.com", "plan-rule@example.com", 1L, UserRole.MEMBER));
        primaries.make(saved, agents.save(agent("plan-rule", saved.id())));
        CurrentUser user = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        stub().willReturnInOrder(HermesRunResult.of("run-1", "session", "completed", "계획을 보였어요.", "model", "provider", TokenUsage.empty()));

        chat.send(user, null, "쿠팡에서 두유 한 박스 장바구니에 담아 줘", "plan-rule");

        List<HermesRunCommand> received = stub().received();
        assertThat(received).hasSize(1);
        assertThat(received.get(0).instructions())
            .containsSubsequence("# 작업 지식", "# 맡기기 전 계획 카드", "agent_delegate_steps(mcp__fos_assistant__agent_delegate_steps)를 preview: true 로",
                "계획 카드를 보이기 전에는 화면 도구", "읽은 뒤에도 화면 도구를 쓰기 전에 계획 카드를 먼저 보인다", "조건이 갖춰진 계획은 서버가 바로 진행한다")
            .doesNotContain("# 맡길 수 있는 에이전트");
    }


    @Test
    @DisplayName("맡길 에이전트가 있는 사용자의 실행 지시문은 계획 카드 구역 뒤의 맡길 곳 구역에서도 바로 맡기기와 맡기기 전 로그인 확인을 계획 카드를 보이지 않는 일로 좁힌다")
    void delegationTargetsDoNotOverridePlanFirstSection() {
        AppUser saved = users.save(AppUser.of("plan-team@example.com", "plan-team@example.com", 1L, UserRole.MEMBER));
        primaries.make(saved, agents.save(agent("plan-team", saved.id())));
        agents.save(agent("plan-shop", saved.id()));
        CurrentUser user = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        stub().willReturnInOrder(HermesRunResult.of("run-1", "session", "completed", "계획을 보였어요.", "model", "provider", TokenUsage.empty()));

        chat.send(user, null, "쿠팡에서 두유 한 박스 장바구니에 담아 줘", "plan-team");

        assertThat(stub().received()).singleElement().satisfies(run -> {
            assertThat(run.instructions()).containsSubsequence(
                "# 맡기기 전 계획 카드", "# 맡길 수 있는 에이전트",
                "위 맡기는 기준은 계획 카드를 먼저 보일 일이 아닐 때만이다.",
                "계획 카드 없이 바로 맡길 때만이다.", "로그인해야 보이는 내 계정 화면", "[plan-shop]");
            if (AgentExecution.LAST_CHOICE_INTAKE) {
                assertThat(run.instructions()).containsSubsequence(
                    "# 맡길 수 있는 에이전트", "purchase_scope 로 먼저 맡긴다", "로그인해야 보이는 내 계정 화면");
            }
        });
    }


    private static Agent agent(String code, Long ownerId) {
        return Agent.of(code, code, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, ownerId);
    }
}
