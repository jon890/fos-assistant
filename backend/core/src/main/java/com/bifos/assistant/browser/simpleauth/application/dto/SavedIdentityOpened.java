package com.bifos.assistant.browser.simpleauth.application.dto;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;

/** 꺼낸 본인 정보와 그 꺼내기의 작업 기록 번호다. 끝을 작업 기록의 끝 적기 로 채운다. */
public record SavedIdentityOpened(SimpleAuthValues values, Long workLogId) {
}
