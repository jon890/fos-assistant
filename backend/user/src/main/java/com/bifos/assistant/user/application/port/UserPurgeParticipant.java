package com.bifos.assistant.user.application.port;

/**
 * 사용자를 정리할 때 그 사용자를 가리키는 자기 표의 줄을 맡는다(ADR-20261101 / user-purge).
 *
 * <p>{@code user} 는 {@code shared} 밖의 기능을 쓰지 않으므로 그 표를 가진 기능이 구현하고, {@code UserPurgeWriter} 가 구현 모두를 개인
 * 데이터 단계의 트랜잭션 안에서 부른다. 구현마다 {@code @Order} 로 차례를 정한다. 외부에서 지운 것은 트랜잭션이 되돌리지 못해, 차례가 바뀌면
 * 중간에 실패했을 때 남는 것이 달라진다. 전체 차례는 {@code UserPurgeParticipantsTest} 가 지킨다.
 */
public interface UserPurgeParticipant {

    /**
     * 그 사용자의 줄을 지우거나 그 사용자를 가리키는 칸을 비운다. 정리 트랜잭션 안에서 부른다.
     *
     * <p>이미 지운 것을 다시 지워도 같은 결과여야 한다. 실패하면 예외를 던지고, 정리는 다음 차례에 이 단계부터 다시 한다.
     */
    void purgeUser(Long userId);
}
