package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.application.port.CheckReportApprovalSource;
import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock;
import com.bifos.assistant.proactive.check.application.dto.JudgedFinding;
import com.bifos.assistant.proactive.check.domain.type.ProblemDropReason;
import com.bifos.assistant.proactive.check.domain.type.ProblemStatus;
import com.bifos.assistant.proactive.check.domain.ReportedFinding;
import com.bifos.assistant.proactive.check.application.dto.JudgedProblem;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.FindingKind;
import com.bifos.assistant.proactive.check.domain.type.FindingReason;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 보고의 모델 글과 Control Plane이 채울 값을 섞지 않는지 본다. */
class CheckReportFactoryTest {

    @Test
    @DisplayName("근거는 검사한 sourceUrl 세 개까지, 승인은 실행 트리의 실제 공개 식별자로 채운다")
    void createsReportFromVerifiedSourcesAndPendingApprovals() {
        UUID approval = UUID.fromString("7c9955be-0000-4000-8000-000000000001");
        CheckReportApprovalSource approvals = approvals(List.of(approval));
        CheckReportFactory factory = new CheckReportFactory(approvals);
        CheckResultBlock block = new CheckResultBlock(
            2,
            CheckOutcome.FINDINGS,
            null,
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            new CheckResultBlock.ReportDraft(List.of("바뀜"), List.of("확인"), List.of("다음")),
            List.of());
        List<JudgedFinding> judged = List.of(
            new JudgedFinding(
                null, FindingKind.REFERENCE, FindingReason.NOT_IN_EVENT, "https://example.com/outside"),
            judged("https://example.com/a"),
            judged("https://example.com/a"),
            judged("https://example.com/b"),
            judged("https://example.com/c"),
            judged("https://example.com/d"));

        CheckReport report = factory.create(block, judged, List.of(), 31L);

        assertThat(report.changed()).containsExactly("바뀜");
        assertThat(report.done()).containsExactly("확인");
        assertThat(report.next()).containsExactly("다음");
        assertThat(report.evidence())
            .containsExactly("https://example.com/a", "https://example.com/b", "https://example.com/c");
        assertThat(report.needsApproval()).containsExactly(approval.toString());
    }


    private static JudgedFinding judged(String sourceUrl) {
        return new JudgedFinding(null, FindingKind.NEW, null, sourceUrl);
    }


    @Test
    @DisplayName("버전 1 보고는 요약과 NEW 발견으로 만들고 원문 주소가 없는 발견은 근거와 다음 일에서 뺀다")
    void adaptsVersionOneUsingOnlyAcceptedFindings() {
        CheckResultBlock block = new CheckResultParser().read("""
                <fos-check-result>
                {"version":1,"outcome":"FINDINGS","summary":"원문을 확인했어요",
                 "findings":[
                  {"title":"원문 없는 소식","sourceUrl":"javascript:alert(1)",
                   "checkedAt":"2026-10-05T00:00:00Z",
                   "whyItMatters":"비교","facts":["사실"],"next":{"type":"ACTION","text":"지난 일"}},
                  {"title":"새 소식","sourceUrl":"https://example.com/new",
                   "checkedAt":"2026-10-05T00:00:00Z",
                   "whyItMatters":"비교","facts":["사실"],"next":{"type":"QUESTION","text":"조건 확인"}}]}
                </fos-check-result>
                """).block();
        List<JudgedFinding> judged = block.findings().stream()
            .map(FindingJudgement::judge)
            .toList();

        CheckReport report = new CheckReportFactory(approvals(List.of())).create(block, judged, List.of(), null);

        assertThat(report.changed()).containsExactly("새 소식");
        assertThat(report.done()).containsExactly("원문을 확인했어요");
        assertThat(report.next()).containsExactly("조건 확인");
        assertThat(report.evidence()).containsExactly("https://example.com/new");
    }


    @Test
    @DisplayName("보고는 주제 키가 있는 새로 알릴 발견과 그 사실 모두, 받아들인 문제 키만 다음 입력에 실을 것으로 담고, 같은 문제 키는 하나로 담는다")
    void keepsAnnouncedFindingsAndAcceptedProblemKeys() {
        CheckResultBlock block = new CheckResultBlock(
            3, CheckOutcome.FINDINGS, null, List.of(), List.of(), List.of(), List.of(), null, List.of());
        CheckResultBlock.Finding withTopic = new CheckResultParser().read("""
                <fos-check-result>
                {"version":1,"outcome":"FINDINGS","findings":[{"topicKey":"trend:a","title":"알린 소식","facts":["마감 12월 31일","둘째 사실"]}]}
                </fos-check-result>
                """).block().findings().getFirst();
        CheckResultBlock.Finding withoutTopic = new CheckResultParser().read("""
                <fos-check-result>
                {"version":1,"outcome":"FINDINGS","findings":[{"title":"주제 키 없는 소식"}]}
                </fos-check-result>
                """).block().findings().getFirst();
        List<JudgedFinding> judged = List.of(
            new JudgedFinding(withTopic, FindingKind.NEW, null, "https://example.com/a"),
            new JudgedFinding(withoutTopic, FindingKind.NEW, null, "https://example.com/b"),
            new JudgedFinding(withTopic, FindingKind.REFERENCE, FindingReason.NOT_IN_EVENT, "https://example.com/c"));
        List<JudgedProblem> problems = List.of(
            new JudgedProblem("trend:accepted", ProblemStatus.ACCEPTED, null),
            new JudgedProblem("trend:accepted", ProblemStatus.ACCEPTED, null),
            new JudgedProblem("trend:dropped", ProblemStatus.DROPPED, ProblemDropReason.INCOMPLETE));

        CheckReport report = new CheckReportFactory(approvals(List.of())).create(block, judged, problems, null);

        assertThat(report.announced()).containsExactly(new ReportedFinding("trend:a", "https://example.com/a", "알린 소식", List.of("마감 12월 31일", "둘째 사실"), false));
        assertThat(report.acceptedProblemKeys()).containsExactly("trend:accepted");
    }


    /** 정한 승인 번호를 주는 대역이다. */
    private static CheckReportApprovalSource approvals(List<UUID> pending) {
        return new CheckReportApprovalSource() {
            @Override
            public List<UUID> pendingPublicIds(Long rootExecutionId) {
                return pending;
            }


            @Override
            public long waitingCount(Long rootExecutionId) {
                return pending.size();
            }
        };
    }
}
