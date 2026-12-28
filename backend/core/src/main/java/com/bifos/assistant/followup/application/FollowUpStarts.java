package com.bifos.assistant.followup.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.nextturn.application.dto.PendingAppend;
import com.bifos.assistant.chat.nextturn.application.dto.PendingResumeCancelled;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.followup.application.dto.FollowUpStart;
import com.bifos.assistant.followup.application.service.FollowUpProgress;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.StartDetail;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 할 일의 「지금 하기」 와 제안의 「지금 바로 진행하기」, 그리고 「다르게 하기」 다. 저장한 시작 글이나 사용자가 적은 방향을 요청자의 기본 대화의 대기 줄에 새 사용자 메시지로
 * 넣는다(docs/features/connectors/card-statement/design.md 의 「할 일에서 시작하기」, 「두 번 누르기 막기」). 제안이면 같은 트랜잭션에서 받아들인다.
 *
 * <p>할 일 줄을 잠근 한 트랜잭션에서 글을 넣고 시작 표시를 적는다. 둘은 함께 남거나 함께 되돌아간다. 화면 알림과 보내기는 커밋한 뒤에 한다. 이 할 일을 예약 실행이
 * 만들었다는 사실은 새 실행으로 넘기지 않는다. 사람이 누른 보통 메시지라 바깥 서비스를 보기만 하는 실행이 아니다. 다만 제안의 시작 글은 비서가 바깥 글을 보고 쓴
 * 글일 수 있어, 보낸 메시지에 그 표시({@link ResumeRef#proposed})를 남겨 바깥 글 판정이 사용자가 직접 한 말로 보지 않게 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FollowUpStarts {

    /** 「다르게 하기」 에 적는 글의 상한이다. */
    static final int DIRECTION_MAX = 500;

    private final FollowUpRepository followUps;
    private final FollowUpStartDetails details;
    private final FollowUpProgress progress;
    private final RoomConversations rooms;
    private final PendingMessageService pending;
    private final ChatMessageRepository messages;
    private final TransactionTemplate transactions;
    private final DecisionFeedbackRecorder feedback;
    private final Clock clock;


    /**
     * 시작 글을 보낸다. 앞서 넣은 글이 대기 중이거나 그 글로 시작한 일이 끝나지 않았으면 새로 넣지 않는다.
     *
     * @param proposal 화면이 제안 카드로 보이던 것을 눌렀는가. 다른 기기에 남은 제안 카드로 이미 받아들여 끝난 일을 다시 시작하지 않게 한다
     * @throws ApiException 요청자의 할 일이 아니면 {@code FOLLOW_UP_NOT_FOUND}, 챙기는 할 일이나 만료되지 않은 제안이 아니거나 누른 화면과 상태가 다르거나 시작 글이 없으면 {@code FOLLOW_UP_STATE_CONFLICT},
     * 대기 줄이 가득 찼으면 {@code PENDING_QUEUE_FULL}
     */
    public FollowUpStart start(CurrentUser user, UUID id, boolean proposal) {
        return begin(user, id, proposal, (row, detail) -> {
            if (detail == null || !detail.hasStartText()) {
                throw conflict();
            }
            return List.of(new Line(detail.startText(),
                detail.proposal() == null ? ResumeRef.followUp(row.publicId()) : ResumeRef.proposal(row.publicId())));
        });
    }


    /**
     * 「다르게 하기」 다. 할 일의 제목과 시작 글, 사용자가 적은 방향을 함께 보낸다. 시작 글이 없는 할 일과 결제 할 일도 받는다. 이미 진행 중이면 새로 넣지 않는다.
     *
     * <p>두 글을 다른 조각으로 넣는다. 할 일의 글은 비서가 바깥 글을 보고 썼을 수 있고 방향은 사용자가 직접 쓴 말이라, 한 글로 합치면 어느 쪽인지 가를 수 없다.
     *
     * @param proposal {@link #start} 와 같다
     * @param direction 사용자가 적은 글
     * @throws ApiException 적은 글이 비었거나 {@value #DIRECTION_MAX}자를 넘으면 {@code VALIDATION_FAILED}, 그 밖에는 {@link #start} 와 같다. 사용자가 적어 달라고 한 할
     * 일의 제안은 받아들이기와 하지 않기만 있어 {@code FOLLOW_UP_STATE_CONFLICT} 다
     */
    public FollowUpStart redirect(CurrentUser user, UUID id, boolean proposal, String direction) {
        String said = direction == null ? "" : direction.strip();
        if (said.isEmpty() || said.codePointCount(0, said.length()) > DIRECTION_MAX) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "direction must be 1 to " + DIRECTION_MAX + " characters");
        }
        return begin(user, id, proposal, (row, detail) -> {
            if (row.status() == FollowUpStatus.PROPOSED && (detail == null || detail.proposal() == null)) {
                throw conflict();
            }
            return List.of(
                new Line(subjectOf(row, detail), writtenByAssistant(row, detail) ? ResumeRef.proposal(row.publicId()) : ResumeRef.followUp(row.publicId())),
                new Line(said, ResumeRef.direction(row.publicId())));
        });
    }


    /** 사용자가 적은 글 앞에 보낼 할 일의 글이다. */
    private static String subjectOf(FollowUp row, StartDetail detail) {
        String start = detail == null || !detail.hasStartText() ? "" : "\n처음에 하려던 일: " + detail.startText();
        return "다르게 할 할 일: " + row.title() + start + "\n바로 다음에 적은 대로 해 줘.";
    }


    /** 할 일의 제목이나 시작 글을 비서나 서버가 바깥 글을 보고 썼을 수 있는가. 결제 할 일의 제목에는 가게가 쓴 글이 든다. */
    private static boolean writtenByAssistant(FollowUp row, StartDetail detail) {
        return row.proposedByAgent() || row.paymentActionId() != null || detail != null && detail.proposal() != null;
    }


    private FollowUpStart begin(CurrentUser user, UUID id, boolean proposal, BiFunction<FollowUp, StartDetail, List<Line>> lines) {
        if (followUps.findByPublicIdAndUserId(id, user.id()).isEmpty()) {
            throw notFound();
        }
        // 기본 대화가 없으면 따로 커밋해 만든다. 할 일 줄을 잠근 채 만들지 않는다
        Conversation room = rooms.findOrCreate(user);
        Pressed pressed = transactions.execute(status -> press(user, id, room, proposal, lines));
        if (pressed.appended() != null) {
            pending.afterResumeAppended(pressed.appended());
        }
        log.info("follow-up start userId={} followUpId={} started={}", user.id(), id, pressed.appended() != null);
        return new FollowUpStart(pressed.appended() != null, pressed.conversationId());
    }


    /** 할 일 줄을 잠그고 표시를 확인한 뒤 글과 표시를 함께 남긴다. 제안이면 함께 받아들인다. 트랜잭션 안에서 부른다(rule-68). */
    private Pressed press(CurrentUser user, UUID id, Conversation room, boolean proposal, BiFunction<FollowUp, StartDetail, List<Line>> lines) {
        FollowUp row = followUps.findByPublicIdAndUserIdForUpdate(id, user.id()).orElseThrow(FollowUpStarts::notFound);
        Instant now = clock.instant();
        if (!row.status().open() || row.expiredAt(now)) {
            throw conflict();
        }
        StartDetail detail = details.read(row).orElse(null);
        List<Line> send = lines.apply(row, detail);
        UUID running = progress.running(user, List.of(row)).get(row.publicId());
        if (running != null) {
            return new Pressed(null, running);
        }
        // 앞에서 같은 제안의 일이 돌고 있으면 그 대화로 보냈다. 여기서는 이미 받아들인 제안으로 새 일을 시작하지 않는다
        if (proposal != (row.status() == FollowUpStatus.PROPOSED)) {
            throw conflict();
        }
        long last = messages.findFirstByConversationIdOrderByIdDesc(room.id()).map(ChatMessage::id).orElse(0L);
        PendingAppend appended = null;
        for (Line line : send) {
            appended = pending.appendResume(user, room.id(), line.text(), line.resume());
        }
        if (row.status() == FollowUpStatus.PROPOSED) {
            row.accept(now);
            feedback.record(FollowUpService.feedbackOf(row, FeedbackEventType.ACCEPTED, FeedbackActor.USER, now).reason("STARTED"));
        }
        details.write(row, (detail == null ? StartDetail.markOnly() : detail).startedAt(new StartDetail.Started(room.id(), last)));
        return new Pressed(appended, room.publicId());
    }


    /** 대기 말풍선을 취소하면 시작 표시를 지워 다시 누를 수 있게 한다. 취소 API 가 실패하지 않게 예외는 로그만 남긴다. */
    @EventListener
    public void onCancelled(PendingResumeCancelled event) {
        if (event.resume().followUp() == null) {
            return;
        }
        try {
            UUID id = UUID.fromString(event.resume().followUp());
            transactions.executeWithoutResult(status -> followUps.findByPublicIdAndUserIdForUpdate(id, event.userId())
                .ifPresent(row -> details.read(row)
                    // 취소한 뒤 이 사건이 오기 전에 다시 눌렀으면 새 표시를 지우지 않는다
                    .filter(detail -> detail.started() != null && !progress.delivered(row, detail.started()))
                    .ifPresent(detail -> details.write(row, detail.notStarted()))));
        } catch (RuntimeException ex) {
            log.warn("취소한 시작 글의 표시를 비우지 못했다 userId={} kind={}", event.userId(), ex.getClass().getSimpleName());
        }
    }


    private static ApiException conflict() {
        return new ApiException(ErrorCode.FOLLOW_UP_STATE_CONFLICT, "this follow-up cannot be started");
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.FOLLOW_UP_NOT_FOUND, "no such follow-up");
    }


    /** 대기 줄에 넣을 글 하나다. */
    private record Line(String text, ResumeRef resume) {
    }

    /**
     * 한 번 누른 결과다.
     *
     * @param appended 새로 넣은 글. 이미 시작했으면 null
     */
    private record Pressed(PendingAppend appended, UUID conversationId) {
    }
}
