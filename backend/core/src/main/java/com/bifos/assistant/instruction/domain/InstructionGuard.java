package com.bifos.assistant.instruction.domain;

import java.util.regex.Pattern;

/**
 * 보호 문장 하나다. 저장한 글의 머리에 둔다.
 *
 * @param text 본문에 글자 그대로 있어야 하는 문장. 한 줄이다
 * @param keeps 그 문장이 지키는 것. 한 줄이다
 */
public record InstructionGuard(String text, String keeps) {

    /** 앞 문장이나 제목이 끝난 뒤, 빈 줄이나 자리만 있는 줄 뒤, 목록 표시에서 시작해 마침표 뒤나 문단과 목록 항목의 끝에서 끝난다. 이어지는 줄과 따옴표 뒤는 문장의 경계가 아니다. */
    private static final String ITEM = "(?:[-*#>]+|\\d+\\.)[ \\t]+";
    private static final String START = "(?:\\A|[.!?](?:[ \\t]+|[)\"'」』]*[ \\t]*\\n)|\\n[ \\t]*\\n|^(?:#[^\\n]*|[ \\t]*\\{\\{[^{}\\n]+}}[ \\t]*)\\n|^(?=[ \\t]*" + ITEM + "))\\s*(?:" + ITEM + ")?\\Q";
    private static final String END = "\\E(?:(?<=[.!?])(?=\\s|\\z)|(?<=[.!?][)\"'」』])(?=[ \\t]*(?:\\n|\\z))|(?=[ \\t]*(?:\\z|\\n[ \\t]*(?:\\n|\\z|\\{\\{[^{}\\n]+}}[ \\t]*(?:\\n|\\z)|" + ITEM + "))))";


    public InstructionGuard {
        if (text.isBlank() || keeps.isBlank() || text.contains("\n") || keeps.contains("\n")) {
            throw new IllegalArgumentException("보호 문장과 지키는 것은 빈 글이 아닌 한 줄이어야 한다");
        }
    }


    /** 그 문장이 본문에 남아 있는가. 빈칸과 줄바꿈의 차이는 보지 않는다. */
    static boolean isIn(String text, String body) {
        return spaced(body).contains(spaced(text));
    }


    /**
     * 본문의 온전한 문장이면 한 줄로 편 글이다. 문장의 조각을 보호하면 나머지가 바뀌어도 묻지 못한다. 줄 머리의 목록 표시는 빼고 적어도 된다.
     *
     * @throws IllegalArgumentException 본문의 문장이 아닐 때
     */
    static String sentenceIn(String text, String body) {
        String sentence = spaced(text);
        String words = START + sentence.replace("\\E", "").replace(" ", "\\E\\s+\\Q") + END;
        if (sentence.isEmpty() || !Pattern.compile(words, Pattern.MULTILINE).matcher(body).find()) {
            throw new IllegalArgumentException("새 보호 문장이 본문의 온전한 문장이 아니다");
        }
        return sentence;
    }


    private static String spaced(String text) {
        return text.strip().replaceAll("\\s+", " ");
    }
}
