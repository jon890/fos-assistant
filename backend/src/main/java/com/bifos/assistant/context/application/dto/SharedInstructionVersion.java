package com.bifos.assistant.context.application.dto;

import java.time.Instant;

/**
 * 공통 지침 절의 버전 하나다.
 *
 * @param body 본문. 기본값으로 되돌린 버전이면 null 이다
 * @param savedByName 저장한 사용자의 이름. 지운 사용자이거나 사람이 아닌 쓰기면 null 이다
 * @param restoredFrom 이력의 버전으로 되돌린 버전이면 그 번호다
 * @param reason 사람이 아닌 쓰기의 까닭. 지금은 {@code DEFAULT_CAUGHT_UP}(배포로 기본값과 같아짐) 하나다
 */
public record SharedInstructionVersion(
    long revision, String body, Long savedBy, String savedByName, Instant savedAt, Long restoredFrom, String reason) {
}
