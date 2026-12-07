package com.bifos.assistant.usecase.application.dto;

import java.util.List;

/**
 * 사용 사례 탭의 카드 하나다.
 *
 * @param connectorId 그 사례의 플러그인 번호. 플러그인이 필요 없는 사례는 null
 * @param connectorTitle 그 플러그인의 이름. 플러그인이 필요 없는 사례는 null
 * @param id 플러그인 안(플러그인이 필요 없는 사례는 그 목록 안)에서 유일한 번호
 * @param title 카드 제목
 * @param prompt 「시작하기」 가 기본 대화에 보내는 글
 * @param description 카드의 한 줄 설명. 없으면 null
 * @param category 범주 이름. 없으면 null. 화면이 모르는 이름은 「그 밖」 으로 보인다
 * @param icon 아이콘 이름. 없으면 null. 화면이 모르는 이름은 기본 아이콘으로 보인다
 * @param steps 상세 창의 「이렇게 할게요」 단계. 번호 없이 2개에서 4개이고, 선언하지 않았으면 빈 목록이다
 */
public record UseCaseCard(
    String connectorId, String connectorTitle, String id, String title, String prompt, String description,
    String category, String icon, List<String> steps) {

    public UseCaseCard {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}
