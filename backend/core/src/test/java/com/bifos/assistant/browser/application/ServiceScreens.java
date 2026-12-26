package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Screen;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/** 서비스가 준 읽기 결과를 실제 변환 코드로 옮긴 화면이다. 다른 패키지의 테스트가 손으로 만든 화면 대신 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ServiceScreens {

    public static ScreenRead read(String tabId, JsonNode page) {
        String url = page.path("url").asString();
        return BrowserScreenReplies.read(new Screen(tabId, List.of(), url, url, url, page, null));
    }
}
