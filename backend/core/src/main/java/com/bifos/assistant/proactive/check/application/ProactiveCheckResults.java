package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.domain.BriefingWebLines;
import static com.bifos.assistant.proactive.check.application.ProactiveCheckRun.EMPTY_ANSWER_NOTICE;
import static com.bifos.assistant.proactive.check.application.ProactiveCheckRun.INVALID_RESULT_NOTICE;
import static com.bifos.assistant.proactive.check.application.ProactiveCheckRun.NOTHING_NEW_NOTICE;

import com.bifos.assistant.chat.reply.domain.NoticeSummary;
import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import com.bifos.assistant.followup.application.dto.SuggestedItem;
import com.bifos.assistant.proactive.check.application.dto.AnnouncedKey;
import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock;
import com.bifos.assistant.proactive.check.application.dto.CheckResultMaterial;
import com.bifos.assistant.proactive.check.application.dto.CheckResultRead;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.dto.JudgedFinding;
import com.bifos.assistant.proactive.check.application.dto.JudgedProblem;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.domain.type.FindingKind;
import com.bifos.assistant.proactive.check.domain.type.FindingReason;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import java.time.Instant;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;

/**
 * 결과 블록을 판정하고 답과 보고를 만든 뒤, 답 저장 후 제안을 할 일 줄로 저장한다. 발견과 문제 후보는 답과 보고를 그리는 데만 쓰고 따로
 * 저장하지 않는다. 다음 살펴보기의 되풀이 판정 재료는 보고({@link CheckReport})에 함께 담긴다.
 */
@Slf4j
class ProactiveCheckResults {
    /** 아침 브리핑이 고를 것이 없을 때 답하는 표시다. 예약 작업의 「보고할 것 없음」 과 같은 글이다. */
    static final String SILENT = "[SILENT]";

    private final CurrentUser owner;
    private final ProactiveCheck check;
    private final EventBatch event;
    private final ProactiveCheckRun.Deps deps;

    private volatile CheckOutcome outcome;
    /** 결과 블록을 읽지 못한 까닭. {@link #outcome} 이 {@code INVALID_RESULT} 일 때만 있다. */
    private volatile CheckInvalidReason invalidReason;

    /** 검사해 만든 보고다. 보고를 남기지 않는 살펴보기면 비어 있다. */
    private volatile CheckReport pendingReport;
    /** 결과 블록의 제안 항목. 답 메시지를 저장한 뒤 {@link #saveSuggestions} 가 할 일 줄로 저장한다. */
    private volatile List<SuggestedItem> pendingSuggestions = List.of();
    /** 제안 항목을 낸 turn 의 실행 번호다. */
    private volatile Long suggestionExecutionId;
    /** 사건 실행이 알릴 항목 수다. 다른 계기와 침묵한 실행은 0 이다. */
    private volatile int notifyCount;
    /** 결과 메시지의 재료다. 블록을 읽었으면 무소식이어도 든다. 블록을 읽지 못했거나 처음 채우기, 브리핑이면 null 이다. */
    private volatile CheckResultMaterial material;
    /** 아침 브리핑의 답 끝에서 뗀 알림용 요약 한 줄이다. 다른 계기이거나 모델이 쓰지 않았으면 null 이다. */
    private volatile String noticeSummary;
    /** 브리핑 답에 둔 웹 서비스 로그인 줄이다. */
    private volatile List<BriefingWebLines.Login> webLogins = List.of();


    /** @param event 사건 실행이 살펴본 새 항목. 다른 계기는 null */
    ProactiveCheckResults(CurrentUser owner, ProactiveCheck check, EventBatch event, ProactiveCheckRun.Deps deps) {
        this.owner = owner;
        this.check = check;
        this.event = event;
        this.deps = deps;
    }


    /**
     * 「새로 알릴 것」 으로 남은 발견 가운데 {@code topicKey} 가 입력의 식별자인 것의 서로 다른 수다(ADR-20261105 / event-watch). 입력 밖
     * 식별자의 발견은 {@link FindingJudgement#withinEvent} 가 이미 「참고」 로 내려 답에 보이는 목록과 알림의 수가 같다. 같은 항목을 두 칸에
     * 쓰면 하나로 센다.
     */
    static int notifiable(List<JudgedFinding> judged, EventBatch event) {
        Set<String> ids = Set.copyOf(event.ids());
        return Math.toIntExact(judged.stream()
            .filter(each -> each.kind() == FindingKind.NEW)
            .map(each -> each.finding().topicKey())
            .filter(ids::contains)
            .distinct()
            .count());
    }


    /**
     * 결과 블록을 읽고 발견과 문제 후보를 검사해 대화에 남길 글과 보고를 정한다. 보고와 결과는 {@link ProactiveCheckRun#record} 가 줄에
     * 적는다. turn 이 답을 저장하지 못하고 예외로 끝나면 보고도 남지 않아, 사용자가 보지 못한 발견이 다음 살펴보기에서 이미 알린 것으로 내려가지
     * 않는다. NOTHING_NEW 여도 질문이나 읽지 못한 출처가 있으면 그린다.
     *
     * <p>블록을 읽지 못하면 까닭과 답의 길이만 로그에 남긴다. 답은 개인 맥락을 담을 수 있어 본문을 남기지 않는다.
     */
    CheckAnswer answer(Long executionId, String output) {
        CheckResultRead read = deps.parser().read(output);
        if (read.block() == null) {
            outcome = CheckOutcome.INVALID_RESULT;
            invalidReason = read.invalidReason();
            log.warn(
                "살펴보기 결과 블록을 읽지 못했다 checkId={} executionId={} reason={} answerLength={}",
                check.id(),
                executionId,
                invalidReason,
                output == null ? 0 : output.length());
            return new CheckAnswer(
                invalidReason == CheckInvalidReason.EMPTY_ANSWER ? EMPTY_ANSWER_NOTICE : INVALID_RESULT_NOTICE,
                true,
                false);
        }
        CheckResultBlock block = read.block();
        outcome = block.outcome();
        suggestionExecutionId = executionId;
        pendingSuggestions = block.suggestions().stream()
            .map(each -> new SuggestedItem(each.id(), each.title(), each.detailJson()))
            .toList();
        if (block.outcome() == CheckOutcome.NOTHING_NEW
            && block.findings().isEmpty()
            && block.questions().isEmpty()
            && block.sourceFailures().isEmpty()) {
            material = new CheckResultMaterial(List.of(), List.of(), List.of(), deps.renderer().render(block, List.of()));
            if (check.trigger().silentWhenEmpty()) {
                return new CheckAnswer("", false, true);
            }
            return new CheckAnswer(NOTHING_NEW_NOTICE, true, false);
        }
        Instant now = deps.clock().instant();
        Announced announced = announcedSince(
            deps.checks(), check.userId(), check.agentId(), now.minus(deps.properties().current().digestWindow()));
        List<JudgedFinding> judged = judge(block, now, announced.keys());
        List<JudgedFinding> fresh = judged.stream().filter(each -> each.kind() == FindingKind.NEW).toList();
        long newFindings = fresh.size();
        List<JudgedProblem> problems = block.problemCandidates().isEmpty() || judged.isEmpty()
            ? List.of()
            : ProblemJudgement.judge(
                block.problemCandidates(),
                judged,
                announced.acceptedProblemKeys(),
                title -> deps.followUps().hasOpenWithTitle(owner.id(), title));
        if (check.trigger().silentWhenEmpty()
            && newFindings == 0
            && block.questions().isEmpty()
            && block.sourceFailures().isEmpty()) {
            // 검사를 통과한 새 발견이 없으면 정상 무변화와 같다. 답과 보고를 남기지 않아 다음 깨우기가 읽지 않은 보고로 막히지 않는다.
            // 되풀이가 아닌 까닭으로 내린 발견은 결과 형식이나 분야 지침의 문제일 수 있어 까닭만 로그에 남긴다.
            Map<FindingReason, Long> reasons = judged.stream()
                .filter(each -> each.reason() != null && each.reason() != FindingReason.REPEATED)
                .collect(Collectors.groupingBy(JudgedFinding::reason, Collectors.counting()));
            if (!reasons.isEmpty()) {
                log.info("예약 살펴보기의 발견이 모두 참고로 내려가 침묵했다 checkId={} reasons={}", check.id(), reasons);
            }
            material = new CheckResultMaterial(List.of(), List.of(), List.of(), deps.renderer().render(block, judged));
            return new CheckAnswer("", false, true);
        }
        notifyCount = event == null ? 0 : notifiable(judged, event);
        pendingReport = deps.reportFactory().create(block, judged, problems, executionId);
        String rendered = deps.renderer().render(block, judged, pendingReport);
        material = new CheckResultMaterial(fresh, block.questions(), block.sourceFailures(), rendered);
        return new CheckAnswer(rendered, false, false);
    }


    /** 대화와 보고를 남기지 않는 답이다. 처음 채우기가 쓴다. 결과는 무소식으로 적는다. */
    CheckAnswer silentAnswer() {
        return quietAnswer(CheckOutcome.NOTHING_NEW, null);
    }


    /** 답과 보고를 남기지 않고 결과만 정한다. 비서 제안이 받은 결과를 적는다. */
    CheckAnswer quietAnswer(CheckOutcome result, CheckInvalidReason reason) {
        outcome = result;
        invalidReason = reason;
        return new CheckAnswer("", false, true);
    }


    /**
     * 아침 브리핑의 답이다. 결과 블록을 읽지 않고 답을 그대로 보통 답 하나로 남긴다. 앞뒤 공백을 뗀 답이 {@link #SILENT} 와 같거나 비면
     * 대화와 알림을 남기지 않는다(spec DECISION42). 멈춘 일이 있으면 그 줄을 첫 줄 목록 결과 블록 맨 앞에 두고 늘 남긴다. 모델이 모든 멈춘
     * 일을 끝났다고 표시했으면 멈춘 일이 없는 브리핑과 같게 정한다.
     */
    CheckAnswer briefingAnswer(String modelAnswer, BriefingContext context) {
        return briefingAnswer(modelAnswer, context, Map.of());
    }


    /**
     * @param webOutcomes 웹 서비스마다의 결과. 웹 서비스가 있으면 로그인 줄과 읽지 못한 줄을 답에 둔다(briefing-personalization 설계 「답 고치기」). 그 줄이 있으면
     * 빈 답이어도 대화에 남긴다
     */
    CheckAnswer briefingAnswer(String modelAnswer, BriefingContext context, Map<String, BriefingWebOutcomes.Outcome> webOutcomes) {
        // 답 끝의 알림용 요약 줄은 대화에 남기지 않고 브리핑 푸시 본문으로만 쓴다(알림 스펙 DECISION25)
        NoticeSummary notice = NoticeSummary.split(modelAnswer);
        noticeSummary = notice.summary();
        String output = notice.text();
        String fallback = context.lines().stream()
            .flatMap(plugin -> plugin.lines().stream().filter(line -> !line.reference())
                .map(line -> plugin.title() + ": " + line.text()))
            .collect(Collectors.joining("\n"));
        String reply = output;
        boolean keep = false;
        if (!context.stops().isEmpty()) {
            Set<String> done = BriefingStopLines.doneIds(output, context.stops());
            if (!done.isEmpty()) {
                log.info("브리핑이 끝난 멈춘 일을 뺐다 checkId={} ids={}", check.id(), done.stream().sorted().toList());
            }
            String fixed = BriefingStopLines.apply(output, context.stops(), fallback);
            if (done.size() < context.stops().size()) {
                // 멈춘 일은 빈 답이어도 남긴다. 다시 만들기는 결과 전달 turn 만 빼므로 드물게 다음 버전이 생길 수 있어, 이어 하기는
                // 이 첫 버전에서 항목을 찾는다(resume-yesterday 설계 "답 고치기").
                keep = true;
            }
            reply = fixed;
        }
        List<BriefingWebLines.Service> services = webServices(context, webOutcomes);
        if (!services.isEmpty()) {
            BriefingWebLines.Applied applied = BriefingWebLines.apply(reply, services, context.stops().stream().map(BriefingContext.Stop::id).toList(),
                keep ? "" : fallback);
            reply = applied.answer();
            webLogins = applied.logins();
            keep = keep || applied.added();
        }
        if (keep) {
            outcome = CheckOutcome.FINDINGS;
            return new CheckAnswer(reply, false, false);
        }
        String answer = reply == null ? "" : reply.strip();
        if (answer.isEmpty() || SILENT.equals(answer)) {
            if (fallback.isEmpty()) {
                outcome = CheckOutcome.NOTHING_NEW;
                return new CheckAnswer("", false, true);
            }
            outcome = CheckOutcome.FINDINGS;
            return new CheckAnswer(fallback, false, false);
        }
        outcome = CheckOutcome.FINDINGS;
        return new CheckAnswer(reply, false, false);
    }


    /** 웹 서비스마다의 결과를 답 고치기의 재료로 바꾼다. 스위치가 꺼져 읽지 않은 서비스는 그 까닭 글의 읽지 못한 줄이다. */
    private static List<BriefingWebLines.Service> webServices(BriefingContext context, Map<String, BriefingWebOutcomes.Outcome> outcomes) {
        List<BriefingWebLines.Service> services = new ArrayList<>();
        for (BriefingContext.Web web : context.web()) {
            BriefingWebOutcomes.Outcome end = outcomes.getOrDefault(web.id(), BriefingWebOutcomes.Outcome.NOT_READ);
            services.add(new BriefingWebLines.Service(web.id(), web.name(), switch (end) {
                case READ -> BriefingWebLines.End.READ;
                case LOGIN_REQUIRED -> BriefingWebLines.End.LOGIN;
                case NOT_READ -> BriefingWebLines.End.FAILED;
            }, null));
        }
        context.webOff().forEach(web -> services.add(new BriefingWebLines.Service(web.id(), web.name(), BriefingWebLines.End.FAILED, context.webOffNote())));
        return services;
    }


    /** 답에 둔 웹 서비스 로그인 줄이다. 브리핑 줄의 짚은 일 기록에 함께 적는다. */
    List<BriefingWebLines.Login> webLogins() {
        return webLogins;
    }


    /** 발견마다 판정한다. 사건 실행이면 입력 밖 식별자의 발견을 「참고」 로 내린다. */
    private List<JudgedFinding> judge(CheckResultBlock block, Instant now, Set<AnnouncedKey> announced) {
        Set<String> eventIds = event == null ? null : Set.copyOf(event.ids());
        return block.findings().stream()
            .map(finding -> FindingJudgement.judge(finding, check.startedAt(), now, announced))
            .map(each -> eventIds == null ? each : FindingJudgement.withinEvent(each, eventIds))
            .toList();
    }


    /**
     * 결과 블록의 제안 항목을 할 일 줄로 저장한다. turn 이 답 메시지를 저장하고 돌아왔을 때만 부른다. 저장 실패가 살펴보기의 끝을 막지 않게
     * 로그만 남긴다.
     */
    void saveSuggestions() {
        List<SuggestedItem> items = pendingSuggestions;
        if (items.isEmpty()) {
            return;
        }
        try {
            deps.followUps().proposeSuggestion(suggestionExecutionId, items);
        } catch (RuntimeException ex) {
            log.warn(
                "살펴보기 제안을 저장하지 못했다 checkId={} executionId={} error={}",
                check.id(),
                suggestionExecutionId,
                ex.getClass().getSimpleName());
        }
    }


    /**
     * 그 시각 뒤에 시작해 보고를 남긴 같은 사용자와 에이전트의 살펴보기를 한 번 읽어, 이미 알린 주제 키와 원문 주소, 받아들인 문제 키를 만든다. 보고를
     * 남긴 살펴보기만 사용자에게 알린 것이다. 승인 뒤 이어진 답({@link CheckSpotAnswerResults})도 같은 규칙으로 읽는다.
     */
    static Announced announcedSince(ProactiveCheckRepository checks, Long userId, Long agentId, Instant after) {
        List<CheckReport> reports = checks
            .findByUserIdAndAgentIdAndReportIsNotNullAndStartedAtAfterAndTriggerInOrderByIdDesc(
                userId, agentId, after, CheckTrigger.SPOT_TRIGGERS)
            .stream()
            .map(ProactiveCheck::report)
            .filter(Objects::nonNull)
            .toList();
        Set<AnnouncedKey> keys = reports.stream()
            .flatMap(report -> report.announced().stream())
            .filter(finding -> finding.topicKey() != null && !finding.topicKey().isBlank())
            .map(finding -> new AnnouncedKey(finding.topicKey(), finding.sourceUrl()))
            .collect(Collectors.toSet());
        Set<String> problemKeys = reports.stream()
            .flatMap(report -> report.acceptedProblemKeys().stream())
            .filter(key -> !key.isEmpty())
            .collect(Collectors.toSet());
        return new Announced(keys, problemKeys);
    }


    /** 되풀이 판정에 쓰는 이미 알린 묶음과 받아들인 문제 키다. */
    record Announced(Set<AnnouncedKey> keys, Set<String> acceptedProblemKeys) {
    }


    CheckOutcome outcome() {
        return outcome;
    }


    CheckInvalidReason invalidReason() {
        return invalidReason;
    }


    String noticeSummary() {
        return noticeSummary;
    }


    CheckReport pendingReport() {
        return pendingReport;
    }


    int notifyCount() {
        return notifyCount;
    }


    CheckResultMaterial material() {
        return material;
    }
}
