package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/** {@link BrowserLogins} 의 진행 기록 하나다. {@link #lock} 을 쥔 쪽만 칸을 바꾼다. {@link #toString()} 은 값을 내지 않는다. */
final class LoginEntry {
    final ReentrantLock lock = new ReentrantLock();
    final Long userId;
    final Instant createdAt;
    LoginTab tab;
    String site = "";
    LoginForm.Progress progress = LoginForm.Progress.FRESH;
    LoginStep step;
    byte[] username;
    byte[] password;
    boolean newPassword;
    boolean finished;
    /** 카드가 닫혀 맵에서 빠졌다. 그 뒤에 잠금을 잡은 요청은 새 로그인 탭을 열지 않는다. */
    boolean ended;
    String notice;
    /** 원격 화면의 제출 감지를 멈추는 것이다. 걸지 않았으면 null 이다. */
    Runnable watch;
    /** 제출 감지가 받은 아이디와 비밀번호다. 잠금 없이 CDP 사건 스레드가 바꾼다. */
    final AtomicReference<LoginCredentials> captured = new AtomicReference<>();
    /** 원격 화면으로 끝났는데 값을 받지 못해 카드가 다시 넣는 칸을 보이는 중이다. 받은 값은 사이트에 넣지 않고 저장으로 간다. */
    boolean reenter;
    /** 원격 화면을 저장 없이 마쳤다. 카드 닫기가 승인 완료 저장을 하지 않는다. */
    boolean unsaved;


    LoginEntry(Long userId, Instant createdAt) {
        this.userId = userId;
        this.createdAt = createdAt;
    }


    void wipe() {
        Optional.ofNullable(captured.getAndSet(null)).ifPresent(LoginCredentials::wipe);
        for (byte[] value : new byte[][] {username, password}) {
            if (value != null) {
                Arrays.fill(value, (byte)0);
            }
        }
        username = null;
        password = null;
    }


    @Override
    public String toString() {
        return "BrowserLogins.LoginEntry[값 숨김]";
    }
}
