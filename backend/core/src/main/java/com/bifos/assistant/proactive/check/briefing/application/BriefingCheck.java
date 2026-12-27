package com.bifos.assistant.proactive.check.briefing.application;

import com.bifos.assistant.chat.reply.domain.NoticeSummary;
import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 아침 브리핑이다(ADR-20261130 / morning-briefing). 기본 대화에서 돌아 답을 그대로 남기고, 멈춘 일과 웹 서비스의 결과를 답과 줄에 반영한다. */
@Slf4j
@RequiredArgsConstructor
class BriefingCheck implements CheckKind {

    private final InstructionSet set;
    private final List<Delegate> delegates;
    private final BriefingContext context;
    private final BriefingFinish finish;
    private final BriefingWebOutcomes webOutcomes;
    private final BriefingWebServices webServices;

    /** 답 끝에서 뗀 알림용 요약 한 줄이다. 모델이 쓰지 않았으면 null 이다. */
    private volatile String noticeSummary;
    /** 답에 둔 웹 서비스 로그인 줄이다. */
    private volatile List<BriefingWebLines.Login> webLogins = List.of();
    /** 웹 서비스마다의 결과다. 한 번 받은 뒤에는 그 값을 쓴다. */
    private Map<String, BriefingWebOutcomes.Outcome> webEnds;


    @Override
    public CheckTrigger trigger() {
        return CheckTrigger.BRIEFING;
    }


    @Override
    public boolean inRoom() {
        return true;
    }


    @Override
    public List<Delegate> delegates() {
        return delegates;
    }


    @Override
    public InstructionSet instructionSet() {
        return set;
    }


    @Override
    public String instructions(ProactiveCheck check) {
        return BriefingInstructions.briefing(set, context);
    }


    /** 시각과 맡길 수 있는 에이전트 code, 그날의 재료를 넣는다. 기억 문맥은 지시문의 Memory 구역이 준다. */
    @Override
    public String input(ProactiveCheck check, CheckNow now) {
        return set.part(InstructionCatalog.BRIEFING, "opening") + "\n\n지금 시각: " + now.text()
            + "\n\n이번에 맡길 수 있는 에이전트 code: "
            + (delegates.isEmpty() ? "없음" : delegates.stream().map(Delegate::code).collect(Collectors.joining(", ")))
            + BriefingInput.sections(context, now.localTime().toLocalDate().minusDays(1), now.zone(), now.zoneName());
    }


    @Override
    public CheckKindAnswer answer(ProactiveCheck check, Long executionId, String output) {
        return answer(check, output, finishWeb(check));
    }


    /**
     * 결과 항목의 모델 순서를 유지하고, 빠진 멈춘 일과 웹 서비스 안내를 목록 끝에 보완한다. 보완할 줄도 플러그인 줄도 없는 빈 답과
     * {@link BriefingAnswerLines#SILENT} 는 대화와 알림을 남기지 않는다.
     *
     * @param ends 웹 서비스마다의 결과. 웹 서비스가 있으면 로그인 줄과 읽지 못한 줄을 답에 둔다(briefing-personalization 설계 「답 고치기」). 그 줄이 있으면
     * 빈 답이어도 대화에 남긴다
     */
    CheckKindAnswer answer(ProactiveCheck check, String modelAnswer, Map<String, BriefingWebOutcomes.Outcome> ends) {
        // 답 끝의 알림용 요약 줄은 대화에 남기지 않고 브리핑 푸시 본문으로만 쓴다(알림 스펙 DECISION25)
        NoticeSummary notice = NoticeSummary.split(modelAnswer);
        noticeSummary = notice.summary();
        String output = notice.text();
        String fallback = context.lines().stream()
            .flatMap(plugin -> plugin.lines().stream().filter(line -> !line.reference())
                .map(line -> plugin.title() + ": " + line.text()))
            .collect(Collectors.joining("\n"));
        BriefingAnswerLines.Applied applied = BriefingAnswerLines.apply(output, context.stops(), webLines(ends), fallback);
        if (!applied.done().isEmpty()) {
            log.info("브리핑이 끝난 멈춘 일을 뺐다 checkId={} ids={}", check.id(), applied.done().stream().sorted().toList());
        }
        webLogins = applied.logins();
        String reply = applied.answer();
        String answer = reply.strip();
        if (answer.isEmpty() || BriefingAnswerLines.SILENT.equals(answer)) {
            return fallback.isEmpty() ? CheckKindAnswer.quiet(CheckOutcome.NOTHING_NEW, null)
                : CheckKindAnswer.of(new CheckAnswer(fallback, false, false), CheckOutcome.FINDINGS);
        }
        return CheckKindAnswer.of(new CheckAnswer(reply, false, false), CheckOutcome.FINDINGS);
    }


    /** 웹 서비스마다의 결과를 답 고치기의 재료로 바꾼다. 스위치가 꺼져 읽지 않은 서비스는 그 까닭 글의 읽지 못한 줄이다. */
    private List<BriefingWebLines.Service> webLines(Map<String, BriefingWebOutcomes.Outcome> ends) {
        List<BriefingWebLines.Service> services = new ArrayList<>();
        for (BriefingContext.Web web : context.web()) {
            BriefingWebOutcomes.Outcome end = ends.getOrDefault(web.id(), BriefingWebOutcomes.Outcome.NOT_READ);
            services.add(new BriefingWebLines.Service(web.id(), web.name(), switch (end) {
                case READ -> BriefingWebLines.End.READ;
                case LOGIN_REQUIRED -> BriefingWebLines.End.LOGIN;
                case NOT_READ -> BriefingWebLines.End.FAILED;
            }, null));
        }
        context.webOff().forEach(web -> services.add(new BriefingWebLines.Service(web.id(), web.name(), BriefingWebLines.End.FAILED, context.webOffNote())));
        return services;
    }


    /** 답에 둔 웹 서비스 로그인 줄이다. 짚은 일 기록에 함께 적는다. */
    List<BriefingWebLines.Login> webLogins() {
        return webLogins;
    }


    /** 읽은 결과로 설정의 「로그인 필요」 표시를 고친다. 로그인이 필요했으면 켜고 읽었으면 끈다. 그 밖은 그대로다. 던지지 않는다. */
    @Override
    public void closing(ProactiveCheck check) {
        Map<String, Boolean> marks = new LinkedHashMap<>();
        finishWeb(check).forEach((id, end) -> {
            if (end != BriefingWebOutcomes.Outcome.NOT_READ) {
                marks.put(id, end == BriefingWebOutcomes.Outcome.LOGIN_REQUIRED);
            }
        });
        if (marks.isEmpty()) {
            return;
        }
        try {
            webServices.markLogin(check.userId(), marks);
        } catch (RuntimeException ex) {
            log.warn("웹 서비스의 로그인 필요 표시를 고치지 못했다 checkId={} kind={}", check.id(), ex.getClass().getSimpleName());
        }
    }


    /**
     * 웹 서비스를 읽은 결과를 한 번 받는다(briefing-personalization 설계 「서비스마다의 시간과 결과」). 범위 판정의 메모리를 지우고 이 실행이 연 화면을
     * 닫으므로 답을 받았든 실패하거나 멈췄든 끝날 때 한 번은 부른다. 실행 줄이 없으면 비어 있다. 던지지 않는다.
     */
    private synchronized Map<String, BriefingWebOutcomes.Outcome> finishWeb(ProactiveCheck check) {
        if (webEnds != null) {
            return webEnds;
        }
        webEnds = Map.of();
        if (check.rootExecutionId() == null) {
            return webEnds;
        }
        try {
            webEnds = webOutcomes.finish(check.userId(), check.rootExecutionId(), context.web());
        } catch (RuntimeException ex) {
            log.warn("브리핑의 웹 서비스 결과를 받지 못했다 checkId={} kind={}", check.id(), ex.getClass().getSimpleName());
        }
        return webEnds;
    }


    /** 모델이 끝났다고 보고 뺀 일도 적어 다음 날 다시 넣지 않는다(resume-yesterday 스펙 REQ3). */
    @Override
    public ResumeItems resumeItems(ProactiveCheck check) {
        if (context.stops().isEmpty() && webLogins.isEmpty()) {
            return null;
        }
        return ResumeItems.of(Stream.concat(
            context.stops().stream()
                .map(stop -> new ResumeItems.Item(stop.id(), stop.keys(), stop.lead(), stop.conversationId(), stop.work(),
                    stop.stoppedAt(), null, List.of())),
            webLogins.stream().map(login -> ResumeItems.Item.ofWeb(login.resumeId(), login.webId(), check.startedAt())))
            .toList());
    }


    @Override
    public void ended(ProactiveCheck check) {
        finish.received(check, context.held());
        finish.answered(check, noticeSummary);
    }


    @Override
    public String stoppedNotice() {
        return "아침 브리핑을 멈췄어요";
    }


    @Override
    public String failedNotice() {
        return "아침 브리핑을 끝내지 못했어요";
    }
}
