package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginSiteDisplay;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.infra.repository.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
import java.util.Base64;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** 카드와 목록에서 공개로 확인한 사이트 이름과 파비콘을 고른다. */
@Service
@RequiredArgsConstructor
public class LoginSiteDisplays {

    private final BrowserLoginSiteDisplayRepository displays;
    private final BrowserSavedLoginRepository saved;


    /** 카드가 없는 자리의 이름이다. 그 사용자가 저장한 로그인 줄의 호스트로 고른다. 줄이 없으면 이름표나 등록 도메인이다. */
    public String name(Long userId, String site) {
        if (site == null || site.isBlank()) {
            return site;
        }
        try {
            String host = saved.findByUserIdAndSite(userId, site).map(BrowserSavedLogin::loginHost).orElse(null);
            return name(site, host);
        } catch (DataAccessException unavailable) {
            return LoginSites.name(site);
        }
    }


    public String name(String site, String host) {
        if (site == null || site.isBlank()) {
            return site;
        }
        if (!sameSite(site, host)) {
            return LoginSites.name(site);
        }
        try {
            return displays.findName(site, host).orElseGet(() -> LoginSites.name(site));
        } catch (DataAccessException unavailable) {
            return LoginSites.name(site);
        }
    }


    public LoginSiteDisplay forSite(String site, String host) {
        if (site == null || site.isBlank()) {
            return new LoginSiteDisplay(site, null);
        }
        String fallback = LoginSites.name(site);
        if (!sameSite(site, host)) {
            return new LoginSiteDisplay(fallback, null);
        }
        try {
            return displays.findById(site)
                .map(row -> new LoginSiteDisplay(host.equals(row.nameHost()) && row.displayName() != null ? row.displayName() : fallback,
                    host.equals(row.iconHost()) ? dataUri(row.iconPng()) : null))
                .orElseGet(() -> new LoginSiteDisplay(fallback, null));
        } catch (DataAccessException unavailable) {
            return new LoginSiteDisplay(fallback, null);
        }
    }


    private static boolean sameSite(String site, String host) {
        return LoginSites.site(host).filter(site::equals).isPresent();
    }


    private static String dataUri(byte[] png) {
        return png == null ? null : "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
    }
}
