package com.bifos.assistant.orchestration.subtask.domain;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.orchestration.subtask.domain.type.AskSaveResult;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 맡은 실행이 올린 질문 카드와 사람의 답이다. 실행 줄의 {@code ask_text} 에 이 모양의 JSON 으로 둔다(docs/features/agent/delegated-ask/design.md 의
 * 「질문의 저장」).
 *
 * <p>길이 상한은 비서의 질문 카드({@code AskFormat}, 웹 {@code ask.ts})와 같다. 왜 묻는지 한 줄은 묻는 문장과, 권장 이유는 선택지 설명과 같은 상한이다.
 * Control Plane 은 카드가 그려질 수 있는 모양만 지키고, 무엇을 물을지는 모델이 정한다.
 *
 * @param answers 질문마다 고른 값. 답하기 전에는 null 이다
 * @param saves 고르면 기억에 남길 선택지와 그 내용. 없으면 빈 목록이다. 질문 모양은 카드 응답에 그대로 실리므로 거기 넣지 않는다
 * @param doubt 이번 주문인지 묻는 질문. 없으면 null 이다
 */
public record AskContent(int version, List<Question> questions, List<List<String>> answers, List<AskSave> saves, OrderDoubt doubt) {


    public static final int VERSION = 1;
    public static final int MAX_QUESTIONS = 4;
    public static final int MAX_OPTIONS = 6;
    public static final int MAX_HEADER = 40;
    public static final int MAX_TEXT = 400;
    public static final int MAX_LABEL = 120;
    public static final int MAX_DESCRIPTION = 240;
    /** 사용자가 답하지 않은 질문의 자리에 비서가 적는 글이다. 서버는 다른 직접 입력과 같게 다루고, 맡은 에이전트가 읽고 어떻게 할지 정한다. */
    public static final String UNANSWERED = "사용자가 답하지 않음";

    public AskContent {
        questions = questions == null ? List.of() : List.copyOf(questions);
        answers = answers == null ? null : answers.stream().map(List::copyOf).toList();
        saves = saves == null ? List.of() : List.copyOf(saves);
    }


    /** 답하기 전의 질문이다. */
    public static AskContent of(List<Question> questions) {
        return of(questions, List.of());
    }


    /** 고르면 저장할 선택지가 있는 질문이다. {@link #showing} 으로 저장할 내용을 카드에 보인 뒤에 올린다. */
    public static AskContent of(List<Question> questions, List<AskSave> saves) {
        return new AskContent(VERSION, questions, null, saves, null);
    }


    /** 카드에 올릴 준비를 마친 저장 내용으로 그 선택지의 설명을 만든 것이다. */
    public AskContent showing(List<AskSave> placed) {
        List<Question> shown = new ArrayList<>();
        for (int index = 0; index < questions.size(); index++) {
            Question question = questions.get(index);
            List<Option> options = new ArrayList<>();
            for (int at = 0; at < question.options().size(); at++) {
                Option option = question.options().get(at);
                int questionAt = index;
                int optionAt = at;
                options.add(placed.stream().filter(save -> save.at(questionAt, optionAt)).findFirst()
                    .map(save -> new Option(option.label(), option.emoji(), save.shown(), option.recommended())).orElse(option));
            }
            shown.add(new Question(question.header(), question.text(), question.why(), question.multiple(), options, question.reason()));
        }
        return new AskContent(version, shown, answers, placed, doubt);
    }


    /** 이번 주문인지 묻는 질문을 붙인 것이다. 묻는 문장과 선택지, 권장을 서버의 것으로 바꾼다. 비서가 일부만 적으면 사용자가 보지 못한 주문에도 답이 통한다. */
    public AskContent doubting(OrderDoubt asked, List<String> orders) {
        List<Question> shown = new ArrayList<>(questions);
        Question question = questions.get(asked.question());
        shown.set(asked.question(), new Question(question.header(), OrderDoubt.text(orders), question.why(), false, OrderDoubt.options(), OrderDoubt.REASON));
        return new AskContent(version, shown, answers, saves.stream().filter(save -> save.question() != asked.question()).toList(), asked);
    }


    /** 사용자가 카드에서 직접 고른 답이라고 적은 것이다. 비서가 넘긴 답에는 부르지 않는다. */
    public AskContent pickedOnCard(List<List<Integer>> selectedOptionIndexes) {
        if (doubt == null) {
            return this;
        }
        int question = doubt.question();
        List<Integer> selected = selectedOptionIndexes != null && selectedOptionIndexes.size() == questions.size()
            ? selectedOptionIndexes.get(question) : null;
        return new AskContent(version, questions, answers, saves, doubt.picked(answers.get(question), selected));
    }


    /** 저장할 내용이 모두 그 선택지의 설명으로 보이는가. 거짓이면 카드로 올리지 않는다. */
    public boolean savesShown() {
        return saves.stream().allMatch(save -> save.area() != null && save.shown().equals(optionOf(save).description()));
    }


    /** 고른 답에 든 저장마다 결과를 적은 것이다. 고르지 않은 저장은 그대로 둔다. */
    public AskContent settling(Function<AskSave, AskSaveResult> settle) {
        return new AskContent(version, questions, answers, saves.stream()
            .map(save -> answers.get(save.question()).contains(optionOf(save).label()) ? save.settled(settle.apply(save)) : save)
            .toList(), doubt);
    }


    /** 고른 뒤 결과가 적힌 저장이다. */
    public List<AskSave> settledSaves() {
        return saves.stream().filter(save -> save.result() != null).toList();
    }


    private Option optionOf(AskSave save) {
        return questions.get(save.question()).options().get(save.option());
    }


    /** 답을 더한 것이다. 답의 모양은 {@link #answerProblem} 이 먼저 본다. */
    public AskContent answered(List<List<String>> chosen) {
        return new AskContent(version, questions, chosen, saves, doubt);
    }


    public boolean hasAnswers() {
        return answers != null;
    }


    /**
     * 카드로 그릴 수 없는 곳이다. 맡은 에이전트가 고쳐 다시 요청하도록 칸 이름을 적는다(스펙 DECISION4, DECISION9).
     *
     * @return 고칠 곳. 없으면 빈 목록
     */
    public List<String> problems() {
        List<String> found = new ArrayList<>();
        if (questions.isEmpty() || questions.size() > MAX_QUESTIONS) {
            found.add("questions: 1~" + MAX_QUESTIONS + "개");
        }
        for (int index = 0; index < questions.size(); index++) {
            int at = index;
            Set<Integer> saving = saves.stream().filter(save -> save.question() == at).map(AskSave::option).collect(Collectors.toSet());
            questions.get(index).collectProblems("questions[" + index + "]", saving, found);
        }
        saves.forEach(save -> save.collectProblems(optionOf(save), found));
        return found;
    }


    /**
     * 사람의 답이 이 질문에 맞지 않는 까닭이다. 질문마다 답이 하나 이상 있고, 여러 개 고르기가 아니면 하나이며, 글은 묻는 문장 상한 안이다. 선택지 밖의 글은 직접 입력이라
     * 받는다.
     *
     * @return 맞으면 null
     */
    public String answerProblem(List<List<String>> chosen) {
        if (chosen == null || chosen.size() != questions.size()) {
            return "answers must have one entry per question";
        }
        for (int index = 0; index < questions.size(); index++) {
            List<String> values = chosen.get(index);
            if (values == null || values.isEmpty() || !questions.get(index).multiple() && values.size() > 1) {
                return "answers[" + index + "] must have one value, or more for a multiple question";
            }
            if (values.stream().anyMatch(value -> value == null || value.isBlank() || value.length() > MAX_TEXT)) {
                return "answers[" + index + "] must be 1~" + MAX_TEXT + " characters";
            }
        }
        return null;
    }


    /**
     * 질문 하나다.
     *
     * @param why 왜 묻는지 한 줄. 늘 있다
     * @param reason 권장 선택지의 이유. 선택지가 있는 질문에만 있다
     */
    public record Question(String header, String text, String why, boolean multiple, List<Option> options, String reason) {

        public Question {
            options = options == null ? List.of() : List.copyOf(options);
        }


        /** 사람에게 보이는 이름이다. 머리말이 없으면 묻는 문장이다. 웹 {@code formatAnswers} 와 같다. */
        public String title() {
            return header == null || header.isBlank() ? text : header;
        }


        /** @param saving 저장 선택지의 자리. 그 설명은 서버가 저장할 내용으로 만들고 {@link AskSave} 가 본다 */
        private void collectProblems(String at, Set<Integer> saving, List<String> found) {
            if (blank(text) || text.length() > MAX_TEXT) {
                found.add(at + ".text: 1~" + MAX_TEXT + "자");
            }
            if (header != null && header.length() > MAX_HEADER) {
                found.add(at + ".header: " + MAX_HEADER + "자 이하");
            }
            if (blank(why) || why.length() > MAX_TEXT) {
                found.add(at + ".why: 왜 묻는지 한 줄 1~" + MAX_TEXT + "자");
            }
            if (options.size() > MAX_OPTIONS) {
                found.add(at + ".options: " + MAX_OPTIONS + "개 이하");
            }
            if (options.isEmpty()) {
                if (reason != null) {
                    found.add(at + ".reason: 선택지가 없는 질문은 받지 않는다");
                }
            } else {
                long recommended = options.stream().filter(Option::recommended).count();
                if (recommended == 0 || !multiple && recommended > 1) {
                    found.add(at + ".options[].recommended: 권장 " + (multiple ? "1개 이상" : "1개"));
                }
                if (blank(reason) || reason.length() > MAX_DESCRIPTION) {
                    found.add(at + ".reason: 권장 이유 1~" + MAX_DESCRIPTION + "자");
                }
            }
            Set<String> labels = new HashSet<>();
            for (int index = 0; index < options.size(); index++) {
                Option option = options.get(index);
                if (blank(option.label()) || option.label().length() > MAX_LABEL) {
                    found.add(at + ".options[" + index + "].label: 1~" + MAX_LABEL + "자");
                } else if (!labels.add(option.label())) {
                    found.add(at + ".options[" + index + "].label: 같은 이름이 있다");
                }
                if (!saving.contains(index) && option.description() != null && option.description().length() > MAX_DESCRIPTION) {
                    found.add(at + ".options[" + index + "].description: " + MAX_DESCRIPTION + "자 이하");
                }
            }
        }
    }

    /** 선택지 하나다. */
    public record Option(String label, String emoji, String description, boolean recommended) {

        /** 화면이 앞뒤 공백을 지운 이름을 답으로 보내므로 같은 이름으로 둔다. 다르면 고른 저장을 알아보지 못한다. */
        public Option {
            label = label == null ? null : AnswerBlocks.trim(label);
        }
    }


    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
