package com.bifos.assistant.runtime.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PersonalDataPatternsTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "연락처 dad.kim@example.com 로 바꿈",
        "010-1234-5678",
        "01012345678",
        "+82 10-1234-5678",
        "02-123-4567",
        "900101-1234567",
        "9001011234568",
        "4111-1111-1111-1111",
        "4111111111111111",
        "3782-822463-10005",
        "110-123-456789",
        "110 123 456789"})
    @DisplayName("이메일, 전화번호, 주민등록번호, 카드 번호, 계좌번호 형식을 찾는다")
    void findsPersonalData(String text) {
        assertThat(PersonalDataPatterns.found(text)).isTrue();
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "12,800원",
        "2026-12-05",
        "2026-12-05 14:30",
        "주문 번호 20261205123456",
        "주문 번호 9001011234567",
        "바코드 8801234567893",
        "4111111111111112",
        "번호 9901012345678901",
        "붙여 쓴 계좌 110123456789",
        "LinkedIn 헤드라인"})
    @DisplayName("금액, 날짜, 긴 주문 번호, 바코드, Luhn 이 틀린 숫자, 더 긴 숫자 안의 일부는 찾지 않는다. 붙여 쓴 계좌번호는 바코드와 구분할 수 없어 형식으로 잡지 않는다")
    void ignoresAmountsDatesAndLongNumbers(String text) {
        assertThat(PersonalDataPatterns.found(text)).isFalse();
    }


    @Test
    @DisplayName("연도 네 개를 늘어놓은 글은 Luhn 이 우연히 맞아도 글 칸에서 카드 번호로 가리지 않고, 진짜 카드 번호는 가린다")
    void keepsYearLists() {
        for (String years : new String[] {"2017 2018 2019 2020", "2017-2018 2019-2020", "2019-2020 2021-2022"}) {
            assertThat(PersonalDataPatterns.maskFieldText(years)).isEqualTo(years);
        }
        assertThat(PersonalDataPatterns.maskFieldText("4111 1111 1111 1111")).isEqualTo(PersonalDataPatterns.HIDDEN);
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "9001011234568", "2103043123457", "9203042123459", "9502145123457", "2103044123457", "8801234567890", "8801234567891"})
    @DisplayName("글 칸에서는 붙여 쓴 주민등록번호와 외국인등록번호 모양을 검증 숫자가 틀려도 가린다")
    void masksResidentShapeInFieldText(String number) {
        assertThat(PersonalDataPatterns.maskFieldText("2021 " + number + " 뒤")).isEqualTo("2021 [가림] 뒤");
    }


    @ParameterizedTest
    @ValueSource(strings = {"8801234567893", "8801062267897"})
    @DisplayName("글 칸에서 880 으로 시작하고 EAN-13 검증 숫자가 맞는 상품 바코드는 그대로 읽는다")
    void keepsBarcodesInFieldText(String barcode) {
        assertThat(PersonalDataPatterns.maskFieldText(barcode + " 상품")).isEqualTo(barcode + " 상품");
    }


    @Test
    @DisplayName("글 칸의 기준은 다른 글의 가림을 바꾸지 않는다. 검증 숫자가 틀린 주문 번호는 남기고, Luhn 이 맞는 연도 넷은 가린다")
    void keepsOtherMaskingUnchanged() {
        assertThat(PersonalDataPatterns.mask("주문 번호 9001011234567")).isEqualTo("주문 번호 9001011234567");
        assertThat(PersonalDataPatterns.mask("2017 2018 2019 2020")).isEqualTo(PersonalDataPatterns.HIDDEN);
    }


    @Test
    @DisplayName("걸린 부분만 가리고 나머지 글은 그대로 둔다")
    void masksOnlyMatchedParts() {
        assertThat(PersonalDataPatterns.mask("dad.kim@example.com 에 12,800원 영수증을 보냈어요"))
            .isEqualTo("[가림] 에 12,800원 영수증을 보냈어요");
        assertThat(PersonalDataPatterns.mask("010-1234-5678 로 연락")).isEqualTo("[가림] 로 연락");
        assertThat(PersonalDataPatterns.mask(null)).isNull();
    }
}
