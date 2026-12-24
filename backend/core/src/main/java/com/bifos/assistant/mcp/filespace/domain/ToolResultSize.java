package com.bifos.assistant.mcp.filespace.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Hermes 가 MCP 도구 결과 하나의 크기를 재는 방식을 따라 센다(docs/features/agent/file-space-read/design.md 의 「한 번에 읽는 양」).
 *
 * <p>Hermes 는 결과의 글 블록을 {@code json.dumps({"result": 글}, ensure_ascii=False)} 로 감싼 문자열의 길이(코드 포인트)를 잰다. 그래서
 * {@code "}, {@code \}, {@code \b \f \n \r \t} 는 2자, 그 밖의 C0 제어 문자는 6자(역슬래시 u 와 16진수 네 자리), 나머지 코드 포인트는 1자이고 감싸기가 14자를 더한다.
 * 셈이 Hermes 와 어긋나면 테스트가 Python 으로 잰 고정 값과 달라져 깨진다. Hermes 를 올릴 때 감싸기와 기준이 그대로인지는
 * {@code hermes/tests/contract/test_mcp_result_size_contract.py} 가 본다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolResultSize {
    /** {@code {"result": ""}} 의 길이다. */
    static final int WRAP = 14;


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


    private static int escapedWidth(int codePoint) {
        return switch (codePoint) {
            case '"', '\\', '\b', '\f', '\n', '\r', '\t' -> 2;
            default -> codePoint < 0x20 ? 6 : 1;
        };
    }
}
