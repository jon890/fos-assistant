package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.port.CheckTurn;
import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.context.application.AssistantNameInstructions;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.feedback.application.ReactionLedger;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpSuggestions;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.memory.application.MemoryOrganizing;
import com.bifos.assistant.memory.application.dto.OrganizeProposal;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.proactive.check.application.dto.CheckResultMaterial;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Duration;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.application.dto.SuggestReceipt;
import com.bifos.assistant.proactive.check.application.dto.WatchContext;
import java.time.Instant;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices;
import java.util.LinkedHashMap;
import lombok.extern.slf4j.Slf4j;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 먼저 살펴보기 한 번의 {@link CheckTurn} 이다(ADR-080, ADR-081). 살펴보기마다 새로 만들고 빈으로 두지 않는다.
 *
 * <p>{@code instructions}, {@code input}, {@code session_id} 에 싣는 것은 이 클래스가 조립한다. 지시를 고르는 규칙과 대화에
 * 남기는 때는 {@code docs/features/proactive/proactive/flow.md} 의 「Control Plane 지시」 와 「대화에 남는 것」 이 갖는다.
 * {@link ProactiveCheckResults} 가 결과와 셈을 들고, 이 조정자는 {@link #record} 로
 * 그 값을 살펴보기 줄에 한 번 적는다. 스트림 스레드와 turn 스레드가 같은 엔티티를 함께 고치지 않게 하기 위해서다.
 *
 * <p>시간과 도구 호출 상한은 {@link ProactiveCheckLimits} 가 지킨다. 뜻은 문서의 「상한」 이 갖는다. 상한에 닿으면 멈춘 까닭을 정하고 가상 스레드에서
 * {@link ChatService#stop} 을 부른다. 멈추기가 실패하면 까닭을 되돌리고 {@link #STOP_ATTEMPTS} 번까지 다시 시도한다.
 * {@link #close} 뒤에는 까닭을 정하지 않고 멈추기를 부르지 않는다.
 */
@Slf4j
class ProactiveCheckRun implements CheckTurn {

    static final String START_NOTICE = "먼저 살펴보기를 시작했어요";
    static final String NOTHING_NEW_NOTICE = "살펴봤지만 새로 알릴 것이 없어요";
    static final String INVALID_RESULT_NOTICE = "살펴봤지만 결과 형식이 맞지 않아 정리하지 못했어요. 다시 눌러 주세요";
    /** 답이 비어 결과 블록을 읽지 못했을 때의 알림 줄이다. 형식 탓으로 안내하지 않는다. */
    static final String EMPTY_ANSWER_NOTICE = "살펴봤지만 답을 받지 못했어요. 다시 눌러 주세요";

    static final String STOPPED_NOTICE = "살펴보기를 멈췄어요";
    static final String TIME_LIMIT_NOTICE = "시간 한도에 닿아 살펴보기를 멈췄어요";
    static final String TOOL_LIMIT_NOTICE = "도구 호출 한도에 닿아 살펴보기를 멈췄어요";
    static final String BRIEFING_STOPPED_NOTICE = "아침 브리핑을 멈췄어요";

    /** 시간 상한으로 멈췄을 때 살펴보기 줄의 {@code error_code} 다. */
    static final String TIME_LIMIT = "CHECK_TIME_LIMIT";

    /** 도구 호출 상한으로 멈췄을 때 살펴보기 줄의 {@code error_code} 다. */
    static final String TOOL_LIMIT = "CHECK_TOOL_LIMIT";

    /** 상한에 닿은 살펴보기에 멈추기를 부르는 최대 횟수다. 처음 한 번과 다시 시도를 모두 센다. */
    static final int STOP_ATTEMPTS = 3;

    /** 멈추기가 실패한 뒤 다시 시도하기까지 기다리는 시간이다. */
    static final Duration STOP_RETRY_INTERVAL = Duration.ofSeconds(1);

    static final String OPENING = "먼저 살펴보기를 시작한다. 아래 맥락을 보고 이번에 살펴볼 것을 골라 Control Plane 지시대로 살펴본다.";
    static final String EVENT_OPENING = "새 사건 살펴보기를 시작한다. 아래 「새 사건」 의 항목을 사건 실행 규칙대로 살펴본다.";
    static final String NO_RECENT_REPORTED = "최근 보고에서 알린 것이 없다.";
    static final String NO_RECENT_SUGGESTIONS = "최근 제안이 없다.";
    static final String KNOWLEDGE_SEED_OPENING = "개인 지식 처음 채우기를 시작한다. Control Plane 지시대로 지식 문서 초안을 제안한다.";
    /** 처음 채우기 입력에 넣는 열린 할 일 제목의 최대 수다. 만든 순서로 앞에서부터 넣는다. */
    static final int KNOWLEDGE_SEED_FOLLOW_UPS = 30;
    static final String MEMORY_ORGANIZE_OPENING = "하루 기억 정리를 시작한다. Control Plane 지시대로 아래 영역들의 기억을 정리한다.";
    /** 하루 정리 입력에 적는 제안 종류의 이름이다. */
    private static final Map<OrganizeProposal.Kind, String> ORGANIZE_KINDS = Map.of(
        OrganizeProposal.Kind.NEW, "새 문서", OrganizeProposal.Kind.UPDATE, "고치기", OrganizeProposal.Kind.ARCHIVE, "보관");
    static final String BRIEFING_OPENING = "아침 브리핑을 시작한다. Control Plane 지시대로 오늘 아침에 처리하면 좋을 것을 골라 알린다.";

    private final ProactiveCheck check;
    private final boolean evaluation;
    private final boolean renewSession;
    /** 사건 실행이 살펴볼 새 항목이다. 다른 계기는 null 이다. */
    private final EventBatch event;
    private final Deps deps;
    private final ProactiveCheckInput checkInput;
    private final ProactiveCheckResults results;
    private final ProactiveCheckLimits limits;
    /** 아침 브리핑이 맡길 수 있는 에이전트 code 다. 다른 계기는 비어 있다. */
    private final List<String> delegates;
    private final BriefingContext briefingContext;
    /** 비서 제안의 입력 재료다. 다른 계기는 비어 있다. */
    private final SuggestContext suggestContext;
    /** 지켜보기의 입력 재료다. 다른 계기는 null 이다. */
    private final WatchContext watchContext;

    private volatile String input;
    /** 멈춤 알림 줄의 글을 내줬다. 그 줄은 부르는 쪽이 저장했다. */
    private volatile boolean stopped;
    /** 웹 서비스마다의 결과다. 한 번 받은 뒤에는 그 값을 쓴다. */
    private Map<String, BriefingWebOutcomes.Outcome> webOutcomes;


    /**
     * 살펴보기 한 번이 쓰는 저장소와 부품이다. {@code ProactiveCheckService} 가 자기 빈으로 채워 넘긴다.
     *
     * @param executions 지난 살펴보기의 루트 실행 줄을 읽어 Memory 문맥 지문을 견준다
     * @param chat 상한에 닿은 turn 을 멈춘다
     * @param followUps 결과 블록의 제안을 저장하고, 입력에 실을 열린 할 일을 읽는다
     * @param suggestions 입력에 그 사용자와 에이전트의 살펴보기가 낸 최근 제안을 넣는다
     * @param reactions 최근 제안의 마지막 사용자 반응을 읽어 입력에 싣는다
     * @param rooms "그 뒤 사용자가 기본 대화에 보낸 메시지" 를 셀 기본 대화를 찾는다
     * @param wakeMemory 그 에이전트가 받는 기억에서 지난 살펴보기 뒤에 바뀐 항목과 이어진 항목을 꺼내 입력에 싣는다
     */
    record Deps(
        LiveProperties<ProactiveCheckProperties> properties,
        ProactiveCheckRepository checks,
        FollowUpService followUps,
        FollowUpSuggestions suggestions,
        ReactionLedger reactions,
        WakeMemoryRead wakeMemory,
        ChatMessageRepository messages,
        RoomConversations rooms,
        AgentExecutionRepository executions,
        ContextAssembler contextAssembler,
        AssistantNameInstructions assistantName,
        CheckResultParser parser,
        CheckAnswerRenderer renderer,
        CheckReportFactory reportFactory,
        CheckReports reports,
        ChatService chat,
        Clock clock,
        BackgroundTasks backgroundTasks,
        ServiceTimeProperties serviceTime,
        TransactionTemplate transactions,
        MemoryOrganizing organizing,
        TaskSuggestResults taskSuggests,
        ProfileSeedTurns profileSeeds,
        WatchResults watchResults,
        BriefingWebOutcomes webOutcomes,
        BriefingWebServices webServices) {
    }


    /**
     * @param check 이미 저장한 {@code RUNNING} 살펴보기 줄
     * @param evaluation 품질 평가가 연 살펴보기인지. 하루 한도에서 뺀다
     * @param renewSession 이번 살펴보기를 새 session 으로 보낼지
     * @param event 사건 실행이 살펴볼 새 항목. 다른 계기는 null
     * @param delegates 아침 브리핑과 비서 제안이 맡길 수 있는 에이전트 code. 다른 계기는 비어 있다
     * @param watchContext 지켜보기의 입력 재료. 다른 계기는 null
     */
    ProactiveCheckRun(
        CurrentUser owner,
        Long agentId,
        ProactiveCheck check,
        boolean evaluation,
        boolean renewSession,
        EventBatch event,
        List<String> delegates,
        BriefingContext briefingContext,
        SuggestContext suggestContext,
        WatchContext watchContext,
        Deps deps) {
        this.delegates = List.copyOf(delegates);
        this.briefingContext = briefingContext;
        this.suggestContext = suggestContext;
        this.watchContext = watchContext;
        this.check = check;
        this.evaluation = evaluation;
        this.renewSession = renewSession;
        this.event = event;
        this.deps = deps;
        this.checkInput = new ProactiveCheckInput(owner, agentId, check, event, deps);
        this.results = new ProactiveCheckResults(owner, check, event, deps);
        this.limits = new ProactiveCheckLimits(owner, check, deps);
    }


    /** 시작할 때 적은 쓰기 허용 값으로 지시를 고른다. */
    @Override
    public String instructions() {
        if (briefing()) {
            return ProactiveCheckInstructions.briefing(briefingContext);
        }
        if (knowledgeSeed()) {
            return ProactiveCheckInstructions.KNOWLEDGE_SEED_RULES;
        }
        if (check.trigger() == CheckTrigger.MEMORY_ORGANIZE) {
            return ProactiveCheckInstructions.MEMORY_ORGANIZE_RULES
                + (ProactiveCheckGuard.restrictedMemory(check) ? "\n- 전용 기억의 유출을 막으려고 이 실행은 기억 도구만 쓴다."
                    : "\n- 정리에 필요하면 다른 도구도 쓸 수 있다. 바깥 서비스에는 쓰지 않는다. 기억 본문, 비밀값과 다른 사용자 자료를 외부로 보내지 않는다. clarify 는 부르지 않는다.");
        }
        if (check.trigger() == CheckTrigger.PROFILE_SEED) {
            return ProactiveCheckInstructions.PROFILE_SEED_RULES;
        }
        if (check.trigger() == CheckTrigger.TASK_SUGGEST) {
            return ProactiveCheckInstructions.taskSuggest(suggestContext);
        }
        if (check.trigger() == CheckTrigger.WATCH) {
            return ProactiveCheckInstructions.WATCH_RULES;
        }
        String base = ProactiveCheckInstructions.instructions(viewOnly());
        return event == null ? base : base + "\n" + ProactiveCheckInstructions.EVENT_RULES;
    }


    /** 처음 부를 때 시각과 DB 를 읽어 만든다. 다시 불리면 처음 만든 값을 돌려준다. */
    @Override
    public synchronized String input() {
        if (input == null) {
            Instant now = deps.clock().instant();
            input = briefing() ? briefingInput(now) : knowledgeSeed() ? knowledgeSeedInput(now)
                : check.trigger() == CheckTrigger.MEMORY_ORGANIZE ? organizeInput(now)
                    : check.trigger() == CheckTrigger.PROFILE_SEED ? deps.profileSeeds().input(check)
                        : check.trigger() == CheckTrigger.TASK_SUGGEST ? TaskSuggestResults.input(suggestContext, now, deps.serviceTime().zone(), deps.serviceTime().name())
                            : check.trigger() == CheckTrigger.WATCH ? WatchResults.input(watchContext, now, deps.serviceTime().zone(), deps.serviceTime().name())
                                : checkInput.buildInput(now);
        }
        return input;
    }


    /** 아침 브리핑의 입력이다. 시각과 맡길 수 있는 에이전트 code 만 넣는다. 기억 문맥은 지시문의 Memory 구역이 준다. */
    private String briefingInput(Instant now) {
        var localTime = now.atZone(deps.serviceTime().zone());
        return BRIEFING_OPENING + "\n\n지금 시각: " + BriefingInput.now(localTime, deps.serviceTime().name())
            + "\n\n이번에 맡길 수 있는 에이전트 code: " + (delegates.isEmpty() ? "없음" : String.join(", ", delegates))
            + BriefingInput.sections(
                briefingContext, localTime.toLocalDate().minusDays(1), deps.serviceTime().zone(), deps.serviceTime().name());
    }


    /**
     * 처음 채우기의 입력이다. 시각과 그 사용자가 받아들인 열린 할 일({@code OPEN}) 제목만 넣는다. 제목은 바깥 글을 읽은 실행이 적었을 수 있어 {@code <external-data>} 로
     * 감싼다(rule-55). 기억 문맥은 지시문의 Memory 구역이 준다.
     */
    private String knowledgeSeedInput(Instant now) {
        List<String> titles = deps.followUps().openAndProposedOf(check.userId()).stream()
            .filter(item -> item.status() == FollowUpStatus.OPEN)
            .map(FollowUpSnapshot::title)
            .limit(KNOWLEDGE_SEED_FOLLOW_UPS)
            .map(title -> "- " + title)
            .toList();
        return KNOWLEDGE_SEED_OPENING + "\n\n지금 시각: " + now.atZone(deps.serviceTime().zone()).toLocalDateTime().withNano(0)
            + " (" + deps.serviceTime().name() + ")\n\n열린 할 일\n"
            + (titles.isEmpty() ? "없음" : ExternalData.wrap(String.join("\n", titles)));
    }


    /** 하루 정리 실행이면 그 실행의 collection 집합이다. 조립이 이 집합만 넣는다. 판정은 {@link ProactiveCheck#organizeCollections()} 가 갖는다. */
    @Override
    public Set<String> memoryCollections() {
        return check.organizeCollections();
    }


    /**
     * 하루 정리의 입력이다. 오늘 날짜, 그 실행의 영역 집합, 남은 제안 목록(번호, 영역, 종류, 대상 번호, 제목, 본문), 깨진 연결(문서 번호, 제목, 풀리지 않는 key)을 넣는다.
     * 제안과 제목은 바깥 글을 읽은 실행이 남겼을 수 있어 {@code <external-data>} 로 감싼다(rule-55). 기억 문맥은 지시문의 Memory 구역이 그 영역 집합으로 준다.
     */
    private String organizeInput(Instant now) {
        List<String> collections = check.organizeCollections().stream().sorted().toList();
        List<String> lines = collections.stream()
            .flatMap(collection -> deps.organizing().proposalsOf(check.userId(), collection).stream()
                .map(proposal -> "- 번호 " + proposal.id() + ", 영역 " + collection + ", 종류 " + ORGANIZE_KINDS.get(proposal.kind())
                    + (proposal.targets().isEmpty() ? "" : ", 대상 번호 " + proposal.targets()) + "\n  제목: " + proposal.title()
                    + "\n  본문: " + proposal.content()))
            .toList();
        List<String> broken = deps.organizing().brokenLinksOf(check.userId(), Set.copyOf(collections)).stream()
            .map(link -> "- 번호 " + link.memoryId() + ", 제목: " + link.title() + "\n  풀리지 않는 연결: "
                + link.keys().stream().map(key -> "[[" + key + "]]").collect(Collectors.joining(", ")))
            .toList();
        return MEMORY_ORGANIZE_OPENING + "\n\n오늘: " + now.atZone(deps.serviceTime().zone()).toLocalDate()
            + " (" + deps.serviceTime().name() + ")\n정리할 기억 영역: " + (collections.isEmpty() ? "없음" : String.join(", ", collections))
            + "\n\n남은 제안\n" + (lines.isEmpty() ? "없음" : ExternalData.wrap(String.join("\n", lines)))
            + "\n\n깨진 연결\n" + (broken.isEmpty() ? "없음" : ExternalData.wrap(String.join("\n", broken)));
    }


    private boolean knowledgeSeed() {
        return check.trigger() == CheckTrigger.KNOWLEDGE_SEED;
    }


    private boolean briefing() {
        return check.trigger() == CheckTrigger.BRIEFING;
    }


    @Override
    public boolean readsWorkFolder() {
        return check.trigger().readsWorkFolder();
    }


    /** 시작할 때 고른 맡길 곳으로 맡기는 계기(아침 브리핑, 비서 제안)만 맡길 곳 구역을 넣는다. */
    @Override
    public boolean delegates() {
        return check.trigger().choosesDelegates();
    }


    @Override
    public List<String> delegateCodes() {
        return delegates;
    }


    @Override
    public boolean rollsRoom() {
        return briefing();
    }


    @Override
    public String startNotice() {
        return START_NOTICE;
    }


    @Override
    public boolean notifyStart() {
        return check.trigger() == CheckTrigger.MANUAL;
    }


    @Override
    public boolean viewOnly() {
        return check.trigger().viewOnly();
    }


    @Override
    public boolean evaluation() {
        return evaluation;
    }


    @Override
    public boolean renewSession() {
        return renewSession;
    }


    /** 루트 실행을 살펴보기 줄에 적은 뒤 {@code max-duration} 이 지나면 깨는 시간 상한 스레드를 띄운다. */
    @Override
    public void started(Long executionId, String hermesRootSessionId) {
        limits.started(executionId, hermesRootSessionId);
    }


    /** 스트림을 읽는 스레드에서 불린다. 센 값이 {@code max-tool-calls} 를 넘는 첫 순간 멈춘다. */
    @Override
    public void toolStarted(Long executionId) {
        limits.toolStarted(executionId);
    }


    /** 결과 블록을 읽고 검사해 대화에 남길 글과 보고를 정한다. 규칙은 {@link ProactiveCheckResults#answer} 가 갖는다. */
    @Override
    public CheckAnswer answer(Long executionId, String output) {
        // 브리핑은 기본 대화에서 돌아 옮긴 줄을 남기지 않는다
        if (briefing()) {
            return results.briefingAnswer(output, briefingContext, finishWeb());
        }
        if (check.trigger() == CheckTrigger.TASK_SUGGEST) {
            // 비서 제안은 답 대신 그 살펴보기 줄의 봉인 칸에 카드를 남긴다(task-catalog 설계 「제안 결과 받기(PR3)」)
            SuggestReceipt receipt = deps.taskSuggests().receive(check, output, suggestContext);
            return results.quietAnswer(receipt.outcome(), receipt.invalid());
        }
        if (check.trigger() == CheckTrigger.WATCH) {
            // 지켜보기도 답 대신 봉인 칸에 결과를 남긴다. 알림은 예약 작업이 회차를 닫을 때 정한다
            SuggestReceipt watched = deps.watchResults().receive(check, output);
            return results.quietAnswer(watched.outcome(), watched.invalid());
        }
        if (check.trigger() == CheckTrigger.PROFILE_SEED) {
            SuggestReceipt seeded = deps.profileSeeds().receive(check, output);
            return results.quietAnswer(seeded.outcome(), seeded.invalid());
        }
        if (check.trigger().memoryJob()) {
            // 기억 작업은 답과 보고, 무소식 줄을 남기지 않는다. 바꾼 것은 기억 화면과 그날의 알림 줄에 있다
            return results.silentAnswer();
        }
        return results.answer(executionId, output);
    }


    /**
     * 기본 대화에 남길 결과 메시지의 재료다. 브리핑, 처음 채우기, 블록을 읽지 못한 실행, 멈춤 알림 줄을 낸 실행은 비어 있다. 남길지는
     * {@link CheckResultMessages} 가 다섯 칸으로 정한다.
     */
    Optional<CheckResultMaterial> material() {
        return briefing() || stopped ? Optional.empty() : Optional.ofNullable(results.material());
    }


    /** 멈춘 까닭에 맞는 알림 줄의 글이다. 부르면 그 줄을 저장한 것으로 본다. 처음 채우기는 줄을 남기지 않아 null 이다. */
    @Override
    public String stoppedNotice() {
        stopped = true;
        if (check.trigger().quiet()) {
            return null;
        }
        String reason = limits.stopReason();
        if (TIME_LIMIT.equals(reason)) {
            return TIME_LIMIT_NOTICE;
        }
        if (TOOL_LIMIT.equals(reason)) {
            return TOOL_LIMIT_NOTICE;
        }
        return briefing() ? BRIEFING_STOPPED_NOTICE : STOPPED_NOTICE;
    }


    /** 시간 상한 스레드를 깨워 끝내고, 그 뒤로는 상한에 닿아도 멈추기를 부르지 않는다. 줄을 적기 전에 부른다. */
    public void close() {
        limits.close();
    }


    /** 상한에 닿아 멈춘 까닭이 남아 있는지다. 멈추기를 부르는 중이거나 멈췄으면 참이고, 멈추기가 실패했으면 거짓이다. */
    boolean limitStopped() {
        return limits.stopReason() != null;
    }


    /** 멈춤 알림 줄의 글을 이미 내줬는지다. 냈으면 그 줄은 대화에 저장됐다. */
    boolean stoppedNoticeSaved() {
        return stopped;
    }


    /** 이 turn 의 살펴보기 줄. {@link #record} 뒤에는 끝난 상태를 담는다. */
    ProactiveCheck check() {
        return check;
    }


    /** 사건 실행이 살펴본 새 항목이다. 다른 계기는 null 이다. */
    EventBatch event() {
        return event;
    }


    /** 아침 브리핑의 답 끝에서 뗀 알림용 요약 한 줄이다. 없으면 null 이다. */
    String noticeSummary() {
        return results.noticeSummary();
    }


    /** 사건 실행이 알릴 항목 수다. 답을 남기지 않았거나 다른 계기면 0 이다. */
    int notifyCount() {
        return results.notifyCount();
    }


    /** 살펴보기 turn 의 실행 줄. 실행 줄을 만들기 전에 끝났으면 null 이다. */
    Long rootExecutionId() {
        return check.rootExecutionId();
    }


    /**
     * turn 이 끝난 뒤 들고 있던 결과와 셈을 살펴보기 줄에 적는다. 멈춤 알림 줄을 냈으면 {@code STOPPED} 와 멈춘 까닭, 아니면
     * {@code SUCCEEDED} 다. 사용자가 멈췄으면 까닭은 비어 있다.
     *
     * @param delegations 그 트리에서 맡긴 위임 자식 수
     */
    void record(int delegations) {
        Instant now = deps.clock().instant();
        CheckReport report = null;
        if (stopped || results.outcome() == null) {
            check.stop(limits.stopReason(), limits.toolCalls(), delegations, now);
        } else if (results.outcome() == CheckOutcome.INVALID_RESULT) {
            check.succeedInvalid(results.invalidReason(), limits.toolCalls(), delegations, now);
        } else {
            check.succeed(results.outcome(), limits.toolCalls(), delegations, now);
            report = results.pendingReport();
        }
        markWebLogins();
        saveFinished();
        // 보고는 끝난 상태를 저장한 뒤에 적는다. 먼저 적으면 읽음 표시가 아직 도는 줄을 읽었다가 늦게 저장하며 끝난 상태를 덮는다(rule-68).
        deps.reports().record(check, report);
    }


    /** 끝난 살펴보기 줄을 저장한다. 끝까지 답한 브리핑은 짚은 일도 함께 적는다. */
    private void saveFinished() {
        List<ResumeItems.Item> webItems = stopped ? List.<ResumeItems.Item>of() : results.webLogins().stream()
            .map(login -> ResumeItems.Item.ofWeb(login.resumeId(), login.webId(), check.startedAt())).toList();
        if (stopped || !answered(results.outcome()) || !briefing() || (briefingContext.stops().isEmpty() && webItems.isEmpty())) {
            deps.checks().save(check);
            return;
        }
        // 끝까지 답한 브리핑만 짚은 것으로 친다. 모델이 끝났다고 보고 뺀 일도 적어 다음 날 다시 넣지 않는다. 줄 저장과 짚은 일 기록을 한
        // 트랜잭션에서 끝낸다(resume-yesterday 스펙 REQ3).
        ResumeItems items = ResumeItems.of(Stream.concat(briefingContext.stops().stream()
            .map(stop -> new ResumeItems.Item(stop.id(), stop.keys(), stop.lead(), stop.conversationId(), stop.work(),
                stop.stoppedAt(), null, List.of())),
            webItems.stream())
            .toList());
        deps.transactions().executeWithoutResult(status -> {
            deps.checks().save(check);
            deps.checks().recordResumeItems(check.id(), items);
        });
    }


    /**
     * 브리핑이 웹 서비스를 읽은 결과를 한 번 받는다(briefing-personalization 설계 「서비스마다의 시간과 결과」). 범위 판정의 메모리를 지우고 이 실행이 연 화면을
     * 닫으므로 답을 받았든 실패하거나 멈췄든 끝날 때 한 번은 부른다. 브리핑이 아니거나 실행 줄이 없으면 비어 있다. 던지지 않는다.
     */
    private synchronized Map<String, BriefingWebOutcomes.Outcome> finishWeb() {
        if (webOutcomes != null) {
            return webOutcomes;
        }
        webOutcomes = Map.of();
        if (!briefing() || check.rootExecutionId() == null) {
            return webOutcomes;
        }
        try {
            webOutcomes = deps.webOutcomes().finish(check.userId(), check.rootExecutionId(), briefingContext.web());
        } catch (RuntimeException ex) {
            log.warn("브리핑의 웹 서비스 결과를 받지 못했다 checkId={} kind={}", check.id(), ex.getClass().getSimpleName());
        }
        return webOutcomes;
    }


    /** 읽은 결과로 설정의 「로그인 필요」 표시를 고친다. 로그인이 필요했으면 켜고 읽었으면 끈다. 그 밖은 그대로다. 던지지 않는다. */
    private void markWebLogins() {
        Map<String, Boolean> marks = new LinkedHashMap<>();
        finishWeb().forEach((id, end) -> {
            if (end != BriefingWebOutcomes.Outcome.NOT_READ) {
                marks.put(id, end == BriefingWebOutcomes.Outcome.LOGIN_REQUIRED);
            }
        });
        if (marks.isEmpty()) {
            return;
        }
        try {
            deps.webServices().markLogin(check.userId(), marks);
        } catch (RuntimeException ex) {
            log.warn("웹 서비스의 로그인 필요 표시를 고치지 못했다 checkId={} kind={}", check.id(), ex.getClass().getSimpleName());
        }
    }


    /** 멈춘 일이 든 브리핑은 답을 남겼거나, 모델이 멈춘 일을 모두 끝났다고 보고 조용히 끝났다. */
    private static boolean answered(CheckOutcome outcome) {
        return outcome == CheckOutcome.FINDINGS || outcome == CheckOutcome.NOTHING_NEW;
    }


    /** 결과 블록의 제안을 할 일 줄로 저장한다. turn 이 답 메시지를 저장하고 돌아왔을 때만 부른다. */
    void saveSuggestions() {
        results.saveSuggestions();
    }


    /** turn 이 예외로 끝났을 때 살펴보기 줄을 {@code FAILED} 와 그 오류 코드로 적는다. */
    void recordFailure(String errorCode, int delegations) {
        markWebLogins();
        check.fail(errorCode, limits.toolCalls(), delegations, deps.clock().instant());
        deps.checks().save(check);
    }
}
