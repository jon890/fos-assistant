package com.bifos.assistant.user.application.port;

/** 사용자를 정리할 때 그 사용자의 보관본을 맡는다. {@code chat} 이 구현하고 정리 트랜잭션 안에서 불린다(ADR-20261101 / user-purge). */
public interface UserPurgeVault {

    /**
     * 그 사용자의 보관 행을 모두 지운다. 데이터 key 를 지우기 전에 부른다.
     *
     * @return 지운 행 수
     */
    int purgeUser(Long ownerUserId);
}
