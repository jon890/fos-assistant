package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 모델이 답한 로그인 판단을 화면 요약과 맞춰 확인한다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」 의 결과 확인).
 *
 * <p>모양이 맞지 않거나, 고른 번호가 요약에 없거나, 번호의 요소 종류가 맞지 않으면 판단 실패라 빈 값이다. 간편 로그인 단추의 {@code site} 가 등록 도메인이
 * 아니면 그 단추만 뺀다. 승인 단추의 쓰임이 목록({@link ButtonUse}) 밖이면 쓰임만 비운다. 목록은 정한 개수에서 자르고, 남은 초는 0 부터 1800 까지만 받는다.
 * 답 글은 예외와 로그에 넣지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginJudgmentReader {

    /** 받는 답의 글자 수 상한이다. 넘으면 판단 실패다. */
    static final int MAX_ANSWER = 8_000;
    static final int MAX_GUIDE = 3;
    /** 카드에 보일 "무엇이 떴나" 말의 최대 글자 수다. */
    static final int MAX_SEEN = 20;
    static final int MAX_BUTTONS = 4;
    static final int MAX_CODE_REQUESTS = 3;
    static final int MAX_PROVIDERS = 5;
    static final int MAX_ACCOUNTS = 8;
    static final int MAX_SECONDS = 1800;
    private static final JsonMapper JSON = JsonMapper.builder().build();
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
        IMAGE
    }


    /**
     * @param answer 판단 실행의 답 글
     * @param digest 판단에 보인 화면 요약
     * @return 확인을 지난 판단. 판단 실패면 빈 값이다
     */
    public static Optional<LoginJudgment> read(String answer, LoginScreenDigest digest) {
        if (answer == null || answer.length() > MAX_ANSWER) {
            return Optional.empty();
        }
        int start = answer.indexOf('{');
        int end = answer.lastIndexOf('}');
        if (start < 0 || end < start) {
            return Optional.empty();
        }
        JsonNode root;
        try {
            root = JSON.readTree(answer.substring(start, end + 1));
        } catch (JacksonException ex) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(judgment(root, new Screen(digest)));
        } catch (Rejected ex) {
            return Optional.empty();
        }
    }


    private static LoginJudgment judgment(JsonNode root, Screen screen) {
        if (!root.isObject() || !root.path("login").isBoolean()) {
            throw new Rejected();
        }
        if (!root.path("login").asBoolean()) {
            return LoginJudgment.notLogin();
        }
        JudgeStage stage = stage(root.path("stage"));
        List<LoginJudgment.Provider> providers = new ArrayList<>();
        for (JsonNode row : array(root.path("providers"))) {
            int n = screen.element(row.path("n"), Use.PRESS);
            site(row.path("site")).ifPresent(site -> providers.add(new LoginJudgment.Provider(n, site)));
        }
        JsonNode consent = root.path("consent");
        LoginJudgment.Consent shown = null;
        if (!consent.isNull() && !consent.isMissingNode()) {
            if (!consent.isObject()) {
                throw new Rejected();
            }
            shown = new LoginJudgment.Consent(screen.texts(consent.path("items"), Integer.MAX_VALUE),
                screen.optionalElement(consent.path("allow"), Use.PRESS));
        }
        JsonNode captcha = root.path("captcha");
        LoginJudgment.Captcha picture = null;
        if (!captcha.isNull() && !captcha.isMissingNode()) {
            if (!captcha.isObject()) {
                throw new Rejected();
            }
            picture = new LoginJudgment.Captcha(screen.element(captcha.path("image"), Use.IMAGE), screen.element(captcha.path("field"), Use.CODE),
                screen.optionalElement(captcha.path("refresh"), Use.PRESS));
        }
        return new LoginJudgment(true, stage, screen.optionalElement(root.path("username"), Use.USERNAME),
            screen.optionalElement(root.path("password"), Use.PASSWORD), screen.optionalElement(root.path("submit"), Use.PRESS), cut(providers, MAX_PROVIDERS),
            screen.optionalElement(root.path("code"), Use.CODE), screen.elements(root.path("codeRequests"), Use.PRESS, MAX_CODE_REQUESTS),
            screen.texts(root.path("guide"), MAX_GUIDE), seconds(root.path("remainingSeconds")), flag(root.path("expired")),
            buttons(root.path("buttons"), screen), screen.optionalElement(root.path("resend"), Use.PRESS),
            screen.optionalText(root.path("error")), shown, screen.elements(root.path("accounts"), Use.PRESS, MAX_ACCOUNTS), flag(root.path("blocked")),
            screen.optionalText(root.path("question")), screen.optionalElement(root.path("answer"), Use.CODE), picture,
            screen.keep(root.path("keep"), stage), stage == JudgeStage.HUMAN ? seen(root.path("seen")) : null);
    }


    /**
     * 사람이 풀어야 하는 화면에 무엇이 떴는지 판단 모델이 쓴 말이다. 카드가 "<사이트> 화면에 <말>이 떴어요" 로 쓴다. 글자가 아니거나, 줄바꿈을 빼고 20자를
     * 넘거나, 숫자나 꺾쇠, 주소 글자가 들면 쓰지 않는다. 화면 값(아이디, 번호)과 끼워 넣은 글이 카드에 나가지 않게 하려는 것이다. 틀려도 판단 전체는 버리지 않는다.
     */
    static String seen(JsonNode value) {
        if (!value.isTextual()) {
            return null;
        }
        String line = value.asText().replaceAll("\\s+", " ").strip();
        boolean plain = !line.isEmpty() && line.length() <= MAX_SEEN && line.chars().noneMatch(c -> Character.isDigit(c) || "<>{}[]/\\@:=`\"".indexOf(c) >= 0);
        return plain ? line : null;
    }


    /** 단추는 {@code {n, use}} 다. 번호만 온 줄은 쓰임이 없는 단추로 받는다. */
    private static List<LoginJudgment.Button> buttons(JsonNode value, Screen screen) {
        List<LoginJudgment.Button> found = new ArrayList<>();
        for (JsonNode row : array(value)) {
            if (row.isObject()) {
                found.add(new LoginJudgment.Button(screen.element(row.path("n"), Use.PRESS), use(row.path("use"))));
            } else {
                found.add(new LoginJudgment.Button(screen.element(row, Use.PRESS), null));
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
            throw new Rejected();
        }
        try {
            return JudgeStage.valueOf(value.asString().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new Rejected();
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


    private static boolean flag(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) {
            return false;
        }
        if (!value.isBoolean()) {
            throw new Rejected();
        }
        return value.asBoolean();
    }


    private static List<JsonNode> array(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) {
            return List.of();
        }
        if (!value.isArray()) {
            throw new Rejected();
        }
        List<JsonNode> rows = new ArrayList<>();
        value.forEach(rows::add);
        return rows;
    }


    private static <T> List<T> cut(List<T> values, int max) {
        return values.size() <= max ? values : List.copyOf(values.subList(0, max));
    }


    /** 판단 실패다. 답 글을 담지 않는다. */
    private static final class Rejected extends RuntimeException {
        private static final long serialVersionUID = 1L;


        Rejected() {
            super("login judgment rejected", null, false, false);
        }
    }

    /** 번호로 요약의 글 덩어리와 요소를 찾는다. */
    private static final class Screen {
        private final Set<Integer> texts;
        private final Map<Integer, LoginScreenDigest.Element> elements;


        Screen(LoginScreenDigest digest) {
            texts = digest.texts().stream().map(LoginScreenDigest.Text::n).collect(Collectors.toSet());
            elements = digest.elements().stream().collect(Collectors.toMap(LoginScreenDigest.Element::n, Function.identity(), (a, b) -> a));
        }


        Integer optionalElement(JsonNode value, Use use) {
            return value.isMissingNode() || value.isNull() ? null : element(value, use);
        }


        int element(JsonNode value, Use use) {
            if (!value.isInt() || !fits(elements.get(value.asInt()), use)) {
                throw new Rejected();
            }
            return value.asInt();
        }


        List<Integer> elements(JsonNode value, Use use, int max) {
            List<Integer> found = new ArrayList<>();
            for (JsonNode row : array(value)) {
                found.add(element(row, use));
            }
            return cut(found, max);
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


        Integer optionalText(JsonNode value) {
            if (value.isMissingNode() || value.isNull()) {
                return null;
            }
            if (!value.isInt() || !texts.contains(value.asInt())) {
                throw new Rejected();
            }
            return value.asInt();
        }


        List<Integer> texts(JsonNode value, int max) {
            List<Integer> found = new ArrayList<>();
            for (JsonNode row : array(value)) {
                found.add(optionalText(row));
            }
            if (found.contains(null)) {
                throw new Rejected();
            }
            return cut(found, max);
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
