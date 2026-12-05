package com.bifos.assistant.memory.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
    }
}
