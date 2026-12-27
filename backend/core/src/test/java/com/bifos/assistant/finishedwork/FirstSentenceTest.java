package com.bifos.assistant.finishedwork;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.finishedwork.domain.FirstSentence;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FirstSentenceTest {

    @Test
    @DisplayName("마침표, 물음표, 느낌표 뒤 공백에서 자르고 소수점에서는 자르지 않는다")
    void cutsAtSentenceEnd() {
        assertThat(FirstSentence.withoutCall("가장 싼 건 5.5만 원이에요. 다음은 6만 원이에요.", null)).isEqualTo("가장 싼 건 5.5만 원이에요.");
        assertThat(FirstSentence.withoutCall("예약할까요? 시간은 3시예요", null)).isEqualTo("예약할까요?");
        assertThat(FirstSentence.withoutCall("끝냈어요!", null)).isEqualTo("끝냈어요!");
        assertThat(FirstSentence.withoutCall("마침표 없는 한 줄", null)).isEqualTo("마침표 없는 한 줄");
    }


    @Test
    @DisplayName("첫 글 줄만 보고 머리글, 코드 블록, 목록 표시, 강조, 인라인 코드, 링크 기호를 지운다")
    void stripsMarkdown() {
        String markdown = """

            # 정리

            ```
            코드는 건너뛴다.
            ```
            - **세 곳**을 `비교`했고 [쿠팡](https://example.com)이 _가장_ 싸요. 나머지는 아래에 있어요.
            둘째 줄
            """;

        assertThat(FirstSentence.withoutCall(markdown, null)).isEqualTo("세 곳을 비교했고 쿠팡이 가장 싸요.");
        assertThat(FirstSentence.withoutCall("첫 줄\n둘째 줄. 셋째", null)).isEqualTo("첫 줄");
    }


    @Test
    @DisplayName("120자를 넘으면 잘라 말줄임표를 붙이고, 빈 글은 null 이다")
    void limitsAndBlank() {
        String longText = "가".repeat(130);

        assertThat(FirstSentence.withoutCall(longText, null)).hasSize(FirstSentence.LIMIT + 1).endsWith("…");
        assertThat(FirstSentence.withoutCall("   \n\n", null)).isNull();
        assertThat(FirstSentence.withoutCall(null, null)).isNull();
    }
}
