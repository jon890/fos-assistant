package com.bifos.assistant.hermes.application.port;

import java.util.List;
import java.util.Map;

/**
 * 연결 값 옮기기가 대시보드의 Hermes 쪽 값을 받고 지우는 경로다(docs/features/platform/user-secret-store/design.md 의 「배포 때 옮기기」).
 *
 * <p>계약은 {@code hermes/plugins/dashboard-profile-api/README.md} 의 {@code /api/connector-secrets/export}, {@code purge} 줄이 갖는다. 닿지
 * 못하거나 대시보드가 답하지 못하면 원문 없는 {@link DashboardCallFailed} 를 던진다.
 */
public interface HermesConnectorSecretsClient {

    /** 옮길 값이 나온 곳이다. */
    enum Source {
        VAULT,
        ENV,
        NONE,
        UNREADABLE
    }

    /**
     * 대시보드가 준 값이다. {@code values} 는 {@link Source#VAULT} 나 {@link Source#ENV} 일 때만 있다. 지금 대시보드는 보관 파일을 읽지 않아
     * {@link Source#VAULT} 를 답하지 않는다. 옛 대시보드의 답을 읽으려고 남긴다.
     *
     * @param oauth 옛 대시보드가 OAuth 파일에서 읽어 준 refresh token 이다. 지금 대시보드는 주지 않는다
     */
    record Exported(Source source, Map<String, String> values, ExportedOAuth oauth) {

        public Exported {
            values = values == null ? null : Map.copyOf(values);
        }


        public Exported(Source source, Map<String, String> values) {
            this(source, values, null);
        }


        /** 값을 문자열 표현에 넣지 않는다. */
        @Override
        public String toString() {
            return "Exported[" + source + "]";
        }
    }

    /** 대시보드 OAuth 파일의 값이다(설계 「PR2 단추 연결」 의 옮기기). */
    record ExportedOAuth(String provider, String refreshToken, List<String> grantedScopes) {

        public ExportedOAuth {
            grantedScopes = List.copyOf(grantedScopes);
        }


        /** 값을 문자열 표현에 넣지 않는다. */
        @Override
        public String toString() {
            return "ExportedOAuth[provider=" + provider + "]";
        }
    }

    /** purge 가 정의를 바꾼 profile 하나다. 참이면 gateway 재시작 전까지 옛 연결이 남는다. */
    record Purged(String profile, boolean restartRequired) {
    }

    /** purge 가 바꾸지 못하는 바인딩(운영자가 바꾼 정의, 링크)을 만나 아무것도 쓰지 않았다. */
    final class PurgeBlocked extends RuntimeException {
        public PurgeBlocked() {
            super("connector secrets purge is blocked", null, false, false);
        }
    }


    /**
     * @param profiles 그 연결이 붙은 바인딩의 profile 이름
     */
    Exported export(String vault, String connectorId, List<String> profiles);


    /**
     * 그 연결의 로컬 바인딩을 중계 정의로 바꾸고 Hermes 쪽 값을 지운다. 값을 옮기고 대조한 뒤에만 부른다.
     *
     * @param oauthMoved 옛 대시보드에 보내던 표시({@code oauth_moved: true})다. 지금 대시보드는 받고 무시하며 남은 OAuth 파일을 늘 지운다
     * @throws PurgeBlocked 대시보드가 409 로 답했다
     */
    List<Purged> purge(String vault, String connectorId, String valuesUrl, List<String> profiles, boolean oauthMoved);


    /**
     * 칸 있는 원격 플러그인 연결의 원격 바인딩을 Control Plane 중계 정의로 바꾸고 {@code .env} 사본과 남은 보관 파일을 지운다
     * (docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」). 값을 옮기고 대조한 뒤에만 부른다.
     *
     * @param relayUrls profile 마다의 중계 주소. 키가 {@code profiles} 와 같다
     * @throws PurgeBlocked 대시보드가 409 로 답했다
     */
    List<Purged> purgeRemote(String vault, String connectorId, Map<String, String> relayUrls, List<String> profiles);
}
