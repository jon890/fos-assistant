package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserKey;
import java.time.Instant;

/**
 * 브라우저를 켤 자리가 없어 기다리는 일이다.
 *
 * @param since 처음 줄에 선 시각. 줄로 돌아와도 다시 세지 않는다
 */
public record BrowserRoomWait(BrowserKey browserKey, Instant since) {
}
