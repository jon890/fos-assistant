package com.bifos.assistant.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.DeployIntakeTestSupport;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.deploy.application.dto.IntakeStatus;
import com.bifos.assistant.deploy.application.dto.IntakeStatus.State;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 각 기능이 실제 줄로 끊길 일을 세는지(무중단 배포 스펙 REQ3), 끊길 일 없음 판정 뒤에 새 입장권이 나가지 않는지(설계 「경합」, rule-68) 본다.
 */
@BackendIntegrationTest
class DeployIntakeWorkTest {

    @Autowired
    DeployIntake intake;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    private AppUser owner;
    private Agent agent;
    private Conversation conversation;


    @BeforeEach
    void setUp() {
        DeployIntakeTestSupport.settleLeftoverWork(jdbc);
        String email = "deploy-work-" + UUID.randomUUID() + "@example.com";
        owner = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        String code = "deploy-" + UUID.randomUUID().toString().substring(0, 8);
        agent = agents.save(Agent.of(
            code,
            "배포 검사",
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id()));
        conversation = conversations.save(Conversation.startedBy(owner.id(), "배포 검사", agent.id(), Instant.now()));
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM connector_action WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM quality_run WHERE status = 'RUNNING' AND group_id = ?", owner.groupId());
        jdbc.update("DELETE FROM agent_execution WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM conversation WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM agent WHERE owner_user_id = ?", owner.id());
        users.deleteById(owner.id());
    }


    @Test
    @DisplayName("도는 실행, 실행 중인 승인 호출, 진행 중인 확인은 종류별로 세고, 승인을 기다리는 호출만 남으면 끊길 일이 없다고 답한다")
    void countsRunningExecutionsAndExecutingActionsButNotPendingOnes() {
        AgentExecution running = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(agent.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.now())
            .build());
        Long executing = insertAction("EXECUTING");
        insertAction("PENDING");
        Long quality = insertQualityRun();

        Long pauseId = intake.pause(false).pauseId();
        IntakeStatus waiting = intake.status(pauseId);

        assertThat(waiting.state()).isEqualTo(State.WAITING);
        assertThat(waiting.work())
            .isEqualTo(Map.of("RUNNING_EXECUTIONS", 1, "EXECUTING_ACTIONS", 1, "RUNNING_QUALITY_RUNS", 1));

        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", running.id());
        jdbc.update("DELETE FROM connector_action WHERE id = ?", executing);
        jdbc.update("DELETE FROM quality_run WHERE id = ?", quality);
        assertThat(intake.status(pauseId).state()).as("승인을 기다리는 호출만 남았다").isEqualTo(State.DRAINED);
    }


    @Test
    @DisplayName("이어지는 실행이 동시에 입장권을 받는 동안 끊길 일 없음으로 바뀌어도, 그 뒤에는 새 입장권이 하나도 나가지 않는다")
    void grantsNoAdmissionAfterDrained() throws Exception {
        // 켜기는 끊길 일이 없으면 곧바로 DRAINED 다. 돌던 요청 하나를 쥐어 기다리는 중으로 켠 뒤 이어지는 실행을 돌린다.
        Admission held = intake.admitRequest().orElseThrow();
        Long pauseId = intake.pause(false).pauseId();
        AtomicBoolean drained = new AtomicBoolean();
        AtomicInteger late = new AtomicInteger();
        List<Future<?>> workers = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int worker = 0; worker < 8; worker++) {
                workers.add(pool.submit(() -> {
                    for (int attempt = 0; attempt < 2_000; attempt++) {
                        Optional<Admission> admitted = intake.admitFollowUp();
                        if (admitted.isEmpty()) {
                            return;
                        }
                        try (Admission admission = admitted.get()) {
                            // 판정이 DRAINED 를 돌려준 뒤에 입장권을 쥐고 있으면 판정 뒤에 통과한 시작이다.
                            if (drained.get()) {
                                late.incrementAndGet();
                            }
                            Thread.yield();
                        }
                    }
                }));
            }
            held.close();
            State state = State.WAITING;
            while (state != State.DRAINED) {
                state = intake.status(pauseId).state();
                if (state == State.WAITING && workers.stream().allMatch(Future::isDone)) {
                    state = intake.status(pauseId).state();
                    break;
                }
            }
            assertThat(state).isEqualTo(State.DRAINED);
            drained.set(true);
            for (Future<?> worker : workers) {
                worker.get(30, TimeUnit.SECONDS);
            }
        }

        assertThat(late).as("DRAINED 뒤에 나간 입장권").hasValue(0);
        assertThat(intake.admitFollowUp()).isEmpty();
        intake.release(pauseId);
        assertThat(intake.admitFollowUp()).isPresent().get().satisfies(Admission::close);
    }


    /** 그 상태의 승인 줄 하나를 넣는다. 승인 줄을 만드는 길은 커넥터 검사가 본다. */
    private Long insertAction(String status) {
        UUID actionId = UUID.randomUUID();
        jdbc.update(
            """
                INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk,
                    approval_mode, decision, passed, status, origin_execution_id, conversation_id, dedupe_key,
                    args_json, args_sha256, expires_at, created_at)
                VALUES (?, ?, ?, 'deploy-notes', 'write_note', 'mcp__demo__write_note', 'WRITE', 'REQUIRED',
                    'NEEDS_APPROVAL', FALSE, ?, 0, ?, ?, '{"text":"안녕"}', 'sha', ?, ?)
                """,
            bytes(actionId),
            owner.id(),
            agent.id(),
            status,
            conversation.id(),
            UUID.randomUUID().toString(),
            Timestamp.from(Instant.now().plusSeconds(3_600)),
            Timestamp.from(Instant.now().minusSeconds(60)));
        return jdbc.queryForObject("SELECT id FROM connector_action WHERE public_id = ?", Long.class, bytes(actionId));
    }


    /** 문항 사이처럼 실행 줄도 turn 도 없이 진행 중인 배포 뒤 확인 한 줄을 넣는다. */
    private Long insertQualityRun() {
        UUID runId = UUID.randomUUID();
        jdbc.update(
            """
                INSERT INTO quality_run (public_id, group_id, kind, trigger_type, status, started_at, item_count,
                    model_call_count, result_json, requested_by_user_id, created_at)
                VALUES (?, ?, 'DEPLOY_CHECK', 'PIPELINE', 'RUNNING', ?, 0, 0, '[]', NULL, ?)
                """,
            bytes(runId),
            owner.groupId(),
            Timestamp.from(Instant.now()),
            Timestamp.from(Instant.now()));
        return jdbc.queryForObject("SELECT id FROM quality_run WHERE public_id = ?", Long.class, bytes(runId));
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16)
            .putLong(id.getMostSignificantBits())
            .putLong(id.getLeastSignificantBits())
            .array();
    }
}
