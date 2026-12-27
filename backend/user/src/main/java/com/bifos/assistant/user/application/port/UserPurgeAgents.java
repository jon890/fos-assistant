package com.bifos.assistant.user.application.port;

import java.time.Instant;

/** 사용자를 정리할 때 그 사용자의 에이전트를 맡는다. {@code agent} 가 구현하고 모두 정리 트랜잭션 안에서 불린다(ADR-20261101 / user-purge). */
public interface UserPurgeAgents {

    /**
     * 그 사용자의 에이전트를 지운 것으로 적는다.
     *
     * @return 지운 것으로 적은 에이전트 수
     */
    int deleteAgents(Long userId, Instant now);
}
