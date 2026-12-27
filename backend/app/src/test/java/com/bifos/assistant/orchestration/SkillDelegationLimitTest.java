package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.work.application.SkillDelegations;
import com.bifos.assistant.orchestration.work.application.dto.SkillDelegationRun;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.library.application.service.SkillService;
import com.bifos.assistant.skill.library.application.dto.SkillList;
import com.bifos.assistant.skill.library.application.dto.SkillListItem;
import com.bifos.assistant.skill.library.application.dto.SkillSource;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.SmallExecutionLimit;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 스킬 맡기기도 사용자 동시 실행 한도(ADR-069)로 센다(docs/features/chat/assistant-hub/spec.md 의 REQ10). 맡긴 실행은 turn 자리를 쥐지 않아
 * 따로 세지 않으면 한 사람이 서버 전체 위임 한도까지 채운다. 한도는 2 다. 대화의 스킬 맡기기는 하위 작업 하나인 일이라 자리가 없으면 거절하지 않고 줄을
 * 선다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 */
@BackendIntegrationTest
@SmallExecutionLimit
class SkillDelegationLimitTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final String TEXT = "/커리어 · position-recommender 이번 주 공고";

    @Autowired
    SkillDelegations delegations;

    @Autowired
    ChatService chat;

    @Autowired
    TurnCancellation turns;

    @Autowired
    SkillService skillService;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    HermesRunsClient hermes;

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

    @Autowired
    DelegatedSubtaskRepository subtasks;

    private final CountDownLatch careerRelease = new CountDownLatch(1);
    private CurrentUser dad;


    @BeforeEach
    void setUp() {
        clean();
        StubHermesRunsClient stub = (StubHermesRunsClient)hermes;
        stub.reset();
        stub.willAnswer(command -> {
            if (command.profileName().equals("career")) {
                await(careerRelease);
            }
            return HermesRunResult.of(
                "run-" + command.profileName(), command.sessionId(), "completed", "답", "model", "provider", TokenUsage.empty());
        });
        AppUser user = users.save(AppUser.of("skill-delegation-limit@example.com", "아빠", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        primaries.make(dad, agents.save(agent("dad", "비서", user.id())));
        agents.save(agent("career", "커리어", user.id()));
        doReturn(new SkillList(List.of(new SkillListItem("position-recommender", "", SkillSource.UPLOADED, true, null)), false, true, 30))
            .when(skillService)
            .commandList(argThat(agent -> agent != null && "career".equals(agent.code())));
    }


    @AfterEach
    void tearDown() {
        careerRelease.countDown();
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (executions.findAll().stream().anyMatch(row -> row.status() == ExecutionStatus.RUNNING) && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        clean();
    }


    @Test
    @DisplayName("도는 스킬 맡기기로 사용자 자리가 차도 다음 맡기기는 거절하지 않고 질문을 남긴 채 줄을 서며, 한도를 넘겨 시작하지 않는다")
    void queuesWhenUserLimitIsFull() {
        Long conversationId = chat.openRoom(dad).id();
        delegations.delegate(dad, conversationId, "career", TEXT, TextSource.PERSON);
        delegations.delegate(dad, conversationId, "career", TEXT, TextSource.PERSON);
        long saved = messages.count();

        var third = delegations.delegate(dad, conversationId, "career", TEXT, TextSource.PERSON);

        assertThat(third.executionId()).as("자리가 없어 아직 시작하지 않았다").isNull();
        assertThat(messages.count()).as("질문은 남는다").isEqualTo(saved + 1);
        assertThat(subtasks.findAll()).hasSize(3);
        assertThat(executions.findAll().stream().filter(row -> row.status() == ExecutionStatus.RUNNING))
            .as("사용자 한도 2 를 넘겨 시작하지 않는다")
            .hasSizeLessThanOrEqualTo(2);
    }


    @Test
    @DisplayName("예약 작업의 스킬 맡기기는 대화 잠금만 잡고 맡긴 실행 하나만 세어, 다른 대화가 한 자리를 쓰는 중에도 남은 한 자리로 돈다")
    void scheduledDelegationTakesOneSlot() {
        Long busyConversationId = chat.startEmpty(dad, null).id();
        Long taskConversationId = chat.startEmpty(dad, null).id();
        careerRelease.countDown();
        TurnHandle busy = turns.open(dad.id(), busyConversationId);
        try {
            // TaskRunStarter 가 「/에이전트 · 스킬」 지시에서 잡는 잠금이다.
            TurnHandle lock = turns.openLockOnly(dad.id(), taskConversationId);
            try {
                SkillDelegationRun run = delegations.runScheduled(dad, taskConversationId, "예약 작업을 시작했어요", TEXT, null, false);

                assertThat(run.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
            } finally {
                turns.close(lock);
            }
            TurnHandle filler = turns.open(dad.id(), chat.startEmpty(dad, null).id());
            try {
                assertThatThrownBy(() -> turns.openLockOnly(dad.id(), taskConversationId))
                    .as("자리가 모두 찼으면 잠금을 잡지 않는다")
                    .isInstanceOf(ApiException.class)
                    .extracting(ex -> ((ApiException)ex).code())
                    .isEqualTo(ErrorCode.USER_BUSY);
            } finally {
                turns.close(filler);
            }
        } finally {
            turns.close(busy);
        }
    }


    private void clean() {
        subtasks.deleteAll();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        conversations.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS)) {
                fail("커리어 실행을 풀지 않았다");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    private static Agent agent(String code, String name, Long ownerId) {
        return Agent.of(
            code, name, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE, ownerId);
    }
}
