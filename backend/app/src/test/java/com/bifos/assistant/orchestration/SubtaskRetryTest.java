package com.bifos.assistant.orchestration;

import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.FAILED;
import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.SKIPPED;
import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.SUCCEEDED;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.delivery.infra.repository.ResultDeliveryRepository;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import org.springframework.context.ApplicationEventPublisher;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.work.application.WorkResultSource;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.subtask.application.dto.ReportOutcome;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import com.bifos.assistant.orchestration.work.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.work.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.work.application.dto.PlanStep;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 하위 작업이 한 번 실패하거나 목표를 이루지 못했다고 보고하면 까닭을 받아 같은 session 에서 한 번 더 하고, 상한에서 멈추는지 본다
 * (multi-task-card 설계 「실패한 하위 작업 다시 하기」). 실패한 일을 비서가 다시 맡기는 횟수의 상한도 본다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation-wake.enabled=true", "assistant.delegation.delegate-wait-max=3s"})
class SubtaskRetryTest extends SubtaskTestSupport {

    private static final String RETRY_HEADER = "앞 시도가 이 일을 끝내지 못해 한 번 더 한다";

    private static final String ROLE_HEADER = "[맡은 하위 작업] 지금 이 실행은 사용자와 대화하는 비서가 너에게 맡긴 하위 작업이다";
    private static final AskContent QUESTION = AskContent.of(List.of(new AskContent.Question(
        "받는 곳", "어느 주소로 보낼까요?", "주소가 둘이에요", false,
        List.of(new AskContent.Option("집", null, null, true), new AskContent.Option("회사", null, null, false)), "지난번에 집으로 받았어요")));

    @Autowired
    WorkViews views;

    @Autowired
    DelegatedAskOpening askOpening;

    @Autowired
    DelegatedAskAnswers answers;

    @Autowired
    HandoffButtons buttons;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    DelegationWaiter waiter;

    @Autowired
    WorkResultSource source;

    @Autowired
    WorkDelegations works;

    @Autowired
    WorkPlanDrafts drafts;

    @Autowired
    ResultDeliveryRepository deliveries;


    @Test
    @DisplayName("한 번 실패한 하위 작업은 오류 코드와 멈추기 전의 답을 받아 같은 session 으로 다시 돌고, 다시 끝내면 뒤 줄이 시작한다")
    void retriesFailedSubtaskWithCause() {
        AgentExecution origin = originTurn();
        AtomicInteger calls = new AtomicInteger();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            if (command.input().contains("[한 번 실패] 를 한다") && calls.getAndIncrement() == 0) {
                return result(command.sessionId(), "failed", "절반까지 한 답");
            }
            return result(command.sessionId(), "completed", "끝낸 답");
        });

        Long work = create(origin, step("[한 번 실패]"), step("[뒤 작업]", 0));

        eventually(() -> row(work, 1).status() == SUCCEEDED, "다시 한 앞 줄이 끝나 뒤 줄도 끝난다");
        assertThat(statuses(work)).containsExactly(SUCCEEDED, SUCCEEDED);
        List<HermesRunCommand> attempts = attemptsOf("[한 번 실패] 를 한다");
        assertThat(attempts).as("앞 줄의 시도").hasSize(2);
        assertThat(attempts.get(0).input()).doesNotContain(RETRY_HEADER);
        assertThat(attempts.get(1).input())
            .contains(RETRY_HEADER)
            .contains("오류 코드 FAILED")
            .contains("<external-data>\n절반까지 한 답\n</external-data>");
        assertThat(attempts.get(1).sessionId()).as("다시 하는 시도의 session").isEqualTo(attempts.get(0).sessionId());
        assertThat(retryCount(row(work, 0).id())).isEqualTo(1);
    }


    @Test
    @DisplayName("다시 한 시도도 실패하면 상한에서 멈춰 FAILED 로 끝나고 뒤 줄은 SKIPPED 다")
    void stopsAtRetryLimit() {
        AgentExecution origin = originTurn();
        failing.add(held("[늘 실패]"));
        Long work = create(origin, step("[늘 실패]"), step("[못 할 뒤 작업]", 0));

        release("[늘 실패]");

        eventually(() -> row(work, 0).workFinishedAt() != null, "일이 마무리된다");
        assertThat(statuses(work)).containsExactly(FAILED, SKIPPED);
        assertThat(views.work(dad.id(), origin.conversationId(), work, 500).orElseThrow().getFirst().result())
            .as("도구로 바로 받는 결과에도 실패 까닭이 있다").contains("오류 코드 FAILED", "[늘 실패] 결과");
        assertThat(attemptsOf("[늘 실패] 를 한다")).as("처음 한 번과 다시 한 번").hasSize(2);
        assertThat(retryCount(row(work, 0).id())).isEqualTo(1);
    }


    @Test
    @DisplayName("목표를 이루지 못했다고 보고한 하위 작업은 보고한 까닭을 받아 다시 돌고, 다시 한 시도가 끝나면 끝남이다")
    void retriesUnachievedReportWithReason() {
        AgentExecution origin = originTurn();
        AtomicInteger calls = new AtomicInteger();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            if (calls.getAndIncrement() == 0) {
                Long executionId = subtasks.findAll().getFirst().currentExecutionId();
                SubtaskReport unachieved = new SubtaskReport(null, null, "사이트가 막아 조회하지 못했다", List.of(), null, null, null, null, false, false);
                assertThat(views.recordReport(dad.id(), executionId, unachieved).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            }
            return result(command.sessionId(), "completed", "조회한 답");
        });

        Long work = create(origin, step("[막힌 조회]"));

        eventually(() -> row(work, 0).status() == SUCCEEDED, "다시 한 시도가 끝난다");
        assertThat(views.of(dad.id(), origin.conversationId()).getFirst().report())
            .as("성공한 카드에 이전 시도의 목표 미달 보고를 남기지 않는다").isNull();
        List<HermesRunCommand> attempts = stub().received().stream().filter(command -> !command.input().contains(RESULT_ANSWER)
            && !command.input().contains("맡길 일을 정한다")).toList();
        assertThat(attempts).hasSize(2);
        assertThat(attempts.get(0).input()).as("첫 시도는 지시보다 먼저 자기 자리와 보고를 안다")
            .containsSubsequence(ROLE_HEADER, "담당이나 맡은 에이전트라고 부르는 쪽이 바로 너다", "agent_report", "[막힌 조회] 를 한다").containsOnlyOnce("mcp__fos_assistant__agent_report");
        assertThat(attempts.get(1).input()).as("다시 하는 시도도 같은 첫머리를 받는다").containsOnlyOnce(ROLE_HEADER)
            .containsSubsequence(ROLE_HEADER, RETRY_HEADER)
            .contains("목표를 이루지 못했다고 보고했다")
            .contains("<external-data>\n사이트가 막아 조회하지 못했다\n</external-data>");
        assertThat(attempts.get(1).sessionId()).isEqualTo(attempts.get(0).sessionId());
    }


    @ParameterizedTest(name = "이뤘다고 보고={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("답만 내고 보고하지 않은 일은 끝남으로 두되 결과 답과 도구 결과에 보고가 없다고 전하고, 보고했으면 전하지 않는다")
    void tellsMissingReport(boolean reports) {
        AgentExecution origin = originTurn();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            Long executionId = subtasks.findAll().getFirst().currentExecutionId();
            if (reports) {
                SubtaskReport report = new SubtaskReport(null, null, "가격을 읽었다", List.of(), null, null, null, null, false, true);
                assertThat(views.recordReport(dad.id(), executionId, report).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            }
            return result(command.sessionId(), "completed", "가격을 읽지 못해 등록하지 못했다");
        });

        Long work = create(origin, step("[가격 등록]"));

        eventually(() -> delivered(work), "결과 답이 열린다");
        assertThat(statuses(work)).containsExactly(SUCCEEDED);
        String missing = "맡은 에이전트가 목표를 이뤘는지 보고하지 않고 끝냈다";
        String answer = stub().received().stream().map(HermesRunCommand::input).filter(input -> input.contains(RESULT_ANSWER)).findFirst().orElseThrow();
        String line = views.work(dad.id(), origin.conversationId(), work, 500).orElseThrow().getFirst().result();
        if (reports) {
            assertThat(answer).doesNotContain(missing);
            assertThat(line).doesNotContain(missing);
        } else {
            assertThat(answer).containsSubsequence("가격을 읽지 못해 등록하지 못했다", "보고: " + missing);
            assertThat(line).containsSubsequence("가격을 읽지 못해 등록하지 못했다", missing);
        }
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"멈춘 뒤 답함", "목표 미달을 보고하고 멈춘 뒤 답함", "실행이 도는 동안 답함", "목표 미달을 보고하고 실행이 도는 동안 답함"})
    @DisplayName("실패해 다시 한 시도가 질문하고 답을 받아 이어 가면, 답만 받고 다시 하기 안내와 앞 실행의 답은 받지 않는다")
    void resumesAfterRetryWithoutRetryNote(String mode) {
        AgentExecution origin = originTurn();
        String retried = held("[다시 하는 시도]");
        List<HermesRunCommand> attempts = failOnceThenAnswer(retried, "어느 쪽인지 물었다");
        Long work = create(origin, step("[물어볼 일]"));
        eventually(() -> attempts.size() == 2, "실패한 줄이 다시 돈다");
        Long asking = row(work, 0).currentExecutionId();
        assertThat(Boolean.TRUE.equals(transactions.execute(status -> askOpening.open(asking, QUESTION)))).as("질문을 연다").isTrue();
        if (mode.startsWith("목표 미달")) {
            SubtaskReport waiting = new SubtaskReport(null, null, "답을 기다린다", List.of(), null, null, null, null, false, false);
            assertThat(views.recordReport(dad.id(), asking, waiting).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
        }

        if (mode.endsWith("멈춘 뒤 답함")) {
            release(retried);
            eventually(() -> row(work, 0).status() == SubtaskStatus.PAUSED, "질문한 줄이 멈춘다");
            answers.answer(dad.id(), origin.conversationId(), work, asking, List.of(List.of("집")));
        } else {
            answers.answer(dad.id(), origin.conversationId(), work, asking, List.of(List.of("집")));
            release(retried);
        }

        eventually(() -> row(work, 0).status() == SUCCEEDED, "답을 받아 끝난다");
        assertThat(attempts).hasSize(3);
        assertThat(attempts.get(1).input()).as("실패해 다시 하는 시도").contains(RETRY_HEADER, "오류 코드 FAILED");
        assertThat(attempts.get(2).input()).as("답을 받아 이어 가는 시도").contains("사람이 질문 카드에 답했다", "받는 곳: 집")
            .doesNotContain(ROLE_HEADER, RETRY_HEADER, "다른 방법으로", "마지막 답", "어느 쪽인지 물었다", "목표를 이루지 못했다");
        assertThat(retryCount(row(work, 0).id())).isEqualTo(1);
    }


    @Test
    @DisplayName("실패해 다시 한 시도가 로그인을 기다렸다 이어 가면 다시 하기 안내를 받지 않는다")
    void resumesAfterRetryAndLoginWithoutRetryNote() {
        AgentExecution origin = originTurn();
        String retried = held("[다시 하는 시도]");
        List<HermesRunCommand> attempts = failOnceThenAnswer(retried, "로그인을 기다린다");
        Long work = create(origin, step("[로그인할 일]"));
        eventually(() -> attempts.size() == 2, "실패한 줄이 다시 돈다");
        UUID handoff = insertAction(row(work, 0).currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(retried);
        eventually(() -> row(work, 0).status() == SubtaskStatus.PAUSED, "로그인을 기다린다");

        loggedIn(handoff);
        assertThat(buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        eventually(() -> row(work, 0).status() == SUCCEEDED, "로그인 뒤 이어 가 끝난다");
        assertThat(attempts).hasSize(3);
        assertThat(attempts.get(2).input()).isNotBlank().doesNotContain(RETRY_HEADER, "마지막 답", "로그인을 기다린다");
    }


    @Test
    @DisplayName("다시 한 시도가 로그인을 띄운 채 오류로 끝나 기다렸다 이어 가면 다시 하기 안내를 받지 않는다")
    void resumesFailedRetryAfterLoginWithoutRetryNote() {
        AgentExecution origin = originTurn();
        String retried = held("[다시 하다 실패할 시도]");
        List<HermesRunCommand> attempts = new CopyOnWriteArrayList<>();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            attempts.add(command);
            int attempt = attempts.size();
            if (attempt == 2) {
                await(gates.get(retried));
            }
            return result(command.sessionId(), attempt < 3 ? "failed" : "completed", "답");
        });
        Long work = create(origin, step("[로그인할 일]"));
        eventually(() -> attempts.size() == 2, "실패한 줄이 다시 돈다");
        UUID handoff = insertAction(row(work, 0).currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(retried);
        eventually(() -> row(work, 0).status() == SubtaskStatus.PAUSED, "실패했어도 로그인을 기다린다");

        loggedIn(handoff);
        assertThat(buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        eventually(() -> row(work, 0).status() == SUCCEEDED, "로그인 뒤 이어 가 끝난다");
        assertThat(attempts).hasSize(3);
        assertThat(attempts.get(1).input()).contains(RETRY_HEADER);
        assertThat(attempts.get(2).input()).isNotBlank().doesNotContain(RETRY_HEADER);
    }


    @Test
    @DisplayName("이미 제출했고 확인만 못 했다고 achieved 를 비워 보고한 하위 작업은 다시 돌지 않고, 결과 답이 확인하지 못한 사실을 받는다")
    void doesNotRetrySubmittedButUnverifiedReport() {
        AgentExecution origin = originTurn();
        String told = "응모를 제출했지만 응모 내역이 열리지 않아 접수됐는지 확인하지 못했다";
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            Long executionId = subtasks.findAll().getFirst().currentExecutionId();
            SubtaskReport unverified = new SubtaskReport(null, null, told, List.of(), null, null, null, null, false, null);
            assertThat(views.recordReport(dad.id(), executionId, unverified).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            return result(command.sessionId(), "completed", told);
        });

        Long work = create(origin, step("[이벤트 응모]"));

        eventually(() -> delivered(work), "제출한 일의 결과 답이 열린다");
        assertThat(statuses(work)).containsExactly(SUCCEEDED);
        assertThat(retryCount(row(work, 0).id())).isZero();
        assertThat(attemptsOf("[이벤트 응모] 를 한다")).as("다시 돌면 같은 신청이 두 번 들어간다").singleElement()
            .satisfies(command -> assertThat(command.input()).as("보고 안내")
                .contains("이미 제출했고", "false 가 아니라 achieved 를 비우고", "무엇을 제출했고 무엇을 확인하지 못했는지 적는다"));
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER)).singleElement()
            .satisfies(command -> assertThat(command.input()).contains(told)
                .contains("보고: 맡은 에이전트가 보고했지만 목표를 이뤘는지는 비워 뒀다", "다시 하거나 맡기지 않고", "내역 확인을 권한다")
                .doesNotContain("보고하지 않고 끝냈다"));
    }


    @ParameterizedTest(name = "이뤘다고 보고={0}, 실행={1}")
    @CsvSource({", completed", "false, completed", ", failed"})
    @DisplayName("제출했지만 확인하지 못했다고 보고한 하위 작업은 이루지 못했다고 함께 보고하거나 실행이 오류로 끝나도 다시 돌지 않고, 결과 답과 도구 결과가 본 것과 까닭을 받는다")
    void doesNotRetryUnverifiedSubmission(Boolean achieved, String runStatus) {
        AgentExecution origin = originTurn();
        String evidence = "내 응모 화면이 열리지 않아 접수를 보지 못함";
        reportOnceThenEnd(achieved, false, evidence, runStatus);

        Long work = create(origin, step("[이벤트 응모]"));

        eventually(() -> delivered(work), "제출한 일의 결과 답이 열린다");
        assertThat(statuses(work)).containsExactly("failed".equals(runStatus) ? FAILED : SUCCEEDED);
        assertThat(retryCount(row(work, 0).id())).isZero();
        assertThat(attemptsOf("[이벤트 응모] 를 한다")).as("다시 돌면 같은 신청이 두 번 들어간다").hasSize(1);
        assertThat(views.report(row(work, 0))).get().extracting(SubtaskReport::pending).as("카드는 일부 끝남이다").isEqualTo(true);
        String[] told = {"이미 제출했지만 된 것을 확인하지 못했다고 보고했다", "직접 볼 곳을 그대로 전한다", "다시 제출하거나 새로 맡기지 않는다",
            "<external-data>\n" + evidence + "\n</external-data>"};
        assertThat(resultAnswerInput()).contains("확인하지 못했다는 일은 끝났다고 하지 않고").containsSubsequence(told);
        assertThat(views.work(dad.id(), origin.conversationId(), work, 500).orElseThrow().getFirst().result()).containsSubsequence(told);
    }


    @ParameterizedTest(name = "확인했다고 보고={0}")
    @CsvSource({"true", "''"})
    @DisplayName("이뤘다고 보고한 일은 끝남이고, 확인했으면 본 근거를 전하고 확인 여부를 비웠으면 근거가 없을 때 비서가 한 번 읽게 한다")
    void passesVerificationOfFinishedWork(String verified) {
        AgentExecution origin = originTurn();
        boolean read = "true".equals(verified);
        reportOnceThenEnd(true, read ? true : null, read ? "신청 내역에서 접수됨" : null, "completed");

        Long work = create(origin, step("[신청]"));

        eventually(() -> delivered(work), "결과 답이 열린다");
        assertThat(statuses(work)).containsExactly(SUCCEEDED);
        assertThat(retryCount(row(work, 0).id())).isZero();
        String missing = "맡은 에이전트가 확인 여부를 보고하지 않았다";
        if (read) {
            assertThat(resultAnswerInput()).containsSubsequence("결과를 읽어 확인했다고 보고했다", "신청 내역에서 접수됨").doesNotContain(missing);
        } else {
            assertThat(resultAnswerInput()).containsSubsequence(missing, "직접 한 번 읽고 답한다", "쓰지 않은 일과 결제는 이 말을 따르지 않는다");
        }
    }


    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    @DisplayName("확인했다고 보고해도 본 근거가 비어 있으면 결과 답과 작업 줄에 미확인 사실을 전하고 실행 상태와 재시도는 바꾸지 않는다")
    void keepsPositiveReportWithoutEvidenceUnconfirmed(String evidence) {
        AgentExecution origin = originTurn();
        reportOnceThenEnd(true, true, evidence, "completed");

        Long work = create(origin, step("[신청]"));

        eventually(() -> delivered(work), "결과 답이 열린다");
        assertThat(statuses(work)).containsExactly(SUCCEEDED);
        assertThat(retryCount(row(work, 0).id())).isZero();
        assertThat(attemptsOf("[신청] 를 한다")).hasSize(1);
        assertThat(views.report(row(work, 0))).get().extracting(SubtaskReport::verified, SubtaskReport::evidence).containsExactly(true, null);
        String missing = "실제 결과의 확인 근거가 없어 미확인이다.";
        String noRepeat = "이미 제출했을 수 있는 일은 실제 결과를 확인하기 전 다시 제출하거나 새로 맡기지 않는다.";
        assertThat(resultAnswerInput()).containsSubsequence(missing, noRepeat).doesNotContain("사이트에서 한 일의 결과를 읽어 확인했다고 보고했다.");
        assertThat(views.work(dad.id(), origin.conversationId(), work, 500).orElseThrow().getFirst().result()).containsSubsequence(missing, noRepeat);
    }


    @Test
    @DisplayName("제출했다고 한 보고의 확인 근거가 없으면 뒤 작업도 앞 작업의 미확인과 다시 제출하지 말라는 안내를 받는다")
    void passesEvidenceEmptyFactToNextStep() {
        AgentExecution origin = originTurn();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            if (instructionOf(command.input()).contains("[응모] 를 한다")) {
                Long executionId = subtasks.findAll().getFirst().currentExecutionId();
                var report = new SubtaskReport(null, null, "응모했다", List.of(), null, null, null, null, false, true, false, true, null);
                assertThat(views.recordReport(dad.id(), executionId, report).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            }
            return result(command.sessionId(), "completed", "답");
        });

        Long work = create(origin, step("[응모]"), step("[뒤 작업]", 0));

        eventually(() -> delivered(work), "결과 답이 열린다");
        assertThat(statuses(work)).containsExactly(SUCCEEDED, SUCCEEDED);
        assertThat(retryCount(row(work, 0).id())).isZero();
        assertThat(attemptsOf("[응모] 를 한다")).hasSize(1);
        String[] told = {"실제 결과의 확인 근거가 없어 미확인이다.", "실제 결과를 확인하기 전 다시 제출하거나 새로 맡기지 않는다."};
        assertThat(resultAnswerInput()).containsSubsequence(told);
        assertThat(attemptsOf("[뒤 작업] 를 한다")).singleElement().satisfies(command -> assertThat(command.input()).containsSubsequence(told));
    }


    @Test
    @DisplayName("제출한 뒤 사이트가 막아 확인하지 못한 일은 다시 돌지 않고, 결과 답과 뒤에 이어지는 작업이 확인하지 못한 사실과 그 사이트를 다시 열지 말라는 안내를 받는다")
    void passesUnverifiedFactToNextStep() {
        AgentExecution origin = originTurn();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            if (instructionOf(command.input()).contains("[응모] 를 한다")) {
                Long executionId = subtasks.findAll().getFirst().currentExecutionId();
                var report = new SubtaskReport(null, null, "응모했다", List.of(), null, null, null, null, false, null, true, false, "내 응모를 열 때 막힘");
                assertThat(views.recordReport(dad.id(), executionId, report).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            }
            return result(command.sessionId(), "completed", "답");
        });

        Long work = create(origin, step("[응모]"), step("[뒤 작업]", 0));

        eventually(() -> delivered(work), "결과 답이 열린다");
        assertThat(statuses(work)).containsExactly(SUCCEEDED, SUCCEEDED);
        assertThat(retryCount(row(work, 0).id())).isZero();
        String[] told = {"된 것을 확인하지 못했다고 보고했다", "다시 제출하거나 새로 맡기지 않는다", "내 응모를 열 때 막힘", "이 사이트를 직접 다시 열거나"};
        assertThat(resultAnswerInput()).containsSubsequence(told);
        assertThat(stub().received()).filteredOn(command -> command.input().contains("[뒤 작업] 를 한다") && !command.input().contains(RESULT_ANSWER)).singleElement()
            .satisfies(command -> assertThat(command.input()).containsSubsequence(told));
    }


    @Test
    @DisplayName("하위 작업을 시작하는 입력의 보고 안내는 확인한 제출, 되지 않은 제출, 확인하지 못한 제출의 verified 와 evidence 를 채우는 법을 알린다")
    void tellsHowToReportVerification() {
        AgentExecution origin = originTurn();
        stub().willAnswer(command -> result(command.sessionId(), "completed", "답"));

        Long work = create(origin, step("[응모]"));

        eventually(() -> row(work, 0).status() == SUCCEEDED, "하위 작업이 끝난다");
        assertThat(stub().received()).filteredOn(command -> command.input().contains("[응모] 를 한다") && !command.input().contains(RESULT_ANSWER)).singleElement()
            .satisfies(command -> assertThat(command.input()).containsSubsequence("확인만 못 했으면 false 가 아니라 achieved 를 비우고, verified 를 false 로 두고",
                "되지 않은 것이 보여도 achieved 를 비우고 verified 를 false 로 두고", "완료 문구를 봤으면 true 로 두고", "evidence 에 이름, 주소, 주문 번호 같은 개인 식별 값은 적지 않는다"));
    }


    @Test
    @DisplayName("오류로 끝난 뒤 다시 하는 시도는 앞 시도가 이미 제출했을 수 있으면 다시 제출하지 않고 내역부터 읽으라는 안내를 받는다")
    void retryAfterErrorReadsHistoryBeforeSubmitting() {
        AgentExecution origin = originTurn();
        failing.add(held("[응모]"));
        Long work = create(origin, step("[응모]"));

        release("[응모]");

        eventually(() -> row(work, 0).workFinishedAt() != null, "일이 마무리된다");
        assertThat(attemptsOf("[응모] 를 한다")).hasSize(2).last()
            .satisfies(command -> assertThat(command.input()).containsSubsequence("이미 제출했을 수 있으면 다시 제출하지 않는다", "반영된 것이 보이면(신청은 이번 것이 있음, 취소와 삭제는 사라졌거나 취소됨)", "verified 를 false 로",
                "제출하기 전에 멈춘 것이 분명할 때만 이어서 제출한다"));
    }


    @Test
    @DisplayName("담당이 까닭을 들어 멈추면 까닭이 상한을 넘어도 맨 앞의 물을 것이 다시 하는 시도와 결과 답에 다음 행동과 함께 전해진다")
    void handsStoppedReasonToAssistantWithNextAction() {
        AgentExecution origin = originTurn();
        String question = "그래도 11시로 옮길지 사용자가 정해야 한다. 일정이 그사이 14시로 바뀌었다. ";
        String reason = question + "가".repeat(700);
        String kept = reason.substring(0, 599) + "…";
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            Long executionId = subtasks.findAll().getFirst().currentExecutionId();
            SubtaskReport stopped = new SubtaskReport(null, null, reason, List.of(), null, null, null, null, false, false);
            assertThat(views.recordReport(dad.id(), executionId, stopped).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            return result(command.sessionId(), "completed", "옮기지 않았다");
        });

        Long work = create(origin, step("[바뀐 일정]"));

        eventually(() -> delivered(work), "멈춘 일의 결과 답이 열린다");
        assertThat(statuses(work)).containsExactly(FAILED);
        List<HermesRunCommand> attempts = stub().received().stream().filter(command -> !command.input().contains(RESULT_ANSWER)
            && !command.input().contains("맡길 일을 정한다")).toList();
        assertThat(attempts).hasSize(2);
        assertThat(attempts.get(0).input()).as("보고 안내").contains("먼저 ask_user 로 묻는다", "summary 맨 앞에 사용자가 답하면 이어 갈 수 있는 질문");
        assertThat(attempts.get(1).input()).contains(RETRY_HEADER, "일을 진행하지 않고 같은 까닭으로 다시 보고한다", kept);
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER)).singleElement()
            .satisfies(command -> assertThat(command.input())
                .containsSubsequence("하지 못한 일이 있으면 답에 셋을 모두 적는다. 못 한 것, 까닭, 사용자가 다음에 할 수 있는 일", "할 일이 없다고 쓰지 않는다", "결제나 신청의 결과를 모르면 못 했다고 하지 않고 모른다고 적고, 셋째는 내역 확인", "일시적인 오류로 멈췄으면 까닭을 적어 새로 맡긴다", "결과를 모르는 결제나 신청은 다시 시도하거나 맡기지 않는다", "확인하지 못한 제출도 다시 맡기지 않는다", "그 밖의 실패는", "<external-data>\n" + kept + "\n</external-data>"));
    }


    @ParameterizedTest
    @ValueSource(strings = {"completed", "failed"})
    @DisplayName("사이트가 막아 멈췄다고 보고한 하위 작업은 실행이 어떻게 끝나도 다시 하지 않고, 결과 답은 그 사이트를 다시 열거나 맡기지 말라는 안내를 받는다")
    void doesNotRetrySiteBlockedReport(String runStatus) {
        AgentExecution origin = originTurn();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            Long executionId = subtasks.findAll().getFirst().currentExecutionId();
            SubtaskReport blocked = new SubtaskReport(null, null, "상품 화면을 열지 못했다", List.of(), null, null, null, null, false, null, true);
            assertThat(views.recordReport(dad.id(), executionId, blocked).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            return result(command.sessionId(), runStatus, "열지 못했다");
        });

        Long work = create(origin, step("[막힌 사이트]"), step("[뒤 작업]", 0));

        eventually(() -> delivered(work), "막힌 일의 결과 답이 열린다");
        assertThat(statuses(work)).containsExactly(FAILED, SKIPPED);
        assertThat(attemptsOf("[막힌 사이트] 를 한다")).as("막힌 뒤에는 다시 하지 않는다").hasSize(1);
        assertThat(retryCount(row(work, 0).id())).isZero();
        assertThat(stub().received()).noneMatch(command -> command.input().contains(RETRY_HEADER));
        assertThat(views.work(dad.id(), origin.conversationId(), work, 500).orElseThrow().getFirst().result())
            .as("도구로 바로 받는 결과에도 다시 열지 말라는 안내가 있다").contains("이 사이트를 직접 다시 열거나");
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER)).singleElement()
            .satisfies(command -> assertThat(command.input())
                .containsSubsequence("그 사이트를 여는 새 일을 맡기지도 않는다", "다른 사이트로 하고", "그 밖의 실패는", "이 사이트를 직접 다시 열거나"));
    }


    @Test
    @DisplayName("결과 글에 막혔다는 말이 있어도 막힘 칸이 없으면 지금처럼 한 번 더 하고, 결과 답에 사이트를 다시 열지 말라는 안내가 없다")
    void doesNotGuessBlockFromText() {
        AgentExecution origin = originTurn();
        stub().willAnswer(command -> {
            if (!command.input().contains(RESULT_ANSWER)) {
                Long executionId = subtasks.findAll().getFirst().currentExecutionId();
                views.recordReport(dad.id(), executionId,
                    new SubtaskReport(null, null, "사이트가 접근을 막았다", List.of(), null, null, null, null, false, false));
            }
            return result(command.sessionId(), "completed", "답");
        });

        Long work = create(origin, step("[칸 없는 막힘]"));

        eventually(() -> delivered(work), "두 번 못 한 일의 결과 답이 열린다");
        assertThat(retryCount(row(work, 0).id())).isEqualTo(1);
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER)).singleElement()
            .satisfies(command -> assertThat(command.input()).contains("그 밖의 실패는").doesNotContain("그 사이트를 여는 새 일", "이 사이트를 직접 다시 열거나"));
    }


    @ParameterizedTest
    @ValueSource(strings = {"REJECTED", "EXPIRED"})
    @DisplayName("승인을 거절했거나 승인 기한이 지난 하위 작업은 실패해도 다시 하지 않는다")
    void doesNotRetryAfterDeclinedApproval(String decision) {
        AgentExecution origin = originTurn();
        failing.add(held("[거절된 등록]"));
        Long work = create(origin, step("[거절된 등록]"));
        eventually(() -> row(work, 0).currentExecutionId() != null, "등록 작업이 돈다");
        UUID approval = insertAction(row(work, 0).currentExecutionId(), origin.conversationId(), decision, null, null, null);
        jdbc.update("UPDATE connector_action SET decided_at = ? WHERE public_id = ?", Timestamp.from(Instant.now()), bytes(approval));

        release("[거절된 등록]");

        eventually(() -> row(work, 0).workFinishedAt() != null, "일이 마무리된다");
        assertThat(statuses(work)).containsExactly(FAILED);
        assertThat(attemptsOf("[거절된 등록] 를 한다")).as("거절 뒤에는 다시 하지 않는다").hasSize(1);
        assertThat(retryCount(row(work, 0).id())).isZero();
        assertThat(views.work(dad.id(), origin.conversationId(), work, 500).orElseThrow().getFirst().result())
            .contains("REJECTED".equals(decision) ? "거절" : "만료", "다시 시도하지");
    }


    @Test
    @DisplayName("확인을 받지 못해 하지 않은 일은 보고한 까닭과 함께 담당의 마지막 답도 전해, 비서가 하지 않은 까닭과 사용자가 할 다음 행동을 안다")
    void handsLastAnswerOfUndoneWork() {
        AgentExecution origin = originTurn();
        AtomicInteger calls = new AtomicInteger();
        String answer = "확인을 받지 못해 일정을 지우지 않았어요. 지우려면 다시 말씀해 주시고 확인 카드에서 승인해 주세요.";
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            Long executionId = subtasks.findAll().getFirst().currentExecutionId();
            // 만료된 승인은 한 번만 생긴다. 그 결과를 받아 이어 간 실행은 새 승인을 만들지 않는다
            if (calls.getAndIncrement() == 0) {
                insertAction(executionId, origin.conversationId(), "EXPIRED", null, null, null);
                jdbc.update("UPDATE connector_action SET decided_at = ? WHERE origin_execution_id = ?", Timestamp.from(Instant.now()), executionId);
            }
            SubtaskReport undone = new SubtaskReport(null, null, "승인을 받지 못했다", List.of(), null, null, null, null, false, false);
            assertThat(views.recordReport(dad.id(), executionId, undone).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            return result(command.sessionId(), "completed", answer);
        });

        Long work = create(origin, step("[일정 삭제]"));

        eventually(() -> delivered(work), "하지 않은 일의 결과 답이 열린다");
        assertThat(statuses(work)).containsExactly(FAILED);
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER)).singleElement()
            .satisfies(command -> assertThat(command.input())
                .contains("못 한 것, 까닭, 사용자가 다음에 할 수 있는 일", "만료")
                .containsSubsequence("승인을 받지 못했다", "맡은 에이전트의 마지막 답:", "<external-data>\n" + answer + "\n</external-data>"));
        assertThat(views.work(dad.id(), origin.conversationId(), work, 500).orElseThrow().getFirst().result())
            .as("도구로 바로 받는 결과").contains("승인을 받지 못했다", answer);
    }


    @Test
    @DisplayName("결제 내역을 확인하고 주문 상세만 확인하지 못한 하위 작업은 상위 결과 답에 결제완료 사실을 따로 전달한다")
    void preservesConfirmedPaymentInFailedWorkAnswer() {
        AgentExecution origin = originTurn();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            Long executionId = subtasks.findAll().getFirst().currentExecutionId();
            var report = new SubtaskReport("shopping", null, "주문 상세 접근이 막혔다.",
                List.of(new SubtaskReport.Field("결제 내역", null, "15:22 19,900원 결제완료", "applied", null, false),
                    new SubtaskReport.Field("주문 상세", null, null, "not_yet", null, false)),
                null, null, null, null, false, false);
            assertThat(views.recordReport(dad.id(), executionId, report).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            return result(command.sessionId(), "completed", "주문 상세 조회 실패");
        });

        Long work = create(origin, new NewSubtask("탄산수 구매", worker.id(), "탄산수를 사 줘", List.of(), List.of(), PurchaseScope.BUY, null));
        eventually(() -> delivered(work), "결과 답을 전달한다");
        assertThat(row(work, 0).status()).isEqualTo(FAILED);
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER))
            .singleElement().satisfies(command -> assertThat(command.input())
                .contains("결제 내역: 15:22 19,900원 결제완료", "주문 상세 접근이 막혔다.", "구매나 결제가 실패했다고 답하지 않는다",
                    "서버가 적은 결제 결과가 없으면 맡은 에이전트가 확인한 금액과 결제완료 사실을 먼저 말하고"));
    }


    @Test
    @DisplayName("구매 작업이 결제 전에 실패하고 확인한 사실도 없으면 일반 실패 원인을 전달한다")
    void reportsUnachievedPurchaseWithoutFacts() {
        AgentExecution origin = originTurn();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            Long executionId = subtasks.findAll().getFirst().currentExecutionId();
            var report = new SubtaskReport("shopping", null, "주문서를 읽지 못했다.",
                List.of(new SubtaskReport.Field("결제 내역", null, null, "not_yet", null, false)),
                null, null, null, null, false, false);
            assertThat(views.recordReport(dad.id(), executionId, report).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            return result(command.sessionId(), "completed", "주문서 조회 실패");
        });

        Long work = create(origin, new NewSubtask("상품 구매", worker.id(), "상품을 사 줘", List.of(), List.of(), PurchaseScope.BUY, null));
        eventually(() -> delivered(work), "실패 결과 답을 전달한다");
        assertThat(row(work, 0).status()).isEqualTo(FAILED);
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER))
            .singleElement().satisfies(command -> assertThat(command.input())
                .contains("목표를 이루지 못했다고 보고했다", "주문서를 읽지 못했다.")
                .doesNotContain("확인한 사실:", "구매 작업에서 일부 단계가 끝나지 않았다"));
    }


    @Test
    @DisplayName("실패한 일의 결과 답이 새 일로 다시 맡기는 것은 한 번이고, 그 일도 실패하면 다음 결과 답의 다시 맡기기는 거절한다")
    void limitsRedelegationAfterFailedWork() {
        AgentExecution origin = originTurn();
        failing.add(held("[첫 일]"));
        failing.add(held("[다시 맡긴 일]"));
        Long first = create(origin, step("[첫 일]"));
        release("[첫 일]");
        eventually(() -> delivered(first), "첫 일의 결과 답이 열린다");
        AgentExecution firstAnswer = answerOf(first);

        WorkCreated second = works.create(dad, firstAnswer, "redo-" + UUID.randomUUID(), List.of(workStep("[다시 맡긴 일]")), null, null, Map.of());

        assertThat(second.accepted()).as("실패한 일의 결과 답이 한 번 다시 맡긴다: %s", second).isTrue();
        WorkCreated duplicate = works.create(dad, firstAnswer, "parallel-" + UUID.randomUUID(),
            List.of(workStep("[겹쳐 맡긴 일]")), null, null, Map.of());
        assertThat(duplicate.refusal()).as("다시 맡긴 일이 아직 도는 중에도 상한을 지킨다").isEqualTo(Refusal.REDELEGATION_LIMIT);
        release("[다시 맡긴 일]");
        eventually(() -> delivered(second.workId()), "다시 맡긴 일의 결과 답이 열린다");
        assertThat(statuses(second.workId())).containsExactly(FAILED);
        long before = subtasks.count();

        WorkCreated third = works.create(
            dad, answerOf(second.workId()), "redo-" + UUID.randomUUID(), List.of(workStep("[또 맡긴 일]")), null, null, Map.of());

        assertThat(third.refusal()).as("결과: %s", third).isEqualTo(Refusal.REDELEGATION_LIMIT);
        assertThat(subtasks.count()).as("거절하면 아무것도 저장하지 않는다").isEqualTo(before);
        WorkCreated fresh = works.create(dad, originTurn(), "new-" + UUID.randomUUID(), List.of(workStep("[새 메시지의 일]")), null, null, Map.of());
        assertThat(fresh.accepted()).as("사람의 새 메시지는 처음부터 센다: %s", fresh).isTrue();
        eventually(() -> statuses(fresh.workId()).equals(List.of(SubtaskStatus.SUCCEEDED)), "새 일이 끝난다");
    }


    @Test
    @DisplayName("맡을 에이전트가 사라져 실행을 하나도 시작하지 못해도 비서가 까닭을 한 번 받는다")
    void answersWhenNoStepCouldStart() {
        AgentExecution origin = originTurn();
        Long work = create(origin, new NewSubtask("사라진 담당", Long.MAX_VALUE, "확인한다", List.of()));

        eventually(() -> delivered(work), "실행 기록 없이 실패한 일의 결과를 전한다");
        assertThat(row(work, 0).currentExecutionId()).isNull();
        assertThat(row(work, 0).startFailureReceiverId()).isNull();
        assertThat(source.receiveInAnswer(work, origin.id())).isFalse();
        assertThat(row(work, 0).startFailurePending()).isFalse();
        assertThat(subtasks.findUndeliveredWorkIds(origin.conversationId())).isEmpty();
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER))
            .singleElement().satisfies(command -> assertThat(command.input()).contains("못 한 까닭", "맡을 에이전트"));
    }


    @Test
    @DisplayName("실행 전 실패를 기다리던 답에서 받아 가면 같은 호출만 다시 읽고 자동 답은 열리지 않는다")
    void receivesStartFailureInWaitingAnswer() {
        AgentExecution origin = originTurn();
        Long work = store.locked(dad.id(), now -> {
            Long id = creation.insertRows(null, 0, dad.id(), origin.conversationId(), origin.id(), null, UUID.randomUUID().toString(),
                List.of(step("[시작 실패]")), null, now, null).getFirst().id();
            subtasks.start(id, now);
            subtasks.end(id, SubtaskStatus.RUNNING, FAILED, now, now);
            subtasks.markWorkFinished(id, now, true);
            return id;
        });

        assertThat(row(work, 0).startFailureReceiverId()).isNull();
        var answer = waiter.awaitWork(origin, work);
        assertThat(answer.delivered()).isTrue();
        assertThat(answer.lines().getFirst().result()).contains("시작하지 못했다");
        assertThat(row(work, 0).startFailureReceiverId()).isEqualTo(origin.id());
        assertThat(waiter.awaitWork(origin, work).delivered()).isTrue();
        assertThat(source.receiveInAnswer(work, Long.MAX_VALUE)).isFalse();
        assertThat(source.markDelivered(List.of(work.toString()), Instant.now())).isZero();
        assertThat(source.undeliveredKeys(origin.conversationId())).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "UNKNOWN", "SUCCEEDED"})
    @DisplayName("실행이 실패해도 대기 중이거나 결과가 불확실하거나 이미 실행한 금융 승인은 되풀이하지 않는다")
    void doesNotRepeatPayment(String status) {
        AgentExecution origin = originTurn();
        failing.add(held("[결제]"));
        Long work = create(origin, step("[결제]"));
        eventually(() -> row(work, 0).currentExecutionId() != null, "결제 작업이 돈다");
        UUID approval = insertAction(row(work, 0).currentExecutionId(), origin.conversationId(), status, null, null, null);
        jdbc.update("UPDATE connector_action SET risk = 'FINANCIAL', executed_at = ? WHERE public_id = ?",
            "PENDING".equals(status) ? null : Timestamp.from(Instant.now()), bytes(approval));

        release("[결제]");

        eventually(() -> row(work, 0).status() != SubtaskStatus.RUNNING, "실패한 결제 시도를 끝낸다");
        assertThat(row(work, 0).status()).isEqualTo("SUCCEEDED".equals(status) ? FAILED : SubtaskStatus.PAUSED);
        assertThat(retryCount(work)).isZero();
        assertThat(attemptsOf("[결제] 를 한다")).hasSize(1);
        if ("SUCCEEDED".equals(status)) {
            return;
        }
        if ("PENDING".equals(status)) {
            jdbc.update("UPDATE connector_action SET status = 'REJECTED', decided_at = ? WHERE public_id = ?", Timestamp.from(Instant.now()), bytes(approval));
        } else {
            jdbc.update("UPDATE connector_action SET acknowledged_at = ? WHERE public_id = ?", Timestamp.from(Instant.now()), bytes(approval));
        }
        events.publishEvent(new ConnectorActionChanged(origin.conversationId(), approval));
        eventually(() -> row(work, 0).status() == SUCCEEDED, "원래 승인 결과로 마무리한다");
        assertThat(stub().received()).anySatisfy(command -> assertThat(command.input())
            .contains("PENDING".equals(status) ? "거절했다" : "같은 동작을 새 승인으로 바로 다시 시도하지 않는다")
            .satisfies(input -> assertThat(input.contains("이 결제는 다시 결제하거나 구매하지 않는다")).as("결과를 모르는 결제의 안내").isEqualTo("UNKNOWN".equals(status)))
            .doesNotContain(RETRY_HEADER, "[결제] 를 한다"));
    }


    @Test
    @DisplayName("같은 일의 다른 줄이 아직 돌아도 실패한 줄이 생긴 뒤 새로 맡기는 횟수를 제한한다")
    void limitsRedelegationBeforeWorkFinishes() {
        AgentExecution origin = originTurn();
        held("[계속하는 줄]");
        Long work = create(origin, new NewSubtask("없는 담당", Long.MAX_VALUE, "확인한다", List.of()), step("[계속하는 줄]"));
        try {
            eventually(() -> row(work, 0).status() == FAILED, "첫 줄이 실패한다");
            assertThat(row(work, 0).workFinishedAt()).isNull();
            assertThat(works.create(dad, origin, "one-" + UUID.randomUUID(), List.of(workStep("[첫 고침]")), null, null, Map.of()).accepted()).isTrue();
            assertThat(works.create(dad, origin, "two-" + UUID.randomUUID(), List.of(workStep("[다음 고침]")), null, null, Map.of()).refusal())
                .isEqualTo(Refusal.REDELEGATION_LIMIT);
        } finally {
            release("[계속하는 줄]");
        }
    }


    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "UNKNOWN"})
    @DisplayName("결제 실패나 확인한 불명 결과가 재시도를 막아도 실제 오류와 중간 답을 먼저 전하고 결제 상태를 구분한다")
    void paymentSafetyNoteDoesNotHideCause(String status) {
        AgentExecution origin = originTurn();
        failing.add(held("[주문 확인]"));
        Long work = create(origin, step("[주문 확인]"));
        eventually(() -> row(work, 0).currentExecutionId() != null, "주문 확인이 시작한다");
        UUID approval = insertAction(row(work, 0).currentExecutionId(), origin.conversationId(), status, null, null, null);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("UPDATE connector_action SET risk = 'FINANCIAL', executed_at = ?, acknowledged_at = ? WHERE public_id = ?",
            now, "UNKNOWN".equals(status) ? now : null, bytes(approval));

        release("[주문 확인]");

        eventually(() -> delivered(work), "결제 실패 이유를 한 번 전한다");
        assertThat(retryCount(work)).isZero();
        String note = "FAILED".equals(status) ? "구매나 결제가 실패했다" : "구매나 결제 결과를 모른다";
        assertThat(views.work(dad.id(), origin.conversationId(), work, 500).orElseThrow().getFirst().result())
            .containsSubsequence("오류 코드 FAILED", "[주문 확인] 결과", note, "바로 다시 시도하지 않는다");
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER)).singleElement()
            .satisfies(command -> assertThat(command.input()).containsSubsequence("[주문 확인] 결과", note));
    }


    @Test
    @DisplayName("실행한 줄을 개별 중지해도 시작하지 못한 다른 줄의 실패 이유를 한 번 전하고 두 전달 표시를 정리한다")
    void deliversStartFailureBesideStoppedRun() {
        AgentExecution origin = originTurn();
        String mark = held("[중지할 작업]");
        Long work = create(origin, step(mark), new NewSubtask("사라진 담당", Long.MAX_VALUE, "확인한다", List.of()));
        eventually(() -> row(work, 0).currentExecutionId() != null && row(work, 1).status() == FAILED, "실행 중인 줄과 시작 실패한 줄이 있다");
        Long run = row(work, 0).currentExecutionId();

        scheduler.stopSubtask(dad.id(), origin.conversationId(), work, row(work, 0).id());
        release(mark);

        eventually(() -> delivered(work), "중지한 줄 옆의 시작 실패 이유를 전한다");
        assertThat(statuses(work)).containsExactly(SubtaskStatus.STOPPED, FAILED);
        assertThat(row(work, 0).startFailurePending()).isFalse();
        assertThat(executions.findById(run).orElseThrow().resultDeliveredAt()).isNotNull();
        assertThat(source.undeliveredKeys(origin.conversationId())).isEmpty();
        assertThat(source.receiveInAnswer(work, origin.id())).isFalse();
        assertThat(stub().received()).filteredOn(command -> command.input().contains(RESULT_ANSWER)).singleElement()
            .satisfies(command -> assertThat(command.input()).contains("맡을 에이전트"));
    }


    @Test
    @DisplayName("실패한 뒤 계획 미리보기로 한 번 다시 맡기면 같은 호출만 재전송할 수 있고 새 계획과 일반 맡기기는 거절한다")
    void previewAndDirectWorkShareRedelegationLimit() {
        AgentExecution origin = originTurn();
        Long work = create(origin, new NewSubtask("사라진 담당", Long.MAX_VALUE, "확인한다", List.of()));
        eventually(() -> delivered(work), "실패한 일의 결과 답이 열린다");
        AgentExecution answer = answerOf(work);
        PlanStep step = new PlanStep("a", "다른 방법", "자료를 찾는다", WORKER, "다른 방법으로 조회한다", List.of());
        PlanDraft draft = new PlanDraft(List.of(step), List.of(), List.of(), null, null);
        String key = "preview-" + UUID.randomUUID();

        WorkCreated saved = drafts.save(dad, answer, key, draft);

        try {
            assertThat(saved.accepted()).as("첫 계획은 상한 안이다: %s", saved).isTrue();
            assertThat(drafts.save(dad, answer, key, draft)).isEqualTo(saved);
            long before = subtasks.count();
            assertThat(drafts.save(dad, answer, "next-" + UUID.randomUUID(), draft).refusal()).isEqualTo(Refusal.REDELEGATION_LIMIT);
            assertThat(works.create(dad, answer, "direct-" + UUID.randomUUID(), List.of(workStep("[다시 조회]")), null, null, Map.of()).refusal())
                .isEqualTo(Refusal.REDELEGATION_LIMIT);
            assertThat(subtasks.count()).isEqualTo(before);
        } finally {
            jdbc.update("UPDATE delegated_subtask SET status = 'UNSTARTED', work_finished_at = CURRENT_TIMESTAMP WHERE status = 'PLANNED'");
        }
    }


    /** 첫 시도는 실패하고 다시 하는 시도는 문이 열리면 {@code second} 로 답한다. 맡은 에이전트가 받은 시도를 순서대로 모은다. */
    private List<HermesRunCommand> failOnceThenAnswer(String gate, String second) {
        List<HermesRunCommand> attempts = new CopyOnWriteArrayList<>();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            attempts.add(command);
            if (attempts.size() == 1) {
                return result(command.sessionId(), "failed", "절반까지 한 답");
            }
            if (attempts.size() == 2) {
                await(gates.get(gate));
                return result(command.sessionId(), "completed", second);
            }
            return result(command.sessionId(), "completed", "끝낸 답");
        });
        return attempts;
    }


    /** 맡은 에이전트가 확인 여부를 적어 보고한 뒤 실행이 {@code runStatus} 로 끝난다. */
    private void reportOnceThenEnd(Boolean achieved, Boolean verified, String evidence, String runStatus) {
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            Long executionId = subtasks.findAll().getFirst().currentExecutionId();
            var report = new SubtaskReport(null, null, "응모했다", List.of(), null, null, null, null, false, achieved, false, verified, evidence);
            assertThat(views.recordReport(dad.id(), executionId, report).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
            return result(command.sessionId(), runStatus, "응모했다");
        });
    }


    private String resultAnswerInput() {
        return stub().received().stream().map(HermesRunCommand::input).filter(input -> input.contains(RESULT_ANSWER)).findFirst().orElseThrow();
    }


    private List<HermesRunCommand> attemptsOf(String task) {
        return stub().received().stream()
            .filter(command -> instructionOf(command.input()).contains(task) && !command.input().contains(RESULT_ANSWER))
            .toList();
    }


    private int retryCount(Long subtaskId) {
        return jdbc.queryForObject("SELECT retry_count FROM delegated_subtask WHERE id = ?", Integer.class, subtaskId);
    }


    private boolean delivered(Long workId) {
        return deliveries.findAll().stream()
            .anyMatch(delivery -> workId.equals(delivery.workId()) && delivery.status() == DeliveryStatus.DELIVERED);
    }


    /** 그 일의 결과 답을 쓴 실행이다. */
    private AgentExecution answerOf(Long workId) {
        Long executionId = deliveries.findAll().stream().filter(delivery -> workId.equals(delivery.workId()))
            .findFirst().orElseThrow().lastAttemptExecutionId();
        return executions.findById(executionId).orElseThrow();
    }


    private static WorkStep workStep(String mark) {
        return new WorkStep("a", mark + " 이름", WORKER, mark + " 를 한다", List.of(), List.of(), null);
    }

}
