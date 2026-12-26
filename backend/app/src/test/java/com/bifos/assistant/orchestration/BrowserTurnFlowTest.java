package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import com.bifos.assistant.browser.lock.application.BrowserHandovers;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 브라우저 차례의 판정과 줄 서기를 실제 DB 와 하위 작업 흐름으로 본다(docs/features/agent/multi-task-card/design.md 의 「브라우저 차례(PR3)」, 스펙
 * REQ8, DECISION8, DECISION33).
 *
 * <p>차례 청하기는 브라우저 도구나 플러그인 판정이 부르는 {@link BrowserTurnRequests} 를 직접 부른다. 차례를 쥘지는 {@link BrowserTurnHolders} 가
 * 하위 작업 상태, 실행, 열린 넘기기를 저장소 쿼리로 읽어 정한다. 줄의 단위 동작은 {@code BrowserTurnsTest} 가 본다.
 */
@BackendIntegrationTest
// 차례를 기다리는 도구는 실행 한도가 1분 아래로 남으면 포기한다(browser-lock 설계 「기다림과 포기」). 기본 1초 한도면 기다리자마자 포기하므로 늘린다
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=3", "hermes.run-timeout=3m"})
class BrowserTurnFlowTest extends SubtaskTestSupport {

    private static final String TURN_RESUME = "브라우저 차례가 왔다. 멈춘 단계부터 이어 간다.";
    private static final AskContent QUESTION = AskContent.of(List.of(new AskContent.Question(
        "받는 곳", "어느 주소로 보낼까요?", "주소가 둘이에요", false,
        List.of(new AskContent.Option("집", null, null, true), new AskContent.Option("회사", null, null, false)), "지난번에 집으로 받았어요")));

    @Autowired
    BrowserTurnRequests requests;

    @Autowired
    BrowserTurns turns;

    @Autowired
    BrowserTurnHolders holders;

    @Autowired
    BrowserHumanCharge charge;

    @Autowired
    DelegatedAskOpening askOpening;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    BrowserHandovers handovers;


    @AfterEach
    void deleteNotifications() {
        jdbc.update("DELETE FROM notification WHERE user_id = ?", dad.id());
    }


    @Test
    @DisplayName("로그인 카드를 열고 멈춘 하위 작업은 사람 차지 동안 맡아 둔 자리를 지켜 뒤 하위 작업이 브라우저 대기로 남고, 그 줄을 그만두면 뒤 하위 작업이 이어 간다")
    void loginPauseKeepsTurn() {
        runningBrowser();
        AgentExecution origin = originTurn();
        String first = held("로그인먼저");
        String second = held("로그인뒤");
        Long workId = create(origin, step(first), step(second));
        DelegatedSubtask ahead = running(workId, 0);
        DelegatedSubtask behind = running(workId, 1);
        String aheadKey = BrowserTurnKeys.subtask(ahead.id());

        assertThat(requests.refusal(execution(ahead))).isEmpty();
        assertThat(requests.refusal(execution(behind))).contains(BrowserTurnRequests.SUBTASK_BLOCKED);
        assertThat(holders.state(dad.id(), aheadKey, charge.read(dad.id()))).as("실행 중인 하위 작업은 쓰는 중이다").isEqualTo(HolderState.ACTIVE);

        insertAction(ahead.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(first);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "로그인 넘기기를 연 하위 작업이 멈춘다");
        release(second);
        eventually(() -> row(workId, 1).status() == SubtaskStatus.BROWSER_WAIT, "막힌 하위 작업이 브라우저 대기로 멈춘다");

        assertThat(holders.state(dad.id(), aheadKey, charge.read(dad.id()))).as("사람 차지를 만드는 로그인 카드를 쿼리가 찾는다").isEqualTo(HolderState.HANDED);
        turns.refresh(dad.id());
        assertThat(turns.ahead(dad.id(), aheadKey)).as("카드를 띄운 쪽이 맡아 둔 자리를 지킨다").contains(0);
        assertThat(turns.holder(dad.id())).as("사람 차지 동안은 아무에게도 차례를 주지 않는다").isEmpty();
        assertThat(row(workId, 1).status()).isEqualTo(SubtaskStatus.BROWSER_WAIT);

        jdbc.update("UPDATE user_browser SET screen_passed_at = ? WHERE user_id = ?", Instant.now(), dad.id());
        scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, ahead.id());
        turns.refresh(dad.id());
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED, "차례를 넘겨받은 하위 작업이 이어 가 끝난다");
        assertThat(subtaskRuns(behind).getLast().input()).startsWith(TURN_RESUME).contains("지금 화면을 다시 확인");
    }


    @Test
    @DisplayName("사람이 가져가면 하위 작업의 다음 호출은 TAKEN 으로 막혀 사람이 쓰는 중 카드 하나를 적고 멈추며, 돌려주면 새 글이 왔어도 메시지 없이 그 하위 작업이 먼저 차례를 받아 이어 간다")
    void takenSubtaskPausesAndResumesOnGiveBack() {
        runningBrowser();
        AgentExecution origin = originTurn();
        String mark = held("가져간일");
        Long workId = create(origin, step(mark));
        DelegatedSubtask subtask = running(workId, 0);
        AgentExecution run = execution(subtask);
        assertThat(requests.refusal(run)).isEmpty();

        handovers.takeOver(dad.id(), null);
        assertThat(requests.refusal(run)).contains(BrowserTurnRequests.TAKEN);
        assertThat(requests.refusal(run)).isPresent();
        String openTaken = "SELECT COUNT(*) FROM connector_action WHERE origin_execution_id = ? AND handoff_need = 'HUMAN_BROWSER'"
            + " AND handoff_closed_at IS NULL";
        assertThat(jdbc.queryForObject(openTaken, Integer.class, run.id())).as("하위 작업마다 카드는 하나다").isEqualTo(1);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "가져간 하위 작업이 멈춘다");

        messages.save(ChatMessage.fromUser(origin.conversationId(), dad.id(), "다른 것도 물어볼게요", Instant.now()));
        handovers.giveBack(dad.id(), null);

        assertThat(jdbc.queryForObject(openTaken, Integer.class, run.id())).as("하위 작업 카드는 새 글이 와도 넘어간 것으로 닫지 않고 이어 간다").isZero();
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "돌려받은 하위 작업이 이어 가 끝난다");
        assertThat(subtaskRuns(subtask).getLast().input()).as("메시지 없이 같은 하위 작업으로 이어 간다").doesNotContain("다른 것도 물어볼게요");
        assertThat(jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE origin_execution_id = ? AND handoff_need = 'HUMAN_BROWSER'",
            String.class, run.id())).isEqualTo("DONE");
    }


    @Test
    @DisplayName("오래된 로그인 카드가 열린 채 화면을 만지고 로그인하지 않은 채 돌려주면, 카드는 열어 두고 가져가 멈춘 하위 작업이 바로 차례를 받아 이어 간다")
    void openLoginCardDoesNotBlockGivenBackSubtask() {
        runningBrowser();
        AgentExecution origin = originTurn();
        String mark = held("오래된로그인");
        Long workId = create(origin, step(mark));
        DelegatedSubtask subtask = running(workId, 0);
        AgentExecution run = execution(subtask);
        assertThat(requests.refusal(run)).isEmpty();
        // 카드를 띄운 일의 차례를 이어받으면 화면의 기준 시각이 카드보다 앞이라 그 카드를 계속 센다
        jdbc.update("UPDATE user_browser SET screen_passed_at = ? WHERE user_id = ?", Timestamp.from(Instant.now().minusSeconds(1800)), dad.id());
        UUID login = insertAction(origin.id(), origin.conversationId(), null, "LOGIN", null, null);
        // 카드 뒤에 사람이 글을 보냈으면 넘어간 카드로 닫히므로 부탁한 글을 카드보다 앞에 둔다
        jdbc.update("UPDATE chat_message SET created_at = ? WHERE conversation_id = ?", Timestamp.from(Instant.now().minusSeconds(1800)), origin.conversationId());
        jdbc.update("UPDATE connector_action SET handoff_tab = 'TAB1', handoff_at = ? WHERE public_id = ?",
            Timestamp.from(Instant.now().minusSeconds(720)), bytes(login));
        doReturn(false).when(leftTabs).gone(any(), anyString(), any());
        doReturn(Optional.empty()).when(loginScreens).digest(any(), anyString());
        assertThat(requests.refusal(run)).as("오래된 카드는 사람 차지가 아니다").isEmpty();

        handovers.takeOver(dad.id(), null);
        assertThat(requests.refusal(run)).contains(BrowserTurnRequests.TAKEN);
        charge.humanInput(dad.id());
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "가져간 하위 작업이 멈춘다");
        handovers.giveBack(dad.id(), null);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE public_id = ? AND handoff_closed_at IS NULL", Integer.class, (Object)bytes(login)))
            .as("로그인 카드는 열어 둔다").isOne();
        assertThat(charge.read(dad.id()).human()).isFalse();
        assertThat(requests.refusal(run)).as("이어 가는 실행의 첫 호출이 바로 통과한다").isEmpty();
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "돌려받은 하위 작업이 이어 가 끝난다");
    }


    @Test
    @DisplayName("돌려줬지만 방금 띄운 로그인 카드가 아직 사람 차지면 하위 작업은 끝나지 않고 브라우저 대기로 남고, 그 카드가 닫히면 이어 간다")
    void givenBackSubtaskWaitsForFreshLoginCard() {
        runningBrowser();
        AgentExecution origin = originTurn();
        String mark = held("방금로그인");
        Long workId = create(origin, step(mark));
        DelegatedSubtask subtask = running(workId, 0);
        AgentExecution run = execution(subtask);
        assertThat(requests.refusal(run)).isEmpty();
        UUID login = insertAction(origin.id(), origin.conversationId(), null, "LOGIN", null, null);
        jdbc.update("UPDATE connector_action SET handoff_tab = 'TAB1' WHERE public_id = ?", (Object)bytes(login));
        doReturn(false).when(leftTabs).gone(any(), anyString(), any());
        doReturn(Optional.empty()).when(loginScreens).digest(any(), anyString());

        handovers.takeOver(dad.id(), null);
        handovers.giveBack(dad.id(), null);
        assertThat(requests.refusal(run)).contains(BrowserTurnRequests.SUBTASK_HUMAN);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.BROWSER_WAIT, "하위 작업이 브라우저 대기로 멈춘다");

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'STOPPED' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(login));
        turns.refresh(dad.id());
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "차례를 받은 하위 작업이 이어 가 끝난다");
        assertThat(subtaskRuns(subtask).getLast().input()).startsWith(TURN_RESUME);
    }


    @Test
    @DisplayName("질문을 열고 멈춘 하위 작업은 차례를 놓아, 막혔던 하위 작업이 기다리지 않고 이어 간다")
    void questionPauseReleasesTurn() {
        AgentExecution origin = originTurn();
        String first = held("질문먼저");
        String second = held("질문뒤");
        Long workId = create(origin, step(first), step(second));
        DelegatedSubtask ahead = running(workId, 0);
        DelegatedSubtask behind = running(workId, 1);

        assertThat(requests.refusal(execution(ahead))).isEmpty();
        assertThat(requests.refusal(execution(behind))).contains(BrowserTurnRequests.SUBTASK_BLOCKED);

        Boolean opened = transactions.execute(status -> askOpening.open(ahead.currentExecutionId(), QUESTION));
        assertThat(opened).isTrue();
        release(first);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "질문을 연 하위 작업이 멈춘다");
        assertThat(holders.state(dad.id(), BrowserTurnKeys.subtask(ahead.id()), charge.read(dad.id()))).as("질문 대기는 카드가 없어 놓는다").isEqualTo(HolderState.IDLE);

        release(second);
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED, "막혔던 하위 작업이 차례를 받아 이어 가 끝난다");
        assertThat(subtaskRuns(behind).getLast().input()).startsWith(TURN_RESUME);
        assertThat(row(workId, 0).status()).isEqualTo(SubtaskStatus.PAUSED);

        scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, ahead.id());
    }


    @Test
    @DisplayName("하위 작업이 아닌 실행은 트리에 도는 실행이 있으면 쓰는 중, 끝났어도 사람 차지를 만드는 로그인 카드가 있으면 HANDED, 카드가 닫히면 끝남이다")
    void turnHolderState() {
        runningBrowser();
        String mark = held("대화답");
        CompletableFuture<Void> answer = CompletableFuture.runAsync(() -> chat.send(dad, null, mark + " 를 한다", "subtask-chief"));
        AgentExecution turn = runningTurn();
        String key = BrowserTurnKeys.of(turn);

        assertThat(holders.state(dad.id(), key, charge.read(dad.id()))).isEqualTo(HolderState.ACTIVE);

        UUID handoff = insertAction(turn.id(), turn.conversationId(), null, "LOGIN", null, null);
        release(mark);
        answer.join();
        eventually(() -> !executions.findById(turn.id()).orElseThrow().status().name().equals("RUNNING"), "대화 답의 실행이 끝난다");
        assertThat(holders.state(dad.id(), key, charge.read(dad.id()))).isEqualTo(HolderState.HANDED);

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(handoff));
        assertThat(holders.state(dad.id(), key, charge.read(dad.id()))).isEqualTo(HolderState.GONE);
    }


    @Test
    @DisplayName("하위 작업이 차례를 쥔 동안 대화 답이 브라우저를 쓰려 하면 막는 글을 받고 줄에 서며, 하위 작업이 끝나면 기다리던 답이 차례를 받는다")
    void conversationTurnQueuesBehindSubtask() {
        AgentExecution origin = originTurn();
        String sub = held("하위브라우저");
        Long workId = create(origin, step(sub));
        DelegatedSubtask holder = running(workId, 0);
        assertThat(requests.refusal(execution(holder))).isEmpty();

        String mark = held("대화브라우저");
        CompletableFuture<Void> answer = CompletableFuture.runAsync(() -> chat.send(dad, null, mark + " 를 한다", "subtask-chief"));
        AgentExecution turn = runningTurn();
        String key = BrowserTurnKeys.of(turn);

        assertThat(requests.refusal(turn)).contains(BrowserTurnRequests.TURN_BLOCKED);
        assertThat(turns.ahead(dad.id(), key)).contains(1);

        CompletableFuture<BrowserTurnAnswer> waited = CompletableFuture.supplyAsync(() -> requests.await(turn));
        release(sub);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "차례를 쥔 하위 작업이 끝난다");
        eventually(() -> turns.holder(dad.id()).filter(key::equals).isPresent(), "하위 작업이 끝나며 기다리던 답에 차례를 넘긴다");
        // BrowserTurns.await 는 줄을 확인한 뒤 잠들기 전에 온 알림을 놓치면 wait-max(20초)를 다 기다리고, 그동안 대화 답의 문이 먼저 WAIT_LIMIT(15초)를 넘긴다.
        // 운영에서는 주기 훑기가 다시 깨우지만 테스트 설정은 훑기를 꺼 두므로, 훑기가 하는 다시 보기를 여기서 되풀이한다
        eventually(() -> {
            turns.refresh(dad.id());
            return waited.isDone();
        }, "기다리던 도구가 깨어난다");
        assertThat(waited.join()).as("기다리던 도구가 상한 안에 차례를 받는다").isEqualTo(BrowserTurnAnswer.GRANTED);
        assertThat(requests.refusal(turn)).as("받은 차례로 다음 브라우저 호출이 통과한다").isEmpty();

        release(mark);
        answer.join();
    }


    @Test
    @DisplayName("서버가 다시 떠 차례 줄이 비면 훑기가 브라우저 대기 하위 작업을 순번이 아니라 멈춘 순서로 다시 세워 먼저 멈춘 쪽부터 이어 간다")
    void sweepRebuildsLineAfterRestart() {
        AgentExecution origin = originTurn();
        String first = held("다시앞");
        String second = held("다시가운데");
        String third = held("다시뒤");
        Long workId = create(origin, step(first), step(second), step(third));
        DelegatedSubtask holder = running(workId, 0);
        DelegatedSubtask middle = running(workId, 1);
        DelegatedSubtask last = running(workId, 2);

        assertThat(requests.refusal(execution(holder))).isEmpty();
        assertThat(requests.refusal(execution(middle))).isPresent();
        assertThat(requests.refusal(execution(last))).isPresent();
        // 순번과 번호가 뒤인 하위 작업을 먼저 멈추게 해, 다시 세우는 순서가 순번이 아니라 멈춘 순서인지 본다
        release(third);
        eventually(() -> row(workId, 2).status() == SubtaskStatus.BROWSER_WAIT, "뒤 하위 작업이 먼저 브라우저 대기로 멈춘다");
        release(second);
        eventually(() -> row(workId, 1).status() == SubtaskStatus.BROWSER_WAIT, "가운데 하위 작업이 다음에 브라우저 대기로 멈춘다");
        assertThat(row(workId, 2).pausedAt()).isBefore(row(workId, 1).pausedAt());

        // 서버가 다시 뜬 것처럼 JVM 메모리의 줄만 비운다. 차례를 쥐었던 하위 작업은 다시 떴으면 기동 정리가 끝내므로 줄에 돌아오지 않는다
        lines().remove(dad.id());
        assertThat(turns.known(dad.id(), BrowserTurnKeys.subtask(middle.id()))).isFalse();

        scheduler.sweepOnce();
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED && row(workId, 2).status() == SubtaskStatus.SUCCEEDED,
            "다시 세운 두 하위 작업이 이어 가 끝난다");

        List<HermesRunCommand> received = stub().received();
        int middleResume = received.indexOf(subtaskRuns(middle).getLast());
        int lastResume = received.indexOf(subtaskRuns(last).getLast());
        assertThat(subtaskRuns(middle).getLast().input()).startsWith(TURN_RESUME);
        assertThat(subtaskRuns(last).getLast().input()).startsWith(TURN_RESUME);
        assertThat(lastResume).as("순번이 뒤라도 먼저 멈춘 하위 작업이 먼저 이어 간다").isLessThan(middleResume);
        release(first);
    }


    /** 그 순번의 하위 작업이 시작해 실행 줄이 붙을 때까지 기다린 줄이다. */
    private DelegatedSubtask running(Long workId, int seq) {
        eventually(() -> row(workId, seq).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        return row(workId, seq);
    }


    /** 대역 Hermes 에 붙잡힌, 하위 작업이 아닌 사람의 turn 실행이다. */
    private AgentExecution runningTurn() {
        eventually(() -> executions.findAll().stream()
            .anyMatch(e -> e.subtaskId() == null && e.status().name().equals("RUNNING")), "대화 답의 실행이 돈다");
        return executions.findAll().stream()
            .filter(e -> e.subtaskId() == null && e.status().name().equals("RUNNING"))
            .findFirst()
            .orElseThrow();
    }


    private AgentExecution execution(DelegatedSubtask subtask) {
        return executions.findById(subtask.currentExecutionId()).orElseThrow();
    }


    /** 그 하위 작업의 session 으로 대역 Hermes 에 간 실행이다. */
    private List<HermesRunCommand> subtaskRuns(DelegatedSubtask subtask) {
        return stub().received().stream().filter(command -> subtask.runtimeSessionId().equals(command.sessionId())).toList();
    }


    @SuppressWarnings("unchecked")
    private Map<Long, ?> lines() {
        Object target = AopTestUtils.getUltimateTargetObject(turns);
        return (Map<Long, ?>)ReflectionTestUtils.getField(target, "lines");
    }
}
