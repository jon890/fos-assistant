package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.orchestration.application.WorkViews;
import com.bifos.assistant.orchestration.application.dto.ReportOutcome;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.SubtaskReport;
import com.bifos.assistant.orchestration.domain.SubtaskReport.Field;
import com.bifos.assistant.orchestration.domain.SubtaskReport.Link;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 맡은 에이전트의 보고를 검사하고 가려 저장한다(multi-task-card 설계 「맡은 에이전트의 결과 보고(PR2)」). */
@BackendIntegrationTest
class SubtaskReportsTest extends SubtaskTestSupport {

    @Autowired
    WorkViews views;

    @Autowired
    TransactionTemplate transactions;


    @Test
    @DisplayName("다시 한 시도도 등록 실패를 보고하면 등록은 실패하고 그 결과가 필요한 작업은 시작하지 않는다")
    void skipsDependentStepOnReportedFailure() {
        AgentExecution origin = originTurn();
        SubtaskReport failure = new SubtaskReport(null, null, "등록하지 못했어요", List.of(), null, null, null, null, false, false);
        stub().willAnswer(command -> {
            if (!command.input().contains(RESULT_ANSWER) && command.input().contains("[등록]")) {
                Long executionId = subtasks.findAll().stream().filter(row -> row.seq() == 0).findFirst().orElseThrow().currentExecutionId();
                assertThat(views.recordReport(dad.id(), executionId, failure).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            }
            return result(command.sessionId(), "completed", "등록하지 못했어요");
        });
        Long work = create(origin, step("[등록]"), step("[등록 확인]", 0));

        eventually(() -> row(work, 0).workFinishedAt() != null, "일이 마무리된다");
        assertThat(statuses(work)).containsExactly(SubtaskStatus.FAILED, SubtaskStatus.SKIPPED);
        assertThat(row(work, 0).retryCount()).isEqualTo(1);
        assertThat(submitted("[등록 확인]")).isFalse();
    }


    @Test
    @DisplayName("하위 작업 자신의 실행이 남긴 보고는 가려 암호화해 저장하고 다시 부르면 바뀐다")
    void savesMaskedReportAndReplacesIt() {
        DelegatedSubtask row = running("[R1]");

        ReportOutcome first = views.recordReport(dad.id(), row.currentExecutionId(), new SubtaskReport("travel", "원고 v2",
            "dad.kim@example.com 로 보냈어요", List.of(
                new Field("헤드라인", "옛 헤드라인", "새 헤드라인", "applied", null, false),
                new Field("연락처", "old@example.com", "new@example.com", "applied", null, false),
                new Field("카드", null, "4111-1111-1111-1111", "applied", null, false),
                new Field("주민번호", null, "900101-1234567", "applied", null, false),
                new Field("계좌", null, "110-123-456789", "applied", null, false),
                new Field("전화", null, "010-1234-5678", "applied", null, false),
                new Field("집 주소", "서울시 A", "서울시 B", "waiting", "저장 기다림", true),
                new Field("금액", null, "12,800원", "applied", null, false),
                new Field("날짜", null, "2026-12-05", "not_yet", null, false)),
            new Link("가기", "http://example.com"), new Link("LinkedIn", "https://www.linkedin.com/in/me"), null, null));

        DelegatedSubtask saved = subtasks.findById(row.id()).orElseThrow();
        SubtaskReport report = views.report(saved).orElseThrow();
        assertThat(first.kind()).isEqualTo(ReportOutcome.Kind.SAVED);
        assertThat(saved.reportKeyId()).as("KEK 가 켜진 설정이면 암호문이다").isNotNull();
        assertThat(saved.reportText()).doesNotContain("헤드라인", "12,800");
        assertThat(report.kind()).isNull();
        assertThat(report.summary()).isEqualTo("[가림] 로 보냈어요");
        assertThat(report.fields().getFirst()).isEqualTo(new Field("헤드라인", "옛 헤드라인", "새 헤드라인", "applied", null, false));
        assertThat(report.fields().subList(1, 7)).allSatisfy(field -> {
            assertThat(field.sensitive()).isTrue();
            assertThat(field.before()).isNull();
            assertThat(field.after()).isNull();
        });
        assertThat(report.fields().get(7).after()).isEqualTo("12,800원");
        assertThat(report.fields().get(8).after()).isEqualTo("2026-12-05");
        assertThat(report.nextAction()).isNull();
        assertThat(report.view()).isEqualTo(new Link("LinkedIn", "https://www.linkedin.com/in/me"));
        assertThat(report.executionId()).isEqualTo(row.currentExecutionId());
        assertThat(report.reportedAt()).isNotNull();

        views.recordReport(dad.id(), row.currentExecutionId(), summaryOnly("두 번째 보고"));

        assertThat(views.report(subtasks.findById(row.id()).orElseThrow()).orElseThrow().summary()).isEqualTo("두 번째 보고");
    }


    @Test
    @DisplayName("지금 실행이 아닌 실행, 하위 작업이 아닌 실행, 다른 사용자의 호출은 저장하지 않는다")
    void refusesCallsFromOtherExecutions() {
        DelegatedSubtask row = running("[R2]");
        AgentExecution grandchild = originTurn();
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", row.id(), grandchild.id());
        AgentExecution plainTurn = originTurn();

        assertThat(views.recordReport(dad.id(), grandchild.id(), summaryOnly("손자")).kind())
            .isEqualTo(ReportOutcome.Kind.NOT_SUBTASK);
        assertThat(views.recordReport(dad.id(), plainTurn.id(), summaryOnly("대화")).kind())
            .isEqualTo(ReportOutcome.Kind.NOT_SUBTASK);
        assertThat(views.recordReport(dad.id() + 1000, row.currentExecutionId(), summaryOnly("남")).kind())
            .isEqualTo(ReportOutcome.Kind.NOT_SUBTASK);
        assertThat(subtasks.findById(row.id()).orElseThrow().reportText()).isNull();
    }


    @Test
    @DisplayName("칸이 13개이거나 모르는 state 면 고칠 방법과 함께 거절하고 저장하지 않는다")
    void refusesInvalidReports() {
        DelegatedSubtask row = running("[R3]");

        ReportOutcome many = views.recordReport(dad.id(), row.currentExecutionId(), new SubtaskReport(null, null, "끝",
            Collections.nCopies(13, new Field("칸", null, null, "applied", null, false)), null, null, null, null));
        ReportOutcome state = views.recordReport(dad.id(), row.currentExecutionId(), new SubtaskReport(null, null, "끝",
            List.of(new Field("칸", null, null, "done", null, false)), null, null, null, null));

        assertThat(many.kind()).isEqualTo(ReportOutcome.Kind.INVALID);
        assertThat(many.message()).contains("12개");
        assertThat(state.kind()).isEqualTo(ReportOutcome.Kind.INVALID);
        assertThat(subtasks.findById(row.id()).orElseThrow().reportText()).isNull();
    }


    @Test
    @DisplayName("대화로 고쳐 다시 줄 서면 보고가 비고, 사람 손을 마치고 다시 줄 설 때는 남는다")
    void clearsReportOnRequeueAsNewButKeepsItOnResume() {
        DelegatedSubtask redone = running("[R4]");
        views.recordReport(dad.id(), redone.currentExecutionId(), summaryOnly("고치기 전 보고"));
        DelegatedSubtask resumed = running("[R5]");
        views.recordReport(dad.id(), resumed.currentExecutionId(), summaryOnly("멈출 때 보고"));
        release("[R4]");
        release("[R5]");
        // 끝 상태가 먼저 저장된다. 이전 결과가 전달되기 전에 줄을 바꾸면 결과 답이 그 줄을 건너뛸 수 있다.
        eventually(() -> executions.findById(redone.currentExecutionId()).orElseThrow().resultDeliveredAt() != null
            && executions.findById(resumed.currentExecutionId()).orElseThrow().resultDeliveredAt() != null,
            "두 하위 작업의 이전 결과가 전달된다");
        transactions.executeWithoutResult(status -> {
            // 저장 결과만 읽고 되돌린다. 대기 상태가 커밋되면 스케줄러가 새 실행을 시작할 수 있다.
            status.setRollbackOnly();
            jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED' WHERE id = ?", resumed.id());
            assertThat(subtasks.requeueAsNew(redone.id(), Instant.now())).isEqualTo(1);
            assertThat(subtasks.resumePaused(resumed.id(), Instant.now())).isEqualTo(1);

            assertThat(subtasks.findById(redone.id()).orElseThrow().reportText()).isNull();
            assertThat(views.report(subtasks.findById(resumed.id()).orElseThrow()).orElseThrow().summary()).isEqualTo("멈출 때 보고");
        });
    }


    /** 표지를 붙잡은 하위 작업 하나를 맡기고 그 실행이 돌기를 기다린다. */
    private DelegatedSubtask running(String mark) {
        Long workId = create(originTurn(), step(held(mark)));
        eventually(() -> {
            DelegatedSubtask row = row(workId, 0);
            return row.status() == SubtaskStatus.RUNNING && row.currentExecutionId() != null && submitted(mark);
        }, "하위 작업이 돈다");
        return row(workId, 0);
    }


    private static SubtaskReport summaryOnly(String summary) {
        return new SubtaskReport(null, null, summary, List.of(), null, null, null, null);
    }
}
