package com.bifos.assistant.shared.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HiddenCharactersTest {

    @Test
    @DisplayName("태그 문자, 이체자 선택자, 글 방향을 바꾸는 문자, 폭이 없는 빈칸, 채움 문자는 보이지 않는 문자로 본다")
    void findsHidden() {
        for (int point : List.of(0xE0041, 0xE0101, 0xFE00, 0xFE0F, 0x180B, 0x180F, 0x202E, 0x200B, 0x200D, 0x2029, 0x034F, 0x115F, 0x1160, 0x2800, 0x3164, 0xFFA0, 0x07)) {
            assertThat(HiddenCharacters.in("명세서를" + Character.toString(point) + "정리해 줘")).as(Integer.toHexString(point)).isTrue();
        }
    }


    @Test
    @DisplayName("줄바꿈과 탭, 한글과 자모로 나뉜 한글, 피부색과 가족 이모지는 보이는 글로 본다")
    void acceptsVisible() {
        for (String text : List.of("명세서를\n\t정리해 줘", "\u1112\u1161\u11AB글", "👍🏽 좋아", "👨\u200D👩\u200D👧", "❤\uFE0F\u200D🔥", "1\uFE0F\u20E3 번")) {
            assertThat(HiddenCharacters.in(text)).as(text).isFalse();
        }
    }


    @Test
    @DisplayName("이모지 뒤라도 모양을 정하는 문자를 거듭 붙이거나 잇는 문자로 끝나면 보이지 않는 문자로 본다")
    void rejectsRepeatedSelectors() {
        assertThat(HiddenCharacters.in("❤\uFE0F\uFE0E\uFE0F")).isTrue();
        assertThat(HiddenCharacters.in("👨\u200D\u200D👩")).isTrue();
        assertThat(HiddenCharacters.in("👨\u200D")).isTrue();
    }


    @Test
    @DisplayName("숫자와 #, * 옆의 잇는 문자와 모양을 정하는 문자는 네모 숫자를 만들 때가 아니면 보이지 않는 문자로 본다")
    void rejectsBesideDigits() {
        for (String text : List.of("1\u200D2", "3\uFE0F", "3\uFE0E 만원", "#\uFE0F1", "1\uFE0F\u200D2", "👨\u200D1")) {
            assertThat(HiddenCharacters.in(text)).as(text).isTrue();
        }
    }
}
