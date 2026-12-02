package com.bifos.assistant.hermes.application.port;

import com.bifos.assistant.hermes.application.dto.ConnectorRequestValues;
import java.util.Optional;

/**
 * 실행 밖 호출(승인 실행, 금융 준비, 사건 감지, 원고 스냅샷)의 본문에 넣을 그 바인딩의 연결 값을 찾는다. 구현은 {@code connector.connection} 이
 * 갖는다. 대시보드 클라이언트는 연결과 암호문을 모른다.
 */
public interface ConnectorRequestValuesSource {

    /**
     * @return 그 profile 에 붙은 그 플러그인 연결의 값. 연결이 없거나 아직 옮기지 않아 암호문이 없으면 빈 값이고, 그때 대시보드는 보관 파일을
     * 읽는다
     */
    Optional<ConnectorRequestValues> forBinding(String profile, String connectorId);
}
