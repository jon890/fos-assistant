package com.bifos.assistant.chat.photo.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 답에 모델이 적은 사진 주소만 받는다(docs/features/chat/result-photo/spec.md). */
class AnswerPhotoServiceWrittenTest {
    private static final String ANSWER = """
        세 가지 찾았어요.

        <result title="무선 청소기 후보">
        <item image="https://img.example.com/a.jpg?w=1&amp;h=2" value="199,000원" href="https://shop.example.com/a">청소기 A</item>
        <item value="149,000원">청소기 B</item>
        </result>

        ```
        <result title="코드 블록 안">
        <item image="https://img.example.com/code.jpg">보이지 않는 항목</item>
        </result>
        ```
        """;


    @Test
    @DisplayName("사진 칸이 있는 항목의 주소는 속성 이스케이프를 푼 글자 그대로 같을 때만 그 답에 있는 주소다")
    void findsWrittenImage() {
        assertThat(AnswerPhotoService.written(ANSWER, "https://img.example.com/a.jpg?w=1&h=2")).isTrue();
        assertThat(AnswerPhotoService.written(ANSWER, "https://img.example.com/a.jpg?w=1&amp;h=2")).isFalse();
    }


    @Test
    @DisplayName("사진 칸이 없는 결과, 코드 블록 안의 블록, 링크 칸, 답에 없는 주소는 받지 않는다")
    void ignoresOtherAddresses() {
        assertThat(AnswerPhotoService.written(ANSWER, "https://img.example.com/code.jpg")).isFalse();
        assertThat(AnswerPhotoService.written(ANSWER, "https://shop.example.com/a")).isFalse();
        assertThat(AnswerPhotoService.written(ANSWER, "https://evil.example.com/x.png")).isFalse();
        assertThat(AnswerPhotoService.written("사진 없는 답", "https://img.example.com/a.jpg")).isFalse();
    }


    @Test
    @DisplayName("한글이 든 사진 주소는 UTF-8 퍼센트 인코딩으로 받고, https 가 아닌 주소는 받지 못한 사진으로 거절한다")
    void encodesNonAsciiAddress() {
        assertThat(AnswerPhotoService.httpsUri("https://img.example.com/상품/a.jpg").toASCIIString())
            .isEqualTo("https://img.example.com/%EC%83%81%ED%92%88/a.jpg");
        assertThatThrownBy(() -> AnswerPhotoService.httpsUri("http://img.example.com/a.jpg"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ANSWER_PHOTO_UNAVAILABLE));
    }
}
