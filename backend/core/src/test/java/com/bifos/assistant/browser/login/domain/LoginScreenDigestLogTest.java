package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("로그에 남기는 화면 주소와 화면 모양")
class LoginScreenDigestLogTest {

    @Test
    @DisplayName("로그 주소는 scheme, 호스트, 경로만 남기고 쿼리, 조각, 사용자 정보를 뺀다")
    void pathOnlyDropsQueryAndFragment() {
        assertThat(LoginScreenDigest.pathOnly("https://user:pw@login.example.com/a/b?token=x#frag")).isEqualTo("https://login.example.com/a/b");
        assertThat(LoginScreenDigest.pathOnly("not a url")).isEmpty();
        assertThat(LoginScreenDigest.pathOnly(null)).isEmpty();
    }


    @Test
    @DisplayName("화면 모양은 글 없이 입력 칸, 비밀번호 칸, 그림, 다른 출처 화면, 창 글의 개수만 센다")
    void shapeCountsKindsWithoutText() {
        LoginScreenDigest digest = new LoginScreenDigest("https://login.example.com/", "로그인", 1,
            List.of(new LoginScreenDigest.Text(0, "비밀 문구", -1, 0, true)),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"),
                new LoginScreenDigest.Element(3, "img", "", "", "captcha.png"), new LoginScreenDigest.Element(4, "button", "submit", "", "로그인")),
            List.of());

        assertThat(digest.shape()).isEqualTo("inputs=2/passwords=1/images=1/frames=0/inner=0/dialog=true").doesNotContain("비밀");
    }
}
