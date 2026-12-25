package com.bifos.assistant.user.application.port;

/** 사용자를 정리할 때 그 사용자의 데이터 key 를 맡는다. {@code crypto} 가 구현하고 정리 트랜잭션 안에서 불린다(ADR-20261101 / user-purge). */
public interface UserPurgeKeys {

    /**
     * 그 사용자의 데이터 key 줄을 지운다. 지운 뒤에는 남은 암호문을 풀 수 없으므로 사용자 줄을 지우기 바로 전에만 부른다.
     *
     * @return 지운 줄 수
     */
    int deleteUserKey(Long userId);
}
