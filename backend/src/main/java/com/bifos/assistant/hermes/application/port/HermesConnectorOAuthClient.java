package com.bifos.assistant.hermes.application.port;

import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Authorization;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Credentials;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Exchange;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Grant;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Outcome;

/**
 * 대시보드 {@code /api/connector-oauth} 경로다. refresh token 은 요청과 응답으로만 주고받고 대시보드는 파일을 쓰지 않는다
 * (docs/features/platform/user-secret-store/design.md 의 「PR2 단추 연결」). OAuth 파일을 읽던 갈래는 지웠다(같은 설계의 「PR3c 구현 개정」).
 */
public interface HermesConnectorOAuthClient {
    String authorizeUrl(Authorization request);


    /** 대기 OAuth 파일 없이 교환한다({@code stateless: true}). refresh token 과 받은 scope 를 응답으로 받는다. */
    Grant exchangeStateless(Exchange request);


    void discard(String vault, String connectorId, String nonce, Credentials credentials, String accessToken);


    /** 본문의 refresh token 으로 갱신한다. 대시보드는 파일을 읽지도 쓰지도 않고 바뀐 refresh token 을 답한다. */
    Grant refresh(String vault, String connectorId, Credentials credentials, String refreshToken);


    /** 본문의 refresh token 으로 서비스 쪽 허락을 취소한다. 대시보드는 파일을 읽지 않는다. */
    Outcome revoke(String vault, String connectorId, Credentials credentials, String accessToken, String refreshToken);
}
