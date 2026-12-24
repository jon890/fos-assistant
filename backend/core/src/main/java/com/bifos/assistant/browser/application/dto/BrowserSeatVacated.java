package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserKey;

/** 그 일이 쓰던 브라우저 자리를 비웠다. 차례 줄이 듣고 기다리던 다음 일에 자리를 준다. */
public record BrowserSeatVacated(BrowserKey browserKey) {
}
