package com.bifos.assistant.shared.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RandomTokensTest {

    @Test
    @DisplayName("URL 용 토큰은 받은 바이트 수만큼 담고 채움 글자 없이 URL 에 쓸 수 있는 글자로만 적는다")
    void writesUrlSafeToken() {
        String token = RandomTokens.url(32);

        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        assertThat(Base64.getUrlDecoder().decode(token)).hasSize(32);
        assertThat(RandomTokens.url(32)).isNotEqualTo(token);
    }


    @Test
    @DisplayName("글자표에서 뽑은 토큰은 정한 길이이고 글자표의 처음과 끝 글자까지 모두 나온다")
    void picksEveryLetterOfAlphabet() {
        String token = RandomTokens.of("abc", 1_000);

        assertThat(token).hasSize(1_000);
        assertThat(token.chars().boxed().collect(Collectors.toSet())).isEqualTo(IntStream.of('a', 'b', 'c').boxed().collect(Collectors.toSet()));
    }
}
