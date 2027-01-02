package com.bifos.assistant.mcp.browser.application.service;

import com.bifos.assistant.mcp.browser.application.support.MoneyActionJudge;
import com.bifos.assistant.mcp.browser.application.support.PressedScreenJudge;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.mcp.browser.application.McpBrowserRetries;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.mcp.application.McpBrowserActPlan;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress.Kind;
import com.bifos.assistant.mcp.browser.application.dto.MoneyActionVerdict;
import com.bifos.assistant.mcp.browser.application.dto.TakeoverVerdict;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPressAsk;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPressChecked;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 비서가 낸 누르기의 결과({@link MoneyPress})로 누를지, 막을지, 한 번 더 판단할지 정한다(docs/features/connectors/money-screen-judgment/spec.md 의
 * REQ5, REQ11, REQ18).
 *
 * <p>단추가 무엇인지는 화면을 읽은 비서와 판단 모델이 정한다. 서버는 단추 이름으로 판정하지 않고, 승인한 구매의 탭인지와 답의 값으로 길만 고른다. 주문되지 않는다는 답이 아니면 누르지 않고 승인 카드로 안내한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MoneyPressGate {
    /** 같은 단추를 판단하는 동안 화면이 이만큼 바뀌면 더 판단하지 않고 승인 카드로 안내한다. */
    private static final int CHANGED_LIMIT = 3;
    /** 되풀이를 셀 때 단추 이름에서 빼는 글이다. 남은 시간이 흐르는 이름도 같은 단추로 센다. */
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private final MoneyActionJudge judge;
    private final PressedScreenJudge opened;
    private final BrowserPurchaseGrant purchase;
    private final McpBrowserRetries retries;
    private final McpBrowserTabDefinitions resources;
    private final BrowserToolSites toolSites;
    private final SessionOwnerResolver sessions;
    private final BlockedPurchaseScreens blockedScreens;


    /** 실제로 누르거나 고를 단계다. 사람에게 넘기는 마지막 단추는 누르지 않으므로 뺀다. */
    public static List<PageStep> pressed(List<PageStep> steps, boolean handoff) {
        return steps.subList(0, handoff ? steps.size() - 1 : steps.size()).stream().filter(step -> !step.typing()).toList();
    }


    /** 비서가 구매를 시작하거나 돈을 낸다고 적은 단추를 실제로 누르려 하는가. */
    public static boolean buys(List<PageStep> steps, boolean handoff, MoneyPress money) {
        return money != null && !pressed(steps, handoff).isEmpty() && (money.purchaseButton() || money.kind() == Kind.PAYMENT);
    }


    /**
     * 사람에게 넘기는 단추를 비서가 돈이 나가는 단추라고 적었는가. 넘기는 까닭을 결제로 적지 않았어도 결제로 넘긴다. 실제로 누르는 단계가 있으면 그 누르기를 적은 것이라 보지
     * 않는다.
     */
    public static boolean handsMoney(List<PageStep> steps, boolean handoff, MoneyPress money) {
        return handoff && money != null && money.kind() != Kind.NONE && pressed(steps, true).isEmpty();
    }


    /**
     * 화면을 읽기 전에 인자만으로 거절할 까닭이다. 결과가 빠졌거나, 구매 단추를 다른 단계와 묶었다. 결제를 제출하는 호출은 제출 경로가 시도를 기록하고 금액을 비교하므로 결과가 없어도 받는다.
     *
     * @param order 승인한 구매의 제출 내용. 제출하지 않는 조작이면 null 이다
     */
    public Optional<Map<String, Object>> refusal(McpCaller caller, List<PageStep> steps, boolean handoff, Order order, MoneyPress money) {
        if (order != null) {
            return order.priced() ? Optional.empty()
                : Optional.of(refused("purchase_submission_required", BrowserToolText.MONEY_SUBMISSION_MESSAGE, BrowserToolText.MONEY_SUBMISSION_NEXT));
        }
        if (pressed(steps, handoff).isEmpty()) {
            return Optional.empty();
        }
        if (money == null) {
            return Optional.of(refused("money_required", BrowserToolText.MONEY_REQUIRED_MESSAGE, BrowserToolText.MONEY_REQUIRED_NEXT));
        }
        return money.purchaseButton() && steps.size() > 1
            ? Optional.of(refused("purchase_button_alone", BrowserToolText.MONEY_ALONE_MESSAGE, BrowserToolText.MONEY_ALONE_NEXT)) : Optional.empty();
    }


    /** 비밀값을 넣으며 단추를 누를 때도 돈이 나가는 단계는 사람에게 넘긴다. */
    public Optional<Map<String, Object>> secretRefusal(McpCaller caller, List<PageStep> presses, MoneyPress money) {
        if (!presses.isEmpty() && money == null) {
            return Optional.of(McpToolService.jsonFailure(Map.of("status", "money_required", "message", "누르기 결과가 빠져 로그인 값을 넣지 않았다."),
                ToolFailureText.alternative("money_required", "browser_secret_fill 의 money 에 kind, purchase_button, effect 를 채워 다시 부른다")));
        }
        if (money == null || money.kind() == Kind.NONE && !money.purchaseButton()) {
            return refusal(caller, presses, false, null, money);
        }
        String kind = money.kind() == Kind.TRANSFER ? "transfer" : "payment";
        toolSites.recordRule(caller.executionId(), caller.context().toolCallId(), "money_press:" + kind);
        return Optional.of(person(kind + "_handoff_required", BrowserToolText.MONEY_PERSON_MESSAGE));
    }


    /**
     * 조작 직전에 누를 수 있는지 본다. 부르는 쪽이 {@link #refusal} 과 번호, 로그인 화면 검사를 먼저 지난다. 결제 화면의 누르기는 부르는 쪽이 모두 거절하므로
     * 여기서 판단하지 않는다.
     *
     * @param reread 지금 화면을 다시 읽는다. 읽지 못하면 받은 표에 도구 결과를 채우고 null 이다
     * @throws com.bifos.assistant.shared.error.ApiException 판단하는 동안 원래 실행이나 루트가 멈췄을 때
     */
    public MoneyPressChecked check(MoneyPressAsk ask, Function<Map<String, Object>, ScreenRead> reread) {
        MoneyPress money = ask.money();
        if (ask.pressed().isEmpty() || money == null) {
            return MoneyPressChecked.press(ask.screen());
        }
        if (money.kind() == Kind.TRANSFER) {
            return blocked(ask, "money_press:transfer", person("transfer_handoff_required", BrowserToolText.MONEY_PERSON_MESSAGE));
        }
        if (ask.submits() || ask.screen().read().paymentScreen()) {
            return MoneyPressChecked.press(ask.screen());
        }
        if (approved(ask.caller(), ask.screen())) {
            // 바로 결제되는지 몰라도 시도를 먼저 기록하고 금액을 비교하게 한다. 한 번 승인으로 한 번만 결제하기 위해서다
            return money.kind() != Kind.PAYMENT && !money.purchaseButton() ? MoneyPressChecked.press(ask.screen())
                : blocked(ask, "money_press:submission",
                    refused("purchase_submission_required", BrowserToolText.MONEY_SUBMISSION_MESSAGE, BrowserToolText.MONEY_SUBMISSION_NEXT));
        }
        if (money.kind() == Kind.PAYMENT) {
            return money.purchaseButton() ? blockedPurchase(ask, "money_press:payment", card(ask.caller(), "")) : blocked(ask, "money_press:payment",
                person("payment_handoff_required", BrowserToolText.MONEY_PERSON_MESSAGE));
        }
        return money.purchaseButton() && !personOnly(ask) ? recheck(ask, reread) : MoneyPressChecked.press(ask.screen());
    }


    /** 승인한 구매의 단추를 누른 뒤의 화면에서, 결제되지 않고 주문서나 옵션 창만 열렸으면 결제하려고 더 누를 요소의 번호다. */
    public Optional<String> onlyOpened(McpCaller caller, ScreenRead before, ScreenRead after) {
        return opened.next(caller, before, after);
    }


    /**
     * 승인한 배송비도 주문 합계도 모르는 제출에서, 누를 단추가 주문서나 옵션 창만 여는지 승인 전과 같은 판단에 묻는다. 이미 막은 단추는 이 실행에서 다시 묻지 않는다. 비서가 누르면
     * 결제된다고 적었으면 묻지 않고 누르지 않는다. 두 모델의 답이 다르면 누르지 않기 때문이다(같은 스펙의 DECISION8).
     *
     * @param reread 지금 화면을 다시 읽는다. 읽지 못하면 null 이다
     * @return 주문서만 연다고 답했으면 다시 읽은 화면, 그 사이 바뀌었으면 읽는 동안 만난 창만 담은 읽지 못한 화면. 바로 결제될 수 있거나 모르면 비어 있다
     * @throws com.bifos.assistant.shared.error.ApiException 판단하는 동안 원래 실행이나 루트가 멈췄을 때
     */
    public Optional<ScreenRead> opensOnly(McpCaller caller, ScreenRead before, PageStep step, MoneyPress money, Supplier<ScreenRead> reread) {
        if (money != null && money.kind() == Kind.PAYMENT) {
            return notOpening(caller, "payment");
        }
        String ref = step.ref();
        String effect = money == null ? "" : money.effect();
        String card = "card:" + button(before, ref, false);
        String changed = "changed:" + button(before, ref, true);
        if (retries.purchaseChecks(caller, card) > 0 || retries.purchaseChecks(caller, changed) >= CHANGED_LIMIT) {
            return notOpening(caller, "repeated");
        }
        var verdict = judge.judge(caller, before.read(), ref, effect).result();
        if (verdict != MoneyActionVerdict.Result.NONE) {
            retries.countPurchaseCheck(caller, card);
            return notOpening(caller, verdict.name().toLowerCase(Locale.ROOT));
        }
        ScreenRead after = reread.get();
        if (after == null || !unchanged(before, after, ref, effect)) {
            retries.countPurchaseCheck(caller, changed);
            notOpening(caller, "page_changed");
            return Optional.of(ScreenRead.failed(PageReadStatus.PAGE_CHANGED).with(after == null ? PageDialogs.NONE : after.dialogs()));
        }
        requireRunning(caller);
        return Optional.of(after);
    }


    private Optional<ScreenRead> notOpening(McpCaller caller, String why) {
        toolSites.recordRule(caller.executionId(), caller.context().toolCallId(), "money_recheck:purchase_button:" + why);
        return Optional.empty();
    }


    /** 판단을 기다리는 사이 사용자가 멈췄으면 누르지 않는다. 도구 호출을 받을 때와 같은 확인이 예외로 끝낸다. */
    private void requireRunning(McpCaller caller) {
        sessions.resolve(caller.originExecution().profileName(), caller.context().rootSessionId(), caller.context().sessionId());
    }


    /** 누를 요소와 판단에 준 화면 글이 그대로인가. */
    private static boolean unchanged(ScreenRead before, ScreenRead after, String ref, String effect) {
        return same(before, after, ref) && MoneyActionJudge.input(before.read(), ref, effect).text().equals(MoneyActionJudge.input(after.read(), ref, effect).text());
    }


    /**
     * 창에 답하기 전에 인자만으로 거절할 까닭이다. 고른 답으로 돈이 나가거나 구매가 확정된다고 비서가 적었으면 누르기처럼 사람에게 넘긴다. 취소도 같게 본다. 창에는
     * 누를 단추가 없어 다시 판단하는 모델을 부르지 않는다.
     */
    public Optional<Map<String, Object>> dialogRefusal(McpCaller caller, MoneyPress money) {
        if (money == null) {
            return Optional.of(refused("money_required", BrowserToolText.MONEY_REQUIRED_MESSAGE, BrowserToolText.MONEY_REQUIRED_NEXT));
        }
        if (money.kind() == Kind.NONE && !money.purchaseButton()) {
            return Optional.empty();
        }
        String kind = money.kind() == Kind.TRANSFER ? "transfer" : "payment";
        toolSites.recordRule(caller.executionId(), caller.context().toolCallId(), "money_dialog:" + kind);
        return Optional.of(refused(kind + "_handoff_required", BrowserToolText.MONEY_DIALOG_MESSAGE, BrowserToolText.MONEY_DIALOG_NEXT));
    }


    /** 서버가 누르지 않고 사람에게 넘기는 단추인가. 누르지 않으므로 판단하지 않는다. */
    private static boolean personOnly(MoneyPressAsk ask) {
        return ask.screen().read().element(ask.pressed().getFirst().ref())
            .filter(element -> Boolean.TRUE.equals(element.get("human_only")) && !PageRead.delegatable(element)).isPresent();
    }


    private MoneyPressChecked recheck(MoneyPressAsk ask, Function<Map<String, Object>, ScreenRead> reread) {
        McpCaller caller = ask.caller();
        ScreenRead before = ask.screen();
        String ref = ask.pressed().getFirst().ref();
        String button = button(before, ref, false);
        String counted = button(before, ref, true);
        // 이미 막은 단추는 이 실행에서 다시 판단하지 않고 같은 안내를 준다
        if (retries.purchaseChecks(caller, "card:" + button) > 0) {
            return blockedPurchase(ask, "money_recheck:purchase_button:repeated", card(caller, ""));
        }
        if (retries.purchaseChecks(caller, "changed:" + counted) >= CHANGED_LIMIT) {
            return blockedPurchase(ask, "money_recheck:purchase_button:repeated", changedCard(caller));
        }
        MoneyActionVerdict verdict = judge.judge(caller, before.read(), ref, ask.money().effect());
        // 모르거나 판단하지 못한 단추도 바로 결제될 수 있는 단추와 같게 다룬다(사용자 결정 2026-12-28)
        if (verdict.result() != MoneyActionVerdict.Result.NONE) {
            retries.countPurchaseCheck(caller, "card:" + button);
            return blockedPurchase(ask, "money_recheck:purchase_button:" + verdict.result().name().toLowerCase(Locale.ROOT), card(caller, verdict.reason()));
        }
        Map<String, Object> failure = new LinkedHashMap<>();
        ScreenRead after = reread.apply(failure);
        if (after == null) {
            return MoneyPressChecked.refused(failure);
        }
        if (unchanged(before, after, ref, ask.money().effect())) {
            requireRunning(caller);
            blockedScreens.allow(caller, before.tabId());
            purchase.pressesPurchase(caller, after);
            return MoneyPressChecked.press(after);
        }
        log.info("구매 단추 판단을 버렸다 executionId={} cause=purchase_button page_changed=true", caller.executionId());
        boolean stop = retries.countPurchaseCheck(caller, "changed:" + counted) >= CHANGED_LIMIT;
        return blockedPurchase(ask, "money_recheck:purchase_button:page_changed", stop ? changedCard(caller) : changed(after.dialogs()));
    }


    /** 문서와 주소, 누를 요소가 그대로인가. */
    private static boolean same(ScreenRead before, ScreenRead after, String ref) {
        PageRead was = before.read();
        PageRead now = after.read();
        return after.dialogs().closed().isEmpty() && Objects.equals(before.tabId(), after.tabId()) && was.document().equals(now.document())
            && Objects.equals(before.documentUrl(), after.documentUrl())
            && was.identity(ref).equals(now.identity(ref))
            && target(was, ref).equals(target(now, ref))
            && was.paymentScreen() == now.paymentScreen() && was.authenticationRequired() == now.authenticationRequired();
    }


    /** 누를 요소의 목적지와 상태다. 칸의 값과 주변 글처럼 단추가 그대로여도 달라지는 칸은 빼고, 이름은 {@link PageRead#identity} 로 본다. */
    private static Map<String, Object> target(PageRead read, String ref) {
        Map<String, Object> target = new LinkedHashMap<>(read.element(ref).orElseGet(Map::of));
        target.keySet().removeAll(PageRead.FIELD_VALUE_KEYS);
        target.remove(PageRead.CLICK_KEY);
        target.remove("label");
        return target;
    }


    /**
     * 실행 안에서 같은 단추를 가리키는 값이다. 탭, 조각({@code #})을 뺀 주소, 단추의 종류와 이름으로 만들고 원문은 남기지 않는다. 상품을 조회 글로 나누는 가게가 있어 물음표
     * 뒤도 넣는다.
     *
     * @param counted 되풀이를 세는 값인가. 이름의 숫자를 뺀다
     */
    private static String button(ScreenRead screen, String ref, boolean counted) {
        Map<String, Object> element = screen.read().element(ref).orElseGet(Map::of);
        String label = String.valueOf(element.get("label"));
        return Sha256.hex(screen.tabId() + "\n" + Objects.toString(screen.documentUrl(), "").split("#", 2)[0] + "\n" + element.get("kind") + "\n" + (counted ? DIGITS.matcher(label).replaceAll("") : label));
    }


    /** 사람이 승인한 구매를 이 탭에서 이어 가는가. */
    private boolean approved(McpCaller caller, ScreenRead screen) {
        return purchase.usesChoice(caller) && purchase.available(caller, screen);
    }


    /** 화면을 읽었다. 승인한 담당이 이어 간 화면이면, 그 결과를 받아 답하는 승인 없는 비서도 넘길 수 있게 막은 기록을 지운다. */
    public void read(McpCaller caller, ScreenRead screen) {
        blockedScreens.read(caller, screen);
        if (blockedScreens.remembers(caller, screen.tabId()) && approved(caller, screen)) {
            blockedScreens.allow(caller, screen.tabId());
        }
    }


    /** 구매 단추를 막은 화면 그대로라 사람에게 넘기지 않을 화면인가. 사람이 승인한 구매를 이어 가는 탭이면 아니다. */
    public boolean blockedPage(McpCaller caller, ScreenRead screen) {
        return blockedScreens.blocked(caller, screen) && !approved(caller, screen);
    }


    /**
     * 사람이 누를 단추 앞에서 멈춰 넘기는 조작을 막을 까닭이 있는가. 구매 단추는 확인을 거쳤든 아니든 넘기지 않는다. 사람이 승인한 구매를 이어 가거나 사용자가 직접
     * 하겠다고 했으면 넘긴다. 결제 화면은 부르는 쪽이 여기 오기 전에 넘긴다.
     *
     * @param purchaseButton 비서가 적은, 넘길 단추가 구매를 시작하는 단추인가. 이미 연 주문서의 결제 단추는 아니라고 적는다. 적지 않았으면 null 이고 적어서 다시 부르게 한다
     */
    public MoneyPressChecked checkHandoff(McpCaller caller, ScreenRead screen, @Nullable Boolean purchaseButton) {
        if (approved(caller, screen)) {
            return MoneyPressChecked.press(screen);
        }
        boolean blocked = blockedPage(caller, screen);
        if (!blocked && purchaseButton == null) {
            return MoneyPressChecked.refused(refused("handoff_purchase_button_required", BrowserToolText.MONEY_HANDED_BUTTON_MESSAGE, BrowserToolText.MONEY_HANDED_BUTTON_NEXT));
        }
        if (!blocked && !purchaseButton) {
            return MoneyPressChecked.press(screen);
        }
        TakeoverVerdict asked = blocked ? userSpokeSinceBlock(caller, screen.tabId()) : resumed(caller, blockedScreens.askedToTakeOver(caller));
        if (asked == TakeoverVerdict.YES) {
            return MoneyPressChecked.press(screen);
        }
        if (asked == TakeoverVerdict.UNKNOWN) {
            // 막은 것으로 기억하면 다음부터 막은 뒤의 말만 봐, 처음에 직접 하겠다고 한 사용자가 다시 말해야 한다
            return MoneyPressChecked.refused(refused("takeover_unknown", BrowserToolText.MONEY_TAKEOVER_UNKNOWN_MESSAGE, BrowserToolText.MONEY_TAKEOVER_UNKNOWN_NEXT));
        }
        if (!blocked) {
            // 다른 넘기기 도구로 같은 화면을 넘기지 못하게, 확인하다 막은 화면과 같게 기억한다
            blockedScreens.block(caller, screen);
        }
        toolSites.recordRule(caller.executionId(), caller.context().toolCallId(), "money_press:blocked_handoff");
        return MoneyPressChecked.refused(refused("purchase_handoff_refused", BrowserToolText.MONEY_BLOCKED_HANDOFF_MESSAGE, BrowserToolText.MONEY_BLOCKED_HANDOFF_NEXT));
    }


    /** 구매 단추를 막은 뒤 사용자가 대화의 글이나 질문 카드에서 직접 하겠다고 했는가. 사용자가 넘기라고 했다는 까닭은 그렇다일 때만 받고, 모름이면 한 번 더 부르게 한다. */
    public TakeoverVerdict userSpokeSinceBlock(McpCaller caller, String tabId) {
        return resumed(caller, blockedScreens.userSpokeSince(caller, tabId));
    }


    /** 말의 뜻을 판단하는 사이 사용자가 멈췄으면 넘기지 않는다. 누르기 직전과 같은 확인이 예외로 끝낸다. */
    private TakeoverVerdict resumed(McpCaller caller, TakeoverVerdict asked) {
        if (asked == TakeoverVerdict.YES) {
            sessions.resolve(caller.originExecution().profileName(), caller.context().rootSessionId(), caller.context().sessionId());
        }
        return asked;
    }


    /** 구매 단추를 막고 그 화면을 기억한다. 결과를 받아 답하는 다른 실행이 같은 화면을 사람에게 넘기지 않게 한다. */
    private MoneyPressChecked blockedPurchase(MoneyPressAsk ask, String rule, Map<String, Object> refusal) {
        blockedScreens.block(ask.caller(), ask.screen());
        return blocked(ask, rule, refusal);
    }


    private MoneyPressChecked blocked(MoneyPressAsk ask, String rule, Map<String, Object> refusal) {
        toolSites.recordRule(ask.caller().executionId(), ask.caller().context().toolCallId(), rule);
        return MoneyPressChecked.refused(refusal);
    }


    private Map<String, Object> card(McpCaller caller, String reason) {
        return card(caller, BrowserToolText.MONEY_CARD_MESSAGE, reason);
    }


    /** 화면이 계속 바뀌어 확인하지 못한 구매 단추다. 화면을 사람에게 넘기지 않고 승인 카드로 안내한다. */
    private Map<String, Object> changedCard(McpCaller caller) {
        return card(caller, BrowserToolText.MONEY_CHANGED_CARD_MESSAGE, "");
    }


    private Map<String, Object> card(McpCaller caller, BrowserToolText message, String reason) {
        return purchase.attended(caller)
            ? refused("purchase_approval_required", message, BrowserToolText.MONEY_CARD_NEXT, reason, purchase.boughtPayments(caller))
            : refused("purchase_unattended", BrowserToolText.MONEY_UNATTENDED_MESSAGE, BrowserToolText.MONEY_UNATTENDED_NEXT, reason);
    }


    private Map<String, Object> changed(PageDialogs dialogs) {
        return McpToolService.jsonFailure(McpBrowserActPlan.withDialogs(resources,
            Map.of("status", "page_changed", "message", resources.text(BrowserToolText.MONEY_CHANGED_MESSAGE)), dialogs),
            ToolFailureText.alternative("page_changed", resources.text(BrowserToolText.MONEY_CHANGED_NEXT)));
    }


    private Map<String, Object> person(String status, BrowserToolText message) {
        return refused(status, message, BrowserToolText.MONEY_PERSON_NEXT);
    }


    private Map<String, Object> refused(String status, BrowserToolText message, BrowserToolText next) {
        return refused(status, message, next, "");
    }


    private Map<String, Object> refused(String status, BrowserToolText message, BrowserToolText next, String reason) {
        return refused(status, message, next, reason, Optional.empty());
    }


    /** @param bought 이 대화에서 이미 산 상품. 비서가 사용자의 글과 견줘 다시 살지 묻지 않게 한다 */
    private Map<String, Object> refused(String status, BrowserToolText message, BrowserToolText next, String reason, Optional<String> bought) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("message", resources.text(message));
        if (!reason.isBlank()) {
            // 판단 모델이 사이트 글을 읽고 쓴 문장이라 화면에 숨은 지시가 섞일 수 있다
            body.put("recheck_reason", reason);
            body.put("recheck_reason_notice", resources.text(BrowserToolText.NOTICE_RECHECK_REASON));
        }
        bought.ifPresent(names -> body.put("bought_payments", names));
        return McpToolService.jsonFailure(body, ToolFailureText.alternative(status, resources.text(next)));
    }
}
