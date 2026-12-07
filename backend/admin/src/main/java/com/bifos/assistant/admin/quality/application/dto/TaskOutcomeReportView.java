package com.bifos.assistant.admin.quality.application.dto;

import java.util.List;

/**
 * 관리자 품질 화면의 "맡긴 일이 한 번에 끝난 비율" 이다. 모든 그룹을 합친 값이고 사용자, 그룹, 대화, 본문은 없다
 * (docs/features/memory/task-knowledge/spec.md 의 REQ9).
 *
 * @param weeks 돌려준 주 수
 * @param connectors 플러그인마다의 주별 값. 판정한 일, 판정 대기 또는 공용 파일 변경이 있는 플러그인이 든다
 */
public record TaskOutcomeReportView(int weeks, List<Connector> connectors) {

    /**
     * 플러그인 하나의 값이다.
     *
     * @param connector 플러그인 id
     * @param title 플러그인 선언의 제목. 읽지 못하면 id
     * @param version 센 판정 규칙 버전
     * @param pending 아직 판정하지 않은 일 수
     * @param weeks 최근 주부터 지난 주 순. 일이 없는 주도 든다
     */
    public record Connector(String connector, String title, int version, long pending, List<Week> weeks) {
    }

    /**
     * 한 주(월요일 시작, 서비스 시간대)에 끝난 일의 값이다.
     *
     * @param weekStart 주의 첫날(yyyy-MM-dd)
     * @param tasks 끝난 일 수. 그만둠과 판정하지 못한 일도 든다
     * @param oneShotRate 한 번에 끝난 비율. 그만둠과 판정하지 못한 일을 뺀 분모가 0 이면 null
     * @param playbookVersions 조회한 주들에서 이 주에 처음 나타난 작업 지식 버전
     * @param playbookChangeDates 공용 파일을 관리자가 바꾼 서비스 시간대의 날짜
     * @param tokensPerTask 판정한 일 하나당 token 평균. 판정하지 못한 일은 뺀다. 없으면 null
     */
    public record Week(
        String weekStart,
        long tasks,
        long oneShot,
        long retried,
        long handedOff,
        long failed,
        long abandoned,
        long undecided,
        Double oneShotRate,
        Long tokensPerTask,
        List<String> playbookVersions,
        List<String> playbookChangeDates) {
    }
}
