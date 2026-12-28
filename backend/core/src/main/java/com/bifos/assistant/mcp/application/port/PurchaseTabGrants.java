package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.domain.BrowserKey;
import java.util.List;
import java.util.Optional;

/**
 * 승인한 주문서 채우기가 비서를 기다리는 동안 그 탭의 화면 조작을 카드 없이 돌리는 구매 탭 허락을 묻는 길이다
 * (docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」). 구현은 커넥터가 갖고 mcp 는 커넥터를 import 하지 않는다.
 * 허락은 저장하지 않는다. 판정마다 승인 줄을 읽는다.
 */
public interface PurchaseTabGrants {

    /**
     * 그 대화와 하위 작업에서 비서를 기다리는 승인 줄이 그 탭을 넘겼고 수명 안이며 사람에게 넘긴 카드가 열려 있지 않으면 허락이다.
     *
     * @param scope 호출한 실행의 대화와 하위 작업. 대화 밖 실행이면 허락이 없다
     */
    Optional<Grant> find(BrowserKey browserKey, BrowserTabScope scope, String tabId);


    /**
     * 허락이 지키는 조건이다. 서비스 이름을 모른다.
     *
     * @param productUrl 승인한 상품 주소
     * @param optionLabels 승인한 옵션 값 글
     * @param quantity 승인한 수량
     * @param checkoutPages 허락을 두지 않을 주문서 주소의 앞부분
     * @param avoidLabels 허락 안에서도 누르지 않을 단추 이름 낱말
     */
    record Grant(String productUrl, List<String> optionLabels, int quantity, List<String> checkoutPages, List<String> avoidLabels,
        boolean preparation, boolean writable, String document) {

        public Grant(String productUrl, List<String> optionLabels, int quantity, List<String> checkoutPages, List<String> avoidLabels) {
            this(productUrl, optionLabels, quantity, checkoutPages, avoidLabels, false, true, null);
        }


        public Grant {
            optionLabels = List.copyOf(optionLabels);
            checkoutPages = List.copyOf(checkoutPages);
            avoidLabels = List.copyOf(avoidLabels);
        }
    }
}
