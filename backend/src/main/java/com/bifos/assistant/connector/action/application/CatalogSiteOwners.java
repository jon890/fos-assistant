package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 카탈로그의 맡는 사이트({@link ConnectorManifest#ownedSites()})로 주소를 맡는 플러그인을 찾는다(docs/features/connectors/chat-service-connection/design.md
 * 의 「PR2 맡는 사이트」, ADR-20261203 / plugin-owned-sites). 적은 호스트와 그 아래 호스트를 맡는다. 플러그인 이름을 모르고 선언만 본다(rule-65).
 *
 * <p>카탈로그에 있는 플러그인은 그 사용자가 쓸 수 있다. 카탈로그를 읽지 못하면 예외를 그대로 내 부르는 쪽이 열지 않게 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CatalogSiteOwners implements ConnectorSiteOwners {

    static final String DISABLED_NOTICE = "관리자가 이 서비스를 쓰지 않게 해 두었어요.";
    private final ConnectorCatalogCache catalog;
    private final ConnectorConnectionRepository connections;
    private final AgentExecutionRepository executions;
    private final ConversationNotices conversations;


    @Override
    public Optional<SiteOwner> owner(CurrentUser user, String url) {
        String host = BlockedSites.host(url);
        if (host.isEmpty()) {
            return Optional.empty();
        }
        return catalog.manifests().stream()
            .filter(manifest -> manifest.ownedSites().stream().anyMatch(site -> LoginSites.belongs(host, site)))
            .findFirst()
            .map(manifest -> new SiteOwner(manifest.id(), manifest.title(), true,
                connections.findByUserIdAndConnectorId(user.id(), manifest.id())
                    .filter(connection -> connection.status() == ConnectionStatus.READY).isPresent(),
                "/connections/" + manifest.id()));
    }


    @Override
    public void noticeDisabled(Long originExecutionId) {
        try {
            executions.findById(originExecutionId)
                .filter(origin -> origin.conversationId() != null)
                .ifPresent(origin -> conversations.post(origin.conversationId(), DISABLED_NOTICE));
        } catch (RuntimeException ex) {
            log.warn("plugin disabled notice failed kind={}", ex.getClass().getSimpleName());
        }
    }
}
