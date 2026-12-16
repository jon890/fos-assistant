package com.bifos.assistant.taskcatalog.application.dto;

import java.util.List;

/**
 * 시작한 제안의 목표 글과 단계다. 화면이 템플릿과 같은 시작 글로 만들어 기본 대화에 보낸다(docs/features/agent/task-catalog/design.md 의 「시작 글과 비서의 지시」,
 * 「근거를 보이는 제안(PR5, PR6)」 의 시작한 말풍선).
 *
 * @param steps 번호 없는 단계 2개에서 4개
 * @param evidence 근거 사실 한 줄. 버전 1 로 저장한 카드는 null
 */
public record SuggestionStart(String goal, List<String> steps, String evidence) {

    public SuggestionStart {
        steps = List.copyOf(steps);
    }
}
