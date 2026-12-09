package com.bifos.assistant.browser.application.dto;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * 한 번 읽은 사용자 브라우저의 탭 주소다. 넘기기마다 넘긴 시각이 다르므로, 브라우저가 그 시각 뒤에 다시 켜졌으면 그 넘기기의 탭은 없는 것으로 본다.
 *
 * @param screenSince 브라우저가 지금 화면으로 켜진 시각
 * @param urls 탭의 CDP target id 마다 지금 주소
 */
public record LeftTabUrls(Instant screenSince, Map<String, String> urls) {

    public LeftTabUrls {
        urls = Map.copyOf(urls);
    }


    /** 넘긴 시각 {@code since} 의 그 탭의 지금 주소다. 브라우저가 그 뒤에 다시 켜졌거나 탭이 없으면 빈 값이다. */
    public Optional<String> url(String tab, Instant since) {
        if (tab == null || screenSince.isAfter(since)) {
            return Optional.empty();
        }
        return Optional.ofNullable(urls.get(tab));
    }
}
