package com.bifos.assistant.mcp.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * MCP 도구 결과 하나의 길이 상한과, 결과가 그 안에 드는지 재는 셈을 갖는다(docs/features/agent/file-space-read/design.md 의 「한 번에 읽는 양」).
 *
 * <p>Hermes 는 결과의 글 블록을 {@code json.dumps({"result": 글}, ensure_ascii=False)} 로 감싼 문자열의 길이(코드 포인트)를 잰다. 그래서
 * {@code "}, {@code \}, {@code \b \f \n \r \t} 는 2자, 그 밖의 C0 제어 문자는 6자(역슬래시 u 와 16진수 네 자리), 나머지 코드 포인트는 1자이고 감싸기가 14자를 더한다.
 * 셈이 Hermes 와 어긋나면 테스트가 Python 으로 잰 고정 값과 달라져 깨진다. Hermes 를 올릴 때 감싸기와 기준이 그대로인지는
 * {@code hermes/tests/contract/test_mcp_result_size_contract.py} 가 본다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolResultSize {
    /** 이보다 긴 결과는 Hermes 가 미리보기로 바꿀 수 있다. Hermes 의 50,000자 기준에서 버전 차이와 셈 오차를 위한 2,000자를 뺐다. */
    public static final int MAX = 48_000;
    /** {@code {"result": ""}} 의 길이다. */
    static final int WRAP = 14;
    /** 문자열 앞뒤의 따옴표 길이다. */
    private static final int QUOTES = 2;


    /** 글 하나를 결과로 받았을 때 Hermes 가 재는 길이다. */
    public static int hermesLength(String text) {
        int length = WRAP;
        for (int index = 0; index < text.length();) {
            int codePoint = text.codePointAt(index);
            length += escapedWidth(codePoint);
            index += Character.charCount(codePoint);
        }
        return length;
    }


    /**
     * 글을 JSON 문자열 하나로 적은 길이가 {@link #MAX} 를 넘는 글자 수다. 0 이하이면 상한 안이다. 화면 읽기 결과가 쓴다.
     *
     * <p>{@link #hermesLength} 와 두 가지가 다르다. 감싸기가 따옴표 2자뿐이고, 이모지 같은 보조 평면 글자를 2자로 센다. 감싸기에서 덜 세는 12자는 상한의
     * 여유 2,000자 안이다.
     */
    public static int overLimit(String text) {
        int supplementary = text.length() - text.codePointCount(0, text.length());
        return hermesLength(text) - WRAP + QUOTES + supplementary - MAX;
    }


    private static int escapedWidth(int codePoint) {
        return switch (codePoint) {
            case '"', '\\', '\b', '\f', '\n', '\r', '\t' -> 2;
            default -> codePoint < 0x20 ? 6 : 1;
        };
    }
}
