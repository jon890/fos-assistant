package com.bifos.assistant.proactive.check.domain;

import java.util.List;

/**
 * 먼저 살펴보기가 남긴 다섯 칸 보고다. 모델이 아닌 Control Plane 이 근거와 승인 항목을 채운다.
 *
 * <p>{@code announced} 와 {@code acceptedProblemKeys} 는 화면에 보이지 않는 다음 살펴보기의 입력이다. 보고를 남긴 살펴보기만 사용자에게
 * 알린 것이므로, 모델은 최근 보고의 두 칸을 보고 이미 알린 것인지 정한다.
 *
 * @param announced 「새로 알릴 것」 으로 알린 발견 가운데 주제 키가 있는 것
 * @param acceptedProblemKeys 받아들인 문제 후보의 정규화한 문제 키
 * @param news 알리지 않고 아침 브리핑에 넘긴 살펴보기만 채운다. 브리핑이 읽을 글이다. 이 칸이 없는 보고는 빈 값으로 읽는다
 */
public record CheckReport(
    List<String> changed,
    List<String> done,
    List<String> evidence,
    List<String> needsApproval,
    List<String> next,
    List<ReportedFinding> announced,
    List<String> acceptedProblemKeys,
    CheckNews news) {

    public CheckReport {
        news = news == null ? CheckNews.EMPTY : news;
        announced = List.copyOf(announced);
        acceptedProblemKeys = List.copyOf(acceptedProblemKeys);
    }


    /** 브리핑이 읽을 글을 채운 보고다. */
    public CheckReport withNews(CheckNews news) {
        return new CheckReport(changed, done, evidence, needsApproval, next, announced, acceptedProblemKeys, news);
    }


    /** 다음 입력에 실을 것 없이 다섯 칸만 담는다. */
    public CheckReport(
        List<String> changed, List<String> done, List<String> evidence, List<String> needsApproval, List<String> next) {
        this(changed, done, evidence, needsApproval, next, List.of(), List.of(), CheckNews.EMPTY);
    }
}
