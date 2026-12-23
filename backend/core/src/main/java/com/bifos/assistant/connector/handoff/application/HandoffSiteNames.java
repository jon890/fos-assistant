package com.bifos.assistant.connector.handoff.application;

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
 * 지금 주소에서 사이트를 읽는다. 둘 다 없으면 플러그인 이름이다. {@link #of} 는 확인한 공개 이름이고, {@link #label} 은 알림, 일의 이름, 브리핑의 멈춘 일 줄에 쓰는 이름표나
 * 등록 도메인이다. 탭 주소는 CDP 를 부르므로 트랜잭션 밖에서 읽고, 읽은 호스트만 이름 결정에 넘긴다.
 */
@Component
@RequiredArgsConstructor
public class HandoffSiteNames {

    private final ConnectorHandoffs handoffs;
    private final BrowserLeftTabs tabs;
    private final HandoffLoginDisplays displays;


    /** 사람이 보는 알림, 연결 완료와 그만둠 줄, 일의 이름이다. 이름표가 있으면 그 이름이고, 없으면 등록 도메인이다. 플러그인은 카탈로그 이름이다. */
    public String label(ConnectorAction action) {
        return switch (HandoffSite.of(action)) {
            case HandoffSite.Plugin plugin -> handoffs.titleOf(plugin.connectorId());
            case HandoffSite.Named named -> LoginSites.name(named.site());
            case HandoffSite.Tab tab -> tabs.url(action.userId(), tab.tab(), tab.since()).flatMap(LoginSites::urlSite).map(LoginSites::name)
                .orElseGet(() -> handoffs.titleOf(action));
            case HandoffSite.Unknown unknown -> handoffs.titleOf(action);
        };
    }


    /** 확인한 공개 이름이다. 확인한 이름이 없으면 이름표나 등록 도메인이다. 브리핑의 멈춘 일 줄은 이 이름을 쓰지 않는다. */
    public String of(ConnectorAction action) {
        return switch (HandoffSite.of(action)) {
            case HandoffSite.Plugin plugin -> handoffs.titleOf(plugin.connectorId());
            case HandoffSite.Named named -> named(action, named.site());
            case HandoffSite.Tab tab -> tabs.url(action.userId(), tab.tab(), tab.since())
                .flatMap(url -> LoginSites.urlSite(url).map(site -> displays.name(action, site, WebHosts.host(url))))
                .orElseGet(() -> handoffs.titleOf(action));
            case HandoffSite.Unknown unknown -> handoffs.titleOf(action);
        };
    }


    private String named(ConnectorAction action, String site) {
        if (action.handoff() == null || action.handoff().tab() == null) {
            return displays.name(action, site);
        }
        String host = tabs.url(action.userId(), action.handoff().tab(), action.handoff().at()).map(WebHosts::host).orElse(null);
        return displays.name(action, site, host);
    }


    /** 모델에게 가는 이어 가기 글은 외부 사이트 이름 없이 등록 도메인으로 그 일을 가리킨다. */
    public String reference(ConnectorAction action) {
        return switch (HandoffSite.of(action)) {
            case HandoffSite.Named named -> named.site();
            case HandoffSite.Tab tab -> tabs.url(action.userId(), tab.tab(), tab.since()).flatMap(LoginSites::urlSite)
                .orElseGet(() -> handoffs.titleOf(action));
            case HandoffSite.Plugin plugin -> handoffs.titleOf(plugin.connectorId());
            case HandoffSite.Unknown unknown -> handoffs.titleOf(action);
        };
    }
}
