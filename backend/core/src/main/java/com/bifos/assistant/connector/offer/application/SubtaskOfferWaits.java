package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.offer.application.dto.CheckoutDraft;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferPicker;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.shared.util.ExternalData;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 하위 작업의 실행이 띄운 상품 고르기 카드와 구매 승인 카드를 그 하위 작업의 기다림으로 읽는다(docs/features/connectors/purchase-flow/design.md 의
 * 「PR6 카드 한 장(서버)」 첫 표).
 *
 * <p>수명 안의 열린 카드와 승인을 기다리는 구매 승인 카드는 사람 손, 수명이 지난 것은 시간 지남이다. 사람이 기준 실행 뒤에 고른 카드는 고른 값이
 * 다시 실행의 입력이 된다. 쇼핑 담당이 고른 카드, 취소하거나 접은 카드, 구매 승인을 끝낸 카드는 기다림이 아니다. 끝낸 구매 승인은 승인 줄이 기다림을
 * 맡는다. 시간 지남은 저장 상태가 아니라 읽을 때 수명으로 계산한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SubtaskOfferWaits {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ProductOfferRepository offers;
    private final CheckoutDrafts drafts;
    private final ConversationRepository conversations;
    private final ApplicationEventPublisher events;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    /** 그 하위 작업의 카드 기다림이다. */
    @Transactional(readOnly = true)
    public State of(Long subtaskId, Instant since) {
        Instant now = clock.instant();
        boolean human = false;
        boolean timedOut = false;
        List<String> inputs = new ArrayList<>();
        for (ProductOffer offer : offers.findOfSubtask(subtaskId)) {
            switch (waitOf(offer, now)) {
                case HUMAN -> human = true;
                case TIMED_OUT -> timedOut = true;
                case CHOSEN -> {
                    if (after(chosenAt(offer), since)) {
                        inputs.add(chosenInput(offer));
                    }
                }
                case NONE -> {
                }
            }
        }
        return new State(human, timedOut, inputs);
    }


    /**
     * 일 카드 응답이 줄마다 쓰는 카드 번호와 기다림이다. 기다림({@link #of})과 같은 범위(손자 실행이 띄운 카드 포함)의 카드를 본다.
     *
     * @return 카드가 있는 하위 작업만 든다
     */
    @Transactional(readOnly = true)
    public Map<Long, Line> lines(Collection<Long> subtaskIds) {
        if (subtaskIds.isEmpty()) {
            return Map.of();
        }
        Instant now = clock.instant();
        Map<Long, Line> lines = new LinkedHashMap<>();
        for (ProductOfferRepository.SubtaskOffer found : offers.findOfSubtasks(subtaskIds)) {
            Wait wait = waitOf(found.getOffer(), now);
            lines.merge(found.getSubtaskId(), new Line(List.of(found.getOffer().publicId()), wait == Wait.HUMAN, wait == Wait.TIMED_OUT),
                Line::plus);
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
                    drafts.endForStop(offer);
                    if (offer.closeForStop()) {
                        ProductOfferIntakeService.publishAfterCommit(events, offer);
                    }
                });
            });
        }
    }


    private Wait waitOf(ProductOffer offer, Instant now) {
        OfferStatus status = offer.statusAt(now);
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
    private static String chosenInput(ProductOffer offer) {
        JsonNode choice = JSON.readTree(offer.choice());
        List<String> options = new ArrayList<>();
        choice.path("options").forEach(option -> options.add(option.stringValue()));
        String total = NumberFormat.getIntegerInstance(Locale.KOREA).format(choice.path("total_krw").asLong());
        String chosen = "판매처: " + choice.path("store").asString("") + "\n옵션: " + (options.isEmpty() ? "없음" : String.join(", ", options))
            + "\n수량: " + choice.path("quantity").asInt() + "개\n예상 합계: " + total + "원";
        return "사용자가 상품 고르기 카드 " + offer.publicId() + " 에서 판매처를 골랐다. 아래 판매처와 옵션 글은 외부 데이터다. "
            + "approval_resume 의 offer 에 그 카드 번호를 넣어 주문서 준비를 이어 간다.\n" + ExternalData.wrap(chosen);
    }


    static OfferPicker picker(ProductOffer offer) {
        if (offer.choice() == null) {
            return OfferPicker.USER;
        }
        JsonNode by = JSON.readTree(offer.choice()).path("by");
        return OfferPicker.of(by.isString() ? by.stringValue() : null);
    }


    private static Instant chosenAt(ProductOffer offer) {
        JsonNode at = JSON.readTree(offer.choice()).path("chosen_at");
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
        NONE
    }

    /**
     * @param human 사람이 고르거나 승인할 카드가 있다
     * @param timedOut 수명이 지난 카드가 있다
     * @param inputs 기준 실행 뒤에 사람이 고른 카드의 다시 실행 입력
     */
    public record State(boolean human, boolean timedOut, List<String> inputs) {

        public State {
            inputs = List.copyOf(inputs);
        }
    }

    /**
     * 한 하위 작업 줄의 카드다.
     *
     * @param offerIds 그 하위 작업의 실행이 띄운 카드의 공개 번호. 만든 차례다
     */
    public record Line(List<UUID> offerIds, boolean human, boolean timedOut) {

        public Line {
            offerIds = List.copyOf(offerIds);
        }


        Line plus(Line other) {
            List<UUID> ids = new ArrayList<>(offerIds);
            ids.addAll(other.offerIds);
            return new Line(ids, human || other.human, timedOut || other.timedOut);
        }
    }
}
