package com.bifos.assistant.browser.loginattempt.application.dto;

import com.bifos.assistant.browser.domain.BrowserKey;

/** 한 일에서 시작한 자동 로그인 시도 하나다. */
public record WorkLoginAttempt(BrowserKey browserKey, String site, String id) {
}
