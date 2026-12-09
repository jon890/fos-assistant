package com.bifos.assistant.connector.action.domain;

import java.time.Instant;
import java.util.Optional;

/**
 * 넘기기의 사이트 이름을 어디서 정하는지다. 우선순위(플러그인, 사이트 연결 인자, 남긴 탭의 주소)를 이 한 곳에서 정하고, 「다 했어요」 글의 이름
 * ({@code HandoffSiteNames})과 넘기기 응답의 {@code siteName}({@code HandoffViewSites})이 함께 부른다(docs/features/browser/handoff-screen/
 * design.md 의 「서버의 비서 글(3번)」 4). 카탈로그와 CDP 를 부르지 않는다. 이름은 부르는 쪽이 정한다.
 */
public sealed interface HandoffSite {

    /** 플러그인의 넘기기이거나 플러그인 대상 연결이다. 이름은 그 플러그인의 카탈로그 이름이다. */
    record Plugin(String connectorId) implements HandoffSite {
    }


    /** 사이트 연결이 적은 사이트(등록 도메인)다. CDP 없이 이름을 정한다. */
    record Named(String site) implements HandoffSite {
    }


    /** Control Plane 이 낸 넘기기라 남긴 탭의 지금 주소로 사이트를 정한다. {@code since} 는 넘긴 시각이다. */
    record Tab(String tab, Instant since) implements HandoffSite {
    }


    /** 정할 곳이 없다. 응답 탭을 잃은 Control Plane 넘기기다. */
    record Unknown() implements HandoffSite {
    }


    /** 넘기기가 있는 줄의 사이트 출처다. */
    static HandoffSite of(ConnectorAction action) {
        if (!ControlPlaneActions.CONNECTOR_ID.equals(action.connectorId())) {
            return new Plugin(action.connectorId());
        }
        Optional<ServiceConnectArgs> args = ServiceConnectArgs.of(action);
        if (args.filter(ServiceConnectArgs::forPlugin).isPresent()) {
            return new Plugin(args.get().connector());
        }
        Optional<String> site = args.map(ServiceConnectArgs::site).filter(found -> !found.isBlank());
        if (site.isPresent()) {
            return new Named(site.get());
        }
        String tab = action.handoff() == null ? null : action.handoff().tab();
        return tab == null ? new Unknown() : new Tab(tab, action.handoff().at());
    }
}
