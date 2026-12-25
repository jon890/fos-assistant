package com.bifos.assistant.notification.application;

import com.bifos.assistant.notification.application.dto.ExecutionNotice;
import com.bifos.assistant.notification.application.dto.NotificationCreated;
import com.bifos.assistant.notification.application.dto.NotificationCursor;
import com.bifos.assistant.notification.application.dto.NotificationEvent;
import com.bifos.assistant.notification.application.dto.NotificationPage;
import com.bifos.assistant.notification.application.port.NoticeVoices;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NoticeVoice;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.NotificationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.LongFunction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 알림을 만들고 읽고 읽음으로 표시한다(ADR-070).
 *
 * <p>계약은 {@code docs/features/proactive/attention/README.md} 가 갖는다. 알림과 그 원인은 한 트랜잭션이다. 줄은 원인을 저장하는
 * 트랜잭션 안에서 만들고, 사건은 그 트랜잭션이 커밋한 뒤에 그 사용자의 구독자에게 보낸다. 화면이 사건을 받고 다시 읽을 때
 * 줄이 있어야 한다.
 *
 * <p>저장할 때 {@link NotificationCreated} 응용 사건도 낸다. 웹 푸시가 커밋 뒤에 받아 기기로 보낸다.
 *
 * <p>사건에 싣는 읽지 않은 수는 커밋한 뒤 새 트랜잭션에서 센다. 바꾼 트랜잭션 안에서 세면 동시에 커밋한 다른 트랜잭션의
 * 알림이 빠진 수가 나중에 도착해 화면의 수를 덮는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    /** 목록 한 쪽의 상한이다. */
    public static final int MAX_PAGE = 100;

    private static final String NOT_FOUND_MESSAGE = "this notification does not exist";

    /** 커밋한 뒤의 콜백 안에서 끝난 트랜잭션에 참여하지 않도록 늘 새 읽기 트랜잭션을 연다. */
    private static final TransactionDefinition NEW_READ = newRead();

    private final NotificationRepository notifications;
    private final NotificationEventHub hub;
    private final Clock clock;
    private final PlatformTransactionManager transactionManager;
    private final ApplicationEventPublisher events;
    private final NoticeVoices voices;
    private final QuietHoursService quietHours;


    /**
     * 알림을 저장한다. 부르는 쪽의 트랜잭션에 참여하고, 트랜잭션 밖에서 부르면 실패한다.
     *
     * <p>저장이 실패하면 예외가 그대로 나가 원인의 저장도 되돌아간다. 사건은 커밋한 뒤에 보낸다.
     *
     * @param body 사람이 읽는 짧은 본문과 그 성격. 문장이면 받는 사람의 말투로 고르고 부를 이름을 붙여 저장한다. 도구 인자 원문, 비밀값, 모델 답 전문을
     * 넣지 않는다
     * @param target 누르면 갈 곳. 없으면 null
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Notification notify(
        Long userId, NotificationKind kind, String title, NoticeBody body, NotificationTarget target) {
        return notify(userId, kind, title, body, target, null);
    }


    /**
     * 원인을 가리키는 알림을 저장한다. 원인이 끝나면 {@link #resolve} 가 그 원인의 알림만 읽음으로 바꾼다.
     *
     * @param sourcePublicId 원인의 공개 식별자. 가리키지 않으면 null
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Notification notify(
        Long userId,
        NotificationKind kind,
        String title,
        NoticeBody body,
        NotificationTarget target,
        UUID sourcePublicId) {
        Notification saved = notifications.saveAndFlush(
            Notification.of(userId, kind, title, textFor(userId, body), target).caused(sourcePublicId));
        announce(saved, false);
        return saved;
    }


    /**
     * 조용한 시간이 끝난 뒤에 볼 알림을 저장한다. 받는 사람의 조용한 시간이면 미뤄 두고, 아니면 바로 낸다. 미룬 줄은 {@link #releaseDue} 가 낼 때까지
     * 목록, 읽지 않은 수, 사건, 웹 푸시, 기본 대화 알림 줄 어디에도 나오지 않는다. 부르는 쪽의 트랜잭션에 참여한다.
     *
     * <p>아침에 볼 알림(브리핑, 브리핑이 맡긴 일의 질문, 새 항목, 연결 끊김)만 쓴다. 나머지는 {@link #notify} 로 바로 남기고 조용한 시간에는 기기로만
     * 보내지 않는다(알림 스펙 DECISION26).
     *
     * @param sourcePublicId 원인의 공개 식별자. 가리키지 않으면 null
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Notification notifyAfterQuiet(
        Long userId,
        NotificationKind kind,
        String title,
        NoticeBody body,
        NotificationTarget target,
        UUID sourcePublicId) {
        Instant now = clock.instant();
        Instant sendAt = quietHours.endAfter(userId, now);
        Notification notification = Notification.of(userId, kind, title, textFor(userId, body), target).caused(sourcePublicId);
        if (sendAt.isAfter(now)) {
            return notifications.saveAndFlush(notification.deferredUntil(sendAt));
        }
        Notification saved = notifications.saveAndFlush(notification);
        announce(saved, true);
        return saved;
    }


    /**
     * 지금 조용한 시간이 아닌 사용자의 미룬 알림을 내고 낸 수를 돌려준다. 미룰 때 적은 시각이 아니라 지금 설정으로 정하므로, 그 사이 끝 시각을 바꾸거나 껐어도
     * 새 설정을 따른다.
     *
     * @param limit 사용자 한 명에게 한 번에 내는 수. 남은 줄은 다음에 낸다
     */
    public int releaseDue(Instant now, int limit) {
        return notifications.findUserIdsWithDeferred().stream().mapToInt(userId -> releaseDue(userId, now, limit)).sum();
    }


    /**
     * 그 사용자가 지금 조용한 시간이 아니면 미룬 알림을 낸다. 한 줄씩 새 트랜잭션에서 내서 한 줄의 실패가 나머지를 막지 않는다. 낼 때 보통 알림과 같은 사건을
     * 보내므로 웹 푸시와 기본 대화 알림 줄은 이때 생긴다. 줄을 잠그고 다시 보므로 동시에 불러도 한 번만 낸다.
     */
    public int releaseDue(Long userId, Instant now, int limit) {
        if (quietHours.quiet(userId, now)) {
            return 0;
        }
        int released = 0;
        for (Long id : notifications.findDeferredIds(userId, PageRequest.ofSize(limit))) {
            try {
                if (Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> release(id)))) {
                    released++;
                }
            } catch (RuntimeException ex) {
                log.warn("미룬 알림을 내지 못했다 notificationId={}", id, ex);
            }
        }
        return released;
    }


    private boolean release(Long id) {
        Notification row = notifications.findByIdForUpdate(id).orElse(null);
        if (row == null || !row.deferred()) {
            return false;
        }
        row.release();
        Notification saved = notifications.saveAndFlush(row);
        if (!saved.unread()) {
            // 미룬 사이 원인이 끝났다. 목록에는 읽은 줄로 남기고 알리지 않는다
            return false;
        }
        announce(saved, true);
        return true;
    }


    /** 받는 사람에게 보일 본문이다. 문장일 때만 말투와 부를 이름을 읽는다(사용자 프로필 설계 「알림 본문의 호칭과 말투」). 저장한 뒤 프로필이 바뀌어도 고치지 않는다. */
    private String textFor(Long userId, NoticeBody body) {
        return body.textFor(body.kind() == NoticeBody.Kind.SENTENCE ? voices.voiceOf(userId) : NoticeVoice.DEFAULT);
    }


    /** 저장한(또는 낸) 알림을 사용자에게 알린다. 부르는 쪽의 트랜잭션이 커밋한 뒤에 나간다. */
    private void announce(Notification saved, boolean quietChecked) {
        afterCommit(saved.userId(), unread -> NotificationEvent.created(saved.publicId(), unread));
        // 웹 푸시는 이 사건을 커밋 뒤에만 받는다. 되돌아간 트랜잭션은 보내지 않는다(ADR-20261120 / web-push).
        events.publishEvent(new NotificationCreated(
            saved.id(), saved.userId(), saved.kind(), saved.title(), saved.body(), saved.publicId(), saved.createdAt(),
            quietChecked));
    }


    /**
     * 같은 원인의 같은 종류 알림이 그 사용자에게 아직 없을 때만 저장한다. 되풀이해 도는 작업이 같은 일을 한 번만 알릴 때 쓴다.
     *
     * <p>읽은 알림도 있는 것으로 본다. 오래된 알림 정리가 그 줄을 지운 뒤에는 다시 만든다. 부르는 쪽의 트랜잭션에 참여한다.
     *
     * @return 새로 만들었으면 참
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean notifyOnce(
        Long userId,
        NotificationKind kind,
        String title,
        NoticeBody body,
        NotificationTarget target,
        UUID sourcePublicId) {
        if (notifications.existsByUserIdAndKindAndSourcePublicId(userId, kind, sourcePublicId)) {
            return false;
        }
        notify(userId, kind, title, body, target, sourcePublicId);
        return true;
    }


    /** 같은 원인의 같은 종류 알림이 그 시각부터 있는가. 읽은 알림도 있는 것으로 본다. 부르는 쪽의 트랜잭션에 참여한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean notifiedSince(Long userId, NotificationKind kind, UUID sourcePublicId, Instant since) {
        return notifications.existsByUserIdAndKindAndSourcePublicIdAndCreatedAtGreaterThanEqual(userId, kind, sourcePublicId, since);
    }


    /**
     * 같은 원인의 같은 종류 알림이 그 사용자에게 읽지 않은 채로 없을 때만 저장한다. 읽은 뒤 같은 일이 다시 생기면 다시 알린다.
     *
     * @return 새로 만들었으면 참
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean notifyUnlessUnread(
        Long userId,
        NotificationKind kind,
        String title,
        NoticeBody body,
        NotificationTarget target,
        UUID sourcePublicId) {
        if (notifications.existsByUserIdAndKindAndSourcePublicIdAndReadAtIsNull(userId, kind, sourcePublicId)) {
            return false;
        }
        notify(userId, kind, title, body, target, sourcePublicId);
        return true;
    }


    /** 원인이 끝났다. 그 원인의 그 종류 알림을 받은 모든 사용자의 읽지 않은 줄을 읽음으로 바꾼다. 부르는 쪽의 트랜잭션에 참여한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void resolveForAll(NotificationKind kind, UUID sourcePublicId) {
        notifications.findByKindAndSourcePublicIdAndReadAtIsNull(kind, sourcePublicId).stream()
            .map(Notification::userId).distinct().toList()
            .forEach(userId -> resolve(userId, kind, sourcePublicId));
    }


    /**
     * 내 알림을 최근 것부터 한 쪽 읽는다.
     *
     * @param cursor 앞 쪽이 돌려준 다음 자리. 첫 쪽이면 null
     * @param limit 1 이상 {@link #MAX_PAGE} 이하. 범위 밖이면 {@code VALIDATION_FAILED}
     */
    @Transactional(readOnly = true)
    public NotificationPage page(CurrentUser user, String cursor, int limit) {
        if (limit < 1 || limit > MAX_PAGE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "limit must be between 1 and " + MAX_PAGE);
        }
        // 한 줄을 더 읽어 다음 쪽이 있는지 안다.
        PageRequest window = PageRequest.ofSize(limit + 1);
        List<Notification> rows;
        if (cursor == null) {
            rows = notifications.findByUserIdOrderByCreatedAtDescIdDesc(user.id(), window);
        } else {
            NotificationCursor from = NotificationCursor.decode(cursor);
            rows = notifications.findPageAfter(user.id(), from.createdAt(), from.id(), window);
        }
        long unread = notifications.countByUserIdAndReadAtIsNullAndDeliverAfterIsNull(user.id());
        if (rows.size() <= limit) {
            return new NotificationPage(rows, null, unread);
        }
        List<Notification> items = rows.subList(0, limit);
        return new NotificationPage(
            items, NotificationCursor.of(items.getLast()).encode(), unread);
    }


    /**
     * 내 알림 하나를 읽음으로 표시한다. 이미 읽은 줄은 바꾸지 않고 그대로 돌려준다.
     *
     * <p>없는 줄과 남의 줄은 같은 {@code NOTIFICATION_NOT_FOUND} 다. 새로 읽음이 되면 커밋한 뒤 {@code read} 사건을 보낸다.
     */
    @Transactional
    public Notification markRead(CurrentUser user, UUID notificationId) {
        Notification notification = notifications
            .findByPublicIdAndUserId(notificationId, user.id())
            .orElseThrow(() -> new ApiException(ErrorCode.NOTIFICATION_NOT_FOUND, NOT_FOUND_MESSAGE));
        if (!notification.unread()) {
            return notification;
        }
        notification.markRead(clock.instant());
        Notification saved = notifications.saveAndFlush(notification);
        afterCommit(user.id(), NotificationEvent::read);
        return saved;
    }


    /**
     * 내 읽지 않은 알림을 모두 읽음으로 표시하고 커밋한 뒤 {@code read} 사건을 보낸다.
     *
     * @return 이 트랜잭션이 본 남은 읽지 않은 수. 늘 0 이다. 사건에는 커밋한 뒤 새로 센 수를 싣는다
     */
    @Transactional
    public long markAllRead(CurrentUser user) {
        notifications.markAllRead(user.id(), clock.instant());
        afterCommit(user.id(), NotificationEvent::read);
        return 0;
    }


    /**
     * 원인이 끝나 더 알릴 것이 없는 알림을 읽음으로 표시한다. 같은 사용자의 같은 종류 가운데 그 원인이 만든 읽지 않은 줄만
     * 바꾼다. 바꾼 줄이 있으면 커밋한 뒤 {@code read} 사건을 보낸다. 부르는 쪽의 트랜잭션에 참여한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void resolve(Long userId, NotificationKind kind, UUID sourcePublicId) {
        if (notifications.markReadBySource(userId, kind, sourcePublicId, clock.instant()) > 0) {
            afterCommit(userId, NotificationEvent::read);
        }
    }


    /** {@link #resolve} 로 끝낸 일이 다시 사용자를 기다릴 때 그 알림을 읽지 않음으로 되돌린다. 새 알림을 만들지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void revive(Long userId, NotificationKind kind, UUID sourcePublicId) {
        if (notifications.markUnreadBySource(userId, kind, sourcePublicId) > 0) {
            afterCommit(userId, NotificationEvent::read);
        }
    }


    /** 번호로 알림을 읽는다. 기본 대화의 알림 줄이 종류와 갈 곳을 판정하고 응답에 갈 곳을 붙일 때 쓴다. 없으면 빠진다. */
    @Transactional(readOnly = true)
    public Map<Long, Notification> byIds(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return notifications.findAllById(ids).stream().collect(Collectors.toMap(Notification::id, it -> it));
    }


    /**
     * 그 사용자의 알림 가운데 그 루트 실행의 실행 기록을 가리키는 줄이다. 미룬 줄도 돌려준다. 평가 시나리오가 셸 사용 알림을 판정할 때 쓴다
     * (docs/features/admin/scenario-checks/design.md 의 "사람 없는 실행의 셸 알림과 조용한 시간").
     */
    @Transactional(readOnly = true)
    public List<ExecutionNotice> ofExecution(Long userId, Long rootExecutionId) {
        if (rootExecutionId == null) {
            return List.of();
        }
        return notifications.findByUserIdAndTargetExecutionIdOrderByIdAsc(userId, rootExecutionId).stream()
            .map(notification -> new ExecutionNotice(notification.kind(), notification.title(), notification.deliverAfter(),
                notification.targetExecutionId()))
            .toList();
    }


    /**
     * 그 사용자의 알림 가운데 그 루트 실행들의 실행 기록을 가리키는 줄을 지운다. 평가 시나리오가 단계 뒤에 미룬 알림을 남기지 않게 쓴다. 다른 사용자의 줄과
     * 다른 실행의 줄은 지우지 않는다.
     *
     * @return 지운 줄 수
     */
    @Transactional
    public int deleteOfExecutions(Long userId, Collection<Long> rootExecutionIds) {
        if (rootExecutionIds.isEmpty()) {
            return 0;
        }
        return notifications.deleteByUserIdAndTargetExecutionIdIn(userId, rootExecutionIds);
    }


    @Transactional(readOnly = true)
    public long unreadCount(Long userId) {
        return notifications.countByUserIdAndReadAtIsNullAndDeliverAfterIsNull(userId);
    }


    /**
     * 트랜잭션이 커밋한 뒤에 그 사용자의 읽지 않은 수를 새로 세어 사건을 만들고 보낸다. 되돌아가면 보내지 않는다.
     *
     * <p>세거나 보내다 난 예외는 로그만 남긴다. 줄은 이미 커밋됐고, 예외가 나가면 원인의 처리가 실패한 것처럼 보인다.
     *
     * @param event 새로 센 읽지 않은 수로 보낼 사건을 만든다
     */
    private void afterCommit(Long userId, LongFunction<NotificationEvent> event) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    Long unread = new TransactionTemplate(transactionManager, NEW_READ)
                        .execute(status -> notifications.countByUserIdAndReadAtIsNullAndDeliverAfterIsNull(userId));
                    hub.publish(userId, event.apply(unread == null ? 0 : unread));
                } catch (RuntimeException ex) {
                    log.warn("알림 사건을 보내지 못했다 userId={}", userId, ex);
                }
            }
        });
    }


    private static TransactionDefinition newRead() {
        DefaultTransactionDefinition definition = new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        definition.setReadOnly(true);
        return definition;
    }
}
