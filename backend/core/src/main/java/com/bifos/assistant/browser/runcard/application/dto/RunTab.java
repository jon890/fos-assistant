package com.bifos.assistant.browser.runcard.application.dto;

import com.bifos.assistant.browser.domain.BrowserKey;
import java.time.Instant;

/**
 * 루트 실행이 마지막으로 다룬 탭이다. 메모리에만 둔다.
 *
 * @param browserKey 그 탭을 다룬 일의 브라우저
 * @param browserId 그 탭이 있는 사용자 브라우저 번호
 * @param tabId CDP target id
 * @param site 다룬 사이트의 호스트 이름. 플러그인이 쥔 탭이면 null 이다
 * @param at 적은 시각
 */
public record RunTab(BrowserKey browserKey, Long browserId, String tabId, String site, Instant at) {
}
