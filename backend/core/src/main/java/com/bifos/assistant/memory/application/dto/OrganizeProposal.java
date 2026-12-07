package com.bifos.assistant.memory.application.dto;

import java.util.List;

/**
 * 하루 정리 실행의 입력에 넣는 남은 제안 하나다(설계 memory-capture-rules 의 「하루 정리(PR2)」). 제목과 본문은 바깥 글에서 왔을 수 있어 부르는 쪽이
 * {@code <external-data>} 로 감싼다.
 *
 * @param kind 제안의 종류. 새 문서, 고치기, 보관이다
 * @param targets 고치거나 합치거나 보관할 대상 번호. 새 문서면 비어 있다
 */
public record OrganizeProposal(Long id, Kind kind, List<Long> targets, String title, String content) {

    public OrganizeProposal {
        targets = List.copyOf(targets);
    }


    /** 제안의 종류다. */
    public enum Kind {
        NEW,
        UPDATE,
        ARCHIVE
    }
}
