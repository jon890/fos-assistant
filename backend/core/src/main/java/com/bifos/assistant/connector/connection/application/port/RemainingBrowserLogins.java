package com.bifos.assistant.connector.connection.application.port;

import com.bifos.assistant.connector.connection.application.dto.RemainingBrowserLogin;
import com.bifos.assistant.shared.auth.CurrentUser;

/**
 * 해제한 연결의 서비스에 비서 브라우저 로그인이나 저장한 로그인이 남았는지 읽는다(docs/features/connectors/connector/flow.md 의 「연결의 등록, 확인,
 * 해제」). 플러그인의 사이트를 아는 쪽이 {@code connection} 보다 위층이라 port 로 두고 위층이 구현한다.
 */
public interface RemainingBrowserLogins {

    /** 읽기만 하고 아무것도 지우지 않는다. 해제가 커밋된 뒤에 부르므로 읽지 못해도 예외를 내지 않고 {@code UNKNOWN} 을 준다. */
    RemainingBrowserLogin of(CurrentUser user, String connectorId);
}
