package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import java.net.URI;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 넘기기 카드의 단추가 남기는 글에 쓸 사이트 이름이다. 대화에 다른 일이 함께 있어도 그 카드의 일을 이름으로 가리키게 한다
 * ({@code docs/features/chat/mobile-default-chat/design.md} 의 「단추 닫기 API」).
 *
 * <p>플러그인의 넘기기는 카탈로그의 플러그인 이름이다. Control Plane 이 낸 넘기기(사이트 연결, 에이전트의 브라우저 로그인, 화면 조작)는 플러그인 번호가 모두
 * 같아 사이트를 구분하지 못하므로, 사이트 연결이 적은 사이트를 먼저 쓰고 없으면 남긴 탭의 지금 주소에서 사이트를 읽는다. 둘 다 없으면 플러그인 이름이다. 탭
 * 주소는 CDP 를 부르므로 트랜잭션 밖에서 부른다.
 */
@Component
@RequiredArgsConstructor
public class HandoffSiteNames {

    private final ConnectorHandoffs handoffs;
    private final BrowserLeftTabs tabs;


    public String of(ConnectorAction action) {
        if (!ControlPlaneActions.CONNECTOR_ID.equals(action.connectorId())) {
            return handoffs.titleOf(action);
        }
        Optional<ServiceConnectArgs> args = ServiceConnectArgs.of(action);
        if (args.filter(ServiceConnectArgs::forPlugin).isPresent()) {
            return handoffs.titleOf(args.get().connector());
        }
        return args.map(ServiceConnectArgs::site).filter(site -> !site.isBlank())
            .or(() -> tabSite(action))
            .map(LoginSites::name)
            .orElseGet(() -> handoffs.titleOf(action));
    }


    private Optional<String> tabSite(ConnectorAction action) {
        String tab = action.handoff().tab();
        if (tab == null) {
            return Optional.empty();
        }
        return tabs.url(action.userId(), tab, action.handoff().at()).flatMap(HandoffSiteNames::host).flatMap(LoginSites::site);
    }


    private static Optional<String> host(String url) {
        try {
            return Optional.ofNullable(URI.create(url).getHost());
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
