package com.bifos.assistant.chat.artifact.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * HTML 결과물에서 사람이 읽는 글만 꺼낸다. 주석과 스크립트, 스타일 같은 블록을 빼고 태그를 지운 뒤 자주 쓰는 문자 참조를 풀고 공백을 접는다.
 *
 * <p>규칙은 {@link HtmlTextStream} 하나가 갖고, 이 클래스는 글 전체를 그 흐름에 넣어 모은다. 내 파일 읽기는 큰 파일을 글 전체로 만들지 않으려고 흐름을 바로 쓴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class HtmlText {

    public static String of(String html) {
        StringBuilder text = new StringBuilder();
        HtmlTextStream visible = new HtmlTextStream(text::append);
        for (int at = 0; at < html.length(); at++) {
            visible.accept(html.charAt(at));
        }
        visible.end();
        return text.toString();
    }
}
