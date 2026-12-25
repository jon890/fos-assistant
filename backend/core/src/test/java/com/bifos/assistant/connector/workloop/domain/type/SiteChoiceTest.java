package com.bifos.assistant.connector.workloop.domain.type;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("사이트 변경 카드의 답")
class SiteChoiceTest {

    @Test
    @DisplayName("두 답만 읽고 없는 답, 소문자, 모르는 답은 예외 없이 빈 값이다")
    void readsKnownAnswersOnly() {
        assertThat(SiteChoice.of("KEEP")).contains(SiteChoice.KEEP);
        assertThat(SiteChoice.of("SWITCH")).contains(SiteChoice.SWITCH);
        assertThat(SiteChoice.of(null)).isEmpty();
        assertThat(SiteChoice.of("keep")).isEmpty();
        assertThat(SiteChoice.of("LATER")).isEmpty();
    }
}
