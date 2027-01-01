package com.bifos.assistant.admin.quality.presentation;

import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.quality.application.EvalResponseTimes;
import com.bifos.assistant.quality.application.dto.EvalResponseTimeRow;
import com.bifos.assistant.admin.quality.application.BrowserGuideReport;
import com.bifos.assistant.admin.quality.application.dto.BrowserGuideReportView;
import com.bifos.assistant.admin.quality.application.TaskOutcomeReport;
import com.bifos.assistant.admin.quality.application.dto.TaskOutcomeReportView;
import com.bifos.assistant.admin.quality.application.ToolDenialReport;
import com.bifos.assistant.admin.quality.application.dto.ToolDenialReportView;
import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.CheckModelView;
import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.ChooseCheckModelRequest;
import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.EvaluationUserView;
import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.PrepareEvaluationUserRequest;
import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.StartEvalRequest;
import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.StartScenarioRequest;
import com.bifos.assistant.quality.application.dto.ScenarioDefinitionView;
import com.bifos.assistant.quality.application.dto.ScenarioPage;
import com.bifos.assistant.quality.application.dto.ScenarioRunView;
import com.bifos.assistant.quality.application.dto.StartedScenario;
import com.bifos.assistant.shared.web.OpensRun;
import com.bifos.assistant.quality.application.DeployCheckService;
import com.bifos.assistant.quality.application.EvalService;
import com.bifos.assistant.quality.application.EvaluationUserService;
import com.bifos.assistant.quality.application.dto.EvalBundleView;
import com.bifos.assistant.quality.application.dto.EvalMessageView;
import com.bifos.assistant.quality.application.dto.EvalPage;
import com.bifos.assistant.quality.application.dto.EvalView;
import com.bifos.assistant.quality.application.dto.StartedEval;
import com.bifos.assistant.quality.application.dto.DeployCheckPage;
import com.bifos.assistant.quality.application.dto.DeployCheckView;
import com.bifos.assistant.quality.application.dto.StartedDeployCheck;
import com.bifos.assistant.quality.checkmodel.application.CheckModelSettings;
import com.bifos.assistant.quality.overview.application.EvalOverviewService;
import com.bifos.assistant.quality.overview.application.EvalQuestionHistory;
import com.bifos.assistant.quality.overview.application.dto.EvalComparison;
import com.bifos.assistant.quality.overview.application.dto.EvalOverview;
import com.bifos.assistant.quality.overview.application.dto.EvalOverviewSource;
import com.bifos.assistant.quality.overview.application.dto.EvalQuestionDetail;
import com.bifos.assistant.quality.overview.application.dto.EvalQuestionRow;
import com.bifos.assistant.quality.upload.application.EvalImportTokens;
import com.bifos.assistant.quality.upload.application.dto.EvalImportTokenState;
import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.WriteEvalImportTokenRequest;
import com.bifos.assistant.quality.checkmodel.application.dto.CheckModelChoice;
import com.bifos.assistant.quality.checkmodel.application.dto.CheckModelState;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime;
import com.bifos.assistant.usage.tree.application.dto.ExecutionTree;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.http.HttpMethod;
import com.bifos.assistant.quality.application.dto.SelfJudgeView;
import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.admin.quality.presentation.QualityAdminDtos.SelfJudgeRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 배포 뒤 확인을 시작하고 읽는 자리와, 확인이 쓰는 평가 전용 사용자를 준비하는 자리다(docs/features/admin/agent-quality/design.md 의
 * 「관리자 API」).
 *
 * <p>{@code ADMIN} 만 부른다. 배포 파이프라인도 관리자 토큰으로 부른다. 준비는 다시 불러도 빠진 것만 채운다.
 */
@RestController
@RequestMapping("/api/v1/admin/quality")
@RequiredArgsConstructor
public class QualityAdminController {

    private final EvaluationUserService evaluationUsers;
    private final DeployCheckService checks;
    private final EvalService evals;
    private final TaskOutcomeReport taskOutcomes;
    private final ToolDenialReport toolDenials;
    private final BrowserGuideReport browserGuides;
    private final CurrentUserProvider currentUser;
    private final EvalResponseTimes evalResponseTimes;
    private final CheckModelSettings checkModels;
    private final EvalOverviewService evalOverviews;
    private final EvalQuestionHistory evalQuestions;
    private final EvalImportTokens evalImportTokens;


    /** 확인을 시작한다. 새로 시작하면 202, 이미 도는 확인을 돌려주면 200 이다. */
    @OpensRun
    @PostMapping("/checks")
    public ResponseEntity<DeployCheckView> startCheck() {
        CurrentUser admin = currentUser.requireAdmin();
        return started(checks.start(admin));
    }


    @GetMapping("/checks")
    public DeployCheckPage checks(@RequestParam(required = false) String cursor) {
        CurrentUser admin = currentUser.requireAdmin();
        return checks.list(admin, cursor);
    }


    @GetMapping("/checks/{publicId}")
    public DeployCheckView check(@PathVariable UUID publicId) {
        CurrentUser admin = currentUser.requireAdmin();
        return checks.get(admin, publicId);
    }


    /** 품질 화면의 「다시 확인」 이다. 도는 확인이 있으면 그 줄을 200 으로 돌려준다. */
    @OpensRun
    @PostMapping("/checks/{publicId}/retry")
    public ResponseEntity<DeployCheckView> retryCheck(@PathVariable UUID publicId) {
        CurrentUser admin = currentUser.requireAdmin();
        return started(checks.retry(admin, publicId));
    }


    /** 배포 뒤 확인이 돌 범주와 단계다. 정하지 않았으면 두 칸 모두 비어 있고, 저장된 값이 깨졌으면 {@code unreadable} 이 참이다. */
    @GetMapping("/check-model")
    public CheckModelView checkModel() {
        currentUser.requireAdmin();
        return CheckModelView.of(checkModels.state());
    }


    /** 다음에 시작하는 확인부터 쓴다. 도는 확인의 모델은 바뀌지 않는다. */
    @PutMapping("/check-model")
    public CheckModelView chooseCheckModel(@Valid @RequestBody ChooseCheckModelRequest request) {
        currentUser.requireAdmin();
        CheckModelChoice choice = new CheckModelChoice(request.category(), request.tier());
        checkModels.choose(choice);
        return CheckModelView.of(new CheckModelState(choice, false));
    }


    /** 정한 값을 비운다. 다음 확인부터 공용 단계로 돈다. */
    @DeleteMapping("/check-model")
    public ResponseEntity<Void> clearCheckModel() {
        currentUser.requireAdmin();
        checkModels.clear();
        return ResponseEntity.noContent().build();
    }


    /** 평가 전용 사용자의 실행 트리만 연다. 다른 사용자의 실행은 404 다. */
    @GetMapping("/executions/{executionId}/tree")
    public ExecutionTree executionTree(@PathVariable Long executionId) {
        CurrentUser admin = currentUser.requireAdmin();
        return checks.tree(admin, executionId);
    }


    /** 평가 전용 사용자의 실행 하나에서 준비 시간 칸과 session 별 모델 왕복을 읽는다(응답 시간 추이 스펙 REQ12). 다른 사용자의 실행은 404 다. */
    @GetMapping("/executions/{executionId}/response-time")
    public ExecutionResponseTime executionResponseTime(@PathVariable Long executionId) {
        CurrentUser admin = currentUser.requireAdmin();
        return checks.responseTime(admin, executionId);
    }


    /** 「지금 돌리기」 가 고를 평가 묶음이다. */
    @GetMapping("/eval-bundles")
    public List<EvalBundleView> evalBundles() {
        CurrentUser admin = currentUser.requireAdmin();
        return evals.bundles(admin);
    }


    /** 같은 묶음의 평가끼리 문항 응답 시간의 중앙값을 최근 것부터 비교한다(응답 시간 추이 스펙 REQ11). */
    @GetMapping("/eval-bundles/{bundleId}/response-times")
    public List<EvalResponseTimeRow> evalResponseTimes(@PathVariable String bundleId) {
        CurrentUser admin = currentUser.requireAdmin();
        return evalResponseTimes.compare(admin, bundleId);
    }


    /** 묶음의 문항과 마지막 결과다. */
    @GetMapping("/eval-bundles/{bundleId}/questions")
    public List<EvalQuestionRow> evalQuestions(@PathVariable String bundleId) {
        CurrentUser admin = currentUser.requireAdmin();
        return evalQuestions.questions(admin, bundleId);
    }


    /** 문항 하나의 글과 기간 안의 결과다. {@code days} 가 1 부터 90 밖이면 400 이다. */
    @GetMapping("/eval-bundles/{bundleId}/questions/{questionId}")
    public EvalQuestionDetail evalQuestion(
        @PathVariable String bundleId, @PathVariable String questionId, @RequestParam(defaultValue = "90") int days) {
        CurrentUser admin = currentUser.requireAdmin();
        return evalQuestions.question(admin, bundleId, questionId, days);
    }


    /** 평가를 시작한다. 새로 시작하면 202, 이미 도는 평가를 돌려주면 200 이다. */
    @OpensRun
    @PostMapping("/evals")
    public ResponseEntity<EvalView> startEval(@RequestBody(required = false) StartEvalRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        if (request != null && request.expectedAdminId() != null && !admin.id().equals(request.expectedAdminId())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "the signed-in admin has changed");
        }
        StartedEval started = request == null
            ? evals.start(admin, List.of(), null)
            : evals.start(admin, request.bundles(), request.tier(), request.model(), request.requestId());
        return ResponseEntity.status(started.created() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(started.eval());
    }


    @GetMapping("/evals")
    public EvalPage evalList(@RequestParam(required = false) String cursor) {
        CurrentUser admin = currentUser.requireAdmin();
        return evals.list(admin, cursor);
    }


    /** 시작 번호를 보낸 관리자와 그룹의 접수 실행만 읽는다. */
    @GetMapping("/eval-start-receipts/{requestId}")
    public EvalView startReceipt(@PathVariable UUID requestId) {
        return evals.startReceipt(currentUser.requireAdmin(), requestId);
    }


    @GetMapping("/evals/{publicId}")
    public EvalView eval(@PathVariable UUID publicId) {
        CurrentUser admin = currentUser.requireAdmin();
        return evals.get(admin, publicId);
    }


    /** 고른 기간의 평가를 모아 막힌 문항과 까닭, 모델, 시간, 비용을 센다. 기본은 이 서버가 돌린 평가만이다. {@code days} 가 1 부터 90 밖이면 400 이다. */
    @GetMapping("/evals/overview")
    public EvalOverview evalOverview(@RequestParam(defaultValue = "14") int days,
        @RequestParam(defaultValue = "OPERATIONS") EvalOverviewSource source) {
        CurrentUser admin = currentUser.requireAdmin();
        return evalOverviews.overview(admin, days, source);
    }


    /** 부른 관리자의 그룹에 로컬 결과를 올리는 인증값이 있는가. 값은 돌려주지 않는다. */
    @GetMapping("/eval-import-token")
    public EvalImportTokenState evalImportToken() {
        CurrentUser admin = currentUser.requireAdmin();
        return evalImportTokens.state(admin);
    }


    /** 인증값을 넣거나 바꾼다. 앞 값은 바로 거절된다. */
    @PutMapping("/eval-import-token")
    public EvalImportTokenState writeEvalImportToken(@Valid @RequestBody WriteEvalImportTokenRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        return evalImportTokens.write(admin, request.token());
    }


    /** 인증값을 지운다. 다시 넣을 때까지 결과를 받지 않는다. */
    @DeleteMapping("/eval-import-token")
    public ResponseEntity<Void> clearEvalImportToken() {
        CurrentUser admin = currentUser.requireAdmin();
        evalImportTokens.clear(admin);
        return ResponseEntity.noContent().build();
    }


    /** 평가 하나의 문항마다 견줄 앞 결과다. 다른 그룹의 평가는 404 다. */
    @GetMapping("/evals/{publicId}/comparison")
    public EvalComparison evalComparison(@PathVariable UUID publicId) {
        CurrentUser admin = currentUser.requireAdmin();
        return evalQuestions.comparison(admin, publicId);
    }


    /**
     * 부른 관리자 본인의 대화를 평가 기대로 판정한다. 로컬 설치에서만 켜고, 꺼져 있으면 없는 경로와 같은 404 다.
     * 다른 사용자의 대화 번호는 대화를 찾지 못한 것으로 거절한다.
     */
    @PostMapping("/self-judge")
    public SelfJudgeView selfJudge(@RequestBody SelfJudgeRequest request) throws NoResourceFoundException {
        // 본문 검사보다 꺼짐을 먼저 본다. 꺼진 설치에서 틀린 본문이 400 으로 경로가 있음을 드러내지 않게 한다
        if (!evals.selfJudgeEnabled()) {
            throw new NoResourceFoundException(HttpMethod.POST, "/api/v1/admin/quality/self-judge", "api/v1/admin/quality/self-judge");
        }
        if (request.conversation() == null || request.expect() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "conversation and expect are required");
        }
        CurrentUser admin = currentUser.requireAdmin();
        return evals.selfJudge(admin, request.conversation(), request.since(), EvalBundles.readExpect(request.expect()));
    }


    /** 평가 전용 사용자의 대화 메시지만 연다. 다른 사용자의 대화는 404 다. */
    @GetMapping("/conversations/{publicId}/messages")
    public List<EvalMessageView> evalConversation(@PathVariable UUID publicId) {
        CurrentUser admin = currentUser.requireAdmin();
        return evals.messages(admin, publicId);
    }


    /** 관리자가 고를 시나리오다. */
    @GetMapping("/scenarios")
    public List<ScenarioDefinitionView> scenarios() {
        CurrentUser admin = currentUser.requireAdmin();
        return evals.scenarios(admin);
    }


    /** 시나리오 하나를 시작한다. 새로 시작하면 202, 이미 도는 같은 그룹의 시나리오를 돌려주면 200 이다. */
    @OpensRun
    @PostMapping("/scenario-runs")
    public ResponseEntity<ScenarioRunView> startScenario(@Valid @RequestBody StartScenarioRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        StartedScenario started = evals.startScenario(admin, request.scenario());
        return ResponseEntity.status(started.created() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(started.run());
    }


    @GetMapping("/scenario-runs")
    public ScenarioPage scenarioRuns(@RequestParam(required = false) String cursor) {
        CurrentUser admin = currentUser.requireAdmin();
        return evals.scenarioRuns(admin, cursor);
    }


    @GetMapping("/scenario-runs/{publicId}")
    public ScenarioRunView scenarioRun(@PathVariable UUID publicId) {
        CurrentUser admin = currentUser.requireAdmin();
        return evals.scenarioRun(admin, publicId);
    }


    /**
     * 사 달라고 맡긴 구매 일의 주별 판정이다(docs/features/memory/task-knowledge/spec.md 의 REQ9). 모든 그룹을 합친 값이다.
     * {@code weeks} 는 1 에서 26 사이로 맞춘다.
     */
    @GetMapping("/task-outcomes")
    public TaskOutcomeReportView taskOutcomes(
        @RequestParam(required = false) String connector, @RequestParam(defaultValue = "8") int weeks) {
        currentUser.requireAdmin();
        return taskOutcomes.report(Math.clamp(weeks, 1, 26), connector == null || connector.isBlank() ? null : connector);
    }


    /**
     * 화면 도구를 쓴 실행 가운데 브라우저 공통 요령을 먼저 읽은 실행의 주별 값이다(docs/features/browser/browser-playbook/spec.md 의 REQ7). 모든 그룹을
     * 합치고 평가 전용 사용자의 실행은 뺀다. {@code weeks} 는 1 에서 26 사이로 맞춘다.
     */
    @GetMapping("/browser-guide")
    public BrowserGuideReportView browserGuide(@RequestParam(defaultValue = "8") int weeks) {
        currentUser.requireAdmin();
        return browserGuides.report(Math.clamp(weeks, 1, 26));
    }


    /** 서버가 거절한 플러그인 도구와 화면 도구 호출을 까닭과 도구로 센 값이다. 모든 그룹을 합친다. {@code days} 는 1 에서 90 사이로 맞춘다. */
    @GetMapping("/tool-denials")
    public ToolDenialReportView toolDenials(@RequestParam(defaultValue = "30") int days) {
        currentUser.requireAdmin();
        return toolDenials.report(Math.clamp(days, 1, 90));
    }


    @GetMapping("/evaluation-user")
    public EvaluationUserView evaluationUser() {
        CurrentUser admin = currentUser.requireAdmin();
        return EvaluationUserView.of(evaluationUsers.status(admin));
    }


    @PostMapping("/evaluation-user")
    public EvaluationUserView prepareEvaluationUser(@Valid @RequestBody PrepareEvaluationUserRequest request) {
        CurrentUser admin = currentUser.requireAdmin();
        return EvaluationUserView.of(evaluationUsers.prepare(admin, request.hermesProfile()));
    }


    private static ResponseEntity<DeployCheckView> started(StartedDeployCheck started) {
        return ResponseEntity.status(started.created() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(started.check());
    }
}
