package com.bifos.assistant.memory.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 되돌릴 수 있는 합치기 하나다. {@code GET /api/v1/memories} 의 {@code merge} 칸이 쓴다.
 *
 * @param captureId 합치기 기록 번호. 되돌리기 API 에 준다
 * @param count 되돌리면 돌아올 옛 문서 수. 하루 정리가 함께 옮긴 제안은 세지 않는다
 * @param until 되돌릴 수 있는 마지막 때. 같은 대화에 사용자 메시지가 오면 그 전에 닫힌다
 * @param replacedKeys 되돌릴 수 있는 동안 이 문서로 풀리는 옛 key. 다른 주제 문서가 아직 쓰는 key 는 들지 않는다
 */
public record UndoableMerge(Long captureId, int count, Instant until, List<String> replacedKeys) {

    public UndoableMerge {
        replacedKeys = List.copyOf(replacedKeys);
    }
}
