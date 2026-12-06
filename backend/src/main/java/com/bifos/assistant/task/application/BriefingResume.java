package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.nextturn.application.dto.PendingResumeCancelled;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.dto.PendingQueue;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.connector.handoff.application.StoppedWorkRelease;
import com.bifos.assistant.connector.handoff.application.dto.StopActionState;
import com.bifos.assistant.connector.handoff.application.dto.StopReleaseResult;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.dto.ResumeAnswer;
import com.bifos.assistant.task.application.dto.ResumeFound;
import com.bifos.assistant.task.application.dto.ResumeOutcome;
import com.bifos.assistant.task.application.dto.ResumeVerdict;
import com.bifos.assistant.task.application.dto.Revisit;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 브리핑 답의 [이어 하기] 다(docs/features/proactive/resume-yesterday/design.md 의 「이어 하기 API(PR2)」, 「다시 시키기(PR2)」, 「실패와 일관성」).
 *
 * <p>판정은 잠금 밖에서 한다(CDP 를 부를 수 있다). 다시 시킬 때만 브리핑 줄 하나를 잠그고 다시 판정해 표시({@code resumedAt}, {@code released})를 전용
 * update 로 적고 바로 커밋한다(rule-68). 같은 항목을 두 번 눌러도 잠금 안에서 표시를 본 두 번째 요청은 다시 시키지 않는다. 넘기기 닫기와 대기 줄 넣기는
 * 커밋 뒤에 한다. 넣기 전에 실패하거나 대기 글을 취소하면 표시를 비워 다시 누를 수 있게 한다. 닫거나 그만둔 멈춤의 열쇠는 남긴다.
 *
 * <p>다시 시키는 글에는 모델이 쓴 값(브리핑 항목 이름, 일과 카드 이름표)을 넣지 않는다. 사람이 쓴 질문의 첫 줄, 정해 둔 종류 이름, 사이트와 플러그인 선언
 * 이름만 넣는다(설계 DECISION12). 모델이 쓴 값은 turn 입력의 「멈춘 일 기록」 구역(설계 「멈춘 일 기록 구역」)에 바깥 자료로 넣는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BriefingResume {

    static final String FAILED_NOTICE = "멈춘 일을 이어 가지 못했어요. 다시 눌러 주세요";
    private static final int NAME_LIMIT = 30;
    private static final String ASK = "ask:";

    private final BriefingResumeJudge judge;
    private final ProactiveCheckRepository checks;
    private final StoppedWorkReads works;
    private final StoppedWorkRelease releases;
    private final PendingMessageService pending;
    private final ConversationNotices notices;
    private final AnswerTexts texts;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;
    private final PlatformTransactionManager transactionManager;


    /**
     * 그 브리핑 답의 그 항목을 이어 한다.
     *
     * @throws ApiException 요청자의 브리핑 답 항목이 아니면 {@code CONVERSATION_NOT_FOUND}, 대기 줄이 가득 찼으면 {@code PENDING_QUEUE_FULL}, 넣기
     * 전에 실패하면 {@code INTERNAL_ERROR}
     */
    public ResumeAnswer resume(CurrentUser user, Long messageId, String itemId) {
        ResumeFound found = judge.find(user, messageId, itemId);
        if (found.item().resumedAt() != null) {
            return ResumeAnswer.of(ResumeOutcome.ALREADY_RUNNING);
        }
        Instant now = clock.instant();
        Set<String> unresumable = judge.unresumable(user, found.item());
        ResumeVerdict verdict = judge.judgeStored(user, found, now, unresumable);
        if (!verdict.resends()) {
            return ResumeAnswer.of(verdict);
        }
        // 멈춘 자리 글은 넘기기가 열려 있을 때만 사이트 이름을 붙이므로 닫기 전에 만든다
        String text = text(found.item(), verdict, now);
        List<String> closing = openHandoffs(user, found.item(), verdict.resend());
        ResumeAnswer refused = mark(user, found, now, unresumable, closing);
        if (refused != null) {
            return refused;
        }
        try {
            for (String key : closing) {
                if (releases.release(user, actionId(key)) == StopReleaseResult.APPROVED_RUNNING) {
                    clearResumed(found.checkId(), itemId);
                    return ResumeAnswer.of(ResumeOutcome.ALREADY_RUNNING);
                }
            }
            PendingQueue queue = pending.enqueueResume(user, found.conversationId(), text, new ResumeRef(found.answerMessageId(), itemId));
            return new ResumeAnswer(ResumeOutcome.RESUMED, null, queue);
        } catch (ApiException ex) {
            clearResumed(found.checkId(), itemId);
            if (ex.code() == ErrorCode.PENDING_QUEUE_FULL) {
                throw ex;
            }
            throw failed(found, ex);
        } catch (RuntimeException ex) {
            clearResumed(found.checkId(), itemId);
            throw failed(found, ex);
        }
    }


    /** 대기 줄의 이어 하기 글을 취소하면 그 항목의 표시를 비운다. 취소 API 가 실패하지 않게 예외는 로그만 남긴다. */
    @EventListener
    public void onCancelled(PendingResumeCancelled event) {
        try {
            judge.checkIdOf(event.userId(), event.resume().messageId())
                .ifPresent(checkId -> clearResumed(checkId, event.resume().itemId()));
        } catch (RuntimeException ex) {
            log.warn("취소한 이어 하기 글의 표시를 비우지 못했다 userId={} kind={}", event.userId(), ex.getClass().getSimpleName());
        }
    }


    /** 그 항목의 다시 시킨 표시를 비운다. 닫거나 그만둔 멈춤의 열쇠는 남긴다. 실패하면 로그만 남긴다. */
    void clearResumed(Long checkId, String itemId) {
        try {
            transaction().executeWithoutResult(status -> checks.findLockedById(checkId)
                .filter(check -> check.resumeItems() != null)
                .ifPresent(check -> checks.recordResumeItems(check.id(), check.resumeItems().withItem(itemId, ResumeItems.Item::cleared))));
        } catch (RuntimeException ex) {
            log.warn("이어 하기 표시를 비우지 못했다 checkId={} itemId={} kind={}", checkId, itemId, ex.getClass().getSimpleName());
        }
    }


    /**
     * 브리핑 줄을 잠가 다시 판정하고 표시를 적은 뒤 커밋한다. 이미 눌렀거나 그사이 풀렸거나 살아 있는 카드가 생겼으면 그 답을 돌려주고 적지 않는다. 적었으면 null 이다.
     */
    private ResumeAnswer mark(CurrentUser user, ResumeFound found, Instant now, Set<String> unresumable, List<String> closing) {
        return transaction().execute(status -> {
            ProactiveCheck check = checks.findLockedById(found.checkId()).orElseThrow(BriefingResume::notFound);
            ResumeItems.Item item = check.resumeItems() == null ? null : check.resumeItems().item(found.item().id()).orElse(null);
            if (item == null) {
                throw notFound();
            }
            if (item.resumedAt() != null) {
                return ResumeAnswer.of(ResumeOutcome.ALREADY_RUNNING);
            }
            ResumeVerdict again = judge.judgeStored(user,
                new ResumeFound(found.checkId(), found.conversationId(), found.answerMessageId(), item), now, unresumable);
            if (!again.resends()) {
                return ResumeAnswer.of(again);
            }
            checks.recordResumeItems(check.id(), check.resumeItems().withItem(item.id(), it -> it.resumed(now, closing)));
            return null;
        });
    }


    /** 다시 시킬 멈춤 가운데 아직 열린 넘기기다. 다시 시키기 전에 닫거나 그 하위 작업을 그만둔다. */
    private List<String> openHandoffs(CurrentUser user, ResumeItems.Item item, List<String> resend) {
        List<String> candidates = resend.stream().filter(key -> !item.released().contains(key)).toList();
        Set<UUID> open = works.states(user.id(), BriefingResumeJudge.actionIds(candidates)).stream()
            .filter(state -> state.need() != null && state.handoffClosedAt() == null)
            .map(StopActionState::publicId)
            .collect(Collectors.toSet());
        return candidates.stream().filter(key -> key.startsWith(BriefingResumeJudge.ACTION) && open.contains(actionId(key))).toList();
    }


    /**
     * 다시 시키는 글이다. {@code <날> "<내 질문 이름>" 하다 <멈춘 자리>에서 멈춘 일 이어서 해 줘}. 질문 이름이 없으면 그 부분을 뺀다. 멈춘 자리는 다시 시킬
     * 첫 멈춤의 자리다.
     */
    private String text(ResumeItems.Item item, ResumeVerdict verdict, Instant now) {
        String day = day(item.stoppedAt(), now);
        String place = place(verdict.resend().getFirst());
        String name = name(verdict.named());
        return name == null ? day + " " + place + "에서 멈춘 일 이어서 해 줘" : day + " \"" + name + "\" 하다 " + place + "에서 멈춘 일 이어서 해 줘";
    }


    private String day(Instant stoppedAt, Instant now) {
        LocalDate stopped = stoppedAt.atZone(serviceTime.zone()).toLocalDate();
        long days = ChronoUnit.DAYS.between(stopped, now.atZone(serviceTime.zone()).toLocalDate());
        if (days <= 0) {
            return "오늘";
        }
        if (days == 1) {
            return "어제";
        }
        return days == 2 ? "그저께" : stopped.getMonthValue() + "월 " + stopped.getDayOfMonth() + "일에";
    }


    private String place(String key) {
        if (key.startsWith(BriefingResumeJudge.ACTION)) {
            return works.place(actionId(key)).filter(text -> !text.isBlank()).orElse("카드");
        }
        return key.startsWith(ASK) ? "선택 카드" : "맡은 에이전트의 질문";
    }


    private String name(Revisit named) {
        if (named == null || named.questionConversationId() == null) {
            return null;
        }
        String text = texts.ofMessages(named.questionConversationId(), List.of(named.questionMessageId())).get(named.questionMessageId());
        return BriefingStops.firstLine(text, NAME_LIMIT);
    }


    /** 넣기 전에 실패했다. 기본 대화에 다시 눌러 달라는 알림 줄을 남긴다. */
    private ApiException failed(ResumeFound found, RuntimeException cause) {
        log.warn("멈춘 일을 다시 시키지 못했다 checkId={} kind={}", found.checkId(), cause.getClass().getSimpleName());
        try {
            notices.post(found.conversationId(), FAILED_NOTICE);
        } catch (RuntimeException ex) {
            log.warn("이어 하기 실패 알림 줄을 남기지 못했다 conversationId={} kind={}", found.conversationId(), ex.getClass().getSimpleName());
        }
        return new ApiException(ErrorCode.INTERNAL_ERROR, "could not resume the stopped work");
    }


    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactionManager);
    }


    private static UUID actionId(String key) {
        return UUID.fromString(key.substring(BriefingResumeJudge.ACTION.length()));
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }
}
