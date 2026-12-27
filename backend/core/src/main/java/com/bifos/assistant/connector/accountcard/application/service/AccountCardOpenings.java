package com.bifos.assistant.connector.accountcard.application.service;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.bankaccount.application.service.WaitingAccountNumbers;
import com.bifos.assistant.browser.bankaccount.domain.BankAccount;
import com.bifos.assistant.connector.accountcard.application.dto.AccountCardFace;
import com.bifos.assistant.connector.accountcard.application.dto.AskedNumber;
import com.bifos.assistant.connector.accountcard.application.support.AccountCardRows;
import com.bifos.assistant.connector.accountcard.infra.repository.AccountCardRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardKind;
import com.bifos.assistant.mcp.tool.account.application.port.AccountCards;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** 저장한 계좌의 카드를 만든다. 사용자 잠금 안에서 만들어 같은 카드가 둘이 되지 않게 한다. */
@Service
@RequiredArgsConstructor
public class AccountCardOpenings implements AccountCards {

    private static final String TOOL = McpToolName.ACCOUNT_CARD.wire();

    private final AccountCardRepository cards;
    private final ConnectorActionRepository actions;
    private final AccountCardRows rows;
    private final AccountCardAsks asks;
    private final WaitingAccountNumbers numbers;
    private final AppUserRepository users;
    private final Clock clock;


    @Override
    public void open(AgentExecution origin, AccountCardKind kind, BankAccountView account, byte @Nullable [] number) {
        try {
            if (!numbers.enabled()) {
                throw BankAccounts.unavailable();
            }
            String newLast4 = number == null ? null : BankAccount.last4(number);
            rows.inOwn(() -> {
                users.findByIdForUpdate(origin.userId()).orElseThrow();
                create(origin, kind, account, newLast4, number);
                return null;
            });
        } finally {
            if (number != null) {
                Arrays.fill(number, (byte)0);
            }
        }
    }


    @Override
    public boolean asking(AgentExecution origin, byte[] number) {
        return asks.find(origin.userId(), origin.id(), number).same();
    }


    @Override
    public void ask(AgentExecution origin, BankAccountView account, byte[] number) {
        try {
            if (!numbers.enabled()) {
                throw BankAccounts.unavailable();
            }
            // 번호를 풀면 작업 기록을 다른 트랜잭션으로 남긴다. 그 줄이 사용자 줄을 가리키므로 사용자 잠금 밖에서 견준다
            AskedNumber seen = asks.find(origin.userId(), origin.id(), number);
            if (seen.same()) {
                return;
            }
            String newLast4 = BankAccount.last4(number);
            rows.inOwn(() -> {
                users.findByIdForUpdate(origin.userId()).orElseThrow();
                // 견준 뒤 생긴 뒤 네 자리가 같은 카드는 같은 번호로 본다. 둘을 함께 만드는 것은 한 메시지를 두 번 부른 때뿐이다
                if (asks.withTail(origin.userId(), newLast4).stream().allMatch(card -> seen.others().contains(card.id()))) {
                    create(origin, AccountCardKind.ASK_SAVE, account, newLast4, number);
                }
                return null;
            });
        } finally {
            Arrays.fill(number, (byte)0);
        }
    }


    private void create(AgentExecution origin, AccountCardKind kind, BankAccountView account, @Nullable String newLast4, byte @Nullable [] number) {
        Instant now = clock.instant();
        cards.waiting(origin.userId()).stream().filter(card -> origin.conversationId().equals(card.conversationId()))
            .filter(card -> rows.face(card).filter(face -> face.replacedBy(kind, account)).isPresent()).toList().forEach(rows::replaced);
        // 두 칸은 비울 수 없다. 번호의 해시는 번호를 되찾는 단서가 되므로 뜻 없는 값을 넣는다
        String key = Sha256.hex(TOOL + ":" + UUID.randomUUID());
        ConnectorAction card = ConnectorAction.decided(origin.userId(), ControlPlaneActions.CONNECTOR_ID, origin.agentId(), origin, ControlPlaneActions.hermesTool(TOOL),
            TOOL, new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE), false, key, key, now);
        if (kind != AccountCardKind.SAVED) {
            card.siteChoiceUntil(kind == AccountCardKind.ASK_SAVE ? AccountCardRepository.HIDDEN : rows.deadline());
        }
        actions.saveAndFlush(card);
        AccountCardFace face = AccountCardFace.open(kind, account, newLast4);
        if (kind == AccountCardKind.SAVED) {
            cards.take(card.id(), now);
            rows.finishNew(card, face.done(account));
            return;
        }
        if (kind.keepsNumber()) {
            SealedText sealed = numbers.seal(card.userId(), card.id(), number);
            card.sealArgs(sealed.content(), sealed.keyId());
        }
        SealedText sealedFace = rows.seal(card, face);
        card.sealResult(sealedFace.content(), sealedFace.keyId());
        actions.saveAndFlush(card);
        if (kind != AccountCardKind.ASK_SAVE) {
            rows.announce(card);
        }
    }
}
