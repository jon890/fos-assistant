package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 판정 식({@code browser/login-form.js})이 읽은 탭 하나의 로그인 칸 모양이다. 칸의 값과 화면 글은 없다. {@code timeOrigin} 은 문서가 새로 열리면
 * 바뀌고, {@code fields} 는 보이는 글자 칸을 문서 차례로 담는다. {@code loaded} 는 문서를 다 읽었는지({@code document.readyState} 가
 * {@code complete})다.
 */
public record LoginForm(String url, double timeOrigin, boolean newPassword, List<Field> fields, boolean loaded) {

    public LoginForm {
        fields = List.copyOf(fields);
    }


    /** 다 읽은 문서의 판정이다. */
    public LoginForm(String url, double timeOrigin, boolean newPassword, List<Field> fields) {
        this(url, timeOrigin, newPassword, fields, true);
    }


    /** 칸 하나다. {@code n} 은 넣기와 비우기 명령이 같은 차례로 다시 찾는 번호, {@code kind} 는 username, password, code, text 다. */
    public record Field(int n, String kind, boolean empty, boolean invalid) {
    }

    /**
     * 단계를 정할 때 쓰는 진행이다. 진행 기록이 없으면 {@link #FRESH} 다. {@code submitted} 는 직전에 우리가 제출한 단계, {@code submittedOrigin} 은
     * 그때 문서의 {@code timeOrigin}, {@code filled} 는 넣은 칸 종류, {@code blocked} 는 로그인 호스트가 로그인을 막는 사이트인지다.
     */
    public record Progress(String loginHost, Optional<LoginStep> submitted, double submittedOrigin, Set<String> filled, boolean blocked) {

        /** 아직 제출하지 않은 카드 흐름이다. */
        public static final Progress FRESH = new Progress(null, Optional.empty(), 0, Set.of(), false);
    }


    /** 최상위 호스트다. 소문자이고 끝의 점은 뗀다. */
    public String host() {
        return BlockedSites.host(url).toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
    }


    /** {@code https} 최상위 주소인가. */
    public boolean https() {
        return url != null && url.regionMatches(true, 0, "https://", 0, 8);
    }


    /** 그 종류의 칸 수다. */
    public long count(String kind) {
        return fields.stream().filter(field -> field.kind().equals(kind)).count();
    }


    /** 그 종류의 첫 칸이다. */
    public Optional<Field> first(String kind) {
        return fields.stream().filter(field -> field.kind().equals(kind)).findFirst();
    }


    /** 카드에 보일 칸이다. 단계에 따라 아이디, 비밀번호, 인증번호 가운데 화면에 있는 것만이다. */
    public List<String> cardFields(LoginStep step) {
        return switch (step) {
            case CREDENTIALS, WRONG -> count("username") > 0 ? List.of("username", "password") : List.of("password");
            case USERNAME -> List.of("username");
            case CODE -> List.of("code");
            default -> List.of();
        };
    }


    /**
     * 판정 표대로 단계를 정한다. 사이트마다 아는 코드는 없다(설계 DECISION2). 제출 뒤 같은 호스트에서 로그인 칸이 사라진 화면은 새 문서이거나, 같은
     * 문서라도 글자 칸이 하나도 없으면 {@code SETTLED} 다. 카카오 계정처럼 제출 뒤 추가 인증을 같은 문서 안에서 그리는 사이트가 있다(설계 DECISION3).
     */
    public LoginStep step(Progress progress) {
        String loginHost = progress.loginHost() == null ? host() : progress.loginHost();
        boolean sameHost = host().equals(loginHost);
        long passwords = count("password");
        long usernames = count("username");
        long codes = count("code");
        long others = count("text");
        if (newPassword || passwords > 1) {
            return LoginStep.UNKNOWN;
        }
        if (passwords == 1) {
            if (others > 0 || codes > 0 || usernames > 1) {
                return LoginStep.UNKNOWN;
            }
            return sameHost && wrong(progress) ? LoginStep.WRONG : LoginStep.CREDENTIALS;
        }
        if (codes == 1 && usernames == 0 && others == 0) {
            return sameHost && !progress.blocked() ? LoginStep.CODE : LoginStep.UNKNOWN;
        }
        if (usernames == 1 && codes == 0 && others == 0 && sameHost) {
            return LoginStep.USERNAME;
        }
        if (codes == 0 && !sameHost) {
            return LoginStep.DONE;
        }
        if (codes == 0 && usernames == 0 && progress.submitted().isPresent() && (timeOrigin != progress.submittedOrigin() || others == 0)) {
            return LoginStep.SETTLED;
        }
        return LoginStep.UNKNOWN;
    }


    /**
     * 비밀번호를 제출한 뒤 같은 호스트에 비밀번호 칸이 다시 보일 때 틀렸다는 근거가 있는가. 문서가 새로 열렸거나, 칸에 {@code aria-invalid} 가
     * 있거나, 넣은 칸이 비었다.
     */
    private boolean wrong(Progress progress) {
        if (progress.submitted().filter(step -> step == LoginStep.CREDENTIALS || step == LoginStep.WRONG).isEmpty()) {
            return false;
        }
        return timeOrigin != progress.submittedOrigin() || sureWrong()
            || fields.stream().anyMatch(field -> progress.filled().contains(field.kind()) && field.empty());
    }


    /** 틀렸다는 근거가 확실한가. 문서가 새로 열렸거나 칸에 {@code aria-invalid} 가 있다. 칸이 비기만 한 것은 확실하지 않다. */
    public boolean sureWrong(Progress progress) {
        return timeOrigin != progress.submittedOrigin() || sureWrong();
    }


    /** 칸에 {@code aria-invalid} 표시가 있다. 확실한 틀림의 근거다. */
    public boolean sureWrong() {
        return fields.stream().anyMatch(Field::invalid);
    }
}
