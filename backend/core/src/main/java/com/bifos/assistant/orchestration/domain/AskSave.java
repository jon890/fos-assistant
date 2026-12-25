package com.bifos.assistant.orchestration.domain;

import com.bifos.assistant.orchestration.domain.type.AskSaveResult;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 선택지 하나를 고르면 서버가 기억에 남길 내용이다(docs/features/agent/delegated-ask/design.md 의 「카드에서 고른 저장」). 카드의 선택지 설명은 이 값으로
 * 만든 {@link #shown} 이라, 사용자가 본 것과 저장되는 것이 같다. 카드 응답에는 싣지 않는다.
 *
 * <p>공백은 만들 때 한 칸으로 접는다. 화면이 접어 보이는 줄바꿈과 연속 공백이 저장되는 글에 남지 않게 한다.
 *
 * @param question 질문의 자리
 * @param option 그 질문 안 선택지의 자리
 * @param collection 저장할 영역의 key. 모델이 고르지 않았으면 null 이고 기본 영역이다
 * @param area 카드에 보일 영역 이름. 카드에 올리기 전에는 null 이다
 * @param external 물을 때 그 대화가 바깥 글을 읽었는가. 저장한 기억의 출처 표시에 쓴다
 * @param result 고른 뒤의 결과. 답하기 전이거나 고르지 않았으면 null 이다
 */
public record AskSave(
    int question, int option, String title, String content, String collection, String area, boolean external, AskSaveResult result) {


    public static final int MAX_TITLE = 40;
    /** 기억의 한 줄 요약에도 그대로 쓰므로 그 상한보다 짧다. */
    public static final int MAX_CONTENT = 160;

    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    /** 화면에 보이지 않거나 글의 순서를 바꾸는 글자다. 제어와 서식 글자, 한글 채움 문자, 빈 점자, 변형 선택자를 든다. */
    private static final Pattern HIDDEN = Pattern.compile(
        "[\\p{C}\\x{034F}\\x{115F}\\x{1160}\\x{17B4}\\x{17B5}\\x{180B}-\\x{180F}\\x{2800}\\x{3164}\\x{FE00}-\\x{FE0F}\\x{FFA0}\\x{E0100}-\\x{E01EF}]");

    public AskSave {
        title = folded(title);
        content = folded(content);
    }


    /** 모델이 준 그대로의 저장 내용이다. */
    public static AskSave asked(int question, int option, String title, String content, String collection) {
        return new AskSave(question, option, title, content, collection, null, false, null);
    }


    /** 카드에 올릴 준비를 마친 것이다. */
    public AskSave placed(String area, boolean external) {
        return new AskSave(question, option, title, content, collection, area, external, result);
    }


    public AskSave settled(AskSaveResult result) {
        return new AskSave(question, option, title, content, collection, area, external, result);
    }


    /** 카드의 선택지 설명이다. 저장할 영역과 제목, 내용을 빠짐없이 보인다. */
    public String shown() {
        return "고르면 기억에 저장해요(" + area + "). 「" + title + "」 " + content;
    }


    /** 이어 갈 글에 넣을 결과 한 줄이다. */
    public String resultLine() {
        return "저장 결과(「" + title + "」): " + result.told();
    }


    boolean at(int question, int option) {
        return this.question == question && this.option == option;
    }


    /** 칸 이름을 적어 고칠 곳을 더한다. */
    void collectProblems(AskContent.Option option, List<String> found) {
        String at = "questions[" + question + "].options[" + this.option + "]";
        collectText(at + ".save.title", title, MAX_TITLE, found);
        collectText(at + ".save.content", content, MAX_CONTENT, found);
        if (option.recommended()) {
            found.add(at + ".recommended: 저장 선택지는 권장으로 두지 않는다. 저장은 사용자가 직접 골라야 한다");
        }
        if (option.description() != null && (area == null || !option.description().equals(shown()))) {
            found.add(at + ".description: save 가 있으면 넣지 않는다. 저장할 내용을 서버가 설명으로 보인다");
        }
    }


    private static void collectText(String at, String text, int max, List<String> found) {
        if (text == null || text.isBlank() || text.length() > max) {
            found.add(at + ": 1~" + max + "자");
        } else if (HIDDEN.matcher(text).find()) {
            found.add(at + ": 화면에 보이지 않는 글자는 넣지 않는다");
        }
    }


    private static String folded(String text) {
        return text == null ? null : SPACES.matcher(text).replaceAll(" ").strip();
    }
}
