package com.bifos.assistant.context.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 지침 절의 제목 표가 조립에 쓰는 글의 제목에서 나오고 이름이 겹치지 않는 것을 고정한다. */
class InstructionHeadingsTest {

    @Test
    @DisplayName("공통 지침 절이 모두 들고 제목은 모두 한 단계 제목이며 절 이름이 겹치지 않는다")
    void coversSharedSections() {
        Map<String, String> keys = new InstructionHeadings().keysByHeading();

        assertThat(keys.keySet()).allMatch(heading -> heading.startsWith("# "));
        assertThat(keys.values()).doesNotHaveDuplicates();
        assertThat(InstructionSections.all()).allSatisfy(
            section -> assertThat(keys).containsEntry("# " + section.title(), section.key().name()));
        assertThat(keys).hasSize(InstructionSections.all().size() + 9);
    }
}
