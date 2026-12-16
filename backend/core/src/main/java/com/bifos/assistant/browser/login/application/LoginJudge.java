package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;

import com.bifos.assistant.browser.login.application.dto.LoginJudgeAsk;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.browser.login.application.port.LoginJudgeRuns;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로그인 화면 요약을 모델에게 물어 확인한 판단을 받는다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」).
 *
 * <p>요약은 진행 기록이 쥔 값을 가린 뒤 {@code <external-data>} 로 감싸 보낸다. 16KB 를 넘으면 글 덩어리를 뒤에서부터 덜어 내고, 글을 다 덜어도 넘으면(요소가 아주 많은 화면) 요소를 덜어 맞춘다.
 * 실패 로그의 {@code kind} 가 어느 판단인지 알린다. 답은
 * {@link LoginJudgmentReader} 가 보낸 요약과 맞춰 확인한다. 요약, 지시문, 답은 로그와 예외에 넣지 않고 사이트, 단계, 걸린 시간, 실패 종류만 남긴다.
 * 판단 실행이 Hermes 를 기다리므로 트랜잭션과 로그인 잠금 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginJudge {

    /** 보내는 입력의 바이트 상한이다. */
    static final int MAX_INPUT = 16 * 1024;
    private static final String INSTRUCTIONS = load();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String OPEN = "<external-data>";
    private static final String CLOSE = "</external-data>";

    private final LoginJudgeRuns runs;


    /**
     * 화면 요약을 판단한다. 글 덩어리를 다 덜어도 입력이 상한을 넘으면(휴대폰 승인 뒤 넘어간 쇼핑 화면처럼 요소가 아주 많은 화면) 로그인 칸은 모두 남기고 나머지
     * 요소를 {@link #judgeScreen} 과 같은 차례로 덜어 판단한다. 그 판단은 로그인 화면이 아니라는 답이나 끝 답만 쓴다. 값을 넣거나 누르는 단계의 답은 덜어 낸
     * 요소를 가리킬 수 있어 판단 실패로 둔다. 로그인 칸만 남겨도 넘으면 부르지 않는다.
     *
     * @return 확인을 지난 판단. origin 실행이 없거나, 실행이 실패했거나, 답이 확인을 지나지 못하면 빈 값이다
     */
    public Optional<LoginJudgment> judge(LoginJudgeAsk ask, LoginScreenDigest digest) {
        if (ask.originExecutionId() == null) {
            return Optional.empty();
        }
        LoginScreenDigest masked = digest.masked(ask.held());
        Optional<LoginScreenDigest> fitted = fit(ask, masked);
        if (fitted.isPresent()) {
            return call(ask, input(ask, fitted.get()), fitted.get());
        }
        Optional<LoginScreenDigest> fewer = fitElements(ask, masked).filter(kept -> keepsInputs(masked, kept));
        if (fewer.isEmpty()) {
            log.warn("로그인 판단 실패: kind=card, site={}, question={}, ms=0, failure=too_large", ask.site(), ask.question());
            return Optional.empty();
        }
        Optional<LoginJudgment> judged = call(ask, input(ask, fewer.get()), fewer.get());
        if (judged.isPresent() && !endAnswer(judged.get())) {
            log.warn("로그인 판단 실패: kind=card_trimmed, site={}, question={}, failure=filling_stage", ask.site(), ask.question());
            return Optional.empty();
        }
        return judged;
    }


    /**
     * 비서가 쓰는 탭이 로그인 화면인지 본다(설계 「PR9 비서의 로그인 알림」, 「PR9 비서 도구 거절」). {@link #judge} 와 같되, 글 덩어리를 다 덜어도 입력이 상한을
     * 넘으면 요소도 덜어 맞춘다. 쇼핑몰처럼 요소가 많은 보통 화면에서 판단이 늘 실패해 비서의 조작이 모두 거절되지 않게 하려는 것이다. 글자 칸, 단추, 링크,
     * 그 밖, 그림 차례로 남겨 로그인 칸과 간편 로그인 단추가 먼저 남는다. 판단은 막는 쪽이라 모든 단계의 답을 쓴다.
     */
    public Optional<LoginJudgment> judgeScreen(LoginJudgeAsk ask, LoginScreenDigest digest) {
        if (ask.originExecutionId() == null) {
            return Optional.empty();
        }
        LoginScreenDigest masked = digest.masked(ask.held());
        Optional<LoginScreenDigest> fitted = fit(ask, masked).or(() -> fitElements(ask, masked));
        if (fitted.isEmpty()) {
            log.warn("로그인 판단 실패: kind=screen, site={}, ms=0, failure=too_large", ask.site());
            return Optional.empty();
        }
        return call(ask, input(ask, fitted.get()), fitted.get());
    }


    /**
     * 같은 호스트에 머무는 로그인의 끝 확인이다(설계 「PR8 로그인 끝」, DECISION40). 로그인 탭 화면과 다른 탭에서 다시 연 처음 주소 화면을 함께 보내고, 답의
     * 번호는 처음 주소 화면으로 확인한다. 두 화면 모두 쥔 값을 가린다.
     *
     * @return 확인을 지난 처음 주소 화면의 판단. 실패하면 빈 값이다
     */
    public Optional<LoginJudgment> judgeEnd(LoginJudgeAsk ask, LoginScreenDigest login, LoginScreenDigest start) {
        if (ask.originExecutionId() == null) {
            return Optional.empty();
        }
        LoginScreenDigest maskedLogin = login.masked(ask.held());
        LoginScreenDigest maskedStart = start.masked(ask.held());
        int count = Math.max(maskedLogin.texts().size(), maskedStart.texts().size());
        while (count > 0 && size(endInput(ask, maskedLogin.firstTexts(count), maskedStart.firstTexts(count))) > MAX_INPUT) {
            count = Math.max(0, count - 10);
        }
        LoginScreenDigest fittedLogin = maskedLogin.firstTexts(count);
        LoginScreenDigest fittedStart = maskedStart.firstTexts(count);
        String input = endInput(ask, fittedLogin, fittedStart);
        if (size(input) > MAX_INPUT) {
            log.warn("로그인 판단 실패: kind=end, site={}, ms=0, failure=too_large", ask.site());
            return Optional.empty();
        }
        return call(ask, input, fittedStart);
    }


    private Optional<LoginJudgment> call(LoginJudgeAsk ask, String input, LoginScreenDigest shown) {
        long started = System.nanoTime();
        Optional<LoginJudgment> judged;
        String failure = null;
        try {
            Optional<String> answer = runs.run(new LoginJudgeRun(ask.userId(), ask.originExecutionId(), ask.child(), INSTRUCTIONS, input));
            judged = answer.flatMap(text -> LoginJudgmentReader.read(text, shown));
            if (judged.isEmpty()) {
                failure = answer.isEmpty() ? "run" : "answer";
            }
        } catch (RuntimeException ex) {
            // 예외 본문에 화면 글이 섞일 수 있어 종류만 남긴다.
            judged = Optional.empty();
            failure = ex.getClass().getSimpleName();
        }
        long ms = (System.nanoTime() - started) / 1_000_000;
        if (failure == null) {
            log.info("로그인 판단: site={}, question={}, stage={}, ms={}", ask.site(), ask.question(), judged.map(LoginJudge::stageName).orElse(""), ms);
        } else {
            log.warn("로그인 판단 실패: site={}, question={}, ms={}, failure={}", ask.site(), ask.question(), ms, failure);
        }
        return judged;
    }


    /** 판단 실행에 보낼 입력이다. 물음과 맥락 뒤에 감싼 요약을 둔다. */
    static String input(LoginJudgeAsk ask, LoginScreenDigest digest) {
        return context(ask) + "\n" + OPEN + "\n" + wrap(screen(digest)) + "\n" + CLOSE;
    }


    /** 끝 확인에 보낼 입력이다. 로그인 탭 화면과 처음 주소 화면을 한 감싸기 안에 둔다. */
    static String endInput(LoginJudgeAsk ask, LoginScreenDigest login, LoginScreenDigest start) {
        Map<String, Object> screens = new LinkedHashMap<>();
        screens.put("loginTab", screen(login));
        screens.put("startPage", screen(start));
        return context(ask) + "\n" + OPEN + "\n" + wrap(screens) + "\n" + CLOSE;
    }


    private static String context(LoginJudgeAsk ask) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("question", ask.question().name().toLowerCase(Locale.ROOT));
        context.put("site", ask.site());
        context.put("providerSite", ask.providerSite());
        context.put("previousStep", ask.previous() == null ? null : ask.previous().name().toLowerCase(Locale.ROOT));
        context.put("submitted", ask.submitted());
        if (ask.blocked() != null) {
            context.put("blockedBefore", ask.blocked());
        }
        if (ask.remembered() != null) {
            context.put("rememberedProvider", ask.remembered());
        }
        return JSON.writeValueAsString(context);
    }


    private static Map<String, Object> screen(LoginScreenDigest digest) {
        Map<String, Object> screen = new LinkedHashMap<>();
        screen.put("url", digest.url());
        screen.put("title", digest.title());
        screen.put("texts", digest.texts());
        screen.put("elements", digest.elements());
        screen.put("frames", digest.frames());
        // 같은 등록 도메인의 끼워진 화면은 번호와 호스트만 보인다. 요소의 frame 이 그 번호다
        if (!digest.inner().isEmpty()) {
            screen.put("innerFrames", digest.inner().stream().map(inner -> Map.of("frame", inner.index(), "host", inner.host())).toList());
        }
        return screen;
    }


    /** 화면 글이 감싸기를 닫지 못하게 닫는 표시의 / 를 JSON 의 \/ 로 바꾼다. */
    private static String wrap(Object screen) {
        return JSON.writeValueAsString(screen).replace("</", "<\\/");
    }


    private static int size(String input) {
        return input.getBytes(StandardCharsets.UTF_8).length;
    }


    /** 입력이 상한 안에 들 때까지 글 덩어리를 뒤에서부터 덜어 낸다. 글을 다 덜어도 넘으면 빈 값이다. 요소를 덜면 로그인 칸이 빠질 수 있어 덜지 않는다. */
    private static Optional<LoginScreenDigest> fit(LoginJudgeAsk ask, LoginScreenDigest digest) {
        LoginScreenDigest fitted = digest;
        int count = digest.texts().size();
        while (count > 0 && size(input(ask, fitted)) > MAX_INPUT) {
            count = Math.max(0, count - 10);
            fitted = digest.firstTexts(count);
        }
        return size(input(ask, fitted)) > MAX_INPUT ? Optional.empty() : Optional.of(fitted);
    }


    /**
     * 요소를 {@link #rank} 차례로 남기며 10개씩 덜어, 남은 요소에 글 덩어리를 다시 채워 상한 안에 드는 가장 많은 요소의 요약이다. 남은 요소는 화면 차례를
     * 지킨다. 요소를 다 덜어도 넘으면 빈 값이다.
     */
    static Optional<LoginScreenDigest> fitElements(LoginJudgeAsk ask, LoginScreenDigest digest) {
        List<LoginScreenDigest.Element> ranked = digest.elements().stream()
            .sorted(Comparator.comparingInt(LoginJudge::rank)).toList();
        int count = ranked.size();
        while (count > 0) {
            count = Math.max(0, count - 10);
            Set<Integer> kept = ranked.subList(0, count).stream().map(LoginScreenDigest.Element::n).collect(Collectors.toSet());
            LoginScreenDigest fewer = new LoginScreenDigest(digest.url(), digest.title(), digest.timeOrigin(), digest.texts(),
                digest.elements().stream().filter(element -> kept.contains(element.n())).toList(), digest.frames(), digest.inner());
            Optional<LoginScreenDigest> fitted = fit(ask, fewer);
            if (fitted.isPresent()) {
                return fitted;
            }
        }
        return Optional.empty();
    }


    /** 덜어 낸 요약이 원래 요약의 글자 칸과 비밀번호 칸을 모두 남겼는가. 로그인 칸까지 덜면 로그인 화면을 아니라고 볼 수 있다. */
    private static boolean keepsInputs(LoginScreenDigest digest, LoginScreenDigest kept) {
        Set<Integer> left = kept.elements().stream().map(LoginScreenDigest.Element::n).collect(Collectors.toSet());
        return digest.elements().stream().filter(element -> element.textInput() || element.password()).allMatch(element -> left.contains(element.n()));
    }


    /**
     * 값을 넣지 않고 쓰는 답인가. 로그인 화면이 아니라는 답, 끝 답, 로그인을 마친 뒤의 유지 질문이다. 유지 질문의 단추는 누르기 직전에 지금 화면에서 서명을 다시
     * 맞추므로 덜어 낸 요약의 판단이어도 쓴다(docs/features/browser/login-keep/design.md 의 「판단 결과」).
     */
    private static boolean endAnswer(LoginJudgment judgment) {
        return !judgment.login() || judgment.stage() == JudgeStage.DONE || judgment.stage() == JudgeStage.KEEP_ASK;
    }


    /**
     * 요소를 남기는 차례다. 작을수록 먼저 남는다. 체크 상자와 스위치는 입력 칸과 같은 차례다. 링크가 많은 로그인 화면에서 유지 선택이 링크보다 먼저 빠지지 않게
     * 하려는 것이다(docs/features/browser/login-keep/design.md 의 「화면 요약」).
     */
    private static int rank(LoginScreenDigest.Element element) {
        if (element.textInput() || element.password() || element.checkbox()) {
            return 0;
        }
        if (element.button()) {
            return 1;
        }
        if (element.link()) {
            return 2;
        }
        return element.image() ? 4 : 3;
    }


    private static String stageName(LoginJudgment judgment) {
        return judgment.login() ? judgment.stage().name() : "NOT_LOGIN";
    }


    private static String load() {
        try (InputStream in = LoginJudge.class.getResourceAsStream("/browser/login-judge.txt")) {
            if (in == null) {
                throw new IllegalStateException("browser/login-judge.txt 가 없다");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
