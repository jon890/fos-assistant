package com.bifos.assistant.finishedwork.application.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 완료한 일 응답이다. 계약은 docs/features/chat/todo-screen/design.md 의 「완료한 일 응답(PR1)」 이 갖는다.
 *
 * @param today 서비스 시간대의 오늘. 화면은 「오늘」, 「어제」 를 이 값과 비교해 정한다
 * @param from 범위의 첫 날. 그 날 0시(서비스 시간대) 이상에 끝난 일만 든다
 * @param to 범위의 끝 날. 그 날 안에 끝난 일까지 든다. 인자 없는 요청은 {@code today} 와 같다
 * @param earlier 범위 첫날 앞에 거슬러 볼 기록이 있는가. 참이어도 앞 7일이 비어 있을 수 있다
 * @param items 끝난 시각 내림차순
 */
public record FinishedWorkView(LocalDate today, LocalDate from, LocalDate to, boolean earlier, List<FinishedItem> items) {
}
