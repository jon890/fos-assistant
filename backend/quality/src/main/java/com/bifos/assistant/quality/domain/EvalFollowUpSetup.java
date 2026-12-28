package com.bifos.assistant.quality.domain;

/**
 * 문항 앞에 문항의 첫 대화에 만들 닫힌 할 일 하나다(docs/features/admin/eval-screen-actions/design.md 의 「문항 준비」). 사람이 며칠 전에 끝낸 상태에서 시작하는 문항이
 * 쓴다. 만든 것은 그 대화의 다른 할 일과 함께 문항 끝에 지운다.
 *
 * @param madeDaysAgo 남긴 날이 며칠 전인가. 빠뜨리면 묶음을 읽지 않는다
 * @param closedDaysAgo 끝냈거나 그만둔 날이 며칠 전인가. 빠뜨리면 묶음을 읽지 않는다
 * @param dropped 참이면 그만둔 할 일이고, 없거나 거짓이면 끝낸 할 일이다
 */
public record EvalFollowUpSetup(String title, Integer madeDaysAgo, Integer closedDaysAgo, boolean dropped) {
}
