package com.bifos.assistant.subscription.application.support;

import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.subscription.domain.PendingLogin;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 개인 구독의 토큰과 기다리는 로그인의 내부 값을 주인의 데이터 key 로 감싸고 푼다. 원문과 예외 메시지를 로그에 남기지 않는다.
 *
 * <p>붙여 넣은 토큰은 그 글을, 버튼으로 연결한 구독은 접근 토큰과 갱신 토큰을 묶은 JSON 을 감싼다. 어느 쪽인지는
 * {@link ProviderCredential#byLogin} 이 안다.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SubscriptionSecrets {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    /** 버튼으로 연결한 구독의 토큰 묶음이다. */
    private record Tokens(String accessToken, String refreshToken) {
        @Override
        public String toString() {
            return "Tokens[]";
        }
    }


    /** 붙여 넣은 토큰을 감싼다. 감싸지 못하면 빈 값이고 부르는 쪽은 저장하지 않는다. */
    public static Optional<SealedText> sealToken(OwnedTextCipher cipher, Long userId, String provider, String token) {
        return seal(cipher, userId, provider, aad(userId, provider), token);
    }


    /** 접근 토큰과 갱신 토큰을 함께 감싼다. 감싸지 못하면 빈 값이다. */
    public static Optional<SealedText> sealTokens(
        OwnedTextCipher cipher, Long userId, String provider, String accessToken, String refreshToken) {
        return seal(cipher, userId, provider, aad(userId, provider), JSON.writeValueAsString(new Tokens(accessToken, refreshToken)));
    }


    /** 회사가 준 내부 로그인 값을 감싼다. 다른 로그인으로 옮긴 암호문은 풀리지 않는다. */
    public static Optional<SealedText> sealLogin(OwnedTextCipher cipher, Long userId, String provider, String loginId, String login) {
        return seal(cipher, userId, provider, loginAad(userId, provider, loginId), login);
    }


    /** profile 에 쓸 토큰이다. 버튼으로 연결한 구독이면 접근 토큰만 준다. 풀지 못하면 빈 값이다. */
    public static Optional<String> openAccessToken(OwnedTextCipher cipher, Long userId, ProviderCredential credential) {
        Optional<String> opened = cipher.open(
            credential.keyId(), KeyOwner.user(userId), aad(userId, credential.provider()), credential.sealed());
        if (!credential.byLogin()) {
            return opened;
        }
        try {
            return opened.map(value -> JSON.readValue(value, Tokens.class).accessToken());
        } catch (JacksonException ex) {
            // 메시지에 원문이 들 수 있어 종류도 옮기지 않는다
            return Optional.empty();
        }
    }


    /** 회사에 승인을 물을 때 돌려줄 내부 로그인 값이다. 풀지 못하면 빈 값이다. */
    public static Optional<String> openLogin(OwnedTextCipher cipher, Long userId, PendingLogin login) {
        return cipher.open(login.keyId(), KeyOwner.user(userId), loginAad(userId, login.provider(), login.loginId()), login.sealed());
    }


    private static Optional<SealedText> seal(OwnedTextCipher cipher, Long userId, String provider, String aad, String plain) {
        if (!cipher.enabled()) {
            return Optional.empty();
        }
        try {
            return cipher.seal(KeyOwner.user(userId), aad, plain);
        } catch (IllegalStateException ex) {
            log.warn("개인 구독의 비밀값을 감싸지 못해 저장하지 않는다 user={} provider={} kind={}", userId, provider, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 토큰 암호문의 AAD 다. 다른 사용자나 다른 선언의 항목으로 옮긴 암호문은 풀리지 않는다. */
    private static String aad(Long userId, String provider) {
        return "app_user.provider_credentials:" + userId + ":" + provider;
    }


    private static String loginAad(Long userId, String provider, String loginId) {
        return "app_user.provider_credentials.login:" + userId + ":" + provider + ":" + loginId;
    }
}
