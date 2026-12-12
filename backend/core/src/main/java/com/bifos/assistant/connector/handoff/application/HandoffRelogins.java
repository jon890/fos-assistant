package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.ReloginNotices;
import com.bifos.assistant.connector.action.application.SavedLoginAlerts;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 플러그인이 로그인 화면에서 멈춰 낸 넘기기를 저장한 로그인으로 다시 로그인해 같은 실행 안에서 이어 간다(docs/features/browser/in-chat-login/design.md 의
 * 「PR3 같은 실행 안에서 이어 가기」, 스펙 REQ4).
 *
 * <p>fos-ctx 가 기다리면 요청을 받은 때부터 {@link #LIMIT} 안에서 결과를 기다리고, 그동안 넘기기를 목록 API 에서 빼 카드가 먼저 뜨지 않게 한다. 상한을
 * 넘기거나 기다리지 않는 알림(옛 fos-ctx)이면 카드를 띄우되 {@code relogging} 안내를 보이고, 뒤에서 끝나면 넘기기를 닫고 사용자 메시지 없는 이어 가는 turn 을
 * 열거나 미룬 알림을 낸다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HandoffRelogins {

    /** Control Plane 이 요청을 받은 때부터 다시 로그인 결과를 기다리는 상한이다. fos-ctx 의 25초보다 짧다(설계 DECISION10). */
    static final Duration LIMIT = Duration.ofSeconds(20);
    /** 뒤에서 다시 로그인한 뒤 이어 가는 turn 의 입력 글이다. 공통 실행 지침의 「다시 로그인」 절이 이 머리표를 Control Plane 의 판정으로 읽게 한다. */
    public static final String RELOGGED_MESSAGE = "[다시 로그인] 저장한 로그인으로 다시 로그인했다. 같은 도구를 같은 인자로 한 번 더 부른다.";

    private final ConnectorHandoffRepository actions;
    private final ConnectorHandoffs handoffs;
    private final BrowserRelogin relogin;
    private final BrowserLogins logins;
    private final SavedLoginAlerts alerts;
    private final ConversationNotices notices;
    private final ReloginNotices reloginNotices;
    private final HandoffLoginContinuation continuation;
    private final AppUserRepository users;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final BackgroundTasks tasks;
    private final Clock clock;
    /** 결과를 기다리는 동안 목록 API 에서 뺄 넘기기다. */
    private final Set<UUID> hidden = ConcurrentHashMap.newKeySet();
    /** 다시 로그인이 도는 넘기기다. 카드 상태가 {@code relogging} 이다. */
    private final Set<UUID> running = ConcurrentHashMap.newKeySet();
    /** 다른 경로가 시작한 다시 로그인이 도는 넘기기와 그 수다. 넘긴 일 안에서 다시 멈추면 겹친다 */
    private final Map<UUID, Integer> tracked = new ConcurrentHashMap<>();


    /** 한 번의 다시 로그인을 요청 쪽과 뒤에서 도는 쪽이 나눠 맡는 자리다. {@link #waiting} 이 참인 동안 결과는 요청 쪽이 처리한다. */
    private static final class Run {
        boolean waiting;
        Relogin result;
    }


    /**
     * 알림을 미룬 로그인 넘기기를 다시 로그인한다.
     *
     * @param wait fos-ctx 가 응답을 기다리는가. 거짓(옛 fos-ctx)이면 바로 돌아가고 뒤에서 한다
     * @param receivedAt 알림 요청을 받은 때. 상한은 이때부터 잰다
     * @return 상한 안에 다시 로그인을 마쳐 같은 실행이 이어 가면 참
     */
    public boolean run(ConnectorAction action, boolean wait, Instant receivedAt) {
        UUID key = action.publicId();
        if (!possible(action)) {
            // 쓸 수 있는 저장한 로그인이 없다. 기다리지 않고 지금처럼 카드를 띄운다
            handoffs.announce(action);
            return false;
        }
        running.add(key);
        if (wait) {
            hidden.add(key);
        }
        Run run = new Run();
        run.waiting = wait;
        try {
            tasks.start("handoff-relogin-" + key, () -> attempt(action, run));
        } catch (RuntimeException ex) {
            log.warn("handoff relogin start failed kind={}", ex.getClass().getSimpleName());
            settle(action, Relogin.skipped(""), false);
            return false;
        }
        if (!wait) {
            handoffs.changed(action);
            return false;
        }
        Relogin got = await(run, receivedAt.plus(LIMIT));
        if (got != null) {
            return settle(action, got, true);
        }
        hidden.remove(key);
        // 상한을 넘겼다. 카드가 relogging 안내로 뜨고, 끝나면 뒤에서 닫거나 알린다
        handoffs.changed(action);
        return false;
    }


    /** 다시 로그인을 해 볼 사용자인가. 확인하지 못하면 거짓이라 미룬 알림을 바로 낸다. */
    private boolean possible(ConnectorAction action) {
        try {
            return relogin.possible(action.userId());
        } catch (RuntimeException ex) {
            log.warn("handoff relogin check failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 결과를 기다리는 동안 목록 API 에서 뺄 넘기기인가. */
    public boolean hidden(UUID handoffId) {
        return hidden.contains(handoffId);
    }


    /**
     * {@link #run} 이 거짓을 돌려준 뒤 그 넘기기의 로그인 카드가 대화에 떠 있는가. 넘기기가 열려 있고 목록에서 빼지 않았으면 참이다. 참이면 fos-ctx 가
     * 도구 결과를 대화의 로그인 카드를 가리키는 글로 바꾼다(설계 「PR3 같은 실행 안에서 이어 가기」 의 결과 표). 확인하지 못하면 거짓이다.
     */
    public boolean cardShown(ConnectorAction action) {
        try {
            return !hidden.contains(action.publicId()) && actions.findByPublicId(action.publicId())
                .filter(found -> found.handoff() != null && found.handoff().closedAt() == null)
                .isPresent();
        } catch (RuntimeException ex) {
            log.warn("handoff login card check failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 그 넘기기의 다시 로그인이 도는 중인가. */
    public boolean running(UUID handoffId) {
        return running.contains(handoffId) || tracked.containsKey(handoffId);
    }


    /** 다른 경로(승인한 주문서 채우기)가 그 넘기기의 다시 로그인을 시작했다. 카드가 {@code relogging} 안내를 보인다. 겹쳐 시작하면 그 수를 센다. */
    void track(UUID handoffId) {
        tracked.merge(handoffId, 1, Integer::sum);
    }


    /** 다른 경로가 시작한 다시 로그인 하나가 끝났다. 겹쳐 시작한 것이 모두 끝나야 도는 중이 아니다. */
    void untrack(UUID handoffId) {
        tracked.computeIfPresent(handoffId, (id, count) -> count > 1 ? count - 1 : null);
    }


    private void attempt(ConnectorAction action, Run run) {
        Relogin result = Relogin.skipped("");
        try {
            result = relogin.attempt(action.userId(), action.handoff().tab(), action.originExecutionId());
        } finally {
            boolean mine;
            synchronized (run) {
                run.result = result;
                mine = !run.waiting;
                run.notifyAll();
            }
            if (mine) {
                settle(action, result, false);
            }
        }
    }


    /** 마감까지 결과를 기다린다. 넘기면 null 이고, 그 뒤 결과는 뒤에서 도는 쪽이 처리한다. */
    private Relogin await(Run run, Instant deadline) {
        synchronized (run) {
            try {
                long left;
                while (run.result == null && (left = Duration.between(clock.instant(), deadline).toMillis()) > 0) {
                    run.wait(left);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                run.waiting = false;
            }
            return run.result;
        }
    }


    /**
     * 결과 표대로 넘기기를 닫거나 카드를 띄운다(설계 「PR3 같은 실행 안에서 이어 가기」 의 표). 그사이 넘기기가 닫혔으면 남은 로그인 탭만 닫는다.
     *
     * @param sync 요청 안에서 끝나 fos-ctx 가 결과를 바꾸는가
     * @return 같은 실행이 이어 가면 참
     */
    private boolean settle(ConnectorAction action, Relogin result, boolean sync) {
        UUID key = action.publicId();
        boolean handed = false;
        try {
            hidden.remove(key);
            Optional<ConnectorAction> current = actions.findByPublicId(key)
                .filter(found -> found.handoff() != null && found.handoff().closedAt() == null);
            if (current.isEmpty()) {
                handed = true;
                relogin.discard(action.userId(), result);
                return false;
            }
            if (result.done()) {
                return relogged(current.get(), result, sync);
            }
            handed = true;
            // 넘어간 시도가 있었으면 그 줄을 남긴 뒤 카드를 띄운다(설계 「PR9 저장한 방식으로 바로 로그인」)
            reloginNotices.lines(result).forEach(line -> post(action, line));
            // 다시 로그인이 끝내 사이트 거부나 글 없이 돌아온 화면을 남겼다. 처음 뜨는 카드라 알림은 넘기기를 적을 때의 한 건이고, 까닭은 대화에 줄로
            // 남긴다(설계 「PR11 자동 로그인의 거부」). 사이트 문구는 카드가 화면을 판단할 때 정해져 여기서는 넣지 않는다
            HandoffLogins.noticeLine(result.step(), LoginSites.name(result.site()), null).ifPresent(line -> post(action, line));
            logins.adopt(key, action.userId(), result);
            alerts.blocked(action.userId(), result);
            handoffs.announce(current.get());
            return false;
        } catch (RuntimeException ex) {
            log.warn("handoff relogin settle failed kind={}", ex.getClass().getSimpleName());
            if (!handed) {
                // 카드에 넘기지 못한 로그인 탭과 로그인 잠금을 남기지 않는다
                relogin.discard(action.userId(), result);
            }
            return false;
        } finally {
            running.remove(key);
        }
    }


    /**
     * 다시 로그인을 마쳤다. 넘기기를 닫고 알림 줄을 남긴다. 뒤에서 끝났으면 대기 메시지 없이 사용자 메시지 없는 이어 가는 turn 을 연다(multi-task-card
     * 설계 「비서의 먼저 로그인(PR4)」). 카드를 띄운 turn 이 아직 돌면 그 turn 이 닫힐 때 연다. 열지 못하면 넘기기를 닫지 않고 카드와 알림을 내 사람이
     * 「다 했어요」 로 이어 가게 한다.
     */
    private boolean relogged(ConnectorAction action, Relogin result, boolean sync) {
        List<String> lines = reloginNotices.lines(result);
        if (!sync && subtaskExecutions.findSubtaskId(action.originExecutionId()) != null) {
            // 하위 작업은 대기 메시지나 이어 가는 turn 없이 넘기기만 닫는다. 닫기 사건을 받은 쪽이 같은 하위 작업을 다시 실행한다(multi-task-card 설계)
            if (handoffs.close(action, false, HandoffOutcome.DONE)) {
                lines.forEach(line -> post(action, line));
            }
            return false;
        }
        if (sync) {
            // 같은 실행이 같은 도구를 다시 부르므로 이어 가는 turn 이 필요 없다
            if (!handoffs.close(action, false, HandoffOutcome.RELOGGED)) {
                return false;
            }
            lines.forEach(line -> post(action, line));
            return true;
        }
        Optional<CurrentUser> owner = owner(action);
        if (owner.isEmpty()) {
            handoffs.announce(action);
            return false;
        }
        var continuation = new LoginContinuationRequest(owner.get(), action.conversationId(), action.originExecutionId(),
            RELOGGED_MESSAGE, () -> {
                boolean closed = handoffs.close(action, false, HandoffOutcome.DONE);
                if (closed) {
                    lines.forEach(line -> post(action, line));
                }
                return closed;
            });
        try {
            if (!this.continuation.resumeWhenIdle(continuation, () -> handoffs.announce(action))) {
                return false;
            }
        } catch (RuntimeException ex) {
            log.warn("handoff relogin resume failed kind={}", ex.getClass().getSimpleName());
            handoffs.announce(action);
        }
        return false;
    }


    /** 성공 알림 줄을 남긴다. 남기지 못해도 이미 닫은 넘기기의 결과(relogged)는 바꾸지 않는다. */
    private void post(ConnectorAction action, String notice) {
        try {
            notices.post(action.conversationId(), notice);
        } catch (RuntimeException ex) {
            log.warn("handoff relogin notice failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private Optional<CurrentUser> owner(ConnectorAction action) {
        return users.findById(action.userId())
            .map(user -> new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()));
    }
}
