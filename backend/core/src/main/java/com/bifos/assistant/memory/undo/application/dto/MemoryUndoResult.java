package com.bifos.assistant.memory.undo.application.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 비서가 부른 기억 되돌리기의 결과다.
 *
 * @param restored 다시 쓰이게 된 문서 번호. 되돌리지 못했으면 비어 있다
 * @param currentId 합친 뒤 고쳐 되돌리지 못했을 때 그 내용이 지금 든 문서 번호. 그 실행이 읽을 수 있는 문서가 없으면 null 이다
 * @param laterFirst {@code currentId} 의 합치기부터 차례로 되돌리면 이 합치기까지 되돌릴 수 있는가
 */
public record MemoryUndoResult(Outcome outcome, List<Long> restored, @Nullable Long currentId, boolean laterFirst) {

    public MemoryUndoResult {
        restored = List.copyOf(restored);
    }


    public static MemoryUndoResult of(Outcome outcome) {
        return new MemoryUndoResult(outcome, List.of(), null, false);
    }


    /** 되돌리기의 결과 종류다. */
    public enum Outcome {
        MERGE_UNDONE,
        FORGET_UNDONE,
        ALREADY_UNDONE,
        /** 지우기인데 사람이 시작한 실행이 아니다. */
        PERSON_ONLY,
        /** 합치거나 지운 뒤에 그 문서가 바뀌었다. */
        CHANGED,
        /** 합친 지 24시간이 지났다. */
        EXPIRED,
        /** 지운 뒤 24시간이 지나 더 이상 되돌리지 못한다. 물리 정리가 끝났다는 뜻은 아니다. */
        FORGET_EXPIRED,
        /** 지운 기억이나 합친 문서가 실제로 지워졌다. */
        ERASED,
        /** 되돌릴 것이 없거나, 남의 것이거나, 그 실행이 받지 않는 문서다. 셋을 가려 알리지 않는다. */
        NOT_FOUND
    }
}
