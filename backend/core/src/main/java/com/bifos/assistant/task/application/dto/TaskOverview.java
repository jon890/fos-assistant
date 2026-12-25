package com.bifos.assistant.task.application.dto;

import java.util.List;

/**
 * 작업 화면의 목록과 하루 합계다.
 *
 * @param dailyUsed 켜진 되풀이 작업(아침 브리핑 제외)이 가장 많이 도는 하루의 횟수
 * @param dailyLimit 하루 발화 상한
 */
public record TaskOverview(List<TaskDetail> tasks, int dailyUsed, int dailyLimit) {
}
