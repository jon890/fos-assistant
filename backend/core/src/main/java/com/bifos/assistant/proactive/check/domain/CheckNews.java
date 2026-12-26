package com.bifos.assistant.proactive.check.domain;

import java.util.List;

/**
 * 살펴보기 한 번이 사용자에게 알리려던 것이다. 알리지 않고 아침 브리핑에 넘기면 브리핑의 입력이 읽는다. 모두 모델이 쓴 글이라 입력에 실을 때
 * {@code <external-data>} 로 감싼다.
 *
 * @param findings 「새로 알릴 것」 으로 남은 발견의 제목
 * @param questions 사용자에게 물을 것
 * @param sourceFailures 확인하지 못한 출처
 */
public record CheckNews(List<String> findings, List<String> questions, List<String> sourceFailures) {


    public static final CheckNews EMPTY = new CheckNews(List.of(), List.of(), List.of());

    public CheckNews {
        findings = findings == null ? List.of() : List.copyOf(findings);
        questions = questions == null ? List.of() : List.copyOf(questions);
        sourceFailures = sourceFailures == null ? List.of() : List.copyOf(sourceFailures);
    }


    public boolean isEmpty() {
        return findings.isEmpty() && questions.isEmpty() && sourceFailures.isEmpty();
    }
}
