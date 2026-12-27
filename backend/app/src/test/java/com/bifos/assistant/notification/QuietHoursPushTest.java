package com.bifos.assistant.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.application.PushDeviceService;
import com.bifos.assistant.notification.application.QuietHoursService;
import com.bifos.assistant.notification.application.dto.PushRegistration;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.VapidKeys;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.RecordingWebPushClient;
import com.bifos.assistant.testsupport.RecordingWebPushClient.Sent;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 사용자마다 정한 조용한 시간에 기기로 보내는 것만 멈추고, 미룬 알림이 바뀐 설정을 따르는지 본다(알림 스펙 REQ11, REQ12, DECISION26). */
@BackendIntegrationTest
class QuietHoursPushTest {

    private static final Duration WAIT = Duration.ofSeconds(20);
    /** 서울 2026-12-01 23시다. */
    private static final Instant NIGHT = Instant.parse("2026-12-01T14:00:00Z");
    /** 서울 2026-12-02 06시다. */
    private static final Instant SIX = Instant.parse("2026-12-01T21:00:00Z");
    /** 서울 2026-12-02 07시다. */
    private static final Instant SEVEN = Instant.parse("2026-12-01T22:00:00Z");

    @Autowired
    NotificationService notifications;

    @Autowired
    QuietHoursService quietHours;

    @Autowired
    PushDeviceService devices;

    @Autowired
    RecordingWebPushClient client;

    @Autowired
    TrackingBackgroundTasks background;

    @Autowired
    VapidKeys keys;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    TestClock clock;

    private final List<Long> createdUsers = new ArrayList<>();
    private final List<Long> createdPeople = new ArrayList<>();
    private CurrentUser alice;
    private CurrentUser bob;


    @BeforeEach
    void setUp() {
        clock.set(NIGHT);
        alice = userWithDevice("alice");
        bob = userWithDevice("bob");
    }


    @AfterEach
    void tearDown() {
        users.deleteAllById(createdUsers);
        people.deleteAllById(createdPeople);
    }


    @ParameterizedTest
    @EnumSource(value = NotificationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "PUSH_DEVICES_RESET")
    @DisplayName("승인, 질문, 예약 작업, 다시 연결, AI 구독, 관리자 알림까지 모든 종류를 조용한 시간에는 기기로 보내지 않고 목록에만 남기며 아침에 다시 보내지 않는다")
    void everyKindStaysInListWithoutPush(NotificationKind kind) throws Exception {
        notify(alice, kind);
        background.awaitIdle(WAIT);

        assertThat(client.sent()).as("기기").isEmpty();
        assertThat(kindsOf(alice)).as("목록").containsExactly(kind);
        assertThat(notifications.unreadCount(alice.id())).as("읽지 않은 수").isEqualTo(1);

        clock.set(SEVEN);
        assertThat(notifications.releaseDue(alice.id(), SEVEN, 10)).isZero();
        background.awaitIdle(WAIT);
        assertThat(client.sent()).as("아침에 다시 보내지 않는다").isEmpty();
    }


    @ParameterizedTest(name = "{0}~{1} 의 {2} 에 기기로 보낸 수 {3}")
    @CsvSource({
        "22:00, 07:00, 2026-12-01T12:59:59Z, 1",
        "22:00, 07:00, 2026-12-01T13:00:00Z, 0",
        "22:00, 07:00, 2026-12-01T21:59:59Z, 0",
        "22:00, 07:00, 2026-12-01T22:00:00Z, 1",
        "13:00, 15:00, 2026-12-01T03:59:59Z, 1",
        "13:00, 15:00, 2026-12-01T04:00:00Z, 0",
        "13:00, 15:00, 2026-12-01T05:59:59Z, 0",
        "13:00, 15:00, 2026-12-01T06:00:00Z, 1",
        "13:00, 15:00, 2026-12-01T14:00:00Z, 1"})
    @DisplayName("정한 시작 시각부터 끝 시각 직전까지만 기기로 보내지 않는다. 자정을 넘는 시간과 넘지 않는 시간 모두 서울 시각으로 본다")
    void pushStopsOnlyInsideTheChosenHours(String start, String end, Instant now, int pushes) throws Exception {
        quietHours.change(alice, true, start, end);
        clock.set(now);

        notify(alice, NotificationKind.APPROVAL_REQUESTED);
        background.awaitIdle(WAIT);

        assertThat(client.sent()).hasSize(pushes);
        assertThat(kindsOf(alice)).containsExactly(NotificationKind.APPROVAL_REQUESTED);
    }


    @Test
    @DisplayName("사용자 둘의 설정이 다르면 각자의 설정을 따른다. 끈 사람은 밤에도 받고 켠 사람은 받지 않으며, 미룬 알림도 각자의 끝 시각에 나간다")
    void eachUserFollowsOwnSettings() throws Exception {
        quietHours.change(bob, false, "22:00", "07:00");
        notify(alice, NotificationKind.TASK_SUCCEEDED);
        notify(bob, NotificationKind.TASK_SUCCEEDED);
        background.awaitIdle(WAIT);
        assertThat(client.sent()).extracting(Sent::endpoint).containsExactly(endpoint("bob"));

        quietHours.change(bob, true, "22:00", "06:00");
        // 바꾼 뒤 백그라운드로 도는 내보내기가 시계를 옮긴 뒤에 돌면 6시로 읽고 미룬 알림을 먼저 낸다
        background.awaitIdle(WAIT);
        notifyAfterQuiet(alice);
        notifyAfterQuiet(bob);
        clock.set(SIX);
        assertThat(notifications.releaseDue(SIX, 10)).as("6시에는 끝 시각이 6시인 사람만").isEqualTo(1);
        background.awaitIdle(WAIT);
        assertThat(client.sent()).extracting(Sent::endpoint).containsExactly(endpoint("bob"), endpoint("bob"));

        clock.set(SEVEN);
        assertThat(notifications.releaseDue(SEVEN, 10)).isEqualTo(1);
        background.awaitIdle(WAIT);
        assertThat(client.sent()).extracting(Sent::endpoint).containsExactly(endpoint("bob"), endpoint("bob"), endpoint("alice"));
    }


    @Test
    @DisplayName("미룬 뒤 끝 시각을 앞당기면 새 끝 시각에, 늦추면 원래 시각이 아니라 새 끝 시각에 한 번만 보낸다")
    void deferredFollowsChangedEnd() throws Exception {
        notifyAfterQuiet(alice);
        notifyAfterQuiet(bob);
        quietHours.change(alice, true, "22:00", "06:00");
        quietHours.change(bob, true, "22:00", "08:00");
        background.awaitIdle(WAIT);
        assertThat(client.sent()).as("바꾼 때도 아직 밤 11시다").isEmpty();

        release(SIX);
        assertThat(client.sent()).as("6시로 앞당긴 사람").extracting(Sent::endpoint).containsExactly(endpoint("alice"));
        release(SEVEN);
        assertThat(client.sent()).as("8시로 늦춘 사람은 7시에 받지 않는다").hasSize(1);
        release(SEVEN.plus(Duration.ofHours(1)));
        assertThat(client.sent()).extracting(Sent::endpoint).containsExactly(endpoint("alice"), endpoint("bob"));
        release(SEVEN.plus(Duration.ofHours(2)));
        assertThat(client.sent()).as("두 번 보내지 않는다").hasSize(2);
        assertThat(kindsOf(alice)).hasSize(1);
        assertThat(kindsOf(bob)).hasSize(1);
    }


    @ParameterizedTest(name = "켜짐 {0}, {1}~{2}")
    @CsvSource({"false, 22:00, 07:00", "true, 22:00, 22:30", "true, 13:00, 15:00"})
    @DisplayName("미룬 알림이 있을 때 조용한 시간을 끄거나 지금이 조용하지 않게 바꾸면 기다리지 않고 바로 한 번 보낸다")
    void turningOffSendsDeferredAtOnce(boolean enabled, String start, String end) throws Exception {
        notifyAfterQuiet(alice);
        background.awaitIdle(WAIT);
        assertThat(kindsOf(alice)).as("미룬 동안 목록에도 없다").isEmpty();

        quietHours.change(alice, enabled, start, end);
        background.awaitIdle(WAIT);

        assertThat(client.sent()).hasSize(1);
        assertThat(kindsOf(alice)).containsExactly(NotificationKind.MORNING_BRIEFING);
        release(SEVEN);
        assertThat(client.sent()).as("원래 시각에 또 보내지 않는다").hasSize(1);
    }


    @ParameterizedTest(name = "켜짐 {0}, 서울 {1}~{2} 의 {3} 에 생긴 알림의 표시 {4}")
    @CsvSource({
        "true, 22:00, 07:00, 2026-12-01T12:59:59Z, false",
        "true, 22:00, 07:00, 2026-12-01T13:00:00Z, true",
        "true, 22:00, 07:00, 2026-12-01T21:59:59Z, true",
        "true, 22:00, 07:00, 2026-12-01T22:00:00Z, false",
        "true, 13:00, 15:00, 2026-12-01T04:00:00Z, true",
        "false, 22:00, 07:00, 2026-12-01T14:00:00Z, false"})
    @DisplayName("알림마다 생긴 때가 조용한 시간이었는지 적고, 그 뒤 조용한 시간을 바꿔도 지난 알림의 표시는 그대로다")
    void recordsWhetherCreatedInQuietHours(boolean enabled, String start, String end, Instant now, boolean quiet) throws Exception {
        quietHours.change(alice, enabled, start, end);
        clock.set(now);
        notify(alice, NotificationKind.TASK_SUCCEEDED);
        assertThat(quietMarksOf(alice)).containsExactly(quiet);

        quietHours.change(alice, !quiet, "00:00", "23:59");
        background.awaitIdle(WAIT);
        assertThat(quietMarksOf(alice)).as("설정을 바꾼 뒤").containsExactly(quiet);
    }


    @Test
    @DisplayName("아침까지 미룬 알림은 낸 뒤에도 조용한 시간에 생긴 것으로 남고, 조용하지 않을 때 바로 낸 알림은 아니다")
    void deferredKeepsQuietMarkAfterRelease() throws Exception {
        notifyAfterQuiet(alice);
        release(SEVEN);
        notifyAfterQuiet(alice);

        assertThat(quietMarksOf(alice)).as("최근 것부터").containsExactly(false, true);
    }


    private void release(Instant now) throws Exception {
        clock.set(now);
        notifications.releaseDue(now, 10);
        background.awaitIdle(WAIT);
    }


    private void notify(CurrentUser user, NotificationKind kind) {
        new TransactionTemplate(transactionManager).executeWithoutResult(
            status -> notifications.notify(user.id(), kind, "제목", NoticeBody.label("본문"), null));
    }


    private void notifyAfterQuiet(CurrentUser user) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> notifications.notifyAfterQuiet(
            user.id(), NotificationKind.MORNING_BRIEFING, "제목", NoticeBody.label("본문"), null, null));
    }


    private List<NotificationKind> kindsOf(CurrentUser user) {
        return notifications.page(user, null, 10).items().stream().map(Notification::kind).toList();
    }


    private List<Boolean> quietMarksOf(CurrentUser user) {
        return notifications.page(user, null, 10).items().stream().map(Notification::createdInQuietHours).toList();
    }


    private static String endpoint(String name) {
        return "https://fcm.googleapis.com/fcm/send/quiet-" + name;
    }


    private CurrentUser userWithDevice(String name) {
        String email = name + "-" + UUID.randomUUID() + "@example.com";
        AppUser saved = users.save(AppUser.of(email, name, 1L, UserRole.MEMBER));
        createdPeople.add(people.save(AllowedPerson.of(email, name, "quiet-" + UUID.randomUUID())).id());
        createdUsers.add(saved.id());
        CurrentUser user = new CurrentUser(saved.id(), email, name, 1L, UserRole.MEMBER);
        TestSubscriptionKeys browser = TestSubscriptionKeys.create();
        devices.register(user, new PushRegistration(
            endpoint(name), browser.p256dh(), browser.auth(), "검사 브라우저", "Asia/Seoul", keys.publicKeyBase64Url()));
        return user;
    }
}
