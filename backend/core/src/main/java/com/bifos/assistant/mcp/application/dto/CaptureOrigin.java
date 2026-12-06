package com.bifos.assistant.mcp.application.dto;

import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import java.util.List;

/**
 * 기억 쓰기 한 번의 출처다(ADR-20261204 / memory-auto-save). {@code McpCaptureJudge.originOf} 가 낸다.
 *
 * @param marks 저장하거나 고친 항목에 더할 출처 표시
 * @param externalRead 그 대화가 바깥 글을 읽었는가. 기록({@code memory_capture.external_read})에 남긴다
 */
public record CaptureOrigin(List<Mark> marks, boolean externalRead) {

    public CaptureOrigin {
        marks = marks == null ? List.of() : List.copyOf(marks);
    }
}
