package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 사람이 원격 화면에서 「다 했어요」 를 누른 뒤 저장할지, 다시 넣어 달라고 할지, 저장 없이 끝낼지를 정한다({@link BrowserLogins#done} 의 나머지,
 * docs/features/browser/in-chat-login/design.md 의 「PR2 저장」 의 원격 화면 예외). 진행 기록의 잠금을 쥔 쪽이 부른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ScreenLoginDone {

    /**
     * 받은 값이 있고 로그인 칸이 남지 않았으면 저장하고, 값이 없고 저장할 수 있으면 다시 넣는 칸을 보이며, 그 밖에는 저장 없이 끝낸다.
     *
     * @param judged 로그인 탭을 다시 판정한 것. 판정 식이 읽었거나 간편 로그인이 끝났다
     * @param ended 간편 로그인이 끝났는가
     * @param saveable 저장할 수 있는가
     * @param finish 로그인을 마치고 저장하는 일
     */
    static LoginCardState settle(LoginEntry entry, Judged judged, boolean ended, boolean saveable, Consumer<LoginEntry> finish) {
        LoginCredentials got = entry.captured.getAndSet(null);
        // 새 비밀번호 화면(비밀번호 바꾸기, 가입)으로 끝났으면 카드 입력처럼 저장하지 않고 다시 묻지도 않는다
        LoginForm form = judged.form();
        entry.newPassword |= form != null && form.newPassword();
        // 카드가 보일 칸이 없어도 비밀번호나 인증번호 칸이 남은 화면(보안문자가 더해진 화면)은 로그인이 끝나지 않은 것으로 본다
        boolean login = !ended && (form.count("password") > 0 || form.count("code") > 0 || !form.cardFields(judged.step()).isEmpty());
        if (entry.newPassword) {
            Optional.ofNullable(got).ifPresent(LoginCredentials::wipe);
            return LoginCards.unsaved(entry);
        }
        if (got != null && !login) {
            // 아이디를 먼저 받는 사이트에서 비밀번호 단계만 화면으로 마치면 감지한 아이디가 비어 있다. 카드로 앞서 넣은 아이디를 둔다
            if (got.username().length > 0) {
                entry.username = LoginEntry.replace(entry.username, got.username());
            }
            entry.password = LoginEntry.replace(entry.password, got.password());
            got.wipe();
            finish.accept(entry);
            return LoginCards.state(entry, null);
        }
        Optional.ofNullable(got).ifPresent(LoginCredentials::wipe);
        if (!login && entry.step == LoginStep.SETTLED && entry.password != null) {
            // 카드로 넣어 휴대폰 승인을 기다리던 로그인을 화면으로 마쳤다. 「로그인을 마쳤어요」 처럼 카드로 넣은 값을 저장한다
            finish.accept(entry);
            return LoginCards.state(entry, null);
        }
        if (login || !saveable) {
            return LoginCards.unsaved(entry);
        }
        entry.reenter = true;
        return LoginCards.reenter(entry);
    }
}
