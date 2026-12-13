package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.financial.application.PurchaseOrigins;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.ConnectorActionKey;
import com.bifos.assistant.connector.approval.application.port.ProductOfferIntake;
import com.bifos.assistant.connector.connection.application.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionGuard;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 모델의 상품 고르기 카드 도구 호출을 카드 줄로 바꾼다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」).
 *
 * <p>대시보드 준비 경로로 그 도구를 한 번 부르고 결과의 모양을 본 뒤 봉인해 남긴다. 판매처 정보는 플러그인 결과만 쓰고 지어내지 않는다.
 * 사람이 없는 실행은 판정이 이 길로 보내지 않고, 살펴보기 트리는 여기서 막는다. 같은 호출의 다시 오기는 같은 카드로 답한다. 같은 대화의 수명 안
 * 열린 카드 가운데 같은 하위 작업(하위 작업이 아니면 하위 작업이 아닌 실행)의 카드는 이 저장과 같은 트랜잭션에서 접는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ProductOfferIntakeService implements ProductOfferIntake {
    /** 카드를 누를 수 있는 시간(스펙 DECISION21). */
    static final Duration OFFER_LIFE = Duration.ofMinutes(30);
    /**
     * 카드를 띄운 답이다. Hermes 는 막힌 호출의 글을 오류처럼 모델에게 주므로, 오류가 아니라는 것을 판정 표시로 먼저 밝힌다. 표시는 공통
     * 실행 지침이 설명한 승인 대기 표시와 같다.
     */
    static final String OFFER_SHOWN_MESSAGE = "[승인 대기] 오류가 아니다. 상품 고르기 카드를 대화에 띄웠다. 아직 주문서를 열지 않았다. "
        + "사용자에게 카드에서 옵션과 수량을 고르고 살 판매처의 단추를 눌러 달라고 짧게 알린다. 같은 요청을 다시 부르지 않는다.";
    static final ToolFailureText OFFER_UNAVAILABLE_MESSAGE = ToolFailureText.alternative(
        "상품 고르기 카드를 만들지 못했다. 카드를 띄우지 않았고 주문서도 열지 않았다.",
        "같은 인자로 다시 부르지 말고, 비교한 판매처와 가격을 글로 알린 뒤 사용자가 원하면 다시 요청해 달라고 알린다");
    static final ToolFailureText NO_CONVERSATION_MESSAGE = ToolFailureText.askUser(
        "이 실행은 대화가 없어 상품 고르기 카드를 띄울 곳이 없다. 같은 요청을 다시 부르지 않는다.");
    static final ToolFailureText CHECK_TREE_MESSAGE = ToolFailureText.askUser(
        "먼저 살펴보기에서는 상품 고르기 카드를 띄우지 않는다. 찾은 내용만 알린다.");
    static final ToolFailureText NOT_READY_MESSAGE = ToolFailureText.askUser(
        "연결이 준비되지 않아 상품 고르기 카드를 만들지 못했다. 사용자에게 외부 서비스 연결 화면에서 그 서비스의 연결 확인을 눌러 달라고 안내한다.");
    /** 담당이 고른 값을 쓸 수 없어 카드를 열어 둔 답이다. 카드를 띄운 답 뒤에 붙인다. */
    static final String PICK_UNUSABLE = "고른 값이 카드에 없어 사람이 고르게 카드를 열어 두었다.";
    /** 그 판매처의 플러그인이 최종 결제 승인을 쓰지 못해 담당의 고르기를 버린 답이다. */
    static final String PICK_FINAL_UNSUPPORTED = "이 판매처는 최종 결제 승인을 쓸 수 없어 사람이 고르게 카드를 열어 두었다.";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final PurchaseOrigins origins;
    private final ProductOfferRepository offers;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final CheckoutDrafts drafts;
    private final ConversationRepository conversations;
    private final HermesConnectorClient hermes;
    private final TextCipher cipher;
    private final ProactiveCheckGuard checks;
    private final ConnectorExecutionGuard guard;
    private final ApplicationEventPublisher events;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    @Override
    public Optional<ConnectorPolicyAnswer> intercept(Optional<ConnectorManifest> manifest, String confirmedTool, ConnectorBinding binding,
        AgentExecution origin, OfferCall call) {
        if (manifest.isEmpty() || confirmedTool == null || !confirmedTool.equals(offerTool(manifest.get()))) {
            return Optional.empty();
        }
        return Optional.of(new ConnectorPolicyAnswer(false, create(manifest.get(), binding, origin, call), null));
    }


    /** 선언의 카드 도구 이름이다. 보호 선언을 읽지 못하거나 카드 도구가 사람이 연 대화 전용 READ 도구가 아니면 null 이다. */
    private String offerTool(ConnectorManifest manifest) {
        JsonNode declared = manifest.executionGuard();
        if (declared == null || !declared.isObject() || !declared.path("offer_tool").isString()) {
            return null;
        }
        try {
            // 읽기가 offer_tool 의 위험도와 사람이 연 대화 전용을 함께 본다.
            return guard.read(manifest).checkout() ? declared.path("offer_tool").stringValue() : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }


    private String create(ConnectorManifest manifest, ConnectorBinding binding, AgentExecution origin, OfferCall call) {
        if (checks.checkOf(origin).isPresent()) {
            return CHECK_TREE_MESSAGE.text();
        }
        if (origin.conversationId() == null) {
            return NO_CONVERSATION_MESSAGE.text();
        }
        if (!origins.allows(origin.userId(), origin.id(), origin.conversationId())) {
            return OFFER_UNAVAILABLE_MESSAGE.text();
        }
        String key = ConnectorActionKey.of(call.profileName(), call.rootSessionId(), call.sessionId(), call.toolCallId()).value();
        var repeated = offers.findByDedupeKey(key);
        if (repeated.isPresent()) {
            return answerFor(repeated.get(), OfferPicks.read(call.argsJson()));
        }
        // 카드 원문에는 지난 구매가가 있어 평문으로 저장하지 않는다. 준비 HTTP 전에 거절한다.
        if (!cipher.enabled()) {
            return OFFER_UNAVAILABLE_MESSAGE.text();
        }
        var connection = binding.connection();
        if (binding.status() != BindingStatus.READY || !binding.desiredEnabled() || binding.restartRequired()
            || connection.status() != ConnectionStatus.READY
            || ConnectorToolPolicies.find(manifest, offerTool(manifest)).isEmpty()) {
            return NOT_READY_MESSAGE.text();
        }
        // pick 은 Control Plane 만 읽는다. 대시보드와 플러그인에는 넘기지 않는다
        var pick = OfferPicks.read(call.argsJson());
        var prepared = hermes.prepareOffer(call.profileName(), connection.connectorId(), call.hermesTool(),
            OfferPicks.withoutPick(call.argsJson()));
        if (!prepared.ok()) {
            return failure(prepared.detail() == null ? null : prepared.detail().code());
        }
        if (!OfferSnapshot.valid(prepared.result())) {
            log.warn("상품 고르기 카드 원문의 모양이 달라 카드를 만들지 않았다 connector={}", connection.connectorId());
            return OFFER_UNAVAILABLE_MESSAGE.text();
        }
        String snapshot = JSON.writeValueAsString(prepared.result());
        Long conversationId = origin.conversationId();
        var tx = new TransactionTemplate(transactionManager);
        try {
            return tx.execute(status -> {
                // 고르기도 대화 줄을 먼저 잠근다. 열린 카드의 빈 자리 잠금을 대화 줄보다 먼저 잡으면 생성이 겹칠 때 교착이 난다.
                conversations.findByIdForMessageWrite(conversationId);
                if (!origins.allows(origin.userId(), origin.id(), conversationId)) {
                    return OFFER_UNAVAILABLE_MESSAGE.text();
                }
                var raced = offers.findByDedupeKey(key);
                if (raced.isPresent()) {
                    return answerFor(raced.get(), pick);
                }
                Instant now = clock.instant();
                // 같은 하위 작업(하위 작업이 아니면 하위 작업이 아닌 실행)의 카드만 접는다. 같은 대화의 다른 일이 띄운 카드를 접으면 그 일이 끝나지 못한다
                // (docs/features/connectors/purchase-flow/design.md 의 「접기 범위」)
                for (var previous : offers.lockOpenOfConversation(conversationId, origin.userId(), OfferStatus.OPEN)) {
                    if (Objects.equals(subtaskExecutions.findSubtaskId(previous.originExecutionId()), origin.subtaskId())) {
                        previous.foldIfOpen(now);
                    }
                }
                var offer = offers.saveAndFlush(ProductOffer.open(origin.userId(), conversationId, origin.id(),
                    connection.connectorId(), binding.id(), key, now.plus(OFFER_LIFE)));
                var sealed = cipher.seal(offer.userId(), ProductOffers.aad(offer), snapshot)
                    .filter(found -> found.keyId() != null && found.content() != null)
                    .orElseThrow(() -> new IllegalStateException("product offer encryption unavailable"));
                offer.seal(sealed.content(), sealed.keyId());
                String answer = applyPick(offer, prepared.result(), pick, now);
                publishAfterCommit(events, offer);
                return answer;
            });
        } catch (RuntimeException ex) {
            log.warn("상품 고르기 카드를 저장하지 못했다 kind={}", ex.getClass().getSimpleName());
            return OFFER_UNAVAILABLE_MESSAGE.text();
        }
    }


    /**
     * 담당의 {@code pick} 을 같은 트랜잭션에서 카드에 적용한다(docs/features/connectors/purchase-flow/design.md 의 「담당이 고를 때」). 최종 결제 승인을 쓸
     * 수 없는 카드면 담당이 고른 값이 사람의 판매처 승인으로 기록되지 않게 버리고 카드를 열어 둔다. 고른 값을 계산할 수 없어도 열어 둔다.
     */
    private String applyPick(ProductOffer offer, JsonNode snapshot, OfferPicks.Read pick, Instant now) {
        return switch (pick) {
            case OfferPicks.Absent absent -> OFFER_SHOWN_MESSAGE;
            case OfferPicks.Invalid invalid -> OFFER_SHOWN_MESSAGE + " " + PICK_UNUSABLE;
            case OfferPicks.Pick chosen -> {
                if (!drafts.supports(offer)) {
                    yield OFFER_SHOWN_MESSAGE + " " + PICK_FINAL_UNSUPPORTED;
                }
                String written = OfferPicks.choice(snapshot, chosen, now);
                if (written == null) {
                    yield OFFER_SHOWN_MESSAGE + " " + PICK_UNUSABLE;
                }
                offer.choose(written);
                yield picked(offer);
            }
        };
    }


    /** 같은 호출이 다시 오면 그 카드의 지금 답을 준다. 담당이 고른 카드면 고른 답이다. */
    private static String answerFor(ProductOffer offer, OfferPicks.Read pick) {
        if (offer.status() == OfferStatus.CHOSEN && SubtaskOfferWaits.picker(offer).agent()) {
            return picked(offer);
        }
        return pick instanceof OfferPicks.Pick ? OFFER_SHOWN_MESSAGE + " " + PICK_UNUSABLE : OFFER_SHOWN_MESSAGE;
    }


    private static String picked(ProductOffer offer) {
        return "[승인 대기] 오류가 아니다. 상품 고르기 카드 " + offer.publicId() + " 를 골랐다. 아직 주문서를 열지 않았고 결제는 사용자 화면의 최종 승인을 "
            + "기다린다. approval_resume 의 offer 에 그 번호를 넣어 주문서 준비를 이어 간다.";
    }


    /** 플러그인이 선언한 코드로 거절했으면 그 코드를 밝힌다. 무엇을 할지는 플러그인 스킬의 그 코드 안내가 정한다. */
    private static String failure(String code) {
        if (code == null) {
            return OFFER_UNAVAILABLE_MESSAGE.text();
        }
        return ToolFailureText.alternative("상품 고르기 카드를 만들지 못했다. 오류 코드: " + code + ". 카드를 띄우지 않았고 주문서도 열지 않았다. "
            + "같은 인자로 다시 부르지 않는다.",
            "플러그인 스킬에 이 오류 코드의 안내가 있으면 그대로 따르고, 없으면 만들지 못한 까닭으로 오류 코드를 사용자에게 알린다").text();
    }


    /** 화면이 대화의 카드 목록을 다시 읽게 승인 사건을 낸다. 사건에는 카드 번호만 담는다. */
    static void publishAfterCommit(ApplicationEventPublisher events, ProductOffer offer) {
        Runnable publish = () -> {
            try {
                events.publishEvent(new ConnectorActionChanged(offer.conversationId(), offer.publicId()));
            } catch (RuntimeException ex) {
                log.warn("상품 고르기 카드가 바뀐 것을 알리지 못했다 offerId={}", offer.publicId());
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            publish.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                publish.run();
            }
        });
    }
}
