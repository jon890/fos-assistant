package com.bifos.assistant.subscription.domain;

import com.bifos.assistant.subscription.domain.type.LoginState;
import java.time.Instant;
import java.util.Objects;

/**
 * 기다리거나 연결하지 못하고 끝난 로그인 하나다(ChatGPT 와 Grok 구독 연결 설계 「상태를 두는 곳」). 선언마다 하나만 있다.
 *
 * @param loginId 우리가 정한 번호. 취소한 뒤에 온 승인을 구분한다
 * @param provider provider 선언 id
 * @param keyId 데이터 key 번호. 끝난 로그인이면 null
 * @param sealed 회사가 준 내부 로그인 값의 암호문. 끝난 로그인이면 null
 * @param userCode 사용자가 회사 화면에 넣을 코드. 끝난 로그인이면 null
 * @param verificationUrl 여는 회사 화면. 끝난 로그인이면 null
 * @param expiresAt 코드가 끝나는 시각
 * @param intervalSeconds 회사에 묻는 간격
 */
public record PendingLogin(
    String loginId,
    String provider,
    LoginState state,
    Long keyId,
    String sealed,
    String userCode,
    String verificationUrl,
    Instant expiresAt,
    int intervalSeconds) {

    public PendingLogin {
        Objects.requireNonNull(loginId, "loginId");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (state == LoginState.WAITING && (keyId == null || sealed == null || userCode == null || verificationUrl == null)) {
            throw new IllegalArgumentException("a waiting login needs its sealed value and code");
        }
    }


    public boolean waiting() {
        return state == LoginState.WAITING;
    }


    public boolean expired(Instant now) {
        return !now.isBefore(expiresAt);
    }


    /** 끝난 로그인이다. 암호문과 코드를 비운다. */
    public PendingLogin ended(LoginState reason) {
        return new PendingLogin(loginId, provider, reason, null, null, null, null, expiresAt, intervalSeconds);
    }


    /** 회사가 더 천천히 물으라고 해 간격을 늘린 로그인이다. */
    public PendingLogin slowed(int seconds) {
        return new PendingLogin(loginId, provider, state, keyId, sealed, userCode, verificationUrl, expiresAt, seconds);
    }


    @Override
    public String toString() {
        return "PendingLogin[provider=" + provider + ", state=" + state + "]";
    }
}
