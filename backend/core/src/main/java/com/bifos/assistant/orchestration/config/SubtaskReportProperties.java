package com.bifos.assistant.orchestration.config;

import com.bifos.assistant.orchestration.domain.SubtaskReportRules;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 맡은 에이전트의 보고({@code agent_report})에 두는 글 길이와 칸 수 상한이다(docs/features/agent/multi-task-card/design.md 의
 * 「맡은 에이전트의 결과 보고(PR2)」). 넘는 글은 자르고 칸 수를 넘으면 거절한다.
 *
 * @param summaryMaxChars 결과 한 줄
 * @param basisMaxChars 기준 한 줄
 * @param fieldNameMaxChars 칸 이름
 * @param fieldValueMaxChars 칸 전후 값
 * @param waitLabelMaxChars 기다림 알약 글
 * @param labelMaxChars 단추 글
 * @param urlMaxChars 단추 주소. 넘으면 그 단추를 버린다
 * @param maxFields 칸 수
 */
@Validated
@ConfigurationProperties(prefix = "assistant.delegation.report")
public record SubtaskReportProperties(
    @DefaultValue("200") int summaryMaxChars,
    @DefaultValue("120") int basisMaxChars,
    @DefaultValue("40") int fieldNameMaxChars,
    @DefaultValue("300") int fieldValueMaxChars,
    @DefaultValue("20") int waitLabelMaxChars,
    @DefaultValue("30") int labelMaxChars,
    @DefaultValue("2048") int urlMaxChars,
    @DefaultValue("12") int maxFields) {

    /** 0 이하이면 기동을 멈춘다. 0 이면 모든 보고가 빈 글이 되거나 거절되는데 기동은 성공해 알아채지 못한다. */
    public SubtaskReportProperties {
        requirePositive("summary-max-chars", summaryMaxChars);
        requirePositive("basis-max-chars", basisMaxChars);
        requirePositive("field-name-max-chars", fieldNameMaxChars);
        requirePositive("field-value-max-chars", fieldValueMaxChars);
        requirePositive("wait-label-max-chars", waitLabelMaxChars);
        requirePositive("label-max-chars", labelMaxChars);
        requirePositive("url-max-chars", urlMaxChars);
        requirePositive("max-fields", maxFields);
    }


    /** 이 상한으로 보고를 검사하고 가리는 규칙이다. */
    public SubtaskReportRules rules() {
        return new SubtaskReportRules(summaryMaxChars, basisMaxChars, fieldNameMaxChars, fieldValueMaxChars,
            waitLabelMaxChars, labelMaxChars, urlMaxChars, maxFields);
    }


    private static void requirePositive(String name, int value) {
        if (value <= 0) {
            throw new IllegalArgumentException("assistant.delegation.report." + name + " must be positive");
        }
    }
}
