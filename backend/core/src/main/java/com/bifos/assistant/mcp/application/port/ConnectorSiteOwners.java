package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.browser.domain.OwnedSite;
import java.util.List;
import java.util.Optional;

/**
 * 그 주소의 호스트를 맡는 플러그인을 찾는다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 맡는 사이트」, 설계 DECISION8). 카탈로그의
 * 맡는 사이트와 연결 상태는 {@code connector} 가 가지므로 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface ConnectorSiteOwners {

    /**
     * 그 주소를 맡는 플러그인이다. 적은 호스트와 그 아래 호스트를 맡는다. 맡는 플러그인이 없으면 빈 값이다.
     *
     * @throws RuntimeException 카탈로그를 읽지 못했다. 부르는 쪽은 맡는지 알 수 없으므로 열지 않는다
     */
    Optional<SiteOwner> owner(CurrentUser user, String url);


    /**
     * 번호로 찾은 플러그인과 요청자의 연결 상태다(PR2 후반, 대화의 연결 요청). 카탈로그에 없으면 빈 값이다.
     *
     * @throws RuntimeException 카탈로그를 읽지 못했다
     */
    Optional<SiteOwner> byId(CurrentUser user, String connectorId);


    /**
     * 카탈로그의 맡는 사이트를 {@link #owner} 가 보는 순서대로 준다. 한 호스트가 여러 항목에 걸리면 앞의 항목이 맡는다. 브라우저 서비스에 판정 목록으로 보낸다
     * (docs/features/browser/browser-service/design.md 의 「사이트 판정 순서와 응답」).
     *
     * @throws RuntimeException 카탈로그를 읽지 못했다. 부르는 쪽은 서비스에 보내지 않는다
     */
    List<OwnedSite> sites();
}
