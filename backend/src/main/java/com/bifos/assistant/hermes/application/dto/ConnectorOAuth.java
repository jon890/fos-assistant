package com.bifos.assistant.hermes.application.dto;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 대시보드 OAuth 경로가 주고받는 값이다. 새로 받은 access token 외에 서비스 토큰은 오지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectorOAuth {

    public enum Mode {
        INSTALL,
        AUTHORIZE;


        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum VaultAccess {
        CURRENT,
        PENDING;


        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Outcome {
        OK,
        GRANT_REVOKED,
        APP_REJECTED,
        SCOPE_DENIED,
        UNAVAILABLE,
        MISSING
    }

    public record Authorization(
        String connectorId, Mode mode, String clientId, String appSlug, String redirectUri, String state, String codeChallenge) {
        @Override
        public String toString() {
            return "Authorization[값 생략]";
        }
    }

    public record Credentials(String clientId, String clientSecret) {
        @Override
        public String toString() {
            return "Credentials[값 생략]";
        }
    }

    public record Exchange(
        String vault, String connectorId, String nonce, Credentials credentials,
        String code, String codeVerifier, String redirectUri, String tokenUrl) {
        @Override
        public String toString() {
            return "Exchange[값 생략]";
        }
    }

    public record Token(Outcome outcome, String accessToken, Instant expiresAt) {
        @Override
        public String toString() {
            return "Token[outcome=" + outcome + "]";
        }
    }

    /**
     * 파일 없는 교환과 갱신의 결과다(docs/features/platform/user-secret-store/design.md 의 「PR2 단추 연결」). refresh token 의 원본은 Control
     * Plane 이 갖고, 대시보드는 응답으로만 돌려준다.
     *
     * @param refreshToken {@code OK} 일 때만 있다. 갱신이면 제공자가 바꾼 값이거나, 바꾸지 않았으면 보낸 값이다
     * @param grantedScopes 교환이 받은 scope. 갱신이면 빈 목록이다
     */
    public record Grant(Token token, String refreshToken, List<String> grantedScopes) {

        public Grant {
            grantedScopes = grantedScopes == null ? List.of() : List.copyOf(grantedScopes);
        }


        public static Grant failed(Outcome outcome) {
            return new Grant(new Token(outcome, null, null), null, List.of());
        }


        public Outcome outcome() {
            return token.outcome();
        }


        @Override
        public String toString() {
            return "Grant[outcome=" + token.outcome() + "]";
        }
    }
}
