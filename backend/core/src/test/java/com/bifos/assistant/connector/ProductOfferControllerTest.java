package com.bifos.assistant.connector;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import com.bifos.assistant.connector.offer.domain.LastChoice.Selection;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.application.dto.OfferChoice;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalDecision;
import com.bifos.assistant.connector.offer.presentation.ProductOfferController;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.common.OfferView;
import com.bifos.assistant.shared.contract.common.PurchasePointsMode;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

class ProductOfferControllerTest {
    private static final CurrentUser MEMBER = new CurrentUser(7L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final UUID CONVERSATION = UUID.fromString("019a0000-0000-7000-8000-000000000001");
    private static final UUID OFFER = UUID.fromString("019a0000-0000-7000-8000-000000000003");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final OfferView OPEN = new OfferView(OFFER, "OPEN", Instant.parse("2026-12-03T00:30:00Z"), 11L,
        JSON.readTree("{\"v\":1,\"title\":\"두유\"}"), null, null, null, null);

    private final ProductOffers offers = mock(ProductOffers.class);
    private final ConversationAccess conversations = mock(ConversationAccess.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProductOfferController(offers, conversations, currentUser))
        .setControllerAdvice(new GlobalExceptionHandler())
        // 대화 영역 경로는 대화 계약, 나머지 경로는 플러그인 연결 계약과 대조한다.
        .alwaysExpect(ConnectorsContract.matches())
        .build();


    @Test
    @DisplayName("미리 읽기와 마지막 선택은 구성을 전달하고 인상 확인은 개정과 수락 여부만 전달한다")
    void passesChoiceAndConfirmation() throws Exception {
        var selection = new Selection("cup", List.of("red"), 1, 0, null);
        when(offers.preview(MEMBER, OFFER, 1, selection)).thenReturn(OPEN);
        when(offers.commitChoice(MEMBER, OFFER, 3, selection, ChoiceIntent.PREPARE)).thenReturn(OPEN);
        when(offers.confirmPrice(MEMBER, OFFER, 5, false)).thenReturn(OPEN);
        mvc.perform(post("/api/v1/product-offers/{id}/preview", OFFER).contentType(MediaType.APPLICATION_JSON).content("""
            {"revision":1,"candidateId":"cup","optionIds":["red"],"quantity":1,"pointsKrw":0}
            """)).andExpect(status().isOk()).andExpect(jsonPath("$.offerId").value(OFFER.toString()));
        mvc.perform(post("/api/v1/product-offers/{id}/commit-choice", OFFER).contentType(MediaType.APPLICATION_JSON).content("""
            {"revision":3,"candidateId":"cup","optionIds":["red"],"quantity":1,"pointsKrw":0,"intent":"PREPARE"}
            """)).andExpect(status().isOk()).andExpect(jsonPath("$.offerId").value(OFFER.toString()));
        mvc.perform(post("/api/v1/product-offers/{id}/confirm-price", OFFER).contentType(MediaType.APPLICATION_JSON).content("""
            {"revision":5,"accept":false}
            """)).andExpect(status().isOk()).andExpect(jsonPath("$.offerId").value(OFFER.toString()));
    }


    @Test
    @DisplayName("청구액을 정하거나 수량을 문자열로 보내거나 인상액을 붙이면 선택을 받지 않는다")
    void refusesUntrustedChoiceFields() throws Exception {
        mvc.perform(post("/api/v1/product-offers/{id}/preview", OFFER).contentType(MediaType.APPLICATION_JSON).content("""
            {"revision":1,"candidateId":"cup","optionIds":[],"quantity":"1","pointsKrw":0}
            """)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/product-offers/{id}/commit-choice", OFFER).contentType(MediaType.APPLICATION_JSON).content("""
            {"revision":3,"candidateId":"cup","optionIds":[],"quantity":1,"pointsKrw":0,"intent":"BUY","chargeKrw":0}
            """)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/product-offers/{id}/confirm-price", OFFER).contentType(MediaType.APPLICATION_JSON).content("""
            {"revision":5,"accept":true,"amount":0}
            """)).andExpect(status().isBadRequest());
        verifyNoInteractions(offers);
    }


    @BeforeEach
    void setUp() {
        when(currentUser.require()).thenReturn(MEMBER);
    }


    @Test
    @DisplayName("대화의 카드 목록은 공개 식별자를 대화 번호로 바꿔 읽고 카드 칸을 낸다")
    void listsCardsOfOwnConversation() throws Exception {
        when(conversations.requireOwnId(MEMBER, CONVERSATION)).thenReturn(42L);
        when(offers.list(MEMBER, 42L)).thenReturn(List.of(OPEN));

        mvc.perform(get("/api/v1/chat/conversations/{id}/product-offers", CONVERSATION))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].offerId").value(OFFER.toString()))
            .andExpect(jsonPath("$[0].status").value("OPEN"))
            .andExpect(jsonPath("$[0].expiresAt").exists())
            .andExpect(jsonPath("$[0].rootExecutionId").value(11))
            .andExpect(jsonPath("$[0].snapshot.title").value("두유"))
            .andExpect(jsonPath("$[0].purchaseApproval").doesNotHaveJsonPath())
            .andExpect(jsonPath("$[0].choice").hasJsonPath())
            .andExpect(jsonPath("$[0].choice").isEmpty())
            .andExpect(jsonPath("$[0].actionId").isEmpty());
    }


    @Test
    @DisplayName("고르기는 판매처 번호와 옵션, 수량만 넘기고 서비스의 거절 코드를 그대로 낸다")
    void choosePassesChoiceAndMapsRefusal() throws Exception {
        when(offers.choose(eq(MEMBER), eq(OFFER), eq(new OfferChoice(0, Map.of("맛", "담백"), 2))))
            .thenThrow(new ApiException(ErrorCode.PRODUCT_OFFER_NOT_OPEN, "product offer not open"));

        mvc.perform(post("/api/v1/product-offers/{id}/choose", OFFER).contentType(MediaType.APPLICATION_JSON)
            .content("{\"seller\":0,\"options\":{\"맛\":\"담백\"},\"quantity\":2}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("PRODUCT_OFFER_NOT_OPEN"));
    }


    @Test
    @DisplayName("읽을 수 없는 고르기 본문은 서비스를 부르지 않고 입력 오류다")
    void unreadableChoiceIsValidationError() throws Exception {
        mvc.perform(post("/api/v1/product-offers/{id}/choose", OFFER).contentType(MediaType.APPLICATION_JSON)
            .content("{\"seller\":\"첫째\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(offers, never()).choose(any(), any(), any());
    }


    @Test
    @DisplayName("취소는 카드를 취소한 상태로 돌려준다")
    void cancelReturnsCancelledCard() throws Exception {
        when(offers.cancel(MEMBER, OFFER)).thenReturn(new OfferView(OFFER, "CANCELLED", OPEN.expiresAt(), 11L, OPEN.snapshot(), null,
            null, null, null));
        mvc.perform(post("/api/v1/product-offers/{id}/cancel", OFFER))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED"));
    }


    @Test
    @DisplayName("최종 승인은 카드 개정과 선택만 받고 결제 금액 입력은 거절한다")
    void approvesWithRevisionAndChoicesOnly() throws Exception {
        var approval = new PurchaseApprovalDecision(3, PurchaseApprovalDecision.Decision.APPROVE, PurchasePointsMode.ALL, null);
        when(offers.decidePurchase(MEMBER, OFFER, approval)).thenReturn(OPEN);
        var url = "/api/v1/product-offers/{id}/purchase-approval";
        mvc.perform(post(url, OFFER).contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"revision":3,"decision":"APPROVE","pointsMode":"ALL","cardId":null}
                """))
            .andExpect(status().isOk());
        mvc.perform(post(url, OFFER).contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"revision":3,"decision":"APPROVE","pointsMode":"ALL","chargeKrw":0}
                """))
            .andExpect(status().isBadRequest());
        verify(offers).decidePurchase(MEMBER, OFFER, approval);
    }
}
