package com.bifos.assistant.connector.accountcard.application.service;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.bankaccount.application.service.WaitingAccountNumbers;
import com.bifos.assistant.chat.conversation.application.CardPlaceMessages;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.connector.accountcard.application.dto.AccountCardFace;
import com.bifos.assistant.connector.accountcard.application.dto.AccountCardView;
import com.bifos.assistant.connector.accountcard.application.support.AccountCardRows;
import com.bifos.assistant.connector.accountcard.domain.type.AccountCardState;
import com.bifos.assistant.connector.accountcard.infra.repository.AccountCardRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * 사람이 카드에서 누른 답을 한 번만 받는다. 저장한 번호를 바꾸고 계좌를 지우는 길과 말만 한 번호를 저장하는 길은 설정 화면과 여기뿐이고 비서의 도구는 부르지 못한다.
 *
 * <p>답을 조건부 갱신으로 먼저 잡고, 계좌를 바꾼 뒤 결과를 적는다. 바꾸지 못했으면 잡은 답을 풀어 다시 누를 수 있게 한다. 다른 사용자의 카드와 다른 대화의 카드는 없는 카드와 같다.
 */
@Service
@RequiredArgsConstructor
public class AccountCardAnswers {

    private static final int SHOWN = 50;

    private final AccountCardRepository cards;
    private final AccountCardRows rows;
    private final AccountCardAsks asks;
    private final BankAccounts accounts;
    private final WaitingAccountNumbers numbers;
    private final ConversationEntry entry;
    private final CardPlaceMessages places;
    private final Clock clock;


    /** 최근 카드다. 만든 순으로 준다. */
    public List<AccountCardView> list(CurrentUser user, Long conversationId) {
        entry.requireWritable(user, conversationId);
        List<ConnectorAction> found = cards.shown(user.id(), conversationId, AccountCardRepository.HIDDEN, PageRequest.of(0, SHOWN)).reversed();
        return views(found);
    }


    /**
     * 카드의 동작을 한다. 받은 번호는 지운다.
     *
     * @param typed 카드에 적은 칸. 번호 넣기 카드는 번호가 꼭 있다. 저장할지 묻는 카드는 고친 이름표만 있고, 고치지 않았으면 null 이다. 나머지 카드는 null 이다
     * @throws ApiException {@code CONNECTOR_ACTION_NOT_FOUND}, 이미 답했거나 시간이 지났으면 {@code CONNECTOR_ACTION_NOT_PENDING}, 저장이 거절한 까닭
     */
    public AccountCardView confirm(CurrentUser user, Long conversationId, UUID cardId, @Nullable BankAccountInput typed) {
        try {
            ConnectorAction card = require(user, conversationId, cardId);
            AccountCardFace face = waitingFace(card);
            requireTyped(face, typed);
            if (!rows.claim(card)) {
                throw notPending();
            }
            rows.finish(card, answered(card, face, typed));
        } finally {
            if (typed != null) {
                typed.wipe();
            }
        }
        return view(user, conversationId, cardId);
    }


    /** 하지 않고 닫는다. 저장할지 묻는 카드면 그 번호를 다시 묻지 않게 적는다. 적은 뒤에 끝내야 그사이 비서가 불러도 새 카드가 생기지 않는다. */
    public AccountCardView close(CurrentUser user, Long conversationId, UUID cardId) {
        ConnectorAction card = require(user, conversationId, cardId);
        AccountCardFace face = waitingFace(card);
        if (!rows.claim(card)) {
            throw notPending();
        }
        asks.remember(card, face);
        rows.finish(card, face.ended(AccountCardState.CLOSED));
        return view(user, conversationId, cardId);
    }


    /** 답을 기다리는 카드의 새 번호 전체를 숫자 바이트로 준다. 받은 쪽이 쓴 뒤 지운다. */
    public byte[] number(CurrentUser user, Long conversationId, UUID cardId) {
        ConnectorAction card = require(user, conversationId, cardId);
        if (stateOf(card, AccountCardState.OPEN) != AccountCardState.OPEN || card.storedArgsJson() == null) {
            throw notPending();
        }
        return waitingNumber(card);
    }


    /** 끝난 카드는 본문이 없을 수 있으므로 본문보다 먼저 본다. */
    private AccountCardFace waitingFace(ConnectorAction card) {
        if (card.executedAt() != null) {
            throw notPending();
        }
        return rows.face(card).orElseThrow(BankAccounts::unavailable);
    }


    /** 하지 못했으면 잡은 답을 풀고 까닭을 그대로 던진다. */
    private AccountCardFace answered(ConnectorAction card, AccountCardFace face, @Nullable BankAccountInput typed) {
        try {
            return perform(card, face, typed);
        } catch (RuntimeException ex) {
            if (ex instanceof ApiException refused && refused.code() == ErrorCode.SAVED_ACCOUNT_NOT_FOUND) {
                return face.ended(AccountCardState.CHANGED);
            }
            rows.release(card);
            throw ex;
        }
    }


    private AccountCardFace perform(ConnectorAction card, AccountCardFace face, @Nullable BankAccountInput typed) {
        Long userId = card.userId();
        Long execution = card.originExecutionId();
        return switch (face.kind()) {
            case ENTER_NUMBER -> face.account().id() == null ? face.remembered(accounts.remember(userId, execution, face.filled(typed)))
                : face.done(accounts.replaceNumber(userId, execution, face.account(), typed.number()));
            case CHANGE_NUMBER -> face.done(accounts.replaceNumber(userId, execution, face.account(), waitingNumber(card)));
            case ASK_SAVE -> face.remembered(accounts.remember(userId, execution, face.toSave(typed, waitingNumber(card))));
            case DELETE -> {
                accounts.deleteShown(userId, execution, face.account());
                yield face.ended(AccountCardState.DONE);
            }
            case SHOW, SAVED -> throw notPending();
        };
    }


    private byte[] waitingNumber(ConnectorAction card) {
        return numbers.open(card.userId(), card.originExecutionId(), card.id(), card.argsKeyId(), card.storedArgsJson().text());
    }


    /** 카드마다 받는 칸이 다르다. 답을 잡기 전에 거절해 다시 적을 수 있게 한다. */
    private static void requireTyped(AccountCardFace face, @Nullable BankAccountInput typed) {
        boolean number = typed != null && typed.number() != null;
        boolean fits = switch (face.kind()) {
            case ENTER_NUMBER -> number && (face.account().id() == null || typed.owner() == null && typed.holder() == null && typed.bank() == null && typed.nickname() == null);
            case ASK_SAVE -> !number;
            case CHANGE_NUMBER, DELETE -> typed == null;
            case SHOW, SAVED -> throw notPending();
        };
        if (!fits) {
            throw BankAccountInput.invalid();
        }
    }


    private ConnectorAction require(CurrentUser user, Long conversationId, UUID cardId) {
        entry.requireWritable(user, conversationId);
        return cards.one(cardId, user.id(), conversationId, AccountCardRepository.HIDDEN).orElseThrow(() -> new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_FOUND, "카드를 찾지 못했어요. 화면을 다시 열어 주세요."));
    }


    private AccountCardView view(CurrentUser user, Long conversationId, UUID cardId) {
        return views(List.of(require(user, conversationId, cardId))).stream().findFirst().orElseThrow(BankAccounts::unavailable);
    }


    private List<AccountCardView> views(List<ConnectorAction> found) {
        var answers = places.answersOrOriginsOf(found, ConnectorAction::originExecutionId);
        return found.stream().flatMap(card -> rows.face(card).stream().map(face -> {
            BankAccountView account = face.account();
            return new AccountCardView(card.publicId(), face.kind(), stateOf(card, face.state()), account.id(), account.owner(), account.holder(), account.bank(),
                account.nickname(), account.last4(), face.newLast4(), card.expiresAt(),
                face.answerExecutionId() == null ? answers.get(card.originExecutionId()) : face.answerExecutionId());
        })).toList();
    }


    private AccountCardState stateOf(ConnectorAction card, AccountCardState sealed) {
        if (card.executedAt() != null) {
            return sealed;
        }
        if (card.decidedAt() != null) {
            return AccountCardState.WORKING;
        }
        return clock.instant().isBefore(card.expiresAt()) ? AccountCardState.OPEN : AccountCardState.EXPIRED;
    }


    private static ApiException notPending() {
        return new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, "이미 답했거나 닫힌 카드예요. 필요하면 다시 부탁해 주세요.");
    }
}
