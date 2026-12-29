package com.bifos.assistant.hermes.application.port;

import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunLookup;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.application.dto.SteerOutcome;
import com.bifos.assistant.runtime.application.dto.SubagentSessionLookup;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.SubagentSessionUsage;

/**
 * turn 하나를 Hermes runtime 에 제출하고 끝날 때까지 기다린다.
 *
 * <p>인터페이스로 둔 것은 실제 Hermes 없이 Control Plane 을 검사하기 위해서이고, 스트리밍 구현이
 * 부르는 쪽을 건드리지 않고 polling 구현을 대신하기 위해서다.
 */
public interface HermesRunsClient {

    String submit(HermesRunCommand command);


    /** 사람이 기다리는 실행의 한도({@code hermes.run-timeout})로 기다린다. */
    default HermesRunResult awaitCompletion(HermesRunCommand command, String runId) {
        return awaitCompletion(command, runId, RunWait.CONVERSATION);
    }


    /**
     * 그 실행이 끝날 때까지 기다린다. 한도는 {@code CONVERSATION} 이면 {@code hermes.run-timeout}, {@code BACKGROUND} 면
     * {@code hermes.background-run-timeout} 이다. 넘으면 {@code HERMES_RUN_TIMEOUT} 을 던진다.
     */
    HermesRunResult awaitCompletion(HermesRunCommand command, String runId, RunWait wait);


    /** 그 실행을 멈추라고 보낸다. */
    void stop(String apiBaseUrl, String profileName, String runId);


    /**
     * 도는 실행에 글 하나를 끼워 넣으라고 보낸다({@code POST /v1/runs/{run_id}/steer}).
     *
     * <p>받음은 슬롯에 넣었다는 뜻이지 모델이 읽었다는 뜻이 아니다. 넣지 못하고 끝나면 끝난 결과의
     * {@link HermesRunResult#pendingSteer()} 로 돌아온다. steer 를 모르는 구현은 끼우지 않는다.
     */
    default SteerOutcome steer(String apiBaseUrl, String profileName, String runId, String text) {
        return SteerOutcome.REJECTED;
    }


    /**
     * 그 session 과 메시지를 Hermes 에서 지운다. 위임한 자식 session 은 Hermes 가 함께 지운다.
     *
     * <p>Hermes 가 그 session 을 모르면(404) 이미 지운 것으로 보고 조용히 끝낸다. 닿지 못했거나 다른 오류면 ApiException 을
     * 던진다.
     */
    void deleteSession(String apiBaseUrl, String profileName, String sessionId);


    /**
     * 실행 하나의 지금 상태를 한 번 읽는다. 기다리지 않는다.
     *
     * <p>Hermes 가 그 run 을 모르면(404) NOT_FOUND 다. 닿지 못했거나 다른 오류면 ApiException 을 던진다.
     */
    HermesRunLookup lookupRun(String apiBaseUrl, String profileName, String runId);


    /** 종료를 기다리거나 실행을 정리하지 않고 해당 실행에서 확인한 모델만 읽는다. 알 수 없으면 null 이다. */
    default SessionRuntime readRunRuntime(String apiBaseUrl, String profileName, String runId) {
        return null;
    }


    /**
     * 그 세션이 마지막으로 실제로 쓴 provider 와 모델을 읽는다.
     *
     * <p>읽지 못하면 null 이다. 모델 이름을 모르는 것이 답을 버릴 이유가 되지 않으므로 부르는 쪽은
     * null 을 받아도 실행을 성공으로 남긴다.
     */
    default SessionRuntime readSessionRuntime(String apiBaseUrl, String profileName, String sessionId) {
        return null;
    }


    default HermesRunResult runToCompletion(HermesRunCommand command) {
        return awaitCompletion(command, submit(command));
    }


    /**
     * Hermes 가 그 run 을 재기동으로 잃은 것으로 알고 있으면 해제한다. 아니면 아무것도 하지 않는다.
     *
     * <p>잃은 run 은 해제하기 전까지 같은 session 의 뒤 실행을 막는다. 그 run 을 다시 묻는 쪽이 없을 때를 위해 새 실행을 보내기 전에
     * 부른다. 닿지 못했거나 해제하지 못했으면 ApiException 을 던진다. 잃는 run 이 없는 구현은 아무것도 하지 않는다.
     */
    default void releaseIfLost(String apiBaseUrl, String profileName, String runId) {
    }


    /** 읽지 못한 session은 null이며 미완료 사용량을 최종값으로 쓰지 않는다. */
    default SubagentSessionUsage readSubagentUsage(String apiBaseUrl, String profileName, String sessionId) {
        return null;
    }


    /** 없는 session 과 조회 실패를 구분할 수 있는 구현만 없는 session 을 확정한다. */
    default SubagentSessionLookup lookupSubagentSession(String apiBaseUrl, String profileName, String sessionId) {
        SubagentSessionUsage usage = readSubagentUsage(apiBaseUrl, profileName, sessionId);
        return usage == null ? SubagentSessionLookup.unavailable() : SubagentSessionLookup.found(usage);
    }
}
