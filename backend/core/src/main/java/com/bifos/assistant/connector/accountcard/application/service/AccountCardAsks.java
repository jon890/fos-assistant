package com.bifos.assistant.connector.accountcard.application.service;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountsChanged;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.bankaccount.application.service.WaitingAccountNumbers;
import com.bifos.assistant.browser.bankaccount.domain.BankAccount;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.connector.accountcard.application.dto.AccountCardFace;
import com.bifos.assistant.connector.accountcard.application.dto.AskedNumber;
import com.bifos.assistant.connector.accountcard.application.support.AccountCardRows;
import com.bifos.assistant.connector.accountcard.infra.repository.AccountCardRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.followup.application.port.StartedWorkStates;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import jakarta.annotation.PostConstruct;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * 말만 한 번호를 저장할지 묻는 카드를 부탁한 일이 끝난 뒤 보인다(docs/features/memory/account-numbers/design.md 의 「카드」).
 *
 * <p>끝났는지는 저장된 줄로만 판정한다. turn 이 닫힐 때 바로 보고, 하위 작업처럼 turn 없이 끝난 일과 서버가 다시 뜬 때는 {@link AccountCardSweep} 이 이어서 본다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountCardAsks {

    private final AccountCardRepository cards;
    private final AccountCardRows rows;
    private final BankAccounts accounts;
    private final WaitingAccountNumbers numbers;
    private final StartedWorkStates startedWorks;
    private final ExecutionQuestions questions;
    private final AgentExecutionRepository executions;
    private final ChatMessageRepository messages;
    private final ConversationNotices conversations;
    private final AppUserRepository users;
    private final TurnCancellation turns;
    private final BackgroundTasks background;


    /** turn 을 닫는 스레드를 붙잡지 않게 따로 돈다. */
    @PostConstruct
    void listenToTurnClose() {
        turns.addCloseListener(closed -> background.start("account-ask-reveal", () -> settle(closed.conversationId())));
    }


    /** 일이 끝난 숨긴 카드를 모두 보인다. */
    public void settleAll() {
        each(cards.hidden(AccountCardRepository.HIDDEN), this::settle);
    }


    private void settle(Long conversationId) {
        each(cards.hidden(AccountCardRepository.HIDDEN).stream().filter(card -> conversationId.equals(card.conversationId())).toList(), this::settle);
    }


    /** 다른 길로 같은 번호를 저장했으면 아직 답하지 않은 카드를 없앤다. */
    @EventListener
    public void onAccountsChanged(BankAccountsChanged event) {
        each(cards.waiting(event.userId()), card -> {
            if (face(card).filter(face -> savedElsewhere(card, face)).isPresent()) {
                rows.drop(card);
            }
        });
    }


    /** 번호를 갖고 끝나지 않은 묻는 카드 가운데 뒤 네 자리가 같은 것이다. */
    List<ConnectorAction> withTail(Long userId, String last4) {
        return cards.keepingNumber(userId).stream().filter(card -> face(card).filter(face -> last4.equals(face.newLast4())).isPresent()).toList();
    }


    /** 뒤 네 자리가 같은 카드의 번호만 풀어 견준다. 받은 번호는 그대로 둔다. */
    AskedNumber find(Long userId, Long executionId, byte[] number) {
        Set<Long> others = new HashSet<>();
        for (ConnectorAction card : withTail(userId, BankAccount.last4(number))) {
            byte[] asked = numbers.open(userId, executionId, card.id(), card.argsKeyId(), card.storedArgsJson().text());
            try {
                if (Arrays.equals(asked, number)) {
                    return new AskedNumber(true, others);
                }
            } finally {
                Arrays.fill(asked, (byte)0);
            }
            others.add(card.id());
        }
        return new AskedNumber(false, others);
    }


    /** 묻는 카드를 저장하지 않고 끝낼 때 그 번호를 다시 묻지 않게 적는다. 적지 못해도 카드를 끝내고 번호를 지우는 일은 막지 않는다. */
    void remember(ConnectorAction card, AccountCardFace face) {
        if (face.kind() != AccountCardKind.ASK_SAVE) {
            return;
        }
        try {
            accounts.decline(card.userId(), face.newLast4());
        } catch (RuntimeException ex) {
            log.warn("저장하지 않기로 한 번호를 적지 못했다 cardId={} kind={}", card.publicId(), ex.getClass().getSimpleName());
        }
    }


    private void settle(ConnectorAction card) {
        Optional<AccountCardFace> face = face(card);
        Optional<AppUser> user = users.findById(card.userId());
        Optional<Long> question = questions.messageIdOf(card.originExecutionId());
        if (user.isEmpty() || question.isEmpty() || conversations.publicIdOf(card.conversationId()).isEmpty()) {
            rows.drop(card);
            return;
        }
        // 본문은 key 를 잠시 쓸 수 없어도 비어 보인다. 없애지 않고 다음 차례에 다시 본다
        if (face.isEmpty() || unfinished(user.get(), card, question.get())) {
            return;
        }
        if (savedElsewhere(card, face.get())) {
            rows.drop(card);
            return;
        }
        rows.reveal(card, face.get(), place(card));
    }


    /** 이어 가는 turn 은 실행 줄을 만들기 전일 수 있어, 그 대화에 열린 turn 이 있으면 그 turn 이 닫힐 때 다시 본다. */
    private boolean unfinished(AppUser user, ConnectorAction card, Long questionMessageId) {
        if (turns.findByConversation(card.conversationId()).isPresent()) {
            return true;
        }
        List<AgentExecution> runs = executions.findByConversationIdAndQuestionMessageId(card.conversationId(), questionMessageId);
        return runs.stream().anyMatch(run -> run.status() == ExecutionStatus.RUNNING)
            || startedWorks.unfinished(new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()), card.conversationId(),
                questionMessageId, runs.stream().map(AgentExecution::treeRootId).toList());
    }


    private boolean savedElsewhere(ConnectorAction card, AccountCardFace face) {
        if (accounts.list(card.userId()).accounts().stream().map(BankAccountView::last4).noneMatch(face.newLast4()::equals)) {
            return false;
        }
        byte[] number = numbers.open(card.userId(), card.originExecutionId(), card.id(), card.argsKeyId(), card.storedArgsJson().text());
        try {
            return accounts.findSaved(card.userId(), card.originExecutionId(), number).isPresent();
        } finally {
            Arrays.fill(number, (byte)0);
        }
    }


    /** 그 대화의 마지막 답이다. 카드를 만든 실행보다 앞선 답이면 그 실행이다. */
    private Long place(ConnectorAction card) {
        Stream<Long> last = messages.findByConversationIdAndRoleOrderByIdDesc(card.conversationId(), MessageRole.ASSISTANT, PageRequest.of(0, 1)).stream()
            .map(ChatMessage::executionId).filter(Objects::nonNull);
        return Stream.concat(last, Stream.of(card.originExecutionId())).max(Long::compare).orElseThrow();
    }


    private Optional<AccountCardFace> face(ConnectorAction card) {
        return rows.face(card).filter(face -> face.kind() == AccountCardKind.ASK_SAVE);
    }


    /** 한 카드의 실패가 다른 카드와 부른 쪽을 막지 않는다. */
    private static void each(List<ConnectorAction> found, Consumer<ConnectorAction> work) {
        for (ConnectorAction card : found) {
            try {
                work.accept(card);
            } catch (RuntimeException ex) {
                log.warn("저장할지 묻는 카드를 정리하지 못했다 cardId={} kind={}", card.publicId(), ex.getClass().getSimpleName());
            }
        }
    }
}
