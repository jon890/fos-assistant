package com.bifos.assistant.hermes.application.port;

import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Authorization;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Credentials;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Exchange;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Outcome;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Token;
import java.util.Map;

/** OAuth 파일은 대시보드가 관리하고 이 경로는 refresh token 을 받지 않는다. */
public interface HermesConnectorOAuthClient {
    String authorizeUrl(Authorization request);


    String begin(String vault, String connectorId, Map<String, String> values);


    /**
     * 칸 값을 보내지 않고 흐름을 시작한다({@code values_in_request: true}). 대시보드는 대기 보관 파일을 쓰지 않고, 칸 값은 Control Plane 이
     * 확인 호출 본문에 넣는다(docs/features/platform/user-secret-store/design.md 의 「등록과 해제」).
     */
    String beginValuesInRequest(String vault, String connectorId);


    Token exchange(Exchange request);


    void commit(String vault, String nonce, String tokenUrl);


    /** {@link #beginValuesInRequest} 로 시작한 흐름의 commit 이다. 대시보드는 OAuth 파일만 본 자리로 옮기고 보관 파일을 쓰지 않는다. */
    void commitValuesInRequest(String vault, String nonce, String tokenUrl);


    void discard(String vault, String connectorId, String nonce, Credentials credentials, String accessToken);


    Token refresh(String vault, String connectorId, Credentials credentials);


    Outcome revoke(String vault, String connectorId, Credentials credentials, String accessToken);


    Outcome replaceTokenUrl(String vault, String tokenUrl);
}
