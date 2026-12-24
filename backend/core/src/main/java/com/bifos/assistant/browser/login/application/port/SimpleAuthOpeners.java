package com.bifos.assistant.browser.login.application.port;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import java.util.Optional;

/**
 * 서버가 대신 누른 간편인증 여는 항목을 묻는다(docs/features/connectors/chat-service-connection/design.md 의 「PR8c 여는 항목 대신 누르기」). 누른 기억은 누르는
 * 쪽인 {@code mcp} 가 갖고, 간편인증 화면 판정이 그보다 아래라 이 인터페이스를 두고 {@code mcp} 가 구현한다.
 */
public interface SimpleAuthOpeners {

    /**
     * 그 탭의 지금 문서가 누를 때와 같은 주소이고 눌러서 같은 사이트의 화면이 열렸다고 확정한 항목이면 그 항목이다. 새로 연 인증 탭은 누르기 전의 화면으로 열리므로 이 항목을 먼저 눌러야 같은 화면이 된다. 누른 뒤
     * 다른 주소로 간 화면이거나, 누른 결과가 경계를 벗어났거나 눌렸는지 모르는 항목이면 빈 값이다. 인증 탭의 누르기에는 이동을 끊는 장치가 없다.
     */
    Optional<SimpleAuthPlan.Target> opener(BrowserKey browserKey, String tab, String url);
}
