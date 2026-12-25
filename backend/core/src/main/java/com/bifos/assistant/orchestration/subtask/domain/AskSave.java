package com.bifos.assistant.orchestration.subtask.domain;

import com.bifos.assistant.orchestration.subtask.domain.type.AskSaveResult;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 선택지 하나를 고르면 서버가 기억에 남길 내용이다(docs/features/agent/delegated-ask/design.md 의 「카드에서 고른 저장」). 카드의 선택지 설명은 이 값으로
 * 만든 {@link #shown} 이라, 사용자가 본 것과 저장되는 것이 같다. 카드 응답에는 싣지 않는다.
 *
 * <p>제목의 공백은 모두 한 칸으로, 내용의 공백은 줄 안에서 한 칸으로 접는다. 내용의 줄바꿈은 화면도 줄을 바꿔 보이므로 남기고, 빈 줄은 하나까지만 둔다.
 *
 * <p>제목이 같은 기억이 이미 있으면 그 번호와 판을 함께 둔다. 카드는 그 기억을 바꾼다고 보이고, 고를 때 판이 그대로일 때만 고친다.
 *
 * @param question 질문의 자리
 * @param option 그 질문 안 선택지의 자리
 * @param collection 저장할 영역의 key. 모델이 고르지 않았으면 null 이고 기본 영역이다
 * @param area 카드에 보일 영역 이름. 카드에 올리기 전에는 null 이다
 * @param external 물을 때 그 대화가 바깥 글을 읽었는가. 저장한 기억의 출처 표시에 쓴다
 * @param replacesId 고르면 바꿀 기존 기억의 번호. 새로 남길 것이면 null 이다
 * @param replacesRevision 카드를 올릴 때 그 기억의 판. 새로 남길 것이면 null 이다
 * @param result 고른 뒤의 결과. 답하기 전이거나 고르지 않았으면 null 이다
 */
public record AskSave(
    int question, int option, String title, String content, String collection, String area, boolean external,
    Long replacesId, Integer replacesRevision, AskSaveResult result) {


    public static final int MAX_TITLE = 40;
    /** 대화에서 남기는 기억의 본문 상한({@code memory_remember})과 같다. 이미 있는 기억의 전체 본문을 고쳐 물을 수 있어야 한다. */
    public static final int MAX_CONTENT = 2000;

    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern LINE_BREAK = Pattern.compile("\\R");
    private static final Pattern BLANK_LINES = Pattern.compile("\n{3,}");
    /** 화면에 보이지 않거나 글의 순서를 바꾸는 글자다. 제어와 서식 글자, 한글 채움 문자, 빈 점자, 변형 선택자를 든다. */
    private static final Pattern HIDDEN = Pattern.compile(
        "[\\p{C}\\x{034F}\\x{115F}\\x{1160}\\x{17B4}\\x{17B5}\\x{180B}-\\x{180F}\\x{2800}\\x{3164}\\x{FE00}-\\x{FE0F}\\x{FFA0}\\x{E0100}-\\x{E01EF}]");

    public AskSave {
        title = folded(title);
        content = foldedLines(content);
    }


    /** 모델이 준 그대로의 저장 내용이다. */
    public static AskSave asked(int question, int option, String title, String content, String collection) {
        return new AskSave(question, option, title, content, collection, null, false, null, null, null);
    }


    /** 카드에 올릴 준비를 마친 것이다. */
    public AskSave placed(String area, boolean external, Long replacesId, Integer replacesRevision) {
        return new AskSave(question, option, title, content, collection, area, external, replacesId, replacesRevision, result);
    }


    public AskSave settled(AskSaveResult result) {
        return new AskSave(question, option, title, content, collection, area, external, replacesId, replacesRevision, result);
    }


    /** 카드의 선택지 설명이다. 새로 남기는지 기존 기억을 바꾸는지와 영역, 제목, 내용을 빠짐없이 보인다. 여러 줄이면 내용을 다음 줄부터 보인다. */
    public String shown() {
        return (replacesId == null ? "고르면 기억에 저장해요(" : "고르면 기존 기억을 이 내용으로 바꿔요(") + area + "). 「" + title + "」"
            + (content.contains("\n") ? "\n" : " ") + content;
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
        } else if (HIDDEN.matcher(text.replace("\n", "")).find()) {
            found.add(at + ": 화면에 보이지 않는 글자는 넣지 않는다");
        }
    }


    private static String foldedLines(String text) {
        if (text == null) {
            return null;
        }
        String lines = LINE_BREAK.splitAsStream(text).map(AskSave::folded).collect(Collectors.joining("\n"));
        return BLANK_LINES.matcher(lines).replaceAll("\n\n").strip();
    }


    private static String folded(String text) {
        return text == null ? null : SPACES.matcher(text).replaceAll(" ").strip();
    }
}
