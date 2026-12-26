package com.bifos.assistant.browser.login.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.ReceivedLogin;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.browser.login.application.port.LoginJudgeRuns;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** 로그인 판단의 대역이다. 판단 실행은 정해 둔 답을 돌려주고, 뒤에서 도는 판단은 부른 스레드에서 바로 돈다. */
final class JudgeDoubles {

    /** 뒤에서 돌 일을 바로 돌린다. */
    static final BackgroundTasks NOW = new BackgroundTasks() {
        @Override
        public Thread start(String name, Runnable task) {
            task.run();
            return Thread.currentThread();
        }


        @Override
        public Thread unstarted(String name, Runnable task) {
            return Thread.ofVirtual().unstarted(task);
        }
    };

    /** 뒤에서 돌 일을 따로 돌린다. 단계와 방법을 함께 묻는 판단은 서로 기다리므로 {@link #NOW} 로는 돌지 못한다. */
    static final BackgroundTasks THREADS = new BackgroundTasks() {
        @Override
        public Thread start(String name, Runnable task) {
            return Thread.ofVirtual().name(name).start(task);
        }


        @Override
        public Thread unstarted(String name, Runnable task) {
            return Thread.ofVirtual().name(name).unstarted(task);
        }
    };

    /** 판단이 유지 선택과 유지 단추를 누를 때 쓰는 드라이버다. */
    final BrowserLoginDriver keepDriver = mock(BrowserLoginDriver.class);
    /** 판단 실행이 돌려줄 답이다. null 이면 실행 실패다. */
    final AtomicReference<String> answer = new AtomicReference<>();
    /** 받은 판단 실행이다. */
    final List<LoginJudgeRun> runs = new ArrayList<>();
    final LoginJudgeRuns port = run -> {
        runs.add(run);
        return Optional.ofNullable(answer.get());
    };

    /** 테스트의 한 덩어리 답에서 방법을 물은 답에 드는 칸이다. */
    private static final List<String> WAY_FIELDS = List.of("paymentScreen", "ways", "appCode", "qr", "confirm");


    /**
     * 답 하나로 단계와 방법을 모두 답하는 판단이다. 카드는 둘을 따로 묻지만 테스트의 답은 한 덩어리라, 방법 물음에는 같은 화면의 단계 물음이 받은 답을 준다. 그 답에
     * 방법의 칸이 하나도 없으면 결제 화면이 아니고 방법이 없다는 답을 준다. 두 답이 서로 다른 경우는 {@link LoginWaysJudgeTest} 가 본다. {@code answers} 는 단계
     * 물음에만 불린다.
     */
    static LoginJudge judge(LoginJudgeRuns answers) {
        Map<String, CompletableFuture<Optional<String>>> given = new ConcurrentHashMap<>();
        return new LoginJudge(run -> {
            String screen = run.input().substring(run.input().indexOf('\n'));
            // 앞 물음의 끝난 답은 새 단계 물음이 바꾼다
            CompletableFuture<Optional<String>> answer = given.compute(screen,
                (key, old) -> old == null || old.isDone() && !asksWays(run) ? new CompletableFuture<>() : old);
            if (asksWays(run)) {
                Optional<String> same = answer.orTimeout(60, TimeUnit.SECONDS).join();
                given.remove(screen, answer);
                return same.map(text -> WAY_FIELDS.stream().anyMatch(text::contains) ? text : "{\"paymentScreen\": false, \"ways\": []}");
            }
            Optional<String> found = Optional.empty();
            try {
                found = answers.run(run);
                return found;
            } finally {
                answer.complete(found);
            }
        }, THREADS);
    }


    /** 로그인 방법과 코드, QR 만 묻는 실행인가. */
    static boolean asksWays(LoginJudgeRun run) {
        return run.instructions().contains("휴대폰 앱에 옮길 코드와 QR 을 고르는 판단자");
    }


    LoginJudging judging(LoginScreens elements, LoginCards cards, Clock clock) {
        return new LoginJudging(elements, judge(port), cards, NOW, JudgeDoubles.accountPicks(), keepDriver, clock);
    }


    LoginFill fill(BrowserLoginDriver driver, LoginJudging judging) {
        return new LoginFill(driver, judging, mock(LoginReads.class), mock(BrowserLoginLink.class));
    }


    /** 사람이 그 화면에 낸 아이디와 비밀번호다. 비밀번호가 null 이면 아이디만 냈다. */
    static ReceivedLogin sent(String site, String host, String username, String password, Instant at) {
        return ReceivedLogin.of(site, host, bytes(username), bytes(password), at, ReceivedLogin.State.SUBMITTED);
    }


    /** 원격 화면에서, 판단이 로그인 비밀번호를 묻는다고 답한 화면에 낸 값이다. */
    static LoginValues onLoginPage(LoginEntry entry, LoginValues values, Instant at) {
        LoginScreenDigest page = new LoginScreenDigest("https://login.example.com/login", "로그인", 1, List.of(),
            List.of(new LoginScreenDigest.Element(1, "input", "password", "", "비밀번호")), List.of());
        entry.judgedPassword(LoginJudgmentReader.read("{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 1}", page).orElseThrow(), page, at);
        return values.fromPasswordScreen(page.passwordScreen(1).orElseThrow());
    }


    private static byte[] bytes(String text) {
        return text == null ? null : text.getBytes(StandardCharsets.UTF_8);
    }


    /** 로그인하지 못한 값의 늦은 저장도 {@code save} 의 확인 안 됨으로 보이게 한다. 저장했는지와 저장하지 않았는지를 한 메서드로 본다. */
    static SavedLogins lateSaves(SavedLogins saved) {
        when(saved.saveUnfinished(any(), any(), any(), any(), any())).thenAnswer(call -> saved.save(call.getArgument(0), call.getArgument(1),
            call.getArgument(2), call.getArgument(3), SavedLoginStatus.UNVERIFIED));
        return saved;
    }


    /**
     * 주인마다 다른 key 로 실제 HMAC-SHA256 을 내는 데이터 key 대역이다. 사용자 번호와 쓰임을 key 에 섞어 다른 사용자나 다른 쓰임의 값은 맞지 않는다. 다른
     * 메서드는 쓰지 않는다.
     */
    static OwnedTextCipher userMacs() {
        OwnedTextCipher cipher = mock(OwnedTextCipher.class);
        when(cipher.mac(any(), any(), any())).thenAnswer(call -> {
            KeyOwner owner = call.getArgument(0);
            try {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(("key:" + owner.id() + ":" + call.getArgument(1)).getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
                return Optional.of(mac.doFinal(((String)call.getArgument(2)).getBytes(StandardCharsets.UTF_8)));
            } catch (GeneralSecurityException ex) {
                throw new IllegalStateException(ex);
            }
        });
        return cipher;
    }


    /** 화면 대역이다. 따로 정하지 않은 누르기는 요청을 보내지 못한 것이다. */
    static LoginScreens screens() {
        LoginScreens screens = mock(LoginScreens.class);
        when(screens.attempt(any(), any(), any(), any())).thenReturn(PressOutcome.NOT_SENT);
        return screens;
    }


    /** 계정 고르기 기억을 실제 HMAC 대역으로 만드는 부품이다. */
    static AccountPicks accountPicks() {
        return new AccountPicks(userMacs(), mock(SavedLogins.class), mock(LoginScreens.class));
    }
}
