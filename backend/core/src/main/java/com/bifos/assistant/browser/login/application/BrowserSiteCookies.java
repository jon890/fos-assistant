package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 사용자의 Chrome 프로필에서 그 사이트의 쿠키를 지운다. 쿠키 값은 저장하거나 기록하지 않는다. */
@Slf4j
@Component
public class BrowserSiteCookies {

    private final CdpConnector connector;
    private final BrowserRuntime runtime;
    private final BrowserLoginHold loginHold;
    private final Consumer<Long> stopBrowser;


    @Autowired
    public BrowserSiteCookies(CdpConnector connector, BrowserRuntime runtime, BrowserLoginHold loginHold,
        ObjectProvider<UserBrowserService> browsers) {
        // 브라우저를 켤 때도 이 빈을 쓰므로, 끌 때에만 서비스를 찾는다.
        this(connector, runtime, loginHold, userId -> browsers.getObject().stop(userId));
    }


    public BrowserSiteCookies(CdpConnector connector, BrowserRuntime runtime, BrowserLoginHold loginHold, Consumer<Long> stopBrowser) {
        this.connector = connector;
        this.runtime = runtime;
        this.loginHold = loginHold;
        this.stopBrowser = stopBrowser;
    }


    /** 켜진 브라우저는 바로 지운다. 실패하면 중계와 브라우저를 닫고 다음 기동에서 다시 시도한다. */
    void clearRunning(UserBrowser browser, String site) {
        try {
            clear(runtime.cdpAddress(browser.containerId()).orElseThrow(), site);
        } catch (RuntimeException ex) {
            Long userId = browser.userId();
            log.warn("저장한 로그인 쿠키 삭제가 대기 중이다 userId={} kind={}", userId, ex.getClass().getSimpleName());
            loginHold.closeRelays(browser.id());
            stopAfterFailure(userId);
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "쿠키를 지금 지우지 못했어요. 잠시 뒤 다시 해 주세요.");
        }
    }


    private void stopAfterFailure(Long userId) {
        try {
            stopBrowser.accept(userId);
        } catch (RuntimeException ex) {
            log.warn("쿠키를 지우지 못한 브라우저를 끄지 못했다 userId={} kind={}", userId, ex.getClass().getSimpleName());
        }
    }


    void clear(URI endpoint, String site) {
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
