package com.bifos.assistant.hermes.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConnectorScheduledWriteTest {

    @Test
    @DisplayName("링크는 형식이 맞는 번호로만 만들고, 주소의 뜻을 바꿀 글자가 있거나 모양을 선언하지 않았으면 만들지 않는다")
    void linksOnlyPlainIds() {
        var linked = new ConnectorScheduledWrite("range", null, null, "book_id", "https://books.example.com/d/{target}/edit");

        assertThat(linked.linkTo("made-up_1")).isEqualTo("https://books.example.com/d/made-up_1/edit");
        for (String id : new String[] {"..", "a/b", "a?b", "a#b", "a@b", "a:b", "a b", "", null}) {
            assertThat(linked.linkTo(id)).as(id).isNull();
        }
        assertThat(new ConnectorScheduledWrite("range", null, null, "book_id", null).linkTo("made-up_1")).isNull();
    }
}
