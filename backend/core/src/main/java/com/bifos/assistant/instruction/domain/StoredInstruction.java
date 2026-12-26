package com.bifos.assistant.instruction.domain;

/** DB 의 지시문 줄 하나다. 판 번호 문서도 같은 모양이다. 엔티티로 올리지 않고 필요한 칸만 읽는다. */
public record StoredInstruction(String documentKey, int revision, String content) {

    /** 본문이 로그에 남지 않게 key 와 버전만 낸다. */
    @Override
    public String toString() {
        return documentKey + " r" + revision;
    }
}
