package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.browser.login.application.port.LoginJudgeRuns;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로그인 화면 요약을 모델에게 물어 확인한 판단을 받는다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」).
 *
 * <p>요약은 진행 기록이 쥔 값을 가린 뒤 {@code <external-data>} 로 감싸 보낸다. 16KB 를 넘으면 글 덩어리를 뒤에서부터 덜어 낸다. 답은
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


    /** 물음의 종류다. */
    public enum Question {
        /** 처음 본 화면이다. */
        FIRST,
        /** 값을 넣고 제출한 뒤의 화면이다. */
        AFTER_SUBMIT
    }


    /**
     * 판단 하나의 물음과 맥락이다. {@link #toString()} 은 가릴 값을 내지 않는다.
     *
     * @param userId 판단을 부른 사용자
     * @param originExecutionId 그 로그인 넘기기를 낸 실행. 없으면 판단하지 않는다
     * @param child 도는 실행 안에서 부르는가
     * @param question 물음의 종류
     * @param site 로그인하려는 사이트의 등록 도메인
     * @param providerSite 다른 서비스 계정으로 로그인하는 중이면 그 등록 도메인. 아니면 null 이다
     * @param previous 직전 카드 단계. 없으면 null 이다
     * @param submitted 우리가 값을 넣고 제출했는가
     * @param held 진행 기록이 쥔 값. 요약에서 가린다
     */
    public record Ask(Long userId, Long originExecutionId, boolean child, Question question, String site, String providerSite, LoginStep previous,
        boolean submitted, List<String> held) {

        public Ask {
            held = held == null ? List.of() : held.stream().filter(value -> value != null && !value.isEmpty()).toList();
        }


        @Override
        public String toString() {
            return "Ask[userId=" + userId + ", originExecutionId=" + originExecutionId + ", question=" + question + ", site=" + site + "]";
        }
    }


    /**
     * 화면 요약을 판단한다.
     *
     * @return 확인을 지난 판단. origin 실행이 없거나, 실행이 실패했거나, 답이 확인을 지나지 못하면 빈 값이다
     */
    public Optional<LoginJudgment> judge(Ask ask, LoginScreenDigest digest) {
        if (ask.originExecutionId() == null) {
            return Optional.empty();
        }
        LoginScreenDigest shown = fit(ask, digest.masked(ask.held()));
        long started = System.nanoTime();
        Optional<LoginJudgment> judged;
        String failure = null;
        try {
            Optional<String> answer = runs.run(new LoginJudgeRun(ask.userId(), ask.originExecutionId(), ask.child(), INSTRUCTIONS, input(ask, shown)));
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
            log.info("로그인 판단: site={}, stage={}, ms={}", ask.site(), judged.map(LoginJudge::stageName).orElse(""), ms);
        } else {
            log.warn("로그인 판단 실패: site={}, ms={}, failure={}", ask.site(), ms, failure);
        }
        return judged;
    }


    /** 판단 실행에 보낼 입력이다. 물음과 맥락 뒤에 감싼 요약을 둔다. */
    static String input(Ask ask, LoginScreenDigest digest) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("question", ask.question().name().toLowerCase(Locale.ROOT));
        context.put("site", ask.site());
        context.put("providerSite", ask.providerSite());
        context.put("previousStep", ask.previous() == null ? null : ask.previous().name().toLowerCase(Locale.ROOT));
        context.put("submitted", ask.submitted());
        Map<String, Object> screen = new LinkedHashMap<>();
        screen.put("url", digest.url());
        screen.put("title", digest.title());
        screen.put("texts", digest.texts());
        screen.put("elements", digest.elements());
        screen.put("frames", digest.frames());
        // 화면 글이 감싸기를 닫지 못하게 닫는 표시의 / 를 JSON 의 \/ 로 바꾼다.
        String wrapped = JSON.writeValueAsString(screen).replace("</", "<\\/");
        return JSON.writeValueAsString(context) + "\n" + OPEN + "\n" + wrapped + "\n" + CLOSE;
    }


    /** 입력이 상한 안에 들 때까지 글 덩어리를 뒤에서부터 덜어 낸다. */
    private static LoginScreenDigest fit(Ask ask, LoginScreenDigest digest) {
        LoginScreenDigest fitted = digest;
        int count = digest.texts().size();
        while (count > 0 && input(ask, fitted).getBytes(StandardCharsets.UTF_8).length > MAX_INPUT) {
            count = Math.max(0, count - 10);
            fitted = digest.firstTexts(count);
        }
        return fitted;
    }


    private static String stageName(LoginJudgment judgment) {
        return judgment.login() ? judgment.stage().name() : "NOT_LOGIN";
    }


    private static String load() {
        try (InputStream in = LoginJudge.class.getResourceAsStream("/browser/login-judge.md")) {
            if (in == null) {
                throw new IllegalStateException("browser/login-judge.md 가 없다");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
