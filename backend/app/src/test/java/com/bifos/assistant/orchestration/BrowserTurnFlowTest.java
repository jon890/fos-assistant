package com.bifos.assistant.orchestration;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.IntStream;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.BrowserSeats;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 일마다 받는 브라우저와 자리를 기다리는 줄을 실제 DB 와 하위 작업 흐름으로 본다(docs/features/browser/browser-per-subtask/design.md).
 *
 * <p>차례 청하기는 브라우저 도구나 플러그인 판정이 부르는 {@link BrowserTurnRequests} 를 직접 부른다. 자리를 지킬지는 {@link BrowserTurnHolders} 가
 * 하위 작업 상태, 실행, 열린 넘기기를 저장소 쿼리로 읽어 정한다. 줄의 단위 동작은 {@code BrowserTurnsTest} 가 본다.
 */
@BackendIntegrationTest
// 차례를 기다리는 도구는 실행 한도가 1분 아래로 남으면 포기한다(browser-lock 설계 「기다림과 포기」). 기본 1초 한도면 기다리자마자 포기하므로 늘린다
@OverrideProperties({"assistant.user-execution.max-running=8", "assistant.delegation.max-running-subtasks=6", "hermes.run-timeout=3m"})
class BrowserTurnFlowTest extends SubtaskTestSupport {

    private static final String TURN_RESUME = "브라우저 차례가 왔다. 멈춘 단계부터 이어 간다.";
    private static final AskContent QUESTION = AskContent.of(List.of(new AskContent.Question(
        "받는 곳", "어느 주소로 보낼까요?", "주소가 둘이에요", false,
        List.of(new AskContent.Option("집", null, null, true), new AskContent.Option("회사", null, null, false)), "지난번에 집으로 받았어요")));

    @Autowired
    BrowserTurnRequests requests;

    @Autowired
    BrowserSeats seats;

    @Autowired
    UserBrowserService browsers;

    @Autowired
    BrowserTurnHolders holders;

    @Autowired
    BrowserHumanCharge charge;

    @Autowired
    DelegatedAsks asks;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    HandoffButtons buttons;


    @AfterEach
    void deleteNotifications() {
        jdbc.update("DELETE FROM notification WHERE user_id = ?", dad.id());
    }


    @Test
    @DisplayName("하위 작업 넷이 저마다 자기 브라우저를 받아 동시에 일하고, 다섯째는 브라우저 대기로 멈췄다가 앞의 하나가 끝나면 이어 간다")
    void fourSubtasksWorkAtOnceAndFifthWaits() {
        AgentExecution origin = originTurn();
        List<String> marks = List.of(held("자리하나"), held("자리둘"), held("자리셋"), held("자리넷"), held("자리다섯"));
        Long workId = create(origin, marks.stream().map(mark -> step(mark)).toArray(NewSubtask[]::new));
        List<DelegatedSubtask> rows = IntStream.range(0, marks.size()).mapToObj(seq -> running(workId, seq)).toList();

        for (DelegatedSubtask row : rows.subList(0, BrowserSeats.PER_USER)) {
            assertThat(requests.refusal(execution(row))).as("자기 브라우저를 받는다").isEmpty();
        }
        DelegatedSubtask fifth = rows.getLast();
        assertThat(requests.refusal(execution(fifth))).contains(BrowserTurnRequests.SUBTASK_BLOCKED);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT work_key) FROM user_browser WHERE user_id = ?", Integer.class, dad.id()))
            .isEqualTo(BrowserSeats.PER_USER);

        release(marks.getLast());
        eventually(() -> row(workId, 4).status() == SubtaskStatus.BROWSER_WAIT, "자리를 받지 못한 하위 작업이 브라우저 대기로 멈춘다");
        assertThat(turns.ahead(work(fifth))).contains(0);
        release(marks.getFirst());
        eventually(() -> row(workId, 4).status() == SubtaskStatus.SUCCEEDED, "앞의 하나가 끝나면 기다리던 하위 작업이 이어 가 끝난다");
        assertThat(subtaskRuns(fifth).getLast().input()).startsWith(TURN_RESUME);
        assertThat(seats.holds(work(rows.get(1)))).as("도는 일의 브라우저는 그대로다").isTrue();
        marks.subList(1, 4).forEach(this::release);
    }


    @Test
    @DisplayName("로그인 카드를 열고 멈춘 하위 작업은 자기 브라우저를 지키고 다른 하위 작업을 막지 않으며, 그만두면 자리를 비운다")
    void loginPauseKeepsOwnBrowserOnly() {
        AgentExecution origin = originTurn();
        String first = held("로그인먼저");
        String second = held("로그인뒤");
        Long workId = create(origin, step(first), step(second));
        DelegatedSubtask waiting = running(workId, 0);
        DelegatedSubtask other = running(workId, 1);
        runningBrowser(work(waiting));
        assertThat(holders.state(work(waiting), charge.read(work(waiting)))).as("실행 중인 하위 작업은 쓰는 중이다").isEqualTo(HolderState.ACTIVE);

        insertAction(waiting.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(first);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "로그인 넘기기를 연 하위 작업이 멈춘다");
        turns.refresh(work(waiting));

        assertThat(holders.state(work(waiting), charge.read(work(waiting)))).isEqualTo(HolderState.WAITING);
        assertThat(seats.holds(work(waiting))).as("로그인을 기다리는 일은 자기 자리를 지킨다").isTrue();
        assertThat(charge.read(work(waiting)).human()).as("넘겨받은 것은 그 브라우저뿐이다").isTrue();
        assertThat(charge.read(work(other)).human()).isFalse();
        assertThat(requests.refusal(execution(other))).as("다른 하위 작업은 기다리지 않는다").isEmpty();
        release(second);
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED, "다른 하위 작업은 로그인을 기다리는 동안 끝난다");

        scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, waiting.id());
        turns.refresh(work(waiting));
        assertThat(seats.holds(work(waiting))).as("그만두면 자리를 비운다").isFalse();
    }


    @Test
    @DisplayName("화면을 넘긴 하위 작업의 다음 호출은 HANDED 로 막혀 멈추고, 그 카드를 마치면 새 글이 왔어도 메시지 없이 그 하위 작업이 같은 브라우저로 이어 간다")
    void handedSubtaskPausesAndResumesOnFinish() {
        AgentExecution origin = originTurn();
        String mark = held("넘긴일");
        Long workId = create(origin, step(mark));
        DelegatedSubtask asking = running(workId, 0);
        runningBrowser(work(asking));

        UUID card = insertAction(asking.currentExecutionId(), origin.conversationId(), null, "HUMAN_STEP", null, null);
        turns.refresh(work(asking));
        assertThat(requests.refusal(execution(asking))).contains(BrowserTurnRequests.HANDED);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "화면을 넘긴 하위 작업이 멈춘다");
        turns.refresh(work(asking));
        assertThat(seats.holds(work(asking))).as("카드를 기다리는 동안 자기 자리를 지킨다").isTrue();

        messages.save(ChatMessage.fromUser(origin.conversationId(), dad.id(), "다른 것도 물어볼게요", Instant.now()));
        assertThat(buttons.close(dad, origin.conversationId(), card, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "카드를 마친 하위 작업이 이어 가 끝난다");
        assertThat(subtaskRuns(asking).getLast().input()).as("메시지 없이 같은 하위 작업으로 이어 간다").doesNotContain("다른 것도 물어볼게요");
        assertThat(jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(card))).isEqualTo("DONE");
    }


    @Test
    @DisplayName("같은 대화의 앞 답이 띄운 카드를 사람이 쓰는 동안에도 새 답은 자기 브라우저로 일하고, 카드를 마치면 앞 일이 앞 브라우저로 이어 간다")
    void newAnswerWorksWhileHumanUsesEarlierCard() {
        AgentExecution origin = originTurn();
        BrowserKey earlier = BrowserTurnKeys.browser(origin);
        runningBrowser(earlier);
        UUID card = insertAction(origin.id(), origin.conversationId(), null, "HUMAN_STEP", null, null);
        turns.refresh(earlier);
        assertThat(charge.read(earlier).human()).isTrue();

        String mark = held("새부탁");
        CompletableFuture<Void> answer = CompletableFuture.runAsync(() -> chat.send(dad, origin.conversationId(), mark + " 를 한다", CHIEF));
        AgentExecution turn = runningTurn();
        assertThat(BrowserTurnKeys.browser(turn)).isNotEqualTo(earlier);
        assertThat(requests.refusal(turn)).as("새 답은 앞 카드를 기다리지 않는다").isEmpty();
        assertThat(requests.refusal(origin)).as("앞 일은 사람이 마칠 때까지 조작하지 않는다").contains(BrowserTurnRequests.TURN_HANDED);
        release(mark);
        answer.join();

        int before = stub().received().size();
        buttons.close(dad, origin.conversationId(), card, HandoffCloseOutcome.DONE);
        eventually(() -> stub().received().size() > before, "카드를 마치면 앞 일이 이어 간다");
        assertThat(executions.findAll()).filteredOn(run -> run.id() > turn.id() && run.subtaskId() == null)
            .as("이어 간 답이 앞 브라우저를 물려받는다").isNotEmpty().allSatisfy(run -> assertThat(BrowserTurnKeys.browser(run)).isEqualTo(earlier));
    }


    @Test
    @DisplayName("질문을 열고 멈춘 하위 작업도 자기 브라우저를 지켜, 답을 받은 뒤 보던 화면에서 이어 갈 수 있다")
    void questionPauseKeepsBrowser() {
        AgentExecution origin = originTurn();
        String mark = held("질문먼저");
        Long workId = create(origin, step(mark));
        DelegatedSubtask asking = running(workId, 0);
        runningBrowser(work(asking));

        transactions.executeWithoutResult(status -> assertThat(asks.open(asking.currentExecutionId(), QUESTION)).isTrue());
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "질문을 연 하위 작업이 멈춘다");
        turns.refresh(work(asking));

        assertThat(holders.state(work(asking), charge.read(work(asking)))).isEqualTo(HolderState.WAITING);
        assertThat(seats.holds(work(asking))).isTrue();
        assertThat(charge.read(work(asking)).human()).as("질문은 화면을 넘긴 것이 아니다").isFalse();

        scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, asking.id());
    }


    @Test
    @DisplayName("하위 작업이 아닌 실행은 트리에 도는 실행이 있으면 쓰는 중, 끝났어도 열린 로그인 카드가 있으면 기다림, 카드가 닫히면 끝남이다")
    void turnHolderState() {
        String mark = held("대화답");
        CompletableFuture<Void> answer = CompletableFuture.runAsync(() -> chat.send(dad, null, mark + " 를 한다", "subtask-chief"));
        AgentExecution turn = runningTurn();
        BrowserKey key = BrowserTurnKeys.browser(turn);
        runningBrowser(key);

        assertThat(holders.state(key, charge.read(key))).isEqualTo(HolderState.ACTIVE);

        UUID handoff = insertAction(turn.id(), turn.conversationId(), null, "LOGIN", null, null);
        release(mark);
        answer.join();
        eventually(() -> !executions.findById(turn.id()).orElseThrow().status().name().equals("RUNNING"), "대화 답의 실행이 끝난다");
        assertThat(holders.state(key, charge.read(key))).isEqualTo(HolderState.WAITING);

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(handoff));
        assertThat(holders.state(key, charge.read(key))).isEqualTo(HolderState.GONE);
        turns.refresh(key);
        assertThat(seats.holds(key)).as("끝난 답은 자리를 비운다").isFalse();
    }


    @Test
    @DisplayName("대화 답은 하위 작업과 서로 막지 않고 자기 브라우저를 받으며, 하위 작업이 자리를 모두 쓰면 기다렸다가 하나가 끝나면 받는다")
    void conversationTurnGetsOwnBrowserOrWaits() {
        AgentExecution origin = originTurn();
        List<String> marks = List.of(held("하위하나"), held("하위둘"), held("하위셋"), held("하위넷"));
        Long workId = create(origin, marks.stream().map(mark -> step(mark)).toArray(NewSubtask[]::new));
        List<DelegatedSubtask> rows = IntStream.range(0, marks.size()).mapToObj(seq -> running(workId, seq)).toList();
        rows.subList(0, 3).forEach(row -> assertThat(requests.refusal(execution(row))).isEmpty());

        String mark = held("대화브라우저");
        CompletableFuture<Void> answer = CompletableFuture.runAsync(() -> chat.send(dad, null, mark + " 를 한다", "subtask-chief"));
        AgentExecution turn = runningTurn();
        BrowserKey key = BrowserTurnKeys.browser(turn);
        assertThat(requests.refusal(turn)).as("빈 자리가 있으면 대화 답도 바로 받는다").isEmpty();
        assertThat(requests.refusal(execution(rows.getLast()))).contains(BrowserTurnRequests.SUBTASK_BLOCKED);

        // 대화 답이 자리를 비우면 기다리던 하위 작업이 받는다. 이어서 대화 답이 다시 청하면 이번에는 대화 답이 기다린다
        browsers.vacate(key);
        assertThat(requests.refusal(execution(rows.getLast()))).isEmpty();
        assertThat(requests.refusal(turn)).contains(BrowserTurnRequests.TURN_BLOCKED);
        CompletableFuture<BrowserTurnAnswer> waited = CompletableFuture.supplyAsync(() -> requests.await(turn));
        release(marks.getFirst());
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "자리를 쓰던 하위 작업이 끝난다");
        // 운영에서는 주기 훑기가 다시 깨우지만 테스트 설정은 훑기를 꺼 두므로, 훑기가 하는 다시 보기를 여기서 되풀이한다
        eventually(() -> {
            turns.refreshUser(dad.id());
            return waited.isDone();
        }, "기다리던 도구가 깨어난다");
        assertThat(waited.join()).as("기다리던 도구가 상한 안에 자리를 받는다").isEqualTo(BrowserTurnAnswer.GRANTED);
        assertThat(requests.refusal(turn)).as("받은 자리로 다음 브라우저 호출이 통과한다").isEmpty();

        release(mark);
        answer.join();
        marks.subList(1, 4).forEach(this::release);
    }


    @Test
    @DisplayName("서버가 다시 떠 줄이 비면 훑기가 브라우저 대기 하위 작업을 순번이 아니라 멈춘 순서로 다시 세워 먼저 멈춘 쪽부터 이어 간다")
    void sweepRebuildsLineAfterRestart() {
        List<String> busy = List.of(held("쓰는하나"), held("쓰는둘"), held("쓰는셋"), held("쓰는넷"));
        Long busyWork = create(originTurn(), busy.stream().map(mark -> step(mark)).toArray(NewSubtask[]::new));
        List<DelegatedSubtask> using = IntStream.range(0, BrowserSeats.PER_USER).mapToObj(seq -> running(busyWork, seq)).toList();
        using.forEach(row -> assertThat(requests.refusal(execution(row))).as("자리를 모두 쓴다").isEmpty());
        AgentExecution origin = originTurn();
        String first = held("다시앞");
        String second = held("다시뒤");
        Long workId = create(origin, step(first), step(second));
        DelegatedSubtask front = running(workId, 0);
        DelegatedSubtask back = running(workId, 1);
        assertThat(requests.refusal(execution(front))).isPresent();
        assertThat(requests.refusal(execution(back))).isPresent();
        // 순번과 번호가 뒤인 하위 작업을 먼저 멈추게 해, 다시 세우는 순서가 순번이 아니라 멈춘 순서인지 본다
        release(second);
        eventually(() -> row(workId, 1).status() == SubtaskStatus.BROWSER_WAIT, "뒤 하위 작업이 먼저 브라우저 대기로 멈춘다");
        release(first);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.BROWSER_WAIT, "앞 하위 작업이 다음에 브라우저 대기로 멈춘다");
        assertThat(row(workId, 1).pausedAt()).isBefore(row(workId, 0).pausedAt());

        // 서버가 다시 뜬 것처럼 JVM 메모리의 줄만 비우고 자리 하나를 비운다
        lines().keySet().removeIf(key -> key.userId().equals(dad.id()));
        jdbc.update("UPDATE user_browser SET work_key = NULL, assigned_at = NULL WHERE user_id = ? AND work_key = ?", dad.id(), work(using.getFirst()).work());
        assertThat(turns.ahead(work(front))).isEmpty();

        scheduler.sweepOnce();
        // 빈 자리는 하나라 뒤 하위 작업이 끝나 자리를 비워야 앞 하위 작업이 받는다. 테스트 설정은 주기 훑기를 꺼 두므로 여기서 되풀이한다
        eventually(() -> {
            turns.refreshUser(dad.id());
            return row(workId, 0).status() == SubtaskStatus.SUCCEEDED && row(workId, 1).status() == SubtaskStatus.SUCCEEDED;
        }, "다시 세운 두 하위 작업이 이어 가 끝난다");

        List<HermesRunCommand> received = stub().received();
        assertThat(subtaskRuns(front).getLast().input()).startsWith(TURN_RESUME);
        assertThat(subtaskRuns(back).getLast().input()).startsWith(TURN_RESUME);
        assertThat(received.indexOf(subtaskRuns(back).getLast())).as("순번이 뒤라도 먼저 멈춘 하위 작업이 먼저 이어 간다")
            .isLessThan(received.indexOf(subtaskRuns(front).getLast()));
        busy.forEach(this::release);
    }


    private BrowserKey work(DelegatedSubtask subtask) {
        return new BrowserKey(dad.id(), BrowserTurnKeys.subtask(subtask.id()));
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
    private Map<BrowserKey, ?> lines() {
        Object target = AopTestUtils.getUltimateTargetObject(turns);
        return (Map<BrowserKey, ?>)ReflectionTestUtils.getField(target, "lines");
    }
}
