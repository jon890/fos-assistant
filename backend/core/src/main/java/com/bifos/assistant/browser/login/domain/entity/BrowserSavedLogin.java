package com.bifos.assistant.browser.login.domain.entity;

import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 사용자가 사이트 하나에 저장한 로그인 정보와 그 사용 기록이다(docs/features/browser/in-chat-login/design.md 의 「PR2 저장 표」).
 *
 * <p>{@code user_browser} 와 수명이 달라 브라우저를 지워도 남는다. 아이디와 비밀번호는 암호문만 두고, 원문은 이 객체에도 없다. 지운 줄은 두
 * 암호문과 key 번호가 비고 스위치와 기록은 남는다. 로그인 방식({@code login_method})만 있고 값은 없는 줄도 있다(설계 「PR7 로그인 방식 저장」).
 *
 * <p>간편인증 줄({@link SavedLoginKind#SIMPLE_AUTH})은 아이디와 비밀번호 칸이 비고 본인 정보 JSON 의 암호문({@code identity_sealed}) 하나만
 * 둔다. 사이트의 것이 아니라 사람의 것이라 사용자마다 한 줄이고 {@link #EVERY_SITE} 를 사이트로 적는다.
 *
 * <p>저장한 계좌 줄({@link SavedLoginKind#BANK_ACCOUNT})도 사용자마다 하나이고, 계좌 목록 JSON 의 암호문을 {@code identity_sealed} 에 둔다. 이 줄의
 * {@code history} 는 {@link SavedLoginHistory} 가 아니라 {@code browser.bankaccount} 가 읽고 쓰는 모양이다.
 *
 * <p>모든 갱신은 같은 트랜잭션에서 새로 읽은 엔티티로 하고 {@link Version} 으로 조건을 건다(rule-68).
 */
@Entity
@Table(
    name = "browser_saved_login",
    uniqueConstraints = @UniqueConstraint(name = "uk_browser_saved_login_user_kind_site", columnNames = {"user_id", "kind", "site"}))
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BrowserSavedLogin {

    /** 사람마다 하나인 간편인증 줄과 계좌 줄의 사이트와 로그인 호스트다. 도메인이 될 수 없는 값이라 유일 키가 사용자마다 한 줄을 지킨다. */
    public static final String EVERY_SITE = "*";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "site", nullable = false, updatable = false, length = 253)
    private String site;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 16)
    private SavedLoginKind kind;

    /** 마지막으로 저장하거나 방식을 기록한 로그인 화면 호스트의 기록이다. 값을 넣는 범위는 {@link #site}(등록 도메인)로 정한다. */
    @Column(name = "login_host", nullable = false, length = 253)
    private String loginHost;

    @Column(name = "username_sealed", length = 1024)
    private String usernameSealed;

    @Column(name = "password_sealed", length = 1024)
    private String passwordSealed;

    /** 본인 정보 줄에 주민등록번호 뒷자리는 넣지 않는다. 화면에 넣기 직전에만 모두 푼다. */
    @Column(name = "identity_sealed", length = 4096)
    private String identitySealed;

    /** 암호문 칸들을 감싼 {@code user_data_key.id} 다. 다른 암호문 칸처럼 외래 키를 두지 않는다. */
    @Column(name = "content_key_id")
    private Long contentKeyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private SavedLoginStatus status;

    /** 저장과 자동 다시 로그인의 스위치다. 값을 지워도 남아, 꺼 둔 저장이 지우기로 다시 켜지지 않는다. */
    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "saved_at", nullable = false)
    private Instant savedAt;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    /** 비면 방식을 모른다. 스위치가 꺼진 줄은 이 칸을 쓰지도 새로 적지도 않는다. 모양은 {@code LoginMethod} 가 갖는다. */
    @Column(name = "login_method", length = 1000)
    private String loginMethod;

    /** 값을 지운 뒤 브라우저의 그 사이트 쿠키를 다 지울 때까지 참이다. 쿠키 지우기에 실패하면 참으로 두고 켜진 브라우저를 끈다. */
    @Column(name = "cookie_clear_pending", nullable = false)
    private boolean cookieClearPending;

    @Column(name = "history", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String history;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;


    /** 값 없이 새 줄을 만든다. 줄 번호가 AAD 에 들어가므로 넣은 뒤 같은 트랜잭션에서 {@link #storeValues} 로 암호문을 채운다. */
    public static BrowserSavedLogin empty(Long userId, String site, String loginHost, Instant now) {
        BrowserSavedLogin row = new BrowserSavedLogin();
        row.userId = userId;
        row.site = site;
        row.kind = SavedLoginKind.LOGIN;
        row.loginHost = loginHost;
        row.status = SavedLoginStatus.READY;
        row.enabled = true;
        row.savedAt = now;
        row.history = SavedLoginHistory.empty().toJson();
        return row;
    }


    /** 값 없이 새 간편인증 줄을 만든다. 넣은 뒤 같은 트랜잭션에서 {@link #storeIdentity} 로 암호문을 채운다. */
    public static BrowserSavedLogin emptyIdentity(Long userId, Instant now) {
        BrowserSavedLogin row = empty(userId, EVERY_SITE, EVERY_SITE, now);
        row.kind = SavedLoginKind.SIMPLE_AUTH;
        return row;
    }


    /** 값 없이 새 계좌 줄을 만든다. 넣은 뒤 같은 트랜잭션에서 {@link #storeAccounts} 로 암호문을 채운다. */
    public static BrowserSavedLogin emptyAccounts(Long userId, String notesJson, Instant now) {
        BrowserSavedLogin row = empty(userId, EVERY_SITE, EVERY_SITE, now);
        row.kind = SavedLoginKind.BANK_ACCOUNT;
        row.history = notesJson;
        return row;
    }


    /** 값이 있는 줄인가. 지운 줄은 거짓이다. 간편인증 줄과 계좌 줄은 {@code identity_sealed} 의 암호문을 본다. */
    public boolean hasValues() {
        if (kind != SavedLoginKind.LOGIN) {
            return identitySealed != null && contentKeyId != null;
        }
        return usernameSealed != null && passwordSealed != null && contentKeyId != null;
    }


    /** 본인 정보의 암호문을 쓰고 쓸 수 있는 상태로 둔다. */
    public void storeIdentity(String identitySealed, Long keyId, Instant now) {
        this.identitySealed = identitySealed;
        this.contentKeyId = keyId;
        this.status = SavedLoginStatus.READY;
        this.savedAt = now;
    }


    /** 계좌 목록의 암호문과 그 요약을 함께 바꾼다. */
    public void storeAccounts(String accountsSealed, Long keyId, String notesJson, Instant now) {
        storeIdentity(accountsSealed, keyId, now);
        this.history = notesJson;
    }


    /** 계좌 목록의 암호문과 요약을 함께 비운다. */
    public void clearAccounts(String notesJson) {
        clearValues();
        this.history = notesJson;
    }


    /**
     * 암호문을 쓰고 받은 상태로 둔다. 로그인 호스트도 이번 로그인의 것으로 바꾼다.
     *
     * @param status 그 값으로 로그인이 끝났으면 {@code READY}, 로그인한 적이 없으면 {@code UNVERIFIED}
     */
    public void storeValues(String loginHost, String usernameSealed, String passwordSealed, Long keyId, SavedLoginStatus status, Instant now) {
        this.loginHost = loginHost;
        this.usernameSealed = usernameSealed;
        this.passwordSealed = passwordSealed;
        this.contentKeyId = keyId;
        this.status = status;
        this.savedAt = now;
    }


    /** 암호문과 key 번호를 비운다. 스위치와 기록, 로그인 호스트는 남긴다. */
    public void clearValues() {
        this.usernameSealed = null;
        this.passwordSealed = null;
        this.identitySealed = null;
        this.contentKeyId = null;
    }


    /** 로그인 방식이 있는가. 값 없이 방식만 있는 줄도 목록에 보인다. */
    public boolean hasMethod() {
        return loginMethod != null;
    }


    /**
     * 로그인 방식을 둔다. 값이 없는 줄이면 로그인 호스트도 방식을 기록할 때의 것으로 바꾸고, 지운 비밀번호의 다시 확인 상태를 풀어 쓸 수 있음으로 둔다. 값이
     * 있는 줄의 호스트와 상태는 그 값의 것이라 그대로 둔다.
     */
    public void rememberMethod(String methodJson, String host) {
        this.loginMethod = methodJson;
        if (!hasValues()) {
            this.loginHost = host;
            this.status = SavedLoginStatus.READY;
        }
    }


    /** 로그인 방식을 지운다. 다음 로그인에 다시 선택지가 보인다. */
    public void clearMethod() {
        this.loginMethod = null;
    }


    public void changeCookieClearPending(boolean pending) {
        this.cookieClearPending = pending;
    }


    /** 저장값과 방식을 지우고, 브라우저가 있으면 사이트 쿠키를 지울 표시를 남긴다. */
    public void disconnect(Instant now, boolean hasBrowser) {
        if (hasValues() || hasMethod()) {
            clearValues();
            clearMethod();
            replaceHistory(readHistory().add(SavedLoginEvent.DELETED, null, now));
            changeCookieClearPending(hasBrowser);
        }
    }


    /** 저장한 줄로 다시 로그인했다. 간편 로그인 방식으로 쓴 때도 여기 오므로 값의 상태는 바꾸지 않는다. */
    public void markUsed(Instant now) {
        this.lastUsedAt = now;
    }


    /** 저장한 아이디와 비밀번호를 넣고 제출해 로그인이 끝났다. 확인 안 됨인 값이면 쓸 수 있음으로 바꾼다(in-chat-login 스펙 REQ39). */
    public void confirmValues() {
        if (status == SavedLoginStatus.UNVERIFIED) {
            this.status = SavedLoginStatus.READY;
        }
    }


    /** 비밀번호가 틀렸다는 화면이 확실히 나왔다. 사람이 다시 로그인해 저장할 때까지 다시 로그인에 쓰지 않는다. */
    public void markRecheck() {
        this.status = SavedLoginStatus.RECHECK;
    }


    public void changeEnabled(boolean enabled) {
        this.enabled = enabled;
    }


    public SavedLoginHistory readHistory() {
        return SavedLoginHistory.parse(history);
    }


    public void replaceHistory(SavedLoginHistory next) {
        this.history = next.toJson();
    }
}
