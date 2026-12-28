package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.lock.application.BrowserQueuedApprovals;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.port.BrowserHumanCards;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthUnconfirmed;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.HandoffRelogins;
import com.bifos.assistant.connector.handoff.application.port.PaymentCardTurns;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 열린 브라우저 넘기기 카드가 사람 차지를 만드는지 넘기기 줄로 답한다(docs/features/browser/browser-lock/design.md 의 「주인 판정」, 스펙
 * DECISION16).
 *
 * <p>대화가 있고 이번 켜기 뒤에 생긴 열린 넘기기 가운데 단계가 {@code HUMAN_BROWSER}, {@code CONNECTION} 이 아닌 것이다. {@code HUMAN_BROWSER} 는
 * 다른 카드의 사람 차지에 막힌 일의 카드라 새 차지를 만들지 않고, {@code CONNECTION} 은 브라우저를 넘기지 않는다. 로그인 카드와 간편인증 카드는 카드를 띄운 때, 카드에서 마지막으로 보낸 요청, 사람
 * 차지 동안의 마지막 원격 입력 가운데 늦은 때부터 10분 안만 센다(설계 DECISION3). 요청이 갔는지 모른 채 끝난 간편인증 카드는 원격 입력만 센다. 그 승인 실행의 차례를 쥔 채 Control Plane 이 저장 로그인으로 다시 로그인하는 동안은 세지 않는다.
 * 마침을 받아 두고 답이 끝나기를 기다리는 카드도 세지 않는다.
 *
 * <p>넘기기가 바뀔 때 내는 변경 사건 하나를 듣고 {@link BrowserOwnerChanged} 를 낸다. 넘기기를 열고 닫는 길이 많아 길마다 내지 않는다. 카드 로그인 기록은
 * 로그인 쪽 빈이 브라우저 도구를 거쳐 이 판정을 다시 부르므로 쓸 때 찾는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorBrowserHumanCards implements BrowserHumanCards {

    /** 로그인 카드가 사람 차지로 남는 시간이다. 로그인 탭과 잠금을 닫는 기준(큰 작업 카드 스펙 DECISION36)과 같다. */
    static final Duration LOGIN_HOLD = Duration.ofMinutes(10);

    private final ConnectorActionRepository actions;
    private final ConnectorHandoffRepository handoffs;
    private final ObjectProvider<BrowserLogins> logins;
    private final ObjectProvider<SimpleAuths> simpleAuths;
    private final ObjectProvider<HandoffRelogins> relogins;
    private final ObjectProvider<BrowserQueuedApprovals> approvals;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final CardBrowserKeys keys;
    private final BackgroundTasks tasks;
    private final ObjectProvider<PaymentCardTurns> payments;
    private final ObjectProvider<HandoffLoginContinuation> continuations;


    @Override
    @Transactional(readOnly = true)
    public Set<HumanCard> holding(Long userId, Instant since, Instant humanActiveAt) {
        Instant cutoff = clock.instant().minus(LOGIN_HOLD);
        return handoffs.findOpenHandoffsSince(userId, since).stream()
            .filter(card -> holds(card, cutoff, humanActiveAt)).map(this::humanCard).collect(Collectors.toUnmodifiableSet());
    }


    private HumanCard humanCard(ConnectorAction card) {
        String work = keys.of(card).work();
        return new HumanCard(work, BrowserTurnKeys.rootId(work).isPresent() ? card.conversationId() : null);
    }


    /** 그 열린 카드 하나가 사람 차지를 만드는가. 대화가 있고 이번 켜기({@code since}) 뒤에 생겼으며 위 규칙을 지키는 카드다. 차례 줄의 열쇠 상태가 쓴다. */
    public boolean charges(ConnectorAction card, Instant since, Instant humanActiveAt) {
        return card.conversationId() != null && card.handoff().closedAt() == null && card.handoff().at() != null
            && !card.handoff().at().isBefore(since) && holds(card, clock.instant().minus(LOGIN_HOLD), humanActiveAt);
    }


    /** 열린 카드지만 비서나 Control Plane 이 이어 하는 차례라 사람이 할 것이 없는가. 마침을 받아 둔 카드, 비서 차례인 결제 화면, 저장 로그인으로 다시 로그인하는 카드다. */
    public boolean assistantContinues(ConnectorAction card) {
        return finished(card) || assistantTurn(card) || reloggingInTurn(card);
    }


    /** 넘기기 줄이 바뀌었다. 그 사용자의 주인을 다시 읽게 한다. 실패해도 탭 확인과 훑기가 다시 읽는다. */
    @EventListener
    public void onActionChanged(ConnectorActionChanged event) {
        try {
            actions.findByPublicId(event.actionId())
                .filter(action -> action.handoff() != null && action.handoff().need() != null)
                .ifPresent(action -> events.publishEvent(new BrowserOwnerChanged(action.userId())));
        } catch (RuntimeException ex) {
            log.warn("browser owner change after handoff failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /**
     * 간편인증 카드가 요청이 갔는지 모른 채 끝났다. 줄은 바뀌지 않으므로 여기서 주인을 다시 읽게 해, 다시 부탁한 일이 브라우저 차례를 기다리지 않게 한다. 이 사건은
     * 카드 기록의 잠금 안에서 오고 차례 줄은 브라우저를 부를 수 있어 뒤에서 한다.
     */
    @EventListener
    public void onSimpleAuthUnconfirmed(SimpleAuthUnconfirmed event) {
        tasks.start("simple-auth-unconfirmed-turn", () -> {
            try {
                actions.findByPublicId(event.handoffId()).ifPresent(action -> events.publishEvent(new BrowserOwnerChanged(action.userId())));
            } catch (RuntimeException ex) {
                log.warn("browser owner change after unconfirmed auth failed kind={}", ex.getClass().getSimpleName());
            }
        });
    }


    private boolean holds(ConnectorAction card, Instant cutoff, Instant humanActiveAt) {
        HandoffNeed need = card.handoff().need();
        if (need == HandoffNeed.HUMAN_BROWSER || need == HandoffNeed.CONNECTION) {
            return false;
        }
        if (finished(card)) {
            return false;
        }
        if (!need.signIn()) {
            return !assistantTurn(card);
        }
        if (reloggingInTurn(card)) {
            return false;
        }
        if (endedUnconfirmed(card)) {
            // 휴대폰만 확인하면 되는 카드다. 사람이 원격 화면을 만지고 있을 때만 남긴다
            return humanActiveAt != null && humanActiveAt.isAfter(cutoff);
        }
        return Stream.of(Optional.ofNullable(card.loginActivityAt()), humanActivityAt(card), Optional.ofNullable(humanActiveAt))
            .flatMap(Optional::stream)
            .anyMatch(at -> at.isAfter(cutoff));
    }


    /**
     * Control Plane 이 그 승인 실행의 차례를 쥐거나 승인 열쇠로 줄에 선 채 저장 로그인으로 다시 로그인하는 중인가(카드는 relogging 안내). 그동안 사람은 로그인하지
     * 않고, 승인 열쇠가 차례를 쥐거나 먼저 받아 다른 일은 그대로 기다린다(스펙 DECISION16 의 뜻). 승인 줄에 없는 다시 로그인(fos-ctx 알림 길)은 빼지 않아
     * 카드가 사람 차지로 남고 차례 줄이 다른 일을 막는다.
     */
    private boolean reloggingInTurn(ConnectorAction card) {
        HandoffRelogins relogging = relogins.getIfAvailable();
        BrowserQueuedApprovals queue = approvals.getIfAvailable();
        return relogging != null && queue != null && relogging.running(card.publicId())
            && queue.active(card.userId(), BrowserTurnKeys.action(card.publicId()));
    }


    private boolean finished(ConnectorAction card) {
        HandoffLoginContinuation continuation = continuations.getIfAvailable();
        return continuation != null && continuation.finished(card.publicId());
    }


    /** 결제 화면이 만료돼 비서가 주문 내역을 읽거나 주문서를 다시 여는 차례인가. 사람이 화면을 보고 있으면 아니다. */
    private boolean assistantTurn(ConnectorAction card) {
        PaymentCardTurns turns = card.paymentRootId() == null ? null : payments.getIfAvailable();
        return turns != null && turns.assistantTurn(card);
    }


    private boolean endedUnconfirmed(ConnectorAction card) {
        if (card.handoff().need() != HandoffNeed.SIMPLE_AUTH) {
            return false;
        }
        SimpleAuths auths = simpleAuths.getIfAvailable();
        return auths != null && auths.endedUnconfirmed(card.userId(), card.publicId());
    }


    private Optional<Instant> humanActivityAt(ConnectorAction card) {
        if (card.handoff().need() == HandoffNeed.SIMPLE_AUTH) {
            SimpleAuths auths = simpleAuths.getIfAvailable();
            return auths == null ? Optional.empty() : auths.humanActivityAt(keys.of(card), card.publicId());
        }
        BrowserLogins found = logins.getIfAvailable();
        return found == null ? Optional.empty() : found.humanActivityAt(keys.of(card), card.publicId());
    }
}
