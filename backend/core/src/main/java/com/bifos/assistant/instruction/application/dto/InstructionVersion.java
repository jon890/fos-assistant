package com.bifos.assistant.instruction.application.dto;

import java.time.Instant;

/**
 * 지시문의 버전 하나다.
 *
 * @param savedBy 저장한 사람. 배포가 넣었으면 null 이다
 * @param reason 저장한 까닭({@code InstructionReason})
 * @param restoredFrom 되돌리기로 만든 버전이면 되돌린 버전이다
 */
public record InstructionVersion(int revision, String body, Long savedBy, Instant savedAt, String reason, Integer restoredFrom) {
}
