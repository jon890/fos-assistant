package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.offer.application.port.HandedSheets;
import com.bifos.assistant.orchestration.subtask.application.port.PurchaseComparisonReceipts;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.offer.application.dto.CheckoutDraft;
import com.bifos.assistant.connector.offer.application.dto.OfferWaitLine;
import com.bifos.assistant.connector.offer.application.dto.OfferWaitState;
import com.bifos.assistant.connector.offer.application.dto.PreparationHandoff;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferPicker;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.connector.offer.infra.SubtaskOfferRow;
import com.bifos.assistant.shared.contract.common.ChoiceStage;
import com.bifos.assistant.shared.util.ExternalData;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 하위 작업의 실행이 띄운 상품 고르기 카드와 구매 승인 카드를 그 하위 작업의 기다림으로 읽는다(docs/features/connectors/purchase-flow/design.md 의
 * 「PR6 카드 한 장(서버)」 첫 표).
 *
 * <p>수명 안의 열린 카드와 승인을 기다리는 구매 승인 카드는 사람 손, 수명이 지난 것은 시간 지남이다. 사람이 기준 실행 뒤에 고른 카드는 고른 값이,
 * 기준 실행 뒤에 다시 찾기를 누른 카드는 다시 찾으라는 글이 다시 실행의 입력이 된다. 쇼핑 담당이 고른 카드, 취소하거나 접은 카드, 구매 승인을 끝낸 카드는 기다림이 아니다. 끝낸 구매 승인은 승인 줄이 기다림을
 * 맡는다. 시간 지남은 저장 상태가 아니라 읽을 때 수명으로 계산한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SubtaskOfferWaits implements PurchaseComparisonReceipts {

    /** 오른 금액을 거절한 구매를 이어 가는 비서에게 넘기는 글이다. */
    static final String PRICE_DECLINED = "사용자가 오른 금액으로 결제하지 않기로 했다. 결제하지 않고 이 구매를 마친다. 같은 금액으로 살지 다시 묻지 않는다.";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ProductOfferRepository offers;
    private final ChoiceCards choices;
    private final CheckoutDrafts drafts;
    private final ConversationRepository conversations;
    private final ApplicationEventPublisher events;
    private final PlatformTransactionManager transactionManager;
    private final AgentExecutionRepository executions;
    private final DelegatedSubtaskRepository subtaskRows;
    private final AgentRepository agents;
    /** 결제 쪽이 구매 선택을 쓰므로 부를 때 얻는다. */
    private final ObjectProvider<HandedSheets> sheets;
    private final Clock clock;


    /** 같은 하위 작업이 현재 지시에서 띄운 후보 카드의 당시 금액만 읽는다. */
    @Override
    @Transactional(readOnly = true)
    public Optional<String> of(DelegatedSubtask task) {
        return new PurchaseComparisonFacts(offers, choices).of(task);
    }


    /** 현재 결제 카드를 준비한 실행이다. 카드 선택 뒤의 새 대화 turn 이 주문서를 읽었을 수 있다. */
    @Transactional(readOnly = true)
    public Optional<Long> checkoutOrigin(Long userId, UUID offerId) {
        return offers.findByPublicIdAndUserId(offerId, userId).flatMap(this::draft).map(CheckoutDraft::executionId);
    }


    /** 이 일이 읽은 주문서가 아직 같은 화면에서 결제 승인을 기다리는가. */
    @Transactional(readOnly = true)
    public boolean waitingForPayment(Long userId, Long subtaskId, Long rootId, Instant since) {
        return waitingSheets(userId, since)
            .anyMatch(draft -> rootId != null ? rootId.equals(draft.rootId())
                : executions.findById(draft.executionId()).filter(origin -> Objects.equals(origin.subtaskId(), subtaskId)).isPresent());
    }


    /**
     * 그 사용자가 고를 상품이나 구매 선택 카드, 오른 금액을 다시 확인할 카드, 승인할 주문서가 {@code since} 뒤에 생겨 기다리는가. 브라우저 자동 중지가 쓴다.
     */
    @Transactional(readOnly = true)
    public boolean waitingForPerson(Long userId, Instant since) {
        return offers.existsByUserIdAndStatusAndExpiresAtAfterAndCreatedAtGreaterThanEqual(userId, OfferStatus.OPEN, clock.instant(), since)
            || waitingSheets(userId, since).findAny().isPresent()
            || offers.findLastChoices(userId, OfferStatus.CHOSEN).stream().anyMatch(offer -> confirmingPrice(offer, since));
    }


    /** 그 대화에서 사용자가 고르거나 결제를 정하거나 오른 금액을 확인하기를 기다리는 카드다. 비서가 상품을 읽거나 주문서를 준비하는 카드는 넣지 않는다. */
    @Transactional(readOnly = true)
    public List<ProductOffer> waitingOf(Long userId, Long conversationId) {
        Instant now = clock.instant();
        Stream<ProductOffer> picking = offers.findByUserIdAndConversationIdAndStatusAndActionIdIsNullAndExpiresAtAfterOrderByIdDesc(userId, conversationId,
            OfferStatus.OPEN, now).stream();
        Stream<ProductOffer> paying = offers.findWaitingDrafts(userId, OfferStatus.CHOSEN).stream().filter(offer -> !offer.lastChoice());
        Stream<ProductOffer> confirming = offers.findLastChoices(userId, OfferStatus.CHOSEN).stream()
            .filter(offer -> conversationId.equals(offer.conversationId()) && confirmingPrice(offer, Instant.EPOCH));
        return Stream.of(picking, paying, confirming).flatMap(found -> found)
            .filter(offer -> conversationId.equals(offer.conversationId()) && waitOf(offer, now) == Wait.HUMAN).toList();
    }


    /** 이번 켜기의 화면에 결제를 기다리는 주문서가 떠 있어 브라우저를 비울 수 없는 카드인가. */
    @Transactional(readOnly = true)
    public boolean holdsSheet(ProductOffer offer, Instant since) {
        return draft(offer).filter(draft -> holdsSheet(draft, since)).isPresent();
    }


    private boolean holdsSheet(CheckoutDraft draft, Instant since) {
        return awaitsPayment(draft, clock.instant()) && !draft.screenObservedAt().isBefore(since);
    }


    private static boolean awaitsPayment(CheckoutDraft draft, Instant now) {
        return draft.sheet() != null && !draft.ended() && now.isBefore(draft.expiry());
    }


    /**
     * 이번 켜기의 화면에서 금액이 올라 사람이 다시 확인할 카드인가. 수명은 카드 줄이 아니라 봉인한 선택의 기한으로 본다. 그만둔 하위 작업의 카드는 받아도 이어 갈
     * 실행이 없어 세지 않는다.
     */
    private boolean confirmingPrice(ProductOffer offer, Instant since) {
        try {
            var choice = choices.read(offer);
            // 카드를 띄운 뒤 브라우저가 다시 켜졌을 수 있어, 화면을 읽은 카드는 그 화면의 시각을 본다
            Instant screen = choice.tab() == null ? offer.createdAt() : choice.tab().since();
            return !screen.isBefore(since) && ChoiceCards.stage(offer, choice, clock.instant()) == ChoiceStage.PRICE
                && subtaskRows.findById(choices.listing(offer).subtaskId()).filter(task -> !task.status().terminal()).isPresent();
        } catch (RuntimeException ex) {
            log.warn("구매 선택 카드를 읽지 못해 기다림에서 뺀다 offerId={}", offer.publicId());
            return false;
        }
    }


    private Stream<CheckoutDraft> waitingSheets(Long userId, Instant since) {
        return offers.findWaitingDrafts(userId, OfferStatus.CHOSEN).stream()
            .flatMap(offer -> draft(offer).stream())
            .filter(draft -> holdsSheet(draft, since));
    }


    /** 그 하위 작업의 카드 기다림이다. */
    @Transactional(readOnly = true)
    public OfferWaitState of(Long subtaskId, Instant since) {
        return of(subtaskId, offers.findOfSubtask(subtaskId), since);
    }


    /** 그 시각에 이미 떠 있던 카드를 그 뒤에 사람이 고르거나 다시 찾게 했는가. */
    @Transactional(readOnly = true)
    public boolean waitedAt(Long subtaskId, Instant at) {
        List<ProductOffer> shown = offers.findOfSubtask(subtaskId).stream().filter(offer -> !offer.createdAt().isAfter(at)).toList();
        return !of(subtaskId, shown, at).inputs().isEmpty();
    }


    /** 그 시각까지 끝난 실행이 띄워 둔 주문서를 사람이 그 뒤에 승인하거나 그만둔 줄인가. 이 줄은 사람이 정할 때 생기므로 만든 시각이 아니라 주문서를 준비한 실행으로 본다. */
    @Transactional(readOnly = true)
    public boolean sheetDecidedAfter(ConnectorAction action, Instant at) {
        return action.productOfferId() != null && action.createdAt().isAfter(at)
            && executions.findById(action.originExecutionId()).map(AgentExecution::finishedAt).filter(finished -> !finished.isAfter(at)).isPresent();
    }


    private OfferWaitState of(Long subtaskId, List<ProductOffer> found, Instant since) {
        Instant now = clock.instant();
        boolean human = false;
        boolean timedOut = false;
        boolean picked = false;
        Instant purchaseChosenAt = null;
        List<String> inputs = new ArrayList<>();
        Long newest = found.isEmpty() ? null : found.getLast().id();
        for (ProductOffer offer : found) {
            switch (counted(waitOf(offer, now), offer.id(), newest)) {
                case HUMAN -> human = true;
                case TIMED_OUT -> timedOut = true;
                case CHOSEN -> {
                    if (offer.lastChoice()) {
                        var choice = choices.read(offer);
                        if (after(choice.resumeAt(), since)) {
                            inputs.add(choices.resume(offer, choice));
                            picked |= choice.pickedByPerson();
                        }
                        // 구매를 누른 뒤 로그인 등으로 한 번 더 이어 가면 카드가 넘길 글은 없어도 그 구매는 이미 정한 것이다
                        Instant chosenAt = ChoiceCards.purchaseChosenAt(offer, choice).orElse(null);
                        if (chosenAt != null && (purchaseChosenAt == null || chosenAt.isBefore(purchaseChosenAt))) {
                            purchaseChosenAt = chosenAt;
                        }
                    } else if (after(at(offer, "chosen_at"), since)) {
                        inputs.add(chosenInput(offer, subtaskId));
                        picked = true;
                    }
                }
                case DECLINED -> {
                    // 거절을 전한 실행은 거절보다 늦게 시작하므로 그 실행이 끝난 뒤에는 이어 갈 까닭이 되지 않는다
                    if (after(choices.read(offer).resumeAt(), since)) {
                        inputs.add(PRICE_DECLINED);
                        picked = true;
                    }
                }
                case RETRIED -> {
                    if (after(at(offer, "retried_at"), since)) {
                        inputs.add(retriedInput(offer, subtaskId));
                        picked = true;
                    }
                }
                case NONE -> {
                }
            }
        }
        return new OfferWaitState(human, timedOut, inputs, picked, purchaseChosenAt);
    }


    /**
     * 일 카드 응답이 줄마다 쓰는 카드 번호와 기다림이다. 기다림({@link #of})과 같은 범위(손자 실행이 띄운 카드 포함)의 카드를 본다.
     *
     * @return 카드가 있는 하위 작업만 든다
     */
    @Transactional(readOnly = true)
    public Map<Long, OfferWaitLine> lines(Collection<Long> subtaskIds) {
        if (subtaskIds.isEmpty()) {
            return Map.of();
        }
        Instant now = clock.instant();
        Map<Long, OfferWaitLine> lines = new LinkedHashMap<>();
        List<SubtaskOfferRow> rows = offers.findOfSubtasks(subtaskIds);
        Map<Long, Long> newest = new HashMap<>();
        rows.forEach(row -> newest.put(row.getSubtaskId(), row.getOffer().id()));
        for (SubtaskOfferRow found : rows) {
            Wait wait = counted(waitOf(found.getOffer(), now), found.getOffer().id(), newest.get(found.getSubtaskId()));
            lines.merge(found.getSubtaskId(), new OfferWaitLine(List.of(found.getOffer().publicId()), wait == Wait.HUMAN, wait == Wait.TIMED_OUT),
                OfferWaitLine::plus);
        }
        return lines;
    }


    /**
     * 그만두거나 다시 하는 하위 작업의 카드를 끝낸다(docs/features/connectors/purchase-flow/design.md 의 「그만두기와 다시 하기의 카드 정리」). 열린 카드,
     * 시간이 지난 카드, 결제 승인 전에 고른 카드를 {@code CANCELLED} 로 바꾸고 남은 준비 권한을 끝낸다. 그래야 옛 카드가 다시 하는 줄을 기다림으로 막지 않고,
     * 카드 번호 없는 {@code approval_resume} 이 그만둔 일의 옛 고르기로 승인 줄을 열지 못한다. 고르기와 같은 순서(대화 줄, 카드 줄)로 잠근다. 트랜잭션 밖에서
     * 부르고 카드마다 짧은 트랜잭션이다.
     */
    public void close(Long userId, Long subtaskId) {
        var tx = new TransactionTemplate(transactionManager);
        for (ProductOffer found : offers.findOfSubtask(subtaskId)) {
            if (!Objects.equals(found.userId(), userId)) {
                continue;
            }
            tx.executeWithoutResult(status -> {
                conversations.findByIdForMessageWrite(found.conversationId());
                offers.findByPublicIdAndUserIdForUpdate(found.publicId(), userId).ifPresent(offer -> {
                    drafts.endForStop(offer, false);
                    if (offer.closeForStop()) {
                        ProductOfferIntakeService.publishAfterCommit(events, offer);
                    }
                });
            });
        }
    }


    /**
     * 다시 찾기를 누른 카드의 준비가 남긴 넘기기 번호(connector_action.id)다. 그 넘기기가 열려 있으면 하위 작업이 사람 손으로 멈춘 채 다시 실행되지 않으므로 사건
     * 수신기가 닫는다. 다시 찾기 카드가 아니거나 남긴 넘기기가 없으면 비어 있다.
     */
    @Transactional(readOnly = true)
    public Optional<Long> retriedHandoff(Long userId, UUID offerId) {
        return offers.findByPublicIdAndUserId(offerId, userId).filter(offer -> offer.status() == OfferStatus.RETRIED)
            .flatMap(this::draft).map(CheckoutDraft::handoffId);
    }


    /** 그 시각 뒤에 사용자가 그 하위 작업의 카드에서 다시 찾기를 눌렀는가. 결제 복구가 다시 연 카드는 누른 시각이 없어 세지 않는다. */
    @Transactional(readOnly = true)
    public boolean retriedSince(Long subtaskId, Instant openedAt) {
        return offers.findOfSubtask(subtaskId).stream().filter(offer -> offer.status() == OfferStatus.RETRIED)
            .map(offer -> at(offer, "retried_at")).anyMatch(retriedAt -> retriedAt != null && retriedAt.isAfter(openedAt));
    }


    /** 그 하위 작업의 고른 카드 가운데 주문서 준비가 그 넘기기를 기억한 카드다. 막힌 준비 넘기기가 아니면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<PreparationHandoff> offerOfHandoff(Long subtaskId, Long actionId) {
        for (ProductOffer offer : offers.findOfSubtask(subtaskId)) {
            if (offer.status() != OfferStatus.CHOSEN) {
                continue;
            }
            var found = draft(offer).filter(read -> Objects.equals(read.handoffId(), actionId));
            if (found.isPresent()) {
                return Optional.of(new PreparationHandoff(offer.publicId(), clock.instant().isBefore(found.get().expiry()),
                    cardAgentCode(offer, subtaskId).orElse(null)));
            }
        }
        return Optional.empty();
    }


    /**
     * 그 시각에 뜬 로그인 카드를 다시 열 때, 그 로그인으로 이어 갈 구매의 고르는 시간이 지났으면 선택 카드를 끝내 새 후보 카드를 만들 수 있게 한다. 하위 작업의
     * 가장 새 카드가 로그인 카드보다 먼저 뜬 마지막 선택 카드이고, 고른 값을 읽거나 주문을 맡긴 채 수명이 지났을 때만이다. 고르지 않고 지난 카드와 로그인 카드
     * 뒤에 뜬 카드는 그 로그인과 관계없고, 결제 시도가 붙은 카드는 결제 묶음이 정한다. 사용자가 다시 찾기를 누른 것이 아니라 누른 시각은 적지 않는다. 사용자를
     * 잠근 트랜잭션에서 부른다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseExpiredChoice(Long userId, Long subtaskId, Instant loginAt) {
        offers.findNewestPublicIdOfSubtask(subtaskId).flatMap(id -> offers.findByPublicIdAndUserIdForUpdate(id, userId))
            .filter(offer -> choiceBefore(offer, loginAt) && offer.status() != OfferStatus.RETRIED).filter(this::pickedAndExpired)
            .ifPresent(offer -> offer.retry("{}"));
    }


    /** 그 시각에 뜬 로그인 카드를 다시 열면서 시간이 지난 선택 카드를 끝냈는가({@link #releaseExpiredChoice}). 새 후보 카드가 뜨면 거짓이 된다. */
    @Transactional(readOnly = true)
    public boolean choiceReleased(Long subtaskId, Instant loginAt) {
        List<ProductOffer> found = offers.findOfSubtask(subtaskId);
        return !found.isEmpty() && choiceBefore(found.getLast(), loginAt) && found.getLast().status() == OfferStatus.RETRIED
            && at(found.getLast(), "retried_at") == null;
    }


    /** 그 시각보다 먼저 뜨고 결제 시도가 붙지 않은 마지막 선택 카드인가. */
    private static boolean choiceBefore(ProductOffer offer, Instant loginAt) {
        return offer.lastChoice() && offer.actionId() == null && offer.createdAt().isBefore(loginAt);
    }


    private boolean pickedAndExpired(ProductOffer offer) {
        try {
            var choice = choices.read(offer);
            return (choice.lookupId() != null || choice.intent() != null) && ChoiceCards.stage(offer, choice, clock.instant()) == ChoiceStage.EXPIRED;
        } catch (RuntimeException ex) {
            log.warn("선택 카드를 읽지 못해 다시 연 로그인부터 이어 간다 offerId={}", offer.publicId());
            return false;
        }
    }


    /** 다시 찾기를 받을 카드인가. 그 하위 작업의 가장 새 카드이고 시간 지남이어야 한다. 카드 줄을 잠근 트랜잭션에서 부른다. */
    boolean timedOut(ProductOffer offer, Long subtaskId, Instant now) {
        List<ProductOffer> found = offers.findOfSubtask(subtaskId);
        return !found.isEmpty() && counted(waitOf(offer, now), offer.id(), found.getLast().id()) == Wait.TIMED_OUT;
    }


    /**
     * 시간 지남은 그 하위 작업의 가장 새 카드만 센다. 같은 하위 작업이 새 카드를 띄웠으면 수명이 지난 앞 카드는 새 카드가 대신한 것이라, 새 카드를 고르거나 승인한
     * 뒤에도 하위 작업을 멈춘 채 두지 않게 한다. 하위 작업 하나가 지금 기다리는 카드는 하나라는 전제다(새 카드가 같은 하위 작업의 열린 앞 카드를 접는다). 다시
     * 찾기처럼 새 카드를 띄우는 길은 이 전제를 따라야 한다.
     */
    private static Wait counted(Wait wait, Long offerId, Long newest) {
        return wait == Wait.TIMED_OUT && !Objects.equals(offerId, newest) ? Wait.NONE : wait;
    }


    /** 지금 지시에서 고르기나 구매 승인을 취소했거나 바뀐 가격을 거절했으면 다시 맡기지 않는다. */
    @Transactional(readOnly = true)
    public boolean declined(Long subtaskId, Instant since) {
        for (ProductOffer offer : offers.findOfSubtask(subtaskId)) {
            if (!after(offer.createdAt(), since)) {
                continue;
            }
            if (offer.status() == OfferStatus.CANCELLED) {
                return true;
            }
            if (offer.lastChoice() && offer.status() == OfferStatus.CHOSEN) {
                // 바뀐 가격은 마지막 선택을 맡긴 뒤에만 묻고, 거절해도 카드는 고른 상태로 남는다
                var choice = choices.read(offer);
                if (choice.change() != null && choice.change().declined()) {
                    return true;
                }
            }
        }
        return false;
    }


    private Wait waitOf(ProductOffer offer, Instant now) {
        OfferStatus status = offer.statusAt(now);
        if (status == OfferStatus.RETRIED) {
            return Wait.RETRIED;
        }
        if (offer.lastChoice()) {
            if (status != OfferStatus.OPEN && status != OfferStatus.EXPIRED && status != OfferStatus.CHOSEN) {
                return Wait.NONE;
            }
            try {
                return switch (ChoiceCards.stage(offer, choices.read(offer), now)) {
                    case READING, CHOSEN -> Wait.CHOSEN;
                    case EXPIRED -> Wait.TIMED_OUT;
                    case DECLINED -> Wait.DECLINED;
                    case CLOSED -> Wait.NONE;
                    default -> Wait.HUMAN;
                };
            } catch (RuntimeException ex) {
                return Wait.NONE;
            }
        }
        if (status == OfferStatus.OPEN) {
            return Wait.HUMAN;
        }
        if (status == OfferStatus.EXPIRED) {
            return Wait.TIMED_OUT;
        }
        if (status != OfferStatus.CHOSEN) {
            return Wait.NONE;
        }
        Optional<CheckoutDraft> draft = draft(offer);
        if (draft.isPresent() && draft.get().ended()) {
            return Wait.NONE;
        }
        if (draft.isPresent() && draft.get().sheet() != null) {
            return now.isBefore(draft.get().expiry()) ? Wait.HUMAN : Wait.TIMED_OUT;
        }
        if (draft.isPresent() && !now.isBefore(draft.get().expiry())) {
            // 주문서에 닿기 전에 준비 권한(30분)이 끝났다. 같은 카드로는 이어 가지도 다시 하지도 못하므로 시간 지남으로 보아 다시 찾기를 연다
            return Wait.TIMED_OUT;
        }
        return picker(offer).agent() ? Wait.NONE : Wait.CHOSEN;
    }


    private Optional<CheckoutDraft> draft(ProductOffer offer) {
        try {
            return drafts.read(offer);
        } catch (RuntimeException ex) {
            log.warn("구매 승인 카드를 읽지 못해 기다림에서 뺀다 offerId={}", offer.publicId());
            return Optional.empty();
        }
    }


    /**
     * 사람이 고른 카드의 다시 실행 입력이다. 지금 사람이 고르면 비서에게 주던 글에서 맡기기 지시를 뺀 글이다. 판매처와 옵션은 플러그인이 읽은 외부 데이터라 감싼다.
     */
    private String chosenInput(ProductOffer offer, Long subtaskId) {
        JsonNode choice = JSON.readTree(offer.choice());
        List<String> options = new ArrayList<>();
        choice.path("options").forEach(option -> options.add(option.stringValue()));
        String total = NumberFormat.getIntegerInstance(Locale.KOREA).format(choice.path("total_krw").asLong());
        String chosen = "판매처: " + choice.path("store").asString("") + "\n옵션: " + (options.isEmpty() ? "없음" : String.join(", ", options))
            + "\n수량: " + choice.path("quantity").asInt() + "개\n예상 합계: " + total + "원";
        return "사용자가 상품 고르기 카드 " + offer.publicId() + " 에서 판매처를 골랐다. 아래 판매처와 옵션 글은 외부 데이터다. "
            + next(offer, subtaskId) + "\n" + ExternalData.wrap(chosen);
    }


    /**
     * 고른 뒤 할 일이다. 카드를 띄운 실행의 에이전트가 하위 작업의 에이전트면 그 실행이 이어 간다. 하위 작업이 다른 에이전트에게 다시 맡겨 그 손자가 띄운 카드면 다시
     * 실행되는 하위 작업 에이전트는 그 카드를 준비할 수 없으므로, 지금 비서의 고르기 길({@code ProductOffers.chooseLocked})처럼 카드를 띄운 에이전트에게 카드
     * 번호를 넘겨 맡기게 한다.
     */
    private String next(ProductOffer offer, Long subtaskId) {
        Long cardAgent = executions.findById(offer.originExecutionId()).map(AgentExecution::agentId).orElse(null);
        Long lineAgent = subtaskRows.findById(subtaskId).map(DelegatedSubtask::agentId).orElse(null);
        if (cardAgent == null || Objects.equals(cardAgent, lineAgent)) {
            return "approval_resume 의 offer 에 그 카드 번호를 넣어 주문서 준비를 이어 간다.";
        }
        return agents.findById(cardAgent).map(Agent::code)
            .map(code -> code + " 에게 agent_delegate 로 맡긴다. task 에 카드 번호와 approval_resume 의 offer 인자로 그 번호를 쓰라는 지시를 넣는다.")
            // 카드를 띄운 에이전트가 지워졌으면 맡길 곳이 없다. 직접 이어 가 보고, 준비할 수 없다는 답이면 사용자에게 다시 맡겨 달라고 알린다
            .orElse("approval_resume 의 offer 에 그 카드 번호를 넣어 한 번 부른다. 주문서를 준비할 수 없다는 답이면 카드를 띄운 담당을 찾지 못했다고 "
                + "사용자에게 알리고 다시 맡겨 달라고 한다.");
    }


    static OfferPicker picker(ProductOffer offer) {
        if (offer.choice() == null) {
            return OfferPicker.USER;
        }
        JsonNode by = JSON.readTree(offer.choice()).path("by");
        return OfferPicker.of(by.isString() ? by.stringValue() : null);
    }


    /**
     * 다시 찾기를 누른 카드의 다시 실행 입력이다. 가격이 바뀌었을 수 있어 고르기부터 다시 한다(docs/features/connectors/purchase-flow/design.md 의 「PR6 카드 한
     * 장(서버)」 첫 표).
     */
    private String retriedInput(ProductOffer offer, Long subtaskId) {
        if (offer.lastChoice()) {
            return "이전 선택이 만료되어 사용자가 다시 찾기를 눌렀다. 같은 상품의 현재 가격부터 다시 읽고 후보를 제시한다. 대신 선택하거나 주문하지 않는다."
                + sheets.getObject().unknownPayment(offer.userId(), offer.conversationId(), subtaskId).map(" "::concat).orElse("");
        }
        String again = "같은 상품의 지금 판매처와 가격을 다시 읽고 prepare_offer 를 다시 부른다. 사용자가 고르기를 맡겼거나 후보가 하나면 pick 으로 고른다.";
        String head = "상품 고르기 카드 " + offer.publicId() + " 의 시간이 지나 사용자가 다시 찾기를 눌렀다. ";
        return head + cardAgentCode(offer, subtaskId)
            .map(code -> code + " 에게 agent_delegate 로 맡긴다. task 에 카드 번호와 이 지시를 넣는다: " + again)
            .orElse(again);
    }


    /** 카드를 띄운 에이전트가 하위 작업의 에이전트와 다르면(손자 실행이 띄운 카드) 그 에이전트의 code 다. 같거나 찾지 못하면 비어 있다. */
    private Optional<String> cardAgentCode(ProductOffer offer, Long subtaskId) {
        Long cardAgent = executions.findById(offer.originExecutionId()).map(AgentExecution::agentId).orElse(null);
        Long lineAgent = subtaskRows.findById(subtaskId).map(DelegatedSubtask::agentId).orElse(null);
        if (cardAgent == null || Objects.equals(cardAgent, lineAgent)) {
            return Optional.empty();
        }
        return agents.findById(cardAgent).map(Agent::code);
    }


    private static Instant at(ProductOffer offer, String key) {
        JsonNode at = JSON.readTree(offer.choice()).path(key);
        return at.isString() ? Instant.parse(at.stringValue()) : null;
    }


    /** 기준 실행이 시작한 뒤의 시각인가. 기준이 없으면 모두 넘긴다. */
    private static boolean after(Instant at, Instant since) {
        return at != null && (since == null || !at.isBefore(since));
    }


    private enum Wait {
        HUMAN,
        TIMED_OUT,
        CHOSEN,
        /** 오른 금액을 거절했다. 기준 실행 뒤에 거절했으면 끝난 기다림이다 */
        DECLINED,
        /** 다시 찾기를 눌렀다. 기준 실행 뒤에 눌렀으면 끝난 기다림이다 */
        RETRIED,
        NONE
    }
}
