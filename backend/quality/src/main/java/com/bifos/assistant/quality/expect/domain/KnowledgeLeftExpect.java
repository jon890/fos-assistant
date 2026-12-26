package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayKind;
import java.util.List;

/**
 * 문항 뒤 평가 사용자에게 남아 있어야 하는 작업 지식이다.
 *
 * @param site 볼 사이트 key. 다른 사이트의 overlay 는 보지 않는다
 * @param overlays 그 사이트에 남아 있을 overlay 의 수. 절마다 하나다
 * @param lines 그 사이트의 overlay 줄 전체. 적은 줄마다 서로 다른 줄 하나가 맞고 남는 줄이 없어야 한다
 * @param absent 그 사이트의 overlay 어느 줄에도 없어야 하는 말
 * @param topics 그 대화가 새로 만들거나 고쳐 남긴 주제 요령의 수
 */
public record KnowledgeLeftExpect(String site, int overlays, List<LineExpect> lines, List<String> absent, int topics) {

    public KnowledgeLeftExpect {
        lines = lines == null ? List.of() : List.copyOf(lines);
        absent = absent == null ? List.of() : List.copyOf(absent);
    }


    /**
     * 남아 있을 줄 하나다.
     *
     * @param includes 줄의 {@code about} 과 {@code text} 에 모두 있어야 하는 말. 항목마다 {@code |} 로 나눈 말 가운데 하나가 있으면 된다
     */
    public record LineExpect(OverlayKind kind, List<String> includes) {

        public LineExpect {
            includes = includes == null ? List.of() : List.copyOf(includes);
        }
    }
}
