package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserKey;
import java.time.Instant;

/**
 * 넘기기 카드로 열 수 있는 화면이다.
 *
 * @param browserKey 카드를 띄운 일의 브라우저
 * @param openedAt 카드가 화면을 넘긴 시각. 그 뒤에 켠 브라우저에는 카드가 가리키는 화면이 없다
 */
public record ScreenCard(BrowserKey browserKey, Instant openedAt) {
}
