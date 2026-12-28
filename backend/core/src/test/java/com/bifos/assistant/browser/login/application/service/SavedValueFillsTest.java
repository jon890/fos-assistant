package com.bifos.assistant.browser.login.application.service;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.ServiceScreens;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.ValueFillRequest;
import com.bifos.assistant.browser.login.application.dto.ValueFillRequest.Field;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.domain.type.ValueFillStatus;
import com.bifos.assistant.browser.service.ServiceFixtures;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 비서가 고른 칸에 저장한 값을 넣는 경계와 결과의 기록이다. 브라우저 서비스와 저장소는 대역이고 값은 합성이다. */
@DisplayName("비서가 고른 칸에 저장한 로그인 넣기")
class SavedValueFillsTest {

    private static final Long OWNER = 7L;
    private static final String WORK = "turn:1";
    private static final Long CONVERSATION = 101L;
    private static final String SITE = "example.com";
    private static final Instant AT = Instant.parse("2026-12-26T00:00:00Z");
    /** 넣은 값을 저장한 때다. */
    private static final Instant SAVED_AT = AT.minusSeconds(60);
    private static final Field USERNAME = new Field("e1", "username");
    private static final Field PASSWORD = new Field("e2", "password");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SavedLogins saved = mock(SavedLogins.class);
    private final SavedLoginWorkLogs workLogs = mock(SavedLoginWorkLogs.class);
    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final BrowserLoginLink service = mock(BrowserLoginLink.class);
    private final LoginKeepRecords keeps = mock(LoginKeepRecords.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final SavedValueFills fills = new SavedValueFills(saved, workLogs, driver, service, keeps, tabs);
    /** 서비스가 받은 요청의 사본이다. 보낸 뒤 값을 지우므로 받은 때 옮겨 둔다. */
    private final List<JsonNode> sent = new ArrayList<>();
    private final List<char[]> given = new ArrayList<>();
    private String answer = "{\"status\":\"submitted\"}";


    @BeforeEach
    void setUp() {
        when(saved.valueStatus(OWNER, SITE)).thenReturn(Optional.of(SavedLoginStatus.READY));
        when(saved.valuesSavedAt(OWNER, SITE)).thenReturn(Optional.of(SAVED_AT));
        when(saved.attempt(OWNER, SITE, WORK)).thenReturn(Optional.of(AT));
        when(saved.allows(OWNER, SITE, WORK)).thenReturn(true);
        when(saved.open(eq(OWNER), eq(SITE), anySet())).thenAnswer(ignored -> Optional.of(new LoginCredentials(
            "synthetic-user".getBytes(StandardCharsets.UTF_8), "synthetic-value".getBytes(StandardCharsets.UTF_8))));
        when(workLogs.opening(any(), any(), anyString())).thenReturn(1L, 2L, 3L);
        when(driver.agentHold(any(), any())).thenReturn(() -> {
        });
        doAnswer(call -> Optional.ofNullable(call.<Function<Target, Object>>getArgument(1).apply(new Target(new BrowserRef("c")))))
            .when(driver).onService(any(), any());
        when(tabs.acting(eq(browser(OWNER)), any(Target.class))).thenAnswer(call -> call.<Target>getArgument(1).of(CONVERSATION));
        when(service.fillPicked(any(), any())).thenAnswer(call -> {
            Map<String, Object> request = call.getArgument(1);
            sent.add(JSON.valueToTree(request));
            given.add((char[])request.get("account"));
            return JSON.readTree(answer);
        });
    }


    private static ValueFillRequest request(String url, String work, Field... fields) {
        List<Map<String, Object>> elements = List.of(Map.of("ref", "e1", "kind", "text", "label", "아이디"),
            Map.of("ref", "e2", "kind", "password", "label", "비밀번호"), Map.of("ref", "e3", "kind", "button", "label", "로그인"));
        PageRead read = new PageRead(PageReadStatus.OK, SITE, "", "", false, elements, false, "주소를 섞은 지문");
        return new ValueFillRequest(browser(OWNER), work, 11L, new ScreenRead("T1", read, null, url, "D1"), List.of(fields), "e3", null, false);
    }


    private ValueFillStatus fill(Field... fields) {
        return fills.fill(request("https://login.example.com/", WORK, fields));
    }


    @Test
    @DisplayName("고른 칸과 단추를 저장한 값, 화면이 준 문서 번호 그대로 서비스에 보내고, 보낸 뒤 값을 지운다")
    void sendsPickedFields() {
        assertThat(fill(USERNAME, PASSWORD)).isEqualTo(ValueFillStatus.SUBMITTED);

        JsonNode request = sent.getFirst();
        assertThat(request.path("site").asString()).isEqualTo(SITE);
        assertThat(request.path("work").asString()).isEqualTo(WORK);
        assertThat(request.path("document").asString()).isEqualTo("D1");
        assertThat(request.path("fields").valueStream().map(field -> field.path("ref").asString() + "=" + field.path("secret").asString()))
            .containsExactly("e1=username", "e2=password");
        assertThat(request.path("submit").path("label").asString()).isEqualTo("로그인");
        assertThat(request.path("values").size()).isEqualTo(2);
        assertThat(given.getFirst()).containsOnly('\0');
        verify(saved, never()).undoAttempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("이 일을 시킨 대화의 번호를 서비스에 함께 주어, 로그인한 바로 뒤에 받은 파일을 그 대화에서 저장할 수 있다")
    void tellsConversation() {
        fill(USERNAME, PASSWORD);

        verify(service).fillPicked(argThat(target -> CONVERSATION.equals(target.conversationId())), any());
    }


    @Test
    @DisplayName("브라우저 서비스가 준 화면에서 만든 넣기 요청이, 서비스 테스트가 실제 화면에서 받아들이는 견본과 같다")
    void buildsRequestServiceAccepts() {
        JsonNode sample = ServiceFixtures.fill();
        ScreenRead screen = ServiceScreens.read("T1", sample.path("page"));

        fills.fill(new ValueFillRequest(browser(OWNER), WORK, 11L, screen, List.of(USERNAME, PASSWORD), "e4", null, false));

        assertThat(sent.getFirst()).isEqualTo(sample.path("request"));
    }


    @Test
    @DisplayName("비밀번호만 넣어도 화면의 계정과 비교할 아이디를 함께 보내고, 칸에 넣을 값에는 아이디가 없다")
    void sendsAccountForPasswordOnly() {
        fill(PASSWORD);

        assertThat(sent.getFirst().path("account").asString()).isEqualTo("synthetic-user");
        assertThat(sent.getFirst().path("values").has("username")).isFalse();
    }


    @Test
    @DisplayName("저장한 아이디가 비밀번호와 같을 때만, 아이디만 넣는 화면에서도 비밀번호로 보고 가리라고 서비스에 알린다")
    void tellsWhenAccountIsPassword() {
        fill(USERNAME);
        when(saved.open(eq(OWNER), eq(SITE), anySet())).thenAnswer(ignored -> Optional.of(new LoginCredentials(
            "synthetic-value".getBytes(StandardCharsets.UTF_8), "synthetic-value".getBytes(StandardCharsets.UTF_8))));
        fill(USERNAME);

        assertThat(sent.getFirst().has("accountIsPassword")).isFalse();
        assertThat(sent.getLast().path("accountIsPassword").booleanValue()).isTrue();
        assertThat(sent.getLast().path("values").has("password")).isFalse();
    }


    @Test
    @DisplayName("https 가 아닌 화면, 저장한 값이 없는 사이트, 사이트가 거절한 값이면 작업 기록과 값을 열지 않는다")
    void refusesBeforeOpening() {
        assertThat(fills.fill(request("http://login.example.com/", WORK, PASSWORD))).isEqualTo(ValueFillStatus.NOT_ALLOWED_PAGE);
        when(saved.valueStatus(OWNER, SITE)).thenReturn(Optional.empty());
        assertThat(fill(PASSWORD)).isEqualTo(ValueFillStatus.NO_SAVED_VALUE);
        when(saved.valueStatus(OWNER, SITE)).thenReturn(Optional.of(SavedLoginStatus.RECHECK));
        assertThat(fill(PASSWORD)).isEqualTo(ValueFillStatus.ALREADY_REJECTED);

        verify(saved, never()).open(anyLong(), anyString(), anySet());
        verifyNoInteractions(workLogs, service);
    }


    @Test
    @DisplayName("횟수를 다 썼거나 앞 실행을 모르는 이어 가기면 넣지 않는다")
    void refusesWhenAttemptsUsed() {
        assertThat(fills.fill(request("https://example.com/", null, PASSWORD))).isEqualTo(ValueFillStatus.ATTEMPTS_USED);
        when(saved.valuesSavedAt(OWNER, SITE)).thenReturn(Optional.of(SAVED_AT));
        when(saved.attempt(OWNER, SITE, WORK)).thenReturn(Optional.empty());
        assertThat(fill(PASSWORD)).isEqualTo(ValueFillStatus.ATTEMPTS_USED);

        verifyNoInteractions(service);
    }


    @Test
    @DisplayName("화면에 없는 번호를 고르면 넣지 않고 시도로 세지 않는다")
    void refusesUnknownRef() {
        assertThat(fill(new Field("e9", "password"))).isEqualTo(ValueFillStatus.PAGE_CHANGED);

        verify(saved, never()).attempt(any(), any(), any());
        verifyNoInteractions(service);
    }


    @Test
    @DisplayName("서비스가 화면을 새로 열었거나, 새 비밀번호를 정하는 화면이거나, 칸이 덮여 넣지 않았으면 그 까닭을 돌려주고 시도를 되돌린다")
    void undoesAttemptWhenNotEntered() {
        for (String reason : List.of("reopened", "new_password_page", "covered")) {
            answer = "{\"status\":\"" + reason + "\"}";
            assertThat(fill(PASSWORD).code()).isEqualTo(reason);
        }

        verify(saved, times(3)).undoAttempt(OWNER, SITE, WORK, AT);
        assertThat(fills.signedIn(OWNER, WORK, SITE)).isFalse();
    }


    @Test
    @DisplayName("비밀번호를 거절당할 때마다 비서가 첫 화면부터 아이디를 다시 넣어도, 한 일에서 세 번까지만 하고 그 뒤에는 아이디도 넣지 않는다")
    void boundsRestartedLogins() {
        AtomicReference<SavedLoginHistory> history = new AtomicReference<>(SavedLoginHistory.empty());
        when(saved.allows(OWNER, SITE, WORK)).thenAnswer(ignored -> history.get().allows(WORK, AT));
        when(saved.attempt(OWNER, SITE, WORK)).thenAnswer(ignored -> {
            if (!history.get().allows(WORK, AT)) {
                return Optional.empty();
            }
            history.updateAndGet(before -> before.attemptOf(WORK, AT));
            return Optional.of(AT);
        });
        doAnswer(ignored -> history.updateAndGet(before -> before.withoutAttempt(WORK, AT))).when(saved).undoAttempt(any(), any(), any(), any());

        for (String refusal : List.of("other_account", "page_changed", "other_account")) {
            answer = "{\"status\":\"submitted\"}";
            assertThat(fill(USERNAME)).isEqualTo(ValueFillStatus.SUBMITTED);
            answer = "{\"status\":\"" + refusal + "\"}";
            assertThat(fill(PASSWORD).code()).isEqualTo(refusal);
        }

        assertThat(fill(USERNAME)).isEqualTo(ValueFillStatus.ATTEMPTS_USED);
        assertThat(fill(PASSWORD)).isEqualTo(ValueFillStatus.ATTEMPTS_USED);
        verify(service, times(6)).fillPicked(any(), any());
    }


    @Test
    @DisplayName("서비스의 답을 잃으면 냈는지 모른다고 알리고 시도로 센다")
    void countsLostAnswer() {
        doThrow(new IllegalStateException("lost")).when(service).fillPicked(any(), any());

        assertThat(fill(PASSWORD)).isEqualTo(ValueFillStatus.SUBMITTED_UNKNOWN);
        verify(saved, never()).undoAttempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("서비스가 시한을 넘겼다고 답하면 이미 냈을 수 있으므로 냈는지 모른다고 알리고 시도로 센다")
    void countsLostAnswerAfterTimeout() {
        doThrow(new BrowserLoginLink.Refused("timeout")).when(service).fillPicked(any(), any());

        assertThat(fill(PASSWORD)).isEqualTo(ValueFillStatus.SUBMITTED_UNKNOWN);
        verify(saved, never()).undoAttempt(any(), any(), any(), any());
    }


    @Test
    @DisplayName("아이디 화면과 비밀번호 화면에 나눠 넣어도 시도와 작업 기록은 하나이고, 로그인된 화면이라고 알리면 값을 확인됨으로 바꾼다")
    void twoScreensAreOneLogin() {
        fill(USERNAME);
        fill(PASSWORD);

        assertThat(fills.signedIn(OWNER, WORK, SITE)).isTrue();
        verify(saved, times(1)).attempt(OWNER, SITE, WORK);
        verify(saved).signedIn(OWNER, SITE, WORK, SAVED_AT, false);
        verify(workLogs, times(1)).opening(OWNER, 11L, SITE);
        verify(workLogs).finished(1L, WorkLogResult.DONE);
    }


    @Test
    @DisplayName("사이트가 값을 받지 않았다고 알리면 그 값을 다시 쓰지 않게 하고, 넣은 값이 없는 일의 알림은 기록을 바꾸지 않는다")
    void rejectedValueIsNotReused() {
        fill(USERNAME, PASSWORD);

        fills.rejected(OWNER, "turn:2", SITE);
        verify(saved, never()).rejected(any(), any(), any(), anyBoolean());
        fills.rejected(OWNER, WORK, SITE);
        verify(saved).rejected(OWNER, SITE, SAVED_AT, false);
        assertThat(fills.signedIn(OWNER, WORK, SITE)).isFalse();
    }


    @Test
    @DisplayName("한 일에서 두 사이트에 로그인하면, 로그인됐거나 거절됐거나 사람이 필요하다고 알린 사이트의 기록만 바꾸고 다른 사이트는 결과를 기다린다")
    void settlesOnlyThatSite() {
        String other = "example.org";
        when(saved.valueStatus(OWNER, other)).thenReturn(Optional.of(SavedLoginStatus.UNVERIFIED));
        when(saved.attempt(OWNER, other, WORK)).thenReturn(Optional.of(AT));
        when(saved.open(eq(OWNER), eq(other), anySet())).thenAnswer(ignored -> Optional.of(new LoginCredentials(
            "synthetic-user".getBytes(StandardCharsets.UTF_8), "synthetic-other".getBytes(StandardCharsets.UTF_8))));
        fills.fill(request("https://example.org/", WORK, USERNAME, PASSWORD));
        fill(USERNAME, PASSWORD);

        fills.needsPerson(OWNER, WORK, SITE);
        verify(saved, never()).neededPerson(OWNER, other);
        assertThat(fills.signedIn(OWNER, WORK, SITE)).isTrue();
        verify(saved, never()).signedIn(eq(OWNER), eq(other), any(), any(), anyBoolean());
        verify(workLogs, never()).finished(eq(1L), any());

        fill(USERNAME, PASSWORD);
        fills.rejected(OWNER, WORK, SITE);
        verify(saved, never()).rejected(eq(OWNER), eq(other), any(), anyBoolean());

        assertThat(fills.signedIn(OWNER, WORK, other)).isTrue();
        verify(workLogs).finished(1L, WorkLogResult.DONE);
    }


    @Test
    @DisplayName("이 일이 값을 넣지 않은 사이트로 결과를 알리면 아무것도 적지 않고 맞는 기록이 없다고 돌려주며, 넣은 사이트로 다시 알리면 적는다")
    void tellsWhenNothingMatched() {
        fill(USERNAME, PASSWORD);

        assertThat(fills.signedIn(OWNER, WORK, "example.org")).isFalse();
        assertThat(fills.rejected(OWNER, WORK, "example.org")).isFalse();
        assertThat(fills.needsPerson(OWNER, WORK, "example.org")).isFalse();
        verify(saved, never()).rejected(any(), any(), any(), anyBoolean());
        verify(saved, never()).neededPerson(any(), any());

        assertThat(fills.needsPerson(OWNER, WORK, SITE)).isTrue();
        assertThat(fills.rejected(OWNER, WORK, SITE)).isTrue();
        verify(saved).rejected(OWNER, SITE, SAVED_AT, false);
    }


    @Test
    @DisplayName("저장한 아이디만 냈으면 거절을 알려도 저장한 비밀번호를 틀린 값으로 적지 않고, 다음 화면에서 비밀번호까지 냈으면 적는다")
    void rejectsOnlySubmittedPassword() {
        fill(USERNAME);
        answer = "{\"status\":\"other_account\"}";
        fill(PASSWORD);
        fills.rejected(OWNER, WORK, SITE);
        verify(saved, never()).rejected(any(), any(), any(), anyBoolean());
        verify(workLogs).finished(1L, WorkLogResult.FAILED);

        answer = "{\"status\":\"submitted\"}";
        fill(USERNAME);
        fill(PASSWORD);
        fills.rejected(OWNER, WORK, SITE);
        verify(saved).rejected(OWNER, SITE, SAVED_AT, false);
    }


    @Test
    @DisplayName("비밀번호를 넣고도 사람에게 부탁했으면 그 사이트에 남기고, 사람이 승인해 로그인을 마쳐도 표시를 지우지 않는다")
    void remembersPersonWasNeeded() {
        fills.needsPerson(OWNER, WORK, SITE);
        verify(saved, never()).neededPerson(any(), any());

        fill(USERNAME, PASSWORD);
        fills.needsPerson(OWNER, WORK, SITE);
        verify(saved).neededPerson(OWNER, SITE);

        assertThat(fills.signedIn(OWNER, WORK, SITE)).isTrue();
        verify(saved).signedIn(OWNER, SITE, WORK, SAVED_AT, true);
    }


    @Test
    @DisplayName("사용자가 없는 실행은 값을 내기 전에 사람이 필요했다는 표시를 남기고, 이미 표시가 있으면 값을 꺼내지도 않는다")
    void unattendedMarksBeforeSending() {
        when(saved.markUnattended(OWNER, SITE)).thenReturn(true);
        doAnswer(call -> {
            verify(saved).markUnattended(OWNER, SITE);
            return JSON.readTree(answer);
        }).when(service).fillPicked(any(), any());
        assertThat(unattended(USERNAME, PASSWORD)).isEqualTo(ValueFillStatus.SUBMITTED);
        verify(saved, never()).clearUnattended(any(), any());

        when(saved.markUnattended(OWNER, SITE)).thenReturn(false);
        assertThat(fills.fill(unattended("turn:2", USERNAME, PASSWORD))).isEqualTo(ValueFillStatus.NEEDS_PERSON);
        verify(saved, times(1)).open(any(), any(), anySet());
        verify(saved, never()).attempt(OWNER, SITE, "turn:2");
    }


    @Test
    @DisplayName("사용자가 없는 실행의 표시는 값이 들어가지 않은 거절이면 지우고, 답이 끊겨 냈는지 모르면 남긴다")
    void unattendedKeepsMarkOnlyWhenEntered() {
        when(saved.markUnattended(OWNER, SITE)).thenReturn(true);
        answer = "{\"status\":\"reopened\"}";
        unattended(USERNAME, PASSWORD);
        verify(saved, times(1)).clearUnattended(OWNER, SITE);

        doThrow(new IllegalStateException("lost")).when(service).fillPicked(any(), any());
        assertThat(unattended(USERNAME, PASSWORD)).isEqualTo(ValueFillStatus.SUBMITTED_UNKNOWN);
        verify(saved, times(1)).clearUnattended(OWNER, SITE);
    }


    @Test
    @DisplayName("사용자가 없는 실행이 아이디만 내고 로그인을 마쳤으면 표시를 지우고, 사람이 필요하다고 알렸으면 남기며 이어 넣지도 않는다")
    void unattendedUsernameOnly() {
        when(saved.markUnattended(OWNER, SITE)).thenReturn(true, true, false);
        unattended(USERNAME);
        assertThat(fills.markedHere(OWNER, WORK, SITE)).isTrue();
        assertThat(fills.signedIn(OWNER, WORK, SITE)).isTrue();
        verify(saved, times(1)).clearUnattended(OWNER, SITE);

        unattended(USERNAME);
        fills.needsPerson(OWNER, WORK, SITE);
        verify(saved).neededPerson(OWNER, SITE);
        assertThat(unattended(PASSWORD)).isEqualTo(ValueFillStatus.NEEDS_PERSON);
        fills.signedIn(OWNER, WORK, SITE);
        verify(saved, times(1)).clearUnattended(OWNER, SITE);
    }


    @Test
    @DisplayName("사용자가 없는 실행은 한 사이트에 비밀번호를 한 번만 낸다. 아이디 다음의 비밀번호는 넣고, 그 뒤 비밀번호나 아이디를 다시 내면 거절한다")
    void unattendedSubmitsPasswordOnce() {
        when(saved.markUnattended(OWNER, SITE)).thenReturn(true, false);

        assertThat(unattended(USERNAME)).isEqualTo(ValueFillStatus.SUBMITTED);
        assertThat(unattended(USERNAME)).as("아이디만 다시").isEqualTo(ValueFillStatus.NEEDS_PERSON);
        assertThat(unattended(PASSWORD)).as("아이디 다음의 비밀번호").isEqualTo(ValueFillStatus.SUBMITTED);
        assertThat(fills.markedHere(OWNER, WORK, SITE)).as("이 일이 스스로 남긴 표시").isTrue();
        assertThat(unattended(PASSWORD)).as("비밀번호 다시").isEqualTo(ValueFillStatus.NEEDS_PERSON);
        assertThat(unattended(USERNAME, PASSWORD)).as("처음부터 다시").isEqualTo(ValueFillStatus.NEEDS_PERSON);
        assertThat(sent).hasSize(2);
    }


    @Test
    @DisplayName("사용자가 없는 실행도 넣기만 한 다음에는 같은 일에서 이어 낼 수 있고, 낸 뒤에는 거절한다. 단추를 직접 눌렀을 수 있어 표시는 지우지 않는다")
    void unattendedSubmitsAfterFillingOnly() {
        when(saved.markUnattended(OWNER, SITE)).thenReturn(true, false);

        answer = "{\"status\":\"filled\"}";
        assertThat(unattended(USERNAME)).isEqualTo(ValueFillStatus.FILLED);
        answer = "{\"status\":\"submitted\"}";
        assertThat(unattended(USERNAME)).as("넣은 아이디를 낸다").isEqualTo(ValueFillStatus.SUBMITTED);
        answer = "{\"status\":\"filled\"}";
        assertThat(unattended(PASSWORD)).isEqualTo(ValueFillStatus.FILLED);
        assertThat(unattended(USERNAME)).as("이미 낸 아이디").isEqualTo(ValueFillStatus.NEEDS_PERSON);
        answer = "{\"status\":\"submitted_unknown\"}";
        assertThat(unattended(PASSWORD)).as("넣은 비밀번호를 낸다").isEqualTo(ValueFillStatus.SUBMITTED_UNKNOWN);

        assertThat(unattended(PASSWORD)).as("냈는지 모르면 낸 것으로 본다").isEqualTo(ValueFillStatus.NEEDS_PERSON);
        assertThat(sent).hasSize(4);
        verify(saved, never()).clearUnattended(any(), any());
    }


    @Test
    @DisplayName("사용자가 없는 실행이 비밀번호를 내고 거절을 알리면 표시를 함께 지우고, 넣기만 했거나 아이디만 냈거나 사람이 필요하다고 먼저 알렸으면 남긴다")
    void unattendedRejectionClearsMarkOnlyAfterSending() {
        when(saved.markUnattended(OWNER, SITE)).thenReturn(true);
        unattended(USERNAME, PASSWORD);
        fills.rejected(OWNER, WORK, SITE);
        verify(saved).rejected(OWNER, SITE, SAVED_AT, true);
        assertThat(fills.needsPerson(OWNER, WORK, SITE)).as("거절을 알린 뒤의 로그인 필요").isFalse();

        unattended(USERNAME);
        fills.rejected(OWNER, WORK, SITE);
        verify(saved, times(1)).rejected(any(), any(), any(), anyBoolean());

        unattended(USERNAME, PASSWORD);
        fills.needsPerson(OWNER, WORK, SITE);
        fills.rejected(OWNER, WORK, SITE);
        verify(saved, times(1)).rejected(OWNER, SITE, SAVED_AT, false);

        answer = "{\"status\":\"filled\"}";
        unattended(USERNAME, PASSWORD);
        fills.rejected(OWNER, WORK, SITE);
        verify(saved, times(2)).rejected(OWNER, SITE, SAVED_AT, false);
        verify(saved, never()).clearUnattended(any(), any());
    }


    @Test
    @DisplayName("사용자가 있는 대화에서는 표시를 미리 남기지 않고, 사용자가 없다는 것을 서비스에 알리지도 않는다")
    void attendedNeverMarks() {
        fill(USERNAME, PASSWORD);

        verify(saved, never()).markUnattended(any(), any());
        assertThat(sent.getFirst().has("unattended")).isFalse();
    }


    private ValueFillStatus unattended(Field... fields) {
        return fills.fill(unattended(WORK, fields));
    }


    private static ValueFillRequest unattended(String work, Field... fields) {
        ValueFillRequest request = request("https://login.example.com/", work, fields);
        return new ValueFillRequest(request.browserKey(), work, request.executionId(), request.screen(), request.fields(), request.submitRef(), null, true);
    }


    @Test
    @DisplayName("로그인 상태 유지를 켰으면 그 사이트를 부른 실행에 남긴다")
    void recordsKeep() {
        answer = "{\"status\":\"submitted\",\"kept\":true}";
        fill(USERNAME, PASSWORD);

        verify(keeps).kept(OWNER, 11L, List.of(SITE));
    }
}
