package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.HandoffSite;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 넘기기 카드의 단추가 남기는 글에 쓸 사이트 이름이다. 대화에 다른 일이 함께 있어도 그 카드의 일을 이름으로 가리키게 한다
 * ({@code docs/features/chat/mobile-default-chat/design.md} 의 「단추 닫기 API」).
 *
 * <p>어디서 이름을 정할지는 {@link HandoffSite} 가 정한다. 플러그인의 넘기기는 카탈로그의 플러그인 이름이다. Control Plane 이 낸 넘기기(사이트 연결,
 * 에이전트의 브라우저 로그인, 화면 조작)는 플러그인 번호가 모두 같아 사이트를 구분하지 못하므로, 사이트 연결이 적은 사이트를 먼저 쓰고 없으면 남긴 탭의
 * 지금 주소에서 사이트를 읽는다. 둘 다 없으면 플러그인 이름이다. {@link #addressed} 는 브리핑 모델과 비서 답에 저장하는 이름표와 주소다.
 * {@link #shown} 은 사용자에게 보이는 글이고 이름과 주소를 함께 적는다. 탭 주소는 CDP 를 부르므로 트랜잭션 밖에서 읽고, 읽은 호스트만 이름 결정에 넘긴다.
 */
@Component
@RequiredArgsConstructor
public class HandoffSiteNames {

    private final ConnectorHandoffs handoffs;
    private final BrowserLeftTabs tabs;
    private final CardBrowserKeys keys;
    private final HandoffLoginDisplays displays;


    /**
     * 브리핑 모델과 비서 답에 저장하는 글이다. 이름표와 주소를 함께 적고, 사이트가 밝힌 이름은 넣지 않는다. 이름표가 없거나 주소와 같으면 주소만
     * 남긴다. 플러그인은 카탈로그 이름이다.
     */
    public String addressed(ConnectorAction action) {
        return switch (HandoffSite.of(action)) {
            case HandoffSite.Plugin plugin -> handoffs.titleOf(plugin.connectorId());
            case HandoffSite.Named named -> LoginSites.withAddress(LoginSites.name(named.site()), named.site());
            case HandoffSite.Tab tab -> tabs.url(keys.of(action), tab.tab(), tab.since()).flatMap(LoginSites::urlSite)
                .map(site -> LoginSites.withAddress(LoginSites.name(site), site))
                .orElseGet(() -> handoffs.titleOf(action));
            case HandoffSite.Unknown unknown -> handoffs.titleOf(action);
        };
    }


    /** 사용자에게 보이는 사이트 글이다. 공개 이름이나 이름표가 있으면 주소와 함께 적고, 없으면 주소만 적는다. 플러그인은 카탈로그 이름이다. */
    public String shown(ConnectorAction action) {
        return switch (HandoffSite.of(action)) {
            case HandoffSite.Plugin plugin -> handoffs.titleOf(plugin.connectorId());
            case HandoffSite.Named named -> LoginSites.withAddress(displayName(action, named.site()), named.site());
            case HandoffSite.Tab tab -> tabs.url(keys.of(action), tab.tab(), tab.since())
                .flatMap(url -> LoginSites.urlSite(url).map(site -> LoginSites.withAddress(displays.name(action, site, WebHosts.host(url)), site)))
                .orElseGet(() -> handoffs.titleOf(action));
            case HandoffSite.Unknown unknown -> handoffs.titleOf(action);
        };
    }


    private String displayName(ConnectorAction action, String site) {
        if (action.handoff() == null || action.handoff().tab() == null) {
            return displays.name(action, site);
        }
        String host = tabs.url(keys.of(action), action.handoff().tab(), action.handoff().at()).map(WebHosts::host).orElse(null);
        return displays.name(action, site, host);
    }


    /** 모델에게 가는 이어 가기 글은 외부 사이트 이름 없이 등록 도메인으로 그 일을 가리킨다. */
    public String reference(ConnectorAction action) {
        return switch (HandoffSite.of(action)) {
            case HandoffSite.Named named -> named.site();
            case HandoffSite.Tab tab -> tabs.url(keys.of(action), tab.tab(), tab.since()).flatMap(LoginSites::urlSite)
                .orElseGet(() -> handoffs.titleOf(action));
            case HandoffSite.Plugin plugin -> handoffs.titleOf(plugin.connectorId());
            case HandoffSite.Unknown unknown -> handoffs.titleOf(action);
        };
    }
}
