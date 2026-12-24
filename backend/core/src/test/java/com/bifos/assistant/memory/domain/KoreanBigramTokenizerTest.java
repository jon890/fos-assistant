package com.bifos.assistant.memory.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KoreanBigramTokenizerTest {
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
