package com.bifos.assistant.browser.simpleauth.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 화면 글에서 본인 정보를 가리는 것을 본다. 값은 모두 지어낸 것이다. */
@DisplayName("화면 글의 본인 정보 가리기")
class HeldIdentityTest {

    private static final String MASK = "[입력한 값]";

    private final HeldIdentity held = HeldIdentity.of(SimpleAuthsTest.values("name", "홍길동", "birth", "19900101", "rrn_back", "1234567", "phone", "01098765432"));


    @ParameterizedTest(name = "{0}")
    @DisplayName("사이트가 공백과 구분 기호, 년월일을 끼워 다르게 적은 값도 가린다")
    @ValueSource(strings = {"19900101", "900101", "1990-01-01", "1990. 01. 01", "1990년 1월 1", "1990 년 01 월 01", "90.01.01", "90.1.1", "90/1/1", "01/01/1990", "１９９０.０１.０１",
        "01098765432", "010-9876-5432", "010 9876 5432", "010.9876.5432", "(010) 9876-5432", "010 - 9876 - 5432", "9876 5432", "5432", "０１０ ９８７６ ５４３２", "1234567", "123-4567", "홍길동",
        "홍 길 동", "홍　길동"})
    void masksOtherShapes(String written) {
        String shown = held.shown("안내 " + written + " 님");

        assertThat(shown.replace(MASK, "").replaceAll("[\\s()님안내]", "")).isEmpty();
        assertThat(held.in("안내 " + written + " 님")).isTrue();
    }


    @ParameterizedTest(name = "{index}")
    @DisplayName("보이지 않는 폭 없는 문자가 끼었거나, 출생 연도 뒤에 생을 붙이거나 한자로 적은 값도 가린다")
    @ValueSource(strings = {"010\u200B9876\u200B5432", "010\u2060-9876-\u20605432", "홍\u200B길\u200D동", "1\u200B990\uFEFF0101", "123\u00AD4567", "1990\u200B.01\u200B.01",
        "1990년생 1월 1", "90년생 01월 01", "1990年1月1", "1990年 01月 01", "90年1月1"})
    void masksHiddenAndHanjaMarks(String written) {
        assertThat(held.shown("안내 " + written + " 님")).isEqualTo("안내 " + MASK + " 님");
        assertThat(held.in("안내 " + written + " 님")).isTrue();
    }


    @ParameterizedTest(name = "{0}")
    @DisplayName("여섯 자리로 넣은 생년월일도 사이트가 연도를 네 자리로 되보이거나 년월일로 적으면 가린다")
    @ValueSource(strings = {"900101", "90.01.01", "90년 1월 1", "1990-01-01", "19900101", "1990년 1월 1"})
    void masksShortBirth(String written) {
        HeldIdentity shortBirth = HeldIdentity.of(SimpleAuthsTest.values("birth", "900101"));

        assertThat(shortBirth.shown("안내 " + written + " 님")).isEqualTo("안내 " + MASK + " 님");
        assertThat(shortBirth.shown("2026년 12월 26일")).isEqualTo("2026년 12월 26일");
    }


    @Test
    @DisplayName("생년월일에 휴대폰 번호와 나라 번호가 붙은 글도 값의 숫자를 남기지 않는다")
    void masksJoinedValues() {
        assertThat(held.shown("홍길동(900101-1234567) +82 10-9876-5432")).doesNotContain("홍길동", "900101", "1234567", "9876", "5432");
    }


    @Test
    @DisplayName("본인 정보가 아닌 날짜와 번호, 남은 시간은 그대로 둔다")
    void keepsOtherText() {
        String text = "필수항목 동의 하여야 합니다. 남은 시간 02:59, 고객센터 1588-0000, 2026년 12월 26일, 2026年12月26日, 1988년생 5월 3일";

        assertThat(held.shown(text)).isEqualTo(text);
        assertThat(held.in(text)).isFalse();
        assertThat(HeldIdentity.NONE.shown(text)).isEqualTo(text);
    }


    @ParameterizedTest(name = "{0}")
    @DisplayName("브라우저 서비스가 길이 때문에 끊은 글은 끝에 걸린 값의 앞부분도 가린다")
    @ValueSource(strings = {"010 9876 5", "010 98", "1990년 1월", "1990년 1", "90.01.0", "123 45", "홍길"})
    void masksValueCutAtEnd(String cut) {
        assertThat(held.shown("가".repeat(100) + " " + cut)).isEqualTo("가".repeat(100) + " " + MASK);
        assertThat(held.shown("짧은 글 홍길")).as("끊기지 않은 짧은 글은 그대로 둔다").isEqualTo("짧은 글 홍길");
    }


    @Test
    @DisplayName("먼저 가린 뒤 200자에서 자르고, 값은 문자열 표현에 나오지 않는다")
    void cutsAfterMasking() {
        String shown = held.shown("가".repeat(195) + "010 9876 5432 뒤의 글");

        assertThat(shown).hasSize(200).doesNotContain("0", "9876");
        assertThat(held.toString()).doesNotContain("홍길동", "9876");
    }
}
