package com.bifos.assistant.connector.connection.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 예약에 저장한 번호와 도구가 낸 번호를 견준다. */
class TargetArgumentTest {

    private static final String SAVED = "sheet-made-up-1";


    @Test
    @DisplayName("번호가 글자 그대로 같을 때만 참이고 다른 인자는 보지 않는다")
    void sameNumberOnly() {
        assertThat(TargetArgument.matches("{\"bookId\":\"sheet-made-up-1\",\"range\":\"다른 탭!A1\"}", "bookId", SAVED)).isTrue();
        assertThat(TargetArgument.matches("{\"bookId\":\"sheet-made-up-1\"}", "bookId", null)).as("정한 곳이 없다").isFalse();
        assertThat(TargetArgument.matches(null, "bookId", SAVED)).isFalse();
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "{\"bookId\":\"sheet-made-up-2\"}",
        "{\"bookId\":\"SHEET-made-up-1\"}",
        "{\"bookId\":\" sheet-made-up-1\"}",
        "{\"bookId\":[\"sheet-made-up-1\"]}",
        "{\"bookId\":null}",
        "{}",
        "[]",
        "\"sheet-made-up-1\"",
        "",
        "{",
        "{\"book_id\":\"sheet-made-up-1\"}",
        "{\"bookId\":\"sheet-made-up-1\",\"book_id\":\"sheet-made-up-2\"}",
        "{\"bookId\":\"sheet-made-up-1\",\"bookId\":\"sheet-made-up-2\"}"
    })
    @DisplayName("다른 번호, 다른 모양, 어느 값을 쓸지 알 수 없는 인자는 거짓이다")
    void otherShapesAreRefused(String args) {
        assertThat(TargetArgument.matches(args, "bookId", SAVED)).isFalse();
    }
}
