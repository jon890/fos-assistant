package com.bifos.assistant.shared.util;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 마크다운 본문에 넣는 외부 글을 평문으로 표시한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PlainMarkdown {

    /** 링크와 그림, 강조, HTML 을 만드는 글자다. 도메인의 점과 붙임표는 원문 그대로 둔다. */
    private static final String PUNCTUATION = "\\`*_[]()<>!~|&#";


    public static String escape(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder escaped = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (PUNCTUATION.indexOf(character) >= 0) {
                escaped.append('\\');
            }
            escaped.append(character);
        }
        return escaped.toString();
    }
}
