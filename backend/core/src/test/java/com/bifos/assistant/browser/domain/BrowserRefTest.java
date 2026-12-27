package com.bifos.assistant.browser.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrowserRefTest {

    @Test
    @DisplayName("번호는 비울 수 없고 로그 글에 나오지 않으며, 저장한 칸은 그대로 읽고 빈 칸은 비어 있다")
    void hidesValueAndRoundTrips() {
        BrowserRef browser = new BrowserRef("container-a");
        BrowserRefConverter converter = new BrowserRefConverter();

        assertThatThrownBy(() -> new BrowserRef(null)).isInstanceOf(NullPointerException.class);
        assertThat("켬 " + browser).doesNotContain("container-a");
        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(browser))).isEqualTo(browser);
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isNull();
    }
}
