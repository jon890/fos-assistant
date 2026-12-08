package com.bifos.assistant.browser.login.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.EndCheckVerdict;
import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.browser.login.application.port.LoginJudgeRuns;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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

    /** 판단 실행이 돌려줄 답이다. null 이면 실행 실패다. */
    final AtomicReference<String> answer = new AtomicReference<>();
    /** 받은 판단 실행이다. */
    final List<LoginJudgeRun> runs = new ArrayList<>();
    final LoginJudgeRuns port = run -> {
        runs.add(run);
        return Optional.ofNullable(answer.get());
    };


    LoginJudging judging(LoginElements elements, LoginCards cards, Clock clock) {
        return new LoginJudging(elements, new LoginJudge(port), cards, NOW, noEndCheck(), JudgeDoubles.accountPicks(), clock);
    }


    LoginFill fill(BrowserLoginDriver driver, LoginJudging judging) {
        return new LoginFill(driver, openSites(), mock(BrowserHumanHold.class), judging);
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


    /** 계정 고르기 기억을 실제 HMAC 대역으로 만드는 부품이다. */
    static AccountPicks accountPicks() {
        return new AccountPicks(userMacs(), mock(SavedLogins.class), mock(SavedLoginWorkLogs.class), mock(LoginElements.class), openSites());
    }


    /** 끝 확인이 늘 끝을 보지 못하는 대역이다. 끝 확인을 보지 않는 테스트가 쓴다. */
    static LoginEndCheck noEndCheck() {
        LoginEndCheck check = mock(LoginEndCheck.class);
        when(check.card(any(), any())).thenReturn(EndCheckVerdict.NOT_DONE);
        when(check.confirm(any(), any())).thenReturn(false);
        return check;
    }


    /** 막는 사이트가 없는 판정이다. */
    static BrowserSiteBlocks openSites() {
        BrowserSiteBlocks sites = mock(BrowserSiteBlocks.class);
        when(sites.loginForUser(any())).thenReturn(url -> false);
        when(sites.forUser(any())).thenReturn(url -> false);
        return sites;
    }
}
