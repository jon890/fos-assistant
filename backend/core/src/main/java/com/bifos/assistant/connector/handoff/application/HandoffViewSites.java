package com.bifos.assistant.connector.handoff.application;

import java.util.Map;
import java.util.HashMap;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.application.dto.LeftTabUrls;
import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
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
 * 응답에서 일마다 그 일의 브라우저의 탭 목록을 한 번만 읽는다. {@code siteName} 은 이름표나 등록 도메인이고, 확인한 공개 이름은 그와 다를 때만 {@code publicSiteName} 에 둔다. 브라우저가 꺼졌거나 읽지 못하면
 * 이름은 null 그대로이고 응답을 막지 않는다. {@link ConnectorHandoffs} 를 모른다.
 *
 * <p>이름을 채운 뒤 Control Plane 이 낸 넘기기의 {@code tab} 을 비운다. 웹은 탭 번호 없이 지금 화면을 연다(docs/features/browser/browser-single-screen/
 * design.md 의 「원격 화면」 의 넘기기의 탭 칸). 플러그인이 남긴 넘기기의 탭 번호는 그 플러그인을 옮기는 PR 이 없앤다.
 */
@Component
@RequiredArgsConstructor
public class HandoffViewSites {

    private final BrowserLeftTabs tabs;
    private final CardBrowserKeys keys;
    private final LoginSiteDisplays displays;
    private final HandoffLoginDisplays loginDisplays;
    private final ConnectorActionRepository actions;


    public List<HandoffView> fill(Long userId, List<HandoffView> views) {
        return named(userId, views).stream().map(view -> controlPlane(view) ? view.withoutTab() : view).toList();
    }


    private List<HandoffView> named(Long userId, List<HandoffView> views) {
        if (views.stream().noneMatch(HandoffViewSites::needsTab)) {
            return views;
        }
        // 카드마다 그 카드를 만든 일의 브라우저를 읽는다. 같은 일의 카드가 여럿이어도 한 번만 읽는다
        Map<BrowserKey, Optional<LeftTabUrls>> read = new HashMap<>();
        return views.stream().map(view -> needsTab(view)
            ? read.computeIfAbsent(keys.of(userId, view.originExecutionId(), view.handoffId()), tabs::urls).map(urls -> namedFromTab(view, urls)).orElse(view)
            : view).toList();
    }


    /** 탭 주소의 등록 도메인을 이름표나 도메인으로 두고, 확인한 공개 이름은 다를 때만 선택 칸에 둔다. */
    private HandoffView namedFromTab(HandoffView view, LeftTabUrls urls) {
        return urls.url(view.tab(), view.createdAt()).flatMap(url -> LoginSites.urlSite(url).map(site -> {
            String label = LoginSites.name(site);
            return view.withPublishedName(label, shownName(view, site, WebHosts.host(url)));
        })).orElse(view);
    }


    /** 판정 줄이 있으면 그 카드가 고른 공개 이름이다. 없거나 읽지 못하면 탭 호스트의 공개 이름이다. */
    private String shownName(HandoffView view, String site, String host) {
        Optional<ConnectorAction> row = actions.findByPublicId(view.handoffId());
        if (row == null || row.isEmpty()) {
            return displays.name(site, host);
        }
        return loginDisplays.name(row.get(), site, host);
    }


    private static boolean needsTab(HandoffView view) {
        return controlPlane(view) && view.siteName() == null && view.tab() != null;
    }


    private static boolean controlPlane(HandoffView view) {
        return ControlPlaneActions.CONNECTOR_ID.equals(view.connectorId());
    }
}
