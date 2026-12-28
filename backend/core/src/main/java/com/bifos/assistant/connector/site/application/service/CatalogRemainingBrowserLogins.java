package com.bifos.assistant.connector.site.application.service;

import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.dto.RemainingBrowserLogin;
import com.bifos.assistant.connector.connection.application.port.RemainingBrowserLogins;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 플러그인이 선언한 사이트로 남은 로그인을 찾는다. 사이트는 맡는 사이트({@link ConnectorManifest#ownedSites()})와 카드의 서비스 링크에서 읽고, 플러그인
 * 이름을 모른다(rule-65). 저장한 로그인은 값을 풀지 않고 줄이 있는지만 본다. 브라우저에 로그인 쿠키가 있는지는 물을 길이 없어, 브라우저가 있으면 모른다고 답한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CatalogRemainingBrowserLogins implements RemainingBrowserLogins {

    /** 링크가 서비스가 아니라 플러그인의 소스 저장소를 가리키는 링크 종류다. */
    private static final String SOURCE_LINK = "project";

    private final ConnectorCatalogCache catalog;
    private final SavedLogins savedLogins;
    private final LoginSiteDisplays displays;
    private final UserBrowserService browsers;


    @Override
    public RemainingBrowserLogin of(CurrentUser user, String connectorId) {
        try {
            return find(user.id(), connectorId);
        } catch (RuntimeException ex) {
            // 해제는 이미 커밋됐다. 안내를 만들지 못한 것으로 해제를 실패로 보이지 않는다.
            log.warn("remaining browser login check failed connectorId={} kind={}", connectorId, ex.getClass().getSimpleName());
            return RemainingBrowserLogin.unknown(browsers.enabled());
        }
    }


    private RemainingBrowserLogin find(Long userId, String connectorId) {
        List<String> sites = catalog.find(connectorId).map(CatalogRemainingBrowserLogins::sites).orElse(List.of());
        List<String> saved = sites.stream()
            .filter(site -> savedLogins.listed(userId, site))
            .map(site -> displays.name(userId, site))
            .distinct()
            .toList();
        if (!saved.isEmpty()) {
            return RemainingBrowserLogin.remains(saved, browsers.enabled());
        }
        // 사이트를 모르면 저장한 로그인이 없다고도 말할 수 없다
        return sites.isEmpty() || browsers.get(userId).isPresent() ? RemainingBrowserLogin.unknown(browsers.enabled())
            : RemainingBrowserLogin.none(browsers.enabled());
    }


    /** 저장한 로그인의 열쇠와 같은 등록 도메인이다. 로그인 도메인이 따로 있는 서비스는 함께 쓰는 도메인까지 펼친다. */
    private static List<String> sites(ConnectorManifest manifest) {
        Optional<String> service = SOURCE_LINK.equals(manifest.appearance().linkKind()) ? Optional.empty()
            : LoginSites.urlSite(manifest.appearance().link());
        return Stream.concat(manifest.ownedSites().stream().flatMap(host -> LoginSites.site(host).stream()), service.stream())
            .flatMap(site -> LoginSites.serviceDomains(site).stream())
            .distinct()
            .toList();
    }
}
