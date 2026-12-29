package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.context.domain.DirectedWriting;
import com.bifos.assistant.chat.modelchoice.application.SharedQuotaGate;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.application.service.TurnModels;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.chat.turn.application.port.PaymentQuestionSection;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.chat.turn.application.dto.CardTurnInput;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.context.application.ChangedPlaybookNotice;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.util.Set;
import java.util.function.Supplier;

import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.chat.turn.application.dto.CarriedResults;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.turn.application.dto.PendingTurn;
import com.bifos.assistant.chat.reply.application.ReplyInput;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.reply.application.dto.ReplySection;
import com.bifos.assistant.chat.turn.application.dto.Routed;
import com.bifos.assistant.chat.turn.application.dto.SkillCommand;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.dto.WaitingNotice;
import com.bifos.assistant.chat.artifact.application.WorkFolderNotice;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.attachment.application.dto.AgentInput;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.domain.ModelResolutionFailure;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.hermes.application.port.HermesModelProviderCredentialClient;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.agent.application.AgentToolService;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.room.application.RoomContext;
import com.bifos.assistant.chat.artifact.infra.ArtifactStore;
import com.bifos.assistant.chat.reply.application.SentOrigins;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.AssistantNameInstructions;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.PlanPreviewInstructions;
import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.usage.application.SkillUseRecorder;
import com.bifos.assistant.usage.execution.application.dto.ContextSourceRef;
import com.bifos.assistant.usage.execution.application.dto.ExecutionContextSnapshot;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.responsetime.domain.PrepPart;
import com.bifos.assistant.usage.responsetime.domain.ResponseTiming;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 대화가 고른 경로에서 turn 을 실행한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatTurnRunner {
    private static final String PERSONAL_IMAGE_UNSUPPORTED_NOTICE = "이 대화에서는 지금 사진을 보낼 수 없어요.";

    static final String IMAGE_UNSUPPORTED_NOTICE = "이 에이전트는 사진을 받지 못해요.";

    private final ExecutionRecorder executions;
    private final ContextAssembler contextAssembler;
    private final InstructionSets instructionSets;
    private final AttachmentService attachments;
    private final ArtifactStore artifactStore;
    private final WorkFolderNotice workFolder;
    private final TurnCancellation turns;
    private final SkillUseRecorder skillUses;
    private final TurnModels turnModels;
    private final ModelExecutionStart modelExecutionStart;
    private final HermesModelProviderCredentialClient profileCredentials;
    private final Clock clock;
    private final ChatTurnRouting chatTurnRouting;
    private final ChatTurnLifecycle chatTurnLifecycle;
    private final ChatRunEvents chatRunEvents;
    private final AgentToolService agentTools;
    private final ChatTurnStopper chatTurnStopper;
    private final PlanPreviewInstructions planPreview;
    private final DelegationTargetsInstructions delegationTargets;
    private final WaitingAsksInstructions waitingAsks;
    private final OpenWorksInput openWorks;
    private final PaymentQuestionSection paymentQuestions;
    private final ChangedPlaybookNotice changedPlaybooks;
    private final AssistantNameInstructions assistantName;
    private final MentionInputs mentionInputs;
    private final RoomContext roomContext;
    private final ConversationNotices notices;
    private final TurnSteers steers;
    private final ChatDeliveryInput deliveryInput;
    private final ReplyInput replyInput;
    private final AgentRuntimes runtimes;
    private final PersonalRunFailures personalFailures;
    private final BackgroundTasks background;
    private final ConversationEventHub hub;
    private final TurnResponseTimes responseTimes;
    private final UnattendedOrigins origins;
    private final SentOrigins sentOrigins;


    /** 대화가 비어 있을 때만 메시지를 저장하고, 같은 차례 잠금을 실행에 넘긴다. */
    public void runCardTurn(CurrentUser user, Long conversationId, Supplier<CardTurnInput> save) {
        Routed routed = chatTurnRouting.route(user, conversationId, "", null, List.of());
        TurnHandle handle = chatTurnRouting.openTurn(user, routed);
        boolean started = false;
        try {
            CardTurnInput input = save.get();
            if (input != null) {
                background.start("card-turn-" + conversationId, () -> runSavedCardTurn(user, routed, handle, input));
                started = true;
            }
        } finally {
            if (!started) {
                turns.close(handle);
            }
        }
    }


    private void runSavedCardTurn(CurrentUser user, Routed routed, TurnHandle handle, CardTurnInput input) {
        Long conversationId = routed.conversation().id();
        Consumer<ChatEvent> emit = event -> hub.publish(conversationId, event);
        try {
            ChatMessage message = input.message();
            emit.accept(ChatEvent.user(routed.conversation().publicId(), message.id(), message.content()));
            var intent = new TurnIntent.Fresh(List.of(), List.of(), null, null, message.id(), input.instruction())
                .withFollowed(List.of(input.originExecutionId()));
            var turn = runTurn(user, routed, message.content(), intent, emit, true, handle);
            emit.accept(ChatEvent.ended(turn));
        } catch (ApiException ex) {
            emit.accept(ChatEvent.error(ex.code().name(), ex.getMessage()));
        } catch (RuntimeException ex) {
            log.warn("카드 메시지 실행 실패 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
            emit.accept(ChatEvent.error(ErrorCode.INTERNAL_ERROR.name(), "internal error"));
        } finally {
            turns.close(handle);
        }
    }


    /**
     * 대화가 고른 모델로 turn 하나를 끝낸다.
     *
     * <p>provider 의 계정이 전부 막히면 그 실행을 {@code PROVIDER_BLOCKED} 로 실패시키고 끝낸다. 다른
     * 모델로 넘기지 않는다. 어느 모델을 쓸지는 사용자가 대화에서 고르기 때문이다.
     *
     * <p>사용자 메시지를 저장하고 첨부를 묶는 것은 한 트랜잭션이다. 그 사이에 다른 요청이 같은 첨부를
     * 먼저 묶으면 메시지 저장도 되돌린다. 빈 제목을 채우는 것도 같은 트랜잭션이라 함께 되돌린다.
     * Hermes 호출은 그 트랜잭션 밖이다. 저장하는 본문은 사용자가 쓴
     * 그대로이고, 사진 자리는 Hermes 입력에만 붙인다.
     *
     * <p>스킬 커맨드이면 Hermes 입력의 글 자리만 {@link SkillCommand#hermesInput()} 으로 바꾸고, 실행 줄을
     * 만든 뒤 그 실행에 {@code COMMAND} 이력을 남긴다. 저장하는 메시지는 그대로 사용자가 친 글이다.
     */
    ChatTurn runTurn(
        CurrentUser user,
        Routed routed,
        String text,
        TurnIntent intent,
        Consumer<ChatEvent> onEvent,
        boolean streaming,
        TurnHandle existingHandle) {
        return runTurn(user, routed, text, intent, onEvent, streaming, existingHandle, "");
    }


    ChatTurn runTurn(
        CurrentUser user, Routed routed, String text, TurnIntent intent, Consumer<ChatEvent> onEvent, boolean streaming,
        TurnHandle existingHandle, String stoppedQuestion) {
        Instant requestReceivedAt = routed.requestReceivedAt();
        Conversation conversation = routed.conversation();
        List<Long> attachmentIds = routed.attached().stream().map(ChatAttachment::id).toList();
        TurnHandle handle = existingHandle == null ? chatTurnRouting.openTurn(user, routed) : existingHandle;
        boolean closesHandle = existingHandle == null;
        ResponseTiming timing = responseTimes.begin(routed, intent, handle);
        // 실행 줄은 만들었고 아직 Hermes 에 보내지 않은 turn 이다. 이 사이의 오류는 아래 catch 가 실행을 닫는다
        PendingTurn unsent = null;
        // Hermes 가 입력과 함께 받은, 연결 준비를 기다리던 일의 알림이다. 받기 전에는 비어 있다
        Optional<WaitingNotice> toldWaiting = Optional.empty();
        Long toldExecutionId = null;
        boolean answered = false;
        try {
            turns.markIntent(handle, intent);
            boolean evaluation = evaluation(intent);
            // 거절될 요청이 요약 실행이나 질문을 남기지 않게 가장 먼저 하루 한도를 본다
            StartKind kind = evaluation ? StartKind.EVALUATION : TurnIntent.startKind(intent);
            SharedQuotaDecision quota = judgeQuota(user, routed, intent, kind);
            // 이 실행의 모든 글을 한 벌로 만든다. 살펴보기는 시작할 때 이미 골랐다
            InstructionSet chosenSet = intent instanceof TurnIntent.ProactiveCheck check ? check.check().instructionSet() : null;
            InstructionSet set = chosenSet == null ? instructionSets.current() : chosenSet;
            // 질문을 저장하기 전에 읽는다. 대화방의 요약 알림 줄은 질문 앞에 남고, 맡김의 최근 줄과 대화 에이전트가 받을 맡김은 이번 질문 앞까지다.
            String lead = leadOf(roomLead(user, routed, intent, evaluation, quota), mentionInputs.lead(conversation, intent), carriesRequest(intent));
            // 중지한 답이 맡긴 하위 작업처럼 자동 turn 을 열지 않은 결과를 사용자가 보낸 turn 입력 앞에 넣는다(스펙 agent-team DECISION34)
            CarriedResults carried = deliveryInput.carriedInput(conversation.id(), intent);
            lead = openWorks.prependTo(carried.prependTo(lead), user, conversation.id(), intent, set);
            Optional<WaitingNotice> waiting = openWorks.waitingConnections(user, conversation.id(), text, intent);
            lead = OpenWorksInput.prepend(waiting, lead);
            lead = withSection(paymentQuestions.section(user.id(), conversation.id(), intent), lead);
            // 날이 바뀌면 위의 roomLead 가 session 을 먼저 바꾸므로 새 session 이 읽은 것만 본다
            String session = RunSession.ofConversation(conversation.hermesSessionId(), conversation.hermesRootSessionId()).correlationSessionId();
            lead = withNotice(changedPlaybooks.text(conversation.id(), session), lead, carriesRequest(intent));
            Long questionId = timing.measure(PrepPart.SAVE, () -> chatTurnRouting.saveQuestion(user, conversation, text, attachmentIds, routed.reply(), intent, onEvent));
            // 폴더를 만들기 전에 잡는다. 이 시각 뒤에 바뀐 HTML 이 이 turn 의 결과물이다.
            Instant startedAt = clock.instant();
            artifactStore.ensureFolder(conversation.id());
            SkillCommand command = routed.command();
            String cardLead = intent instanceof TurnIntent.Fresh fresh && fresh.cardInstruction() != null
                ? fresh.cardInstruction() + "\n\n" : "";
            String asked = cardLead + (command == null ? text : command.hermesInput()) + inputSuffixOf(intent);
            if (!cardLead.isEmpty()) {
                asked = cardLead + ExternalData.wrap(text);
            }
            // 답장으로 집은 것은 사진 참조 뒤, 질문 앞에 넣고 이미지를 이번 사진과 한 예산으로 함께 넣는다(스펙 chat-reference REQ7)
            // 대기 줄에서 합친 질문은 글마다 가리킨 메시지를 따로 넣는다(open-ask-cards 설계 「실행 입력」)
            ReplySection reply = replyInput.section(user, conversation.id(), routed.reply(), partRepliesOf(intent, text), resumesOf(intent));
            String asking = asked;
            AgentInput agentInput = attachments.agentInput(
                set, conversation.id(), routed.attached(), embedded -> stoppedQuestion + reply.text().apply(embedded) + asking, reply.extras(), reply.labels(),
                runtimes.maxImages(routed.agent().runtimeTarget()));
            // 사용자가 보낸 글만 질문으로 넘긴다. 자동 turn 의 글은 Control Plane 이 정한 것이라 기억을 고르는 데 쓰지 않는다
            // 하루 정리 실행은 그 실행의 collection 집합의 개인 기억만 받는다(ADR-20261214 / memory-organize-all-areas)
            Set<String> organizeCollections = intent instanceof TurnIntent.ProactiveCheck check ? check.check().memoryCollections() : null;
            timing.start(PrepPart.CONTEXT);
            // 문맥 조립과 도구 호출이 같은 값을 보게 한 번만 정해 실행 줄에 함께 적는다
            boolean fromUnattendedWork = fromUnattendedWork(user, conversation, intent);
            AssembledContext context = organizeCollections != null
                ? contextAssembler.assembleIn(user, MemoryAccess.organize(organizeCollections), null)
                : contextAssembler.assemble(user, routed.agent().id(), questionOf(intent, text), fromUnattendedWork);
            // 질문마다 바뀌는 관련 기억은 지침이 아니라 질문 글 앞에 붙인다. 지침이 대화 내내 같아야 대화 기록이 prompt cache 에 맞는다
            // 셸·파일 도구가 실행 공간에서 돌면 넣을 파일을 /workspace/ 에 만들게 하고, 혼자 쓰는 에이전트에게는 작업 폴더 읽는 법을 알린다(file-space-read REQ8)
            boolean noWorkFolder = organizeCollections != null || intent instanceof TurnIntent.ProactiveCheck turn && !turn.check().readsWorkFolder();
            String input = workFolder.preamble(conversation, user.id(), routed.agent(), noWorkFolder) + questionInput(context, lead, agentInput.text());
            // 먼저 살펴보기는 기억을 저장할 수 있고 지우기만 받지 않는다. 기억 지침은 싣지 않는다
            boolean proactiveCheck = intent instanceof TurnIntent.ProactiveCheck;
            context = contextAssembler.withResponseInstructions(context, user, TurnIntent.scope(intent), !fromUnattendedWork,
                !(intent instanceof TurnIntent.DelegationResults), set,
                !(intent instanceof TurnIntent.ProactiveCheck listing) || listing.check().listsPlaybooks());
            // 먼저 살펴보기는 다른 에이전트에 맡기지 않으므로 맡길 곳도 넣지 않는다(ProactiveCheckInstructions). 아침 브리핑은 맡긴다
            if (!proactiveCheck) {
                context = planPreview.appendTo(context, TurnIntent.scope(intent));
                context = delegationTargets.appendTo(context, user, conversation, routed.agent(), intent, quota);
                // 답을 기다리는 맡은 에이전트의 질문이 있으면 입력창 글이 그 답인지 비서가 판단하게 한다(delegated-ask 스펙 DECISION12)
                // 답 중 글 판단이 켜진 사용자는 이 질문을 입력 앞의 맡긴 일 구역에서 받는다(mid-turn-message 설계 DECISION10)
                context = openWorks.replacesWaitingAsks(user) ? context : waitingAsks.appendTo(context, user.id(), conversation.id());
            } else if (intent instanceof TurnIntent.ProactiveCheck proactive && proactive.check().delegates()) {
                context = delegationTargets.appendTo(context, user, conversation, routed.agent(), intent, quota, proactive.check().delegateCodes());
            }
            boolean viewOnly = viewOnly(user, conversation, intent);
            context = context.withInstructions(UnattendedInstructions.appendTo(context.instructions(), viewOnly,
                intent instanceof TurnIntent.Scheduled scheduled ? scheduled.directedWrites() : DirectedWriting.NONE));
            // 예약 작업, 그 결과 답과 다시 전하는 답, 로그인 뒤 이어 가는 답이 모두 여기를 지난다. 먼저 살펴보기는 빼서 하루 정리가 묶음을 읽고 보관하게 둔다
            if (fromUnattendedWork && !proactiveCheck) {
                context = context.withInstructions(context.instructions() + "\n\n" + UnattendedInstructions.NO_LINKED_RECORDS);
            }
            // 사용자마다 다른 비서 이름은 공통 지시와 맡길 곳 뒤에 둔다. 모든 사용자에게 같은 앞부분이 바뀌지 않는다(agent-avatar spec REQ3)
            context = assistantName.appendTo(context, user, routed.agent());
            timing.stop(PrepPart.CONTEXT);
            ExecutionContextSnapshot snapshot = new ExecutionContextSnapshot(
                context.chars(),
                null,
                context.instructionsHash(),
                context.omittedItems(),
                sourceRefs(context, intent),
                fromUnattendedWork,
                viewOnly)
                    .continuingBrowserOf(intent instanceof TurnIntent.LoginContinuation continuation ? continuation.originExecutionId() : null);

            StartedModelExecution<PendingTurn> started;
            try {
                AssembledContext launchContext = context;
                started = modelExecutionStart.start(
                    user, routed.agent(), kind, quota,
                    current -> timing.measure(PrepPart.TIER, () -> turnModels.resolve(user, conversation, current, TurnIntent.modelSource(intent))),
                    (current, resolved, scope) -> chatTurnLifecycle.begin(
                        user, routed.withAgent(current), input, agentInput.images(), launchContext,
                        snapshot.withQuotaScope(scope),
                        resolved.choice(), resolved.tier(), intent, requestReceivedAt, onEvent));
            } catch (ModelResolutionFailure failure) {
                RuntimeException ex = failure.failure();
                PendingTurn failed = chatTurnLifecycle.begin(user, routed, input, agentInput.images(), context,
                    snapshot.withQuotaScope(evaluation ? QuotaScope.EVALUATION : null),
                    ModelChoice.defaults(), null, intent, requestReceivedAt, onEvent);
                String code = ex instanceof ApiException api ? api.code().name() : "MODEL_TIER_RESOLVE_FAILED";
                // 실패한 실행에도 질문을 잇는다. 맡김이면 이 연결로 맡김 질문을 가리고 다음 turn 에 실패로 싣는다.
                chatTurnLifecycle.recordQuestion(failed.execution().id(), questionId, intent);
                responseTimes.open(timing, failed.execution().id());
                chatRunEvents.failBeforeRun(failed, ex, code);
                throw ex;
            }
            ModelChoice choice = started.model().choice();
            PendingTurn pending = started.execution();
            unsent = pending;
            if (command != null) {
                skillUses.recordCommand(pending.execution().id(), command.name());
            }
            chatTurnLifecycle.recordQuestion(pending.execution().id(), questionId, intent);
            responseTimes.open(timing, pending.execution().id());
            turns.rekey(handle, pending.execution().id());
            steers.turnStarted(handle, pending.execution().id());
            if (intent instanceof TurnIntent.ProactiveCheck proactive) {
                chatTurnLifecycle.startCheck(proactive.check(), pending);
            }
            if (streaming) {
                // 이어 가는 turn 은 이어 간 답의 번호를 함께 보내 흐르는 동안에도 그 답에 붙여 그리게 한다
                onEvent.accept(ChatEvent.started(
                    conversation.publicId(), pending.execution().id(),
                    chatTurnLifecycle.continuedAnswerId(conversation.id(), intent)).withAppliedSkill(command == null ? null : command.name()));
            }

            // [이어 하기] 로 보낸 글의 turn 이면 Hermes 로 보내기 전에 루트 실행을 알린다. 웹 서비스 읽기 turn 의 브라우저 범위가 이 번호로 정해진다
            replyInput.resumeStarted(user, conversation.id(), resumesOf(intent), pending.execution().id());
            steers.awaitEarlyJudgments(handle);
            if (turns.isStopConfirmed(handle)
                || turns.shouldStopBeforeSubmit(pending.execution().id())) {
                return chatTurnStopper.stoppedTurn(handle, pending, null, choice, startedAt);
            }
            String runId = null;
            RunResult result;
            try {
                if (started.model().category() != null && !agentInput.images().isEmpty()
                    && !profileCredentials.allowsNativeImages(pending.agent().hermesProfile(), choice.provider(), choice.model())) {
                    String code = "IMAGE_UNSUPPORTED";
                    executions.fail(pending.execution(), code);
                    chatRunEvents.append(pending, ExecutionEventType.RUN_FAILED, code);
                    notices.post(conversation.id(), PERSONAL_IMAGE_UNSUPPORTED_NOTICE);
                    throw new ApiException(ErrorCode.HERMES_RUN_FAILED, "the selected model cannot receive photos");
                }
                if (attachments.allOf(conversation.id()).stream().anyMatch(photo -> photo.messageId() != null && photo.isPhoto())) {
                    try {
                        agentTools.ensureAttachmentInspection(pending.agent());
                    } catch (RuntimeException ex) {
                        executions.fail(pending.execution(), "ATTACHMENT_INSPECTION_UNAVAILABLE");
                        chatRunEvents.append(
                            pending, ExecutionEventType.RUN_FAILED, "ATTACHMENT_INSPECTION_UNAVAILABLE");
                        throw ex;
                    }
                }
                unsent = null; // 여기부터는 submit 이 스스로 닫는다
                runId = chatRunEvents.submit(pending);
                if (runId == null) {
                    return chatTurnStopper.stoppedTurn(handle, pending, null, choice, startedAt);
                }
                // Hermes 가 입력을 받은 뒤에 전했다고 적는다. 보내기 전에 멈추거나 실패하면 다음 메시지에 다시 넣는다
                deliveryInput.markCarried(conversation.id(), carried);
                // 비서가 그 일을 이미 했을 수 있다. 뒤에 멈추거나 실패해도 서버가 같은 일을 다시 시작하지 않게 여기서 기다림을 끝낸다
                toldWaiting = waiting;
                toldExecutionId = pending.execution().id();
                openWorks.told(waiting, toldExecutionId);
                // 한 번에 받는 경로도 사건 스트림을 연다. 화면으로 흘릴 곳은 없고 도구 사건을 실행 기록에 남기려는 것이다(ADR-090).
                chatRunEvents.relay(pending, runId, handle, streaming ? onEvent : null);
                // 성공했는데 답이 비면 같은 세션에 한 번 다시 묻는다(answer-quality 스펙 REQ21)
                RunResult first = chatRunEvents.awaitCompletion(pending, runId);
                steers.runEnded(handle, first); // 다시 묻기가 실패해도 첫 run 의 끼운 글 전달 상태로 정리한다
                result = chatRunEvents.askAgainIfEmpty(handle, pending, choice, first, streaming ? onEvent : null);
                chatRunEvents.failIfStillEmpty(handle, pending, choice, result);
            } catch (RuntimeException ex) {
                chatTurnStopper.cancelIfStopConfirmed(handle, pending, choice);
                throw ex;
            } finally {
                turns.untrackRun(pending.execution().id(), runId);
            }

            if (turns.isStopConfirmed(handle) || result.outcome() == RunOutcome.CANCELLED) {
                return chatTurnStopper.stoppedTurn(handle, pending, result, choice, startedAt);
            }
            if (result.succeeded()) {
                ChatTurn completed = chatTurnLifecycle.finish(pending, result, choice);
                turns.markFinished(handle);
                answered = true;
                return chatTurnLifecycle.recorded(completed, startedAt);
            }
            if (result.providerBlocked()) {
                executions.fail(
                    pending.execution(), pending.agent(), result, choice, ErrorCode.PROVIDER_BLOCKED.name());
                chatRunEvents.append(pending, ExecutionEventType.RUN_FAILED, ErrorCode.PROVIDER_BLOCKED.name());
                noticePersonalFailure(conversation, started, pending, result);
                throw new ApiException(ErrorCode.PROVIDER_BLOCKED, "every account of the chosen provider is blocked");
            }
            executions.fail(pending.execution(), pending.agent(), result, choice, hermesStatus(result));
            chatRunEvents.append(pending, ExecutionEventType.RUN_FAILED, hermesStatus(result));
            if (RunResult.IMAGE_UNSUPPORTED.equals(result.statusLabel())) {
                notices.post(conversation.id(), IMAGE_UNSUPPORTED_NOTICE);
            }
            noticePersonalFailure(conversation, started, pending, result);
            if (result.quotaExhausted()) {
                throw new ApiException(ErrorCode.MODEL_QUOTA_EXHAUSTED, "the usage limit of the chosen model is reached");
            }
            throw new ApiException(ErrorCode.HERMES_RUN_FAILED, "the agent run did not complete");
        } catch (RuntimeException ex) {
            if (unsent != null) {
                chatRunEvents.failBeforeRun(unsent, ex);
            }
            if (!turns.isStopConfirmed(handle)) {
                openWorks.failedAfterTold(toldWaiting);
            }
            throw ex;
        } finally {
            // 끝난 방식대로 이 turn 의 steer 말풍선을 정리한다. 잠금을 풀기 전이다(ADR-20261116 / run-steer)
            steers.turnEnded(handle, routed.conversation().id());
            openWorks.finished(toldWaiting, toldExecutionId, answered);
            responseTimes.end(timing);
            if (closesHandle) {
                turns.close(handle);
            }
        }
    }


    /** 개인 구독 범주 실행의 실패면 그 종류의 안내를 대화에 남긴다(Claude 구독 설계 「실패 분류」). */
    private void noticePersonalFailure(
        Conversation conversation, StartedModelExecution<PendingTurn> started, PendingTurn pending, RunResult result) {
        personalFailures.handle(started, pending.agent().id(), pending.execution().id(), result)
            .ifPresent(text -> notices.post(conversation.id(), text));
    }


    /**
     * 이 turn 이 사람이 시작하지 않은 일에서 나왔는가. 규칙은 {@code docs/features/proactive/next-step-habit/design.md} 의 「사람이 시작한 일인지 판정하기」 가
     * 갖는다. 그만둔 뒤의 마무리 답은 어느 일의 것인지 남아 있지 않아 참이다.
     */
    private boolean fromUnattendedWork(CurrentUser user, Conversation conversation, TurnIntent intent) {
        return switch (intent) {
            case TurnIntent.Fresh ignored -> false;
            case TurnIntent.RetryQuestion retry -> origins.questionFromUnattendedWork(user.id(), conversation.id(),
                retry.question() == null ? null : retry.question().id());
            case TurnIntent.DelegationResults results -> results.fromUnattendedWork();
            case TurnIntent.LoginContinuation continuation -> origins.fromUnattendedWork(continuation.originExecutionId());
            case TurnIntent.Scheduled ignored -> true;
            case TurnIntent.ProactiveCheck ignored -> true;
            case TurnIntent.StopReply ignored -> true;
        };
    }


    /**
     * 사용자가 없을 때 돌아 바깥 서비스를 보기만 하는 turn 인가. 사용자 메시지로 보낸 글과 그 다시 시도는 {@link SentOrigins} 가
     * 정한다. 로그인 뒤 이어 가는 답, 그만둔 뒤의 마무리 답, 맡긴 일의 결과를 전하는 답은 처음 연 실행의 값을 물려받는다. 정한 값은 실행 줄에 적어 그 뒤의 실행이 읽는다.
     */
    private boolean viewOnly(CurrentUser user, Conversation conversation, TurnIntent intent) {
        return switch (intent) {
            case TurnIntent.Fresh ignored -> sentOrigins.viewOnly(user, conversation.id(), sentPartsOf(intent));
            case TurnIntent.RetryQuestion ignored -> sentOrigins.viewOnly(user, conversation.id(), sentPartsOf(intent));
            case TurnIntent.StopReply reply -> origins.viewOnly(reply.originExecutionId());
            case TurnIntent.DelegationResults results -> results.viewOnly();
            case TurnIntent.LoginContinuation continuation -> origins.viewOnly(continuation.originExecutionId());
            case TurnIntent.Scheduled ignored -> true;
            case TurnIntent.ProactiveCheck proactive -> proactive.check().viewOnly();
        };
    }


    /**
     * 품질 평가의 turn 인가. 참이면 어느 계정으로 돌든 하루 한도에서 뺀다. 평가 실행기가 적은 표시나 이어 가는 원래 실행만 보고, 사용자가 평가용인지는 보지
     * 않는다. 평가용 사용자가 화면에서 직접 한 대화와 다시 시도는 한도에 든다(docs/features/admin/usage-daily-quota/design.md 의 "저장").
     */
    private boolean evaluation(TurnIntent intent) {
        return switch (intent) {
            case TurnIntent.Fresh fresh -> fresh.evaluation();
            case TurnIntent.RetryQuestion ignored -> false;
            case TurnIntent.DelegationResults results -> results.evaluation();
            case TurnIntent.LoginContinuation continuation -> origins.evaluation(continuation.originExecutionId());
            case TurnIntent.StopReply reply -> origins.evaluation(reply.originExecutionId());
            case TurnIntent.Scheduled scheduled -> scheduled.evaluation();
            case TurnIntent.ProactiveCheck proactive -> proactive.check().evaluation();
        };
    }


    /** 예약 작업과 살펴보기는 발화를 열기 전에 판정했으므로 다시 보지 않는다. 그 밖의 새 요청은 여기서 판정하고, 거절하면 이 요청이 만든 빈 대화를 지운다. */
    private SharedQuotaDecision judgeQuota(CurrentUser user, Routed routed, TurnIntent intent, StartKind kind) {
        SharedQuotaDecision judged = TurnIntent.quota(intent);
        if (judged != null) {
            return judged;
        }
        try {
            return turnModels.judgeQuota(user, routed.conversation(), routed.agent(), kind, TurnIntent.modelSource(intent));
        } catch (ApiException ex) {
            if (routed.created() && SharedQuotaGate.stopped(ex)) {
                chatTurnRouting.deleteCreatedConversation(routed.conversation().id());
            }
            throw ex;
        }
    }


    /** 연결이 만든 예약 작업이 Hermes 입력 끝에만 붙이는 글이다. 없으면 빈 글이다. */
    private static String inputSuffixOf(TurnIntent intent) {
        if (intent instanceof TurnIntent.Fresh fresh) {
            return fresh.planEdit();
        }
        return intent instanceof TurnIntent.Scheduled scheduled && scheduled.inputSuffix() != null ? scheduled.inputSuffix() : "";
    }


    /**
     * 대화방의 요약 단락이다. 사용자가 보낸 turn 과 예약 turn, 아침 브리핑은 날짜를 넘었으면 먼저 요약하고 새 session 으로 바꾼다.
     * 예약 turn 이나 브리핑이 그날 session 의 첫 성공이어도 요약이 Hermes 에 들어가게 단락도 붙인다(single-chat-ui 설계 DECISION6).
     * 그 밖의 turn 은 판정하지 않고 요약만 붙인다. 요약을 미리 만든 뒤에는 맡긴 결과를 전하는 turn 이 새 session 의 첫 turn 일 수 있다.
     * 대화방이 아닌 대화는 빈 글이다.
     */
    private String roomLead(CurrentUser user, Routed routed, TurnIntent intent, boolean evaluation, SharedQuotaDecision quota) {
        Conversation conversation = routed.conversation();
        boolean briefing = intent instanceof TurnIntent.ProactiveCheck proactive && proactive.check().rollsRoom();
        // 이 대화는 잠금을 잡기 전에 읽었다. 그 사이 예약 작업이 날을 넘겼으면 옛 session 으로 다시 요약하거나 답하지 않게 새로 읽는다
        roomContext.refresh(conversation);
        if (intent instanceof TurnIntent.Fresh || intent instanceof TurnIntent.Scheduled || briefing) {
            roomContext.rollIfNewDay(
                user, routed.agent(), conversation, evaluation, quota, notice -> notices.publish(conversation.id(), notice));
        }
        return roomContext.carriedLead(conversation);
    }


    /**
     * 입력 앞 단락과 사용자 글을 잇는다. 질문과 관련된 기억 글이 있으면 맨 앞에 두고, 사용자 글 앞에 {@code [사용자 메시지]} 표지가 오게 한다.
     * 앞 단락이 이미 그 표지로 끝나면 다시 붙이지 않는다. 기억 글이 없으면 지금까지와 같은 글이다.
     */
    static String questionInput(AssembledContext context, String lead, String text) {
        if (context.turnMemory() == null || lead.endsWith(MentionInputs.USER_MESSAGE_LABEL)) {
            return context.inputWithTurnMemory(lead + text);
        }
        return context.inputWithTurnMemory(lead + MentionInputs.USER_MESSAGE_LABEL + text);
    }


    /** 다른 단락 앞에 구역을 둔다. 뒤에 붙일 단락이 없으면 사용자 메시지 머리를 붙인다. */
    private static String withSection(String section, String lead) {
        return section.isEmpty() || !lead.isEmpty() ? section + lead : section + MentionInputs.USER_MESSAGE_LABEL;
    }


    /** 입력이 사용자나 작업이 시킨 글인 turn 인가. 맡긴 결과 전달, 로그인 뒤 이어 가기, 마무리 답의 입력은 Control Plane 이 정한 글이다. */
    private static boolean carriesRequest(TurnIntent intent) {
        return !(intent instanceof TurnIntent.DelegationResults
            || intent instanceof TurnIntent.LoginContinuation
            || intent instanceof TurnIntent.StopReply);
    }


    /**
     * 대화방 요약 단락 뒤에 맡김 단락을 잇는다. 요약만 있으면 그 뒤에 사용자 메시지 머리를 붙인다. 맡김 단락은 이미 그 머리로 끝난다.
     *
     * @param request 입력이 시킨 글이다. 거짓이면 Control Plane 의 글이 사용자 메시지로 읽히지 않게 머리를 붙이지 않는다
     */
    static String leadOf(String roomLead, String mentionLead, boolean request) {
        if (roomLead.isEmpty() || !request) {
            return roomLead + mentionLead;
        }
        return roomLead + (mentionLead.isEmpty() ? MentionInputs.USER_MESSAGE_LABEL : mentionLead);
    }


    /** 바뀐 작업 지식의 알림을 앞 단락 앞에 둔다. 뒤에 앞 단락이 없고 시킨 글이 오면 사용자 메시지 머리를 붙인다. */
    static String withNotice(String notice, String lead, boolean request) {
        if (notice.isEmpty()) {
            return lead;
        }
        return notice + "\n\n" + (lead.isEmpty() && request ? MentionInputs.USER_MESSAGE_LABEL : lead);
    }


    /** 합친 질문의 글마다 가리킨 메시지다. 새 질문은 대기 줄의 경계, 다시 시도는 저장된 질문의 경계에서 꺼낸다. 없으면 빈 목록이다. */
    static List<SentParts.PartReply> partRepliesOf(TurnIntent intent, String text) {
        if (intent instanceof TurnIntent.Fresh fresh && fresh.parts() != null) {
            return fresh.parts().replies(fresh.questionText() != null ? fresh.questionText() : text);
        }
        if (intent instanceof TurnIntent.RetryQuestion retry && retry.question() != null
            && retry.question().sentParts() != null) {
            return retry.question().sentParts().replies(retry.question().content());
        }
        return List.of();
    }


    /** [이어 하기] 로 보낸 글의 브리핑 답과 항목이다. 꺼내는 자리는 {@link #partRepliesOf} 와 같다(resume-yesterday 설계 「다시 시키기(PR2)」). */
    static List<ResumeRef> resumesOf(TurnIntent intent) {
        SentParts parts = sentPartsOf(intent);
        return parts == null ? List.of() : parts.resumes();
    }


    /** 새로 보낸 글이나 다시 시도하는 질문의 글마다 경계다. 사용자가 직접 쓴 글뿐이거나 다른 turn 이면 null 이다. */
    private static SentParts sentPartsOf(TurnIntent intent) {
        return intent instanceof TurnIntent.Fresh fresh ? fresh.parts()
            : intent instanceof TurnIntent.RetryQuestion retry && retry.question() != null ? retry.question().sentParts() : null;
    }


    /** 질문과 관련된 기억을 고를 글이다. 사용자가 보낸 turn 과 그 다시 시도만 글을 넘긴다. */
    static String questionOf(TurnIntent intent, String text) {
        return intent instanceof TurnIntent.Fresh || intent instanceof TurnIntent.RetryQuestion ? text : null;
    }


    /**
     * 실행에 남길 문맥 항목의 참조다. 결과를 전하는 turn 이면 Memory 항목 뒤로 입력에 실은 결과 항목을 잇는다(ADR-071).
     *
     * <p>Memory 항목이 없는 turn 은 결과 항목만 남는다.
     */
    static List<ContextSourceRef> sourceRefs(AssembledContext context, TurnIntent intent) {
        if (!(intent instanceof TurnIntent.DelegationResults results)
            || results.items().isEmpty()) {
            return context.sourceRefs();
        }
        List<ContextSourceRef> refs = new ArrayList<>(context.sourceRefs());
        results.items().forEach(item -> refs.add(item.sourceRef()));
        return refs;
    }


    static String hermesStatus(RunResult result) {
        return result.statusLabel() == null ? "UNKNOWN" : result.statusLabel().toUpperCase();
    }
}
