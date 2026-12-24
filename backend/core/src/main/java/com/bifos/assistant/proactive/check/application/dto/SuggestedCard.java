package com.bifos.assistant.proactive.check.application.dto;

import java.util.List;

/**
 * 비서 제안 실행이 받아 저장한 카드 하나다. 검사를 통과한 카드만 이 모양이 된다(docs/features/agent/task-catalog/design.md 의 「제안 결과 받기(PR3)」,
 * 「근거를 보이는 제안(PR5, PR6)」).
 *
 * @param id 근거 열쇠의 해시(소문자 16진수 32자). 숨기기와 시작이 이 값으로 근거를 찾는다
 * @param description 세 칸을 붙인 설명. 버전 1 카드는 비서가 쓴 한 칸 그대로다
 * @param evidence 근거 사실 한 줄. 버전 1 카드는 null
 * @param why 필요한 까닭 한 줄. 버전 1 카드는 null
 * @param offer 알려 주면 할 일 한 줄. 버전 1 카드는 null
 * @param goal 사용자 말투의 목표 글. 출처를 담는다
 * @param steps 번호 없는 단계 2개에서 4개
 * @param category 범주 이름. 모르는 이름은 그 밖으로 바꿨다
 * @param basis 정규화한 근거 글({@code <종류>:<값>}). 봉인한 칸에만 두고 사건 줄과 응답에는 두지 않는다
 * @param readIds 비서가 적은 읽은 기록. 봉인한 칸과 로그 줄의 번호에만 두고 응답에는 두지 않는다. 버전 1 카드는 빈 목록
 * @param readFrom 비서가 적은 읽은 곳 한 줄. 개인 맥락을 담을 수 있어 봉인한 칸에만 둔다. 없으면 null
 * @param asks 예약 카드가 되풀이로 본 부탁의 메시지 번호. 오래된 순서다. 비어 있으면 예약 카드가 아니다
 * (docs/features/proactive/repeat-schedule/design.md 의 「결과 검사와 저장」). 봉인한 칸에만 두고 응답에는 두지 않는다
 */
public record SuggestedCard(String id, String title, String description, String evidence, String why, String offer, String goal,
    List<String> steps, String category, String basis, List<String> readIds, String readFrom,
    List<Long> asks) {

    public SuggestedCard {
        steps = List.copyOf(steps);
        readIds = List.copyOf(readIds);
        asks = List.copyOf(asks);
    }


    /** 되풀이한 부탁의 예약을 권하는 카드인가. */
    public boolean repeat() {
        return !asks.isEmpty();
    }
}
