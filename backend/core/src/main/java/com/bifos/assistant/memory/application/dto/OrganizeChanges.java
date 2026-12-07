package com.bifos.assistant.memory.application.dto;

/**
 * 그날 한 사용자의 하루 정리가 바꾼 것의 수다. 그날 알림 줄의 글을 정한다(설계 memory-capture-rules 의 「하루 정리(PR2)」 의 알림).
 *
 * @param archived 보관한 문서 수
 * @param others 합치기, 고치기, 제안 처리, 코드 단계의 바뀜 수
 */
public record OrganizeChanges(long archived, long others) {

    /** 바뀐 것이 하나라도 있는가. */
    public boolean any() {
        return archived + others > 0;
    }


    /** 바뀐 것이 보관뿐인가. */
    public boolean archivedOnly() {
        return archived > 0 && others == 0;
    }
}
