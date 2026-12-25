package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.connector.handoff.application.StoppedWorkRelease;
import com.bifos.assistant.connector.handoff.application.dto.StopActionState;
import com.bifos.assistant.connector.handoff.application.dto.StopReleaseResult;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * [이어 하기] 가 다시 시키기 전에 멈춘 넘기기를 놓고 그 줄의 지금 상태를 읽는다(docs/features/proactive/resume-yesterday/design.md 의 「다시 시키기(PR2)」
 * 2번). 하위 작업 준비는 {@link SubtaskStopTest} 와 같다. 넘기기 줄은 판정 경로가 남기는 모양으로 넣는다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5"})
class StoppedWorkReleaseTest extends SubtaskTestSupport {

    @Autowired
    StoppedWorkRelease release;

    @Autowired
    StoppedWorkReads reads;


    @Test
    @DisplayName("바로 부른 turn 의 열린 로그인 넘기기는 이어 갈 수 없음으로 닫히고 두 번째 호출은 이미 닫혔다고 답한다")
    void closesDirectTurnHandoffOnce() {
        AgentExecution origin = originTurn();
        UUID handoff = insertAction(origin.id(), origin.conversationId(), null, "LOGIN", null, null);

        assertThat(release.release(dad, handoff)).isEqualTo(StopReleaseResult.CLOSED);
        assertThat(release.release(dad, handoff)).isEqualTo(StopReleaseResult.ALREADY_CLOSED);

        assertThat(outcome(handoff)).isEqualTo("UNAVAILABLE");
    }


    @Test
    @DisplayName("하위 작업 실행의 넘기기는 닫지 않고 그 하위 작업과 뒤 줄을 그만둔다")
    void stopsSubtaskOfHandoff() {
        AgentExecution origin = originTurn();
        String first = held("이어하기그만");
        Long workId = create(origin, step(first), step("이어하기뒤", 0));
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        DelegatedSubtask running = row(workId, 0);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(first);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");

        assertThat(release.release(dad, handoff)).isEqualTo(StopReleaseResult.SUBTASK_STOPPED);

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.STOPPED, SubtaskStatus.STOPPED);
        // 그만두기가 넘기기를 STOPPED 로 닫는다. 이어 가기(DONE)로 닫으면 닫기 사건이 같은 하위 작업을 다시 깨운다
        assertThat(outcome(handoff)).isEqualTo("STOPPED");
    }


    @Test
    @DisplayName("남의 넘기기와 넘기기가 아닌 줄은 없는 번호와 같은 답이다")
    void refusesOthersHandoff() {
        AgentExecution origin = originTurn();
        UUID handoff = insertAction(origin.id(), origin.conversationId(), null, "LOGIN", null, null);
        UUID approval = insertAction(origin.id(), origin.conversationId(), "PENDING", null, null, null);
        CurrentUser stranger = new CurrentUser(dad.id() + 1_000_000, "stranger@example.com", "stranger", dad.groupId(), dad.role());

        assertThatThrownBy(() -> release.release(stranger, handoff))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThatThrownBy(() -> release.release(dad, approval))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThat(outcome(handoff)).isNull();
    }


    @Test
    @DisplayName("지금 상태는 그 사용자의 줄만 돌려주고 승인 줄에는 넘기기 칸이 비어 있다")
    void statesOfOwnRowsOnly() {
        AgentExecution origin = originTurn();
        UUID handoff = insertAction(origin.id(), origin.conversationId(), null, "LOGIN", Instant.now(), "UNAVAILABLE");
        UUID approval = insertAction(origin.id(), origin.conversationId(), "PENDING", null, null, null);
        UUID others = insertAction(origin.id(), origin.conversationId(), "PENDING", null, null, null);
        jdbc.update("UPDATE connector_action SET user_id = ? WHERE public_id = ?", dad.id() + 1_000_000, bytes(others));

        List<StopActionState> states = reads.states(dad.id(), List.of(handoff, approval, others));

        assertThat(states).extracting(StopActionState::publicId).containsExactlyInAnyOrder(handoff, approval);
        StopActionState closed = states.stream().filter(state -> state.publicId().equals(handoff)).findFirst().orElseThrow();
        assertThat(closed.status()).isNull();
        assertThat(closed.handoffClosedAt()).isNotNull();
        assertThat(closed.handoffOutcome()).hasToString("UNAVAILABLE");
        StopActionState pending = states.stream().filter(state -> state.publicId().equals(approval)).findFirst().orElseThrow();
        assertThat(pending.status()).hasToString("PENDING");
        assertThat(pending.need()).isNull();
        assertThat(pending.conversationId()).isEqualTo(origin.conversationId());
    }


    @Test
    @DisplayName("열린 넘기기는 연결이 살아 있으면 이어 갈 수 있고, 연결이 없거나 닫힌 넘기기는 이어 갈 수 없다")
    void resumableOnlyWhenConnected() {
        AgentExecution origin = originTurn();
        UUID open = insertAction(origin.id(), origin.conversationId(), null, "LOGIN", null, null);
        UUID disconnected = insertAction(origin.id(), origin.conversationId(), null, "LOGIN", null, null);
        jdbc.update("UPDATE connector_action SET connector_id = 'resume-test-plugin' WHERE public_id = ?", bytes(disconnected));
        UUID closed = insertAction(origin.id(), origin.conversationId(), null, "LOGIN", Instant.now(), "DONE");

        assertThat(reads.resumable(open)).as("화면 조작은 연결 없이 Control Plane 이 한다").isTrue();
        assertThat(reads.resumable(disconnected)).as("연결하지 않은 플러그인").isFalse();
        assertThat(reads.resumable(closed)).isFalse();
        assertThat(reads.resumable(UUID.randomUUID())).isFalse();
    }


    private String outcome(UUID publicId) {
        return jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(publicId));
    }
}
