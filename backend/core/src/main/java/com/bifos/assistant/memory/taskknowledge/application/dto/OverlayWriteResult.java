package com.bifos.assistant.memory.taskknowledge.application.dto;

/**
 * overlay 저장 결과다. 저장돼 있던 줄은 담지 않는다. 그 글은 읽기 도구로만 나간다.
 *
 * @param problem {@link Outcome#INVALID} 의 걸린 줄과 까닭
 */
public record OverlayWriteResult(Outcome outcome, String problem) {

    public static OverlayWriteResult of(Outcome outcome) {
        return new OverlayWriteResult(outcome, null);
    }


    public enum Outcome {
        CREATED,
        UPDATED,
        ARCHIVED,
        /** 이미 같은 내용이거나 보관할 것이 없다. */
        UNCHANGED,
        INVALID,
        /** 그 실행에 보이는 절이 아니다. */
        UNKNOWN_SECTION,
        /** 지금 overlay 를 읽지 않고 고치려 했거나 읽은 뒤 바뀌었거나 없어졌다. */
        READ_FIRST,
        /** 사용자가 방금 지워 되돌리기를 기다린다. */
        FORGOTTEN
    }
}
