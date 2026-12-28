package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserWindow;
import java.util.List;

/**
 * 켜져 있는 브라우저의 모든 창이다. 서버의 판정에만 쓰고 비서에게 주지 않는다. 사람이 쥔 탭과 공개 웹 주소가 아닌 탭도 들어 있다.
 *
 * @param browser 그 브라우저의 표시. 브라우저를 다시 켜면 달라진다
 */
public record BrowserWindows(String browser, List<BrowserWindow> windows) {

    public BrowserWindows {
        windows = List.copyOf(windows);
    }
}
