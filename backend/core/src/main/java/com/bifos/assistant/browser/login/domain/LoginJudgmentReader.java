package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.shared.util.ModelAnswerJson;
import java.net.IDN;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * 모델이 답한 로그인 판단을 화면 요약과 맞춰 확인한다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」 의 결과 확인).
 *
 * <p>모양이 맞지 않거나, 고른 번호가 요약에 없거나, 번호의 요소 종류가 맞지 않으면 판단 실패라 빈 값이다. 다만 사람에게 보이거나 누를 후보인 목록(단추,
 * 인증번호 요청, 계정, 간편 로그인, 안내 글)과 다시 보내기 단추는 맞지 않는 것만 뺀다. 자체 로그인 칸을 검증했으면 잘못된 제출 번호도 따로 뺀다.
 * 빠진 단추는 카드에 오르지도 눌리지도 않는다.
 * 값을 넣을 칸과 동의 화면은 하나라도 틀리면 판단 전체를 버린다. 간편 로그인 단추의 {@code site} 를 등록 도메인으로 바꾸지 못해도 그 단추만 뺀다. 단추의 쓰임이 목록({@link ButtonUse}) 밖이면 쓰임만 비운다. 고리의 답(넘어가는 중, 서비스, 끝, 스스로 누를 단추)과 화면 이름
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
    /** 판단이 쓴 방식과 안내 한 줄의 글자 수 상한이다. */
    static final int MAX_LINE = 120;
    /** 화면이 묻는 비밀번호가 로그인 비밀번호인지 가르는 단계다. */
    private static final Set<JudgeStage> SECOND_PASSWORD_STAGES = Set.of(JudgeStage.CREDENTIALS, JudgeStage.WRONG, JudgeStage.REJECTED, JudgeStage.HUMAN);
    private static final Set<String> TEXT_INPUTS = Set.of("", "text", "email", "tel");
    private static final Set<String> CODE_INPUTS = Set.of("", "text", "number", "tel");
    private static final Pattern HOST_NAME = Pattern.compile("[\\p{L}\\p{M}\\p{N}.-]+");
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
     * @param dropped 판단은 받았지만 틀린 번호를 뺀 후보 칸의 이름과 틀린 제공자 주소의 개수. 없으면 빈 목록이다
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
            return new Reading(judgment, null, List.copyOf(screen.dropped));
        } catch (Rejected ex) {
            return Reading.rejected(ex.field);
        }
    }


    private static LoginJudgment judgment(JsonNode root, Screen screen) {
        if (!root.isObject() || !root.path("login").isBoolean()) {
            throw new Rejected("login");
        }
        if (!root.path("login").asBoolean()) {
            return LoginJudgment.notLogin(flow(root, List.of(), null, null), screen.shownText(root.path("title")), line(root.path("message")));
        }
        boolean secondPassword = secondPassword(root);
        // 2차 비밀번호 칸은 카드로 받지 않는다. 답이 로그인 칸 단계여도 사람이 화면에서 넣을 단계로 본다
        JudgeStage stage = secondPassword ? JudgeStage.HUMAN : stage(root.path("stage"));
        List<LoginJudgment.Provider> providers = new ArrayList<>();
        int invalidProviderSites = 0;
        for (JsonNode row : array(root.path("providers"), "providers")) {
            if (screen.candidate(row.path("n"), "providers")) {
                Optional<String> providerSite = site(row.path("site"));
                if (providerSite.isPresent()) {
                    providers.add(new LoginJudgment.Provider(row.path("n").asInt(), providerSite.get()));
                } else {
                    invalidProviderSites++;
                }
            }
        }
        if (invalidProviderSites > 0) {
            screen.dropped.add("providers.site=" + invalidProviderSites);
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
        Integer username = screen.optionalElement(root.path("username"), Use.USERNAME, "username");
        // Hermes 가 마지막 답의 `password` 값을 비밀값으로 보고 `***` 로 바꾸므로 다른 이름을 쓴다(hermes/docs/contract/runs-api.md)
        Integer password = secondPassword ? null : screen.optionalElement(root.path("passwordField"), Use.PASSWORD, "passwordField");
        // 입력 전 비활성인 제출 단추는 화면 요약에 없다. 검증한 로그인 칸은 살리고 마지막 칸에서 Enter 로 제출한다.
        boolean credentials = (stage == JudgeStage.CREDENTIALS || stage == JudgeStage.WRONG) && (username != null || password != null);
        Integer submit = credentials ? screen.optionalCandidate(root.path("submit"), "submit")
            : screen.optionalElement(root.path("submit"), Use.PRESS, "submit");
        return new LoginJudgment(true, stage, username, password, submit,
            cut(providers, MAX_PROVIDERS), screen.optionalElement(root.path("code"), Use.CODE, "code"),
            codeRequests, screen.shownTexts(root.path("guide"), "guide", MAX_GUIDE),
            seconds(root.path("remainingSeconds")), flag(root.path("expired"), "expired"), buttons,
            screen.optionalCandidate(root.path("resend"), "resend"), screen.optionalText(root.path("error"), "error"),
            shown, screen.pressables(root.path("accounts"), "accounts", MAX_ACCOUNTS), flag(root.path("blocked"), "blocked"),
            screen.optionalText(root.path("question"), "question"), screen.optionalElement(root.path("answer"), Use.CODE, "answer"), picture,
            screen.keep(root.path("keep"), stage), line(root.path("method")), line(root.path("message")), screen.shownText(root.path("title")),
            flow(root, buttons, stage, signedOutAccount(screen.shownText(root.path("signedOutAccount")), stage, username, password, picture)));
    }


    /**
     * 고리의 경로를 고르는 답이다. 모양이 틀린 칸은 판단을 버리지 않고 없는 것으로 본다. 스스로 누를 단추는 판단이 고른 단추 가운데 쓰임이
     * 이어 가기({@code continue})이거나 {@link #loneCodeRequest} 여야 하고, 아니면 비운다. 답이 어긋나 다시 보내기나 다른 쓰임의 단추일 수 있어도 비운다({@link #clear}).
     * 간편 로그인 단추로도 고른 번호면 비운다({@link #provider}).
     */
    private static LoginJudgment.Flow flow(JsonNode root, List<LoginJudgment.Button> buttons, JudgeStage stage, Integer signedOutAccount) {
        JsonNode auto = root.path("auto");
        Integer pressed = auto.isInt() && clear(root, auto.asInt()) && !provider(root, auto.asInt()) && (buttons.stream().anyMatch(button -> button.n() == auto.asInt() && button.use() == ButtonUse.CONTINUE)
            || (stage == JudgeStage.CODE && loneCodeRequest(root, auto.asInt()))) ? auto.asInt() : null;
        return new LoginJudgment.Flow(root.path("moving").isBoolean() && root.path("moving").asBoolean(), service(root.path("service")),
            root.path("done").isBoolean() && root.path("done").asBoolean(), pressed, pressed == null && !auto.isNull() && !auto.isMissingNode(),
            root.path("pageError").isBoolean() && root.path("pageError").asBoolean(), secondPassword(root), signedOutAccount);
    }


    /** 비밀번호 칸 하나만 묻는 로그인 화면에서만 받는 계정 글 번호다. 아이디 칸이나 보안문자가 함께 있거나 틀렸다는 화면이면 비운다. 화면에 없는 번호도 비운다. */
    private static Integer signedOutAccount(Integer picked, JudgeStage stage, Integer username, Integer password, LoginJudgment.Captcha captcha) {
        return stage == JudgeStage.CREDENTIALS && username == null && password != null && captcha == null ? picked : null;
    }


    /** 로그인 비밀번호가 아닌 비밀번호를 묻는 화면이라는 답인가. 비밀번호 칸을 받을 수 있는 단계와 사람이 풀 단계의 답에만 본다. */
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


    /** 주소가 아닌 호스트 이름만 받고 그 호스트의 등록 도메인으로 맞춘다. 이 값은 제공자 이름표일 뿐 실제 화면 주소의 확인을 대신하지 않는다. */
    private static Optional<String> site(JsonNode value) {
        if (!value.isString()) {
            return Optional.empty();
        }
        String claimed = value.asString().strip().toLowerCase(Locale.ROOT);
        if (!HOST_NAME.matcher(claimed).matches() || claimed.endsWith(".")) {
            return Optional.empty();
        }
        try {
            // IDN 은 호스트 이름의 모양과 길이 확인에만 쓴다. 등록 도메인 계산은 기존 공개 접미사 목록을 쓴다.
            if (IDN.toASCII(claimed, IDN.USE_STD3_ASCII_RULES).length() > 253) {
                return Optional.empty();
            }
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
        return LoginSites.site(claimed).filter(site -> claimed.equals(site) || claimed.endsWith("." + site));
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
        /** 화면과 맞지 않는 번호를 뺀 후보 칸의 이름이다. 번호와 글은 담지 않는다. */
        private final Set<String> dropped = new LinkedHashSet<>();


        Screen(LoginScreenDigest digest) {
            texts = digest.texts().stream().map(LoginScreenDigest.Text::n).collect(Collectors.toSet());
            elements = digest.elements().stream().collect(Collectors.toMap(LoginScreenDigest.Element::n, Function.identity(), (a, b) -> a));
        }


        Integer optionalElement(JsonNode value, Use use, String field) {
            return value.isMissingNode() || value.isNull() ? null : element(value, use, field);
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
                case PRESS -> element.tag().equals("button") || element.tag().equals("a") || (input && BUTTON_INPUTS.contains(element.type()))
                    || element.role().equals("button") || element.role().equals("link");
            };
        }
    }
}
