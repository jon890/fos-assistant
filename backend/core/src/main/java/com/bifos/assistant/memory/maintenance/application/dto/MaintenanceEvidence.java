package com.bifos.assistant.memory.maintenance.application.dto;

import com.bifos.assistant.memory.domain.type.MemoryRetrieval;

/** 정비 규칙이 문서를 고른 근거다. 칸의 이름과 순서가 보관 사건의 {@code detail.evidence} 로 저장하는 JSON 이다. */
public sealed interface MaintenanceEvidence {

    /**
     * 오래 실리지 않고 부정 신호가 쌓인 문서다.
     *
     * @param idleDays 실리지도 읽히지도 않은 것을 본 기간(날 수)
     * @param unwantedMarks 「관련 없음」 이나 「틀림」 을 누른 수
     * @param retrieval 보관하기 전에 싣던 방식
     */
    record Unused(int idleDays, long unwantedMarks, MemoryRetrieval retrieval) implements MaintenanceEvidence {
    }

    /**
     * 같은 글이 둘 이상인 문서다.
     *
     * @param keepMemoryId 남긴 문서의 번호
     * @param sameCount 남긴 문서를 포함해 같은 글을 가진 문서 수
     */
    record SameText(Long keepMemoryId, int sameCount) implements MaintenanceEvidence {
    }
}
