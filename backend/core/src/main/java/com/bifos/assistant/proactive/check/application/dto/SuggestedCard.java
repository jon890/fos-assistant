package com.bifos.assistant.proactive.check.application.dto;

import java.util.List;

/**
 * 비서 제안 실행이 받아 저장한 카드 하나다. 검사를 통과한 카드만 이 모양이 된다(docs/features/agent/task-catalog/design.md 의 「제안 결과 받기(PR3)」).
 *
 * @param id 근거 열쇠의 해시(소문자 16진수 32자). 숨기기와 시작이 이 값으로 근거를 찾는다
 * @param goal 사용자 말투의 목표 글. 출처를 담는다
 * @param steps 번호 없는 단계 2개에서 4개
 * @param category 범주 이름. 모르는 이름은 그 밖으로 바꿨다
 * @param basis 정규화한 근거 글({@code <종류>:<값>}). 봉인한 칸에만 두고 사건 줄과 응답에는 두지 않는다
 */
public record SuggestedCard(String id, String title, String description, String goal, List<String> steps, String category, String basis) {

    public SuggestedCard {
        steps = List.copyOf(steps);
    }
}
