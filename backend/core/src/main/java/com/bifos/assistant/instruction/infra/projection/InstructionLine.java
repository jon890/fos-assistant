package com.bifos.assistant.instruction.infra.projection;

import java.time.Instant;

/**
 * 지시문 줄 하나와 그 글을 저장한 기록이다. 저장한 기록은 바로 앞 버전의 이력 줄이 갖는다. 첫 버전이면 뒤의 세 칸이 null 이다.
 */
public record InstructionLine(String documentKey, int revision, String content, Instant acceptedAt, Long savedBy, Instant savedAt, String reason) {

    /** 본문이 로그에 남지 않게 key 와 버전만 낸다. */
    @Override
    public String toString() {
        return documentKey + " r" + revision;
    }
}
