package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.handoff.application.LoginReopens;
import com.bifos.assistant.connector.handoff.application.StoppedWorkRelease;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.workloop.application.LoginCardReopens;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 대화를 지우면 그 대화와 하위 작업에 열린 카드를 놓아 다른 대화가 브라우저를 쓸 수 있는지 실제 DB 와 하위 작업 흐름으로
 * 본다(docs/features/chat/mobile-default-chat/design.md 의 「대화를 지울 때」). 카드 줄은 판정 경로가 남기는 모양으로 넣는다. 결제 묶음에 든 카드는
 * {@code PaymentFlowsTest} 가 본다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=3", "hermes.run-timeout=3m"})
class DeletedConversationReleaseTest extends SubtaskTestSupport {

    @Autowired
    StoppedWorkRelease release;

    @Autowired
    BrowserTurnRequests requests;

    @Autowired
    TrackingBackgroundTasks background;

    @Autowired
    LoginCardReopens reopens;

    @Autowired
    LoginReopens logins;

    @Autowired
    ConnectorHandoffRepository actions;

    @Autowired
    ConversationAccess access;


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PAYMENT", "LOGIN"})
    @DisplayName("결제 카드나 로그인 카드가 열린 대화를 지우면 카드가 닫히고 다른 대화의 작업이 바로 브라우저를 쓴다")
    void closesOpenCardAndReturnsBrowser(String need) {
        runningBrowser();
        AgentExecution origin = archivedTurn();
        UUID card = insertAction(origin.id(), origin.conversationId(), null, need, null, null);
        String mark = held("다른대화일");
        Long otherWork = create(originTurn(), step(mark));
        eventually(() -> row(otherWork, 0).currentExecutionId() != null, "다른 대화의 하위 작업이 돈다");
        AgentExecution other = executions.findById(row(otherWork, 0).currentExecutionId()).orElseThrow();
        assertThat(requests.refusal(other)).as("카드가 열린 동안은 사람이 쓰는 중이다").isPresent();
        long messagesBefore = messages.count();

        deleteAndAwaitClosed(origin, card);

        assertThat(outcome(card)).isEqualTo("STOPPED");
        eventually(() -> requests.refusal(other).isEmpty(), "브라우저가 돌아와 다른 대화의 작업이 쓴다");
        assertThat(messages.count()).as("지운 대화에 글을 만들지 않는다").isEqualTo(messagesBefore);
        assertThat(notifications()).as("알림을 만들지 않는다").isZero();
        release(mark);
    }


    @Test
    @DisplayName("하위 작업이 띄운 카드도 대화를 지우면 닫히고 그 하위 작업은 다시 돌지 않고 그만둠으로 끝난다")
    void closesSubtaskCard() throws Exception {
        AgentExecution origin = archivedTurn();
        String mark = held("지울일");
        Long workId = create(origin, step(mark));
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        DelegatedSubtask running = row(workId, 0);
        UUID card = insertAction(running.currentExecutionId(), origin.conversationId(), null, "PAYMENT", null, null);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "카드를 띄운 하위 작업이 멈춘다");
        long executionsBefore = executions.count();
        long messagesBefore = messages.count();

        deleteAndAwaitClosed(origin, card);
        background.awaitIdle(WAIT_LIMIT);

        assertThat(outcome(card)).isEqualTo("STOPPED");
        assertThat(statuses(workId)).containsExactly(SubtaskStatus.STOPPED);
        assertThat(executions.count()).as("닫은 카드가 하위 작업이나 결과 답을 깨우지 않는다").isEqualTo(executionsBefore);
        assertThat(messages.count()).isEqualTo(messagesBefore);
        assertThat(notifications()).isZero();
    }


    @Test
    @DisplayName("카드 없이 브라우저 차례만 기다리던 하위 작업도 대화를 지우면 그만둠으로 끝나, 차례가 나도 지운 대화의 일을 이어서 하지 않는다")
    void stopsSubtaskWaitingForBrowser() throws Exception {
        String ahead = held("앞선일");
        Long aheadWork = create(originTurn(), step(ahead));
        assertThat(requests.refusal(started(aheadWork))).as("앞선 일이 브라우저 차례를 쥔다").isEmpty();
        AgentExecution origin = archivedTurn();
        String mark = held("지울일");
        Long workId = create(origin, step(mark));
        assertThat(requests.refusal(started(workId))).as("지울 대화의 일은 차례를 기다린다").isPresent();
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.BROWSER_WAIT, "브라우저를 기다리며 멈춘다");
        long executionsBefore = executions.count();

        chat.delete(dad, origin.conversationId());
        background.awaitIdle(WAIT_LIMIT);

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.STOPPED);
        release(ahead);
        eventually(() -> row(aheadWork, 0).status() == SubtaskStatus.SUCCEEDED, "앞선 일이 끝나 차례가 난다");
        background.awaitIdle(WAIT_LIMIT);
        assertThat(executions.count()).as("지운 대화의 일이 다시 돌지 않는다").isEqualTo(executionsBefore);
    }


    @Test
    @DisplayName("대화를 지울 때 돌던 하위 작업이 그 뒤 브라우저를 기다리며 멈추면 주기 점검이 그만둠으로 끝낸다")
    void sweepStopsLaterBrowserWait() throws Exception {
        String ahead = held("앞선일");
        Long aheadWork = create(originTurn(), step(ahead));
        assertThat(requests.refusal(started(aheadWork))).isEmpty();
        AgentExecution origin = archivedTurn();
        String mark = held("돌던일");
        Long workId = create(origin, step(mark));
        AgentExecution run = started(workId);

        chat.delete(dad, origin.conversationId());
        background.awaitIdle(WAIT_LIMIT);
        assertThat(requests.refusal(run)).as("지운 뒤에 차례를 청해 막힌다").isPresent();
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.BROWSER_WAIT, "브라우저를 기다리며 멈춘다");

        release.sweepDeleted();
        background.awaitIdle(WAIT_LIMIT);

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.STOPPED);
        release(ahead);
    }


    @Test
    @DisplayName("대화를 지워도 다른 대화의 브라우저를 기다리는 하위 작업은 그대로 기다린다")
    void keepsBrowserWaitOfOtherConversation() throws Exception {
        String ahead = held("앞선일");
        Long aheadWork = create(originTurn(), step(ahead));
        assertThat(requests.refusal(started(aheadWork))).isEmpty();
        String mark = held("다른일");
        Long otherWork = create(originTurn(), step(mark));
        assertThat(requests.refusal(started(otherWork))).isPresent();
        release(mark);
        eventually(() -> row(otherWork, 0).status() == SubtaskStatus.BROWSER_WAIT, "브라우저를 기다리며 멈춘다");

        chat.delete(dad, archivedTurn().conversationId());
        release.sweepDeleted();
        background.awaitIdle(WAIT_LIMIT);

        assertThat(statuses(otherWork)).containsExactly(SubtaskStatus.BROWSER_WAIT);
        release(ahead);
    }


    @Test
    @DisplayName("대화를 지우면 승인 대기는 실행하지 않고 끝내고, 승인한 실행이 도는 줄은 두었다가 끝난 뒤 훑기가 남은 카드를 닫는다")
    void refusesPendingAndLeavesExecuting() throws Exception {
        AgentExecution origin = archivedTurn();
        UUID pending = insertAction(origin.id(), origin.conversationId(), "PENDING", null, null, null);
        UUID executing = insertAction(origin.id(), origin.conversationId(), "EXECUTING", "TAB_CHECK", null, null);

        chat.delete(dad, origin.conversationId());
        background.awaitIdle(WAIT_LIMIT);

        assertThat(column("status", pending)).isEqualTo("REJECTED");
        assertThat(column("error_code", pending)).isEqualTo("task_stopped");
        assertThat(column("status", executing)).isEqualTo("EXECUTING");
        assertThat(outcome(executing)).isNull();

        jdbc.update("UPDATE connector_action SET status = 'UNKNOWN' WHERE public_id = ?", bytes(executing));
        release.sweepDeleted();
        background.awaitIdle(WAIT_LIMIT);

        assertThat(outcome(executing)).isEqualTo("STOPPED");
        assertThat(column("status", executing)).as("실행 결과는 바꾸지 않는다").isEqualTo("UNKNOWN");
    }


    @Test
    @DisplayName("다른 대화의 카드는 대화를 지울 때도, 지운 대화를 훑을 때도 그대로 열려 있다")
    void keepsOtherConversationsCard() throws Exception {
        AgentExecution origin = archivedTurn();
        AgentExecution elsewhere = originTurn();
        UUID kept = insertAction(elsewhere.id(), elsewhere.conversationId(), null, "PAYMENT", null, null);
        UUID waiting = insertAction(elsewhere.id(), elsewhere.conversationId(), "PENDING", null, null, null);

        chat.delete(dad, origin.conversationId());
        background.awaitIdle(WAIT_LIMIT);
        UUID late = insertAction(origin.id(), origin.conversationId(), null, "CAPTCHA", null, null);
        release.sweepDeleted();
        background.awaitIdle(WAIT_LIMIT);

        assertThat(outcome(late)).as("지운 뒤에 열린 카드는 훑기가 닫는다").isEqualTo("STOPPED");
        assertThat(outcome(kept)).isNull();
        assertThat(column("handoff_closed_at", kept)).isNull();
        assertThat(column("status", waiting)).isEqualTo("PENDING");
    }


    @Test
    @DisplayName("두 대화의 일이 로그인 카드 하나를 함께 기다릴 때 카드가 있는 대화를 지우면, 다른 대화의 일은 그만두지 않고 로그인을 다시 청하도록 이어 간다")
    void resumesOtherConversationSharingLogin() throws Exception {
        AgentExecution keeping = archivedTurn();
        String mark = held("남는일");
        Long workId = create(keeping, step(mark));
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        UUID own = insertAction(row(workId, 0).currentExecutionId(), keeping.conversationId(), null, "LOGIN", null, null);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "로그인을 기다리며 멈춘다");
        AgentExecution origin = archivedTurn();
        UUID shared = insertAction(origin.id(), origin.conversationId(), null, "LOGIN", null, null);
        // 다른 대화가 같은 사이트의 로그인을 청해 앞 카드를 대신했다
        jdbc.update("UPDATE delegated_subtask SET login_wait_handoff_id = ?, login_wait_execution_id = ? WHERE id = ?",
            bytes(shared), origin.id(), row(workId, 0).id());
        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'SUPERSEDED' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(own));

        chat.delete(dad, origin.conversationId());

        eventually(() -> row(workId, 0).status().terminal(), "남은 대화의 일이 끝난다");
        assertThat(outcome(shared)).isEqualTo("STOPPED");
        assertThat(statuses(workId)).containsExactly(SubtaskStatus.SUCCEEDED);
        assertThat(stub().received()).as("이어 가는 실행이 로그인을 다시 청하라는 글을 받는다")
            .anyMatch(command -> command.input().contains("로그인이 필요하면 다시 요청하고"));
    }


    @ParameterizedTest(name = "만료된 뒤 지우기={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("로그인 카드가 열린 채로 지우거나 시간이 지나 닫힌 뒤 지운 대화는 접근 검사가 다시 열기 요청을 먼저 거절해, 카드와 하위 작업과 실행이 그대로다")
    void neverReopensLoginCardOfDeletedConversation(boolean expiredBefore) throws Exception {
        AgentExecution origin = archivedTurn();
        String mark = held("로그인하던일");
        Long workId = create(origin, step(mark));
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        UUID card = insertAction(row(workId, 0).currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        jdbc.update("UPDATE connector_action SET login_site = 'example.com' WHERE public_id = ?", bytes(card));
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "로그인을 기다리며 멈춘다");
        UUID conversation = conversations.findById(origin.conversationId()).orElseThrow().publicId();
        if (expiredBefore) {
            jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'LOGIN_EXPIRED', login_dispatch = 'REOPENABLE' WHERE public_id = ?",
                Timestamp.from(Instant.now()), bytes(card));
            jdbc.update("UPDATE delegated_subtask SET status = 'LOGIN_EXPIRED', login_expired_subtask_id = id, ended_at = ? WHERE id = ?",
                Timestamp.from(Instant.now()), row(workId, 0).id());
            assertThat(logins.reopenable(actions.findByPublicId(card).orElseThrow())).as("지우기 전에는 다시 열 수 있다").isTrue();
            chat.delete(dad, origin.conversationId());
        } else {
            deleteAndAwaitClosed(origin, card);
        }
        background.awaitIdle(WAIT_LIMIT);
        List<SubtaskStatus> before = statuses(workId);
        String dispatch = column("login_dispatch", card);
        long executionsBefore = executions.count();

        assertThatThrownBy(() -> reopens.reopen(dad, access.requireOwnId(dad, conversation), card))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        background.awaitIdle(WAIT_LIMIT);

        assertThat(outcome(card)).isEqualTo(expiredBefore ? "LOGIN_EXPIRED" : "STOPPED");
        assertThat(column("login_dispatch", card)).as("여는 중으로 바뀌지 않는다").isEqualTo(dispatch);
        assertThat(statuses(workId)).isEqualTo(before).containsExactly(expiredBefore ? SubtaskStatus.LOGIN_EXPIRED : SubtaskStatus.STOPPED);
        assertThat(executions.count()).isEqualTo(executionsBefore);
    }


    /** 그 일의 첫 하위 작업이 시작한 실행이다. */
    private AgentExecution started(Long workId) {
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        return executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();
    }


    /** 지울 수 있는 대화의 끝난 답이다. 기본 대화는 지울 수 없어 따로 만든다. */
    private AgentExecution archivedTurn() {
        Conversation conversation = conversations.save(Conversation.startedBy(dad.id(), "지울 대화", worker.id(), Instant.now()));
        AgentExecution turn = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .conversationId(conversation.id())
            .profileName(CHIEF)
            .hermesSessionId("fos-" + UUID.randomUUID())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(Instant.now())
            .build());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED', finished_at = ? WHERE id = ?", Timestamp.from(Instant.now()), turn.id());
        return executions.findById(turn.id()).orElseThrow();
    }


    /** 대화를 지우고 뒤에서 도는 정리가 그 카드를 닫기를 기다린다. 문에 붙잡힌 다른 실행이 있을 수 있어 모든 스레드를 기다리지 않는다. */
    private void deleteAndAwaitClosed(AgentExecution origin, UUID card) {
        chat.delete(dad, origin.conversationId());
        eventually(() -> outcome(card) != null, "지운 대화의 카드가 닫힌다");
    }


    private String outcome(UUID publicId) {
        return column("handoff_outcome", publicId);
    }


    private String column(String name, UUID publicId) {
        return jdbc.queryForObject("SELECT " + name + " FROM connector_action WHERE public_id = ?", String.class, bytes(publicId));
    }


    private long notifications() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ?", Long.class, dad.id());
    }
}
