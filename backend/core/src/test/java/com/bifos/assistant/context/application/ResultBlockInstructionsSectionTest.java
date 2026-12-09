package com.bifos.assistant.context.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 정리된 결과 절이 항목 이름과 주소를 어떻게 쓰라고 하는지 본다. */
class ResultBlockInstructionsSectionTest {

    @Test
    @DisplayName("항목 이름에 마크다운을 넣지 말고 주소는 href 에 http 나 https 로 두라고 한다")
    void tellsTheModelToPutUrlsInHref() {
        assertThat(ResultBlockInstructions.SECTION)
            .contains("이름과 note 에 마크다운을 넣지 않는다")
            .contains("항목의 href 에 http 나 https 로만 쓴다(2000자까지)")
            .contains("주소를 자르지 않고 링크 없이 이름만 보인다");
    }
}
