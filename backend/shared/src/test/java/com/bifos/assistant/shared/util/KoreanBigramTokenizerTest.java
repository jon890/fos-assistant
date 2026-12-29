package com.bifos.assistant.shared.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KoreanBigramTokenizerTest {
    @Test
    @DisplayName("한 글자 낱말은 그 글자 하나를, 긴 낱말은 겹치는 두 글자 묶음을 토큰으로 낸다")
    void splitsWordsIntoBigrams() {
        assertThat(KoreanBigramTokenizer.tokens("우리 딸 알레르기"))
            .containsExactly("우리", "딸", "알레", "레르", "르기");
    }


    @Test
    @DisplayName("전각 글자와 대문자는 NFKC 와 소문자로 같은 토큰이 된다")
    void normalizesWidthAndCase() {
        assertThat(KoreanBigramTokenizer.tokens("ＡＢＣ")).isEqualTo(KoreanBigramTokenizer.tokens("abc"));
        assertThat(KoreanBigramTokenizer.tokens("ABC")).containsExactly("ab", "bc");
    }


    @Test
    @DisplayName("퍼센트와 밑줄과 역슬래시만 있는 글과 빈 글은 토큰이 없다")
    void returnsNoTokensForSeparatorsOnly() {
        assertThat(KoreanBigramTokenizer.tokens("%_\\")).isEmpty();
        assertThat(KoreanBigramTokenizer.tokens("")).isEmpty();
        assertThat(KoreanBigramTokenizer.tokens(null)).isEmpty();
    }


    @Test
    @DisplayName("찾는 토큰만 센 횟수와 문서 길이가 글 전체를 쪼개 센 값과 같다")
    void countsWantedTokensLikeWholeDocument() {
        for (String text : List.of("", "약", "혈압약을 약국에서 샀다. 약약약!", "Ａｂｃ ABC 12 😀 땅콩 알레르기가", "𠀀𠀁 한자 𠀀")) {
            var whole = KoreanBigramTokenizer.documentTermCounts(text);
            var wanted = KoreanBigramTokenizer.tokens("약 혈압약 abc 12 알레르기 𠀀𠀁 없는낱말");

            var matches = KoreanBigramTokenizer.documentMatches(text, wanted);

            assertThat(matches.length()).isEqualTo(whole.values().stream().mapToInt(Integer::intValue).sum());
            for (String token : wanted) {
                assertThat(matches.frequencies().get(token)).as(text + " / " + token).isEqualTo(whole.get(token));
            }
        }
    }
}
