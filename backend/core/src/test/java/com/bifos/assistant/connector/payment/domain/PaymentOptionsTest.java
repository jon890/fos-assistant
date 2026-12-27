package com.bifos.assistant.connector.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PaymentOptionsTest {

    @ParameterizedTest(name = "{0} 과 {1}")
    @CsvSource(delimiter = '|', value = {"C열 4번|C4", "C열 04번|C-4", "좌석: C열 4번|c열4번", "가열 4번|가4", "2층 C열 4번|2층 C4", "A구역 1열 2번|A 1 2", "색상: 검 정|검정", "흰색 95|흰색95"})
    @DisplayName("이름표, 띄어쓰기, 좌석 번호의 단위와 앞의 0 만 다르면 분명히 같은 옵션이다")
    void same(String one, String other) {
        assertThat(PaymentOptions.same(List.of(one), List.of(other))).isTrue();
        assertThat(PaymentOptions.maybeSame(List.of(one), List.of(other))).isTrue();
    }


    @ParameterizedTest(name = "{0} 과 {1}")
    @CsvSource(delimiter = '|', value = {"1열 12번|11열 2번", "1층 1열 2번|11열 2번", "1층 5열 3번|15열 3번", "A구역 1열 2번|A열 12번", "2열 3번|23번", "C열 1번|C열 12번", "가열 1번|가열 11번",
        "블루 1번|블루 12번", "C1|C12", "1열 1번|1열 2번", "C열 4번|D열 4번", "흰색 95|검정 95", "L|XL", "100ml|1000ml", "검정 L|흰색 L"})
    @DisplayName("자리의 줄이나 번호, 색이나 크기가 다르면 분명히 다른 옵션이다")
    void different(String one, String other) {
        assertThat(PaymentOptions.same(List.of(one), List.of(other))).isFalse();
        assertThat(PaymentOptions.maybeSame(List.of(one), List.of(other))).isFalse();
        assertThat(PaymentOptions.maybeSame(List.of(other), List.of(one))).isFalse();
    }


    @ParameterizedTest(name = "{0} 과 {1}")
    @CsvSource(delimiter = '|', value = {"C열 4,5번|C4·C5", "4번 C열|C4", "1열 2번|2열 1번", "C열 4번|2층 C열 4번", "검정|검정색", "검정|검정/L", "M|M(95)", "검정|검정 (+2,000원)", "흰색 오버핏|흰색/오버핏"})
    @DisplayName("여러 자리, 뒤바뀐 차례, 일부만 보인 옵션은 같다고도 다르다고도 하지 않는다")
    void unclear(String one, String other) {
        assertThat(PaymentOptions.same(List.of(one), List.of(other))).isFalse();
        assertThat(PaymentOptions.maybeSame(List.of(one), List.of(other))).isTrue();
        assertThat(PaymentOptions.maybeSame(List.of(other), List.of(one))).isTrue();
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource({"''", "' / '"})
    @DisplayName("보이지 않는 옵션은 다르다고 하지 않는다")
    void hidden(String blank) {
        assertThat(PaymentOptions.shown(List.of(blank))).isFalse();
        assertThat(PaymentOptions.maybeSame(List.of("검정"), List.of(blank))).isTrue();
        assertThat(PaymentOptions.maybeSame(null, List.of("검정"))).isTrue();
    }
}
