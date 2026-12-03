package com.bifos.assistant.connector.connection.domain;

import java.util.List;
import java.util.Map;

/**
 * 연결 줄 암호문을 푼 값이다(docs/features/platform/user-secret-store/design.md 의 「값 보관」).
 *
 * @param values 칸 key 와 값. 비밀 칸과 비밀 아닌 칸을 모두 담는다
 * @param oauth 단추 연결의 refresh token. 붙여 넣기 연결과 아직 옮기지 않은 단추 연결은 null
 */
public record ConnectionSecrets(Map<String, String> values, OAuthGrant oauth) {

    public ConnectionSecrets {
        values = Map.copyOf(values);
    }


    /** 칸 값은 그대로 두고 단추 연결의 refresh token 을 바꾼 값이다. */
    public ConnectionSecrets withOAuth(OAuthGrant replaced) {
        return new ConnectionSecrets(values, replaced);
    }


    /** 값을 문자열 표현에 넣지 않는다. */
    @Override
    public String toString() {
        return "ConnectionSecrets[값 생략]";
    }


    /**
     * 단추 연결이 받은 허락이다.
     *
     * @param provider 제공자 이름. 대시보드 제공자 표의 이름이다
     * @param grantedScopes 교환 때 제공자가 준 scope. 갱신은 바꾸지 않는다
     */
    public record OAuthGrant(String provider, String refreshToken, List<String> grantedScopes) {

        public OAuthGrant {
            if (provider == null || provider.isBlank() || refreshToken == null || refreshToken.isBlank()) {
                throw new IllegalArgumentException("provider and refresh token are required");
            }
            grantedScopes = grantedScopes == null ? List.of() : List.copyOf(grantedScopes);
        }


        /** 갱신으로 바뀐 refresh token 을 담은 값이다. */
        public OAuthGrant withRefreshToken(String rotated) {
            return new OAuthGrant(provider, rotated, grantedScopes);
        }


        /** 값을 문자열 표현에 넣지 않는다. */
        @Override
        public String toString() {
            return "OAuthGrant[provider=" + provider + "]";
        }
    }
}
