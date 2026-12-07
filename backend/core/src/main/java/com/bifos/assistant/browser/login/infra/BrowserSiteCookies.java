package com.bifos.assistant.browser.login.infra;

import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.login.domain.LoginSites;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 사용자의 Chrome 프로필에서 그 사이트의 쿠키를 지운다. 쿠키 값은 저장하거나 기록하지 않는다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserSiteCookies {

    private final CdpConnector connector;
    private final BrowserRuntime runtime;


    public void clearRunning(UserBrowser browser, String site) {
        clear(runtime.cdpAddress(browser.containerId()).orElseThrow(), site);
    }


    public void clear(URI endpoint, String site) {
        try (CdpConnection browser = connector.connectBrowser(endpoint, event -> {
        }, () -> {
        })) {
            List<Map<String, Object>> matching = cookies(browser, site);
            if (!matching.isEmpty()) {
                delete(endpoint, browser, matching);
            }
        }
    }


    private static List<Map<String, Object>> cookies(CdpConnection browser, String site) {
        JsonNode cookies = browser.send("Storage.getCookies", Map.of()).join().path("cookies");
        if (!cookies.isArray()) {
            throw new IllegalStateException("CDP did not return cookies");
        }
        List<Map<String, Object>> matching = new ArrayList<>();
        int skipped = 0;
        for (JsonNode cookie : cookies) {
            String domain = cookie.path("domain").asString("");
            if (!LoginSites.cookieDomain(site, domain)) {
                continue;
            }
            // 파티션 키를 CDP 로 전달할 수 없으면 그 쿠키만 건너뛴다.
            if (cookie.path("partitionKeyOpaque").asBoolean(false)) {
                skipped++;
                continue;
            }
            Map<String, Object> params = new HashMap<>(Map.of(
                "name", cookie.required("name").asString(),
                "domain", domain,
                "path", cookie.required("path").asString()));
            if (cookie.hasNonNull("partitionKey")) {
                params.put("partitionKey", cookie.get("partitionKey"));
            }
            matching.add(params);
        }
        if (skipped > 0) {
            log.warn("파티션 키를 알 수 없어 쿠키를 건너뛰었다 count={}", skipped);
        }
        return matching;
    }


    /** 목록을 읽은 기본 프로필에 빈 탭을 열어 삭제 명령을 보낸다. 다른 프로필의 탭은 쓰지 않는다. */
    private void delete(URI endpoint, CdpConnection browser, List<Map<String, Object>> matching) {
        String targetId = browser.send("Target.createTarget", Map.of("url", "about:blank", "background", true)).join()
            .required("targetId").asString();
        try (CdpConnection tab = connector.connect(endpoint, targetId, event -> {
        }, () -> {
        })) {
            for (Map<String, Object> params : matching) {
                tab.send("Network.deleteCookies", params).join();
            }
        } finally {
            closeTemporaryTab(browser, targetId);
        }
    }


    private static void closeTemporaryTab(CdpConnection browser, String targetId) {
        try {
            browser.send("Target.closeTarget", Map.of("targetId", targetId)).join();
        } catch (RuntimeException ex) {
            log.warn("쿠키를 지우려고 연 빈 탭을 닫지 못했다 kind={}", ex.getClass().getSimpleName());
        }
    }
}
