package com.bifos.assistant.admin.quality.application.dto;

import java.util.List;

/**
 * 관리자 품질 화면의 "브라우저 일에서 공통 요령을 먼저 읽은 비율" 이다. 모든 그룹을 합친 값이고 사용자, 그룹, 대화, 본문은 없다
 * ({@code docs/features/browser/browser-playbook/spec.md} 의 REQ7, DECISION19).
 *
 * @param weeks 최근 주부터 지난 주 순. 실행이 없는 주도 든다
 */
public record BrowserGuideReportView(List<Week> weeks) {

    /**
     * 한 주(월요일 시작, 서비스 시간대)에 시작한 실행의 값이다.
     *
     * @param weekStart 주의 첫날(yyyy-MM-dd)
     * @param runs 화면 도구를 쓰고 판정한 실행 수. 판정하지 못한 실행은 들지 않는다
     * @param readFirst 그 가운데 먼저 읽은 실행 수
     * @param undecided 실제 이름을 모르는 중계 호출 때문에 판정하지 못한 실행 수
     * @param rate {@code readFirst / runs}. 판정한 실행이 없으면 null
     * @param guideChangeDates 그 주에 공통 요령을 넣거나 관리자가 바꾼 날짜
     */
    public record Week(String weekStart, long runs, long readFirst, long undecided, Double rate, List<String> guideChangeDates) {
    }
}
