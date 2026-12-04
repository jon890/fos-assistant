package com.bifos.assistant.finishedwork.application.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 완료한 일 응답이다. 계약은 docs/features/chat/todo-screen/design.md 의 「완료한 일 응답(PR1)」 이 갖는다.
 *
 * @param today 서비스 시간대의 오늘. 화면은 「오늘」, 「어제」 를 이 값과 비교해 정한다
 * @param from 범위의 첫 날. 그 날 0시(서비스 시간대) 이상에 끝난 일만 든다
 * @param items 끝난 시각 내림차순
 */
public record FinishedWorkView(LocalDate today, LocalDate from, List<FinishedItem> items) {
}
