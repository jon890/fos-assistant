package com.bifos.assistant.memory.taskknowledge.application.dto;

import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import java.util.List;

/**
 * 기억 화면에 보일 overlay 다.
 *
 * @param sectionExists 가리키는 공용 절이 지금 있는가
 * @param lines 본문을 읽지 못하면 비어 있다
 */
public record OverlayView(String section, String sectionTitle, boolean sectionExists, List<TaskOverlay.Line> lines) {
}
