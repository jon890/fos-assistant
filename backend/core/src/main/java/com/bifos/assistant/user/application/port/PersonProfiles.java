package com.bifos.assistant.user.application.port;

/**
 * 사람을 더할 때 그 사람의 기본 profile 을 다룬다. 에이전트와 Hermes profile 을 아는 {@code agent} 가 구현한다.
 */
public interface PersonProfiles {

    /** 에이전트가 그 profile 이름을 이미 쓰고 있는가. */
    boolean usedByAgent(String profileName);


    /** profile 을 끝까지 만든다. 중간에 실패하면 만든 것을 되돌리고 그 오류를 던진다. */
    void provision(String profileName);
}
