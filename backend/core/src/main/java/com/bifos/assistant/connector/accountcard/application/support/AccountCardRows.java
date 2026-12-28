package com.bifos.assistant.connector.accountcard.application.support;

import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.bankaccount.application.service.WaitingAccountNumbers;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.accountcard.application.dto.AccountCardFace;
import com.bifos.assistant.connector.accountcard.infra.repository.AccountCardRepository;
import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.connection.config.ConnectorPolicyProperties;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 카드 줄의 본문을 봉인하고 풀며, 상태를 바꾸는 갱신마다 알림과 변경 사건을 함께 낸다. 알림에는 정해진 글만 쓴다. */
@Slf4j
@Component
public class AccountCardRows {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final AccountCardRepository cards;
    private final ConnectorActionBodies bodies;
    private final WaitingAccountNumbers numbers;
    private final ConnectorActionSignals signals;
    private final NotificationService notifications;
    private final ConversationNotices conversations;
    private final LiveProperties<ConnectorPolicyProperties> policy;
    private final Clock clock;
    private final TransactionTemplate own;


    public AccountCardRows(AccountCardRepository cards, ConnectorActionBodies bodies, WaitingAccountNumbers numbers, ConnectorActionSignals signals,
        NotificationService notifications, ConversationNotices conversations, LiveProperties<ConnectorPolicyProperties> policy, Clock clock,
        PlatformTransactionManager transactions) {
        this.cards = cards;
        this.bodies = bodies;
        this.numbers = numbers;
        this.signals = signals;
        this.notifications = notifications;
        this.conversations = conversations;
        this.policy = policy;
        this.clock = clock;
        this.own = new TransactionTemplate(transactions);
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }


    public <T> T inOwn(Supplier<T> work) {
        return own.execute(status -> work.get());
    }


    /** 카드의 본문이다. 지웠거나 풀지 못하면 빈 값이다. */
    public Optional<AccountCardFace> face(ConnectorAction card) {
        card.attachOpener(bodies);
        String json = card.resultText();
        if (json == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(JSON.readValue(json, AccountCardFace.class));
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }


    /** 본문을 봉인한다. 암호화를 쓸 수 없으면 평문으로 두지 않고 {@code SAVED_ACCOUNT_UNAVAILABLE} 다. */
    public SealedText seal(ConnectorAction card, AccountCardFace face) {
        if (!numbers.enabled()) {
            throw BankAccounts.unavailable();
        }
        try {
            return bodies.sealChoice(card, JSON.writeValueAsString(face));
        } catch (IllegalStateException ex) {
            log.warn("계좌 카드를 봉인하지 못했다 cardId={} kind={}", card.publicId(), ex.getClass().getSimpleName());
            throw BankAccounts.unavailable();
        }
    }


    /** 지금 보이는 카드가 답을 받는 마지막 시각이다. */
    public Instant deadline() {
        return clock.instant().plus(policy.current().approvalTtl());
    }


    /** 답을 기다리는 카드를 알린다. 알림을 누르면 이 카드로 간다. 줄을 바꾸는 트랜잭션 안에서 부른다. */
    public void announce(ConnectorAction card) {
        if (conversations.publicIdOf(card.conversationId()).isPresent()) {
            notifications.notify(card.userId(), NotificationKind.HANDOFF_REQUESTED, "계좌를 확인해 주세요", NoticeBody.empty(),
                new NotificationTarget(NotificationTargetType.ACCOUNT_CARD, card.publicId()), card.publicId());
        }
        signals.publishAfterCommit(List.of(card));
    }


    /** 숨긴 카드를 그 답 아래에 보이고 알린다. 답을 받는 시간은 지금부터 센다. 그사이 없앤 카드면 아무것도 하지 않는다. */
    public void reveal(ConnectorAction card, AccountCardFace face, Long answerExecutionId) {
        SealedText sealed = seal(card, face.shownUnder(answerExecutionId));
        own.executeWithoutResult(status -> {
            if (cards.reveal(card.id(), AccountCardRepository.HIDDEN, deadline(), sealed.content(), sealed.keyId()) == 1) {
                announce(card);
            }
        });
    }


    /** 답을 받지 않고 카드를 없애며 봉인한 번호를 지운다. 사람이 먼저 답했으면 그대로 둔다. */
    public void drop(ConnectorAction card) {
        own.executeWithoutResult(status -> replaced(card));
    }


    /** 사람의 답 하나를 잡는다. 이미 답했거나 시간이 지났으면 거짓이다. */
    public boolean claim(ConnectorAction card) {
        return inOwn(() -> cards.claim(card.id(), card.userId(), card.conversationId(), clock.instant()) == 1);
    }


    /** 서버가 끝내려고 잡는다. 사람이 먼저 답했으면 거짓이다. */
    public boolean take(ConnectorAction card) {
        return inOwn(() -> cards.take(card.id(), clock.instant()) == 1);
    }


    public void release(ConnectorAction card) {
        own.executeWithoutResult(status -> cards.release(card.id()));
    }


    /**
     * 잡은 카드를 끝내고 봉인한 번호를 지운다.
     *
     * @param face 남길 본문. null 이면 카드를 목록에서 없앤다. 봉인하지 못해도 번호는 지우고 카드를 없앤다
     */
    public void finish(ConnectorAction card, @Nullable AccountCardFace face) {
        // 봉인이 실패해도 번호를 지우는 트랜잭션은 커밋되게 밖에서 봉인한다
        SealedText sealed = face == null ? null : sealedOrNull(card, face);
        own.executeWithoutResult(status -> write(card, sealed));
    }


    /** 만들 때 이미 끝난 카드를 적는다. 줄을 만드는 트랜잭션 안에서 부른다. */
    public void finishNew(ConnectorAction card, AccountCardFace face) {
        write(card, seal(card, face));
    }


    /** 새 카드에 자리를 내준 앞 카드를 없앤다. 새 카드를 만드는 트랜잭션 안에서 부른다. 밖에서는 {@link #drop} 을 쓴다. */
    public void replaced(ConnectorAction card) {
        if (cards.take(card.id(), clock.instant()) == 1) {
            write(card, null);
        }
    }


    private void write(ConnectorAction card, @Nullable SealedText face) {
        if (cards.finish(card.id(), clock.instant(), face == null ? null : face.content(), face == null ? null : face.keyId()) == 1) {
            notifications.resolve(card.userId(), NotificationKind.HANDOFF_REQUESTED, card.publicId());
            signals.publishAfterCommit(List.of(card));
        }
    }


    private @Nullable SealedText sealedOrNull(ConnectorAction card, AccountCardFace face) {
        try {
            return seal(card, face);
        } catch (RuntimeException ex) {
            log.warn("끝난 계좌 카드의 본문을 남기지 못했다 cardId={} kind={}", card.publicId(), ex.getClass().getSimpleName());
            return null;
        }
    }
}
