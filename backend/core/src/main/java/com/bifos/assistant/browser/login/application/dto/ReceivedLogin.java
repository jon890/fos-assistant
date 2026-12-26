package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginSites;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 사람이 한 사이트에서 낸 아이디와 비밀번호 한 벌이다. 받은 사이트와 때, 사이트의 답을 값과 함께 묶어 쥐기, 다시 넣기, 저장이 모두 이 묶음만 주고받는다
 * (docs/features/browser/in-chat-login/design.md 의 「PR11 저장하는 때」). 묶음은 바꾸지 않고 새로 만든다. 값 바이트는 묶음마다 따로 갖고, 다 쓴 쪽이
 * {@link #wipe()} 로 지운다.
 *
 * @param site 값을 받은 화면의 등록 도메인이고 저장할 줄이다
 * @param host 값을 받은 화면의 호스트. 아직 사이트에 내지 않아 모르면 null 이다
 * @param username 아이디. 받지 않았으면 null 이다
 * @param password 비밀번호. 받지 않았으면 null 이다
 * @param sent 이번에 사이트에 낸 칸의 종류. 아이디를 먼저 받는 사이트에서 비밀번호를 이어 내면 둘 다 든다
 * @param at 사람이 그 비밀번호(없으면 아이디)를 낸 때. 서버가 다시 넣은 때는 아니다. 저장값과 앞뒤를 견주고 10분 수명을 센다
 * @param state 그 값에 대한 사이트의 답
 * @param passwordField 비밀번호를 낸 칸의 해시. 같은 칸인지 비교하는 데만 쓴다. 사이트에 아직 내지 않았거나 어느 칸인지 모르면 null 이다
 */
public record ReceivedLogin(String site, String host, byte[] username, byte[] password, Set<String> sent, Instant at, State state,
    String passwordField) {


    public static final String USERNAME = "username";
    public static final String PASSWORD = "password";

    public enum State {
        /** 사이트에 아직 내지 않고 쥐고 있다. 로그인이 끝나도 그 값으로 로그인한 적이 없어 확인 안 됨이다(in-chat-login 스펙 DECISION112). */
        HELD,
        /** 사이트에 냈다. 로그인이 끝나면 확인된 값이다. */
        SUBMITTED,
        /** 사이트가 받지 않았거나 로그인됐는지 확인하지 못했다. 끝나거나 닫힐 때 확인 안 됨으로 저장한다. */
        REJECTED,
        /**
         * 낸 화면이 새로 열리지 않은 채 낸 칸이 글 없이 그대로 보인다. 응답이 느린 것인지 받지 않은 것인지 아직 모른다. 새로 낸 값 없이 로그인이 끝나면 확인된 값이고, 그전에
         * 닫히거나 다시 요청하면 저장하지 않는다.
         */
        RETURNED,
        /** 사이트가 틀린 값이라고 했거나, 새로 연 화면이 낸 칸을 다시 물었다. */
        WRONG
    }


    public ReceivedLogin {
        Objects.requireNonNull(site, "site");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(state, "state");
        sent = Set.copyOf(sent);
        username = username == null || username.length == 0 ? null : username;
    }


    /** 받은 값의 사본으로 새 묶음을 만든다. */
    public static ReceivedLogin of(String site, String host, byte[] username, byte[] password, Instant at, State state) {
        Set<String> sent = new HashSet<>();
        if (state != State.HELD && username != null) {
            sent.add(USERNAME);
        }
        if (state != State.HELD && password != null) {
            sent.add(PASSWORD);
        }
        return new ReceivedLogin(site, host, copy(username), copy(password), sent, at, state, null);
    }


    /** 같은 값에 비밀번호를 낸 칸의 해시를 붙인다. 값 바이트는 복사하지 않고 함께 쓴다. */
    public ReceivedLogin inPasswordField(String field) {
        return new ReceivedLogin(site, host, username, password, sent, at, state, field);
    }


    /** 같은 화면의 같은 비밀번호 칸에 낸 값인가. 어느 칸인지 모르면 같다고 보지 않는다. */
    public boolean samePasswordField(String otherSite, String otherHost, Optional<String> field) {
        return field.isPresent() && field.get().equals(passwordField) && site.equals(otherSite) && Objects.equals(host, otherHost);
    }


    /**
     * 같은 사이트의 앞 묶음에 이 묶음을 이어 붙인 새 묶음이다. 비밀번호만 냈으면 앞서 낸 아이디를 쓴다. 아이디만 냈으면 사이트가 아이디부터 다시 물은 새 시도다. 앞
     * 비밀번호는 이 시도에서 내지 않았으므로 같은 아이디여도 잇지 않는다. 앞 비밀번호를 아직 사이트에 내지 않고 쥐고 있을 때만 같은 아이디에 이어 둔다.
     */
    public ReceivedLogin after(ReceivedLogin before) {
        if (before == null) {
            return copy();
        }
        if (password == null && before.state == State.HELD && Arrays.equals(username, before.username)) {
            return before.copy();
        }
        if (username != null) {
            return copy();
        }
        Set<String> together = new HashSet<>(sent);
        together.addAll(before.sent);
        return new ReceivedLogin(site, host, copy(before.username), copy(password), together, at, state, passwordField);
    }


    /** 사이트에 실제로 낸 아이디와 비밀번호이고, 사이트가 틀렸다거나 받지 않았다고 하지 않았는가. 로그인이 끝났을 때 이 값만 확인된 값이다. */
    public boolean passed() {
        return whole() && state == State.SUBMITTED;
    }


    /** 사이트가 틀렸다고 했거나 글 없이 돌아와, 로그인이 끝나지 않는 한 저장하지도 다시 넣지도 않는 값인가. */
    public boolean refused() {
        return state == State.WRONG || state == State.RETURNED;
    }


    /** 값 바이트를 따로 갖는 같은 묶음이다. */
    public ReceivedLogin copy() {
        return new ReceivedLogin(site, host, copy(username), copy(password), sent, at, state, passwordField);
    }


    /** 같은 값에 사이트의 답을 새로 적은 사본이다. */
    public ReceivedLogin answered(State answer) {
        return new ReceivedLogin(site, host, copy(username), copy(password), sent, at, answer, passwordField);
    }


    /** 아이디와 비밀번호가 다 있는가. 다 있어야 저장하고 다시 넣는다. */
    public boolean whole() {
        return username != null && password != null;
    }


    /** 그 사이트에서 받은 값인가. */
    public boolean from(String other) {
        return other != null && LoginSites.key(site).equals(LoginSites.key(other));
    }


    public boolean sameValues(ReceivedLogin other) {
        return Arrays.equals(username, other.username) && Arrays.equals(password, other.password);
    }


    /**
     * 그 낸 값이 이 묶음의 것인가. 아이디를 먼저 받는 사이트에서 이 묶음의 아이디만 다시 냈으면 비밀번호가 없어도 참이다. 사이트가 아이디를 기억해 비밀번호만 냈으면 이
     * 묶음의 아이디로 낸 것으로 보고 비밀번호만 견준다.
     */
    public boolean covers(ReceivedLogin submitted) {
        if (submitted.username == null && submitted.password != null) {
            return Arrays.equals(password, submitted.password);
        }
        return sameValues(submitted) || submitted.password == null && at.equals(submitted.at) && Arrays.equals(username, submitted.username);
    }


    public boolean before(Instant cutoff) {
        return at.isBefore(cutoff);
    }


    public byte[] value(String kind) {
        return USERNAME.equals(kind) ? username : PASSWORD.equals(kind) ? password : null;
    }


    /** 사이트에 넣을 칸들의 사본이다. 부르는 쪽이 넣은 뒤 지운다. */
    public LoginValues values(Collection<String> kinds) {
        Map<String, byte[]> copies = new HashMap<>();
        kinds.forEach(kind -> copies.put(kind, value(kind).clone()));
        return new LoginValues(copies);
    }


    /** 저장소에 넘길 사본이다. 저장소가 쓴 뒤 지운다. */
    public LoginCredentials credentials() {
        return new LoginCredentials(username == null ? new byte[0] : username.clone(), password == null ? new byte[0] : password.clone());
    }


    public void wipe() {
        for (byte[] value : new byte[][] {username, password}) {
            if (value != null) {
                Arrays.fill(value, (byte)0);
            }
        }
    }


    private static byte[] copy(byte[] value) {
        return value == null ? null : value.clone();
    }


    @Override
    public String toString() {
        return "ReceivedLogin[값 숨김]";
    }
}
