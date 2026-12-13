package com.bifos.assistant.connector.site.application;

import com.bifos.assistant.browser.application.port.BrowserCheckoutPages;
import com.bifos.assistant.connector.financial.application.dto.ConnectorPurchaseNavigation;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.browser.domain.OwnedSite;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 카탈로그의 맡는 사이트({@link ConnectorManifest#ownedSites()})로 주소를 맡는 플러그인을 찾는다(docs/features/connectors/chat-service-connection/design.md
 * 의 「PR2 맡는 사이트」, ADR-20261203 / plugin-owned-sites). 적은 호스트와 그 아래 호스트를 맡는다. 플러그인 이름을 모르고 선언만 본다(rule-65).
 *
 * <p>사용자별 끄기 정책은 아직 없다. 운영 목록에서 뺀 플러그인은 카탈로그에 없어 그 사이트를 맡지 않는다. 카탈로그를 읽지 못하면 예외를 그대로 내 부르는 쪽이
 * 열지 않게 한다.
 */
@Service
@RequiredArgsConstructor
public class CatalogSiteOwners implements ConnectorSiteOwners, BrowserCheckoutPages {

    private final ConnectorCatalogCache catalog;
    private final ConnectorConnectionRepository connections;


    @Override
    public Optional<SiteOwner> owner(CurrentUser user, String url) {
        String host = WebHosts.host(url);
        if (host.isEmpty()) {
            return Optional.empty();
        }
        // 목록(sites)과 같은 순서로 본다. 서비스의 판정과 여기의 판정이 서로 다른 플러그인을 고르지 않게 한다
        return catalog.manifests().stream()
            .filter(manifest -> manifest.ownedSites().stream().anyMatch(site -> LoginSites.belongs(host, site)))
            .findFirst()
            .map(manifest -> ownerOf(user, manifest));
    }


    @Override
    public List<OwnedSite> sites() {
        return catalog.manifests().stream()
            .flatMap(manifest -> manifest.ownedSites().stream().map(site -> new OwnedSite(site, manifest.id())))
            .toList();
    }


    @Override
    public List<String> checkoutPages() {
        return catalog.manifests().stream()
            .map(ConnectorPurchaseNavigation::read)
            .flatMap(Optional::stream)
            .flatMap(navigation -> navigation.checkoutPages().stream())
            .toList();
    }


    @Override
    public Optional<SiteOwner> byId(CurrentUser user, String connectorId) {
        return catalog.find(connectorId).map(manifest -> ownerOf(user, manifest));
    }


    private SiteOwner ownerOf(CurrentUser user, ConnectorManifest manifest) {
        return new SiteOwner(manifest.id(), manifest.title(),
            connections.findByUserIdAndConnectorId(user.id(), manifest.id())
                .filter(connection -> connection.status() == ConnectionStatus.READY).isPresent(),
            "/connections/" + manifest.id());
    }
}
