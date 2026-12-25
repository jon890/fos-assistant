package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.ReceivedLogin;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import java.util.Optional;

/**
 * 원격 화면에서 낸 비밀번호가 로그인 비밀번호인지 정한다. 계좌 비밀번호, PIN, 인증서 암호를 로그인 비밀번호로 저장하지 않으려는 것이다
 * (docs/features/browser/in-chat-login/design.md 의 「PR11 저장하는 때」).
 *
 * <p>판단이 로그인 화면이라고 본 문서에서 낸 값은 받는다. 판단이 보지 못한 값은 이 로그인에서 앞서 로그인에 쓴 것이 하나도 없거나, 아이디가 앞 아이디와 같거나, 아이디
 * 없이 앞 비밀번호와 같은 칸에서 냈을 때만 받는다. 값은 쥐지 않는다. {@link LoginEntry} 의 잠금 안에서만 부른다.
 */
final class ScreenPasswordRule {

    private enum Screen {
        /** 로그인 비밀번호를 묻는다. */
        LOGIN,
        /** 로그인 비밀번호가 아닌 비밀번호를 묻는다. */
        SECOND,
        /** 비밀번호를 묻지 않는 로그인 화면이다. */
        OTHER
    }

    /** 마지막으로 판단한 화면과 그 문서의 시작 시각이다. 시각은 같은 문서인지 견주기만 하고 저장하거나 로그에 남기지 않는다. */
    private record Seen(Screen screen, double document) {
    }

    /** 받을지 정한 결과다. */
    enum Decision {
        /** 로그인 비밀번호다. */
        TAKE,
        /** 로그인 비밀번호로 볼 수 없다. 앞 값을 그대로 둔다. */
        KEEP,
        /** 앞 값과 이번 값 가운데 어느 것이 맞는지 알 수 없다. 화면에서 받은 앞 값도 버린다. */
        DROP
    }

    /**
     * 원격 화면의 제출 하나다. 값은 담지 않는다.
     *
     * @param before 원격 화면에서 앞서 받은 값이 있는가
     * @param earlier 이 로그인에서 앞서 받은 비밀번호의 묶음이다. 없으면 null 이다
     * @param named 아이디가 함께 왔는가
     * @param known 함께 온 아이디가 이 로그인에서 앞서 쓴 아이디인가
     * @param sameField 앞 비밀번호와 같은 칸인가. 두 칸을 모두 알 때만 참이다
     * @param field 이번 칸의 해시다
     * @param document 낸 문서의 시작 시각이다. 옛 브라우저 이미지는 알리지 않아 null 이다
     * @param used 서버가 저장한 값을 넣었거나 간편 로그인으로 들어왔는가
     */
    record Submission(boolean before, ReceivedLogin earlier, boolean named, boolean known, boolean sameField, Optional<String> field, Double document,
        boolean used) {

        /** 앞 비밀번호와 다른 칸인가. 두 칸을 모두 알 때만 참이다. */
        private boolean otherField() {
            return earlier != null && !sameField && field.isPresent() && earlier.passwordField() != null;
        }
    }


    private Seen seen;
    /** 마지막으로 판단한 로그인 화면에서 이미 값을 받았다. */
    private boolean taken;
    /** 휴대폰 승인이나 QR 처럼 원격 화면이 값을 받지 못하는 방법으로 로그인했을 수 있다. */
    private boolean otherWay;
    /** 보안 키패드라 값을 읽지 못한 비밀번호 칸을 지났다. */
    private boolean unread;
    private Double unreadDocument;


    /** 판단이 그 문서를 어떤 화면으로 보았는지 적는다. */
    void judged(LoginJudgment judgment, double document) {
        boolean second = judgment.flow() != null && judgment.flow().secondPassword();
        if (!judgment.login() && !second) {
            return;
        }
        Screen screen = second ? Screen.SECOND : judgment.password() != null ? Screen.LOGIN : Screen.OTHER;
        if (seen != null && seen.document() != document && seen.screen() != Screen.OTHER) {
            // 비밀번호 화면이 다른 화면으로 넘어갔다. 값을 받지 못했으면 다른 방법으로 지난 것이다
            otherWay = true;
        }
        otherWay |= screen != Screen.LOGIN && (judgment.stage() == JudgeStage.APPROVAL || judgment.stage() == JudgeStage.HUMAN);
        Seen now = new Seen(screen, document);
        if (!now.equals(seen)) {
            seen = now;
            taken = false;
        }
    }


    /** 값을 읽지 못한 비밀번호 칸의 제출이다. */
    void unread(Double document) {
        unread = true;
        unreadDocument = document;
    }


    Decision decide(Submission one) {
        boolean onSeen = seen != null && (one.document() == null || one.document() == seen.document());
        if (onSeen && seen.screen() == Screen.SECOND) {
            otherWay = true;
            return Decision.KEEP;
        }
        if (one.earlier() == null && unread) {
            return Decision.KEEP;
        }
        if (onSeen && seen.screen() == Screen.LOGIN && !unread && (!taken || one.document() != null && !one.otherField())) {
            taken = true;
            return Decision.TAKE;
        }
        // 판단한 비밀번호 화면을 떠난 뒤의 다른 문서다. 받은 값이 없으면 서버가 모르는 방법(QR 등)으로 지난 것이다
        boolean left = seen != null && !onSeen && seen.screen() != Screen.OTHER;
        boolean used = one.earlier() != null || one.used() || otherWay || left;
        if (!used || one.named() && one.known() && !one.otherField() || !one.named() && one.sameField()) {
            return Decision.TAKE;
        }
        if (one.before() && one.named() && one.sameField()) {
            // 같은 칸에 다른 아이디로 다시 냈다. 앞 아이디를 고친 것인지 2차 비밀번호인지 몰라 틀린 값을 저장하지 않게 둘 다 버린다
            otherWay = true;
            return Decision.DROP;
        }
        return Decision.KEEP;
    }


    /**
     * 받지 않은 값이 2차 비밀번호뿐이라 끝나도 저장할 값을 다시 묻지 않아도 되는가. 다시 물으면 사람이 그 비밀번호를 넣기 쉽다.
     *
     * @param before 앞서 그렇다고 보았는가
     * @param anonymous 아이디 없이 냈거나, 카드나 저장한 값으로 아이디를 이미 넣은 로그인인가
     */
    boolean onlySecond(boolean before, boolean anonymous, Double document) {
        if (unread) {
            // 키패드로 넣는 사이트는 저장해도 자동으로 넣지 못한다. 같은 문서에서 직접 쳤으면 키패드를 끈 것일 수 있어 묻는다
            return document == null || !document.equals(unreadDocument);
        }
        boolean onSecond = seen != null && seen.screen() == Screen.SECOND && (document == null || document == seen.document());
        return anonymous && (onSecond || before);
    }
}
