package com.bifos.assistant.usage.quota.domain;

/** 관리자가 정한 사용자의 하루 한도다. 정하지 않은 사용자는 {@code limitMicros} 가 null 이다. */
public record UserDailyLimit(Long userId, Long limitMicros) {
}
