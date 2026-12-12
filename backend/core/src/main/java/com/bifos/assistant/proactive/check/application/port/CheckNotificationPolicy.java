package com.bifos.assistant.proactive.check.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;

/**
 * 매일 깨우기와 아침 브리핑의 조용한 시간에는 승인 카드를 유지하고 알림만 생략한다. {@code task} 가 구현한다. 조용한 시간의 값은
 * {@code ProactiveQuietHours} 가 갖는다.
 */
public interface CheckNotificationPolicy {

    boolean allows(AgentExecution origin, Instant now);


    /** 조용한 시간에 브리핑이 맡긴 일이 물으면 알림을 아침까지 미룬다. */
    boolean deferDelegatedQuestion(AgentExecution origin, Instant now);


    /**
     * 지금 보내도 되는가. 22시부터 07시 전(서비스 시간대)이면 거짓이다. 브리핑이 맡긴 일의 질문 알림이 쓴다. 브리핑 자신의 알림은
     * {@link #unattendedNoticeAt} 으로 07시에 낸다(알림 스펙 DECISION25).
     */
    boolean briefingPushAllowed(Long userId, Instant now);


    /** 사람이 없는 실행의 알림을 보일 시각이다. 조용한 시간(22시부터 07시 전)이 아니면 {@code now}, 조용한 시간이면 그 시간이 끝나는 07시(서비스 시간대)다. */
    Instant unattendedNoticeAt(Instant now);
}
