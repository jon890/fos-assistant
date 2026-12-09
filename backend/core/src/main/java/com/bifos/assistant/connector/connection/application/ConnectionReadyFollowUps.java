package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.application.dto.AutoSpecialistResult;
import com.bifos.assistant.connector.connection.application.port.ConnectionLifecycleListener;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 연결이 {@code READY} 로 커밋된 뒤 하는 일이다. 붙은 곳이 없으면 전문 에이전트를 만들어 붙이고({@link SpecialistAgentCreator#createIfUnbound}),
 * 그다음 연결 준비를 알려 그 플러그인이 선언한 정기 작업을 만들거나 다시 켠다(ADR-20261130 / plugin-routines).
 *
 * <p>단추 연결의 돌아오기와 대화 카드의 칸 없는 플러그인 연결(직접 등록, 로그인 뒤 재확인)이 부른다. 연결 화면의 값 등록과 「연결 다시 확인」 은
 * 붙인 뒤 연결을 다시 읽어 응답에 넣어야 해서 컨트롤러가 같은 순서를 직접 밟는다. 순서와 규칙은 docs/features/connectors/connector/flow.md 의
 * 「연결 뒤 전문 에이전트에 붙이기」 가 갖는다. 커밋한 뒤 트랜잭션 밖에서 불러야 한다. 만들기가 실패해도 예외를 던지지 않는다.
 */
@Service
@RequiredArgsConstructor
public class ConnectionReadyFollowUps {

    private final SpecialistAgentCreator specialists;
    private final List<ConnectionLifecycleListener> lifecycle;


    /** 붙이기 결과를 돌려준다. 이미 붙었거나 준비되지 않았으면 건너뛴 결과다. */
    public AutoSpecialistResult afterReady(CurrentUser user, String connectorId) {
        AutoSpecialistResult auto = specialists.createIfUnbound(user, connectorId);
        // 전문 에이전트를 붙인 다음에 알린다. 정기 작업이 붙은 에이전트로 만들어진다
        lifecycle.forEach(listener -> listener.ready(user, connectorId));
        return auto;
    }
}
