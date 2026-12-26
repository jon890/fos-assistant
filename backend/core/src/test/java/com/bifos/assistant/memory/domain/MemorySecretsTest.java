package com.bifos.assistant.memory.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 요청해도 기억하지 않는 비밀값의 모양을 확인한다(docs/features/memory/memory-capture-rules/spec.md 의 REQ4, DECISION43). */
class MemorySecretsTest {

    @ParameterizedTest(name = "「{0}」 는 비밀값이다")
    @ValueSource(strings = {
        "주민등록번호는 900101-1234567 이다",
        "외국인등록번호 9001015234567",
        "운전면허 11-22-333333-44",
        "여권번호 M12345678 로 예약했다",
        "카드 4111 1111 1111 1111 로 결제",
        "카드번호 4111-1111-1111-1111",
        "국민은행 계좌 123456-78-901234",
        "통장 번호는 3333-01-2345678",
        "비밀번호는 abcd1234",
        "비번: qwer!234",
        "password = hunter22",
        "PIN 은 1234",
        "핀번호는 0000",
        "암호는 s3cret!",
        "비밀번호 abcd1234",
        "비밀번호가 abcd1234",
        "비밀번호를 abcd1234로 바꿨어",
        "PIN 1234",
        "password is hunter22",
        "내 핀 1234",
        "주민번호 900101 1234567",
        "주민번호 900101.1234567",
        "카드 4111.1111.1111.1111",
        "카드 4111 - 1111 - 1111 - 1111",
        "카드 ４１１１ １１１１ １１１１ １１１１",
        "국민은행 계좌 123456 78 901234",
        "카드 4111-1111-1111-1111\n2027년 갱신",
        "주민번호 900101-1234567 2027",
        "국민은행 계좌 123456-78-901234 2027년 개설",
        "카드 4111  1111  1111  1111",
        "주민번호 900101  1234567",
        "은행 계좌 123456  78  901234"})
    @DisplayName("비밀값 모양을 찾는다")
    void detectsSecrets(String text) {
        assertThat(MemorySecrets.present(text)).isTrue();
    }


    @ParameterizedTest(name = "「{0}」 는 비밀값이 아니다")
    @ValueSource(strings = {
        "전화번호는 010-1234-5678 이다",
        "집 주소는 서울시 강남구 테헤란로 123, 101동 1004호",
        "회원번호 1234567890",
        "암호화폐 투자 중",
        "메일은 암호화해서 보낸다",
        "카드 번호를 바꿨어",
        "비밀번호는 바꿨어",
        "주거래 은행은 국민은행이다",
        "생일은 1990년 1월 1일",
        "카드 4111 1111 1111 1112",
        "비밀번호를 바꿨다",
        "핀란드 여행은 2027년",
        "password manager 를 쓴다",
        "회의는 2026.12.04 10:30",
        "엄마 010 1234 5678, 아빠 010-9876-5432",
        "은행 연락처 010-1234-5678",
        "국민은행 고객센터 1588-9999",
        "은행 연락처 010-1234-5678 내일 전화",
        "은행 연락처 010  1234  5678",
        "점수 90 85 77 66 54 43 32 21 10 99 88 76"})
    @DisplayName("전화번호, 주소, 회원번호, 숫자 없는 글은 비밀값이 아니다")
    void ignoresNonSecrets(String text) {
        assertThat(MemorySecrets.present(text)).isFalse();
    }


    @ParameterizedTest(name = "「{0}」 는 계좌번호가 아니다")
    @ValueSource(strings = {
        "우체국 2026-12-26 10:30 방문",
        "우체국 2026.12.26 10:30:15 접수",
        "우체국 2026. 12. 26. 19:05 접수",
        "우체국 방문 2026. 1. 5 14:00",
        "우체국 2026-12-26 3000원",
        "우체국 2026.12.26 19,000원",
        "우체국 2026-12-26 2026-12-28 휴무",
        "우체국 2026-12-26 - 2026-12-28 휴무",
        "우체국 2026-12-26 10:30 - 2026-12-27 11:00 보관",
        "우체국 2026-12-26 10:30:15 - 2026-12-27 11:00:20 보관",
        "우체국 2026-12-26 10:30:15 3000원",
        "은행 2026-12-26 10:30 상담",
        "우체국 ２０２６-１２-２６ １０:３０ 방문"})
    @DisplayName("은행 이름 가까이에 날짜와 시각, 짧은 금액만 있으면 계좌번호로 막지 않는다")
    void ignoresDatesNearBankName(String text) {
        assertThat(MemorySecrets.present(text)).isFalse();
        assertThat(MemorySecrets.redact(text)).doesNotContain(MemorySecrets.REDACTED);
    }


    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({
        "국민은행, 123456-78-901234",
        "신한은행, 110-123-456789",
        "우리은행, 1002-345-678901",
        "하나은행, 123-456789-01234",
        "농협, 301-1234-5678-91",
        "기업은행, 123-456789-01-234",
        "우체국, 123456-78-901234",
        "새마을금고, 1234-5678-9012-3",
        "카카오뱅크, 3333-01-2345678",
        "토스뱅크, 1000-1234-5678",
        "케이뱅크, 100-123-456789",
        "부산은행, 123-4567-8901-23",
        "대구은행, 123-45-678901-2",
        "제주은행, 12-34-567890"})
    @DisplayName("은행마다 흔한 자릿수의 계좌번호는 하이픈, 공백, 붙여 쓴 꼴 모두 막고, 앞뒤에 날짜와 시각이 있어도 막는다")
    void detectsAccountsOfEachBank(String bank, String account) {
        for (String number : List.of(account, account.replace('-', ' '), account.replace("-", ""))) {
            for (String text : List.of(bank + " " + number, bank + " 2026-12-26 " + number, bank + " 2026-12-26 10:30 " + number,
                bank + " 계좌 개설 2026-12-26 10:30 " + number, bank + " " + number + " 2026-12-26 10:30")) {
                assertThat(MemorySecrets.present(text)).as(text).isTrue();
                assertThat(MemorySecrets.redact(text)).as(text).contains(MemorySecrets.REDACTED).doesNotContain(number);
            }
        }
    }


    @ParameterizedTest(name = "「{0}」 는 날짜와 시각 밖에 계좌번호가 있어 막는다")
    @ValueSource(strings = {
        "국민은행 2026-12-26 10:30에 123456-78-901234",
        "국민은행 2026-12-26 10:30, 123456-78-901234",
        "국민은행 2026-12-26 10:30 개설 123456-78-901234",
        "국민은행 2026.12.26 10:30:15(123456 78 901234)",
        "국민은행 2026. 12. 26. 10:30 창구에서 새로 만들고 받아 온 번호는 12345678901234",
        "국민은행 2026-12-26 - 2026-12-28 사이에 개설, 123456-78-901234",
        "123456-78-901234 국민은행 2026-12-26 10:30",
        "토스뱅크 2026-12-26 10:02 1000-1234-5678",
        "신한은행 2026-12-26 10:30에 110-02-1234567",
        "은행 2026-12-26 10:30:12 34 901234",
        "은행 2026-12-26 10:30:15 010-1234-5678 901234"})
    @DisplayName("은행 이름 가까이에 날짜와 시각이 있고 글 어디든 계좌번호가 남으면 잇는 글자와 순서에 관계없이 막고 번호를 지운다")
    void detectsAccountsApartFromDates(String text) {
        assertThat(MemorySecrets.present(text)).isTrue();
        assertThat(MemorySecrets.redact(text)).contains(MemorySecrets.REDACTED).doesNotContain("901234", "1234567", "1234-5678");
    }


    @ParameterizedTest(name = "「{0}」 는 계좌번호가 아니다")
    @ValueSource(strings = {
        "우체국 2026-12-26 10:30 방문, 문의 010-1234-5678",
        "우체국 2026-12-26 10:30:15 010-1234-5678",
        "우체국 2026-12-26 10:30:15 02 123 4567 방문",
        "우체국 2026-12-26 10:30:15 02-123-4567 010-1234-5678",
        "우체국 2026-12-26 10:30 02-123-4567 010-1234-5678"})
    @DisplayName("은행 이름 가까이의 날짜와 시각 밖에 전화번호만 있으면 막지 않는다")
    void ignoresPhonesApartFromDates(String text) {
        assertThat(MemorySecrets.present(text)).isFalse();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "국민은행 123456-78-901234 2026-12-26 10:30 개설, 도서관 회원번호 1234567890",
        "우체국 2026-12-26 10:30 123456-78-901234, 회원번호 1234567890",
        "국민은행 123456-78-901234 개설 2026-12-26 10:30, 회원번호 1234567890",
        "국민은행 2026-12-26 10:30에 123456-78-901234, 회원번호 1234567890",
        "국민은행 123456-78-901234, 회원번호 1234567890\n123456-78-901234"})
    @DisplayName("계좌번호를 지운 글은 다시 비밀값으로 걸리지 않고, 떨어진 회원번호는 남는다")
    void redactedTextIsNoLongerSecret(String text) {
        String redacted = MemorySecrets.redact(text);
        assertThat(redacted).contains(MemorySecrets.REDACTED, "회원번호 1234567890").doesNotContain("901234");
        assertThat(MemorySecrets.present(redacted)).isFalse();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "국민은행 123456-78-901234, 110-123-456789",
        "국민은행 123456-78-901234, 계좌번호 110-123-456789",
        "국민은행 123456-78-901234, 이체번호 110-123-456789",
        "국민은행 123456-78-901234 개설하고 한참 뒤에 다른 곳에서 새로 만든 것은 110-123-456789",
        "우체국 2026-12-26 10:30:15 010-1234-5678 - 2026-12-28 09:00:10 123456-78-901234",
        "국민은행 2026-12-26 10:30에 123456-78-901234, 110-123-456789"})
    @DisplayName("나란히 쓴 두 번째 계좌번호도 지운다")
    void redactsSecondAccount(String text) {
        String redacted = MemorySecrets.redact(text);
        assertThat(redacted).doesNotContain("901234", "456789");
        assertThat(MemorySecrets.present(redacted)).isFalse();
    }


    @Test
    @DisplayName("제목의 은행과 날짜, 본문의 계좌번호를 이어야 걸리면 줄을 통째로 지우라고 빈 목록을 낸다")
    void givesUpWhenUnknownNumberIsInAnotherField() {
        assertThat(MemorySecrets.redactFields("카카오뱅크 2026. 09. 04 10:30 - 2026-12-28 자동이체 등록", "2026-08-21 10:30 - 2026-12-28, 41439779664264 메모", null))
            .isEmpty();
        assertThat(MemorySecrets.redactFields("국민은행 2026-12-20 10:30 상담", "고객번호 1234567890\n123456-78-901234 메모", null)).isEmpty();
        assertThat(MemorySecrets.redactFields("국민은행 2026-12-20 10:30 상담", "고객번호 1234567890-123456-78-901234 메모", null)).isEmpty();
        assertThat(MemorySecrets.redactFields("비밀번호", "abcd1234!", "우체국 2026-12-26 10:30")).isEmpty();
    }


    @Test
    @DisplayName("다른 칸에 전화번호나 회원번호만 있으면 의심한 날짜만 지우고 나머지 칸을 남긴다")
    void keepsNamedNumberInAnotherField() {
        assertThat(MemorySecrets.redactFields("우체국 2026-12-26 10:30 방문", "회원번호 1234567890, 문의 010-1234-5678", null))
            .containsExactly("우체국 [지움] 방문", "회원번호 1234567890, 문의 010-1234-5678", null);
        assertThat(MemorySecrets.redactFields("우체국 2026-12-26", "등기번호 1234567890 메모", null))
            .containsExactly("우체국 [지움]", "등기번호 1234567890 메모", null);
        assertThat(MemorySecrets.redactFields("우체국 방문", "2026-12-26 10:30 접수, 회원번호 1234567890", null))
            .containsExactly("우체국 방문", "[지움] 접수, 회원번호 1234567890", null);
        assertThat(MemorySecrets.redactFields("국민은행 123456-78-901234", "주문번호 2361-4729-7552-58 배송 메모", null))
            .containsExactly("국민은행 [지움]", "주문번호 2361-4729-7552-58 배송 메모", null);
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"회원번호 1234567890 1588-9999", "회원번호 1234567890 35000원", "회원번호 1234567890 2026년 가입",
        "회원번호 1234 5678 9012 12월 만료", "회원번호 1234 5678 9012 27000원"})
    @DisplayName("회원번호 뒤에 대표전화나 금액, 연도가 이어져도 기억을 남긴다")
    void keepsNamedNumberBeforeShortNumber(String content) {
        assertThat(MemorySecrets.redactFields("우체국 2026-12-26 10:30 방문", content, null)).containsExactly("우체국 [지움] 방문", content, null);
    }


    @Test
    @DisplayName("공백으로 네 자리씩 나눠 쓴 회원번호가 다른 칸에 있으면 통째로 남긴다")
    void keepsNamedNumberSplitBySpaces() {
        assertThat(MemorySecrets.redactFields("우체국 2026-12-26 10:30 방문", "회원번호 1234 5678 9012 3456", null))
            .containsExactly("우체국 [지움] 방문", "회원번호 1234 5678 9012 3456", null);
        assertThat(MemorySecrets.redactFields("우체국 2026-12-26 10:30 방문", "회원번호 1234 1101-23-456789", null)).isEmpty();
        assertThat(MemorySecrets.redactFields("우체국 2026-12-26 10:30 방문", "회원번호 1234 1101 23 456789", null)).isEmpty();
        assertThat(MemorySecrets.redactFields("우체국 2026-12-26 10:30 방문", "회원번호 1234 1101 2345 67", null)).isEmpty();
        assertThat(MemorySecrets.redactFields("우체국 2026-12-26 10:30 방문", "회원번호 1234\n1101 2345 6789", null)).isEmpty();
        assertThat(MemorySecrets.redact("농협 주문번호 4545 8147 7708 - 2020.02.07 09:49, 041898138544")).doesNotContain("041898138544");
    }


    @Test
    @DisplayName("제목의 은행 이름과 본문의 날짜를 이어야 걸리면 본문의 날짜만 지우고 회원번호를 남긴다")
    void keepsNamedNumberWhenBankIsInTitle() {
        assertThat(MemorySecrets.redactFields("우체국 방문", "2026-12-26 10:30 접수, 회원번호 1234567890", null))
            .containsExactly("우체국 방문", "[지움] 접수, 회원번호 1234567890", null);
        assertThat(MemorySecrets.redactFields("우체국 방문", "2026-12-26 10:30 접수, 1234567890", null)).isEmpty();
    }


    @Test
    @DisplayName("회원번호 옆이나 다른 칸에 모르는 번호가 있으면 회원번호를 남기려고 그 번호를 살려 두지 않는다")
    void givesUpWhenUnknownNumberIsNextToNamedNumber() {
        assertThat(MemorySecrets.redactFields("123456-78-901234", "우체국 2026-12-26 10:30, 회원번호 1234567890", null)).isEmpty();
        assertThat(MemorySecrets.redactFields("우체국 2026-12-26 10:30, 회원번호 1234567890", "12345678901234", null)).isEmpty();
        assertThat(MemorySecrets.redact("우체국 2026-12-26 10:30, 회원번호 1234567890 123456789012")).doesNotContain("123456789012");
    }


    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource(delimiter = '|', value = {
        "국민은행 123456-78-901234 개설 2026-12-26 10:30, 회원번호 1234567890|국민은행 [지움] 개설 [지움], 회원번호 1234567890",
        "우체국 2026-12-26 10:30, 회원번호 1234567890|우체국 [지움], 회원번호 1234567890",
        "우체국 2026-12-26 10:30, 주문번호 1234567890 - 2026-12-28 15:03|우체국 [지움], 주문번호 1234567890 - 2026-12-28 15:03",
        "우체국 2026-12-26 10:30, 이체번호 110-123-456789, 회원번호 1234567890|우체국 [지움], 이체번호 [지움], 회원번호 1234567890"})
    @DisplayName("날짜 때문에 계좌로 의심한 글은 날짜와 모르는 번호만 지우고 회원번호를 남긴다")
    void keepsNamedNumberWhenOnlyDateIsSuspected(String text, String redacted) {
        assertThat(MemorySecrets.redact(text)).isEqualTo(redacted);
        assertThat(MemorySecrets.present(redacted)).isFalse();
    }


    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
        "우체국 2026-12-26 10:30 123456-78-901234, 우체국 2026-12-26 10:30 [지움]",
        "우체국 123456-78-901234 2026-12-26 10:30, 우체국 [지움] 2026-12-26 10:30",
        "카드 2026-12-26 10:30 4111 1111 1111 1111, 카드 2026-12-26 10:30 [지움]",
        "카드 4111 1111 1113 2026-12-26, 카드 [지움]"})
    @DisplayName("비밀 번호를 지울 때 앞뒤에 붙은 날짜와 시각은 남기고, 날짜의 연도까지 카드 번호로 읽히면 통째로 지운다")
    void keepsDatesNextToRedactedNumber(String text, String redacted) {
        assertThat(MemorySecrets.redact(text)).isEqualTo(redacted);
        assertThat(MemorySecrets.present(redacted)).isFalse();
    }


    @ParameterizedTest(name = "「{0}」 는 날짜인지 확실하지 않아 막는다")
    @ValueSource(strings = {
        "우체국 202612261030",
        "우체국 20261226 1030",
        "우체국 2026 12 26 1030",
        "우체국 2026-12-26-1030",
        "우체국 1030-2026-12-26",
        "우체국 2026-13-26 1030",
        "우체국 2026-12-32 1030",
        "우체국 2026-02-30 1030",
        "우체국 2126-12-26 1030",
        "우체국 2026-12.26 1030",
        "우체국 2026-12-2612",
        "우체국 2026-12-26 1234567890"})
    @DisplayName("날짜인지 확실하지 않은 숫자열은 은행 이름 가까이에서 지금처럼 막는다")
    void keepsBlockingUncertainDates(String text) {
        assertThat(MemorySecrets.present(text)).isTrue();
    }


    @Test
    @DisplayName("제목에 종류를 쓰고 본문에 값을 쓴 것도 비밀값이다")
    void detectsAcrossFields() {
        assertThat(MemorySecrets.present("비밀번호", "abcd1234")).isTrue();
        assertThat(MemorySecrets.present("은행 계좌", "123456-78-901234")).isTrue();
        assertThat(MemorySecrets.present("도서관 회원번호", "1234567890")).isFalse();
    }


    @Test
    @DisplayName("허용 길이 안의 긴 숫자열도 스택을 다 쓰지 않고 판정한다")
    void longNumberRun() {
        assertThat(MemorySecrets.present("숫자 " + "1".repeat(11_990))).isFalse();
        assertThat(MemorySecrets.present("숫자 " + "1 ".repeat(5_990))).isFalse();
        assertThat(MemorySecrets.present("우체국 " + "2026-12-26 10:30 ".repeat(700))).isFalse();
    }
}
