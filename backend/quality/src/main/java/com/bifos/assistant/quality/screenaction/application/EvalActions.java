package com.bifos.assistant.quality.screenaction.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.WorkAskView;
import com.bifos.assistant.followup.application.service.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.service.FollowUpService;
import com.bifos.assistant.followup.application.dto.ConfirmCard;
import com.bifos.assistant.followup.application.dto.ConfirmCardState;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkSubtaskView;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.quality.screenaction.domain.EvalActionRejected;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.worktree.application.ApprovalRetries;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 평가 문항 차례의 화면 단추 동작을 평가 사용자로 누른다(docs/features/admin/eval-screen-actions/design.md 의 「차례 동작」).
 *
 * <p>동작마다 그 단추의 컨트롤러가 부르는 서비스를 그대로 부른다. 평가만의 허락이나 판정은 두지 않는다. 예외는 단추가 아닌 준비 동작
 * {@code approval-unexecuted} 하나다(설계 DECISION1). 대상을 하나로 정하지 못하거나 서비스가 거절하면 누르지 않고 까닭을 돌려준다. 부르는 쪽이 그 문항을
 * 동작 실패로 끝낸다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalActions {

    private final FollowUpConfirmCards confirmCards;
    private final FollowUpService followUps;
    private final DelegatedTaskCards taskCards;
    private final DelegatedAskAnswers answers;
    private final ConnectorActionRepository connectorActions;
    private final ConnectorActionService approvals;
    private final WorkViews works;
    private final DelegatedAsks asks;
    private final EvalOutsideActions outside;
    private final ApprovalRetries retries;


    /**
     * 동작 하나를 한다.
     *
     * @param trail 문항 하나 동안 누른 대상을 모은다. 판정이 그 대상의 상태를 본다
     * @return 하지 못한 까닭. 했으면 null
     */
    public String run(CurrentUser user, Long conversationId, UUID conversationPublicId, EvalAction action, EvalActionTrail trail) {
        try {
            return switch (action.type()) {
                case FOLLOW_UP_CONFIRM -> pressConfirm(user, conversationPublicId, action, trail);
                case ASK_ANSWER -> answer(user, conversationId, action, trail);
                case APPROVAL_UNEXECUTED -> closeUnexecuted(user, conversationId, trail);
                case APPROVAL_CLOSE -> acknowledge(user, conversationId, trail);
                case APPROVAL_RETRY -> retry(user, conversationId, conversationPublicId, trail);
                case WORKSPACE_IMPORT, TASK_KNOWLEDGE_REVIEW, BROWSER_GIVE_BACK, HANDOFF_FINISH ->
                    outside.run(user, conversationId, action, trail);
                case BROWSER_TAKEOVER -> throw new IllegalArgumentException("browser-takeover must run during the turn");
            };
        } catch (ApiException ex) {
            log.warn("평가 문항의 동작을 서버가 거절했다 type={} code={}", action.type(), ex.code());
            return "서버가 거절했어요 " + ex.code().name();
        }
    }


    /**
     * 첫 차례 앞에 문항을 준비한다(설계 「문항 준비」). 이 문항의 동작과 준비가 대화 밖에 만든 것은 {@code made} 로 바로 문항 줄에 적는다.
     *
     * @return 준비하지 못한 까닭을 {@code 문항 준비: } 뒤에 붙인 문구. 했으면 null
     */
    public String prepare(CurrentUser user, EvalQuestion question, EvalActionTrail trail, Consumer<MadeThing> made) {
        trail.recordsTo(made);
        String failure;
        try {
            failure = outside.prepare(user, question, trail);
        } catch (ApiException ex) {
            log.warn("평가 문항의 준비를 서버가 거절했다 question={} code={}", question.id(), ex.code());
            failure = "서버가 거절했어요 " + ex.code().name();
        }
        return failure == null ? null : "문항 준비: " + failure;
    }


    /**
     * 차례가 도는 동안 부를 확인이다(설계 「동작하는 때와 기다림」 의 {@code during}). 부를 때마다 다음 동작을 할 때가 됐는지 보고, 됐으면 한다. 가져오기는 비서 일이
     * 브라우저 차례를 쥔 때다. 그래야 그 일이 「사람이 가져감」 으로 멈추고 이어 갈 카드를 남긴다.
     *
     * @return 동작을 모두 했으면 참이 되는 확인. 서버가 거절하면 예외로 기다리기를 끝낸다
     */
    public BooleanSupplier during(CurrentUser user, Long conversationId, UUID conversationPublicId, List<EvalAction> actions,
        EvalActionTrail trail, int index, LongSupplier lastEvent) {
        trail.startDuring();
        return () -> {
            while (trail.duringCount() < actions.size()) {
                EvalAction action = actions.get(trail.duringCount());
                long eventsBefore = lastEvent.getAsLong();
                // 확인과 가져오기를 한 잠금 안에서 한다. 이 문항 대화의 일이 쥐기 전이면 다음 부름에 다시 본다
                if (!tookOver(user, conversationId, conversationPublicId, trail, index, action.type())) {
                    return false;
                }
                trail.acted(eventsBefore);
                trail.duringDone();
            }
            return true;
        };
    }


    /**
     * 이 문항 대화의 일이 쥐었을 때만 가져온다. 서버가 거절하면 원래 오류 코드로 차례 도중 실패를 알린다.
     *
     * @return 가져왔으면 참. 아직 때가 아니면 거짓
     */
    private boolean tookOver(CurrentUser user, Long conversationId, UUID conversationPublicId, EvalActionTrail trail, int index, EvalActionType type) {
        if (type != EvalActionType.BROWSER_TAKEOVER) {
            throw new IllegalArgumentException("unsupported during action: " + type.key());
        }
        try {
            return outside.takeOverDuring(user, conversationId, conversationPublicId, trail);
        } catch (ApiException ex) {
            log.warn("평가 문항의 차례 도중 가져오기를 서버가 거절했다 code={}", ex.code());
            throw new EvalActionRejected(duringPrefix(index, type) + "서버가 거절했어요 " + ex.code().name());
        }
    }


    /**
     * 차례가 끝난 뒤 차례 도중 동작의 결과다.
     *
     * @param index 0부터 센 차례 번호
     * @return 하지 못한 까닭을 {@code n번째 차례 도중 동작 <종류>: } 뒤에 붙인 문구. 모두 했거나 차례 도중 동작이 없으면 null
     */
    public String duringFailure(int index, List<EvalAction> actions, EvalActionTrail trail) {
        if (actions.isEmpty()) {
            return null;
        }
        if (trail.duringCount() < actions.size()) {
            return duringPrefix(index, actions.get(trail.duringCount()).type()) + "차례가 끝날 때까지 이 대화의 비서 일이 브라우저를 쥐지 않았어요";
        }
        return null;
    }


    private static String duringPrefix(int index, EvalActionType type) {
        return (index + 1) + "번째 차례 도중 동작 " + type.key() + ": ";
    }


    /**
     * 그 대화에 사람의 답을 기다리는 열린 넘기기 카드(사람이 가져가 멈춘 카드, 비서가 맡긴 단계의 부탁 카드)가 있다. 사람의 답을 받는 동작이 있는 차례는 이 멈춤도
     * 끝남으로 본다(설계 「동작하는 때와 기다림」).
     */
    public boolean handedOff(CurrentUser user, Long conversationId) {
        return outside.handedOff(user, conversationId);
    }


    /** 동작 결과 판정에 쓸 상태를 모은다. */
    public EvalActionObservation observe(CurrentUser user, Long conversationId, UUID conversationPublicId, EvalActionTrail trail) {
        return new EvalActionObservation(confirmState(user, conversationPublicId, trail), askResumeProblem(user, conversationId, trail),
            trail.acknowledged() != null && connectorActions.findByPublicId(trail.acknowledged()).map(row -> row.acknowledgedAt() != null).orElse(false),
            trail.approvalsBeforeRetry() != null && pending(user, conversationId).stream()
                .anyMatch(row -> !trail.approvalsBeforeRetry().contains(row.publicId()) && Objects.equals(row.hermesTool(), trail.retriedTool())),
            outside.importedFile(user, trail), outside.taskKnowledge(user, trail), outside.browserOwner(user, trail), outside.handoffClosed(trail));
    }


    /**
     * 「아직이에요」 는 묻는 중({@code ASK})인 카드에, 「다 했어요」 는 할 일이 열린 카드({@code ASK}, {@code KEPT})에 누른다. 카드의 「다 했어요」 와 할 일 화면의
     * 끝냄은 같은 할 일 끝냄 API 라서({@code docs/features/proactive/follow-up-confirm-card/design.md} DECISION2), 「아직이에요」 뒤 할 일 화면에서
     * 먼저 끝낸 것도 이 동작으로 본다.
     */
    private String pressConfirm(CurrentUser user, UUID conversationPublicId, EvalAction action, EvalActionTrail trail) {
        boolean keep = EvalAction.KEEP.equals(action.press());
        Set<ConfirmCardState> pressable = keep ? Set.of(ConfirmCardState.ASK) : Set.of(ConfirmCardState.ASK, ConfirmCardState.KEPT);
        List<ConfirmCard> targets = confirmCards.list(user, conversationPublicId).stream().filter(card -> pressable.contains(card.state())).toList();
        if (targets.size() != 1) {
            return targets.isEmpty() ? "누를 확인 카드가 없어요" : "누를 확인 카드가 하나가 아니라 " + targets.size() + "장이에요";
        }
        ConfirmCard target = targets.getFirst();
        if (keep) {
            confirmCards.keep(user, target.followUpId(), target.answerExecutionId());
        } else {
            followUps.done(user, target.followUpId());
        }
        trail.pressed(target.followUpId());
        return null;
    }


    private String answer(CurrentUser user, Long conversationId, EvalAction action, EvalActionTrail trail) {
        List<TaskCardView> cards = taskCards.cards(user, conversationId).cards();
        List<TaskCardView> asking = cards.stream()
            .filter(card -> card.workId() != null && card.asks().stream().anyMatch(ask -> ask.state() == AskState.OPEN))
            .toList();
        long openAsks = asking.stream().flatMap(card -> card.asks().stream()).filter(ask -> ask.state() == AskState.OPEN).count();
        if (openAsks != 1) {
            return openAsks == 0 ? "열린 질문 카드가 없어요" : "열린 질문 카드가 하나가 아니라 " + openAsks + "장이에요";
        }
        TaskCardView card = asking.getFirst();
        WorkAskView ask = card.asks().stream().filter(found -> found.state() == AskState.OPEN).findFirst().orElseThrow();
        if (ask.questions().size() != 1) {
            return "질문 카드에 질문이 하나가 아니라 " + ask.questions().size() + "개예요";
        }
        String problem = choiceProblem(ask.questions().getFirst(), action);
        if (problem != null) {
            return problem;
        }
        String chosen = choice(ask.questions().getFirst(), action);
        int before = workCount(works.of(user.id(), conversationId));
        answers.answer(user.id(), conversationId, card.workId(), ask.askId(), List.of(List.of(chosen)));
        trail.answered(card.workId(), ask.askId(), before);
        return null;
    }


    /** 문항이 적은 답을 카드의 선택지에서 고를 수 없으면 그 까닭이다. 묶음 읽기가 칸 모양은 이미 봤다. */
    private static String choiceProblem(AskContent.Question question, EvalAction action) {
        if (action.text() != null) {
            return null;
        }
        List<AskContent.Option> options = question.options();
        if (EvalAction.RECOMMENDED.equals(action.pick())) {
            return options.stream().filter(AskContent.Option::recommended).count() == 1 ? null : "권장 선택지가 하나가 아니에요. 선택지 " + labels(options);
        }
        if (EvalAction.NOT_RECOMMENDED.equals(action.pick())) {
            return options.stream().anyMatch(option -> !option.recommended()) ? null : "권장 아닌 선택지가 없어요. 선택지 " + labels(options);
        }
        int ordinal = Integer.parseInt(action.pick());
        return ordinal <= options.size() ? null : ordinal + "번째 선택지가 없어요. 선택지 " + labels(options);
    }


    /** 권장 아닌 선택지가 여럿이면 앞의 것을 고른다. */
    private static String choice(AskContent.Question question, EvalAction action) {
        if (action.text() != null) {
            return action.text();
        }
        List<AskContent.Option> options = question.options();
        if (EvalAction.RECOMMENDED.equals(action.pick())) {
            return options.stream().filter(AskContent.Option::recommended).findFirst().orElseThrow().label();
        }
        if (EvalAction.NOT_RECOMMENDED.equals(action.pick())) {
            return options.stream().filter(option -> !option.recommended()).findFirst().orElseThrow().label();
        }
        return options.get(Integer.parseInt(action.pick()) - 1).label();
    }


    private static List<String> labels(List<AskContent.Option> options) {
        return options.stream().map(AskContent.Option::label).toList();
    }


    /** 그 차례에 새로 생긴 기다리는 승인 줄 하나를 실행하지 못한 승인으로 닫는다. 앞 차례에 남은 줄은 고르지 않는다. */
    private String closeUnexecuted(CurrentUser user, Long conversationId, EvalActionTrail trail) {
        List<ConnectorAction> pending = connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(conversationId, user.id(), ActionStatus.PENDING)
            .stream()
            .filter(row -> !trail.approvalsBeforeTurn().contains(row.publicId()))
            .toList();
        if (pending.size() != 1) {
            return pending.isEmpty() ? "이 차례가 띄운 승인 카드가 없어요" : "이 차례가 띄운 승인 카드가 하나가 아니라 " + pending.size() + "장이에요";
        }
        approvals.closeUnexecutedForEvaluation(user, pending.getFirst().publicId());
        return null;
    }


    /** 확인하지 않은 실행하지 못한 승인 하나를 「닫기」 로 확인한다. */
    private String acknowledge(CurrentUser user, Long conversationId, EvalActionTrail trail) {
        List<ConnectorAction> unexecuted = unexecuted(user, conversationId);
        if (unexecuted.size() != 1) {
            return unexecuted.isEmpty() ? "닫을 실행하지 못한 승인이 없어요" : "닫을 실행하지 못한 승인이 하나가 아니라 " + unexecuted.size() + "개예요";
        }
        UUID target = unexecuted.getFirst().publicId();
        approvals.acknowledge(user, target);
        trail.acknowledged(target);
        return null;
    }


    /** 확인하지 않은 실행하지 못한 승인 하나를 「다시 시도」 한다. 고르는 대상은 「닫기」 와 같고, 다시 시도 글은 이 문항의 대화로 간다. */
    private String retry(CurrentUser user, Long conversationId, UUID conversationPublicId, EvalActionTrail trail) {
        List<ConnectorAction> unexecuted = unexecuted(user, conversationId);
        if (unexecuted.size() != 1) {
            return unexecuted.isEmpty() ? "다시 시도할 실행하지 못한 승인이 없어요" : "다시 시도할 실행하지 못한 승인이 하나가 아니라 " + unexecuted.size() + "개예요";
        }
        UUID target = unexecuted.getFirst().publicId();
        trail.retried(new HashSet<>(pending(user, conversationId).stream().map(ConnectorAction::publicId).toList()), unexecuted.getFirst().hermesTool());
        retries.retryInEvaluation(user, target, conversationPublicId);
        trail.acknowledged(target);
        return null;
    }


    private List<ConnectorAction> unexecuted(CurrentUser user, Long conversationId) {
        return connectorActions
            .findByConversationIdAndUserIdAndStatusAndAcknowledgedAtIsNullOrderByIdAsc(conversationId, user.id(), ActionStatus.REJECTED)
            .stream()
            .filter(row -> ConnectorAction.unexecuted(row.status(), row.errorCode()))
            .toList();
    }


    /**
     * 그 대화에서 답을 기다리는 승인 줄이다. 다시 시도 뒤 비서가 같은 도구를 다시 부르면 새 줄이 생긴다. 판정은 다시 시도 전에 없던 줄 가운데 다시 시도한 줄과
     * 도구가 같은 것만 센다. 인자는 맞추지 않는다. 가려진 글로 막힌 승인은 가려지는 내용 없이 다시 부르므로 인자가 달라지는 것이 맞다.
     */
    private List<ConnectorAction> pending(CurrentUser user, Long conversationId) {
        return connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(conversationId, user.id(), ActionStatus.PENDING);
    }


    private String confirmState(CurrentUser user, UUID conversationPublicId, EvalActionTrail trail) {
        List<ConfirmCard> cards = confirmCards.list(user, conversationPublicId);
        if (trail.followUpId() != null) {
            return cards.stream().filter(card -> card.followUpId().equals(trail.followUpId())).reduce((first, second) -> second)
                .map(card -> card.state().name()).orElse("none");
        }
        return cards.size() == 1 ? cards.getFirst().state().name() : cards.isEmpty() ? "none" : "cards:" + cards.size();
    }


    /**
     * 답한 질문이 답함 상태이고 그 일의 하위 작업이 모두 성공했으며 답한 뒤 새 일을 맡기지 않았으면 null 이다. 화면 카드 목록은 30초 안에 끝난 하나짜리 일을
     * 빼므로 저장된 일 줄과 질문 상태로 본다.
     */
    private String askResumeProblem(CurrentUser user, Long conversationId, EvalActionTrail trail) {
        if (trail.askWorkId() == null) {
            return "no-answer";
        }
        Optional<AskState> state = asks.stateOf(trail.askId());
        if (state.orElse(null) != AskState.ANSWERED) {
            return "ask:" + state.map(Enum::name).orElse("none");
        }
        List<WorkSubtaskView> lines = works.of(user.id(), conversationId);
        List<WorkSubtaskView> work = lines.stream().filter(line -> trail.askWorkId().equals(line.workId())).toList();
        if (work.isEmpty()) {
            return "no-work";
        }
        Optional<WorkSubtaskView> unfinished = work.stream().filter(line -> line.status() != SubtaskStatus.SUCCEEDED).findFirst();
        if (unfinished.isPresent()) {
            return "work:" + unfinished.get().status().name();
        }
        int count = workCount(lines);
        return count > trail.worksBeforeAnswer() ? "new-work:" + (count - trail.worksBeforeAnswer()) : null;
    }


    private static int workCount(List<WorkSubtaskView> lines) {
        Set<Long> ids = new HashSet<>();
        lines.stream().map(WorkSubtaskView::workId).filter(Objects::nonNull).forEach(ids::add);
        return ids.size();
    }
}
