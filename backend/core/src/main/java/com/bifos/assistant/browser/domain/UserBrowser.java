package com.bifos.assistant.browser.domain;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.ColumnDefault;

/**
 * 사용자 한 사람의 브라우저 한 줄이다.
 *
 * <p>상태 전이는 {@code docs/features/browser/user-browser/flow.md} 의 「상태 전이」 가 갖는다. 쿠키와 저장소, 열린 주소는 이 줄에 없다. 로그인 세션은 프로필 디렉터리에만 남는다.
 *
 * <p>한 줄이 일에 배정하는 자리 하나다. {@code work_key} 가 있으면 그 일이 쓰는 중이고, 없으면 빈 자리다. 배정과 반환은 {@code BrowserSeats} 만 한다.
 *
 * <p>전이는 {@link Version} 의 낙관적 잠금으로 하나씩만 일어난다. 허용하지 않는 전이는 {@link ErrorCode#BROWSER_BUSY} 다.
 */
@Entity
@Table(
    name = "user_browser",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_user_browser_seat", columnNames = {"user_id", "seat_no"}),
        @UniqueConstraint(name = "uk_user_browser_work", columnNames = {"user_id", "work_key"})})
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserBrowser extends CreatedAtEntity {

    /** {@code last_active_at} 을 다시 쓰기까지의 최소 간격이다. 화면 입력마다 줄을 고치지 않게 한다. */
    public static final Duration TOUCH_INTERVAL = Duration.ofMinutes(1);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    /** 사용자 안의 자리 번호다. 1부터 센다. */
    @ColumnDefault("1")
    @Column(name = "seat_no", nullable = false, updatable = false)
    private int seatNo;

    /** 지금 이 자리를 쓰는 일의 열쇠다. 빈 자리면 null 이다. */
    @Column(name = "work_key", length = 80)
    private String workKey;

    /** 지금 일에 자리를 배정한 시각이다. 빈 자리면 null 이다. */
    @Column(name = "assigned_at")
    private Instant assignedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private UserBrowserStatus status;

    /** 프로필 디렉터리 이름이다. {@code SHA-256("u" + userId)} 의 소문자 16진수 64자리다. 첨부 디렉터리 키와 같은 계산이지만 루트가 다르다. */
    @Column(name = "profile_key", nullable = false, updatable = false, length = 64, columnDefinition = "CHAR(64)")
    private String profileKey;

    /** 켜져 있을 때만 있다. */
    @Convert(converter = BrowserRefConverter.class)
    @Column(name = "container_id", length = 80)
    private BrowserRef browserRef;

    /**
     * 지금 다룰 수 있는 브라우저의 번호다. 서비스 열쇠 파일을 넘겨받고 떴다는 뜻이고, {@link #browserRef} 와 같을 때만 지금 열쇠를 갖고 있다. 다르면
     * 다음에 쓸 때 껐다 켠다. 열쇠는 이 줄에 두지 않는다.
     */
    @Convert(converter = BrowserRefConverter.class)
    @Column(name = "service_container_id", length = 80)
    private BrowserRef controlledRef;

    /** {@code FAILED} 의 까닭이다. Control Plane 이 정한 코드만 넣는다. */
    @Column(name = "last_error", length = 40)
    private String lastError;

    @Column(name = "last_active_at")
    private Instant lastActiveAt;

    @Column(name = "started_at")
    private Instant startedAt;

    /** 화면을 다른 일에 내준 시각이다. 오래된 엔티티 저장과 겹쳐도 조건부 갱신만 이 값을 쓴다. */
    @Column(name = "screen_passed_at", insertable = false, updatable = false)
    private Instant screenPassedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;


    public BrowserSeat seat() {
        return new BrowserSeat(userId, seatNo);
    }


    /** 이번 켜기와 마지막 화면 인계 중 나중 시각이다. 켜지 않은 브라우저에는 화면이 없다. */
    public Instant screenSince() {
        return startedAt != null && screenPassedAt != null && screenPassedAt.isAfter(startedAt) ? screenPassedAt : startedAt;
    }


    /** 새 브라우저다. 컨테이너 없이 {@code STOPPED} 로 생긴다. */
    public static UserBrowser create(Long userId, String profileKey, Instant now) {
        return seat(userId, 1, profileKey, now);
    }


    /** 그 번호의 새 자리다. 아직 어느 일에도 배정하지 않았다. */
    public static UserBrowser seat(Long userId, int seatNo, String profileKey, Instant now) {
        UserBrowser browser = new UserBrowser();
        browser.userId = userId;
        browser.seatNo = seatNo;
        browser.profileKey = profileKey;
        browser.status = UserBrowserStatus.STOPPED;
        browser.updatedAt = now;
        return browser;
    }


    /** 빈 자리를 그 일에 배정한다. 끄는 중이거나 끄지 못해 컨테이너가 남은 자리는 배정하지 않는다. */
    public void assign(String work, Instant now) {
        if (!free()) {
            throw new ApiException(ErrorCode.BROWSER_BUSY, "browser seat is not free");
        }
        this.workKey = work;
        this.assignedAt = now;
        this.updatedAt = now;
    }


    /** 일이 자리를 돌려준다. 컨테이너와 프로필은 건드리지 않는다. */
    public void release(Instant now) {
        this.workKey = null;
        this.assignedAt = null;
        this.updatedAt = now;
    }


    /** 일에 배정할 수 있는 빈 자리인가. */
    public boolean free() {
        return workKey == null && status != UserBrowserStatus.STOPPING && status != UserBrowserStatus.STARTING && !leftover();
    }


    /** 상한에 세는 자리인가. 배정했거나 컨테이너가 돌고 있을 수 있으면 센다. */
    public boolean occupied() {
        return workKey != null || leftover() || status == UserBrowserStatus.STARTING || status == UserBrowserStatus.RUNNING
            || status == UserBrowserStatus.STOPPING;
    }


    /** 끄다 실패해 컨테이너가 남았을 수 있는가. */
    private boolean leftover() {
        return status == UserBrowserStatus.FAILED && browserRef != null;
    }


    /** 켜기를 시작한다. 멈춰 있거나 실패한 줄만 켠다. */
    public void beginStart(Instant now) {
        require(UserBrowserStatus.STOPPED, UserBrowserStatus.FAILED);
        this.status = UserBrowserStatus.STARTING;
        this.browserRef = null;
        this.controlledRef = null;
        this.lastError = null;
        this.updatedAt = now;
    }


    /** 서비스가 준비됐다고 답했다. 켠 시각과 마지막 활동 시각을 지금으로 두고, 열쇠를 넘긴 컨테이너로 같은 번호를 적는다. */
    public void markRunning(BrowserRef browser, Instant now) {
        require(UserBrowserStatus.STARTING);
        this.status = UserBrowserStatus.RUNNING;
        this.browserRef = browser;
        this.controlledRef = browser;
        this.startedAt = now;
        this.lastActiveAt = now;
        this.lastError = null;
        this.updatedAt = now;
    }


    /** 켜거나 멈추다 실패했다. 컨테이너 번호는 그대로 두어 다음 끄기가 지울 수 있게 한다. */
    public void markFailed(String code, Instant now) {
        require(UserBrowserStatus.STARTING, UserBrowserStatus.STOPPING);
        this.status = UserBrowserStatus.FAILED;
        this.lastError = code;
        this.updatedAt = now;
    }


    /**
     * 컨테이너가 서비스를 다시 띄우다 한도를 넘겨 스스로 끝났다. 번호를 비우고 {@code FAILED} 로 둔다. 컨테이너는 이 줄을 저장한 쪽이 지운다.
     * 다음 요청이 다시 켠다.
     */
    public void markServiceFailed(String code, Instant now) {
        require(UserBrowserStatus.RUNNING);
        this.status = UserBrowserStatus.FAILED;
        this.browserRef = null;
        this.controlledRef = null;
        this.startedAt = null;
        this.lastError = code;
        this.updatedAt = now;
    }


    /** 끄다 실패해 남은 컨테이너를 지웠다. 줄은 {@code FAILED} 로 두고 컨테이너 번호만 비운다. */
    public void clearLeftoverContainer(Instant now) {
        require(UserBrowserStatus.FAILED);
        this.browserRef = null;
        this.controlledRef = null;
        this.updatedAt = now;
    }


    /** 끄기를 시작한다. 켜져 있거나 실패한 줄만 끈다. */
    public void beginStop(Instant now) {
        require(UserBrowserStatus.RUNNING, UserBrowserStatus.FAILED);
        this.status = UserBrowserStatus.STOPPING;
        this.updatedAt = now;
    }


    /** 컨테이너를 지웠다. */
    public void markStopped(Instant now) {
        require(UserBrowserStatus.STOPPING);
        this.status = UserBrowserStatus.STOPPED;
        this.browserRef = null;
        this.controlledRef = null;
        this.startedAt = null;
        this.lastError = null;
        this.updatedAt = now;
    }


    /**
     * 실제 컨테이너가 없거나 꺼져 있어 {@code STOPPED} 로 맞춘다. 상태 맞추기만 부른다.
     *
     * <p>{@code RUNNING} 인데 컨테이너가 사라졌거나, {@code STARTING} 과 {@code STOPPING} 이 오래 그대로인 줄이다. 남은 컨테이너는 부르는
     * 쪽이 먼저 지운다.
     */
    public void resetStopped(Instant now) {
        require(UserBrowserStatus.RUNNING, UserBrowserStatus.STARTING, UserBrowserStatus.STOPPING);
        this.status = UserBrowserStatus.STOPPED;
        this.browserRef = null;
        this.controlledRef = null;
        this.startedAt = null;
        this.lastError = null;
        this.updatedAt = now;
    }


    /**
     * 화면 입력이나 중계 통신이 있었다. 마지막 기록에서 {@link #TOUCH_INTERVAL} 이 지나지 않았으면 쓰지 않는다.
     *
     * @return 마지막 활동 시각을 바꿨으면 참
     */
    public boolean touch(Instant now) {
        if (lastActiveAt != null && now.isBefore(lastActiveAt.plus(TOUCH_INTERVAL))) {
            return false;
        }
        this.lastActiveAt = now;
        this.updatedAt = now;
        return true;
    }


    /** 지금 컨테이너가 서비스 열쇠 파일을 받고 떴는가. Control Plane 이 열쇠를 잃고 줄을 비웠으면 거짓이다. */
    public boolean keyHanded() {
        return browserRef != null && browserRef.equals(controlledRef);
    }


    private void require(UserBrowserStatus... expected) {
        if (!Arrays.asList(expected).contains(status)) {
            throw new ApiException(
                ErrorCode.BROWSER_BUSY,
                "user browser must be one of " + Arrays.toString(expected) + " but is " + status);
        }
    }
}
