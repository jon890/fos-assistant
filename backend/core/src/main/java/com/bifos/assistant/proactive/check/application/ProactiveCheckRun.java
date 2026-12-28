package com.bifos.assistant.proactive.check.application;

import static com.bifos.assistant.proactive.check.domain.ProactiveCheck.TIME_LIMIT;
import static com.bifos.assistant.proactive.check.domain.ProactiveCheck.TOOL_LIMIT;

import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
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
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.dto.CheckResultMaterial;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.application.port.CheckPlugins;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 먼저 살펴보기 한 번의 {@link CheckTurn} 이다(ADR-080, ADR-081). 살펴보기마다 새로 만들고 빈으로 두지 않는다.
 *
 * <p>지시와 입력, 답 받기, 끝처리는 {@link CheckKind} 가 종류마다 갖는다. 지시를 고르는 규칙과 대화에
 * 남기는 때는 {@code docs/features/proactive/proactive/flow.md} 의 「Control Plane 지시」 와 「대화에 남는 것」 이 갖는다.
 * 이 조정자는 받은 결과와 셈을 들고 있다가 {@link #record} 로
 * 그 값을 살펴보기 줄에 한 번 적는다. 스트림 스레드와 turn 스레드가 같은 엔티티를 함께 고치지 않게 하기 위해서다.
 *
 * <p>시간과 도구 호출 상한은 {@link ProactiveCheckLimits} 가 지킨다. 뜻은 문서의 「상한」 이 갖는다. 상한에 닿으면 멈춘 까닭을 정하고 가상 스레드에서
 * {@link ChatService#stop} 을 부른다. 멈추기가 실패하면 까닭을 되돌리고 {@link #STOP_ATTEMPTS} 번까지 다시 시도한다.
 * {@link #close} 뒤에는 까닭을 정하지 않고 멈추기를 부르지 않는다.
 */
class ProactiveCheckRun implements CheckTurn {

    static final String START_NOTICE = "먼저 살펴보기를 시작했어요";
    static final String TIME_LIMIT_NOTICE = "시간 한도에 닿아 살펴보기를 멈췄어요";
    static final String TOOL_LIMIT_NOTICE = "도구 호출 한도에 닿아 살펴보기를 멈췄어요";

    /** 상한에 닿은 살펴보기에 멈추기를 부르는 최대 횟수다. 처음 한 번과 다시 시도를 모두 센다. */
    static final int STOP_ATTEMPTS = 3;

    /** 멈추기가 실패한 뒤 다시 시도하기까지 기다리는 시간이다. */
    static final Duration STOP_RETRY_INTERVAL = Duration.ofSeconds(1);

    private final ProactiveCheck check;
    private final boolean evaluation;
    private final SharedQuotaDecision quota;
    private final boolean renewSession;
    /** 종류마다 다른 입력, 지시, 답 받기와 끝처리다. */
    private final CheckKind kind;
    private final Deps deps;
    private final ProactiveCheckLimits limits;

    private volatile String input;
    /** 종류가 받은 답이다. 답을 받기 전에 끝났으면 null 이다. */
    private volatile CheckKindAnswer answered;
    /** 멈춤 알림 줄의 글을 내줬다. 그 줄은 부르는 쪽이 저장했다. */
    private volatile boolean stopped;


    /**
     * 살펴보기 한 번이 쓰는 저장소와 부품이다. {@code ProactiveCheckService} 가 자기 빈으로 채워 넘긴다.
     *
     * @param executions 지난 살펴보기의 루트 실행 줄을 읽어 Memory 문맥 지문을 견준다
     * @param chat 상한에 닿은 turn 을 멈춘다
     * @param followUps 결과 블록의 제안을 저장하고, 입력에 실을 열린 할 일을 읽는다
     * @param suggestions 입력에 그 사용자와 에이전트의 살펴보기가 낸 최근 제안을 넣는다
     * @param reactions 최근 제안의 마지막 사용자 반응을 읽어 입력에 싣는다
     * @param rooms "그 뒤 사용자가 기본 대화에 보낸 메시지" 를 셀 기본 대화를 찾는다
     * @param wakeMemory 그 사용자의 기억에서 지난 살펴보기 뒤에 바뀐 항목과 이어진 항목을 꺼내 입력에 싣는다
     * @param plugins 그 에이전트에 붙은 플러그인의 id 와 이름을 입력에 싣는다
     */
    record Deps(
        LiveProperties<ProactiveCheckProperties> properties,
        ProactiveCheckRepository checks,
        FollowUpService followUps,
        FollowUpSuggestions suggestions,
        ReactionLedger reactions,
        WakeMemoryRead wakeMemory,
        CheckPlugins plugins,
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
        TransactionTemplate transactions) {
    }


    /**
     * @param check 이미 저장한 {@code RUNNING} 살펴보기 줄
     * @param evaluation 품질 평가가 연 살펴보기인지. 하루 한도에서 뺀다
     * @param quota 여는 쪽이 본 하루 한도의 판정. 한도를 보지 않았으면 null
     * @param renewSession 이번 살펴보기를 새 session 으로 보낼지
     */
    ProactiveCheckRun(
        CurrentUser owner, ProactiveCheck check, boolean evaluation, SharedQuotaDecision quota, boolean renewSession, CheckKind kind, Deps deps) {
        this.check = check;
        this.evaluation = evaluation;
        this.quota = quota;
        this.renewSession = renewSession;
        this.kind = kind;
        this.deps = deps;
        this.limits = new ProactiveCheckLimits(owner, check, deps);
    }


    @Override
    public String instructions() {
        return kind.instructions(check);
    }


    @Override
    public InstructionSet instructionSet() {
        return kind.instructionSet();
    }


    /** 처음 부를 때 시각과 DB 를 읽어 만든다. 다시 불리면 처음 만든 값을 돌려준다. */
    @Override
    public synchronized String input() {
        if (input == null) {
            input = kind.input(check, new CheckNow(deps.clock().instant(), deps.serviceTime().zone(), deps.serviceTime().name()));
        }
        return input;
    }


    /** 하루 정리 실행이면 그 실행의 collection 집합이다. 조립이 이 집합만 넣는다. 판정은 {@link ProactiveCheck#organizeCollections()} 가 갖는다. */
    @Override
    public Set<String> memoryCollections() {
        return check.organizeCollections();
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
        return kind.delegates().stream().map(Delegate::code).toList();
    }


    /** 목록에는 사용자가 연결하지 않은 사이트도 있어 브리핑이 그 이름을 확인하지 못한 서비스로 알릴 수 있다. */
    @Override
    public boolean listsPlaybooks() {
        return check.trigger() != CheckTrigger.BRIEFING;
    }


    @Override
    public boolean rollsRoom() {
        return kind.inRoom();
    }


    @Override
    public SharedQuotaDecision quota() {
        return quota;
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
    public boolean startedByPerson() {
        return !check.trigger().unattended();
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


    /** 종류가 답을 받아 정한 글을 돌려주고, 결과는 {@link #record} 까지 들고 있는다. */
    @Override
    public CheckAnswer answer(Long executionId, String output) {
        CheckKindAnswer received = kind.answer(check, executionId, output);
        answered = received;
        return received.answer();
    }


    /**
     * 기본 대화에 남길 결과 메시지의 재료다. 재료를 남기지 않는 종류, 블록을 읽지 못한 실행, 멈춤 알림 줄을 낸 실행은 비어 있다. 남길지는
     * {@link CheckResultMessages} 가 다섯 칸으로 정한다.
     */
    Optional<CheckResultMaterial> material() {
        return stopped || answered == null ? Optional.empty() : Optional.ofNullable(answered.material());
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
        return kind.stoppedNotice();
    }


    @Override
    public String stopReason() {
        return limits.stopReason();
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


    /** 결과 메시지가 출처로 쓸 새 사건 항목이다. 사건 실행이 아니면 null 이다. */
    EventBatch event() {
        return answered == null ? null : answered.event();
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
        if (stopped || answered == null) {
            check.stop(limits.stopReason(), limits.toolCalls(), delegations, now);
        } else if (answered.outcome() == CheckOutcome.INVALID_RESULT) {
            check.succeedInvalid(answered.invalidReason(), limits.toolCalls(), delegations, now);
        } else {
            check.succeed(answered.outcome(), limits.toolCalls(), delegations, now);
            report = answered.report();
        }
        kind.closing(check);
        saveFinished();
        // 보고는 끝난 상태를 저장한 뒤에 적는다. 먼저 적으면 읽음 표시가 아직 도는 줄을 읽었다가 늦게 저장하며 끝난 상태를 덮는다(rule-68).
        deps.reports().record(check, report);
    }


    /** 끝난 살펴보기 줄을 저장한다. 끝까지 답했고 짚은 일이 있으면 줄 저장과 한 트랜잭션에서 적는다. */
    private void saveFinished() {
        ResumeItems items = answeredFully() ? kind.resumeItems(check) : null;
        if (items == null) {
            deps.checks().save(check);
            return;
        }
        deps.transactions().executeWithoutResult(status -> {
            deps.checks().save(check);
            deps.checks().recordResumeItems(check.id(), items);
        });
    }


    /** 멈추지 않고 답을 남겼거나, 모델이 알릴 것이 없다고 보고 조용히 끝났다. */
    private boolean answeredFully() {
        return !stopped && answered != null
            && (answered.outcome() == CheckOutcome.FINDINGS || answered.outcome() == CheckOutcome.NOTHING_NEW);
    }


    /** 답 메시지를 저장한 뒤의 종류별 일이다. turn 이 돌아왔을 때만 줄을 적기 전에 부른다. */
    void answerSaved() {
        kind.answerSaved(check);
    }


    /** 끝난 줄을 적은 뒤의 종류별 일이다. turn 이 돌아왔을 때만 부른다. */
    void ended() {
        kind.ended(check);
    }


    /** 실패했을 때 남길 알림 줄의 글이다. 알림 줄을 남기지 않는 계기면 null 이다. */
    String failedNotice() {
        return check.trigger().quiet() ? null : kind.failedNotice();
    }


    /** turn 이 예외로 끝났을 때 살펴보기 줄을 {@code FAILED} 와 그 오류 코드로 적는다. */
    void recordFailure(String errorCode, int delegations) {
        kind.closing(check);
        check.fail(errorCode, limits.toolCalls(), delegations, deps.clock().instant());
        deps.checks().save(check);
    }
}
