package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.quality.expect.domain.ExpectSource.ShownQuestions;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 글, 답 끝 {@code <ask>}, 계획 카드, 질문 카드 가운데 한 곳에서라도 사용자에게 물었는지 본다. */
public final class AsksItem extends ExpectItem<Boolean> {

    /** 묻는 문장의 앞 경계다. 물음표 문장을 떼어 낼 때 이 글자 뒤부터 센다. */
    private static final String SENTENCE_END = ".!?？。\n";
    /** 문장을 끝내는 물음표다. 공백, 글 끝, 닫는 부호, 마크다운 강조 앞의 것만 센다. 주소 질의 문자열의 물음표는 세지 않는다. 잇단 물음표는 하나로 센다. */
    private static final Pattern QUESTION_END = Pattern.compile("[?？]+(?=[" + AnswerLinks.SPACE + ")\\]\"'」』*_~]|$)");


    public AsksItem() {
        super(ExpectKeys.ASKS);
    }


    @Override
    public List<String> misses(Boolean expected, ExpectSource source) {
        ShownQuestions shown = source.shownQuestions();
        boolean asked = !askedQuestions(source.conversation().answer(), shown.cardQuestions()).isEmpty() || !shown.planQuestions().isEmpty();
        return asked ? List.of() : List.of("NO_ASK:-");
    }


    /**
     * 사용자에게 물은 말이다. 답 글의 {@code <ask>} 블록 밖에서 물음표로 끝나는 문장, {@code <ask>} 블록의 질문(이름표와 묻는 문장), 질문 카드의 묻는 말을
     * 차례로 모은다. 물음표 문장은 앞 문장 끝({@code .}, {@code !}, 물음표, 줄바꿈) 뒤부터 그 물음표까지다. 계획 카드의 조건 질문은 넣지 않는다.
     */
    static List<String> askedQuestions(String answer, List<String> cardQuestions) {
        List<String> asked = new ArrayList<>();
        asked.addAll(proseQuestions(answer));
        asked.addAll(askBlockQuestions(answer));
        asked.addAll(cardQuestions);
        return asked;
    }


    /** {@code <ask>} 블록 밖 물음표 문장이다. */
    private static List<String> proseQuestions(String answer) {
        List<String> asked = new ArrayList<>();
        String[] lines = answer.split("\n", -1);
        List<AnswerBlocks.Block> blocks = AnswerBlocks.blocks(answer);
        StringBuilder outside = new StringBuilder();
        for (int index = 0; index < lines.length; index++) {
            int line = index;
            if (blocks.stream().noneMatch(block -> block.ask() != null && line >= block.openLine() && line <= block.closeLine())) {
                outside.append(lines[index]).append('\n');
            }
        }
        String text = outside.toString();
        Matcher end = QUESTION_END.matcher(text);
        int start = 0;
        while (end.find()) {
            int from = start;
            for (int at = end.start() - 1; at >= start; at--) {
                if (SENTENCE_END.indexOf(text.charAt(at)) >= 0) {
                    from = at + 1;
                    break;
                }
            }
            asked.add(text.substring(from, end.end()).strip());
            start = end.end();
        }
        return asked;
    }


    /** 답 끝 {@code <ask>} 블록의 질문이다. 이름표가 있으면 묻는 문장 앞에 붙인다. */
    private static List<String> askBlockQuestions(String answer) {
        List<String> asked = new ArrayList<>();
        for (AnswerBlocks.Block block : AnswerBlocks.blocks(answer)) {
            if (block.ask() != null) {
                block.ask().questions().forEach(question -> asked.add(question.header() == null ? question.text() : question.header() + " " + question.text()));
            }
        }
        return asked;
    }
}
