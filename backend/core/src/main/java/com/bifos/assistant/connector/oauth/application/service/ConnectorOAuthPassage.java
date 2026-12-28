package com.bifos.assistant.connector.oauth.application.service;

import com.bifos.assistant.connector.oauth.application.support.ConnectorOAuthSigner;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthMark;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthMark.Kind;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthRefresh;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Outcome;
import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 토큰 통로의 표식을 확인하고 그 연결의 토큰만 내준다(설계 「토큰 통로 표식」).
 *
 * <p>표식은 가진 쪽이 곧 권한이다. 통로가 막는 것은 번호를 바꾸거나 위조한 표식이다. 본 연결 표식({@code k})은 값 받기 경로가 그 연결의 값을
 * 내준 뒤 잠깐만 토큰을 받고, 실행 밖 호출은 만료가 있는 {@code d} 표식을 쓴다(docs/features/platform/user-secret-store/design.md 의
 * 「PR2 단추 연결」). 주인의 실행이 돌지 않을 때 떠 있는 프로세스가 통로를 불러도 토큰이 나가지 않게 하려는 것이다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorOAuthPassage {
    /** 현재 칸이 이 시간 안에 만료되면 내주기 전에 갱신한다. */
    static final Duration FRESH = Duration.ofMinutes(1);

    private final ConnectorOAuthSigner signer;
    private final ConnectorOAuthTokens tokens;
    private final ConnectorConnectionRepository connections;


    /**
     * 표식이 가리키는 연결의 토큰이나 주지 못한 까닭이다. 연결이 없거나 해제됐거나 단추 연결이 아니면 {@code MISSING}, 다시 연결 필요면
     * {@code GRANT_REVOKED} 다.
     *
     * @return 표식이 틀렸으면 비어 있다
     */
    public Optional<ConnectorOAuthRefresh> token(String token) {
        ConnectorOAuthMark mark = signer.verifyMark(token).orElse(null);
        if (mark == null) {
            return Optional.empty();
        }
        if (mark.kind() == Kind.PENDING) {
            // 대기 표식은 확인 도구가 쓴다. 연결 상태를 보지 않는다.
            return Optional.of(tokens.pending(mark.connectionId(), mark.nonce())
                .map(found -> new ConnectorOAuthRefresh(Outcome.OK, found)).orElse(new ConnectorOAuthRefresh(Outcome.MISSING, null)));
        }
        ConnectorConnection connection = connections.findById(mark.connectionId()).orElse(null);
        if (connection == null || connection.status() == ConnectionStatus.DISCONNECTED || !connection.fields().auth().usesOAuth()) {
            return Optional.of(new ConnectorOAuthRefresh(Outcome.MISSING, null));
        }
        if (connection.fields().auth().reconnectRequired()) {
            return Optional.of(new ConnectorOAuthRefresh(Outcome.GRANT_REVOKED, null));
        }
        if (mark.kind() == Kind.CURRENT && !tokens.openedRecently(mark.connectionId())) {
            // 그 연결의 값 받기가 최근에 없었다. 연결 상태는 바꾸지 않고 409 로만 답한다.
            return Optional.of(new ConnectorOAuthRefresh(Outcome.GRANT_REVOKED, null));
        }
        return Optional.of(tokens.refresh(mark.connectionId(), FRESH));
    }

}
