package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.application.port.CheckReportApprovalSource;
import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock;
import com.bifos.assistant.proactive.check.application.dto.JudgedFinding;
import com.bifos.assistant.proactive.check.application.dto.JudgedProblem;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.ReportedFinding;
import com.bifos.assistant.proactive.check.domain.type.FindingKind;
import com.bifos.assistant.proactive.check.domain.type.ProblemStatus;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 모델이 제안한 v2 보고에 Control Plane이 확인한 근거와 승인 항목을 채운다. 다음 살펴보기의 되풀이 판정 재료(알린 발견과 받아들인 문제 키)도
 * 함께 담는다.
 */
@Component
@RequiredArgsConstructor
public class CheckReportFactory {

    private final CheckReportApprovalSource approvals;
    private final ExecutionToolOutcomes toolOutcomes;


    public CheckReport create(
        CheckResultBlock block, List<JudgedFinding> judged, List<JudgedProblem> problems, Long rootExecutionId) {
        return create(block, judged, problems, rootExecutionId, false);
    }


    /**
     * @param countShell 참이면 그 트리의 셸 계열 호출 수를 보고에 붙인다. 사람이 없는 실행만 참이다. 수를 읽지 못하면 붙이지 않는다
     */
    public CheckReport create(
        CheckResultBlock block, List<JudgedFinding> judged, List<JudgedProblem> problems, Long rootExecutionId,
        boolean countShell) {
        List<JudgedFinding> accepted = judged.stream()
            .filter(finding -> finding.kind() == FindingKind.NEW)
            .toList();
        CheckResultBlock.ReportDraft draft = block.report();
        List<String> changed;
        List<String> done;
        List<String> next;
        if (draft == null) {
            changed = accepted.stream()
                .map(JudgedFinding::finding)
                .filter(Objects::nonNull)
                .map(CheckResultBlock.Finding::title)
                .filter(Objects::nonNull)
                .limit(3)
                .toList();
            done = accepted.isEmpty() || block.summary() == null ? List.of() : List.of(block.summary());
            next = accepted.stream()
                .map(JudgedFinding::finding)
                .filter(Objects::nonNull)
                .map(CheckResultBlock.Finding::next)
                .filter(Objects::nonNull)
                .map(CheckResultBlock.Next::text)
                .filter(Objects::nonNull)
                .limit(2)
                .toList();
        } else {
            changed = draft.changed();
            done = draft.done();
            next = draft.next();
        }
        List<String> evidence = accepted.stream()
            .map(JudgedFinding::sourceUrl)
            .filter(Objects::nonNull)
            .distinct()
            .limit(3)
            .toList();
        List<String> pending = approvals.pendingPublicIds(rootExecutionId).stream()
            .map(UUID::toString)
            .toList();
        List<ReportedFinding> announced = accepted.stream()
            .filter(finding -> finding.finding() != null)
            .filter(finding -> finding.finding().topicKey() != null && !finding.finding().topicKey().isBlank())
            .map(finding -> new ReportedFinding(
                finding.finding().topicKey(),
                finding.sourceUrl(),
                finding.finding().title()))
            .toList();
        List<String> acceptedProblemKeys = problems.stream()
            .filter(problem -> problem.status() == ProblemStatus.ACCEPTED)
            .map(JudgedProblem::problemKey)
            .filter(key -> !key.isEmpty())
            .distinct()
            .toList();
        return new CheckReport(changed, done, evidence, pending, next, announced, acceptedProblemKeys)
            .withShell(countShell ? shellCalls(rootExecutionId) : 0, rootExecutionId);
    }


    private long shellCalls(Long rootExecutionId) {
        if (rootExecutionId == null) {
            return 0;
        }
        try {
            return toolOutcomes.shellCalls(rootExecutionId);
        } catch (RuntimeException ex) {
            return 0;
        }
    }
}
