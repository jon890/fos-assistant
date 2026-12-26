package com.bifos.assistant.user.application.port;

import java.time.Instant;

/** 사용자를 정리할 때 그 사용자의 대화를 맡는다. {@code chat} 이 구현하고 모두 정리 트랜잭션 안에서 불린다(ADR-20261101 / user-purge). */
public interface UserPurgeConversations {

    /**
     * 그 사용자의 지우지 않은 대화를 지운 것으로 적는다. 본문은 대화 정리가 지운다.
     *
     * @return 이번에 지운 것으로 적은 대화 수
     */
    int deleteAll(Long userId, Instant now);


    /** 그 사용자의 대화가 모두 본문까지 정리됐는가. 대화가 없어도 참이다. */
    boolean allPurged(Long userId);
}
