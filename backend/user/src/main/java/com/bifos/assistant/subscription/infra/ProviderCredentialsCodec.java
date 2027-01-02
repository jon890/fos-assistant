package com.bifos.assistant.subscription.infra;

import com.bifos.assistant.subscription.domain.PendingLogin;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.ProviderCredentials;
import com.bifos.assistant.subscription.domain.type.SubscriptionRejection;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import com.bifos.assistant.subscription.domain.type.LoginState;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code app_user.provider_credentials} 의 JSON 글과 토큰 항목들을 바꾼다(Claude 구독 설계 「토큰 보관」).
 *
 * <p>모양은 {@code {"version":1,"items":[...],"logins":[...]}} 다. 기다리는 로그인이 없으면 {@code logins} 를 쓰지 않는다. 칸이 비면 항목이 없다. 모르는 버전이거나 깨진 글은 항목 없음으로 보지 않고 오류로
 * 올린다. 없음으로 보면 다음 쓰기가 남의 항목을 지우기 때문이다. 오류 메시지에 글을 넣지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ProviderCredentialsCodec {

    private static final int VERSION = 1;
    private static final JsonMapper JSON = JsonMapper.builder().build();


    public static ProviderCredentials decode(String value) {
        if (value == null || value.isBlank()) {
            return ProviderCredentials.empty();
        }
        Stored stored;
        try {
            stored = JSON.readValue(value, Stored.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("provider_credentials is not valid JSON");
        }
        if (stored == null || stored.version() == null || stored.version() != VERSION || stored.items() == null) {
            throw new IllegalStateException("provider_credentials has an unknown version");
        }
        try {
            return new ProviderCredentials(
                stored.items().stream().map(StoredItem::toCredential).toList(),
                stored.logins() == null ? List.of() : stored.logins().stream().map(StoredLogin::toLogin).toList());
        } catch (RuntimeException ex) {
            throw new IllegalStateException("provider_credentials has a broken item");
        }
    }


    /** 항목이 없으면 null 을 돌려줘 칸을 비운다. */
    public static String encode(ProviderCredentials credentials) {
        if (credentials.isEmpty()) {
            return null;
        }
        return JSON.writeValueAsString(new Stored(
            VERSION,
            credentials.items().stream().map(StoredItem::from).toList(),
            credentials.logins().isEmpty() ? null : credentials.logins().stream().map(StoredLogin::from).toList()));
    }


    private static String text(Instant value) {
        return value == null ? null : value.toString();
    }


    private static Instant instant(String value) {
        return value == null ? null : Instant.parse(value);
    }


    private record Stored(
        Integer version, List<StoredItem> items, @JsonInclude(JsonInclude.Include.NON_NULL) List<StoredLogin> logins) {
    }

    private record StoredLogin(
        String loginId,
        String provider,
        String state,
        Long keyId,
        String sealed,
        String userCode,
        String verificationUrl,
        String expiresAt,
        int intervalSeconds) {

        static StoredLogin from(PendingLogin login) {
            return new StoredLogin(
                login.loginId(),
                login.provider(),
                login.state().name(),
                login.keyId(),
                login.sealed(),
                login.userCode(),
                login.verificationUrl(),
                login.expiresAt().toString(),
                login.intervalSeconds());
        }


        PendingLogin toLogin() {
            return new PendingLogin(
                loginId, provider, LoginState.valueOf(state), keyId, sealed, userCode, verificationUrl, Instant.parse(expiresAt), intervalSeconds);
        }


        @Override
        public String toString() {
            return "StoredLogin[provider=" + provider + "]";
        }
    }

    private record StoredItem(
        String provider,
        Long keyId,
        String sealed,
        String prefix,
        String savedAt,
        String revision,
        String state,
        String rejectedNoticeAt,
        String expiryNoticeAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String accessExpiresAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String refreshedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String rejection) {

        static StoredItem from(ProviderCredential credential) {
            return new StoredItem(
                credential.provider(),
                credential.keyId(),
                credential.sealed(),
                credential.prefix(),
                credential.savedAt().toString(),
                credential.revision(),
                credential.state().name(),
                text(credential.rejectedNoticeAt()),
                text(credential.expiryNoticeAt()),
                text(credential.accessExpiresAt()),
                text(credential.refreshedAt()),
                credential.rejection() == null ? null : credential.rejection().name());
        }


        ProviderCredential toCredential() {
            return new ProviderCredential(
                provider,
                keyId,
                sealed,
                prefix,
                Instant.parse(savedAt),
                revision,
                CredentialState.valueOf(state),
                instant(rejectedNoticeAt),
                instant(expiryNoticeAt),
                instant(accessExpiresAt),
                instant(refreshedAt),
                rejection == null ? null : SubscriptionRejection.valueOf(rejection));
        }


        @Override
        public String toString() {
            return "StoredItem[provider=" + provider + "]";
        }
    }
}
