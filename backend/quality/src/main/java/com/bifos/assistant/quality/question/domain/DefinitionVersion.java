package com.bifos.assistant.quality.question.domain;

import com.bifos.assistant.quality.question.domain.type.DefinitionReason;
import java.time.Instant;

/**
 * 묶음이나 문항을 고친 기록 하나다. 고치거나 지우지 않는다.
 *
 * @param restoredFrom 되돌린 버전. 되돌리기가 아니면 null
 * @param author 이 버전을 만든 비서 사용자의 번호. 배포가 만들었으면 null
 */
public record DefinitionVersion(int version, DefinitionBody body, DefinitionReason reason, Integer restoredFrom, Long author, Instant createdAt) {
}
