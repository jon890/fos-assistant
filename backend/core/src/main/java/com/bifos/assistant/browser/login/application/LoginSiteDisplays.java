package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginSiteDisplay;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.infra.BrowserLoginSiteDisplayRepository;
import java.util.Base64;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** 카드와 목록에서 공개로 확인한 사이트 이름과 파비콘을 고른다. */
@Service
@RequiredArgsConstructor
public class LoginSiteDisplays {

    private final BrowserLoginSiteDisplayRepository displays;


    public String name(String site) {
        if (site == null || site.isBlank()) {
            return site;
        }
        try {
            return displays.findName(site).orElseGet(() -> LoginSites.name(site));
        } catch (DataAccessException unavailable) {
            return LoginSites.name(site);
        }
    }


    public LoginSiteDisplay forSite(String site) {
        if (site == null || site.isBlank()) {
            return new LoginSiteDisplay(site, null);
        }
        String fallback = LoginSites.name(site);
        try {
            return displays.findById(site)
                .map(row -> new LoginSiteDisplay(row.displayName() == null ? fallback : row.displayName(), dataUri(row.iconPng())))
                .orElseGet(() -> new LoginSiteDisplay(fallback, null));
        } catch (DataAccessException unavailable) {
            return new LoginSiteDisplay(fallback, null);
        }
    }


    private static String dataUri(byte[] png) {
        return png == null ? null : "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
    }
}
