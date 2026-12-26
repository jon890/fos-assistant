package com.bifos.assistant.chat.modelask.application.dto;

import com.bifos.assistant.chat.modelask.domain.type.UnfinishedRun;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;

/**
 * 모델에게 한 번 물어 답 하나를 받는 물음의 조건이다. 보낼 글은 넣지 않는다.
 *
 * @param execution 이미 만든 실행 줄
 * @param agent 실행을 돌리는 에이전트
 * @param choice 고른 모델. 실행 줄을 끝낼 때 쓴다
 * @param runWait 런타임이 결과를 기다리는 한도
 * @param answerLimit {@code runWait} 보다 먼저 그만둘 때까지의 시간. 두지 않으면 null 이다
 * @param unfinished 보냈지만 결과를 받지 못했을 때의 정리
 * @param failedRunCode 실패로 끝난 실행의 오류 코드. null 이면 런타임이 적은 종료 상태다
 * @param errorCode 오류 코드가 없는 예외로 끝났을 때 적을 코드
 */
public record ModelQuestion(
    AgentExecution execution,
    Agent agent,
    ModelChoice choice,
    RunWait runWait,
    Duration answerLimit,
    UnfinishedRun unfinished,
    String failedRunCode,
    String errorCode) {
}
