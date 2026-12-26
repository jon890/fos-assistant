package com.bifos.assistant.instruction.domain;

/**
 * 보호 문장 하나다. 저장한 글의 머리에 둔다.
 *
 * @param text 본문에 글자 그대로 있어야 하는 문장. 한 줄이다
 * @param keeps 그 문장이 지키는 것. 한 줄이다
 */
public record InstructionGuard(String text, String keeps) {

    public InstructionGuard {
        if (text.isBlank() || keeps.isBlank() || text.contains("\n") || keeps.contains("\n")) {
            throw new IllegalArgumentException("보호 문장과 지키는 것은 빈 글이 아닌 한 줄이어야 한다");
        }
    }


    /** 그 문장이 본문에 남아 있는가. 빈칸과 줄바꿈의 차이는 보지 않는다. */
    static boolean isIn(String text, String body) {
        return spaced(body).contains(spaced(text));
    }


    private static String spaced(String text) {
        return text.strip().replaceAll("\\s+", " ");
    }
}
