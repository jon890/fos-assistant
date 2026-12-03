package com.bifos.assistant.hermes.application.port;

import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Authorization;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Credentials;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Exchange;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Grant;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Outcome;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Token;
import java.util.Map;

/**
 * 대시보드 {@code /api/connector-oauth} 경로다. 새 흐름은 refresh token 을 요청과 응답으로만 주고받고 대시보드는 파일을 쓰지 않는다
 * (docs/features/platform/user-secret-store/design.md 의 「PR2 단추 연결」). 이름에 연결 값을 두지 않은 메서드는 아직 옮기지 않은 연결의 OAuth 파일
 * 갈래다.
 */
public interface HermesConnectorOAuthClient {
    String authorizeUrl(Authorization request);


    String begin(String vault, String connectorId, Map<String, String> values);


    /**
     * 칸 값을 보내지 않고 흐름을 시작한다({@code values_in_request: true}). 대시보드는 대기 보관 파일을 쓰지 않고, 칸 값은 Control Plane 이
     * 확인 호출 본문에 넣는다(docs/features/platform/user-secret-store/design.md 의 「등록과 해제」).
     */
    String beginValuesInRequest(String vault, String connectorId);


    Token exchange(Exchange request);


    /** 대기 OAuth 파일 없이 교환한다({@code stateless: true}). refresh token 과 받은 scope 를 응답으로 받는다. */
    Grant exchangeStateless(Exchange request);


    void commit(String vault, String nonce, String tokenUrl);


    /** {@link #beginValuesInRequest} 로 시작한 흐름의 commit 이다. 대시보드는 OAuth 파일만 본 자리로 옮기고 보관 파일을 쓰지 않는다. */
    void commitValuesInRequest(String vault, String nonce, String tokenUrl);


    void discard(String vault, String connectorId, String nonce, Credentials credentials, String accessToken);


    Token refresh(String vault, String connectorId, Credentials credentials);


    /** 본문의 refresh token 으로 갱신한다. 대시보드는 파일을 읽지도 쓰지도 않고 바뀐 refresh token 을 답한다. */
    Grant refresh(String vault, String connectorId, Credentials credentials, String refreshToken);


    Outcome revoke(String vault, String connectorId, Credentials credentials, String accessToken);


    /** 본문의 refresh token 으로 서비스 쪽 허락을 취소한다. 대시보드는 파일을 읽지 않는다. */
    Outcome revoke(String vault, String connectorId, Credentials credentials, String accessToken, String refreshToken);


    Outcome replaceTokenUrl(String vault, String tokenUrl);
}
