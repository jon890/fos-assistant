package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.CdpConnection;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletionException;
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
}
