package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.application.dto.LeftTabUrls;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.handoff.application.dto.HandoffView;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 넘기기 응답에서 남긴 탭의 지금 주소가 필요한 사이트 이름을 채운다(docs/features/browser/handoff-screen/design.md 의 「서버의 비서 글(3번)」 4). 읽기
 * 트랜잭션({@link ConnectorHandoffs#open})이 끝난 뒤 컨트롤러가 부른다. CDP 를 부르므로 트랜잭션 안에서 부르지 않는다.
 *
 * <p>채울 넘기기는 {@code HandoffSite.Tab} 인 것, 곧 Control Plane 이 낸 넘기기 가운데 사이트 연결 인자의 사이트가 없고 남긴 탭이 있는 것이다. 응답에서는
 * 플러그인 번호가 Control Plane 의 것이고 이름이 비었고 탭이 있는 것으로 알아본다. 플러그인 대상 연결은 {@code connectorId} 가 그 플러그인이라 빠진다. 한
 * 응답에 탭 목록은 한 번만 읽는다. 브라우저가 꺼졌거나 읽지 못하면 이름은 null 그대로이고 응답을 막지 않는다. {@link ConnectorHandoffs} 를 모른다.
 */
@Component
@RequiredArgsConstructor
public class HandoffViewSites {

    private final BrowserLeftTabs tabs;


    public List<HandoffView> fill(Long userId, List<HandoffView> views) {
        if (views.stream().noneMatch(HandoffViewSites::needsTab)) {
            return views;
        }
        Optional<LeftTabUrls> urls = tabs.urls(userId);
        if (urls.isEmpty()) {
            return views;
        }
        return views.stream().map(view -> needsTab(view)
            ? view.withSiteName(urls.get().url(view.tab(), view.createdAt()).flatMap(LoginSites::urlSite).map(LoginSites::name).orElse(null))
            : view).toList();
    }


    private static boolean needsTab(HandoffView view) {
        return ControlPlaneActions.CONNECTOR_ID.equals(view.connectorId()) && view.siteName() == null && view.tab() != null;
    }
}
