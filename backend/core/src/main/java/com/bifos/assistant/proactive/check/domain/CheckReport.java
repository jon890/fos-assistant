package com.bifos.assistant.proactive.check.domain;

import java.util.List;

/**
 * 먼저 살펴보기가 남긴 다섯 칸 보고다. 모델이 아닌 Control Plane 이 근거와 승인 항목을 채운다.
 *
 * <p>{@code announced} 와 {@code acceptedProblemKeys} 는 화면에 보이지 않는 다음 살펴보기의 입력이다. 보고를 남긴 살펴보기만 사용자에게
 * 알린 것이므로, 모델은 최근 보고의 두 칸을 보고 이미 알린 것인지 정한다. 두 칸이 없는 옛 보고는 빈 목록으로 읽는다.
 *
 * @param announced 「새로 알릴 것」 으로 알린 발견 가운데 주제 키가 있는 것
 * @param acceptedProblemKeys 받아들인 문제 후보의 정규화한 문제 키
 * @param shellCalls 2026-12-11 전의 보고가 적은 셸 계열 호출 수다. 저장된 옛 보고를 읽으려고 둔다. 새 보고는 0이고 화면에 보이지 않는다
 * (알림 스펙 DECISION25)
 * @param executionId 2026-12-11 전의 보고가 셸 줄의 실행 기록 링크에 쓰던 루트 실행 번호다. 새 보고는 null 이다
 */
public record CheckReport(
    List<String> changed,
    List<String> done,
    List<String> evidence,
    List<String> needsApproval,
    List<String> next,
    List<ReportedFinding> announced,
    List<String> acceptedProblemKeys,
    long shellCalls,
    Long executionId) {

    public CheckReport {
        announced = announced == null ? List.of() : List.copyOf(announced);
        acceptedProblemKeys = acceptedProblemKeys == null ? List.of() : List.copyOf(acceptedProblemKeys);
    }


    /** 셸 사용 수 없이 일곱 칸을 담는다. */
    public CheckReport(
        List<String> changed,
        List<String> done,
        List<String> evidence,
        List<String> needsApproval,
        List<String> next,
        List<ReportedFinding> announced,
        List<String> acceptedProblemKeys) {
        this(changed, done, evidence, needsApproval, next, announced, acceptedProblemKeys, 0, null);
    }


    /** 다음 입력에 실을 것 없이 다섯 칸만 담는다. */
    public CheckReport(
        List<String> changed, List<String> done, List<String> evidence, List<String> needsApproval, List<String> next) {
        this(changed, done, evidence, needsApproval, next, List.of(), List.of());
    }
}
