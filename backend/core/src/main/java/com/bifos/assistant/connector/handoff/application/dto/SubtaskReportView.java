package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import java.util.List;

/**
 * 일 카드 줄에 보이는 맡은 에이전트의 보고다(docs/features/agent/multi-task-card/design.md 의 「카드 응답에 더하는 칸」). 저장할 때 가린 값만 들고,
 * 보고를 부른 실행과 시각은 내지 않는다.
 *
 * @param kind 일 종류 코드. 모르면 null 이다
 * @param summary 결과 한 줄. 확인한 근거나 확인하지 못한 까닭이 있으면 뒤에 붙인다
 * @param fields 바꾼 칸. 가린 칸은 {@code before}, {@code after} 가 null 이고 {@code sensitive} 가 참이다
 * @param view 결과를 보러 갈 사이트의 단추
 * @param steps 칸이 차례로 하는 단계다. 웹은 단계 줄로 그린다
 */
public record SubtaskReportView(String kind, String basis, String summary, List<Field> fields, Link nextAction, SiteLink view,
    boolean steps) {

    public SubtaskReportView {
        fields = List.copyOf(fields);
    }


    /** 저장한 보고를 화면 칸으로 옮긴다. 보고가 없으면 null 이다. */
    public static SubtaskReportView from(SubtaskReport report) {
        if (report == null) {
            return null;
        }
        return new SubtaskReportView(
            report.kind(),
            report.basis(),
            summary(report),
            report.fields().stream()
                .map(field -> new Field(field.name(), field.before(), field.after(), field.state(), field.waitLabel(), field.sensitive(),
                    field.stage()))
                .toList(),
            report.nextAction() == null ? null : new Link(report.nextAction().label(), report.nextAction().url()),
            report.view() == null ? null : new SiteLink(report.view().label(), report.view().url()),
            report.steps());
    }


    private static String summary(SubtaskReport report) {
        return report.evidence() == null || report.summary() == null ? report.summary() : report.summary() + " · " + report.evidence();
    }


    /**
     * 바꾼 칸 하나다. {@code state} 는 {@code applied}, {@code waiting}, {@code not_yet} 가운데 하나다. {@code stage} 는 단계 종류 코드이고 모르면
     * null 이다.
     */
    public record Field(String name, String before, String after, String state, String waitLabel, boolean sensitive, String stage) {
    }

    /** 사람이 이어서 할 단추다. */
    public record Link(String label, String url) {
    }

    /** 결과를 보러 갈 사이트 이름과 주소다. */
    public record SiteLink(String site, String url) {
    }
}
