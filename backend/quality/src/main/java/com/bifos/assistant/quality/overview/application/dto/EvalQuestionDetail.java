package com.bifos.assistant.quality.overview.application.dto;

import java.util.List;

/**
 * 문항 하나의 글과 기간 안의 결과다.
 *
 * @param text 묶음 파일에 없는 옛 문항이면 null
 * @param results 최근 것부터
 */
public record EvalQuestionDetail(
    String bundle,
    String bundleTitle,
    String question,
    EvalQuestionText text,
    List<EvalQuestionResult> results) {

    public EvalQuestionDetail {
        results = List.copyOf(results);
    }
}
