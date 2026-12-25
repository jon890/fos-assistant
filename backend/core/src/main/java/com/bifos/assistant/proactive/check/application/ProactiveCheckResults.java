package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import com.bifos.assistant.followup.application.dto.SuggestedItem;
import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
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
import com.bifos.assistant.proactive.check.domain.type.FindingKind;
import com.bifos.assistant.proactive.check.domain.type.FindingReason;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 결과 블록을 판정하고 답과 보고를 만든 뒤, 답 저장 후 제안을 할 일 줄로 저장한다. 발견과 문제 후보는 답과 보고를 그리는 데만 쓰고 따로
 * 저장하지 않는다. 다음 살펴보기의 입력에 실을 것은 보고({@link CheckReport})에 함께 담긴다.
 */
@Slf4j
@RequiredArgsConstructor
class ProactiveCheckResults {

    static final String NOTHING_NEW_NOTICE = "살펴봤지만 새로 알릴 것이 없어요";
    static final String INVALID_RESULT_NOTICE = "살펴봤지만 결과 형식이 맞지 않아 정리하지 못했어요. 다시 눌러 주세요";
    /** 답이 비어 결과 블록을 읽지 못했을 때의 알림 줄이다. 형식 탓으로 안내하지 않는다. */
    static final String EMPTY_ANSWER_NOTICE = "살펴봤지만 답을 받지 못했어요. 다시 눌러 주세요";

    /** 사건 실행이 살펴본 새 항목이다. 다른 계기는 null 이다. */
    private final EventBatch event;
    private final ProactiveCheckRun.Deps deps;

    /** 결과 블록의 제안 항목. 답 메시지를 저장한 뒤 {@link #saveSuggestions} 가 할 일 줄로 저장한다. */
    private volatile List<SuggestedItem> pendingSuggestions = List.of();
    /** 제안 항목을 낸 turn 의 실행 번호다. */
    private volatile Long suggestionExecutionId;
    /** 사건 실행이 알릴 항목 수다. 다른 계기와 침묵한 실행은 0 이다. */
    private volatile int notifyCount;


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
     * 적는다. turn 이 답을 저장하지 못하고 예외로 끝나면 보고도 남지 않아, 사용자가 보지 못한 발견이 다음 살펴보기의 입력에 이미 알린 것으로
     * 실리지 않는다. NOTHING_NEW 여도 질문이나 읽지 못한 출처가 있으면 그린다.
     *
     * <p>블록을 읽지 못하면 까닭과 답의 길이만 로그에 남긴다. 답은 개인 맥락을 담을 수 있어 본문을 남기지 않는다.
     */
    CheckKindAnswer answer(ProactiveCheck check, Long executionId, String output) {
        CheckResultRead read = deps.parser().read(output);
        if (read.block() == null) {
            CheckInvalidReason invalidReason = read.invalidReason();
            log.warn(
                "살펴보기 결과 블록을 읽지 못했다 checkId={} executionId={} reason={} answerLength={}",
                check.id(),
                executionId,
                invalidReason,
                output == null ? 0 : output.length());
            CheckAnswer notice = new CheckAnswer(
                invalidReason == CheckInvalidReason.EMPTY_ANSWER ? EMPTY_ANSWER_NOTICE : INVALID_RESULT_NOTICE,
                true,
                false);
            return new CheckKindAnswer(notice, CheckOutcome.INVALID_RESULT, invalidReason, null, null, event);
        }
        CheckResultBlock block = read.block();
        suggestionExecutionId = executionId;
        pendingSuggestions = block.suggestions().stream()
            .map(each -> new SuggestedItem(each.id(), each.title(), each.detailJson()))
            .toList();
        if (block.outcome() == CheckOutcome.NOTHING_NEW
            && block.findings().isEmpty()
            && block.questions().isEmpty()
            && block.sourceFailures().isEmpty()) {
            CheckResultMaterial material = new CheckResultMaterial(List.of(), List.of(), List.of(), deps.renderer().render(block, List.of()));
            CheckAnswer answer = check.trigger().silentWhenEmpty()
                ? new CheckAnswer("", false, true)
                : new CheckAnswer(NOTHING_NEW_NOTICE, true, false);
            return answered(answer, block, null, material);
        }
        List<JudgedFinding> judged = judge(block);
        List<JudgedFinding> fresh = judged.stream().filter(each -> each.kind() == FindingKind.NEW).toList();
        long newFindings = fresh.size();
        List<JudgedProblem> problems = block.problemCandidates().stream().map(ProblemJudgement::judge).toList();
        if (check.trigger().silentWhenEmpty()
            && newFindings == 0
            && block.questions().isEmpty()
            && block.sourceFailures().isEmpty()) {
            // 새로 알릴 발견이 없으면 정상 무변화와 같다. 답과 보고를 남기지 않아 다음 깨우기가 읽지 않은 보고로 막히지 않는다.
            // 모델이 고른 발견을 모두 내렸으면 결과 형식이나 지시의 문제일 수 있어 까닭만 로그에 남긴다.
            Map<FindingReason, Long> reasons = judged.stream()
                .filter(each -> each.reason() != null)
                .collect(Collectors.groupingBy(JudgedFinding::reason, Collectors.counting()));
            if (!reasons.isEmpty()) {
                log.info("예약 살펴보기의 발견이 모두 참고로 내려가 침묵했다 checkId={} reasons={}", check.id(), reasons);
            }
            CheckResultMaterial material = new CheckResultMaterial(List.of(), List.of(), List.of(), deps.renderer().render(block, judged));
            return answered(new CheckAnswer("", false, true), block, null, material);
        }
        notifyCount = event == null ? 0 : notifiable(judged, event);
        CheckReport report = deps.reportFactory().create(block, judged, problems, executionId);
        String rendered = deps.renderer().render(block, judged, report);
        CheckResultMaterial material = new CheckResultMaterial(fresh, block.questions(), block.sourceFailures(), rendered);
        return answered(new CheckAnswer(rendered, false, false), block, report, material);
    }


    private CheckKindAnswer answered(CheckAnswer answer, CheckResultBlock block, CheckReport report, CheckResultMaterial material) {
        return new CheckKindAnswer(answer, block.outcome(), null, report, material, event);
    }


    /** 발견마다 원문 주소를 본다. 사건 실행이면 입력 밖 식별자의 발견을 「참고」 로 내린다. */
    private List<JudgedFinding> judge(CheckResultBlock block) {
        Set<String> eventIds = event == null ? null : Set.copyOf(event.ids());
        return block.findings().stream()
            .map(FindingJudgement::judge)
            .map(each -> eventIds == null ? each : FindingJudgement.withinEvent(each, eventIds))
            .toList();
    }


    /**
     * 결과 블록의 제안 항목을 할 일 줄로 저장한다. turn 이 답 메시지를 저장하고 돌아왔을 때만 부른다. 저장 실패가 살펴보기의 끝을 막지 않게
     * 로그만 남긴다.
     */
    void saveSuggestions(ProactiveCheck check) {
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


    int notifyCount() {
        return notifyCount;
    }
}
