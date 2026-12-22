package com.bifos.assistant.subscription.domain;

import com.bifos.assistant.subscription.domain.type.CredentialState;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 사용자가 넣은 개인 구독 토큰 하나다(Claude 구독 설계 「토큰 보관」). 토큰은 주인의 데이터 key 로 감싼 암호문으로만 든다.
 *
 * @param provider provider 선언 id
 * @param keyId 데이터 key 번호. 「지우는 중」 이면 null
 * @param sealed 암호문. 「지우는 중」 이면 null
 * @param prefix 화면에 보일 앞부분. 짧은 값이면 null
 * @param savedAt 넣은 시각. 만료 미리 알림의 기준이다
 * @param revision 넣거나 바꿀 때마다 새로 정하는 비밀이 아닌 번호. profile 에 쓴 값과 짝을 맞추는 데 쓴다
 * @param rejectedNoticeAt 거절 알림을 보낸 시각
 * @param expiryNoticeAt 만료 미리 알림을 보낸 시각
 */
public record ProviderCredential(
    String provider,
    Long keyId,
    String sealed,
    String prefix,
    Instant savedAt,
    String revision,
    CredentialState state,
    Instant rejectedNoticeAt,
    Instant expiryNoticeAt) {

    public ProviderCredential {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(savedAt, "savedAt");
        Objects.requireNonNull(revision, "revision");
        Objects.requireNonNull(state, "state");
        if (state != CredentialState.REMOVING && (keyId == null || sealed == null)) {
            throw new IllegalArgumentException("sealed value is required unless removing");
        }
    }


    /** 새로 넣은 항목이다. 알림 시각은 비었다. */
    public static ProviderCredential saved(String provider, Long keyId, String sealed, String prefix, Instant savedAt, String revision) {
        return new ProviderCredential(provider, keyId, sealed, prefix, savedAt, revision, CredentialState.ACTIVE, null, null);
    }


    /** 토큰이 끝나는 시각이다. 토큰에 끝나는 날이 적혀 있지 않아 넣은 날로부터 선언의 수명으로 센다. */
    public Instant expiresAt(int lifetimeDays) {
        return savedAt.plus(Duration.ofDays(lifetimeDays));
    }


    /** 지우는 중으로 바꾼 항목이다. 암호문을 비우고 나머지는 그대로 둔다. */
    public ProviderCredential removing() {
        return new ProviderCredential(provider, null, null, prefix, savedAt, revision, CredentialState.REMOVING, rejectedNoticeAt, expiryNoticeAt);
    }


    /** 거절됨으로 바꾸고 거절 알림을 보낸 시각을 적은 항목이다. */
    public ProviderCredential rejected(Instant noticedAt) {
        return new ProviderCredential(provider, keyId, sealed, prefix, savedAt, revision, CredentialState.REJECTED, noticedAt, expiryNoticeAt);
    }


    /** 만료 미리 알림을 보낸 시각을 적은 항목이다. */
    public ProviderCredential expiryNoticed(Instant noticedAt) {
        return new ProviderCredential(provider, keyId, sealed, prefix, savedAt, revision, state, rejectedNoticeAt, noticedAt);
    }


    @Override
    public String toString() {
        return "ProviderCredential[provider=" + provider + ", state=" + state + ", revision=" + revision + "]";
    }
}
