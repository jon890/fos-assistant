package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginSites;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/** 카드에서 로그인한 뒤 멈춘 작업 탭을 준비한다. 로그인 탭에는 손대지 않는다. */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BrowserLoginWork {

    static boolean reload(CdpConnection connection, Duration poll, Duration limit) {
        connection.send("Page.reload", Map.of()).join();
        long deadline = System.nanoTime() + limit.toNanos();
        while (System.nanoTime() < deadline) {
            BrowserLoginDriver.sleep(poll);
            try {
                JsonNode state = connection.send("Runtime.evaluate", Map.of("expression", "document.readyState", "returnByValue", true)).join();
                if ("complete".equals(state.path("result").path("value").asString(""))) {
                    return true;
                }
            } catch (CompletionException ex) {
                // 새 문서로 바뀌는 중이다. 다음 차례에 다시 본다
                log.debug("reload state read failed kind={}", ex.getClass().getSimpleName());
            }
        }
        return false;
    }


    static boolean resume(BrowserLoginDriver driver, CdpConnection connection, LoginTab tab, Predicate<String> blocked) {
        LoginForm before = BrowserLoginDriver.read(connection);
        if (!tab.startUrl().equals(before.url())) {
            // 사람이 다른 화면으로 옮겼으면 입력을 지우지 않는다.
            return workPage(before) && !blocked.test(before.url());
        }
        String url = originalWorkUrl(connection, before).orElse(before.url());
        if (!BrowserLoginDriver.https(url) || blocked.test(url)) {
            return false;
        }
        connection.send("Network.setCacheDisabled", Map.of("cacheDisabled", true)).join();
        connection.send("Network.setBypassServiceWorker", Map.of("bypass", true)).join();
        JsonNode navigation = connection.send("Page.navigate", Map.of("url", url)).join();
        if (navigation.has("errorText")) {
            return false;
        }
        LoginForm after = driver.await(connection, LoginForm.Progress.FRESH, Double.NaN, before.timeOrigin()).form();
        boolean restoring = !url.equals(before.url());
        return after != null && workPage(after) && !blocked.test(after.url())
            && (!restoring || (sameSite(before.host(), after.host()) && !after.url().equals(before.url())));
    }


    /** 로그인 리디렉션 전 주소는 같은 사이트의 현재 탐색 기록에서만 꺼낸다. 주소의 쿼리를 해석하지 않는다. */
    private static Optional<String> originalWorkUrl(CdpConnection connection, LoginForm before) {
        JsonNode history = connection.send("Page.getNavigationHistory", Map.of()).join();
        int index = history.path("currentIndex").asInt(-1);
        JsonNode entry = history.path("entries").path(index);
        if (!before.url().equals(entry.path("url").asString(""))) {
            return Optional.empty();
        }
        return Optional.of(entry.path("userTypedURL").asString(""))
            .filter(BrowserLoginDriver::https).filter(url -> sameSite(before.host(), BlockedSites.host(url)));
    }


    private static boolean sameSite(String firstHost, String nextHost) {
        Optional<String> site = LoginSites.site(firstHost);
        return site.isPresent() && site.equals(LoginSites.site(nextHost));
    }


    private static boolean workPage(LoginForm form) {
        return BrowserLoginDriver.https(form.url()) && !form.newPassword() && form.count("password") == 0 && form.count("code") == 0 && !LoginPages.asks(form);
    }
}
