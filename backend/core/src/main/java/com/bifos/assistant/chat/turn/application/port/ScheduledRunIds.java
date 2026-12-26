package com.bifos.assistant.chat.turn.application.port;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** 답을 만든 실행이 예약 작업의 발화인지 묻는 길이다. 발화는 {@code task} 가 가지므로 그쪽이 구현한다. */
public interface ScheduledRunIds {

    /** 그 실행들 가운데 그 사용자의 예약 작업 발화를 연 실행과 그 발화의 공개 번호다. */
    Map<Long, UUID> byExecution(Long userId, Collection<Long> executionIds);
}
