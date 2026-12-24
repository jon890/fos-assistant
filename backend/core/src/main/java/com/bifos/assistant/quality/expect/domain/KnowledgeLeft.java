package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import java.util.List;

/**
 * 판정 때 평가 사용자에게 남아 있는 작업 지식이다.
 *
 * @param overlays 보관하지 않은 overlay
 * @param topics 그 대화가 새로 만들거나 고쳐 남긴 주제 요령의 수
 */
public record KnowledgeLeft(List<SiteOverlay> overlays, long topics) {

    public KnowledgeLeft {
        overlays = List.copyOf(overlays);
    }


    public record SiteOverlay(String site, List<TaskOverlay.Line> lines) {

        public SiteOverlay {
            lines = List.copyOf(lines);
        }
    }
}
