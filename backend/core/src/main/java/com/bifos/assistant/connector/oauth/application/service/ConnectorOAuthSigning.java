package com.bifos.assistant.connector.oauth.application.service;

import com.bifos.assistant.connector.oauth.application.support.ConnectorOAuthSigner;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthSigningRewrite;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthSigningStatus;
import com.bifos.assistant.crypto.domain.ServerSecretRecord;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 관리자가 단추 연결의 서명 비밀을 새로 만든다(설계 「서버 비밀값 줄」).
 *
 * <p>새로 만들면 옛 비밀로 서명한 통로 표식과 진행 중이던 연결 흐름의 상태 값은 바로 무효다. 통로 주소는 값 받기 응답과 실행 밖 호출 본문에서
 * 매번 새로 만들어지므로(docs/features/platform/user-secret-store/design.md 의 「PR2 단추 연결」) 다시 쓸 파일이 없다. 떠 있는 플러그인 프로세스는
 * 다음 도구 호출의 값 받기에서 새 주소를 받아 다시 뜬다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectorOAuthSigning {
    private final ServerSecrets secrets;
    private final ConnectorOAuthSigner signer;
    private final ConnectorConnectionRepository connections;


    public ConnectorOAuthSigningStatus status() {
        ServerSecretRecord row = secrets.find(ConnectorOAuthSigner.SECRET_NAME).orElse(null);
        int count = countUsingPassage();
        return new ConnectorOAuthSigningStatus(
            secrets.available(), row != null && row.set(), row == null ? null : row.updatedBy(),
            row == null ? null : row.updatedAt(), signer.available(), count);
    }


    /**
     * 비밀을 새로 만든다. 응답 모양은 그대로 두고 대상은 해제되지 않은 단추 연결 수, 실패는 0 이다. 다시 쓸 파일이 없기 때문이다.
     */
    public ConnectorOAuthSigningRewrite regenerate(Long adminId) {
        signer.regenerate(adminId);
        int total = countUsingPassage();
        log.info("connector OAuth signing secret regenerated connections={}", total);
        return new ConnectorOAuthSigningRewrite(total, 0);
    }


    private int countUsingPassage() {
        return (int)connections.findAll().stream().filter(ConnectorOAuthSigning::usesPassage).count();
    }


    private static boolean usesPassage(ConnectorConnection connection) {
        return connection.status() != ConnectionStatus.DISCONNECTED && connection.fields().auth().usesOAuth();
    }
}
