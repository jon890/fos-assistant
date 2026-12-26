package com.bifos.assistant.connector.site.application;

import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.connector.site.config.OwnServiceProperties;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.browser.domain.OwnedSite;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 카탈로그의 맡는 사이트({@link ConnectorManifest#ownedSites()})로 주소를 맡는 플러그인을 찾는다(docs/features/connectors/chat-service-connection/design.md
 * 의 「PR2 맡는 사이트」, ADR-20261203 / plugin-owned-sites). 적은 호스트와 그 아래 호스트를 맡는다. 이 서비스의 화면({@link OwnServiceProperties})은
 * 플러그인보다 먼저 맡아 비서의 브라우저가 쓰지 못한다. 플러그인 이름을 모르고 선언만 본다(rule-65).
 *
 * <p>사용자별 끄기 정책은 아직 없다. 운영 목록에서 뺀 플러그인은 카탈로그에 없어 그 사이트를 맡지 않는다. 카탈로그를 읽지 못하면 예외를 그대로 내 부르는 쪽이
 * 열지 않게 한다.
 */
@Service
@RequiredArgsConstructor
public class CatalogSiteOwners implements ConnectorSiteOwners {

    private final ConnectorCatalogCache catalog;
    private final ConnectorConnectionRepository connections;
    private final LiveProperties<OwnServiceProperties> ownService;


    @Override
    public Optional<SiteOwner> owner(CurrentUser user, String url) {
        String host = WebHosts.host(url);
        if (host.isEmpty()) {
            return Optional.empty();
        }
        // 이 서비스의 화면은 카탈로그를 읽지 못해도 거절한다
        if (ownService.current().owns(url)) {
            return Optional.of(SiteOwner.ownService());
        }
        // 목록(sites)과 같은 순서로 본다. 서비스의 판정과 여기의 판정이 서로 다른 플러그인을 고르지 않게 한다
        return catalog.manifests().stream()
            .filter(manifest -> manifest.ownedSites().stream().anyMatch(site -> LoginSites.belongs(host, site)))
            .findFirst()
            .map(manifest -> ownerOf(user, manifest));
    }


    @Override
    public List<OwnedSite> sites() {
        return Stream.concat(
            ownService.current().names().stream().map(host -> new OwnedSite(host, SiteOwner.OWN_SERVICE)),
            catalog.manifests().stream().flatMap(manifest -> manifest.ownedSites().stream().map(site -> new OwnedSite(site, manifest.id()))))
            .toList();
    }


    @Override
    public Optional<SiteOwner> byId(CurrentUser user, String connectorId) {
        if (SiteOwner.OWN_SERVICE.equals(connectorId)) {
            return Optional.of(SiteOwner.ownService());
        }
        return catalog.find(connectorId).map(manifest -> ownerOf(user, manifest));
    }


    private SiteOwner ownerOf(CurrentUser user, ConnectorManifest manifest) {
        return new SiteOwner(manifest.id(), manifest.title(),
            connections.findByUserIdAndConnectorId(user.id(), manifest.id())
                .filter(connection -> connection.status() == ConnectionStatus.READY).isPresent(),
            "/connections/" + manifest.id());
    }
}
