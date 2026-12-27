package com.bifos.assistant.subscription.application.port;

/**
 * 토큰 칸을 바꾼 트랜잭션 안에서 주인에게 알린다.
 *
 * <p>{@code user} 모듈의 저장은 {@code core} 를 모르므로, 알림 종류와 본문은 core 가 이 인터페이스로 넘긴다. 저장이 커밋되기 전에 부른다.
 * 알림 저장이 실패하면 칸 변경도 되돌아간다.
 */
@FunctionalInterface
public interface CredentialNotice {

    void send(long userId);
}
