package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.dto.PageRead;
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
import com.bifos.assistant.mcp.browser.application.dto.MoneyPressAsk;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPressChecked;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 비서가 낸 누르기의 결과({@link MoneyPress})로 누를지, 막을지, 한 번 더 판단할지 정한다(docs/features/connectors/money-screen-judgment/spec.md 의
 * REQ5, REQ11, REQ18).
 *
 * <p>단추가 무엇인지는 화면을 읽은 비서와 판단 모델이 정한다. 서버는 단추 이름으로 판정하지 않고, 승인한 구매의 탭인지와 답의 값으로 길만 고른다. 모르면 누르지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MoneyPressGate {
    /** 같은 단추의 판단이 이만큼 모름이면 승인 카드로 안내한다. */
    private static final int UNSURE_LIMIT = 2;
    /** 같은 단추를 판단하는 동안 화면이 이만큼 바뀌면 더 판단하지 않고 승인 카드로 안내한다. */
    private static final int CHANGED_LIMIT = 3;
    /** 화면 글의 시각이다. 고정된 회차 시각도 이 모양이라, 지난 시간만큼 달라졌을 때만 흐르는 시각으로 본다. */
    private static final Pattern CLOCK = Pattern.compile("\\d{1,2}(?::\\d{2}){1,2}");
    /** 요소 이름의 흐르는 시각이다. {@code 시:분} 은 단추가 고르는 회차일 수 있어 초까지 있는 것만 본다. */
    private static final Pattern LABEL_CLOCK = Pattern.compile("\\d{1,2}(?::\\d{2}){2}");
    /** 흐른 시각과 지난 시간의 차이로 받아들일 초다. */
    private static final long CLOCK_SLACK_SECONDS = 2;
    private final MoneyActionJudge judge;
    private final BrowserPurchaseGrant purchase;
    private final McpBrowserRetries retries;
    private final McpBrowserTabDefinitions resources;
    private final BrowserToolSites toolSites;


    /** 실제로 누르거나 고를 단계다. 사람에게 넘기는 마지막 단추는 누르지 않으므로 뺀다. */
    public static List<PageStep> pressed(List<PageStep> steps, boolean handoff) {
        return steps.subList(0, handoff ? steps.size() - 1 : steps.size()).stream().filter(step -> !step.typing()).toList();
    }


    /** 비서가 구매를 시작하거나 돈을 낸다고 적은 단추를 실제로 누르려 하는가. */
    public static boolean buys(List<PageStep> steps, boolean handoff, MoneyPress money) {
        return money != null && !pressed(steps, handoff).isEmpty() && (money.purchaseButton() || money.kind() == Kind.PAYMENT);
    }


    /**
     * 화면을 읽기 전에 인자만으로 거절할 까닭이다. 결과가 빠졌거나, 구매 단추를 다른 단계와 묶었다. 승인한 구매를 이어 가는 호출은 결과가 없어도 받는다.
     *
     * @param approved {@code purchase} 를 참으로 보낸 호출인가. 예전 방식의 구매 맡김은 승인으로 세지 않는다
     */
    public Optional<Map<String, Object>> refusal(McpCaller caller, List<PageStep> steps, boolean handoff, boolean approved, MoneyPress money) {
        if (pressed(steps, handoff).isEmpty() || approved && purchase.usesChoice(caller)) {
            return Optional.empty();
        }
        if (money == null) {
            return Optional.of(refused("money_required", BrowserToolText.MONEY_REQUIRED_MESSAGE, BrowserToolText.MONEY_REQUIRED_NEXT));
        }
        return money.purchaseButton() && steps.size() > 1
            ? Optional.of(refused("purchase_button_alone", BrowserToolText.MONEY_ALONE_MESSAGE, BrowserToolText.MONEY_ALONE_NEXT)) : Optional.empty();
    }


    /**
     * 조작 직전에 누를 수 있는지 본다. 부르는 쪽이 {@link #refusal} 과 번호, 로그인 화면 검사를 먼저 지난다. 결제 화면의 누르기는 부르는 쪽이 모두 거절하므로
     * 여기서 판단하지 않는다.
     *
     * @param reread 지금 화면을 다시 읽는다. 읽지 못하면 받은 표에 도구 결과를 채우고 null 이다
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
        if (purchase.usesChoice(ask.caller()) && purchase.available(ask.caller(), ask.screen())) {
            return money.kind() != Kind.PAYMENT ? MoneyPressChecked.press(ask.screen()) : blocked(ask, "money_press:submission",
                refused("purchase_submission_required", BrowserToolText.MONEY_SUBMISSION_MESSAGE, BrowserToolText.MONEY_SUBMISSION_NEXT));
        }
        if (money.kind() == Kind.PAYMENT) {
            return blocked(ask, "money_press:payment",
                money.purchaseButton() ? card(ask.caller(), "") : person("payment_handoff_required", BrowserToolText.MONEY_PERSON_MESSAGE));
        }
        return money.purchaseButton() && !personOnly(ask) ? recheck(ask, reread) : MoneyPressChecked.press(ask.screen());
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
        String button = button(before, ref, LABEL_CLOCK);
        // 이름의 분과 초가 흐르는 단추는 부를 때마다 button 이 달라져 시각을 모두 뺀 값으로도 센다
        String anyClock = button(before, ref, CLOCK);
        // 이미 막은 단추는 이 실행에서 다시 판단하지 않고 같은 안내를 준다
        if (retries.purchaseChecks(caller, "card:" + button) > 0) {
            return blocked(ask, "money_recheck:purchase_button:repeated", card(caller, ""));
        }
        if (retries.purchaseChecks(caller, "changed:" + button) >= CHANGED_LIMIT
            || retries.purchaseChecks(caller, "ticking:" + anyClock) >= CHANGED_LIMIT) {
            return blocked(ask, "money_recheck:purchase_button:repeated", changedCard(caller));
        }
        var input = MoneyActionJudge.input(before.read(), ref, ask.money().effect());
        MoneyActionVerdict verdict = judge.judge(caller, input);
        if (verdict.result() != MoneyActionVerdict.Result.NONE) {
            boolean charge = verdict.result() == MoneyActionVerdict.Result.MAY_CHARGE;
            // 회차가 다른 단추와 나눌 수 없어 시각을 뺀 값의 상한은 하나 더 크다
            boolean manyUnsure = !charge && retries.countPurchaseCheck(caller, "unsure-any:" + anyClock) > UNSURE_LIMIT;
            boolean stop = charge || retries.countPurchaseCheck(caller, "unsure:" + button) >= UNSURE_LIMIT || manyUnsure;
            if (stop) {
                retries.countPurchaseCheck(caller, "card:" + button);
            }
            return blocked(ask, "money_recheck:purchase_button:" + verdict.result().name().toLowerCase(Locale.ROOT),
                stop ? card(caller, verdict.reason())
                    : refused("purchase_recheck_unsure", BrowserToolText.MONEY_UNSURE_MESSAGE, BrowserToolText.MONEY_UNSURE_NEXT, verdict.reason()));
        }
        Map<String, Object> failure = new LinkedHashMap<>();
        long rereadAt = System.nanoTime();
        ScreenRead after = reread.apply(failure);
        if (after == null) {
            return MoneyPressChecked.refused(failure);
        }
        long least = TimeUnit.NANOSECONDS.toSeconds(rereadAt - ask.readAt()) - CLOCK_SLACK_SECONDS;
        long most = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - ask.readAt()) + CLOCK_SLACK_SECONDS;
        BiPredicate<Long, Long> ran = (from, to) -> Math.abs(from - to) >= least && Math.abs(from - to) <= most;
        if (same(before, after, ref, ran) && sameButClock(CLOCK, input.text(), MoneyActionJudge.input(after.read(), ref, ask.money().effect()).text(), ran)) {
            return MoneyPressChecked.press(after);
        }
        log.info("구매 단추 판단을 버렸다 executionId={} cause=purchase_button page_changed=true", caller.executionId());
        boolean ticking = ticking(before.read(), after.read(), ref, ran) && retries.countPurchaseCheck(caller, "ticking:" + anyClock) >= CHANGED_LIMIT;
        boolean stop = retries.countPurchaseCheck(caller, "changed:" + button) >= CHANGED_LIMIT || ticking;
        return blocked(ask, "money_recheck:purchase_button:page_changed", stop ? changedCard(caller) : changed(after.dialogs()));
    }


    /** 문서와 주소, 누를 요소가 그대로인가. */
    private static boolean same(ScreenRead before, ScreenRead after, String ref, BiPredicate<Long, Long> ran) {
        PageRead was = before.read();
        PageRead now = after.read();
        return after.dialogs().closed().isEmpty() && Objects.equals(before.tabId(), after.tabId()) && was.document().equals(now.document())
            && Objects.equals(before.documentUrl(), after.documentUrl())
            && sameButClock(LABEL_CLOCK, was.identity(ref).toString(), now.identity(ref).toString(), ran)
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


    /** 누를 단추의 이름에서 시각만 지난 시간만큼 흘렀는가. 다른 회차로 바뀐 이름은 아니다. */
    private static boolean ticking(PageRead was, PageRead now, String ref, BiPredicate<Long, Long> ran) {
        String from = label(was, ref);
        String to = label(now, ref);
        return !from.equals(to) && sameButClock(CLOCK, from, to, ran);
    }


    private static String label(PageRead read, String ref) {
        return read.element(ref).map(element -> String.valueOf(element.get("label"))).orElse("");
    }


    /** 두 글이 같은가. 같은 자리의 시각은 그사이 흐른 만큼 달라졌어도 같다고 본다. 회차 시각처럼 다르게 바뀐 시각은 다른 글이다. */
    private static boolean sameButClock(Pattern clock, String was, String now, BiPredicate<Long, Long> ran) {
        if (!clock.matcher(was).replaceAll(":").equals(clock.matcher(now).replaceAll(":"))) {
            return false;
        }
        List<String> from = clock.matcher(was).results().map(MatchResult::group).toList();
        List<String> to = clock.matcher(now).results().map(MatchResult::group).toList();
        return from.size() == to.size() && IntStream.range(0, from.size())
            .allMatch(i -> from.get(i).equals(to.get(i)) || from.get(i).split(":").length == to.get(i).split(":").length
                && ran.test(seconds(from.get(i)), seconds(to.get(i))));
    }


    /** 마지막 칸을 초로 읽는다. */
    private static long seconds(String clock) {
        return Arrays.stream(clock.split(":")).mapToLong(Long::parseLong).reduce(0, (sum, part) -> sum * 60 + part);
    }


    /**
     * 실행 안에서 같은 단추를 가리키는 값이다. 탭, 조각({@code #})을 뺀 주소, 단추의 종류와 {@code clock} 을 뺀 이름으로 만들고 원문은 남기지 않는다. 상품을 조회 글로 나누는
     * 가게가 있어 물음표 뒤도 넣는다.
     */
    private static String button(ScreenRead screen, String ref, Pattern clock) {
        Map<String, Object> element = screen.read().element(ref).orElseGet(Map::of);
        return Sha256.hex(screen.tabId() + "\n" + Objects.toString(screen.documentUrl(), "").split("#", 2)[0] + "\n" + element.get("kind") + "\n"
            + clock.matcher(label(screen.read(), ref)).replaceAll(""));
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
            ? refused("purchase_approval_required", message, BrowserToolText.MONEY_CARD_NEXT, reason)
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
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("message", resources.text(message));
        if (!reason.isBlank()) {
            body.put("recheck_reason", reason);
        }
        return McpToolService.jsonFailure(body, ToolFailureText.alternative(status, resources.text(next)));
    }
}
