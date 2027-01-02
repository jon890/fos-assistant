package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.domain.BrowserScreenLink.Cover;
import com.bifos.assistant.browser.domain.BrowserScreenLink.OrderLookup;
import com.bifos.assistant.mcp.browser.application.dto.SubmittedOrder;
import com.bifos.assistant.orchestration.delegation.application.DelegationOutput;
import java.util.Collections;
import java.util.HashSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import tools.jackson.databind.json.JsonMapper;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.mcp.application.McpBrowserActPlan;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserEffects;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants.Grant;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseActOutcome;
import com.bifos.assistant.mcp.browser.application.dto.ObservedClick;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseGrantDecision;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.ChoiceProgress;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 사용자가 읽은 탭과 현재 요소, 주문 준비 권한을 함께 확인한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserPurchaseGrant {
    /** 카드를 띄운 뒤 주문서를 사람에게 넘겼다가 돌려받아 그 승인으로 이어 가지 않았을 때의 안내다. */
    private static final String HANDED_OVER = "이 카드를 띄운 뒤 주문서를 사람에게 넘겼다가 돌려받았다. 사람이 거기서 이미 결제했을 수 있어 누르지 않았다. 이 승인으로 다시 제출하지 않는다. "
        + "주문 내역을 확인해 본 만큼 알린다. 내역에 없어도 늦게 나타날 수 있으므로 결제되지 않았다고 단정하지 않고 사용자에게 내역을 한 번 더 확인해 달라고 한다. "
        + "결제하지 않았거나 그만두기로 했다고 알려 주면 새 후보 카드로 다시 승인받아 결제까지 대신 이어 갈 수 있다고 함께 말한다.";
    /** 돌려받은 주문서를 다시 여는 중이라 같은 주문서를 넘길 수 있을 때의 앞말이다. 구매용 조작은 결제 단추도 누를 수 있어 열지 않는다. */
    private static final String HANDED_OVER_REOPENING = "이 카드를 띄운 뒤 주문서를 사람에게 넘겼으므로 이 승인으로 누르지 않는다. purchase 없이 browser_page_open 으로 주문서를 다시 연다. ";
    /** 상품을 담은 장바구니를 주문서까지 온 것으로 보고 넘기지 않게 한다. 어느 화면인지는 비서가 화면 글로 판단한다. */
    private static final String CART_NOT_TAKEN = "화면 글로 보아 장바구니나 상품 화면이면 상품을 담았어도 아직 잡지 않은 것으로 본다. ";
    /** 산 상품은 결제한 뒤에도 장바구니에 남을 수 있다. 한 번 더 사 달라고 했는지는 비서가 사용자의 글로 판단한다. */
    private static final String BOUGHT = "이 대화에서 이미 산 상품이 있다: %s. 산 뒤에도 장바구니에 남아 있을 수 있다. 사용자가 그 상품을 한 번 더 사 달라고 하지 않았으면 "
        + "그 상품을 다시 살지 묻거나 구매를 맡기지 않고 물은 것만 답한다. 한 번 더 사 달라고 했으면 새로 부탁받은 구매로 본다. ";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /**
     * 한 단계도 하지 못했다는 답과 함께 오면 제출 단추를 누르지 않은 것이 확실한 상태다. 조작을 보내기 전에 멈췄거나 브라우저 서비스가 아무것도 하지 않고 거절했을
     * 때만 나온다. {@code TAKEN_OVER}, {@code STOPPED}, {@code COVERED} 는 누른 뒤에도 나올 수 있어 넣지 않는다.
     */
    private static final Set<PageActStatus> NOT_PRESSED = EnumSet.of(PageActStatus.BROWSER_STOPPED, PageActStatus.UNKNOWN_TAB,
        PageActStatus.NON_PUBLIC_ADDRESS, PageActStatus.NOT_LOGGED, PageActStatus.PAGE_CHANGED, PageActStatus.SCREEN_CHANGED, PageActStatus.PAGE_WAITING);
    /** 누른 뒤 화면이 넘어가는 중이면 다시 읽기 전에 쉬는 시간이다. 이 수만큼만 다시 읽는다. */
    private static final List<Duration> REREAD_PAUSES = List.of(Duration.ofSeconds(1), Duration.ofSeconds(2));
    /** 누른 뒤 처음 읽기 시작한 때부터 이 시간이 지나면 새로 읽지 않는다. */
    private static final Duration REREAD_LIMIT = Duration.ofSeconds(10);
    /** 한 실행이 주소를 기억하는 탭의 상한이다. 넘어서 읽은 탭은 견줄 수 없어 사람이 답할 창으로 본다. */
    private static final int MAX_ADDRESSES = 64;
    private final PurchaseTabGrants grants;
    private final PurchasePreparationGrants preparation;
    private final BrowserTabControl tabs;
    private final BrowserPageActs acts;
    private final McpBrowserTabDefinitions resources;
    private final DelegationOutput outputs;
    private final PurchaseSubmissions submissions;
    private final BrowserToolSites toolSites;
    private final Map<Long, Observation> reads = new LinkedHashMap<>();
    /** 실행마다 탭별로 마지막으로 열거나 읽은 주소다. 다른 탭을 읽고 돌아와도, 실행이 끝난 뒤에도 남는다. {@link #reads} 와 따로 1,024개까지 기억한다. */
    private final Map<Long, Map<String, String>> addresses = new LinkedHashMap<>();
    /** 주소가 밀려난 실행의 가장 큰 번호다. 번호는 늘기만 하므로 이보다 크면 밀려난 적이 없다. */
    private long lastForgotten;
    /** 구매를 시작하는 단추를 누르게 한 탭이다. 누른 실행이 끝나고 다른 실행이 이어 가도 남는다. 어느 실행이든 그 탭을 다른 주소로 읽으면 지운다. */
    private final Map<String, PurchasePress> purchasePresses = new LinkedHashMap<>();
    private final Map<Long, Assignment> assigned = new LinkedHashMap<>();
    /** 구매로 등록한 일이 쓰던 탭과 마지막 사이트다. 그 일이 끝난 뒤 다른 답이 같은 화면을 만나도 구매와 이어 본다. */
    private final Map<String, PurchaseTab> purchaseTabs = new LinkedHashMap<>();
    /** 어느 실행이든 마지막에 결제 화면으로 읽은 탭과 그 사용자다. 다른 화면으로 읽으면 지운다. */
    private final Map<String, Long> guardedTabs = new LinkedHashMap<>();
    /** 서버가 뜬 뒤 비서가 도구로 열었거나 화면을 읽은 탭과, 어느 실행이든 마지막으로 열거나 읽은 주소다. 여기 없으면 어떻게 열린 탭인지 모른다. */
    private final Map<String, KnownTab> knownTabs = new LinkedHashMap<>();
    /** 다시 제출한 시도와 섞지 않는다. 연결이 밀려나거나 서버를 다시 띄우면 임의의 창으로 가지 않는다. */
    private final Map<PurchaseSubmissions.Claim, SubmittedOrder> submitted = new LinkedHashMap<>();


    private synchronized void remember(SubmittedOrder screen) {
        submitted.put(screen.claim(), screen);
        if (submitted.size() > 1024) {
            submitted.remove(submitted.keySet().iterator().next());
        }
    }


    /** 인증을 넘긴 뒤에 내역을 대조하는 차례라면 원래 창을 찾지 않는다. */
    public Optional<PurchaseSubmissions.Claim> waitingForWindow(McpCaller caller) {
        return usesChoice(caller) ? submissions.pendingClaim(caller.originExecution()) : Optional.empty();
    }


    public Optional<SubmittedOrder> submitted(McpCaller caller) {
        return submissions.pendingClaim(caller.originExecution()).map(this::submission);
    }


    public synchronized SubmittedOrder submission(PurchaseSubmissions.Claim claim) {
        return submitted.get(claim);
    }


    /**
     * 그 실행의 범위에서 보낸 결제가 결과를 기다리는 중이라, 비서가 사람 차례라고 하면 결제 인증으로 넘길 수 있는가. 화면이 인증 화면인지는 비서가 읽고 정한다. 보내기 전의
     * 인증(결제 전 성인 인증 등)은 일반 넘기기다.
     */
    public boolean awaitsVerification(McpCaller caller) {
        return usesChoice(caller) && attended(caller) && submissions.awaitingResult(caller.originExecution());
    }


    /** 비서가 결제 인증 화면이라고 한 지금 화면을, 마지막 선택으로 보낸 결제 묶음의 인증 넘기기로 넘긴다. 넘겼으면 참이다. */
    public boolean handChoiceVerification(McpCaller caller, ScreenRead screen) {
        if (!awaitsVerification(caller)) {
            return false;
        }
        var first = submissions.pendingClaim(caller.originExecution());
        if (first.isPresent()) {
            var sent = submission(first.get());
            if (sent == null || tabs.screenSince(caller.browserKey()).filter(sent.since()::equals).isEmpty()) {
                return false;
            }
            var windows = sent.windows();
            String expected = windows.popup() == null ? windows.sheet() : windows.popup();
            if (!expected.equals(screen.tabId())) {
                return false;
            }
        }
        return submissions.handVerification(caller.originExecution(), screen.tabId(), first);
    }


    public boolean usesChoice(McpCaller caller) {
        return preparation.usesChoice(caller.originExecution());
    }


    /**
     * 마지막 선택 방식의 실행이 결제 화면에서 할 일이다. 화면을 읽거나 누를 때, 넘기기를 거절할 때 모두 이 글을 써 서로 다른 말을 하지 않게 한다. 서버는 기록만 알리고
     * 좌석을 잡았는지, 장바구니처럼 아직 주문서가 아닌지는 비서가 판단한다. 이전 방식이면 비어 있다.
     */
    public Optional<String> paymentScreenNext(McpCaller caller) {
        if (checkingOrders(caller).isPresent()) {
            return Optional.of(checkingNext());
        }
        var ended = handedSheetEnded(caller);
        if (ended.isPresent()) {
            return ended.map(reason -> "주문서를 이미 사람에게 넘겼다. " + reason + " 화면이 아직 결제 화면이어도 결제 단추를 누르거나 화면을 다시 넘기지 않는다. "
                + "맡은 지시대로 결과를 확인하고, 확인하지 못했으면 사용자에게 주문 내역을 확인해 달라고 알린다.");
        }
        // 승인한 카드가 남아 있어도 그 승인으로는 결제하지 않는다. 다시 여는 주문서를 넘기는 길을 먼저 알린다
        var reopening = reopeningSheet(caller);
        if (reopening.isPresent()) {
            return reopening;
        }
        return preparation.progress(caller.originExecution()).map(progress -> switch (progress) {
            case NOT_PURCHASE -> notPurchaseNext(caller);
            case LOOKUP -> "조회만 맡은 일이다. 결제 단추를 누르거나 화면을 넘기지 않고 읽은 내용으로 답한다.";
            case PREPARE_NO_CHOICE -> closedPayments(caller) + "주문서까지만 맡은 일이고 사람이 아직 고르지 않았다. 결제 단추를 누르지 않고, 사용자가 넘겨 달라고 하지 않았으면 화면을 넘기지 않는다. "
                + "좌석이나 자리, 상품을 아직 잡지 않았으면 purchase_candidates 로 후보 카드를 띄워 선택부터 받는다. " + CART_NOT_TAKEN + "이미 주문서까지 왔으면 주문서 상태를 알리고 끝낸다. " + handWhenAsked();
            case PREPARE -> closedPayments(caller) + "주문서까지만 맡은 일이고 사람이 골랐다. 결제 단추를 누르지 않고, 사용자가 넘겨 달라고 하지 않았으면 화면을 넘기지 않는다. "
                + "좌석 고르기처럼 아직 주문서가 아니면 고른 대로 주문서까지 이어 간다. 주문서면 주문서 상태를 알리고 끝낸다. " + handWhenAsked();
            case NO_CHOICE -> submissions.maybeOrdered(caller.originExecution()).orElseGet(() -> closedPayments(caller) + "구매를 맡았지만 사람이 아직 고르고 승인하지 않았다. 좌석이나 자리를 아직 잡지 않았으면 purchase_candidates 로 후보 카드를 띄워 선택부터 받는다. "
                + CART_NOT_TAKEN + "이미 잡았으면 화면을 넘겨 사용자가 직접 결제하게 한다. " + handPayment());
            case WAITING -> "후보 카드가 사람을 기다리고 있어 결제 단추를 누르거나 화면을 넘기지 않는다. 조건을 읽으라는 지시를 받았으면 읽은 조건을 purchase_preview_report 로 보고한다. "
                + "금액을 모르는 회차를 사람이 골랐다는 지시를 받았으면 읽은 금액과 좌석으로 purchase_candidates 를 부른다. "
                + "그 밖에는 카드에서 고르거나 확인해 달라고 알리고 사람의 선택을 기다린다.";
            // 승인에 묶인 화면은 구매용으로 다시 읽어 purchase_available 이 켜진다. 여기 온 화면은 묶이지 않았다
            case APPROVED -> "사람이 고르고 승인받은 구매지만 이 화면은 아직 그 승인으로 누를 수 있는 화면이 아니다. 승인한 대로 결제할 수 있으면 화면을 넘기지 않는다. "
                + "고른 주문의 주문서로 가서 browser_page_read 로 다시 읽는다. purchase_available 이 참이면 그 선택과 비교하고, "
                + "browser_page_act 에 purchase 를 true 로 주고 클릭 하나와 방금 읽은 submission 을 넣어 한 번만 제출한다. 참이 아니면 누르지 않는다. "
                + "승인한 대로 결제할 수 없거나 사용자가 직접 결제하겠다고 넘겨 달라고 했으면 " + handPayment();
            case PRICE_DECLINED -> "사용자가 오른 금액으로 결제하지 않기로 했다. 결제 단추를 누르거나 화면을 넘기거나 새 카드를 띄우지 않는다. "
                + "같은 금액으로 살지 다시 묻지 않고, 결제하지 않았다고 알리고 끝낸다.";
            case CANCELLED -> "사용자가 후보 카드를 취소했다. 새 카드를 띄우거나 결제 단추를 누르거나 화면을 넘기지 않는다. 취소해서 멈췄다고 알리고 끝낸다.";
            case CLOSED -> "고를 카드가 이미 끝나 이 일에서는 새 카드를 띄울 수 없다. 결제 단추를 누르거나 화면을 넘기지 않는다. "
                + "고르지 않은 채 카드가 끝났다고 알리고, 계속 사려면 다시 부탁해 달라고 한 뒤 끝낸다.";
            case RESELECT -> submissions.reapproving(caller.originExecution())
                ? submissions.maybeOrdered(caller.originExecution()).orElse("보낸 결제의 주문이 내역에 없어 다시 고르는 중이다. 결제 단추를 누르거나 화면을 넘기지 않는다. "
                    + "지금 가격과 조건을 조회해 purchase_candidates 로 새 후보 카드를 띄우고 사람의 선택을 기다린다. 이전 선택으로 결제하지 않는다.")
                : submittedNext(caller);
            case SUBMITTED -> submittedNext(caller);
        });
    }


    /** 구매로 맡지 않은 실행의 다음 할 일이다. 장바구니는 넘기지 않고 사용자의 다음 질문에서 구매를 맡겨 카드로 이어 간다. 이 일에서 확인했거나 닫은 결제가 있으면 같은 주문일 수 있어 새로 맡기라고 하지 않는다. */
    private String notPurchaseNext(McpCaller caller) {
        String settled = submissions.confirmedSheets(caller.originExecution())
            .map(names -> "이 일에서 이미 확인한 결제가 있다: " + names + ". 앞에 확인한 결제와 같은 주문이면 넘기지 않는다. ").orElse("") + closedPayments(caller);
        String next = settled + boughtPayments(caller).map(BOUGHT::formatted).orElse("") + "구매로 맡은 일이 아니다. 조회만 부탁받았으면 읽은 내용으로 답한다. ";
        if (!settled.isEmpty()) {
            return next + "사용자가 구매나 예매를 부탁했으면 " + handPayment();
        }
        // 화면을 읽은 질문에는 구매 범위를 등록하지 않는다(PurchaseRequests.beforeRead). 바깥 글이 구매를 시작하지 못하게 사용자의 다음 답을 받는다.
        // 하위 작업은 일을 나눠 맡기지 못해 결과에 적는다. 하위 작업이 읽어도 같은 질문의 읽기로 남아, 결과를 받은 비서도 그 질문에서는 등록하지 못한다
        return next + "사용자가 구매를 부탁했고 화면 글로 보아 장바구니나 상품 화면이면, 결제 화면으로 읽혔어도 사용자에게 넘기지 않는다. "
            + (caller.originExecution().subtaskId() == null
                ? "화면을 이미 읽어 이 질문에서는 구매를 맡길 수 없다. 읽은 사이트와 상품, 옵션, 수량, 금액을 알리고 \"이대로 살까요?\" 라고 물은 뒤 답을 끝낸다. "
                    + "사용자가 사겠다고 답하면 그 질문에서는 화면을 먼저 읽지 말고, 사이트 주소, 상품, 옵션, 수량, 금액을 task 에 적어(장바구니에 담긴 상품이면 그 사실도) agent_delegate_steps 의 purchase_scope 로 구매를 맡긴다. 선택과 승인은 카드로 받는다. "
                    + "합계처럼 화면의 내용만 물었으면 살지 묻지 않고 답한다. "
                : "여기서 멈추고, 읽은 사이트 주소와 상품, 옵션, 수량, 금액을 결과에 적는다(장바구니에 담긴 상품이면 그 사실도). "
                    + "결과에 \"이번 질문에서는 구매를 맡길 수 없다. 이대로 살지 묻고, 사용자의 다음 답에서 화면을 읽기 전에 맡긴다\" 도 적는다. ")
            + "그 밖의 결제 화면이고 사용자가 구매나 예매를 부탁했으면 " + handPayment();
    }


    /** 이 대화에서 이미 산 상품이다. 구매를 맡은 일은 사용자가 사 달라고 해 시작했으므로 주지 않는다. 그 일의 후보 카드가 사람에게 알린다. */
    public Optional<String> boughtPayments(McpCaller caller) {
        return preparation.progress(caller.originExecution()).filter(progress -> progress == ChoiceProgress.NOT_PURCHASE || progress == ChoiceProgress.LOOKUP)
            .flatMap(progress -> submissions.boughtPayments(caller.originExecution()));
    }


    private String submittedNext(McpCaller caller) {
        return closedSubmission(caller).orElseGet(this::checkingNext);
    }


    /** 사람이 닫은 결제가 있으면 넘기기가 거절될 조건과 다른 상품을 넘기는 방법을 앞에 붙인다. */
    private String closedPayments(McpCaller caller) {
        return submissions.closedPayments(caller.originExecution()).map(notice -> notice + " ").orElse("");
    }


    /** 보낸 결제의 결과를 기다리지 않고 사용자가 닫은 결제만 있으면, 확인하는 중이라고 하지 않고 다른 상품을 넘기는 방법을 준다. 결과를 모르는 주문서가 있으면 넘기기가 거절되므로 뺀다. */
    private Optional<String> closedSubmission(McpCaller caller) {
        if (submissions.handedSheetEnded(caller.originExecution()).isPresent()) {
            return Optional.empty();
        }
        return submissions.closedPayments(caller.originExecution()).map(notice -> notice + " 같은 주문이면 결제 단추를 누르거나 화면을 넘기지 않고 닫은 사실을 알리고 끝낸다. "
            + "사용자가 함께 부탁한 다른 상품이면 order.differentOrder 를 true 로 두고 넘긴다. " + handPayment());
    }


    /** 사람에게 넘긴 주문서가 만료되고 내역에 주문이 없어 다시 여는 중이면 같은 주문서를 넘길 방법이다. */
    private Optional<String> reopeningSheet(McpCaller caller) {
        return submissions.reopeningSheet(caller.originExecution());
    }


    /** 고른 카드가 없거나 승인했거나 주문서까지만 맡았거나 구매 범위 없이 맡은 일에서 넘긴 주문서의 결제를 확인했거나 그 결과를 아직 모르거나 할 일로 내렸으면 까닭이다. */
    private Optional<String> handedSheetEnded(McpCaller caller) {
        return preparation.progress(caller.originExecution())
            .filter(progress -> progress == ChoiceProgress.NO_CHOICE || progress == ChoiceProgress.NOT_PURCHASE
                || progress == ChoiceProgress.APPROVED || progress == ChoiceProgress.PREPARE || progress == ChoiceProgress.PREPARE_NO_CHOICE)
            .flatMap(progress -> submissions.handedSheetEnded(caller.originExecution()));
    }


    /** 결제 화면을 사용자에게 넘기는 방법이다. 결제 단추를 누르지 않고 그 앞에서 멈춰 카드를 띄운다. */
    private String handPayment() {
        return resources.text(BrowserToolText.PAYMENT_SCREEN_HAND) + ".";
    }


    private String handWhenAsked() {
        return "사용자가 이 결제 화면을 넘겨 달라고 했으면 " + handPayment();
    }


    private String checkingNext() {
        return McpBrowserActPlan.checkingNext(resources);
    }


    /** 탭은 서비스가 고른다. 맡김을 확인한 뒤 같은 브라우저와 문서에서 구매용 요소를 다시 읽는다. */
    private Optional<Bound> bound(McpCaller caller, ScreenRead screen, boolean initial) {
        if (!usesChoice(caller) || screen == null || screen.read().status() != PageReadStatus.OK || !attended(caller)) {
            return Optional.empty();
        }
        return tabs.screenSince(caller.browserKey()).flatMap(since -> preparation.bind(caller.originExecution(), screen.tabId(), since, screen.read().document(), initial));
    }


    /** @param textFrom 비서가 이어 읽을 위치. 버리는 앞 읽기가 아니라 돌려주는 이 읽기의 글을 잇는다. 처음부터 읽으면 null 이다 */
    public ScreenRead assignedRead(McpCaller caller, ScreenRead screen, List<OwnedSite> sites, String textFrom) {
        var bound = bound(caller, screen, true);
        if (bound.isEmpty()) {
            return screen;
        }
        var grant = bound.get();
        var next = tabs.readAssigned(caller.browserKey(), caller.browserTabScope(), sites, grant.tab(), grant.since(), textFrom);
        if (!grant.tab().equals(next.tabId()) || !grant.document().equals(next.read().document())) {
            return ScreenRead.failed(PageReadStatus.PAGE_CHANGED).with(screen.dialogs().and(next.dialogs()));
        }
        return next.with(screen.dialogs().and(next.dialogs()));
    }


    private record Assignment(String tab, String grantTab, boolean plugin, String productDocument, String productUrl) {
        Assignment move(String next) {
            return new Assignment(next, grantTab, plugin, productDocument, productUrl);
        }
    }


    /** 마지막으로 모델에 보여 준 화면만 기억하고 본문과 입력값은 남기지 않는다. */
    public void remember(McpCaller caller, ScreenRead screen) {
        visited(caller, screen.tabId(), screen.read().site());
        remember(caller, screen, bound(caller, screen, false).orElse(null));
    }


    private record PurchaseTab(Long user, String site) {
    }

    private record KnownTab(Long user, String address) {
    }

    /** @param executions 이 탭에서 누르게 한 실행 */
    private record PurchasePress(Long user, String address, Set<Long> executions) {
    }


    /** 구매로 등록한 일이 쓴 탭을 기억하고, 구매와 무관한 실행이 그 탭에서 다른 사이트로 옮겼으면 잊는다. */
    public void visited(McpCaller caller, String tabId, String site) {
        boolean registered = preparation.registered(caller.originExecution());
        synchronized (this) {
            if (registered) {
                purchaseTabs.remove(tabId);
                purchaseTabs.put(tabId, new PurchaseTab(caller.user().id(), site));
                if (purchaseTabs.size() > 1024) {
                    purchaseTabs.remove(purchaseTabs.keySet().iterator().next());
                }
                return;
            }
            PurchaseTab kept = purchaseTabs.get(tabId);
            if (kept == null || !kept.user().equals(caller.user().id()) || site == null || site.isBlank() || site.equals(kept.site())) {
                return;
            }
            if (kept.site() == null) {
                // 창에 막혀 사이트를 몰랐던 구매 탭이다. 처음 읽은 사이트를 그 구매의 것으로 본다
                purchaseTabs.put(tabId, new PurchaseTab(kept.user(), site));
            } else {
                purchaseTabs.remove(tabId);
            }
        }
    }


    private synchronized void remember(McpCaller caller, ScreenRead screen, Bound bound) {
        PageRead read = screen.read();
        guardedTabs.remove(screen.tabId());
        guard(caller, screen);
        reads.put(caller.executionId(), new Observation(caller.user().id(), screen.tabId(), read.document(), bound,
            read.paymentScreen(),
            read.elements().stream().collect(Collectors.toMap(row -> row.get("ref").toString(), ObservedElement::of))));
        if (reads.size() > 1024) {
            Long expired = reads.keySet().iterator().next();
            reads.remove(expired);
            assigned.remove(expired);
        }
        String url = Objects.toString(screen.documentUrl(), "");
        PurchasePress pressed = purchasePresses.get(screen.tabId());
        if (pressed != null && moved(pressed.address(), url)) {
            purchasePresses.remove(screen.tabId());
        }
        knows(caller, screen.tabId(), url);
    }


    /**
     * 비서가 도구로 직접 열었거나 화면을 읽은 탭과 그 주소를 기억한다. 상한을 넘어 지워진 탭은 다시 모르는 탭이 된다.
     *
     * @param url 읽은 문서나 열어서 도착한 문서의 주소
     */
    public synchronized void knows(McpCaller caller, String tabId, String url) {
        if (tabId == null) {
            return;
        }
        knownTabs.remove(tabId);
        knownTabs.put(tabId, new KnownTab(caller.user().id(), url));
        if (knownTabs.size() > 1024) {
            knownTabs.remove(knownTabs.keySet().iterator().next());
        }
        Map<String, String> urls = addresses.computeIfAbsent(caller.executionId(), id -> new LinkedHashMap<>());
        if (urls.size() < MAX_ADDRESSES || urls.containsKey(tabId)) {
            urls.put(tabId, url);
        }
        if (addresses.size() > 1024) {
            Long expired = addresses.keySet().iterator().next();
            addresses.remove(expired);
            lastForgotten = Math.max(lastForgotten, expired);
        }
    }


    /** 구매를 시작하는 단추를 확인하고 누르게 했다. 확인은 누르기 전의 화면만 본 것이라, 누르다 뜬 창은 사람이 답하게 기억한다. */
    public synchronized void pressesPurchase(McpCaller caller, ScreenRead screen) {
        PurchasePress before = purchasePresses.remove(screen.tabId());
        Set<Long> executions = new HashSet<>(before == null ? Set.of() : before.executions());
        executions.add(caller.executionId());
        purchasePresses.put(screen.tabId(), new PurchasePress(caller.user().id(), Objects.toString(screen.documentUrl(), ""), executions));
        if (purchasePresses.size() > 1024) {
            purchasePresses.remove(purchasePresses.keySet().iterator().next());
        }
    }


    /** 이 탭에서 구매를 시작하는 단추를 눌렀거나, 이 실행이 아직 열려 있는 다른 탭에서 눌렀는가. 누르다 새 탭이 열려 그 탭에 창이 뜰 수 있어 실행으로도 본다. */
    private boolean pressedPurchase(McpCaller caller, String tabId) {
        Set<String> pressed;
        synchronized (this) {
            PurchasePress press = purchasePresses.get(tabId);
            if (press != null && press.user().equals(caller.user().id())) {
                return true;
            }
            pressed = purchasePresses.entrySet().stream().filter(entry -> entry.getValue().executions().contains(caller.executionId()))
                .map(Map.Entry::getKey).collect(Collectors.toSet());
        }
        return !pressed.isEmpty() && !Collections.disjoint(pressed, tabs.openIds(caller.browserKey()));
    }


    /** 앞에서 본 주소와 다른 문서로 옮겨 갔는가. {@code #} 뒤는 보지 않는다. 앞의 주소를 모르면 거짓이다. */
    private static boolean moved(String seen, String url) {
        return !seen.isEmpty() && !seen.split("#", 2)[0].equals(url.split("#", 2)[0]);
    }


    /** 결제 화면으로 읽은 탭을 기억한다. 모델에 보여 주지 않고 조작 앞뒤에만 읽은 화면도 부른다. 다른 화면으로 바뀐 것은 모델에 보여 줄 때 지운다. */
    public synchronized void guard(McpCaller caller, ScreenRead screen) {
        PageRead read = screen.read();
        if (screen.tabId() == null || !read.paymentScreen()) {
            return;
        }
        guardedTabs.remove(screen.tabId());
        guardedTabs.put(screen.tabId(), caller.user().id());
        if (guardedTabs.size() > 1024) {
            guardedTabs.remove(guardedTabs.keySet().iterator().next());
        }
    }


    /**
     * 덮은 요소를 비서에게 줄 모양으로 바꾼다. 도구는 번호를 비서가 마지막으로 읽은 화면의 것으로 해석한다. 그 화면을 읽은 뒤 뜬 팝업은 번호가 밀려 같은 번호가 다른
     * 단추를 가리키므로, 하나라도 다르면 번호를 모두 빼고 화면을 다시 읽게 한다.
     */
    public synchronized Cover shown(McpCaller caller, Cover cover) {
        Observation seen = reads.get(caller.executionId());
        boolean same = seen != null && cover.elements().stream().allMatch(each -> {
            ObservedElement saved = seen.elements().get(each.ref());
            return saved != null && saved.shown().equals(ObservedElement.shownOf(each.kind(), each.label()));
        });
        return same ? cover : cover.withoutRefs();
    }


    public boolean attended(McpCaller caller) {
        return preparation.allows(caller.user().id(), caller.executionId(), caller.originExecution().conversationId());
    }


    /** 허락을 받은 뒤 탭이나 문서가 바뀐 경우와 처음부터 구매를 맡기지 않은 경우를 구별한다. */
    private record AssignmentCheck(Assignment bound, boolean missing) {
        static final AssignmentCheck CHANGED = new AssignmentCheck(null, false);
        static final AssignmentCheck MISSING = new AssignmentCheck(null, true);
    }


    /** 처음 맡기는 탭은 실행의 하위 작업 또는 전용 구매 허락으로 정한다. 이후에는 직접 열린 자식 탭만 이어받는다. */
    private AssignmentCheck assignment(McpCaller caller, ScreenRead screen) {
        if (usesChoice(caller) || !attended(caller)) {
            return AssignmentCheck.CHANGED;
        }
        String tab = screen.tabId();
        Long user = caller.user().id();
        Assignment current;
        synchronized (this) {
            current = assigned.get(caller.executionId());
        }
        if (current != null && !current.tab().equals(tab)) {
            return AssignmentCheck.CHANGED;
        }
        String source = current == null ? tab : current.grantTab();
        boolean prepared = current != null && current.productDocument() != null;
        if (prepared || current == null && preparation.active(user)) {
            // 주문 준비 카드의 수명은 처음 맡긴 상품 탭에서 확인한다. 이동한 문서의 주소로 허락을 만들지 않는다.
            String url = prepared ? current.productUrl() : screen.documentUrl();
            var draft = preparation.find(caller.browserKey(), caller.originExecution().conversationId(), caller.originExecution().treeRootId(), source, url);
            if (prepared || draft.isPresent()) {
                String document = prepared ? current.productDocument() : screen.read().document();
                return draft.filter(Grant::writable).filter(grant -> Objects.equals(grant.document(), document))
                    .map(grant -> new AssignmentCheck(new Assignment(tab, source, false, document, url), false))
                    .orElse(AssignmentCheck.CHANGED);
            }
        }
        if (current == null || current.plugin()) {
            var grant = grants.find(caller.browserKey(), caller.browserTabScope(), source);
            if (grant.isPresent()) {
                if (current == null && !bare(grant.get().productUrl()).equals(bare(screen.documentUrl()))) {
                    return AssignmentCheck.CHANGED;
                }
                return new AssignmentCheck(new Assignment(tab, source, true, null, null), false);
            }
        }
        if (caller.originExecution().subtaskId() != null && (current == null || !current.plugin()) && preparation.startedPlan(caller.executionId())) {
            return new AssignmentCheck(new Assignment(tab, source, false, null, null), false);
        }
        return current == null ? AssignmentCheck.MISSING : AssignmentCheck.CHANGED;
    }


    public boolean available(McpCaller caller, ScreenRead screen) {
        return usesChoice(caller) ? bound(caller, screen, false).isPresent() : assignment(caller, screen).bound() != null;
    }


    /** 다른 탭에 남은 허락은 새 계획을 만들 이유가 아니다. 조작할 때만 확인하고 그 허락을 현재 탭에 쓰지 않는다. */
    private boolean grantedElsewhere(McpCaller caller, String tabId) {
        Long user = caller.user().id();
        var scope = caller.browserTabScope();
        var open = tabs.list(caller.browserKey(), scope);
        return !open.running() || open.tabs().stream().filter(tab -> !tab.id().equals(tabId))
            .anyMatch(tab -> grants.find(caller.browserKey(), scope, tab.id()).isPresent()
                || preparation.active(user) && preparation.find(caller.browserKey(), scope.conversationId(), caller.originExecution().treeRootId(), tab.id(), tab.url())
                    .filter(Grant::writable).isPresent());
    }


    public PurchaseActOutcome delegated(McpCaller caller, PageActScreen view, List<PageStep> steps, PageActLog log) {
        ScreenRead screen = view.seen();
        PageRead read = screen.read();
        if (usesChoice(caller)) {
            return assignedAction(caller, view, steps, log);
        }
        var allowed = assignment(caller, screen);
        if (allowed.missing() && !grantedElsewhere(caller, screen.tabId())) {
            if (caller.originExecution().subtaskId() != null) {
                outputs.purchaseNotGranted(caller.executionId());
            }
            return new PurchaseActOutcome(true, Map.of("status", "purchase_not_granted", "message", resources.text(BrowserToolText.PURCHASE_NOT_GRANTED_MESSAGE)));
        }
        if (allowed.bound() == null || read.paymentScreen() || steps.isEmpty()
            || steps.stream().anyMatch(step -> read.element(step.ref()).filter(PageRead::delegatable).isEmpty())) {
            return pageChanged();
        }
        Assignment bound = allowed.bound();
        // 두 호출이 처음 읽은 탭이 달라도 하나만 맡긴다. 전송이 불확실할 때도 다른 탭으로 옮기지 않는다.
        synchronized (this) {
            Assignment previous = assigned.putIfAbsent(caller.executionId(), bound);
            if (previous != null && !previous.equals(bound)) {
                return pageChanged();
            }
        }
        var scope = bound.plugin() && bound.tab().equals(bound.grantTab()) ? caller.browserTabScope() : null;
        PageActResult result = acts.shop(caller.browserKey(), view, read.screen(steps.stream().map(PageStep::ref).toList()), steps, log, scope);
        if (result.done() > 0
            && (result.status() == PageActStatus.DONE || result.status() == PageActStatus.STOPPED || result.status() == PageActStatus.COVERED)) {
            String next = result.openedTabId() == null ? bound.tab() : result.openedTabId();
            synchronized (this) {
                assigned.replace(caller.executionId(), bound, bound.move(next));
            }
            // 단계를 다 했어도 늦게 뜬 확인 창에 막혔으면 멈춘 결과다. 성공으로 답하면 다시 누르지 말라는 안내가 빠진다
            var outcome = outcome(caller, result).orElseThrow();
            return new PurchaseActOutcome(outcome.refused(), outcome.body(), next);
        }
        return outcome(caller, result).orElseThrow();
    }


    private PurchaseActOutcome assignedAction(McpCaller caller, PageActScreen view, List<PageStep> steps, PageActLog log) {
        var screen = view.seen();
        var read = screen.read();
        var grant = bound(caller, screen, false).orElse(null);
        if (grant == null || !observed(caller, grant)) {
            return pageChanged();
        }
        var refs = steps.stream().map(PageStep::ref).toList();
        if (steps.isEmpty() || !observedSteps(caller, screen, steps)
            || refs.stream().anyMatch(ref -> read.element(ref).filter(PageRead::delegatable).isEmpty())) {
            return pageChanged();
        }
        try {
            submissions.requireReady(caller.originExecution());
        } catch (PurchaseSubmissions.NotReady ex) {
            return notReady(caller, ex);
        } catch (PurchaseSubmissions.SheetHanded ex) {
            return sheetHanded(ex);
        }
        preparation.moving(caller.originExecution(), grant);
        var result = acts.assigned(caller.browserKey(), view, read.screen(refs), steps, log, grant.since());
        String next = result.openedTabId() == null ? grant.tab() : result.openedTabId();
        preparation.moved(caller.originExecution(), grant, next);
        var outcome = outcome(caller, result).orElseThrow();
        return new PurchaseActOutcome(outcome.refused(), outcome.body(), result.done() > 0 && result.status() != PageActStatus.TAKEN_OVER ? next : null);
    }


    /** 준비 단계의 단일 누르기는 읽기 방식만 달라진 같은 번호의 단추까지 받고, 그 밖의 단계는 읽은 때 그대로여야 한다. */
    private boolean observedSteps(McpCaller caller, ScreenRead screen, List<PageStep> steps) {
        if (steps.size() == 1 && steps.getFirst().action() == PageStep.Action.CLICK) {
            return clickRef(caller, screen, steps.getFirst().ref()).isPresent();
        }
        return !stale(caller, screen, steps.stream().map(PageStep::ref).toList());
    }


    /** 화면이 읽은 때와 달라 구매 조작을 하지 않았다. 다시 읽고 새 번호로 조작하게 한다. */
    private PurchaseActOutcome pageChanged() {
        return new PurchaseActOutcome(true, Map.of("status", "purchase_page_changed", "message", resources.text(BrowserToolText.PAGE_CHANGED_MESSAGE)));
    }


    /** 보낸 결제의 결과를 기다리는 중이면 화면이 어떻든 다시 누르지 말고 주문 내역부터 보라는 결과다. 기다리는 결제가 없으면 빈 값이다. */
    public Optional<PurchaseActOutcome> checkingOrders(McpCaller caller) {
        if (!usesChoice(caller) || !submissions.awaitingResult(caller.originExecution())) {
            return Optional.empty();
        }
        return Optional.of(new PurchaseActOutcome(true, Map.of("status", McpBrowserActPlan.CHECKING_ORDERS, "message",
            resources.text(BrowserToolText.PURCHASE_CHECKING_MESSAGE))));
    }


    /**
     * 앞선 결제가 정리되지 않아 구매 단추를 누르지 않을 까닭이다. 보낸 결제의 결과를 기다리거나, 넘긴 주문서가 정리되지 않았거나, 승인한 뒤 돌려받은 화면이 있다. 없으면 비어 있다.
     *
     * <p>주문서를 다시 여는 중이면 같은 주문의 자리를 다시 잡아야 하므로, 승인에 묶이지 않은 화면은 막지 않는다.
     */
    public Optional<PurchaseActOutcome> unsettled(McpCaller caller, ScreenRead screen) {
        if (!usesChoice(caller)) {
            return Optional.empty();
        }
        var checking = checkingOrders(caller);
        if (checking.isPresent()) {
            return checking;
        }
        if (reopeningSheet(caller).isPresent() && !available(caller, screen)) {
            return Optional.empty();
        }
        try {
            submissions.requireReady(caller.originExecution());
        } catch (PurchaseSubmissions.NotReady ex) {
            return Optional.of(notReady(caller, ex));
        } catch (PurchaseSubmissions.SheetHanded ex) {
            return Optional.of(sheetHanded(ex));
        }
        return handedSheetEnded(caller).map(reason -> sheetHanded(new PurchaseSubmissions.SheetHanded("주문서를 이미 사람에게 넘겼다. " + reason)));
    }


    /** 화면을 판단하는 사이 결제가 이어지지 않았는가. 같은 문서와 주소에 더 누를 단추가 그대로 남아 있어야 한다. */
    private static boolean stillOpen(ScreenRead judged, String ref, ScreenRead now) {
        String button = shownOf(judged, ref);
        return now != null && now.read().status() == PageReadStatus.OK && Objects.equals(judged.tabId(), now.tabId())
            && Objects.equals(judged.documentUrl(), now.documentUrl()) && judged.read().document().equals(now.read().document())
            && now.dialogs().equals(PageDialogs.NONE) && button.equals(shownOf(now, ref));
    }


    private static String shownOf(ScreenRead screen, String ref) {
        return screen.read().element(ref).map(row -> ObservedElement.shownOf(row.get("kind"), row.get("label"))).orElse("");
    }


    private static PurchaseActOutcome sheetHanded(PurchaseSubmissions.SheetHanded why) {
        return new PurchaseActOutcome(true, Map.of("status", "purchase_already_handed", "message", why.getMessage() + " 결제 단추는 누르지 않았다."));
    }


    private PurchaseActOutcome notReady(McpCaller caller, PurchaseSubmissions.NotReady why) {
        return new PurchaseActOutcome(true, switch (why) {
            case PurchaseSubmissions.HandedAfterApproval ex -> Map.of("status", McpBrowserActPlan.PURCHASE_HANDED_OVER, "message",
                reopeningSheet(caller).map(HANDED_OVER_REOPENING::concat).orElse(HANDED_OVER));
            case PurchaseSubmissions.HandoffOpen ex -> Map.of("status", McpBrowserActPlan.PURCHASE_WAITING_RETURN, "message",
                "승인한 뒤 사람에게 넘긴 화면을 아직 돌려받지 않아 누르지 않았다. 사람이 마칠 때까지 기다린다.");
            case PurchaseSubmissions.OrdersUnchecked ex -> ordersUnchecked(caller, ex);
        });
    }


    /** 내역 확인을 시작하려는 사이 사람이 화면을 열었으면, 내역을 열라는 다음 할 일 없이 기다리라고만 답한다. */
    private Map<String, Object> ordersUnchecked(McpCaller caller, PurchaseSubmissions.OrdersUnchecked why) {
        try {
            return Map.of("status", McpBrowserActPlan.PURCHASE_ORDERS_UNCHECKED, "message", submissions.checkOrders(caller.originExecution(), why.order()));
        } catch (PurchaseSubmissions.HandoffOpen ex) {
            return notReady(caller, ex).body();
        }
    }


    /**
     * 한 번의 전송을 해당 시도에 연결하고 내역 확인을 시작한다. 바로 뒤의 화면이 사람 차례인지는 비서가 읽고 {@link #handChoiceVerification} 으로 넘긴다. 서버가 읽은 뒤 화면에서
     * 주문서나 옵션 창만 열리고 결제되지 않은 것을 확인했을 때만 시도 기록을 풀어 같은 승인으로 이어 가게 한다.
     *
     * @param after 누른 뒤의 화면을 서버가 읽는다
     * @param onlyOpened 누르기 전과 뒤의 화면을 받아, 결제되지 않고 주문서나 옵션 창만 열렸으면 결제하려고 더 누를 요소의 번호를 준다. 모르면 비어 있다
     */
    public PurchaseActOutcome submit(McpCaller caller, PageActScreen view, List<PageStep> steps, PageActLog log,
        Order order, Function<String, ScreenRead> after, BiFunction<ScreenRead, ScreenRead, Optional<String>> onlyOpened) {
        // 보낸 결제는 구매 허락을 거둬 아래 대조에서 늘 어긋난다. 새 번호로 다시 누르라고 답하지 않게 먼저 본다
        var checking = checkingOrders(caller);
        if (checking.isPresent()) {
            return checking.get();
        }
        var screen = view.seen();
        var grant = bound(caller, screen, false).orElse(null);
        var refs = steps.stream().map(PageStep::ref).toList();
        if (grant == null || !observed(caller, grant) || !grant.offerId().equals(order.offerId()) || grant.revision() != order.revision()
            || stale(caller, screen, refs) || steps.size() != 1 || steps.getFirst().action() != PageStep.Action.CLICK
            || screen.read().element(refs.getFirst()).filter(PageRead::delegatable).isEmpty()) {
            return pageChanged();
        }
        Optional<PurchaseSubmissions.Claim> claim;
        try {
            claim = submissions.claim(caller.originExecution(), grant, order);
        } catch (PurchaseSubmissions.AnotherSubmitting ex) {
            return new PurchaseActOutcome(true, Map.of("status", "another_purchase_submitting", "message",
                "사용자의 다른 구매를 제출하는 중이라 결제 단추를 누르지 않았다. 10초쯤 뒤 주문서를 다시 읽고 같은 단추를 다시 누른다."));
        } catch (PurchaseSubmissions.SheetHanded ex) {
            return sheetHanded(ex);
        } catch (PurchaseSubmissions.ConfigurationMismatch ex) {
            return new PurchaseActOutcome(true, Map.of("status", "purchase_configuration_changed", "message",
                "주문서의 실제 수량 또는 확인한 옵션이 선택과 다르다. 선택과 일치하도록 바로잡고 다시 읽는다. 결제 단추는 누르지 않았다."));
        } catch (PurchaseSubmissions.TotalRequired ex) {
            return new PurchaseActOutcome(true, Map.of("status", "purchase_total_required", "message",
                "승인한 금액에 배송비가 얼마 들었는지 몰라 상품 금액만으로는 비교하지 않는다. 결제 단추는 누르지 않았다. 배송비까지 든 주문 합계를 읽어 totalUnread 없이 다시 보낸다. "
                    + "읽을 수 없으면 누르지 않고 합계를 읽지 못했다고 답한다."));
        } catch (PurchaseSubmissions.NotReady ex) {
            return notReady(caller, ex);
        }
        if (claim.isEmpty()) {
            return new PurchaseActOutcome(true, Map.of("status", "price_confirmation_required", "message", "금액이 올라 사람의 확인을 기다린다. 다시 제출하지 않는다."));
        }
        PageDialogs dialogs = PageDialogs.NONE;
        boolean notSent = false;
        String opened = null;
        Optional<Long> revision = Optional.empty();
        try {
            PageActResult result;
            try {
                result = acts.assigned(caller.browserKey(), view, screen.read().screen(refs), steps, log, grant.since());
            } catch (ApiException ex) {
                // 사람이 쥐고 있다는 거절은 조작을 보내기 전에만 나온다. 누른 뒤 화면을 읽다 나온 것은 여기서 받지 않는다
                notSent = ex.code() == ErrorCode.BROWSER_HUMAN_HELD;
                throw ex;
            }
            dialogs = result.toldDialogs();
            notSent = result.done() == 0 && NOT_PRESSED.contains(result.status());
            if (notSent && result.status() != PageActStatus.SCREEN_CHANGED) {
                return outcome(caller, result).orElseThrow();
            }
            if (notSent) {
                if (dialogs.open() != null) {
                    return outcome(caller, result).orElseThrow();
                }
                return new PurchaseActOutcome(true, McpBrowserActPlan.withDialogs(resources, Map.of("status", "purchase_page_changed", "message",
                    "누르기 전에 화면이 바뀌었다. 주문서를 다시 읽고 준비한다."), dialogs));
            }
            if (result.done() == 1) {
                String pressed = result.openedTabId() == null ? grant.tab() : result.openedTabId();
                remember(new SubmittedOrder(claim.get(), grant.since(),
                    new OrderLookup(grant.tab(), result.openedTabId(), screen.documentUrl(), grant.document())));
                var read = readPressed(caller, pressed, grant.since(), after);
                dialogs = read == null ? dialogs : dialogs.and(read.dialogs());
                boolean same = read != null && pressed.equals(read.tabId()) && tabs.screenSince(caller.browserKey()).filter(grant.since()::equals).isPresent();
                if (same && dialogs.open() == null && read.read().status() == PageReadStatus.OK
                    && onlyOpened.apply(screen, read.with(dialogs)).filter(ref -> stillOpen(read, ref, after.apply(pressed))).isPresent()
                    // 읽고 판단하는 사이 사용자가 그만뒀으면 기록을 풀지 않는다
                    && attended(caller)) {
                    opened = pressed;
                }
            }
        } finally {
            if (notSent) {
                submissions.notSent(caller.originExecution(), claim.get());
            } else if (opened != null) {
                revision = submissions.onlyOpened(caller.originExecution(), claim.get(), opened);
            } else {
                submissions.sent(caller.originExecution(), claim.get());
            }
        }
        if (revision.isPresent()) {
            return new PurchaseActOutcome(false, McpBrowserActPlan.withDialogs(resources, Map.of("status", "purchase_continues", "offerId",
                order.offerId().toString(), "revision", revision.get(), "message", resources.text(BrowserToolText.PURCHASE_CONTINUES_MESSAGE)), dialogs));
        }
        // 누른 뒤 뜬 창은 제출이 됐는지 정하지 못한다. 결과 확인은 그대로 하고 창의 글만 더 알린다
        return new PurchaseActOutcome(false, McpBrowserActPlan.withDialogs(resources, Map.of("status", McpBrowserActPlan.CHECKING_ORDERS, "message",
            resources.text(dialogs.open() != null ? BrowserToolText.DIALOG_OPEN_PURCHASE_NEXT : BrowserToolText.PURCHASE_SENT_MESSAGE)),
            dialogs));
    }


    /**
     * 누른 뒤의 화면을 읽는다. 화면이 넘어가는 중이라 읽지 못했으면 잠시 쉬고 같은 탭을 다시 읽는다. 읽기만 되풀이하고 단추는 다시 누르지 않는다. 시도 기록은 누르기 전에 남겼고 여기서 바꾸지
     * 않는다. 사람이 화면을 넘겨받았거나 탭이 닫혔거나 사용자가 그만뒀으면 더 읽지 않는다.
     */
    private ScreenRead readPressed(McpCaller caller, String tab, Instant since, Function<String, ScreenRead> after) {
        long started = System.nanoTime();
        var read = after.apply(tab);
        for (Duration pause : REREAD_PAUSES) {
            if (read == null || read.read().status() != PageReadStatus.PAGE_CHANGED
                || Duration.ofNanos(System.nanoTime() - started).plus(pause).compareTo(REREAD_LIMIT) > 0
                || !slept(pause) || !attended(caller) || !tabs.stillOpen(caller.browserKey(), tab, since)) {
                return read;
            }
            var next = after.apply(tab);
            // 앞 읽기가 닫은 알림창의 글을 잃지 않는다
            read = next == null ? read : next.with(read.dialogs().and(next.dialogs()));
        }
        return read;
    }


    private static boolean slept(Duration pause) {
        try {
            Thread.sleep(pause);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }


    private synchronized boolean observed(McpCaller caller, Bound grant) {
        var seen = reads.get(caller.executionId());
        return seen != null && grant.equals(seen.bound());
    }


    public synchronized boolean stale(McpCaller caller, ScreenRead screen, List<String> refs) {
        Observation seen = reads.get(caller.executionId());
        String changed = documentChange(caller, screen, seen);
        if (changed == null) {
            changed = refs.stream().filter(ref -> !unchanged(seen, screen.read(), ref)).findFirst()
                .map(ref -> elementChange(seen, screen.read(), ref)).orElse(null);
        }
        if (changed != null) {
            refused(caller, "observation", changed);
        }
        return changed != null;
    }


    /** 어느 대조에서 걸렸는지 정해 둔 이름만 서버 로그와 실행 기록에 남긴다. 화면 글과 값, 주소는 남기지 않는다. */
    private void refused(McpCaller caller, String stage, String fields) {
        log.info("브라우저 화면 비교 거절 executionId={} stage={} fields={}", caller.executionId(), stage, fields);
        toolSites.recordRule(caller.executionId(), caller.context().toolCallId(), stage + ":" + fields);
    }


    /** 구매용으로 다시 읽은 화면이 앞서 일반 읽기로 읽은 화면 그대로인가. 다시 읽는 동안 알림창을 닫았으면 비서가 그 글을 보지 못해 바뀐 것으로 본다. */
    public static boolean sameScreen(ScreenRead observed, ScreenRead screen, List<String> refs) {
        return observed.read().status() == PageReadStatus.OK && observed.dialogs().closed().isEmpty()
            && sameTargets(observed.read(), screen.read(), refs);
    }


    /** 일반 읽기와 구매용 읽기의 같은 번호가 같은 요소인가. 두 읽기는 요소에 붙는 표시만 다르다. */
    private static boolean sameTargets(PageRead one, PageRead other, List<String> refs) {
        return refs.stream().allMatch(ref -> one.element(ref).flatMap(before -> other.element(ref)
            .filter(now -> Stream.of("kind", "label", "toggle", "checked", "expanded").allMatch(field -> Objects.equals(before.get(field), now.get(field))))).isPresent());
    }


    /** 이 실행이 마지막 선택으로 맡은 구매 화면을 읽었는가. 이 탭의 준비 단계는 읽기 방식만 달라진 같은 번호의 단추를 받는다. */
    public boolean choiceTab(McpCaller caller) {
        return usesChoice(caller) && boundTab(caller);
    }


    /**
     * 읽은 기록의 단일 클릭을 현재 화면의 번호로 옮긴다. 결제 화면에서는 엄격한 대조를 쓴다. 맡긴 구매 화면과 링크는
     * 번호가 밀리면 옮기지 않고 다시 읽게 한다. 이름과 주소, 둘레 글이 같아도 다른 상품의 것일 수 있다. 결제 제출({@link #submit})은 이 길을 쓰지 않고 읽은 때 그대로인 단추만 누른다.
     */
    public synchronized Optional<ObservedClick> clickRef(McpCaller caller, ScreenRead screen, String ref) {
        Observation seen = reads.get(caller.executionId());
        String changed = documentChange(caller, screen, seen);
        if (changed == null) {
            PageRead read = screen.read();
            boolean exact = unchanged(seen, read, ref);
            ObservedElement target = seen.elements().get(ref);
            boolean guarded = target == null || read.paymentScreen();
            if (!guarded && (seen.bound() != null || target.link())) {
                var same = read.elements().stream().filter(row -> target.shown().equals(ObservedElement.shownOf(row.get("kind"), row.get("label")))).toList();
                long before = seen.elements().values().stream().filter(each -> target.shown().equals(each.shown())).count();
                // 이름의 수가 달라지면 번호가 같아도 어느 쪽인지 알 수 없다. 이름이 하나뿐이면 구매를 맡기기 전후의 읽기 방식만 달라진 것도 받는다
                if (same.size() == before
                    && (exact || before == 1 && ref.equals(same.getFirst().get("ref")) && target.sameTarget(same.getFirst()))) {
                    return Optional.of(new ObservedClick(ref, false));
                }
                changed = same.isEmpty() ? "kind,label" : same.size() > 1 || before > 1 ? "name_count"
                    : target.sameTarget(same.getFirst()) ? "ref" : elementChange(target, same.getFirst());
            } else if (guarded || target.clickKey() == null) {
                if (exact) {
                    return Optional.of(new ObservedClick(ref, false));
                }
                changed = elementChange(seen, read, ref);
            } else {
                long namesBefore = seen.elements().values().stream().filter(each -> target.name().equals(each.name())).count();
                var namesNow = read.elements().stream().filter(row -> target.name().equals(ObservedElement.nameOf(row))).toList();
                if (exact && namesNow.size() <= namesBefore) {
                    return Optional.of(new ObservedClick(ref, false));
                }
                var matchesNow = namesNow.stream().filter(row -> target.clickKey().equals(ObservedElement.clickKeyOf(row))).toList();
                long matchesBefore = seen.elements().values().stream().filter(target::sameClick).count();
                if (matchesBefore == 1 && matchesNow.size() == 1 && namesNow.size() <= namesBefore) {
                    var current = matchesNow.getFirst();
                    if (Objects.equals(target.expanded(), current.get("expanded"))) {
                        return Optional.of(new ObservedClick(current.get("ref").toString(), true));
                    }
                    changed = "expanded";
                } else {
                    changed = namesNow.isEmpty() ? "kind,label" : namesNow.size() > namesBefore ? "name_count" : "click_key";
                }
            }
        }
        refused(caller, "click_observation", changed);
        return Optional.empty();
    }


    private static String documentChange(McpCaller caller, ScreenRead screen, Observation seen) {
        if (seen == null || !seen.user().equals(caller.user().id())) {
            return "observation";
        }
        if (!seen.tab().equals(screen.tabId())) {
            return "tab";
        }
        return seen.document() == null || seen.document().isBlank() || !seen.document().equals(screen.read().document()) ? "document" : null;
    }


    private static boolean unchanged(Observation seen, PageRead read, String ref) {
        ObservedElement saved = seen.elements().get(ref);
        return saved != null && read.element(ref).filter(row -> saved.exact().equals(ObservedElement.exactOf(row))).isPresent();
    }


    /** 읽은 때와 달라진 칸의 이름이다. 번호의 요소가 없으면 어느 쪽에 없는지 알린다. */
    private static String elementChange(Observation seen, PageRead read, String ref) {
        ObservedElement saved = seen.elements().get(ref);
        if (saved == null) {
            return "unread_ref";
        }
        return read.element(ref).map(row -> elementChange(saved, row)).orElse("missing_ref");
    }


    private static String elementChange(ObservedElement saved, Map<String, Object> row) {
        int[] now = ObservedElement.marksOf(row);
        String names = IntStream.range(0, now.length).filter(at -> now[at] != saved.marks()[at]).mapToObj(ObservedElement.FIELDS::get)
            .collect(Collectors.joining(","));
        return names.isEmpty() ? "element" : names;
    }


    private record Observation(Long user, String tab, String document, Bound bound, boolean payment, Map<String, ObservedElement> elements) {
    }

    /** 화면에서 읽은 글은 두지 않고 대조에 필요한 해시만 기억한다. */
    private record ObservedElement(String exact, String name, String clickKey, String shown, boolean link, Boolean expanded,
        int[] marks) {


        /** 어느 칸이 달라졌는지 알리는 이름이다. 요소 번호({@code ref})는 찾은 자리라 비교하지 않는다. */
        private static final List<String> FIELDS = List.of("kind", "label", "href", PageRead.DESTINATION, "toggle", "radio", "checked", "expanded", "disabled", "readonly", "human_only",
            "reason", "effect", "delegatable", "free_click", "input_type", "selected", "options", "options_truncated");
        /** 이름이 같아도 이 앞쪽 칸이 다르면 다른 대상이거나 켜짐 상태가 바뀐 것이다. */
        private static final int TARGET_FIELDS = FIELDS.indexOf("disabled");

        private static ObservedElement of(Map<String, Object> row) {
            return new ObservedElement(exactOf(row), nameOf(row), clickKeyOf(row), shownOf(row.get("kind"), row.get("label")),
                "link".equals(row.get("kind")), (Boolean)row.get("expanded"), marksOf(row));
        }


        private static int[] marksOf(Map<String, Object> row) {
            return FIELDS.stream().mapToInt(field -> Objects.hashCode(row.get(field))).toArray();
        }


        private boolean sameTarget(Map<String, Object> row) {
            return Arrays.equals(marks, 0, TARGET_FIELDS, marksOf(row), 0, TARGET_FIELDS);
        }


        private static String exactOf(Map<String, Object> row) {
            row = new LinkedHashMap<>(row);
            row.remove(PageRead.CLICK_KEY);
            // 팝업을 닫거나 접힌 곳을 열면 눌림 표시만 달라진다. 원래 단추를 다른 요소로 보지 않는다
            row.remove(PageRead.PRESSABLE);
            row.remove(PageRead.BLOCKED_BY);
            // 칸에 글을 넣으면 값과 그 표시만 달라진다. 같은 칸을 다시 채울 수 있게 다른 요소로 보지 않는다
            row.keySet().removeAll(PageRead.FIELD_VALUE_KEYS);
            return Sha256.hex(JSON.writeValueAsString(row));
        }


        private static String nameOf(Map<String, Object> row) {
            return "button".equals(row.get("kind")) ? Sha256.hex(String.valueOf(row.get("label"))) : null;
        }


        private static String shownOf(Object kind, Object label) {
            return Sha256.hex(kind + "\n" + label);
        }


        private static String clickKeyOf(Map<String, Object> row) {
            return row.get(PageRead.CLICK_KEY) instanceof String key ? Sha256.hex(key) : null;
        }


        private boolean sameClick(ObservedElement other) {
            return name.equals(other.name) && clickKey.equals(other.clickKey);
        }
    }


    /**
     * 구매 탭 허락으로 조작하고, 허락 밖이면 부르는 쪽이 일반 조작을 맡는다. 넘길 마지막 단추는 받지 않는다.
     *
     * @param view 부르는 쪽이 방금 읽은 화면. 조작이 다시 읽지 않는다
     */
    public Optional<PurchaseActOutcome> act(McpCaller caller, PageActScreen view, List<PageStep> steps, boolean handoff, PageActLog actLog, boolean rebound) {
        String tabId = view.seen().tabId();
        PageRead read = view.seen().read();
        Long userId = caller.user().id();
        BrowserTabScope scope = caller.browserTabScope();
        Optional<Grant> grant = grants.find(caller.browserKey(), scope, tabId);
        if (handoff && !steps.isEmpty() && steps.stream().allMatch(step -> read.element(step.ref())
            .filter(row -> row.get("effect") instanceof String effect && BrowserEffects.shopping(effect, read.paymentScreen(), read.elements())).isPresent())) {
            return Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_split_handoff")));
        }
        boolean activePreparation = preparation.active(userId);
        if (grant.isEmpty() && !activePreparation) {
            return Optional.empty();
        }
        String url;
        try {
            url = tabs.list(caller.browserKey(), scope).tabs().stream().filter(tab -> tab.id().equals(tabId)).map(BrowserWindow::url).findFirst().orElse(null);
        } catch (RuntimeException ex) {
            log.warn("구매 탭 주소를 읽지 못했다 executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.of(pageChanged());
        }
        if (url == null) {
            return Optional.of(pageChanged());
        }
        if (activePreparation) {
            try {
                var restricted = preparation.find(caller.browserKey(), caller.originExecution().conversationId(),
                    caller.originExecution().treeRootId(), tabId, url);
                if (restricted.isPresent()) {
                    grant = restricted;
                }
            } catch (RuntimeException ex) {
                return Optional.of(pageChanged());
            }
        }
        if (grant.isEmpty()) {
            return Optional.empty();
        }
        if (rebound) {
            return Optional.of(pageChanged());
        }
        if (!attended(caller)) {
            return Optional.of(pageChanged());
        }
        PurchaseGrantDecision decision = judge(grant.get(), url, read, steps);
        if (!decision.granted()) {
            return Optional.of(pageChanged());
        }
        if (decision.refusal() != null) {
            return Optional.of(new PurchaseActOutcome(true, decision.refusal()));
        }
        String screen = read.screen(steps.stream().map(PageStep::ref).toList());
        PageActResult result = grant.get().preparation()
            ? acts.prepareCheckout(caller.browserKey(), view, screen, steps, handoff, url, grant.get().checkoutPages(), actLog)
            : acts.act(caller.browserKey(), view, screen, steps, handoff, !handoff && decision.allowHuman(), url, actLog, scope);
        return outcome(caller, result);
    }


    private Optional<PurchaseActOutcome> outcome(McpCaller caller, PageActResult result) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (result.stoppedByDialog()) {
            body.put("status", "dialog_open");
            body.put("done", result.done());
            body.put("grant", "purchase");
            body.put("message", resources.text(result.status() == PageActStatus.SCREEN_CHANGED || result.status() == PageActStatus.PAGE_WAITING
                ? BrowserToolText.DIALOG_OPEN_MESSAGE : BrowserToolText.DIALOG_OPEN_ACTED_MESSAGE));
            return Optional.of(new PurchaseActOutcome(true, McpBrowserActPlan.withDialogs(resources, body, result.dialogs())));
        }
        body.put("status", result.status().name().toLowerCase(Locale.ROOT));
        body.put("done", result.done());
        body.put("grant", "purchase");
        if (result.status() == PageActStatus.COVERED) {
            // 새 창이 열렸으면 다음 조작은 그 창에서 한다. 덮인 창의 번호를 주지 않는다
            Cover cover = result.openedTabId() == null ? shown(caller, result.cover()) : result.cover().withoutRefs();
            return Optional.of(new PurchaseActOutcome(true, McpBrowserActPlan.withDialogs(resources,
                McpBrowserActPlan.withCover(resources, body, cover), result.toldDialogs())));
        }
        boolean refused = result.status() != PageActStatus.DONE && result.status() != PageActStatus.HANDED_OFF;
        body.put("message", switch (result.status()) {
            case NOT_LOGGED -> resources.text(BrowserToolText.PURCHASE_NOT_LOGGED_MESSAGE);
            case DONE, HANDED_OFF -> resources.text(BrowserToolText.PURCHASE_DONE_MESSAGE);
            case PAGE_WAITING -> resources.text(BrowserToolText.PAGE_WAITING_ACT_MESSAGE);
            default -> resources.text(BrowserToolText.PURCHASE_FAILED_MESSAGE);
        });
        return Optional.of(new PurchaseActOutcome(refused, McpBrowserActPlan.withLoading(resources,
            McpBrowserActPlan.withDialogs(resources, body, result.toldDialogs()), result.loading())));
    }


    /** 읽기용 클릭이 전용 탭의 조작 제한을 우회하지 않게 한다. */
    public boolean restrictFreeClick(McpCaller caller, String tabId, String url) {
        Long userId = caller.user().id();
        return boundTab(caller) || grants.find(caller.browserKey(), caller.browserTabScope(), tabId).isPresent()
            || preparation.active(userId) && preparation.find(caller.browserKey(), caller.originExecution().conversationId(),
                caller.originExecution().treeRootId(), tabId, url).isPresent();
    }


    /**
     * 확인 창이 떠 있어 읽지 못하는 화면이 구매나 결제와 이어져 있는가. 읽지 못하니 화면의 모양이 아니라 그 실행의 구매 상태와 마지막으로 읽은 화면으로 본다.
     * 결제 경계라 이 실행이 구매를 맡았거나 그 결과를 받았으면 어느 탭이든 그렇다고 본다. 마지막 선택 방식인지는 구매가 아닌 질문에도 참이라 보지 않는다.
     */
    public boolean purchaseRelated(McpCaller caller, String tabId, String url) {
        synchronized (this) {
            Observation seen = reads.get(caller.executionId());
            if (assigned.containsKey(caller.executionId()) || seen != null && seen.payment() && seen.tab().equals(tabId)) {
                return true;
            }
            PurchaseTab kept = purchaseTabs.get(tabId);
            if (kept != null && kept.user().equals(caller.user().id())) {
                return true;
            }
        }
        if (preparation.registered(caller.originExecution())) {
            // 구매가 새로 연 탭은 읽기 전에 창에 막힐 수 있어 여기서도 기억한다
            visited(caller, tabId, null);
            return true;
        }
        // 창에서 멈춘 구매 맡김은 새 실행으로 이어진다. 앞 실행이 맡은 탭을 모르므로 구매 계획의 하위 작업인지도 본다
        return restrictFreeClick(caller, tabId, url)
            || caller.originExecution().subtaskId() != null && preparation.startedPlan(caller.executionId())
            || preparation.afterPurchase(caller.originExecution(), tabs.screenSince(caller.browserKey()).orElse(null));
    }


    /**
     * 그 탭에 뜬 창을 사람만 답해야 하는가. {@link #purchaseRelated} 에 더해, 앞의 다른 실행이 마지막에 결제 화면으로 읽은 탭과, 구매를
     * 시작하는 단추를 누른 뒤 아직 그 화면을 떠나지 않은 탭, 비서가 연 적도 읽은 적도 없어 모르는
     * 탭도 그렇다고 본다. 창의 글로는 판단하지 않는다.
     */
    public boolean dialogHumanOnly(McpCaller caller, String tabId, String url) {
        synchronized (this) {
            if (caller.user().id().equals(guardedTabs.get(tabId)) || !knownTabs.containsKey(tabId)
                || !caller.user().id().equals(knownTabs.get(tabId).user())) {
                return true;
            }
        }
        return pressedPurchase(caller, tabId) || purchaseRelated(caller, tabId, url);
    }


    /**
     * 어느 실행이든 그 탭을 마지막으로 열거나 읽은 뒤, 또는 이 실행이 그렇게 한 뒤 주소가 바뀌어 무슨 화면인지 모르는가. {@code #} 뒤는 보지 않는다. 이 실행의 기억이
     * 밀려났을 수 있으면 참이다.
     */
    public synchronized boolean movedSinceRead(McpCaller caller, String tabId, String url) {
        KnownTab known = knownTabs.get(tabId);
        if (known != null && moved(known.address(), url)) {
            return true;
        }
        Map<String, String> urls = addresses.getOrDefault(caller.executionId(), Map.of());
        String seen = urls.get(tabId);
        if (seen == null) {
            return urls.size() >= MAX_ADDRESSES || caller.executionId() <= lastForgotten;
        }
        return moved(seen, url);
    }


    private synchronized boolean boundTab(McpCaller caller) {
        var seen = reads.get(caller.executionId());
        return seen != null && seen.bound() != null;
    }


    /** 허락이 지키는 조건을 본다. 탭 주소가 주문서면 거절, 승인한 상품 주소가 아니면 허락이 없다. */
    PurchaseGrantDecision judge(Grant grant, String tabUrl, PageRead read, List<PageStep> steps) {
        if (tabUrl == null) {
            return PurchaseGrantDecision.NONE;
        }
        if (grant.checkoutPages().stream().anyMatch(tabUrl::startsWith)) {
            return refuse("purchase_checkout_page", resources.text(BrowserToolText.PURCHASE_CHECKOUT_PAGE_MESSAGE));
        }
        if (grant.preparation() && (!grant.writable() || !Objects.equals(grant.document(), read.document())
            || !bare(tabUrl).equals(bare(grant.productUrl())))) {
            return refuse("purchase_page_changed", resources.text(BrowserToolText.PURCHASE_CHECKOUT_PAGE_MESSAGE));
        }
        if (!bare(tabUrl).equals(bare(grant.productUrl()))) {
            return PurchaseGrantDecision.NONE;
        }

        for (int i = 0; i < steps.size(); i++) {
            PageStep step = steps.get(i);
            Map<String, Object> element = read.element(step.ref()).orElseThrow();
            String label = String.valueOf(element.getOrDefault("label", ""));
            if (grant.preparation() && step.action() == PageStep.Action.CLICK && !safePreparationClick(element, grant)) {
                return refuse("purchase_human_only", resources.text(BrowserToolText.PURCHASE_UNVERIFIED_MESSAGE));
            }
            if (Boolean.TRUE.equals(element.get("human_only"))) {
                return refuse("purchase_human_only", resources.text(BrowserToolText.PURCHASE_HUMAN_ONLY_MESSAGE, i + 1));
            }
            if (step.action() == PageStep.Action.CLICK && grant.avoidLabels().stream().anyMatch(label::contains)) {
                return refuse("purchase_avoided", resources.text(BrowserToolText.PURCHASE_AVOIDED_MESSAGE, i + 1));
            }
            if (step.action() == PageStep.Action.SELECT && grant.optionLabels().stream().noneMatch(approved -> approvedOption(step.option(), approved))) {
                return refuse("purchase_option", resources.text(BrowserToolText.PURCHASE_OPTION_MESSAGE, i + 1));
            }
            if (step.typing() && (grant.preparation() && !"number".equals(element.get("input_type"))
                || !step.text().strip().equals(String.valueOf(grant.quantity())))) {
                return refuse("purchase_quantity", resources.text(BrowserToolText.PURCHASE_QUANTITY_MESSAGE, i + 1));
            }
        }
        return new PurchaseGrantDecision(true, null, false);
    }


    private static boolean safePreparationClick(Map<String, Object> element, Grant grant) {
        if (Boolean.TRUE.equals(element.get("human_only")) || !Boolean.TRUE.equals(element.get("free_click"))) {
            return false;
        }
        if ("link".equals(element.get("kind"))) {
            Object href = element.get(PageRead.HREF);
            return href instanceof String url && BrowserEffects.checkout(url, grant.checkoutPages());
        }
        return false;
    }


    /**
     * 고를 선택지가 승인한 옵션 값인가. 이름이 같거나 그 뒤에 추가 금액 표시(「 (」 나 「(」)만 붙은 것이다. 「L」 을 승인했으면 「XL」 은 아니다.
     * 플러그인 채우기의 층 옵션 고르기와 같은 규칙이다.
     */
    static boolean approvedOption(String option, String label) {
        return option.equals(label) || option.startsWith(label + " (") || option.startsWith(label + "(");
    }


    /** 조회 글과 조각을 뗀 주소다. */
    private static String bare(String url) {
        int cut = url.length();
        for (char mark : new char[] {'?', '#'}) {
            int at = url.indexOf(mark);
            if (at >= 0 && at < cut) {
                cut = at;
            }
        }
        return url.substring(0, cut);
    }


    private static PurchaseGrantDecision refuse(String status, String message) {
        return new PurchaseGrantDecision(true, Map.of("status", status, "message", message), false);
    }
}
