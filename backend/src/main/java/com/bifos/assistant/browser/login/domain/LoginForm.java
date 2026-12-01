package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 판정 식({@code browser/login-form.js})이 읽은 탭 하나의 로그인 칸 모양이다. 칸의 값과 화면 글은 없다.
 *
 * @param url 식이 돈 최상위 주소
 * @param timeOrigin 그 문서가 열린 시각. 새로 열리면 바뀐다
 * @param newPassword 새 비밀번호 표시({@code autocomplete=new-password})가 있는 칸이 있는가
 * @param fields 보이는 글자 칸. 문서 차례다
 */
public record LoginForm(String url, double timeOrigin, boolean newPassword, List<Field> fields) {

    public LoginForm {
        fields = List.copyOf(fields);
    }


    /**
     * 칸 하나다.
     *
     * @param n 식이 매긴 차례 번호. 넣기와 비우기 명령이 같은 차례로 다시 찾는다
     * @param kind {@code username}, {@code password}, {@code code}, {@code text}
     * @param empty 값이 비었는가
     * @param invalid {@code aria-invalid="true"} 인가
     */
    public record Field(int n, String kind, boolean empty, boolean invalid) {
    }

    /**
     * 단계를 정할 때 쓰는 진행이다. 진행 기록이 없으면 {@link #FRESH} 다.
     *
     * @param loginHost 처음 판정한 탭의 최상위 호스트. 진행이 없으면 지금 호스트를 쓴다
     * @param submitted 직전에 우리가 제출한 단계. 제출하지 않았으면 빈 값이다
     * @param submittedOrigin 제출할 때 문서의 {@code timeOrigin}
     * @param filled 직전 제출에서 넣은 칸 종류
     * @param blocked 로그인 호스트가 로그인을 막는 사이트인가. 막으면 인증번호 단계가 없다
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


    /** 판정 표대로 단계를 정한다. 사이트마다 아는 코드는 없다(설계 DECISION2). */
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
        if (codes == 0 && usernames == 0 && progress.submitted().isPresent() && timeOrigin != progress.submittedOrigin()) {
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


    /** 칸에 {@code aria-invalid} 표시가 있다. 확실한 틀림의 근거다. */
    public boolean sureWrong() {
        return fields.stream().anyMatch(Field::invalid);
    }
}
