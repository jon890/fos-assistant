package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentWindow;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Cover;
import com.bifos.assistant.orchestration.delegation.application.DelegationOutput;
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
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.LedActs;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants.Grant;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentStep;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseActOutcome;
import com.bifos.assistant.mcp.tool.payment.domain.SubmittedPayment;
import com.bifos.assistant.mcp.browser.application.dto.ObservedClick;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseGrantDecision;
import java.time.Instant;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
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
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /**
     * 한 단계도 하지 못했다는 답과 함께 오면 제출이나 확인 단추를 누르지 않은 것이 확실한 상태다. 조작을 보내기 전에 멈췄거나 브라우저 서비스가 아무것도 하지 않고 거절했을
     * 때만 나온다. {@code TAKEN_OVER}, {@code STOPPED}, {@code COVERED} 는 누른 뒤에도 나올 수 있어 넣지 않는다.
     * {@code TAKEN_BEFORE} 는 비서가 누르지 않았지만 화면을 가져간 사람이 그 주문을 직접 결제했을 수 있어 보낸 것으로 본다.
     */
    private static final Set<PageActStatus> NOT_PRESSED = EnumSet.of(PageActStatus.BROWSER_STOPPED, PageActStatus.UNKNOWN_TAB,
        PageActStatus.NON_PUBLIC_ADDRESS, PageActStatus.NOT_LOGGED, PageActStatus.PAGE_CHANGED, PageActStatus.SCREEN_CHANGED, PageActStatus.PAGE_WAITING);
    private final PurchaseTabGrants grants;
    private final PurchasePreparationGrants preparation;
    private final BrowserTabControl tabs;
    private final BrowserPageActs acts;
    private final McpBrowserTabDefinitions resources;
    private final DelegationOutput outputs;
    private final PurchaseSubmissions submissions;
    private final BrowserToolSites toolSites;
    private final Map<Long, Observation> reads = new LinkedHashMap<>();
    private final Map<Long, Assignment> assigned = new LinkedHashMap<>();
    /** 구매로 등록한 일이 쓰던 탭과 마지막 사이트다. 그 일이 끝난 뒤 다른 답이 같은 화면을 만나도 구매와 이어 본다. */
    private final Map<String, PurchaseTab> purchaseTabs = new LinkedHashMap<>();
    /** 제출하기 전에 본인 정보를 준비한 구매의 사이트다. 실행마다 하나다. */
    private final Map<Long, String> identitySites = new LinkedHashMap<>();
    /** 승인한 제출의 기록이다. 실행마다 하나다. */
    private final Map<Long, SubmittedPayment> payments = new LinkedHashMap<>();
    /** 제출하기 전 그 브라우저에서 비서가 화면을 옮긴 횟수({@link BrowserTabControl#ledMoves})다. 지금 값과 다르거나 그때 진행 중인 이동이 있어 값이 없으면 결제 문서로 보지 않는다. */
    private final Map<Long, Long> ledMoves = new LinkedHashMap<>();
    /** 제출하기 직전에 적힌 비서 조작의 마지막 번호({@link BrowserTabControl#watchActs})다. 그 뒤의 조작이 바꾼 화면은 결제의 남은 단계로 보지 않는다. */
    private final Map<Long, Long> actMarks = new LinkedHashMap<>();
    /** 결제 창에 값을 넣거나 사람에게 넘기는 호출이 차례를 잡은 실행이다. */
    private final Set<Long> windowsClaimed = new LinkedHashSet<>();
    /** 제출이 새 탭을 열었거나 본인 정보를 준비해 두어, 아직 결제 창을 마쳐야 하는 실행이다. */
    private final Set<Long> windowsToFinish = new LinkedHashSet<>();
    /** 제출 뒤 페이지 안에서 결제를 한 번 더 물을 때의 안내다. */
    static final String PAGE_CONFIRM = " 제출한 뒤 페이지 안에 새로 뜬 창이 이 결제를 한 번 더 확인하면 그 창의 확인 단추를 submission 없이 browser_page_act 의 purchase=true, confirms_payment=true 로 한 번만 누른다. "
        + "주문서 위에 뜬 창에서는 이름이 확인, 예, 네, 동의, 계속 인 단추만 누를 수 있고 다른 이름이면 사람에게 맡긴다. "
        + "이름이 확인이어도 창이 결제 실패나 지연, 재시도를 알리면 누르지 않고 주문 내역을 확인한다. "
        + "제출한 단추는 화면에 남아 있거나 이름이 바뀌었어도 다시 누르지 않는다.";
    /** 새로 뜬 확인인지 확인하지 못해 누르지 않았을 때 덧붙이는 까닭이다. */
    private static final String NOT_NEW = " 제출한 뒤 새로 뜬 확인 창의 단추인지 확인하지 못해 누르지 않았다. 화면이 다시 그려졌으면 제출한 단추일 수 있다. 같은 단추를 다시 부르지 않는다.";
    /** 준비한 본인 정보를 넣을 수 있는 제출을 보낸 뒤의 안내다. */
    public static final String WINDOW_OPENED = "결제 단추를 눌렀다. 다시 누르지 않는다. browser_page_read 로 지금 화면을 읽는다. 결제할 곳의 이름과 승인한 금액이 보이고 휴대폰 번호나 생년월일을 묻는 결제 창이면 browser_payment_identity 에 "
        + "칸과 요청 단추, 결제에 꼭 필요한 필수 약관을 적어 부르고, 다른 인증이 있거나 결제 창인지 분명하지 않으면 handoff=true 로 부른다. 광고나 이벤트 응모 화면에는 넣지 않는다. 결제 창이 없으면 주문 내역을 확인하기 전에는 완료로 알리지 않는다." + PAGE_CONFIRM;
    /** 승인한 제출이 연 결제 창을 읽었을 때의 안내다. */
    public static final String WINDOW_READ = "승인한 제출 뒤에 새로 열린 창이다. 결제할 곳의 이름과 승인한 금액이 보이고 휴대폰 번호나 생년월일을 물으면 browser_payment_identity 에 칸과 요청 단추, 결제에 꼭 필요한 필수 약관을 적어 부른다. "
        + "광고나 이벤트 응모 화면이거나, 비밀번호나 인증번호 같은 다른 인증이면 값을 넣지 말고 browser_payment_identity 를 handoff=true 로 불러 사람에게 넘긴다. 결제 단추를 다시 누르지 않는다.";
    /** 제출한 화면이지만 그 제출로 새로 열린 결제 문서가 아닐 때의 안내다. 주문한 사이트가 스스로 연 결제 창과 주문서 안의 결제 창이 여기에 든다. */
    public static final String WINDOW_UNSURE = "승인한 제출을 보낸 화면이다. 그 제출로 새로 열린 결제 창인지 확실하지 않아 본인 정보를 넣을 수 없다. 결제 단추를 다시 누르지 않는다. "
        + "결제를 마치려면 사람이 할 일이 남은 화면이면 browser_payment_identity 를 handoff=true 로 불러 사람에게 넘기고, 아니면 주문 내역으로 결과를 확인한다.";
    /** 결제를 확정하는 확인 창을 아직 수락할 수 있는 실행이다. 승인한 제출 한 번이 수락 한 번을 준다. */
    private final Set<Long> confirmable = new LinkedHashSet<>();


    /**
     * 그 인증 화면이 결제 인증인가. 인증 칸은 결제와 무관한 본인 확인에도 뜨므로 그 실행의 구매 상태로 본다. 그 실행의 범위에서 보낸 결제 제출이 결과를 확인하는 중이면(결제 대행
     * 창이 다시 연 창에 늦게 뜬 인증 포함) 결제 인증이다. 보내기 전 맡긴 탭의 인증(결제 전 성인 인증 등)은 일반 넘기기다.
     */
    public boolean paymentAuthentication(McpCaller caller, ScreenRead screen) {
        var read = screen.read();
        // 본인 확인을 마치고 잠긴 인증번호 칸은 제출한 주문서에 남는다. 그 코드를 결제 인증으로 보고 넘기면 사람이 주문서에서 결제를 다시 누를 수 있다
        boolean signal = read.authenticationRequired() || read.showsCode() && waitingPayment(caller)
            .filter(payment -> payment.sheetShown(screen.tabId(), screen.documentOpened(), read.site(), screen.documentUrl())).isEmpty();
        return signal && awaitingPayment(caller);
    }


    /**
     * 마지막 선택으로 맡긴 구매에서 보낸 결제 제출 뒤의 결제 인증 화면이나 진행 중일 수 있는 결제 화면을 그 결제 묶음의 인증 넘기기로 넘긴다. 제출한 주문서가 그대로면 비서가
     * 끼워진 결제 창을 보고 부른 것으로 받는다. 넘겼으면 참이다.
     */
    public boolean handChoiceVerification(McpCaller caller, ScreenRead screen) {
        if (!usesChoice(caller)) {
            return false;
        }
        PaymentStep step = paymentStep(caller, screen);
        if (!paymentAuthentication(caller, screen) && step != PaymentStep.VERIFY && step != PaymentStep.SHEET
            || !submissions.handVerification(caller.originExecution(), screen.tabId())) {
            return false;
        }
        leavePaymentWindow(caller);
        return true;
    }


    /** 마지막 선택으로 승인받아 맡긴 주문서를 마지막으로 읽었으면 그 탭과 화면 호스트다. */
    public synchronized Optional<PaymentWindow> assignedOrder(McpCaller caller) {
        Observation seen = reads.get(caller.executionId());
        return Optional.ofNullable(seen).filter(each -> each.bound() != null && each.user().equals(caller.user().id()))
            .flatMap(each -> Optional.ofNullable(purchaseTabs.get(each.tab())).filter(kept -> kept.site() != null && !kept.site().isBlank())
                .map(kept -> new PaymentWindow(kept.site(), each.tab())));
    }


    /** 결제 창에 넣을 본인 정보를 준비했다. 제출로 열린 창을 비서가 읽고 채울 수 있게, 제출 직후 사람에게 바로 넘기지 않는다. */
    public synchronized void identityReady(McpCaller caller, String site) {
        identitySites.put(caller.executionId(), site);
        if (identitySites.size() > 1024) {
            identitySites.remove(identitySites.keySet().iterator().next());
        }
    }


    private boolean paymentOpened(McpCaller caller, ScreenRead sheet, Bound grant, String openedTab, Set<String> tabsBefore, Optional<Long> movesBefore,
        long actMark) {
        boolean alone = SubmittedPayment.alone(tabsBefore, tabs.openedBy(caller.browserKey(), grant.tab()).orElse(null));
        return paymentOpened(caller, sheet, grant, openedTab, tabsBefore, movesBefore, actMark, alone);
    }


    private synchronized boolean paymentOpened(McpCaller caller, ScreenRead sheet, Bound grant, String openedTab, Set<String> tabsBefore, Optional<Long> movesBefore,
        long actMark, boolean alone) {
        Long execution = caller.executionId();
        String prepared = identitySites.get(execution);
        if (openedTab != null || prepared != null) {
            windowsToFinish.add(execution);
            if (windowsToFinish.size() > 1024) {
                windowsToFinish.remove(windowsToFinish.iterator().next());
            }
        }
        movesBefore.ifPresentOrElse(moves -> ledMoves.put(execution, moves), () -> ledMoves.remove(execution));
        actMarks.put(execution, actMark);
        windowsClaimed.remove(execution);
        payments.put(execution, new SubmittedPayment(caller.browserKey(), prepared == null ? LoginSites.site(sheet.read().site()).orElse("") : prepared, grant.tab(),
            sheet.documentOpened(), sheet.read().site(), SubmittedPayment.address(sheet.documentUrl()), openedTab == null ? grant.tab() : openedTab, tabsBefore, alone, grant.since()));
        if (payments.size() > 1024) {
            Long oldest = payments.keySet().iterator().next();
            payments.remove(oldest);
            ledMoves.remove(oldest);
            actMarks.remove(oldest);
            windowsClaimed.remove(oldest);
        }
        return prepared != null;
    }


    /** 이 실행이 보낸 제출이다. 사용자나 맡은 일이 다르면 빈 값이라 다른 사람이나 다른 하위 작업의 결제 창에 값을 넣지 못한다. */
    private synchronized Optional<SubmittedPayment> submitted(McpCaller caller) {
        return Optional.ofNullable(payments.get(caller.executionId())).filter(payment -> payment.browser().equals(caller.browserKey()));
    }


    /** 이 실행의 승인한 제출이 결과를 기다리는 중이면 그 제출이다. */
    private Optional<SubmittedPayment> waitingPayment(McpCaller caller) {
        return submitted(caller).filter(each -> usesChoice(caller) && attended(caller) && submissions.awaitingResult(caller.originExecution()));
    }


    /**
     * 승인한 결제를 보낸 뒤 지금 화면에서 할 다음 일이다. 다시 제출, 화면 읽기와 조작, 사람에게 넘기기의 안내와, 본인 정보 도구가 그 화면을 받아 주는지가 모두 이
     * 판정을 쓴다. 안내만 따로 고르면 받아 주지 않는 도구로 이끌어 비서가 맴돈다.
     *
     * <p>주문 내역을 열면 지금 탭이 옮겨 가므로, 진행 중인 결제 창에서 안내하면 승인한 결제가 끊긴다. 그래서 제출 뒤 생긴 탭이나 바뀐 문서는 결제가
     * 진행 중일 수 있다고 본다. 다만 제출한 주문서({@link SubmittedPayment#sheetShown})와 비서의 조작으로 바뀐 화면은 결제의 남은 단계가 아니고, 사람이 거기서 결제를 누르면 두 번째
     * 주문이 들어갈 수 있어 주문 내역으로 이끈다. 제출할 때의 문서가 그대로인 주문서는 끼워진 결제 창이 떠 있을 수 있어, 비서가 화면을 보고 넘길지 주문 내역을 열지 고른다({@code SHEET}). 둘 다 인증 화면이면 사람에게 넘긴다. 본인 정보 도구가 받지 않는 화면은 값을 넣지 않고 {@code VERIFY} 로 사람에게 넘긴다. 결제나 인증 신호가 없는 주문한
     * 사이트의 화면은 주문 완료일 수 있어 결과를 확인한다. 제출한 기록이 없으면(서버가 다시 떴거나 이미 넘김) 주문서와 구분할 수 없어 인증 화면만 넘긴다.
     */
    public PaymentStep paymentStep(McpCaller caller, ScreenRead screen) {
        if (!usesChoice(caller) || !submissions.awaitingResult(caller.originExecution())) {
            return PaymentStep.NONE;
        }
        PageRead read = screen.read();
        boolean authentication = paymentAuthentication(caller, screen);
        SubmittedPayment payment = waitingPayment(caller).orElse(null);
        boolean led = payment != null && ledSinceSubmit(caller, payment, screen);
        if (payment == null || read.status() != PageReadStatus.OK || led
            || payment.sheetShown(screen.tabId(), screen.documentOpened(), read.site(), screen.documentUrl())) {
            if (authentication) {
                return PaymentStep.VERIFY;
            }
            boolean untouched = payment != null && !led && read.status() == PageReadStatus.OK
                && payment.sheetUntouched(screen.tabId(), screen.documentOpened(), read.site());
            return untouched ? PaymentStep.SHEET : PaymentStep.ORDERS;
        }
        boolean leftShop = payment.leftShop(read.site());
        if (submittedTab(caller, screen.tabId()) && (windowToFinish(caller) || leftShop)) {
            return PaymentStep.IDENTITY;
        }
        return authentication || read.paymentScreen() || leftShop ? PaymentStep.VERIFY : PaymentStep.ORDERS;
    }


    /**
     * 읽은 화면에서 비서에게 알릴 결제의 다음 일이다. 결제나 인증 신호가 없으면 여느 화면으로 보고 {@code NONE} 이다. 다만 끼워진 결제 창이 결제 단추를 가리면 제출한
     * 주문서에서도 결제 신호가 사라진다. 그 문서가 그대로면 주문 내역을 열기 전에 결제 창부터 보게 {@code SHEET} 를 준다.
     */
    public PaymentStep shownStep(McpCaller caller, ScreenRead screen) {
        PaymentStep step = paymentStep(caller, screen);
        PageRead read = screen.read();
        return read.paymentScreen() || read.authenticationRequired() || read.showsCode() || step == PaymentStep.SHEET ? step : PaymentStep.NONE;
    }


    /**
     * 지금 화면이 그 제출에서 비서의 조작 없이 이어진 문서가 아닌가. 결제가 끝난 화면에서 비서가 주문 내역으로 가면 결제를 기다리는 다른 주문이 보일 수 있다. 본인 정보
     * 도구의 누르기는 이 기록에 들지 않아 결제 창의 다음 단계로 본다.
     */
    private boolean ledSinceSubmit(McpCaller caller, SubmittedPayment payment, ScreenRead screen) {
        return ledSinceSubmit(caller, payment, screen.tabId(), screen.read().document());
    }


    /** @param document 지금 문서의 지문. 확인 창에 막혀 읽지 못했으면 빈 글이고, 그 탭에서 비서가 조작한 적이 있으면 참이다 */
    private boolean ledSinceSubmit(McpCaller caller, SubmittedPayment payment, String tab, String document) {
        Long mark;
        synchronized (this) {
            mark = actMarks.get(caller.executionId());
        }
        if (mark == null) {
            return true;
        }
        var origin = new LedActs.Origin(mark, payment.sheetTab(), payment.tab(), payment.tabsBefore());
        return tabs.ledActs(caller.browserKey()).led(origin, tab, document,
            origin.has(tab) ? Map.of() : tabs.openers(caller.browserKey()));
    }


    /** 보낸 제출이 새 창을 열었거나 본인 정보를 준비해 두어 마칠 결제 창이 있는가. 지금 화면이 그 창인지는 {@link #paymentStep} 이 본다. */
    private boolean windowToFinish(McpCaller caller) {
        if (waitingPayment(caller).isEmpty()) {
            return false;
        }
        synchronized (this) {
            return windowsToFinish.contains(caller.executionId());
        }
    }


    /** 이 실행이 보낸 제출의 화면이 켜진 시각이다. 브라우저가 다시 켜지거나 화면을 다른 일에 내주면 지금 시각과 달라진다. */
    public Optional<Instant> submittedSince(McpCaller caller) {
        return submitted(caller).map(SubmittedPayment::since);
    }


    /** 결과를 기다리는 제출의 주문서 탭이거나 그 제출이 연 탭, 그 탭이 직접 연 탭인가. 사람에게 넘길 수 있는 화면이고, 본인 정보를 넣어도 된다는 뜻은 아니다. */
    public boolean submittedTab(McpCaller caller, String tab) {
        // 광고나 알림 탭이 따로 열리고 결제는 주문서의 탭에서 이어지기도 한다
        return waitingPayment(caller).filter(payment -> Stream.of(payment.tab(), payment.sheetTab()).distinct()
            .anyMatch(each -> each.equals(tab) || tabs.directlyOpenedBy(caller.browserKey(), tab, each))).isPresent();
    }


    /** 제출이 새 탭을 열었는데 지금은 그 밖의 화면을 보고 있는가. 넘기라고 하지 않았으면 결제 창을 두고 다른 화면을 넘기지 않게 한다. */
    public boolean besidePaymentTab(McpCaller caller, String tab) {
        return waitingPayment(caller).filter(payment -> !payment.tab().equals(payment.sheetTab()) && !payment.tab().equals(tab)).isPresent();
    }


    /** 지금 화면이 승인한 제출로 새로 생긴 결제 문서면 본인 정보를 저장한 사이트다. 주문서이거나 확실하지 않으면 빈 값이다. */
    public Optional<String> paymentDocument(McpCaller caller, ScreenRead screen) {
        SubmittedPayment payment = waitingPayment(caller).orElse(null);
        Long moves = tabs.ledMoves(caller.browserKey()).orElse(null);
        synchronized (this) {
            // 제출을 누르는 동안이나 그 뒤에 비서가 화면을 옮겼으면 결제 창에서 이어진 것인지 알 수 없다
            if (payment == null || moves == null || !moves.equals(ledMoves.get(caller.executionId()))) {
                return Optional.empty();
            }
        }
        if (ledSinceSubmit(caller, payment, screen)) {
            return Optional.empty();
        }
        Instant now = tabs.screenSince(caller.browserKey()).orElse(null);
        return payment.paymentDocument(screen.tabId(), openedBySubmission(caller, payment, screen.tabId()), screen.documentOpened(), screen.read().site(), now)
            ? Optional.of(payment.identitySite()) : Optional.empty();
    }


    /** 제출이 새로 연 하나뿐인 창이거나 그 창이 직접 연 창인가. 주문서의 탭은 아니다. */
    private boolean openedBySubmission(McpCaller caller, SubmittedPayment payment, String tab) {
        boolean child = !tab.equals(payment.tab()) && tabs.directlyOpenedBy(caller.browserKey(), tab, payment.tab());
        return payment.opened(tab, child, tabs.openedBy(caller.browserKey(), payment.sheetTab()).orElse(null));
    }


    /**
     * 결제 창에 값을 보내거나 사람에게 넘길 차례를 한 호출만 잡는다. 동시에 두 번 불러도 앱 요청이 한 번만 가게 한다.
     *
     * @return 본인 정보를 저장한 사이트. 다른 호출이 이미 잡았거나 창을 마쳤으면 빈 값이다
     */
    public synchronized Optional<String> claimPaymentWindow(McpCaller caller) {
        return submitted(caller).filter(payment -> windowsClaimed.add(caller.executionId())).map(SubmittedPayment::identitySite);
    }


    /** 본인 정보를 넣거나 넘기는 호출이 차례를 잡았는가. 그 사이 같은 창의 요청 단추를 확인으로 누르지 않게 본다. */
    private synchronized boolean windowClaimed(McpCaller caller) {
        return windowsClaimed.contains(caller.executionId());
    }


    /** 아무 값도 보내지 않은 것이 확실할 때만 차례를 돌려준다. */
    public synchronized void releasePaymentWindow(McpCaller caller) {
        windowsClaimed.remove(caller.executionId());
    }


    private synchronized void forgetSubmission(McpCaller caller) {
        payments.remove(caller.executionId());
        ledMoves.remove(caller.executionId());
        windowsClaimed.remove(caller.executionId());
        windowsToFinish.remove(caller.executionId());
        confirmable.remove(caller.executionId());
    }


    /** 이 실행은 그 결제 창에 본인 정보를 다시 넣지 못하고, 결과는 주문 내역으로 확인한다. */
    public synchronized void leavePaymentWindow(McpCaller caller) {
        identitySites.remove(caller.executionId());
        payments.remove(caller.executionId());
        ledMoves.remove(caller.executionId());
        actMarks.remove(caller.executionId());
        windowsClaimed.remove(caller.executionId());
        windowsToFinish.remove(caller.executionId());
    }


    /**
     * 확인 창이 뜬 탭이 사람이 승인해 맡긴 주문서이거나 그 승인한 제출이 새로 연 창인가. 이런 탭의 창에만 비서가 답한다. 주문서가 제출 전에 연 광고 창이나 함께 열려 어느
     * 것이 결제 창인지 모르는 창에는 답하지 않는다.
     *
     * @param tab 창이 실제로 뜬 탭. 지금 탭은 다른 탭의 창에 함께 막히므로 지금 탭으로 판단하지 않는다. 모르면 null 이다
     */
    public boolean answersDialog(McpCaller caller, String tab) {
        return tab != null && usesChoice(caller) && attended(caller) && (waitingPayment(caller)
            .filter(payment -> tab.equals(payment.sheetTab()) || openedBySubmission(caller, payment, tab)).isPresent()
            && dialogStep(caller, tab) == PaymentStep.VERIFY
            || tabs.screenSince(caller.browserKey()).filter(since -> preparation.assigned(caller.originExecution(), tab, since)).isPresent());
    }


    /**
     * 결제를 보낸 뒤 확인 창에 막혀 읽지 못하는 탭에서 할 다음 일이다. 이 결제의 화면으로 확인되면 {@code VERIFY} 라 비서가 한 번 답하거나 사람에게 넘긴다. 새로 열린
     * 주문서나 비서가 연 화면일 수 있으면 {@code ORDERS} 다. 그 창을 수락하거나 사람에게 넘기면 새 결제가 될 수 있다. 주문서를 사이트가 같은 주소로 다시 연 것은 막힌 동안
     * 구별하지 못한다.
     */
    public PaymentStep dialogStep(McpCaller caller, String tab) {
        if (tab == null || !awaitingPayment(caller)) {
            return PaymentStep.NONE;
        }
        String url = tabs.current(caller.browserKey()).filter(page -> tab.equals(page.id())).map(CdpTarget::url)
            .orElseGet(() -> tabs.list(caller.browserKey(), caller.browserTabScope()).tabs().stream().filter(page -> tab.equals(page.id())).map(CdpTarget::url).findFirst().orElse(""));
        return waitingPayment(caller).filter(payment -> payment.dialogKnown(tab, url) && !ledSinceSubmit(caller, payment, tab, "")).isPresent()
            ? PaymentStep.VERIFY : PaymentStep.ORDERS;
    }


    /** 확인 창을 수락해도 되는가. 승인한 제출 뒤 결과를 기다리는 동안 한 번만 참이다. */
    public boolean claimConfirmation(McpCaller caller) {
        boolean waiting = awaitingPayment(caller);
        synchronized (this) {
            return waiting && confirmable.remove(caller.executionId());
        }
    }


    /**
     * 승인한 제출이 연 화면이면 그 안의 확인을 누를 수 있게 같은 문서를 구매용으로 다시 읽는다. 그 화면이 아니거나 비서가 읽은 뒤 바뀌었으면 읽지 못한 것이다. 구매용
     * 읽기는 요소에 붙는 표시가 달라, 비서가 읽은 화면과는 {@code screen} 을 대조하고 다시 읽은 것과는 요소의 종류와 이름을 대조한다.
     *
     * @param screen 방금 일반 읽기로 읽은 화면
     * @param refs 누를 요소
     */
    public ScreenRead confirmationRead(McpCaller caller, ScreenRead screen, List<OwnedSite> sites, List<String> refs) {
        var since = tabs.screenSince(caller.browserKey());
        if (since.isEmpty() || !confirmScreen(caller, screen) || stale(caller, screen, refs)) {
            return ScreenRead.failed(PageReadStatus.PAGE_CHANGED).with(screen.dialogs());
        }
        var next = tabs.readAssigned(caller.browserKey(), caller.browserTabScope(), sites, screen.tabId(), since.get(), null);
        boolean same = screen.tabId().equals(next.tabId()) && screen.read().document().equals(next.read().document())
            && refs.stream().allMatch(ref -> sameName(screen.read(), next.read(), ref));
        return (same ? next : ScreenRead.failed(PageReadStatus.PAGE_CHANGED)).with(screen.dialogs().and(next.dialogs()));
    }


    /** 일반 읽기와 구매용 읽기의 같은 번호가 같은 요소인가. 두 읽기는 요소에 붙는 표시만 다르다. */
    public static boolean sameTargets(PageRead one, PageRead other, List<String> refs) {
        return refs.stream().allMatch(ref -> sameName(one, other, ref) && Stream.of("toggle", "checked")
            .allMatch(field -> Objects.equals(one.element(ref).orElseThrow().get(field), other.element(ref).orElseThrow().get(field))));
    }


    private static boolean sameName(PageRead before, PageRead after, String ref) {
        return before.element(ref).flatMap(old -> after.element(ref).filter(now -> Objects.equals(old.get("kind"), now.get("kind"))
            && Objects.equals(old.get("label"), now.get("label")))).isPresent();
    }


    /**
     * 승인한 제출 뒤 페이지 안에서 결제를 한 번 더 묻는 확인을 누른다. 브라우저 확인 창의 수락과 같은 기록을 써서 한 제출에 둘을 합쳐 한 번만 한다.
     *
     * @param plain 같은 화면의 일반 읽기. 구매용 읽기는 결제 화면인지 알리지 않으므로, 누르지 않았을 때의 다음 할 일은 이것으로 정한다
     */
    public PurchaseActOutcome confirm(McpCaller caller, PageActScreen view, ScreenRead plain, List<PageStep> steps, PageActLog log) {
        var screen = view.seen();
        var refs = steps.stream().map(PageStep::ref).toList();
        var since = tabs.screenSince(caller.browserKey());
        if (since.isEmpty() || refs.size() != 1 || screen.read().authenticationRequired()
            || screen.read().element(refs.getFirst()).filter(PageRead::delegatable).isEmpty()) {
            return new PurchaseActOutcome(true, Map.of("status", "purchase_page_changed"));
        }
        // 새로 생긴 결제 문서에는 제출한 단추가 없다. 그 밖의 화면에서는 브라우저가 제출한 뒤 새로 뜬 창의 것이라고 표시한 요소만 누른다
        boolean window = paymentDocument(caller, screen).isPresent() && !windowClaimed(caller);
        if (!window && screen.read().element(refs.getFirst()).filter(row -> Boolean.TRUE.equals(row.get(PageRead.FOLLOWS_SUBMIT))).isEmpty()) {
            // 제출한 단추를 확인으로 알고 다시 누르면 두 번 결제된다. 새 창이 뜬 것이 확실하지 않으면 누르지 않고, 확인할 한 번도 쓰지 않는다
            refused(caller, "confirmation", "not_new");
            // 이미 보낸 그 결제의 확인이 확실할 때만 누르기 전의 준비 확인을 건너뛴다. 확실하지 않으면 돌려받은 화면과 주문 내역부터 본다
            PaymentStep step = paymentStep(caller, plain);
            return unready(caller).orElseGet(() -> step == PaymentStep.NONE ? pageChanged() : checking(resources, step, NOT_NEW));
        }
        if (!claimConfirmation(caller)) {
            // 확인은 승인한 제출 한 번에 한 번이다. 이미 썼으면 다시 제출한 것과 같은 답을 준다
            return checkingOrders(caller, plain).orElseGet(this::pageChanged);
        }
        var result = acts.assigned(caller.browserKey(), view, screen.read().screen(refs), steps, log, since.get(), window ? null : BrowserScreenLink.FOLLOW);
        if (!notPressed(result) && result.status() != PageActStatus.COVERED) {
            // 이 확인에서 이어지는 화면은 비서가 옮긴 것이 아니라 결제의 다음 단계다
            tabs.paymentPressed(caller.browserKey(), screen);
        }
        // 덮은 요소를 알린 답은 브라우저 서비스가 마지막 시도까지 대상을 누르지 못했다고 본 것이다. 창이 떠 있으면 누르기가 띄운 것일 수 있어 돌리지 않는다
        boolean covered = result.done() == 0 && result.status() == PageActStatus.COVERED && result.dialogs().open() == null;
        if (notPressed(result) || covered) {
            // 눌리지 않은 것이 확실할 때만 한 번을 쓰지 않은 것으로 돌린다. 눌렀는지 모르면 쓴 것으로 본다
            allowConfirmation(caller);
        }
        return outcome(caller, result).orElseThrow();
    }


    private static boolean notPressed(PageActResult result) {
        return result.done() == 0 && NOT_PRESSED.contains(result.status());
    }


    /**
     * 결제를 한 번 더 묻는 확인을 누를 수 있는 화면인가. 안내와 도구가 함께 쓴다. 주문 내역으로 이끄는 화면은 제출한 주문서 그대로일 때만 받는다. 새로 열린 주문서나 비서가 스스로
     * 연 결제 화면의 단추는 이 제출의 확인이 아니라 새 결제일 수 있다.
     */
    public boolean confirmScreen(McpCaller caller, ScreenRead screen) {
        PageRead read = screen.read();
        if (read.status() != PageReadStatus.OK || read.authenticationRequired() || paymentAuthentication(caller, screen) || !submittedTab(caller, screen.tabId())) {
            return false;
        }
        return paymentStep(caller, screen) != PaymentStep.ORDERS
            || waitingPayment(caller).filter(payment -> payment.sheetKept(screen.tabId(), screen.documentOpened(), read.site()) && !ledSinceSubmit(caller, payment, screen))
                .isPresent();
    }


    /** 이 화면에서 결제를 한 번 더 묻는 확인을 누르면 받아 주는 동안의 안내다. 이미 썼거나 제출과 이어진 화면이 아니면 거절하므로 빈 값이다. */
    public Optional<String> confirmationNext(McpCaller caller, ScreenRead screen) {
        if (!confirmScreen(caller, screen)) {
            return Optional.empty();
        }
        synchronized (this) {
            return confirmable.contains(caller.executionId()) ? Optional.of(PAGE_CONFIRM) : Optional.empty();
        }
    }


    /** 승인한 결제를 보내고 결과를 기다리는 중인가. */
    public boolean awaitingPayment(McpCaller caller) {
        return usesChoice(caller) && attended(caller) && submissions.awaitingResult(caller.originExecution());
    }


    /** 승인한 제출이나, 답하지 못한 것이 확실한 확인이 한 번을 준다. */
    public synchronized void allowConfirmation(McpCaller caller) {
        confirmable.add(caller.executionId());
        if (confirmable.size() > 1024) {
            confirmable.remove(confirmable.iterator().next());
        }
    }


    /**
     * 결제 창을 같은 결제 묶음의 넘기기로 사람에게 넘긴다. 넘기고 나면 이 실행은 그 창에 본인 정보를 다시 넣지 못한다.
     *
     * @param requested 결제 앱으로 요청까지 했는가
     */
    public boolean handPaymentWindow(McpCaller caller, String tab, boolean requested) {
        leavePaymentWindow(caller);
        return requested ? submissions.handAppApproval(caller.originExecution(), tab) : submissions.handVerification(caller.originExecution(), tab);
    }


    /** 본인 정보를 넣고 요청한 뒤 새로 뜬 창을 같은 결제 묶음의 넘기기로 사람에게 넘긴다. 그 뒤로 이 실행은 결제 창에도 새 창에도 값을 넣지 못한다. */
    public boolean handOpenedWindow(McpCaller caller, String tab) {
        leavePaymentWindow(caller);
        return submissions.handOpenedWindow(caller.originExecution(), tab);
    }


    /** 요청한 뒤 이 결제의 것인지 모르는 다른 창이 떴다. 결제 창을 넘기고 카드에 그 창의 등록 도메인을 적는다. */
    public boolean handBesideWindow(McpCaller caller, String tab, String otherSites) {
        leavePaymentWindow(caller);
        return submissions.handBesideWindow(caller.originExecution(), tab, otherSites);
    }


    public boolean usesChoice(McpCaller caller) {
        return preparation.usesChoice(caller.originExecution());
    }


    /**
     * 마지막 선택 방식의 실행이 결제 화면에서 할 일이다. 화면을 읽거나 누를 때, 넘기기를 거절할 때 모두 이 글을 써 서로 다른 말을 하지 않게 한다. 서버는 기록만 알리고
     * 좌석을 잡았는지는 비서가 판단한다. 이전 방식이면 비어 있다.
     */
    public Optional<String> paymentScreenNext(McpCaller caller) {
        if (awaitingResult(caller)) {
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
            case NOT_PURCHASE -> submissions.confirmedSheets(caller.originExecution())
                .map(names -> "이 일에서 이미 확인한 결제가 있다: " + names + ". 앞에 확인한 결제와 같은 주문이면 넘기지 않는다. ").orElse("") + closedPayments(caller) + "구매로 맡은 일이 아니다. 조회만 부탁받았으면 읽은 내용으로 답한다. "
                + "사용자가 구매나 예매를 부탁했으면 " + handPayment();
            case LOOKUP -> "조회만 맡은 일이다. 결제 단추를 누르거나 화면을 넘기지 않고 읽은 내용으로 답한다.";
            case PREPARE_NO_CHOICE -> closedPayments(caller) + "주문서까지만 맡은 일이고 사람이 아직 고르지 않았다. 결제 단추를 누르지 않고, 사용자가 넘겨 달라고 하지 않았으면 화면을 넘기지 않는다. "
                + "좌석이나 자리, 상품을 아직 잡지 않았으면 purchase_candidates 로 후보 카드를 띄워 선택부터 받는다. 이미 주문서까지 왔으면 주문서 상태를 알리고 끝낸다. " + handWhenAsked();
            case PREPARE -> closedPayments(caller) + "주문서까지만 맡은 일이고 사람이 골랐다. 결제 단추를 누르지 않고, 사용자가 넘겨 달라고 하지 않았으면 화면을 넘기지 않는다. "
                + "좌석 고르기처럼 아직 주문서가 아니면 고른 대로 주문서까지 이어 간다. 주문서면 주문서 상태를 알리고 끝낸다. " + handWhenAsked();
            case NO_CHOICE -> submissions.maybeOrdered(caller.originExecution()).orElseGet(() -> closedPayments(caller) + "구매를 맡았지만 사람이 아직 고르고 승인하지 않았다. 좌석이나 자리를 아직 잡지 않았으면 purchase_candidates 로 후보 카드를 띄워 선택부터 받는다. "
                + "이미 잡았으면 화면을 넘겨 사용자가 직접 결제하게 한다. " + handPayment());
            case WAITING -> "후보 카드가 사람을 기다리고 있어 결제 단추를 누르거나 화면을 넘기지 않는다. 조건을 읽으라는 지시를 받았으면 읽은 조건을 purchase_preview_report 로 보고한다. "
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
        return resources.text(BrowserToolText.PURCHASE_CHECKING_NOTICE) + " " + resources.text(BrowserToolText.PURCHASE_CHECKING_NEXT) + ".";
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
        reads.put(caller.executionId(), new Observation(caller.user().id(), screen.tabId(), read.document(), bound,
            read.paymentScreen() || read.authenticationRequired(),
            read.elements().stream().collect(Collectors.toMap(row -> row.get("ref").toString(), ObservedElement::of))));
        if (reads.size() > 1024) {
            Long expired = reads.keySet().iterator().next();
            reads.remove(expired);
            assigned.remove(expired);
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
            var draft = preparation.find(user, caller.originExecution().conversationId(), caller.originExecution().treeRootId(), source, url);
            if (prepared || draft.isPresent()) {
                String document = prepared ? current.productDocument() : screen.read().document();
                return draft.filter(Grant::writable).filter(grant -> Objects.equals(grant.document(), document))
                    .map(grant -> new AssignmentCheck(new Assignment(tab, source, false, document, url), false))
                    .orElse(AssignmentCheck.CHANGED);
            }
        }
        if (current == null || current.plugin()) {
            var grant = grants.find(user, caller.browserTabScope(), source);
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
            .anyMatch(tab -> grants.find(user, scope, tab.id()).isPresent()
                || preparation.active(user) && preparation.find(user, scope.conversationId(), caller.originExecution().treeRootId(), tab.id(), tab.url())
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
        if (allowed.bound() == null || read.paymentScreen() || read.authenticationRequired() || steps.isEmpty()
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
        if (steps.isEmpty() || !observedSteps(caller, screen, steps) || read.authenticationRequired()
            || refs.stream().anyMatch(ref -> read.element(ref).filter(PageRead::delegatable).isEmpty())) {
            return pageChanged();
        }
        var blocked = unready(caller);
        if (blocked.isPresent()) {
            return blocked.get();
        }
        preparation.moving(caller.originExecution(), grant);
        var result = acts.assigned(caller.browserKey(), view, read.screen(refs), steps, log, grant.since(), null);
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


    /**
     * 보낸 결제의 결과를 기다리는 중이면 화면이 어떻든 다시 누르지 말라는 결과다. 다음에 할 일은 {@link #paymentStep} 이 정한다.
     * 페이지 안의 확인을 아직 누를 수 있으면 그 방법도 알린다. 기다리는 결제가 없으면 빈 값이다.
     */
    public Optional<PurchaseActOutcome> checkingOrders(McpCaller caller, ScreenRead screen) {
        PaymentStep step = paymentStep(caller, screen);
        if (step == PaymentStep.NONE) {
            return Optional.empty();
        }
        return Optional.of(checking(resources, step, confirmationNext(caller, screen).orElse("")));
    }


    /**
     * @param step 지금 화면에서 할 다음 일. 기다리는 결제가 있을 때만 부른다
     * @param more 다음 일 뒤에 덧붙일 글
     */
    static PurchaseActOutcome checking(McpBrowserTabDefinitions resources, PaymentStep step, String more) {
        return new PurchaseActOutcome(true, switch (step) {
            case IDENTITY -> Map.of("status", McpBrowserActPlan.CHECKING_ORDERS, McpBrowserActPlan.PAYMENT_WINDOW, true, "message",
                resources.text(BrowserToolText.PURCHASE_WINDOW_MESSAGE) + more);
            case VERIFY -> Map.of("status", McpBrowserActPlan.PAYMENT_HANDOFF, "message", resources.text(BrowserToolText.PURCHASE_VERIFY_MESSAGE) + more);
            case SHEET -> Map.of("status", McpBrowserActPlan.CHECKING_ORDERS, McpBrowserActPlan.ORDER_SHEET, true, "message",
                resources.text(BrowserToolText.PURCHASE_CHECKING_MESSAGE) + more);
            default -> Map.of("status", McpBrowserActPlan.CHECKING_ORDERS, "message", resources.text(BrowserToolText.PURCHASE_CHECKING_MESSAGE) + more);
        });
    }


    /** 보낸 결제의 결과를 기다리는 중인가. 화면을 읽지 못한 답에 다시 누르지 말라고 덧붙일 때 쓴다. */
    public boolean awaitingResult(McpCaller caller) {
        return usesChoice(caller) && submissions.awaitingResult(caller.originExecution());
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
        var checking = checkingOrders(caller, screen);
        if (checking.isPresent()) {
            return checking;
        }
        if (reopeningSheet(caller).isPresent() && !available(caller, screen)) {
            return Optional.empty();
        }
        return unready(caller)
            .or(() -> handedSheetEnded(caller).map(reason -> sheetHanded(new PurchaseSubmissions.SheetHanded("주문서를 이미 사람에게 넘겼다. " + reason))));
    }


    /** 넘긴 화면을 돌려받지 않았거나 주문 내역을 확인하지 않아 결제 단추일 수 있는 것을 누르지 않을 까닭이다. 없으면 비어 있다. */
    private Optional<PurchaseActOutcome> unready(McpCaller caller) {
        try {
            submissions.requireReady(caller.originExecution());
            return Optional.empty();
        } catch (PurchaseSubmissions.NotReady ex) {
            return Optional.of(notReady(caller, ex));
        } catch (PurchaseSubmissions.SheetHanded ex) {
            return Optional.of(sheetHanded(ex));
        }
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
            case PurchaseSubmissions.OrdersUnchecked ex -> Map.of("status", McpBrowserActPlan.PURCHASE_ORDERS_UNCHECKED, "message",
                submissions.checkOrders(caller.originExecution(), ex.order()));
        });
    }


    /** 한 번의 전송과 바로 뒤의 화면만 해당 시도에 연결한다. 응답을 잃으면 인증을 추측하지 않고 내역을 조회한다. */
    public PurchaseActOutcome submit(McpCaller caller, PageActScreen view, List<PageStep> steps, PageActLog log,
        Order order, Function<String, ScreenRead> after) {
        // 보낸 결제는 구매 허락을 거둬 아래 대조에서 늘 어긋난다. 새 번호로 다시 누르라고 답하지 않게 먼저 본다
        var checking = checkingOrders(caller, view.seen());
        if (checking.isPresent()) {
            return checking.get();
        }
        var screen = view.seen();
        var grant = bound(caller, screen, false).orElse(null);
        var refs = steps.stream().map(PageStep::ref).toList();
        if (grant == null || !observed(caller, grant) || !grant.offerId().equals(order.offerId()) || grant.revision() != order.revision()
            || stale(caller, screen, refs) || screen.read().authenticationRequired() || steps.size() != 1 || steps.getFirst().action() != PageStep.Action.CLICK
            || screen.read().element(refs.getFirst()).filter(PageRead::delegatable).isEmpty()) {
            return pageChanged();
        }
        // 제출을 기록하기 전에 읽는다. 여기서 실패하면 누르지 않았고 기록도 남지 않는다
        Set<String> tabsBefore = tabs.tabIds(caller.browserKey()).orElse(null);
        // 누르는 동안 겹친 다른 이동도 드러나게 누르기 전의 횟수를 둔다. 결제 단추가 다른 사이트로 가는 링크면 그 누르기의 한 번만 더한다
        long own = BrowserPageActs.leavesSite(screen, refs) ? 1 : 0;
        Optional<Long> movesBefore = tabs.ledMoves(caller.browserKey()).map(moves -> moves + own);
        long actMark = tabs.watchActs(caller.browserKey());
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
        } catch (PurchaseSubmissions.NotReady ex) {
            return notReady(caller, ex);
        }
        if (claim.isEmpty()) {
            return new PurchaseActOutcome(true, Map.of("status", "price_confirmation_required", "message", "금액이 올라 사람의 확인을 기다린다. 다시 제출하지 않는다."));
        }
        String verify = null;
        boolean fillable = false;
        PageDialogs dialogs = PageDialogs.NONE;
        boolean notSent = false;
        // 이번 응답을 잃으면 앞 제출의 기록으로 판단하지 않게 먼저 지운다
        forgetSubmission(caller);
        try {
            PageActResult result;
            try {
                result = acts.assigned(caller.browserKey(), view, screen.read().screen(refs), steps, log, grant.since(), BrowserScreenLink.SUBMIT);
            } catch (ApiException ex) {
                // 사람이 쥐고 있다는 거절은 조작을 보내기 전에만 나온다. 누른 뒤 화면을 읽다 나온 것은 여기서 받지 않는다
                notSent = ex.code() == ErrorCode.BROWSER_HUMAN_HELD;
                throw ex;
            }
            dialogs = result.toldDialogs();
            notSent = notPressed(result);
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
            allowConfirmation(caller);
            if (result.done() != 1 && dialogs.open() != null) {
                // 누르는 도중 확인 창이 막았다. 제출은 됐을 수 있고, 비서가 그 창에 답할 수 있게 탭을 기억한다
                tabs.paymentPressed(caller.browserKey(), screen);
                paymentOpened(caller, screen, grant, result.openedTabId(), tabsBefore, movesBefore, actMark);
            }
            if (result.done() == 1) {
                String next = result.openedTabId() == null ? grant.tab() : result.openedTabId();
                tabs.paymentPressed(caller.browserKey(), screen);
                fillable = paymentOpened(caller, screen, grant, result.openedTabId(), tabsBefore, movesBefore, actMark);
                var read = after.apply(next);
                dialogs = read == null ? dialogs : dialogs.and(read.dialogs());
                if (!fillable && read != null && next.equals(read.tabId()) && read.read().authenticationRequired()
                    && tabs.screenSince(caller.browserKey()).filter(grant.since()::equals).isPresent()) {
                    verify = next;
                }
            }
        } finally {
            if (notSent) {
                submissions.notSent(caller.originExecution(), claim.get());
            } else {
                submissions.sent(caller.originExecution(), claim.get(), verify);
            }
        }
        if (verify != null) {
            // 그 창을 결제 인증으로 사람에게 넘겼다
            leavePaymentWindow(caller);
        }
        boolean window = windowToFinish(caller);
        // 누른 뒤 뜬 창은 제출이 됐는지 정하지 못한다. 결과 확인은 그대로 하고 창의 글만 더 알린다
        return new PurchaseActOutcome(false, McpBrowserActPlan.withDialogs(resources, Map.of("status", verify == null ? McpBrowserActPlan.CHECKING_ORDERS
            : "verification_required", "message",
            dialogs.open() != null ? resources.text(BrowserToolText.DIALOG_OPEN_PURCHASE_NEXT)
                : window ? WINDOW_OPENED
                    : verify == null ? "browser_page_read 로 지금 화면을 먼저 읽고, 그 결과가 화면을 사람에게 넘기라고 하면 따른다. 주문 내역 확인 전에는 완료로 알리거나 다시 누르지 않는다." + PAGE_CONFIRM
                        : "사람이 결제 인증을 마칠 때까지 기다린다."),
            dialogs));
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


    /** 이 실행이 마지막 선택으로 맡은 구매 화면을 읽었는가. 이 탭의 준비 단계는 읽기 방식만 달라진 같은 번호의 단추를 받는다. */
    public boolean choiceTab(McpCaller caller) {
        return usesChoice(caller) && boundTab(caller);
    }


    /**
     * 읽은 기록의 단일 클릭을 현재 화면의 번호로 옮긴다. 결제와 인증 화면에서는 엄격한 대조를 쓴다. 맡긴 구매 화면과 링크는
     * 번호가 밀리면 옮기지 않고 다시 읽게 한다. 이름과 주소, 둘레 글이 같아도 다른 상품의 것일 수 있다. 결제 제출({@link #submit})은 이 길을 쓰지 않고 읽은 때 그대로인 단추만 누른다.
     */
    public synchronized Optional<ObservedClick> clickRef(McpCaller caller, ScreenRead screen, String ref) {
        Observation seen = reads.get(caller.executionId());
        String changed = documentChange(caller, screen, seen);
        if (changed == null) {
            PageRead read = screen.read();
            boolean exact = unchanged(seen, read, ref);
            ObservedElement target = seen.elements().get(ref);
            boolean guarded = target == null || read.paymentScreen() || read.authenticationRequired();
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
                    String current = matchesNow.getFirst().get("ref").toString();
                    return Optional.of(new ObservedClick(current, true));
                }
                changed = namesNow.isEmpty() ? "kind,label" : namesNow.size() > namesBefore ? "name_count" : "click_key";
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
    private record ObservedElement(String exact, String name, String clickKey, String shown, boolean link,
        int[] marks) {


        /** 어느 칸이 달라졌는지 알리는 이름이다. 요소 번호({@code ref})는 찾은 자리라 비교하지 않는다. */
        private static final List<String> FIELDS = List.of("kind", "label", "href", PageRead.DESTINATION, "toggle", "radio", "checked", "disabled", "readonly", "human_only",
            "reason", "effect", "delegatable", "free_click", "click_kind", "input_type", "selected", "options", "options_truncated", "expanded");
        /** 이름이 같아도 이 앞쪽 칸이 다르면 다른 대상이거나 켜짐 상태가 바뀐 것이다. */
        private static final int TARGET_FIELDS = FIELDS.indexOf("disabled");

        private static ObservedElement of(Map<String, Object> row) {
            return new ObservedElement(exactOf(row), nameOf(row), clickKeyOf(row), shownOf(row.get("kind"), row.get("label")),
                "link".equals(row.get("kind")), marksOf(row));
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
        Optional<Grant> grant = grants.find(userId, scope, tabId);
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
            url = tabs.list(caller.browserKey(), scope).tabs().stream().filter(tab -> tab.id().equals(tabId)).map(CdpTarget::url).findFirst().orElse(null);
        } catch (RuntimeException ex) {
            log.warn("구매 탭 주소를 읽지 못했다 executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.of(pageChanged());
        }
        if (url == null) {
            return Optional.of(pageChanged());
        }
        if (activePreparation) {
            try {
                var restricted = preparation.find(userId, caller.originExecution().conversationId(),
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
        return Optional.of(new PurchaseActOutcome(refused, McpBrowserActPlan.withDialogs(resources, body, result.toldDialogs())));
    }


    /** 읽기용 클릭이 전용 탭의 조작 제한을 우회하지 않게 한다. */
    public boolean restrictFreeClick(McpCaller caller, String tabId, String url) {
        Long userId = caller.user().id();
        return boundTab(caller) || grants.find(userId, caller.browserTabScope(), tabId).isPresent()
            || preparation.active(userId) && preparation.find(userId, caller.originExecution().conversationId(),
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
