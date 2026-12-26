package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import com.bifos.assistant.shared.util.ModelAnswerJson;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * 모델이 답한 로그인 판단을 화면 요약과 맞춰 확인한다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」 의 결과 확인).
 *
 * <p>모양이 맞지 않거나, 고른 번호가 요약에 없거나, 번호의 요소 종류가 맞지 않으면 판단 실패라 빈 값이다. 다만 사람에게 보이거나 누를 후보인 목록(단추,
 * 인증번호 요청, 계정, 간편 로그인, 안내 글)과 다시 보내기 단추는 맞지 않는 것만 뺀다. 자체 로그인 칸을 검증했으면 잘못된 제출 번호도 따로 뺀다.
 * 빠진 단추는 카드에 오르지도 눌리지도 않는다.
 * 값을 넣을 칸과 동의 화면은 하나라도 틀리면 판단 전체를 버린다. 간편 로그인 단추의 {@code site} 가 등록 도메인이 아니어도 그 단추만 뺀다. 단추의 쓰임이 목록({@link ButtonUse}) 밖이면 쓰임만 비운다. 고리의 답(넘어가는 중, 서비스, 끝, 스스로 누를 단추)과 화면 이름
 * 글은 모양이 틀려도 판단을 버리지 않고 그 칸만 비운다. 목록은 정한 개수에서 자르고, 남은 초는 0 부터 1800 까지만 받는다.
 * 답 글은 예외와 로그에 넣지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginJudgmentReader {

    /** 받는 답의 글자 수 상한이다. 넘으면 판단 실패다. */
    static final int MAX_ANSWER = 8_000;
    static final int MAX_GUIDE = 3;
    static final int MAX_BUTTONS = 4;
    static final int MAX_CODE_REQUESTS = 3;
    static final int MAX_PROVIDERS = 5;
    static final int MAX_ACCOUNTS = 8;
    static final int MAX_SECONDS = 1800;
    static final int MAX_WAYS = 8;
    /** 코드가 글자마다 나뉜 화면에서 받는 글 덩어리 수의 상한이다. */
    static final int MAX_CODE_TEXTS = 12;
    /** 판단이 쓴 방식과 안내 한 줄의 글자 수 상한이다. */
    static final int MAX_LINE = 120;
    /** 화면이 묻는 비밀번호가 로그인 비밀번호인지 가르는 단계다. */
    private static final Set<JudgeStage> SECOND_PASSWORD_STAGES = Set.of(JudgeStage.CREDENTIALS, JudgeStage.WRONG, JudgeStage.REJECTED, JudgeStage.HUMAN,
        JudgeStage.APPROVAL);
    private static final Set<String> TEXT_INPUTS = Set.of("", "text", "email", "tel");
    private static final Set<String> CODE_INPUTS = Set.of("", "text", "number", "tel");
    private static final Set<String> BUTTON_INPUTS = Set.of("submit", "button", "image");
    /** 유지 선택이 체크 상자나 스위치여야 하는 단계다. 로그인 칸 단계는 로그인 상태 유지, 인증 단계는 기기 기억이다. */
    private static final Set<JudgeStage> KEEP_CHECK_STAGES = Set.of(JudgeStage.CREDENTIALS, JudgeStage.WRONG, JudgeStage.REJECTED, JudgeStage.CODE,
        JudgeStage.APPROVAL);


    /** 요소의 쓰임이다. 번호가 가리키는 요소가 이 쓰임에 맞아야 한다. */
    private enum Use {
        USERNAME,
        PASSWORD,
        CODE,
        PRESS,
        /** 누를 수 있는 요소이거나 탭, 고르기 단추다. */
        OPEN,
        IMAGE
    }


    /**
     * @param answer 판단 실행의 답 글
     * @param digest 판단에 보인 화면 요약
     * @return 확인을 지난 판단. 판단 실패면 빈 값이다
     */
    public static Optional<LoginJudgment> read(String answer, LoginScreenDigest digest) {
        return Optional.ofNullable(reading(answer, digest).judgment());
    }


    /**
     * 답을 읽은 결과다.
     *
     * @param judgment 확인을 지난 판단. 판단 실패면 null 이다
     * @param rejected 판단 실패의 까닭인 칸 이름. 이 클래스가 정한 이름이라 답 글이 섞이지 않는다. 실패가 아니면 null 이다
     * @param dropped 판단은 받았지만 화면과 맞지 않는 번호를 뺀 후보 칸의 이름. 없으면 빈 목록이다
     */
    public record Reading(LoginJudgment judgment, String rejected, List<String> dropped) {

        private static Reading rejected(String field) {
            return new Reading(null, field, List.of());
        }
    }


    /** {@link #read} 와 같되, 실패하면 어느 칸이 거절됐는지, 성공하면 어느 후보 칸에서 번호를 뺐는지 함께 알린다. */
    public static Reading reading(String answer, LoginScreenDigest digest) {
        if (answer == null || answer.length() > MAX_ANSWER) {
            return Reading.rejected("length");
        }
        JsonNode root = ModelAnswerJson.object(answer).orElse(null);
        if (root == null) {
            return Reading.rejected("json");
        }
        try {
            Screen screen = new Screen(digest);
            LoginJudgment judgment = judgment(root, screen);
            // 판단 로그에 글을 남기지 않고, 모델이 생략한 칸과 형식이나 번호가 맞지 않아 버린 칸을 구분한다.
            if (root.hasNonNull("title") && judgment.title() == null) {
                screen.dropped.add(root.path("title").isInt() ? "title.missing" : "title.type");
            }
            if (root.hasNonNull("message") && judgment.message() == null) {
                screen.dropped.add(root.path("message").isString() ? "message.blank" : "message.type");
            }
            LoginJudgment shown = withoutCode(judgment, digest);
            if (!noPayment(root) && (!shown.ways().equals(JudgedWays.NONE) || !shown.presses().isEmpty())) {
                screen.dropped.add("ways.payment");
                shown = shown.withoutWays();
            }
            return new Reading(shown, null, List.copyOf(screen.dropped));
        } catch (Rejected ex) {
            return Reading.rejected(ex.field);
        }
    }


    /**
     * 결제, 송금, 주문, 인출을 승인하는 화면이 아니라고 분명히 답했는가. 그렇다고 했거나 답이 없으면 방법과 코드, QR, 확인 단추를 모두 버린다. 방법이 여럿인
     * 화면의 답은 {@code buttons} 를 비우므로 단추의 쓰임만으로는 결제 화면을 알 수 없다.
     */
    private static boolean noPayment(JsonNode root) {
        return root.path("paymentScreen").isBoolean() && !root.path("paymentScreen").asBoolean();
    }


    /**
     * 앱에 넣을 코드가 든 글을 카드의 다른 글에서 뺀 판단이다. 코드는 카드의 코드 자리에만 보이고, 판단이 쓴 한 줄로 기록이나 알림에 남지 않게 한다. 글자마다
     * 나뉜 코드는 낱글자로 견주면 보통 글까지 걸리므로 이어 붙인 글로 본다.
     */
    private static LoginJudgment withoutCode(LoginJudgment judgment, LoginScreenDigest digest) {
        JudgedWays ways = judgment.ways();
        if (ways.code().isEmpty()) {
            return judgment;
        }
        List<String> parts = ways.code().stream().map(digest::text).flatMap(Optional::stream).map(LoginScreenDigest.Text::text).toList();
        String joined = compact(String.join("", parts));
        UnaryOperator<String> kept = text -> text == null || compact(text).contains(joined) ? null : text;
        return judgment.withoutCode(kept, ways.code());
    }


    private static String compact(String text) {
        return text.replaceAll("[\\s-]", "").toLowerCase(Locale.ROOT);
    }


    private static LoginJudgment judgment(JsonNode root, Screen screen) {
        if (!root.isObject() || !root.path("login").isBoolean()) {
            throw new Rejected("login");
        }
        if (!root.path("login").asBoolean()) {
            return LoginJudgment.notLogin(flow(root, List.of(), null), screen.shownText(root.path("title")), line(root.path("message")));
        }
        boolean secondPassword = secondPassword(root);
        // 2차 비밀번호 칸은 카드로 받지 않는다. 답이 로그인 칸 단계여도 사람이 화면에서 넣을 단계로 본다
        JudgeStage stage = secondPassword ? JudgeStage.HUMAN : stage(root.path("stage"));
        List<LoginJudgment.Provider> providers = new ArrayList<>();
        for (JsonNode row : array(root.path("providers"), "providers")) {
            if (screen.candidate(row.path("n"), "providers")) {
                site(row.path("site")).ifPresent(site -> providers.add(new LoginJudgment.Provider(row.path("n").asInt(), site)));
            }
        }
        JsonNode consent = root.path("consent");
        LoginJudgment.Consent shown = null;
        if (!consent.isNull() && !consent.isMissingNode()) {
            if (!consent.isObject()) {
                throw new Rejected("consent");
            }
            shown = new LoginJudgment.Consent(screen.texts(consent.path("items"), "consent.items"),
                screen.optionalElement(consent.path("allow"), Use.PRESS, "consent.allow"));
        }
        JsonNode captcha = root.path("captcha");
        LoginJudgment.Captcha picture = null;
        if (!captcha.isNull() && !captcha.isMissingNode()) {
            if (!captcha.isObject()) {
                throw new Rejected("captcha");
            }
            picture = new LoginJudgment.Captcha(screen.element(captcha.path("image"), Use.IMAGE, "captcha.image"),
                screen.element(captcha.path("field"), Use.CODE, "captcha.field"), screen.optionalElement(captcha.path("refresh"), Use.PRESS, "captcha.refresh"));
        }
        List<LoginJudgment.Button> buttons = buttons(root.path("buttons"), screen);
        List<Integer> codeRequests = screen.pressables(root.path("codeRequests"), "codeRequests", MAX_CODE_REQUESTS);
        // 비밀번호를 카드로 받을 수 없으므로 아이디 칸만 있는 카드가 되지 않게 아이디 칸도 뺀다
        Integer username = secondPassword ? null : screen.optionalElement(root.path("username"), Use.USERNAME, "username");
        // Hermes 가 마지막 답의 `password` 값을 비밀값으로 보고 `***` 로 바꾸므로 다른 이름을 쓴다(hermes/docs/contract/runs-api.md)
        Integer password = secondPassword ? null : screen.optionalElement(root.path("passwordField"), Use.PASSWORD, "passwordField");
        // 입력 전 비활성인 제출 단추는 화면 요약에 없다. 검증한 로그인 칸은 살리고 마지막 칸에서 Enter 로 제출한다.
        boolean credentials = (stage == JudgeStage.CREDENTIALS || stage == JudgeStage.WRONG) && (username != null || password != null);
        Integer submit = credentials ? screen.optionalCandidate(root.path("submit"), "submit")
            : screen.optionalElement(root.path("submit"), Use.PRESS, "submit");
        Integer code = screen.typedCode(root.path("code"));
        if (stage == JudgeStage.CODE && code == null && root.path("code").isInt() && codeRequests.isEmpty()) {
            // 판단이 고른 칸은 사이트가 코드를 띄운 읽기 전용 칸이다. 사람이 여기에 넣을 번호가 없고 앱에서 이어 가는 화면이다
            stage = JudgeStage.APPROVAL;
        }
        JudgedWays ways = ways(root, screen, cut(providers, MAX_PROVIDERS), username != null || password != null, secondPassword);
        return new LoginJudgment(true, stage, username, password, submit,
            cut(providers, MAX_PROVIDERS), code,
            codeRequests, screen.shownTexts(root.path("guide"), "guide", MAX_GUIDE),
            seconds(root.path("remainingSeconds")), flag(root.path("expired"), "expired"), buttons,
            screen.optionalCandidate(root.path("resend"), "resend"), screen.optionalText(root.path("error"), "error"),
            shown, screen.pressables(root.path("accounts"), "accounts", MAX_ACCOUNTS), flag(root.path("blocked"), "blocked"),
            screen.optionalText(root.path("question"), "question"), screen.optionalElement(root.path("answer"), Use.CODE, "answer"), picture,
            screen.keep(root.path("keep"), stage), line(root.path("method")), line(root.path("message")), screen.shownText(root.path("title")),
            flow(root, buttons, stage), ways, presses(root, screen, ways));
    }


    /**
     * 비서가 눌러도 되는 요소다(스펙 REQ31 의 2026-12-26 개정). 코드나 QR 을 여는 방법 탭, 화면을 가린 안내 창의 닫기, 코드가 보이는
     * 화면의 승인 뒤 확인과 새 코드 받기다. 같은 번호를 제출, 간편 로그인, 동의,
     * 계정 같은 다른 쓰임으로도 적은 답은 어느 쪽이 맞는지 알 수 없어 뺀다. 동의나 계정 고르기를 함께 묻는 화면, 간편 로그인 제공자의 화면, 로그인을 막은 화면이면
     * 모두 뺀다. 다른 사이트로 가는 링크는 같은 로그인 화면의 탭이 아니라 뺀다.
     */
    private static List<Integer> presses(JsonNode root, Screen screen, JudgedWays ways) {
        if (!empty(root.path("consent")) || !root.path("accounts").isEmpty() || root.path("blocked").asBoolean(false)
            || service(root.path("service")) == LoginJudgment.Service.PROVIDER) {
            return List.of();
        }
        Stream<Integer> tabs = ways.options().stream().filter(way -> way.kind().onPhone()).map(JudgedWays.Option::press).filter(Objects::nonNull);
        Stream<Integer> closes = root.path("dismiss").valueStream().filter(n -> screen.opener(n, "dismiss")).map(JsonNode::asInt);
        Stream<Integer> code = root.path("codeButtons").valueStream().filter(n -> screen.candidate(n, "codeButtons")).map(JsonNode::asInt);
        return Stream.of(tabs, closes, code).flatMap(Function.identity()).distinct().filter(n -> {
            boolean alone = screen.staysOnSite(n) && clear(root, n) && !provider(root, n) && !usedElsewhere(root, n);
            if (!alone) {
                screen.dropped.add("presses");
            }
            return alone;
        }).toList();
    }


    /** 답이 {@code n} 을 입력 칸, 제출, 인증번호 요청, 유지, 승인 뒤의 확인으로도 적었는가. */
    private static boolean usedElsewhere(JsonNode root, int n) {
        return Stream.concat(
            Stream.of(root.path("submit"), root.path("username"), root.path("passwordField"), root.path("code"), root.path("answer"), root.path("keep"),
                root.path("confirm").path("n"), root.path("appCode").path("refresh"), root.path("captcha").path("refresh")),
            root.path("codeRequests").valueStream()).anyMatch(value -> !empty(value) && !otherNumber(value, n));
    }


    /**
     * 고를 로그인 방법과 앱에 옮길 코드, QR 이다. 모양이나 번호가 틀린 칸은 판단을 버리지 않고 그 칸만 뺀다. 판단이 방법을 골랐거나 코드나 QR 을 찾았으면
     * 화면에 있는데 목록에서 빠진 방법(찾은 코드와 QR, 고른 아이디 칸, 간편 로그인 단추)을 뒤에 채운다. 둘 다 아니면 방법을 묻지 않는 화면이다.
     */
    private static JudgedWays ways(JsonNode root, Screen screen, List<LoginJudgment.Provider> providers, boolean fields, boolean secondPassword) {
        JsonNode appCode = root.path("appCode");
        List<Integer> code = appCode.path("texts").isArray() ? screen.shownTexts(appCode.path("texts"), "appCode.texts", MAX_CODE_TEXTS) : List.of();
        Integer refresh = screen.optionalCandidate(appCode.path("refresh"), "appCode.refresh");
        Integer qr = screen.optionalImage(root.path("qr"), "qr");
        JudgedWays.Confirm confirm = confirm(root, screen);
        List<JudgedWays.Option> options = new ArrayList<>();
        for (JsonNode row : root.path("ways")) {
            // 이 화면의 비밀번호 칸은 카드로 받을 수 없어 아이디로 하는 방법을 권하지 않는다. 따로 눌러 여는 아이디 탭은 다른 화면이라 남긴다
            way(row, screen, providers).filter(way -> !secondPassword || way.kind() != WayKind.ID || way.press() != null).filter(way -> options.stream().noneMatch(seen -> sameWay(seen, way))).ifPresent(options::add);
        }
        if (options.isEmpty() && code.isEmpty() && refresh == null && qr == null) {
            // 앱에서 마치면 코드와 QR 이 사라지고 이 단추만 남는 화면도 있다
            return confirm == null ? JudgedWays.NONE : new JudgedWays(List.of(), null, List.of(), null, null, confirm);
        }
        List<JudgedWays.Option> shown = new ArrayList<>();
        if (!code.isEmpty() || refresh != null) {
            shown.add(new JudgedWays.Option(WayKind.CODE, null, null, null));
        }
        if (qr != null) {
            shown.add(new JudgedWays.Option(WayKind.QR, null, null, null));
        }
        if (fields) {
            shown.add(new JudgedWays.Option(WayKind.ID, null, null, null));
        }
        providers.forEach(provider -> shown.add(new JudgedWays.Option(WayKind.PROVIDER, provider.n(), null, provider.site())));
        shown.stream().filter(way -> options.stream().noneMatch(seen -> sameWay(seen, way))).forEach(options::add);
        return new JudgedWays(cut(options, MAX_WAYS), line(root.path("whyEasy")), code, refresh, qr, confirm);
    }


    /**
     * 앱에서 마친 뒤 누를 단추다. 누를 수 있는 요소가 아니거나, 답이 같은 번호를 결제, 탈퇴, 다시 보내기 같은 다른 쓰임이나 간편 로그인 단추로도 적었으면
     * null 이다. 끝났다는 답({@code ready})이 분명한 참이 아니면 사람이 알린 뒤에 누르는 단추로 본다.
     */
    private static JudgedWays.Confirm confirm(JsonNode root, Screen screen) {
        JsonNode row = root.path("confirm");
        Integer n = screen.optionalCandidate(row.path("n"), "confirm");
        if (n == null) {
            return null;
        }
        if (!clear(root, n) || provider(root, n)) {
            screen.dropped.add("confirm");
            return null;
        }
        return new JudgedWays.Confirm(n, row.path("ready").isBoolean() && row.path("ready").asBoolean());
    }


    private static boolean sameWay(JudgedWays.Option one, JudgedWays.Option other) {
        return one.kind() == other.kind() && (one.kind() != WayKind.PROVIDER || Objects.equals(one.press(), other.press()));
    }


    /** 방법 한 줄이다. 종류를 모르거나, 누를 번호가 화면에 없거나, 간편 로그인인데 확인한 단추가 아니면 그 줄만 뺀다. */
    private static Optional<JudgedWays.Option> way(JsonNode row, Screen screen, List<LoginJudgment.Provider> providers) {
        Optional<WayKind> kind = Stream.of(WayKind.values()).filter(value -> value.wire().equals(row.path("kind").asString(""))).findFirst();
        if (kind.isEmpty()) {
            screen.dropped.add("ways");
            return Optional.empty();
        }
        JsonNode n = row.path("n");
        Integer text = screen.shownText(row.path("text"));
        if (kind.get() == WayKind.PROVIDER) {
            return providers.stream().filter(provider -> n.isInt() && provider.n() == n.asInt()).findFirst()
                .map(provider -> new JudgedWays.Option(WayKind.PROVIDER, provider.n(), text, provider.site()));
        }
        if (empty(n)) {
            return Optional.of(new JudgedWays.Option(kind.get(), null, text, null));
        }
        if (!screen.opener(n, "ways")) {
            return Optional.empty();
        }
        return Optional.of(new JudgedWays.Option(kind.get(), n.asInt(), text, null));
    }


    /**
     * 고리의 경로를 고르는 답이다. 모양이 틀린 칸은 판단을 버리지 않고 없는 것으로 본다. 스스로 누를 단추는 판단이 고른 단추 가운데 쓰임이
     * 이어 가기({@code continue})이거나 {@link #loneCodeRequest} 여야 하고, 아니면 비운다. 답이 어긋나 다시 보내기나 다른 쓰임의 단추일 수 있어도 비운다({@link #clear}).
     * 간편 로그인 단추로도 고른 번호면 비운다({@link #provider}).
     */
    private static LoginJudgment.Flow flow(JsonNode root, List<LoginJudgment.Button> buttons, JudgeStage stage) {
        JsonNode auto = root.path("auto");
        Integer pressed = auto.isInt() && !root.path("paymentScreen").asBoolean(false) && clear(root, auto.asInt()) && !provider(root, auto.asInt()) && (buttons.stream().anyMatch(button -> button.n() == auto.asInt() && button.use() == ButtonUse.CONTINUE)
            || (stage == JudgeStage.CODE && loneCodeRequest(root, auto.asInt()))) ? auto.asInt() : null;
        return new LoginJudgment.Flow(root.path("moving").isBoolean() && root.path("moving").asBoolean(), service(root.path("service")),
            root.path("done").isBoolean() && root.path("done").asBoolean(), pressed, pressed == null && !auto.isNull() && !auto.isMissingNode(),
            root.path("pageError").isBoolean() && root.path("pageError").asBoolean(), secondPassword(root));
    }


    /** 로그인 비밀번호가 아닌 비밀번호를 묻는 화면이라는 답인가. 비밀번호 칸을 받을 수 있는 단계와 사람이 풀 단계, 앱 승인 단계의 답에만 본다. 앱에 넣을 코드와 결제비밀번호 칸이 한 창에 있으면 앱 승인 단계로 답한다. */
    private static boolean secondPassword(JsonNode root) {
        return root.path("login").asBoolean(false) && root.path("secondPasswordScreen").isBoolean() && root.path("secondPasswordScreen").asBoolean()
            && SECOND_PASSWORD_STAGES.contains(stage(root.path("stage")));
    }


    /**
     * {@code n} 이 이어 가기 말고 다른 쓰임이 아닌 것이 답에서 분명한가. {@code buttons} 의 줄과 {@code codeRequests} 의 번호가 모두 정수이고,
     * {@code resend} 와 쓰임이 이어 가기가 아닌 줄(탈퇴, 결제, 다시 보내기, 모르는 쓰임)은 다른 번호일 때다. 같은 단추를 이어 가기와 탈퇴로 함께 적은 답은
     * 어느 쪽이 맞는지 알 수 없어 누르지 않는다. 정수가 아닌 꼴의 번호는 그 단추일 수 있어, 문자가 뜻하지 않게 다시 가지 않도록 누르지 않는 쪽으로 본다.
     */
    private static boolean clear(JsonNode root, int n) {
        JsonNode resend = root.path("resend");
        if (!empty(resend) && !otherNumber(resend, n)) {
            return false;
        }
        for (JsonNode request : root.path("codeRequests")) {
            if (!request.isInt()) {
                return false;
            }
        }
        for (JsonNode row : root.path("buttons")) {
            JsonNode number = row.isObject() ? row.path("n") : row;
            if (!number.isInt() || (number.asInt() == n && !empty(row.path("use")) && use(row.path("use")) != ButtonUse.CONTINUE)) {
                return false;
            }
        }
        return true;
    }


    /**
     * 답이 {@code n} 을 간편 로그인 단추로도 골랐는가. 기억하지 않은 제공자의 단추를 사람 없이 누르지 않게, 등록 도메인이 틀린 줄을 빼고 상한으로 자르기 전의
     * 답을 본다(스펙 REQ30). 정수가 아닌 꼴의 번호는 그 단추일 수 있어 고른 것으로 본다.
     */
    private static boolean provider(JsonNode root, int n) {
        for (JsonNode row : root.path("providers")) {
            if (!otherNumber(row.isObject() ? row.path("n") : row, n)) {
                return true;
            }
        }
        return false;
    }


    /**
     * {@code n} 이 하나뿐인 인증번호 요청인가. 모델이 그 단추를 {@code buttons} 에 적지 않아도 스스로 누르려는 것이다(스펙 REQ29). 문자가 뜻하지 않게 다시
     * 가지 않도록 상한으로 자르기 전의 답을 본다. {@code codeRequests} 가 그 번호 하나이고 {@code buttons} 에서 쓰임이 적힌 줄은 모두 다른 번호일 때만이다.
     * 번호가 모두 정수이고 다시 보내기가 아닌 것은 {@link #clear} 가 먼저 본다.
     */
    private static boolean loneCodeRequest(JsonNode root, int n) {
        JsonNode requests = root.path("codeRequests");
        if (!requests.isArray() || requests.size() != 1 || requests.get(0).asInt() != n) {
            return false;
        }
        for (JsonNode row : root.path("buttons")) {
            if (!empty(row.path("use")) && !otherNumber(row.path("n"), n)) {
                return false;
            }
        }
        return true;
    }


    private static boolean empty(JsonNode value) {
        return value.isNull() || value.isMissingNode();
    }


    /** 정수로 읽은 번호가 {@code n} 이 아닌가. */
    private static boolean otherNumber(JsonNode value, int n) {
        return value.isInt() && value.asInt() != n;
    }


    private static LoginJudgment.Service service(JsonNode value) {
        if (!value.isString()) {
            return null;
        }
        try {
            return LoginJudgment.Service.valueOf(value.asString().strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }


    /** 판단이 쓴 자유 글 한 줄이다. 글이 아니거나 비었으면 null 이고, 줄바꿈은 빈칸으로 바꾸며 {@value #MAX_LINE}자에서 자른다. */
    static String line(JsonNode value) {
        if (!value.isString()) {
            return null;
        }
        String text = value.asString().replaceAll("\\s+", " ").strip();
        if (text.isEmpty()) {
            return null;
        }
        return text.codePointCount(0, text.length()) <= MAX_LINE ? text : text.substring(0, text.offsetByCodePoints(0, MAX_LINE)).strip();
    }


    /**
     * 단추는 {@code {n, use}} 다. 번호만 온 줄은 쓰임이 없는 단추로 받는다. 누를 수 있는 요소가 아닌 줄은 그 줄만 뺀다. "비밀번호 표시" 가 체크 상자인
     * 로그인 화면에서 판단이 그것을 비밀 값 단추로 적어도 비밀번호 칸의 판단은 살린다.
     */
    private static List<LoginJudgment.Button> buttons(JsonNode value, Screen screen) {
        List<LoginJudgment.Button> found = new ArrayList<>();
        for (JsonNode row : array(value, "buttons")) {
            JsonNode n = row.isObject() ? row.path("n") : row;
            if (screen.candidate(n, "buttons")) {
                found.add(new LoginJudgment.Button(n.asInt(), row.isObject() ? use(row.path("use")) : null));
            }
        }
        return cut(found, MAX_BUTTONS);
    }


    private static ButtonUse use(JsonNode value) {
        if (!value.isString()) {
            return null;
        }
        try {
            return ButtonUse.valueOf(value.asString().strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }


    private static JudgeStage stage(JsonNode value) {
        if (!value.isString()) {
            throw new Rejected("stage");
        }
        try {
            return JudgeStage.valueOf(value.asString().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new Rejected("stage");
        }
    }


    /** 등록 도메인 그대로인 값만 받는다. {@code accounts.example.com} 처럼 그 아래 호스트나 등록 도메인이 아닌 글은 뺀다. */
    private static Optional<String> site(JsonNode value) {
        if (!value.isString()) {
            return Optional.empty();
        }
        String claimed = value.asString().strip().toLowerCase(Locale.ROOT);
        return LoginSites.site(claimed).filter(claimed::equals);
    }


    private static Integer seconds(JsonNode value) {
        return value.isInt() && value.asInt() >= 0 && value.asInt() <= MAX_SECONDS ? value.asInt() : null;
    }


    private static boolean flag(JsonNode value, String field) {
        if (value.isMissingNode() || value.isNull()) {
            return false;
        }
        if (!value.isBoolean()) {
            throw new Rejected(field);
        }
        return value.asBoolean();
    }


    private static List<JsonNode> array(JsonNode value, String field) {
        if (value.isMissingNode() || value.isNull()) {
            return List.of();
        }
        if (!value.isArray()) {
            throw new Rejected(field);
        }
        List<JsonNode> rows = new ArrayList<>();
        value.forEach(rows::add);
        return rows;
    }


    private static <T> List<T> cut(List<T> values, int max) {
        return values.size() <= max ? values : List.copyOf(values.subList(0, max));
    }


    /** 판단 실패다. 거절된 칸의 이름만 담고 답 글을 담지 않는다. */
    private static final class Rejected extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String field;


        Rejected(String field) {
            super("login judgment rejected", null, false, false);
            this.field = field;
        }
    }

    /** 번호로 요약의 글 덩어리와 요소를 찾는다. */
    private static final class Screen {
        private final Set<Integer> texts;
        private final Map<Integer, LoginScreenDigest.Element> elements;
        private final String host;
        /** 화면과 맞지 않는 번호를 뺀 후보 칸의 이름이다. 번호와 글은 담지 않는다. */
        private final Set<String> dropped = new LinkedHashSet<>();


        Screen(LoginScreenDigest digest) {
            texts = digest.texts().stream().map(LoginScreenDigest.Text::n).collect(Collectors.toSet());
            elements = digest.elements().stream().collect(Collectors.toMap(LoginScreenDigest.Element::n, Function.identity(), (a, b) -> a));
            host = digest.host();
        }


        Integer optionalElement(JsonNode value, Use use, String field) {
            return value.isMissingNode() || value.isNull() ? null : element(value, use, field);
        }


        /** 사람이 인증번호를 넣을 칸이다. 읽기 전용 칸이면 넣을 수 없으므로 판단을 버리지 않고 그 칸만 뺀다. */
        Integer typedCode(JsonNode value) {
            Integer found = optionalElement(value, Use.CODE, "code");
            if (found != null && Boolean.TRUE.equals(elements.get(found).readonly())) {
                dropped.add("code.readonly");
                return null;
            }
            return found;
        }


        int element(JsonNode value, Use use, String field) {
            if (!value.isInt() || !fits(elements.get(value.asInt()), use)) {
                throw new Rejected(field);
            }
            return value.asInt();
        }


        /** 요약에 있는 누를 수 있는 요소의 번호인가. 아니면 그 칸에서 번호를 뺐다고 적는다. */
        boolean candidate(JsonNode value, String field) {
            boolean fits = value.isInt() && fits(elements.get(value.asInt()), Use.PRESS);
            if (!fits) {
                dropped.add(field);
            }
            return fits;
        }


        /** 그 요소를 눌러도 이 사이트에 남는가. 링크가 아니거나 갈 곳이 같은 등록 도메인일 때다. */
        boolean staysOnSite(int n) {
            String href = elements.get(n).href();
            return href.isEmpty() || LoginSites.site(href).equals(LoginSites.site(host));
        }


        /** 방법을 여는 탭이나 단추의 번호인가. 아니면 그 칸에서 번호를 뺐다고 적는다. */
        boolean opener(JsonNode value, String field) {
            boolean fits = value.isInt() && fits(elements.get(value.asInt()), Use.OPEN);
            if (!fits) {
                dropped.add(field);
            }
            return fits;
        }


        /** 하나만 고르는 그림이다. 고르지 않았거나 그림이 아니면 null 이다. */
        Integer optionalImage(JsonNode value, String field) {
            if (value.isMissingNode() || value.isNull()) {
                return null;
            }
            if (!value.isInt() || !fits(elements.get(value.asInt()), Use.IMAGE)) {
                dropped.add(field);
                return null;
            }
            return value.asInt();
        }


        /** 하나만 고르는 누를 후보다. 고르지 않았거나 누를 수 있는 요소가 아니면 null 이다. */
        Integer optionalCandidate(JsonNode value, String field) {
            return value.isMissingNode() || value.isNull() || !candidate(value, field) ? null : Integer.valueOf(value.asInt());
        }


        /** 누를 후보 목록이다. 누를 수 있는 요소가 아닌 번호는 그 번호만 뺀다. */
        List<Integer> pressables(JsonNode value, String field, int max) {
            return cut(array(value, field).stream().filter(row -> candidate(row, field)).map(JsonNode::asInt).toList(), max);
        }


        /**
         * 유지 선택의 번호다(docs/features/browser/login-keep/design.md 의 「판단 결과」). 로그인 칸 단계와 인증 단계는 체크 상자나 스위치, 유지 질문
         * 단계는 단추 모양 요소일 때만 받는다. 그 밖의 단계이거나 모양이 맞지 않으면 판단 전체를 버리지 않고 이 칸만 null 이다.
         */
        Integer keep(JsonNode value, JudgeStage stage) {
            if (!value.isInt()) {
                return null;
            }
            LoginScreenDigest.Element element = elements.get(value.asInt());
            if (element == null || element.disabled()) {
                return null;
            }
            boolean fits = KEEP_CHECK_STAGES.contains(stage) ? element.checkbox() : stage == JudgeStage.KEEP_ASK && element.button();
            return fits ? value.asInt() : null;
        }


        /** 보이기만 하는 글 덩어리 번호다. 없거나 요약에 없는 번호면 판단을 버리지 않고 null 이다. */
        Integer shownText(JsonNode value) {
            return value.isInt() && texts.contains(value.asInt()) ? value.asInt() : null;
        }


        /** 보이기만 하는 글 덩어리 목록이다. 요약에 없는 번호는 그 번호만 뺀다. */
        List<Integer> shownTexts(JsonNode value, String field, int max) {
            List<JsonNode> rows = array(value, field);
            List<Integer> found = rows.stream().map(this::shownText).filter(Objects::nonNull).toList();
            if (found.size() < rows.size()) {
                dropped.add(field);
            }
            return cut(found, max);
        }


        Integer optionalText(JsonNode value, String field) {
            if (value.isMissingNode() || value.isNull()) {
                return null;
            }
            if (!value.isInt() || !texts.contains(value.asInt())) {
                throw new Rejected(field);
            }
            return value.asInt();
        }


        /** 하나라도 요약에 없으면 판단 전체를 버리는 글 덩어리 목록이다. 동의 항목에 쓴다. */
        List<Integer> texts(JsonNode value, String field) {
            List<Integer> found = new ArrayList<>();
            for (JsonNode row : array(value, field)) {
                found.add(optionalText(row, field));
            }
            if (found.contains(null)) {
                throw new Rejected(field);
            }
            return found;
        }


        private static boolean fits(LoginScreenDigest.Element element, Use use) {
            if (element == null) {
                return false;
            }
            boolean input = element.tag().equals("input");
            return switch (use) {
                case USERNAME -> input && TEXT_INPUTS.contains(element.type());
                case PASSWORD -> input && element.type().equals("password");
                case CODE -> input && CODE_INPUTS.contains(element.type());
                case IMAGE -> element.image();
                case OPEN -> fits(element, Use.PRESS) || element.role().equals("tab") || element.role().equals("radio") || (input && element.type().equals("radio"));
                case PRESS -> element.tag().equals("button") || element.tag().equals("a") || (input && BUTTON_INPUTS.contains(element.type()))
                    || element.role().equals("button") || element.role().equals("link");
            };
        }
    }
}
