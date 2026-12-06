package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.proactive.seed.application.KnowledgeSeedRunner;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.application.TurnSlot;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;

/**
 * 개인 지식 처음 채우기(docs/features/proactive/personal-knowledge/design.md 의 「처음 채우기(PR1)」, 스펙 REQ7)를 대역 Hermes 로 돌린다. 대역 Hermes 는
 * 답하기 전에 그 실행 번호로 지식 문서 제안을 남겨 모델의 {@code knowledge_write} 호출을 대신한다. 도구 경계는 {@code McpKnowledgeToolTest} 가 본다.
 * 모든 값은 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class KnowledgeSeedRunnerTest extends ProactiveTestSupport {

    @Autowired
    KnowledgeSeedRunner runner;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    FollowUpService followUps;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    UserExecutionLimiter limiter;

    private CurrentUser user;
    private Agent primary;


    @BeforeEach
    void prepareSeed() {
        jdbc.update("DELETE FROM knowledge_seed");
        when(connector.readToolGuard(anyString())).thenReturn(true);
        user = newUser();
        primary = primaries.make(user, newAgent(user));
    }


    @AfterEach
    void cleanSeed() {
        jdbc.update("DELETE FROM knowledge_seed");
        jdbc.update("DELETE FROM memory_capture WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", user.id());
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", user.id());
        jdbc.update("DELETE FROM follow_up WHERE user_id = ?", user.id());
    }


    @Test
    @DisplayName("배포 마이그레이션은 평가 전용 사용자를 뺀 사용자마다 기다리는 줄 하나를 넣는다")
    void migrationSkipsEvaluationUsers() throws Exception {
        CurrentUser evaluation = newUser();
        jdbc.update("UPDATE app_user SET evaluation = TRUE WHERE id = ?", evaluation.id());

        jdbc.update(migrationSql());

        assertThat(stateOf(user)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_seed WHERE user_id = ?", Long.class, evaluation.id())).isZero();
    }


    @Test
    @DisplayName("제안을 낸 처음 채우기는 기본 대화에 알림 줄 하나만 남기고 끝난다. 점검 대화에는 답이 없고 다시 돌지 않는다")
    void proposalsLeaveOneRoomLine() throws Exception {
        pending(user);
        followUps.create(user, new NewFollowUp("이사 업체 계약서 확인", null, false, null));
        answerAfter(proposals(2), "초안 2개");

        runAndSettle();

        assertThat(stateOf(user)).isEqualTo("DONE");
        ProactiveCheck check = onlyCheck();
        assertThat(check.trigger()).isEqualTo(CheckTrigger.KNOWLEDGE_SEED);
        assertThat(check.writesAllowed()).as("처음 채우기는 읽기 경계다").isFalse();
        assertThat(check.status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(check.outcome()).isEqualTo(CheckOutcome.NOTHING_NEW);
        assertThat(check.report()).isNull();
        assertThat(messages.findByConversationIdOrderByIdAsc(check.conversationId())).as("답, 보고, 무소식 줄이 없다").isEmpty();
        List<ChatMessage> room = messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id());
        assertThat(room).singleElement().satisfies(line -> {
            assertThat(line.role()).isEqualTo(MessageRole.SYSTEM);
            assertThat(line.content()).isEqualTo("검토할 지식 제안 2개가 있어요 [검토할 기억 열기](/memory)");
        });
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.instructions()).contains("처음 채우기", "knowledge_write", "5개까지", "원래 기억은 지우거나 고치지 않는다");
        assertThat(sent.input()).contains("<external-data>\n- 이사 업체 계약서 확인\n</external-data>");

        runner.runOnce();
        awaitIdle();

        assertThat(checks.findAll()).filteredOn(row -> row.userId().equals(user.id())).hasSize(1);
    }


    @Test
    @DisplayName("제안을 내지 않은 처음 채우기는 알림 줄 없이 끝난다")
    void noProposalsNoLine() throws Exception {
        pending(user);
        answerAfter(execution -> {
        }, "단서가 없다");

        runAndSettle();

        assertThat(stateOf(user)).isEqualTo("DONE");
        assertThat(rooms.find(user.id()).map(room -> messages.findByConversationIdOrderByIdAsc(room.id())).orElse(List.of())).isEmpty();
    }


    @Test
    @DisplayName("실패한 처음 채우기는 점검 대화에 줄을 남기지 않고 다시 시도하다가 세 번째에 FAILED 로 끝난다")
    void failuresRetryThenStop() throws Exception {
        pending(user);
        stub().willFail(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        // 한 차례가 끝난 시도를 정리하고 곧바로 다음 시도를 연다. 네 번째 차례가 세 번째 실패를 적는다
        for (int tick = 1; tick <= 4; tick++) {
            runner.runOnce();
            awaitIdle();
        }
        assertThat(jdbc.queryForObject("SELECT attempts FROM knowledge_seed WHERE user_id = ?", Integer.class, user.id())).isEqualTo(3);

        assertThat(stateOf(user)).isEqualTo("FAILED");
        List<ProactiveCheck> tried = checks.findAll().stream().filter(row -> row.userId().equals(user.id())).toList();
        assertThat(tried).hasSize(3).allMatch(row -> row.status() == CheckStatus.FAILED);
        assertThat(messages.findByConversationIdOrderByIdAsc(tried.getFirst().conversationId())).as("실패 알림 줄이 없다").isEmpty();
        runner.runOnce();
        assertThat(checks.findAll()).filteredOn(row -> row.userId().equals(user.id())).hasSize(3);
    }


    @Test
    @DisplayName("제안을 하나라도 낸 뒤 실패한 처음 채우기는 다시 돌지 않고 알림 줄을 남긴다")
    void failureAfterProposalIsDone() throws Exception {
        pending(user);
        stub().willAnswer(command -> {
            proposals(1).accept(rootExecution());
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down");
        });

        runAndSettle();

        assertThat(stateOf(user)).isEqualTo("DONE");
        assertThat(onlyCheck().status()).isEqualTo(CheckStatus.FAILED);
        assertThat(messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id()))
            .extracting(ChatMessage::content).containsExactly("검토할 지식 제안 1개가 있어요 [검토할 기억 열기](/memory)");
    }


    @Test
    @DisplayName("기동 정리가 살펴보기 줄만 닫고 루트 실행이 아직 돌면 끝나기를 기다렸다가 그 트리의 제안으로 끝낸다")
    void waitsForRootAfterRecovery() throws Exception {
        pending(user);
        answerAfter(proposals(1), "초안 1개");
        runner.runOnce();
        awaitIdle();
        ProactiveCheck check = onlyCheck();
        // 서버가 다시 떠 기동 정리가 줄만 INTERRUPTED 로 닫았고 다시 붙은 turn 은 아직 돈다
        jdbc.update("UPDATE proactive_check SET status = 'FAILED', error_code = 'INTERRUPTED' WHERE id = ?", check.id());
        jdbc.update("UPDATE agent_execution SET status = 'RUNNING' WHERE id = ?", check.rootExecutionId());

        runner.runOnce();
        awaitIdle();

        assertThat(stateOf(user)).isEqualTo("RUNNING");
        assertThat(checks.findAll()).filteredOn(row -> row.userId().equals(user.id())).hasSize(1);

        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", check.rootExecutionId());
        runner.runOnce();
        awaitIdle();

        assertThat(stateOf(user)).isEqualTo("DONE");
        assertThat(messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id()))
            .extracting(ChatMessage::content).containsExactly("검토할 지식 제안 1개가 있어요 [검토할 기억 열기](/memory)");
    }


    @Test
    @DisplayName("기본 비서가 없는 사용자는 돌리지 않고 SKIPPED 로 끝낸다")
    void skipsWithoutPrimary() throws Exception {
        CurrentUser lonely = newUser();
        pending(lonely);

        runner.runOnce();
        awaitIdle();

        assertThat(stateOf(lonely)).isEqualTo("SKIPPED");
        assertThat(checks.findAll()).noneMatch(row -> row.userId().equals(lonely.id()));
    }


    @Test
    @DisplayName("판정 plugin 이 없으면 열지 않고 한 시간마다 한 번 시도로 세며, 그 사이 설치되면 돌고 세 번째까지 없으면 SKIPPED 로 끝낸다")
    void waitsForGuardThenSkips() throws Exception {
        pending(user);
        answerAfter(execution -> {
        }, "끝");
        when(connector.readToolGuard(anyString())).thenReturn(false);

        runner.runOnce();
        runner.runOnce();

        assertThat(stateOf(user)).isEqualTo("PENDING");
        assertThat(attemptsOf(user)).as("한 시간 안에는 다시 세지 않는다").isEqualTo(1);
        clock.set(clock.instant().plus(Duration.ofHours(1)));
        runner.runOnce();
        assertThat(attemptsOf(user)).isEqualTo(2);

        when(connector.readToolGuard(anyString())).thenReturn(true);
        runAndSettle();

        assertThat(stateOf(user)).as("설치되면 돈다").isEqualTo("DONE");
        assertThat(onlyCheck().trigger()).isEqualTo(CheckTrigger.KNOWLEDGE_SEED);

        CurrentUser unguarded = newUser();
        primaries.make(unguarded, newAgent(unguarded));
        pending(unguarded);
        when(connector.readToolGuard(anyString())).thenReturn(false);
        for (int hour = 0; hour < 3; hour++) {
            clock.set(clock.instant().plus(Duration.ofHours(1)));
            runner.runOnce();
        }

        assertThat(stateOf(unguarded)).isEqualTo("SKIPPED");
        assertThat(checks.findAll()).noneMatch(row -> row.userId().equals(unguarded.id()));
    }


    @Test
    @DisplayName("자리를 쥔 사용자는 이번 차례에 건너뛰고 줄 없는 사용자는 돌지 않는다")
    void busyAndRowlessUsersDoNotRun() throws Exception {
        pending(user);
        answerAfter(execution -> {
        }, "끝");
        TurnSlot slot = limiter.acquireTurn(user.id());
        try {
            runner.runOnce();
            awaitIdle();
        } finally {
            slot.release();
        }

        assertThat(stateOf(user)).isEqualTo("PENDING");
        assertThat(checks.findAll()).noneMatch(row -> row.userId().equals(user.id()));

        jdbc.update("DELETE FROM knowledge_seed WHERE user_id = ?", user.id());
        runner.runOnce();
        awaitIdle();

        assertThat(checks.findAll()).noneMatch(row -> row.userId().equals(user.id()));
    }


    private void runAndSettle() throws InterruptedException {
        runner.runOnce();
        awaitIdle();
        runner.runOnce();
        awaitIdle();
    }


    /** 대역 Hermes 가 답하기 전에 그 실행 번호로 일을 하고 답한다. */
    private void answerAfter(Consumer<Long> work, String output) {
        stub().willAnswer(command -> {
            work.accept(rootExecution());
            return HermesRunResult.of("run-" + UUID.randomUUID(), null, "completed", output, "model", "provider", TokenUsage.empty());
        });
    }


    /**
     * 처음 채우기 실행이 남기던 지식 문서 제안을 그 실행 번호로 만든다. 지금 도구는 제안을 만들지 않고 처음 채우기의 예약도 꺼졌다(기억 저장 기준 설계의
     * 「처음 채우기」). 남은 줄을 정리하는 실행기를 지우기 전까지 이 길을 확인한다.
     */
    private Consumer<Long> proposals(int count) {
        return executionId -> {
            for (int i = 1; i <= count; i++) {
                Memory proposal = memories.save(Memory.proposed(user.id(), "초안 " + i, "초안 본문 " + i,
                    new MemoryPlacement(MemoryCollection.KNOWLEDGE.key(), MemoryRetrieval.SEARCH), executionId, null, Instant.now())
                    .asDocument("seed-" + UUID.randomUUID().toString().substring(0, 8)));
                captures.save(MemoryCapture.of(proposal.id(), user.id(), null, executionId, MemoryCaptureKind.PROPOSED, null, null, false));
            }
        };
    }


    private Long rootExecution() {
        return jdbc.queryForObject("SELECT MAX(id) FROM agent_execution WHERE user_id = ?", Long.class, user.id());
    }


    private ProactiveCheck onlyCheck() {
        List<ProactiveCheck> rows = checks.findAll().stream().filter(row -> row.userId().equals(user.id())).toList();
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }


    private void pending(CurrentUser target) {
        jdbc.update("INSERT INTO knowledge_seed (user_id, state, attempts, updated_at) VALUES (?, 'PENDING', 0, ?)", target.id(),
            Timestamp.from(clock.instant()));
    }


    private int attemptsOf(CurrentUser target) {
        return jdbc.queryForObject("SELECT attempts FROM knowledge_seed WHERE user_id = ?", Integer.class, target.id());
    }


    private String stateOf(CurrentUser target) {
        return jdbc.queryForObject("SELECT state FROM knowledge_seed WHERE user_id = ?", String.class, target.id());
    }


    private static String migrationSql() throws Exception {
        return new ClassPathResource("db/migration/V20261201234855__knowledge_seed_users.sql")
            .getContentAsString(StandardCharsets.UTF_8)
            .lines()
            .filter(line -> !line.startsWith("--"))
            .collect(Collectors.joining("\n"))
            .replace(";", "");
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
