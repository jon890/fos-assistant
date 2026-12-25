package com.bifos.assistant.memory.maintenance.domain;

import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/** 규칙이 후보를 고를 때 본 신호 값이다. 규칙마다 칸이 다르고, 칸 이름은 보관 사건의 근거(JSON)에 그대로 저장된다. */
public sealed interface MaintenanceEvidence {

    /**
     * 오래 실리지 않은 문서의 근거다.
     *
     * @param idleDays 실리지 않은 것으로 본 기간(일)
     * @param unwantedMarks 부정 단추 사건의 수
     * @param retrieval 보관하기 전의 꺼내는 방식
     */
    @JsonPropertyOrder({"idleDays", "unwantedMarks", "retrieval"})
    record Idle(int idleDays, long unwantedMarks, MemoryRetrieval retrieval) implements MaintenanceEvidence {
    }

    /**
     * 같은 글이 겹친 문서의 근거다.
     *
     * @param keepMemoryId 남긴 쪽의 번호
     * @param sameCount 남긴 쪽까지 센 같은 글의 수
     */
    @JsonPropertyOrder({"keepMemoryId", "sameCount"})
    record Duplicate(Long keepMemoryId, int sameCount) implements MaintenanceEvidence {
    }
}
