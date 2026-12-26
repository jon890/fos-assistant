package com.bifos.assistant.chat.modelask.application.dto;

import com.bifos.assistant.chat.modelask.domain.type.UnfinishedRun;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.usage.execution.domain.AgentExecution;

/**
 * 모델에게 한 번 묻는 실행 하나다.
 *
 * @param execution 이미 만든 실행 줄. 사용자 실행 자리도 이 줄의 사용자로 쥔다
 * @param command 보낼 실행
 * @param runWait 결과를 기다리는 한도
 * @param unfinished 보냈지만 결과를 받지 못했을 때의 정리
 */
public record ModelAsk(AgentExecution execution, RunCommand command, RunWait runWait, UnfinishedRun unfinished) {
}
