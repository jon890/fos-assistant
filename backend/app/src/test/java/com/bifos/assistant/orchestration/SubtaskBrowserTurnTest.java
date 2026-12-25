package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 자리가 하나뿐일 때 브라우저를 쓰는 하위 작업 둘이 차례로 쓰는지 본다(docs/features/browser/browser-per-subtask/flow.md 의 「자리와 대기」, 스펙 REQ8).
 *
 * <p>브라우저 도구나 플러그인 판정이 부르는 차례 청하기를 하위 작업의 실행으로 직접 부른다. 막힌 하위 작업은 실행이 끝나면 브라우저 대기로 멈추고, 앞이 끝나 차례가 오면
 * 같은 session 에 차례가 왔다는 글로 이어 간다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=2", "assistant.browser.max-running=1"})
class SubtaskBrowserTurnTest extends SubtaskTestSupport {

    private static final String TURN_RESUME = "브라우저 차례가 왔다. 멈춘 단계부터 이어 간다.";

    @Autowired
    BrowserTurnRequests turns;


    /** 가족 전체 상한을 하나로 낮췄다. 앞 테스트가 남긴 자리가 그 하나를 차지하지 않게 한다. */
    @BeforeEach
    void clearSeats() {
        jdbc.update("DELETE FROM user_browser");
    }


    @Test
    @DisplayName("차례가 아니라 막힌 하위 작업은 끝나면 BROWSER_WAIT 로 멈추고, 앞 하위 작업이 끝나면 같은 session 에 차례가 왔다는 글로 이어 간다")
    void blockedSubtaskWaitsForBrowserAndResumes() {
        AgentExecution origin = originTurn();
        String first = held("앞브라우저");
        String second = held("뒤브라우저");
        Long workId = create(origin, step(first), step(second));
        DelegatedSubtask ahead = running(workId, 0);
        DelegatedSubtask behind = running(workId, 1);

        assertThat(turns.refusal(execution(ahead))).isEmpty();
        assertThat(turns.refusal(execution(behind))).contains(BrowserTurnRequests.SUBTASK_BLOCKED);

        release(second);
        eventually(() -> row(workId, 1).status() == SubtaskStatus.BROWSER_WAIT, "막힌 하위 작업이 브라우저 대기로 멈춘다");
        assertThat(row(workId, 1).pausedAt()).isNotNull();
        assertThat(subtaskRuns(behind)).hasSize(1);

        release(first);
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED, "차례가 온 하위 작업이 이어 가 끝난다");
        List<HermesRunCommand> runs = subtaskRuns(behind);
        assertThat(runs).hasSize(2);
        assertThat(runs.get(1).input()).startsWith(TURN_RESUME);
        assertThat(runs).extracting(HermesRunCommand::sessionId).containsOnly(behind.runtimeSessionId());
        assertThat(row(workId, 0).status()).isEqualTo(SubtaskStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("막힌 하위 작업의 실행이 끝나기 전에 차례가 오면 기다리지 않고 바로 이어 간다")
    void turnGrantedBeforeBlockedRunEndsResumesAtOnce() {
        AgentExecution origin = originTurn();
        String first = held("먼저끝남");
        String second = held("나중끝남");
        Long workId = create(origin, step(first), step(second));
        DelegatedSubtask ahead = running(workId, 0);
        DelegatedSubtask behind = running(workId, 1);

        assertThat(turns.refusal(execution(ahead))).isEmpty();
        assertThat(turns.refusal(execution(behind))).isPresent();

        release(first);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "앞 하위 작업이 끝난다");

        release(second);
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED, "막혔던 하위 작업이 곧바로 이어 가 끝난다");
        List<HermesRunCommand> runs = subtaskRuns(behind);
        assertThat(runs).hasSize(2);
        assertThat(runs.get(1).input()).startsWith(TURN_RESUME);
    }


    @Test
    @DisplayName("차례를 쥔 하위 작업은 다시 청해도 막히지 않고, 막히지 않은 하위 작업은 끝나면 브라우저 대기 없이 끝난다")
    void holderIsNotBlocked() {
        AgentExecution origin = originTurn();
        String only = held("혼자브라우저");
        Long workId = create(origin, step(only));
        DelegatedSubtask holder = running(workId, 0);

        assertThat(turns.refusal(execution(holder))).isEmpty();
        assertThat(turns.refusal(execution(holder))).isEmpty();

        release(only);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "하위 작업이 끝난다");
        assertThat(subtaskRuns(holder)).hasSize(1);
    }


    /** 그 순번의 하위 작업이 시작해 실행 줄이 붙을 때까지 기다린 줄이다. */
    private DelegatedSubtask running(Long workId, int seq) {
        eventually(() -> row(workId, seq).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        return row(workId, seq);
    }


    private AgentExecution execution(DelegatedSubtask subtask) {
        return executions.findById(subtask.currentExecutionId()).orElseThrow();
    }


    /** 그 하위 작업의 session 으로 대역 Hermes 에 간 실행이다. */
    private List<HermesRunCommand> subtaskRuns(DelegatedSubtask subtask) {
        return stub().received().stream().filter(command -> subtask.runtimeSessionId().equals(command.sessionId())).toList();
    }
}
