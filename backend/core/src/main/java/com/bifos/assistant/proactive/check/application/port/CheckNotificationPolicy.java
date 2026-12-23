package com.bifos.assistant.proactive.check.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;

/**
 * 매일 깨우기와 아침 브리핑이 만든 알림을 언제 남기는지 정한다. {@code task} 가 구현한다. 조용한 시간의 값은 {@code QuietHoursService} 가 갖는다.
 */
public interface CheckNotificationPolicy {

    /** 그 실행이 만든 승인 요청의 알림을 남기는가. 조용한 시간은 보지 않는다. 기기로 보낼지는 보내기 직전에 정한다. */
    boolean allows(AgentExecution origin);


    /** 조용한 시간에 브리핑이 맡긴 일이 물으면 알림을 그 시간이 끝날 때까지 미룬다. */
    boolean deferDelegatedQuestion(AgentExecution origin, Instant now);


    /** 그 실행의 질문이 조용한 시간이 끝난 뒤에라도 기기로 가야 하는가. 브리핑이 맡긴 일의 질문만 그렇다. 지금 조용한 시간인지는 보지 않는다. */
    boolean sendsAfterQuiet(AgentExecution origin);
}
