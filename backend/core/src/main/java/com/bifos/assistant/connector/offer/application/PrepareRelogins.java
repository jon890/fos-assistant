package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.connector.action.application.SavedLoginAlerts;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.financial.domain.PurchasePaymentEvidence;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 승인 전 주문서 준비가 상품 탭을 로그인 화면에 두고 멈췄을 때 사람에게 넘기기 전에 저장한 로그인으로 해 본다(docs/features/browser/in-chat-login/design.md
 * 의 「로그인이 필요할 때의 순서」). 시도 자체는 {@link BrowserRelogin} 이 하고, 여기서는 그 결과를 로그인 카드로 넘긴다. CDP 를 부르므로
 * 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class PrepareRelogins {

    private final BrowserRelogin relogin;
    private final BrowserLogins logins;
    private final SavedLoginAlerts alerts;


    /**
     * 시작 단계의 결과가 로그인 화면에서 멈춘 것이면 그 탭으로 저장한 로그인을 해 본다. 그 밖의 결과면 해 보지 않는다. 던지지
     * 않는다.
     *
     * @param started 준비의 시작 단계였는가. 상품 탭을 읽는 단계의 멈춤은 로그인 카드가 아니다
     * @param result 준비 도구의 결과. 호출이 실패했으면 null 이다
     */
    Relogin attempt(CurrentUser user, AgentExecution caller, boolean started, JsonNode result) {
        String tab = started ? loginTab(result) : null;
        if (tab == null) {
            return Relogin.skipped("");
        }
        return relogin.attempt(BrowserTurnKeys.browser(caller), tab, caller.id());
    }


    /**
     * 막은 꺼내기면 주인에게 알리고, 저장한 로그인이 마치지 못하고 남긴 로그인 탭(인증번호 단계 등)이 있으면 그 로그인 카드가 이어받게 한다. 사이트가 로그인을
     * 막았으면 남은 탭이 없어도 카드에 막힘을 남긴다. 막은 꺼내기는 탭이 없어도 알린다. 카드가 없으면 남은 탭을 닫는다. 던지지 않는다.
     *
     * @param card 방금 적은 열린 로그인 카드. 남은 탭이나 사이트의 막힘이 있을 때만 읽는다
     */
    void handOver(BrowserKey browserKey, Supplier<Optional<ConnectorAction>> card, Relogin result) {
        alerts.blocked(browserKey.userId(), result);
        if (result.tab() == null && !result.siteBlocked()) {
            return;
        }
        try {
            Optional<ConnectorAction> found = card.get();
            if (found.isPresent()) {
                logins.adopt(found.get().publicId(), browserKey, result);
                return;
            }
        } catch (RuntimeException ex) {
            log.warn("checkout relogin hand over failed kind={}", ex.getClass().getSimpleName());
        }
        discard(browserKey, result);
    }


    /** 카드가 이어받지 않는 로그인 탭을 닫는다. 던지지 않는다. */
    void discard(BrowserKey browserKey, Relogin result) {
        relogin.discard(browserKey, result);
    }


    /** 결과가 로그인 화면에서 멈춘 모양이면 그 탭이다. 아니면 null 이다. */
    private static String loginTab(JsonNode result) {
        if (result == null || !"login".equals(CheckoutSheetReader.text(result, "need"))) {
            return null;
        }
        String tab = CheckoutSheetReader.text(result, "tab");
        return PurchasePaymentEvidence.token(tab, 128) ? tab : null;
    }

}
