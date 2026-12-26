package com.bifos.assistant.quality.overview.application.dto;

import java.util.List;

/**
 * 묶음 파일에 적은 문항의 글이다.
 *
 * @param timeoutMinutes 문항 하나의 상한(분)
 */
public record EvalQuestionText(String tag, List<EvalTurnView> turns, List<EvalExpectEntry> expect, int timeoutMinutes) {

    public EvalQuestionText {
        turns = List.copyOf(turns);
        expect = List.copyOf(expect);
    }
}
