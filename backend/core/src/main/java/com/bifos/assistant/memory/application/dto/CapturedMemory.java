package com.bifos.assistant.memory.application.dto;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import java.util.List;

/**
 * 대화에 그릴 기록 하나와 그 항목의 지금 값이다.
 *
 * @param memory 그 항목의 지금 값. 지우기 기록은 확정되어 줄이 없으면 null 이다
 * @param replacedTitles 합치기에서 대신한(제안이면 대신할) 옛 기억 가운데 요청자가 지금 읽을 수 있는 것의 제목이다. 합치기가 아니면 빈 목록이다
 * @param undoable 지금 되돌릴 수 있는가. 지우기 기록은 다음 메시지 전이고 24시간 안일 때만 참이다
 * @param changeNote 비서가 쓴 바뀐 점 한 줄. 고친 기록이 아니거나 설명이 없으면 null 이다
 */
public record CapturedMemory(MemoryCapture capture, Memory memory, List<String> replacedTitles, boolean undoable, String changeNote) {

    public CapturedMemory {
        replacedTitles = List.copyOf(replacedTitles);
    }


    /** 바뀐 점 한 줄이 없는 기록이다. */
    public CapturedMemory(MemoryCapture capture, Memory memory, List<String> replacedTitles, boolean undoable) {
        this(capture, memory, replacedTitles, undoable, null);
    }
}
