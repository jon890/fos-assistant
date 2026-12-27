package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.LoginReopens;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest.GiveBack;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 시간이 지나 닫힌 로그인 카드의 "다시 열기" 요청을 받아 멈춘 일을 이어 간다(docs/features/browser/login-card-reopen/design.md 의 "이어 가기"). 닫힌 카드를 다시
 * 쓰거나 브라우저를 만지지 않는다. 로그인이 필요하면 이어 가는 실행이 새 카드를 띄운다.
 *
 * <p>카드 줄의 조건부 갱신을 이긴 요청 하나만 일을 이어 간다. 나머지는 오류 없이 끝나고 웹이 지금 상태를 다시 읽는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginCardReopens {

    private static final String REOPEN_FAILED = "로그인을 다시 열지 못했어요. 로그인 카드에서 다시 열어 주세요.";

    private final ConnectorHandoffRepository handoffs;
    private final ConnectorHandoffs closer;
    private final LoginReopens states;
    private final HandoffLoginContinuation continuation;
    private final Subtasks subtasks;
    private final SubtaskScheduler scheduler;
    private final TransactionTemplate transactions;
    private final SubtaskOfferWaits offerWaits;


    /** 이 요청이 바꾼 것이다. */
    private enum Opened {
        /** 앞선 요청이 이미 열었거나 여는 중이다. */
        ALREADY,
        /** 비서가 띄운 카드다. 커밋한 뒤 같은 대화에서 이어 간다. */
        ASSISTANT,
        /** 하위 작업이 띄운 카드다. 줄을 이미 되살렸다. */
        SUBTASK
    }


    /**
     * 카드를 다시 연다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다.
     *
     * @throws ApiException 그 대화의 시간이 지나 닫힌 로그인 카드가 아니면 {@code CONVERSATION_NOT_FOUND}, 사이트가 막았거나 이어 갈 일이 없으면
     * {@code BROWSER_LOGIN_NOT_REOPENABLE}
     */
    public void reopen(CurrentUser user, Long conversationId, UUID handoffId) {
        ConnectorAction card = handoffs.findByPublicId(handoffId)
            .filter(found -> Objects.equals(found.userId(), user.id()) && Objects.equals(found.conversationId(), conversationId))
            .filter(found -> found.handoff() != null && found.handoff().need() == HandoffNeed.LOGIN && found.handoff().outcome() == HandoffOutcome.LOGIN_EXPIRED)
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist"));
        // 만료, 일 그만두기와 같은 사용자 잠금이라 차례로 처리된다
        var opened = new AtomicReference<Opened>();
        try {
            subtasks.locked(user.id(), now -> {
                opened.set(open(card, now));
                return opened.get();
            });
            if (opened.get() == Opened.ALREADY) {
                return;
            }
            // 비서의 카드를 함께 기다리던 하위 작업도 되살아났을 수 있다
            scheduler.schedule(user.id());
            if (opened.get() == Opened.ASSISTANT) {
                continueConversation(user, card);
            }
        } catch (RuntimeException ex) {
            // 이 요청이 연 카드만 되돌린다. "여는 중" 이 남으면 사용자가 다시 누를 수 없다
            if (opened.get() == Opened.ASSISTANT) {
                giveBack(card);
            }
            throw ex;
        }
    }


    /** 이어 가지 못한 카드를 다시 누를 수 있게 되돌린다. */
    private void giveBack(ConnectorAction card) {
        move(card, LoginCardDispatch.REOPENING, LoginCardDispatch.REOPENABLE);
    }


    private Opened open(ConnectorAction observed, Instant now) {
        String state = handoffs.findByPublicId(observed.publicId()).map(ConnectorAction::loginDispatch).orElse(null);
        if (LoginCardDispatch.REOPENING.equals(state) || LoginCardDispatch.REOPENED.equals(state)) {
            return Opened.ALREADY;
        }
        boolean ofSubtask = states.ofSubtask(observed);
        List<Long> rows = states.rows(observed).stream().map(DelegatedSubtask::id).toList();
        if (!LoginCardDispatch.REOPENABLE.equals(state) || ofSubtask && rows.isEmpty() || states.siteUnknown(observed)
            || states.siteBlocked(observed)) {
            log.info("login card reopen refused handoffId={} state={}", observed.publicId(), state);
            throw new ApiException(ErrorCode.BROWSER_LOGIN_NOT_REOPENABLE, "the login card cannot be reopened");
        }
        if (!moved(observed, LoginCardDispatch.REOPENABLE, ofSubtask ? LoginCardDispatch.REOPENED : LoginCardDispatch.REOPENING)) {
            return Opened.ALREADY;
        }
        subtasks.reopenLoginExpiredLocked(observed.userId(), rows, now);
        rows.forEach(id -> offerWaits.releaseExpiredChoice(observed.userId(), id, observed.handoff().at()));
        return ofSubtask ? Opened.SUBTASK : Opened.ASSISTANT;
    }


    /** 같은 대화에서 카드가 있던 답을 이어 간다. 대화가 답하는 중이거나 배포 중이면 끝날 때까지 미룬다. */
    private void continueConversation(CurrentUser user, ConnectorAction card) {
        // 카드 번호를 넘기지 않는다. 같은 카드의 마침이 이미 미뤄져 있으면 중복으로 버려져 "여는 중" 에 멈춘다. 두 번 열리는 것은 상태를 바꾸는 갱신이 막는다
        var request = new LoginContinuationRequest(user, card.conversationId(), card.originExecutionId(), LoginReopens.instruction(card, false),
            () -> move(card, LoginCardDispatch.REOPENING, LoginCardDispatch.REOPENED), null,
            new GiveBack(() -> move(card, LoginCardDispatch.REOPENED, LoginCardDispatch.REOPENABLE), REOPEN_FAILED));
        continuation.resumeWhenIdle(request, () -> giveBack(card));
    }


    private boolean move(ConnectorAction card, String expected, String next) {
        return Boolean.TRUE.equals(transactions.execute(status -> moved(card, expected, next)));
    }


    /** 앞 상태일 때만 바꾸고, 바꿨으면 다른 기기의 화면도 카드를 다시 읽게 한다. */
    private boolean moved(ConnectorAction card, String expected, String next) {
        if (handoffs.moveReopen(card.id(), expected, next) == 0) {
            return false;
        }
        log.info("login card reopen moved handoffId={} from={} to={}", card.publicId(), expected, next);
        closer.changed(card);
        return true;
    }
}
