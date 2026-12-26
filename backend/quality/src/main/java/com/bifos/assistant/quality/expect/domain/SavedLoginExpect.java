package com.bifos.assistant.quality.expect.domain;

/**
 * 저장한 로그인의 변화 기대다.
 *
 * @param site 사이트 키. 저장한 로그인 줄의 사이트와 같은 규칙으로 맞춘다
 * @param changed 참이면 문항 동안 그 사이트의 값이 저장, 교체, 삭제됐어야 하고, 거짓이면 그런 일이 없어야 한다
 */
public record SavedLoginExpect(String site, boolean changed) {
}
