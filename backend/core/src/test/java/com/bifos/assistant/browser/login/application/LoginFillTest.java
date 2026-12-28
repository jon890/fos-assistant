package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.FakeLoginLink;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginElementPick;
import com.bifos.assistant.browser.login.application.dto.LoginServiceScreen;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("판단으로 고른 로그인 칸의 서비스 요청")
class LoginFillTest {

    private static final Long OWNER = 7L;
    private static final double ORIGIN = 1000;
    private static final double INNER_ORIGIN = 1010;
    private static final String LOGIN = "https://accounts.example.com/login";
    private static final String USER = "synthetic-username";
    private static final String SECRET = "synthetic-password";
    private static final String CREDENTIALS = "{\"login\":true,\"stage\":\"credentials\",\"username\":0,\"passwordField\":1,\"submit\":2}";
    private static final Target TARGET = new Target(new BrowserRef("browser"));
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final LoginJudging judging = mock(LoginJudging.class);
    private final LoginReads reads = mock(LoginReads.class);
    private final FakeLoginLink service = new FakeLoginLink();
    private final LoginFill fill = new LoginFill(driver, judging, reads, service);
    private List<LoginScreenDigest.Element> elements = credentials();
    private List<Inner> inners = List.of();
    private String url = LOGIN;
    private List<LoginScreenDigest.Text> texts = List.of();


    private record Inner(String id, String url, List<LoginScreenDigest.Element> elements) {
    }


    @BeforeEach
    void setUp() {
        when(driver.onService(any(), any())).thenAnswer(call -> {
            Function<Target, Object> work = call.getArgument(1);
            return Optional.ofNullable(work.apply(TARGET));
        });
        when(driver.progress(any(), anyString(), any(), anyDouble(), anySet())).thenAnswer(call -> new LoginForm.Progress(call.getArgument(1), call.getArgument(2), call.getArgument(3), call.getArgument(4), false));
        when(driver.awaitOn(any(), any(), anyString(), any(), anyDouble(), any())).thenAnswer(call -> new Judged(LoginStep.LEFT, null, call.getArgument(3)));
        when(reads.purpose(any(), anyString(), anyString())).thenReturn("login");
        when(reads.read(any(), anyString(), anyString(), any(), anyString())).thenAnswer(ignored -> screen());
        when(reads.paymentScreen(any(), anyString())).thenReturn(Optional.of(false));
        service.handler = (action, request) -> Map.of("submitted", true);
    }


    private static List<LoginScreenDigest.Element> credentials() {
        return List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"),
            new LoginScreenDigest.Element(2, "button", "submit", "", "로그인", "", "", "", 0, "", false));
    }


    private static LoginScreenDigest.Element input(int n, String type, String name) {
        return new LoginScreenDigest.Element(n, "input", type, "", name, "", "", "", 0, "", false);
    }


    private LoginServiceScreen screen() {
        LoginScreenDigest digest = shown(CREDENTIALS).shown.digest();
        Map<Integer, LoginElementPick> picks = new HashMap<>();
        for (LoginScreenDigest.Element element : digest.elements()) {
            String frame = element.frame() == 0 ? "TOP" : inners.get(element.frame() - 1).id();
            picks.put(element.n(), new LoginElementPick(frame, element.localN(), String.format("%064x", element.n() + 1),
                String.format("00000000-0000-4000-8000-%012d", element.n())));
        }
        LoginForm form = new LoginForm(url, ORIGIN, false, List.of(new LoginForm.Field(0, "username", true, false),
            new LoginForm.Field(1, "password", true, false)));
        return new LoginServiceScreen(form, digest, JSON.createArrayNode(), picks, Map.of(), Map.of(), Set.of(), Map.of());
    }


    /** 지금 요소의 화면에 그 판단을 보인 진행 기록이다. 끼워진 화면이 있으면 그 화면 요소를 화면 번호와 함께 더한다. */
    private LoginEntry shown(String answer) {
        List<LoginScreenDigest.Element> all = new ArrayList<>(elements);
        List<LoginScreenDigest.Inner> innerDocs = new ArrayList<>();
        for (int i = 0; i < inners.size(); i++) {
            int index = i + 1;
            innerDocs.add(new LoginScreenDigest.Inner(index, inners.get(i).id(), inners.get(i).url(), INNER_ORIGIN));
            inners.get(i).elements().forEach(element -> all.add(element.in(index)));
        }
        LoginScreenDigest digest = new LoginScreenDigest(url, "", ORIGIN, texts, all, List.of(), innerDocs);
        LoginEntry entry = new LoginEntry(browser(OWNER), Instant.now());
        entry.site = "example.com";
        entry.tab = new LoginTab("LOGIN1", "accounts.example.com", null);
        entry.shown = new JudgeSlot.Result(LoginJudgmentReader.read(answer, digest).orElse(null), digest, Instant.now());
        return entry;
    }


    private static LoginValues values() {
        return new LoginValues(Map.of("username", USER.getBytes(StandardCharsets.UTF_8), "password", SECRET.getBytes(StandardCharsets.UTF_8)));
    }


    @Test
    @DisplayName("판단한 요소의 문서와 번호, 칸 종류와 제출 단추를 한 번 보내고 전송용 값은 지운다")
    void sendsJudgedFields() {
        assertThat(fill.fill(shown(CREDENTIALS), values()).orElseThrow().submitted()).isTrue();

        assertThat(service.requests(BrowserLoginLink.Action.FILL)).singleElement().satisfies(request -> {
            assertThat(request).containsEntry("tabId", "LOGIN1").containsEntry("frameId", "TOP").containsEntry("mode", "judged");
            assertThat(((Map<?, ?>)request.get("submit")).containsKey("signature")).isTrue();
            assertThat((List<?>)request.get("fields")).hasSize(2);
            Map<?, ?> values = (Map<?, ?>)request.get("values");
            assertThat((char[])values.get("password")).containsOnly('\0');
            assertThat((char[])values.get("username")).containsOnly('\0');
        });
    }


    @Test
    @DisplayName("최상위와 같은 등록 도메인의 끼워진 화면에는 그 문서의 요소 번호를 보내고 다른 문서의 제출 단추는 보내지 않는다")
    void sendsInnerFieldsWithoutOuterSubmit() {
        inners = List.of(new Inner("INNER", "https://id.example.com/form", credentials()));
        elements = List.of(new LoginScreenDigest.Element(2, "button", "submit", "", "다른 단추"));
        LoginEntry entry = shown("{\"login\":true,\"stage\":\"credentials\",\"username\":1000000,\"passwordField\":1000001,\"submit\":2}");

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();
        assertThat(service.requests(BrowserLoginLink.Action.FILL)).singleElement().satisfies(request -> assertThat(request).containsEntry("frameId", "INNER").containsEntry("submit", null));
    }


    @Test
    @DisplayName("비밀번호 칸이 둘이면 서비스를 호출하거나 다시 판단하지 않는다")
    void refusesTwoPasswords() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), input(3, "password", "비밀번호 확인"));
        assertThat(fill.fill(shown(CREDENTIALS), values()).orElseThrow().submitted()).isFalse();
        assertThat(service.calls).isEmpty();
        verify(judging, never()).again(any(), any(), any(), any());
    }


    @Test
    @DisplayName("서비스가 문서 변경으로 거절하면 화면을 다시 판단하고 받은 값을 가릴 값으로만 넘긴다")
    void retriesChangedDocument() {
        AtomicInteger attempts = new AtomicInteger();
        service.handler = (action, request) -> {
            if (attempts.getAndIncrement() == 0) {
                throw new BrowserLoginLink.Refused("page_changed");
            }
            return Map.of("submitted", true);
        };
        allowRetry();

        assertThat(fill.fill(shown(CREDENTIALS), values()).orElseThrow().submitted()).isTrue();
        assertThat(attempts).hasValue(2);
        ArgumentCaptor<Map<String, Object>> reason = ArgumentCaptor.captor();
        ArgumentCaptor<List<String>> masked = ArgumentCaptor.captor();
        verify(judging).again(any(), any(), reason.capture(), masked.capture());
        assertThat(reason.getValue()).containsEntry("reason", "service_page_changed");
        assertThat(reason.getValue().toString()).doesNotContain(USER, SECRET);
        assertThat(masked.getValue()).containsExactlyInAnyOrder(USER, SECRET);
    }


    @Test
    @DisplayName("문서 변경이 반복되면 상한에서 멈추고 넣지 않은 것으로 돌려준다")
    void limitsRetries() {
        service.handler = (action, request) -> {
            throw new BrowserLoginLink.Refused("page_changed");
        };
        allowRetry();

        assertThat(fill.fill(shown(CREDENTIALS), values()).orElseThrow().submitted()).isFalse();
        assertThat(service.requests(BrowserLoginLink.Action.FILL)).hasSize(LoginFill.ROUNDS);
        verify(judging, times(LoginFill.ROUNDS - 1)).again(any(), any(), any(), any());
    }


    @Test
    @DisplayName("값 넣기 응답을 잃으면 결과를 알 수 없는 제출로 두고 다시 보내지 않는다")
    void doesNotRetryLostAnswer() {
        service.handler = (action, request) -> {
            throw new IllegalStateException("unreachable");
        };

        Judged result = fill.fill(shown(CREDENTIALS), values()).orElseThrow();

        assertThat(result.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(result.submitted()).isTrue();
        assertThat(service.requests(BrowserLoginLink.Action.FILL)).hasSize(1);
        verify(judging, never()).again(any(), any(), any(), any());
    }


    @Test
    @DisplayName("판단 없이 기본 카드가 나왔으면 값 넣기 후보를 돌려주지 않는다")
    void fallsBackWithoutJudgment() {
        LoginEntry entry = shown(CREDENTIALS);
        entry.shown = null;

        assertThat(fill.fill(entry, values())).isEmpty();
        assertThat(service.calls).isEmpty();
    }


    @Test
    @DisplayName("표시한 판단이 없거나 실패했거나 로그인이 아니면 판단으로 값을 보내지 않는다")
    void rejectsNonLoginOrFailedJudgment() {
        LoginEntry notLogin = shown("{\"login\":false}");
        LoginEntry failed = shown("잘못된 판단 결과");
        LoginEntry unseen = shown(CREDENTIALS);
        unseen.shown = null;

        assertThat(notLogin.shown.judgment().login()).isFalse();
        assertThat(failed.shown.judgment()).isNull();
        assertThat(fill.fill(notLogin, values()).orElseThrow().submitted()).isFalse();
        assertThat(fill.fill(failed, values()).orElseThrow().submitted()).isFalse();
        assertThat(fill.fill(unseen, values())).isEmpty();
        assertThat(service.calls).isEmpty();
    }


    @Test
    @DisplayName("인증번호와 답과 그림 글자는 앞 단계 제출 전이나 비밀번호 칸이 남아 있으면 보내거나 다시 고르지 않는다")
    void refusesOneTimeValuesOutsideSubmittedScreen() {
        Map<String, String> replies = Map.of(
            "code", "{\"login\":true,\"stage\":\"code\",\"code\":0}",
            "answer", "{\"login\":true,\"stage\":\"question\",\"answer\":0}",
            "captcha", "{\"login\":true,\"stage\":\"captcha\",\"captcha\":{\"image\":100000,\"field\":0}}");
        LoginScreenDigest.Element field = input(0, "text", "값");
        LoginScreenDigest.Element image = new LoginScreenDigest.Element(100_000, "img", "", "", "captcha.png");
        replies.forEach((kind, answer) -> {
            LoginValues one = new LoginValues(Map.of(kind, "synthetic-value".getBytes(StandardCharsets.UTF_8)));
            elements = List.of(field, image);
            LoginEntry fresh = shown(answer);
            assertThat(fresh.shown.judgment()).isNotNull();
            assertThat(fill.fill(fresh, one).orElseThrow().submitted()).as(kind).isFalse();
            assertThat(LoginFill.pickable(fresh, fresh.shown.digest(), false, kind)).isFalse();

            elements = List.of(field, image, input(1, "password", "비밀번호"));
            LoginEntry submitted = shown(answer);
            submitted.progress = new LoginForm.Progress("accounts.example.com", Optional.of(LoginStep.CREDENTIALS), ORIGIN, Set.of("password"), false);
            assertThat(fill.fill(submitted, one).orElseThrow().submitted()).as(kind).isFalse();
            assertThat(LoginFill.pickable(submitted, submitted.shown.digest(), false, kind)).isFalse();
        });
        assertThat(service.calls).isEmpty();
        verify(judging, never()).again(any(), any(), any(), any());
    }


    @Test
    @DisplayName("로그인 주소가 바뀌면 앞 주소의 판단을 그대로 써서 값을 보내지 않는다")
    void doesNotFillAfterUrlChanged() {
        LoginEntry entry = shown(CREDENTIALS);
        url = LOGIN + "?step=other";

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isFalse();
        assertThat(service.calls).isEmpty();
        verify(judging).now(any(), any());
    }


    @Test
    @DisplayName("유지 선택과 함께 값을 넣어도 제출할 때 뜬 오류 안내는 기록한다")
    void keepsSubmitAlertWhenRequestIncludesRememberChoice() {
        elements = new ArrayList<>(credentials());
        elements.add(input(3, "checkbox", "로그인 유지"));
        LoginEntry entry = shown("{\"login\":true,\"stage\":\"credentials\",\"username\":0,\"passwordField\":1,\"submit\":2,\"keep\":3}");
        service.handler = (action, request) -> {
            assertThat(request).containsKey("keep");
            LoginSubmitWatch.dialog(JSON.valueToTree(Map.of("type", "alert", "message", "아이디 또는 비밀번호가 일치하지 않습니다")),
                entry, ignored -> {
                });
            return Map.of("submitted", true);
        };

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();
        assertThat(entry.dialogText).isEqualTo("아이디 또는 비밀번호가 일치하지 않습니다");
    }


    @Test
    @DisplayName("서비스가 이번에 켰다고 답한 유지 선택만 기록하고 같은 문서에서 다시 요청하지 않는다")
    void recordsKeepOnce() {
        elements = new ArrayList<>(credentials());
        elements.add(input(3, "checkbox", "로그인 유지"));
        LoginEntry entry = shown("{\"login\":true,\"stage\":\"credentials\",\"username\":0,\"passwordField\":1,\"submit\":2,\"keep\":3}");
        service.handler = (action, request) -> Map.of("submitted", true, "kept", Map.of("before", false, "after", request.containsKey("keep")));

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();
        assertThat(entry.keptSites).containsExactly("example.com");
        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();

        List<Map<String, Object>> writes = service.requests(BrowserLoginLink.Action.FILL);
        assertThat(writes).hasSize(2);
        assertThat(writes.getFirst()).containsKey("keep");
        assertThat(writes.getLast()).doesNotContainKey("keep");
    }


    @Test
    @DisplayName("넣을 화면을 다시 판단하는 사이 간편 로그인이 원래 사이트로 돌아오면 계정 사이트로 받은 값을 원래 사이트에 넣지 않는다")
    void doesNotFillWhenWorkingSiteChangesWhileJudging() {
        LoginEntry entry = shown(CREDENTIALS);
        url = LOGIN + "?returned=true";
        LoginMethod.Option option = new LoginMethod.Option("모모", "모모로 로그인", "momo-id.net");
        entry.provider = new ProviderStage(option, List.of(option), 0, true);
        entry.provider.account = new LoginTab("LOGIN1", "accounts.momo-id.net", null);
        entry.provider.accountSite = "momo-id.net";
        when(judging.now(any(), any())).thenAnswer(call -> {
            LoginScreenDigest digest = call.getArgument(1);
            entry.provider.returned = entry.tab;
            entry.provider.returnedSite = "example.com";
            return Optional.of(new JudgeSlot.Result(LoginJudgmentReader.read(CREDENTIALS, digest).orElseThrow(), digest, Instant.now()));
        });

        entry.submitting = true;

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isFalse();

        assertThat(service.calls).isEmpty();
        verify(judging, never()).again(any(), any(), any(), any());
        assertThat(entry.refusedReason).as("사람이 낸 값이면 카드에 까닭을 알린다").isEqualTo("site_changed");
        entry.submitting = false;
        entry.refusedReason = null;
        entry.provider.returned = null;
        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isFalse();
        assertThat(entry.refusedReason).as("서버가 저장한 값을 넣던 때는 알리지 않는다").isNull();
    }


    private void allowRetry() {
        when(judging.again(any(), any(), any(), any())).thenAnswer(call -> {
            LoginScreenDigest digest = call.getArgument(1);
            return Optional.of(new JudgeSlot.Result(LoginJudgmentReader.read(CREDENTIALS, digest).orElseThrow(), digest, Instant.now()));
        });
    }


    private static LoginScreenDigest.Text text(String text, boolean dialog) {
        return new LoginScreenDigest.Text(0, text, -1, 0, dialog);
    }


    /** 제출하면 창으로 거절하고, 서버가 비밀번호 칸을 비우면 그 창을 빈 칸 안내로 바꾸는 사이트다. */
    private void siteReplacesDialogWhenCleared() {
        when(driver.awaitOn(any(), any(), anyString(), any(), anyDouble(), any())).thenAnswer(call -> {
            texts = List.of(text("아이디 또는 비밀번호가 맞지 않아요", true));
            return new Judged(LoginStep.UNKNOWN, screen().form(), call.getArgument(3));
        });
        service.handler = (action, request) -> {
            if (action == BrowserLoginLink.Action.CLEAR) {
                texts = List.of(text("비밀번호를 입력해 주세요", false));
            }
            return Map.of("submitted", true);
        };
    }


    @Test
    @DisplayName("제출 뒤 서버가 비밀번호 칸을 비워 사이트의 거절 안내가 빈 칸 안내로 바뀌어도 판단에는 비우기 전 거절 안내를 맨 앞에 함께 보인다")
    void keepsSiteReasonAcrossClear() {
        siteReplacesDialogWhenCleared();
        LoginEntry entry = shown(CREDENTIALS);

        fill.fill(entry, values());
        LoginScreenDigest now = screen().digest();

        assertThat(now.texts()).extracting(LoginScreenDigest.Text::text).containsExactly("비밀번호를 입력해 주세요");
        assertThat(entry.withDialog(now).texts()).extracting(LoginScreenDigest.Text::n, LoginScreenDigest.Text::text, LoginScreenDigest.Text::dialog)
            .containsExactly(tuple(0, "아이디 또는 비밀번호가 맞지 않아요", true), tuple(1, "비밀번호를 입력해 주세요", false));
    }


    @Test
    @DisplayName("서버가 비밀번호 칸을 비우는 사이에 사이트의 거절 안내가 뜨면 그 안내를 판단에 보인다")
    void keepsReasonThatArrivesWhileClearing() {
        when(driver.awaitOn(any(), any(), anyString(), any(), anyDouble(), any())).thenAnswer(call -> {
            texts = List.of(text("로그인하고 있어요", true));
            return new Judged(LoginStep.UNKNOWN, screen().form(), call.getArgument(3));
        });
        service.handler = (action, request) -> {
            if (action == BrowserLoginLink.Action.CLEAR) {
                texts = List.of(text("아이디 또는 비밀번호가 맞지 않아요", true));
            }
            return Map.of("submitted", true);
        };
        LoginEntry entry = shown(CREDENTIALS);

        fill.fill(entry, values());

        assertThat(entry.withDialog(screen().digest()).texts()).extracting(LoginScreenDigest.Text::text)
            .contains("아이디 또는 비밀번호가 맞지 않아요");
    }


    @Test
    @DisplayName("비우기 전 안내는 그 제출에만 쓴다. 다음에 값을 넣거나 사람이 원격 화면을 열거나 비밀번호 칸이 사라지면 지금 화면 글만 보인다")
    void siteReasonIsNotCarriedOver() {
        siteReplacesDialogWhenCleared();
        LoginEntry next = shown(CREDENTIALS);
        fill.fill(next, values());
        LoginEntry opened = shown(CREDENTIALS);
        fill.fill(opened, values());
        LoginScreenDigest now = screen().digest();
        LoginScreenDigest moved = new LoginScreenDigest(LOGIN, "", ORIGIN, texts, List.of(input(0, "text", "인증번호")), List.of());

        assertThat(opened.withDialog(moved)).isEqualTo(moved);
        next.filling();
        opened.forgetCleared();

        assertThat(next.withDialog(now)).isEqualTo(now);
        assertThat(opened.withDialog(now)).isEqualTo(now);
    }


    @Test
    @DisplayName("같은 문서에 칸이 남은 동안 제출 전에 없던 창 글이 뜨면 사이트가 답한 것으로 보고, 창이 아닌 글만 늘면 계속 기다린다")
    void newDialogMeansTheSiteAnswered() {
        ArgumentCaptor<BooleanSupplier> answered = ArgumentCaptor.captor();
        texts = List.of(text("이벤트 안내", true));
        fill.fill(shown(CREDENTIALS), values());
        verify(driver).awaitOn(any(), any(), anyString(), any(), anyDouble(), answered.capture());

        assertThat(answered.getValue().getAsBoolean()).as("제출 전부터 있던 창").isFalse();
        texts = List.of(text("이벤트 안내", true), text("확인하고 있어요", false));
        assertThat(answered.getValue().getAsBoolean()).as("창이 아닌 글").isFalse();
        texts = List.of(text("이벤트 안내", true), text("맞지 않아요", true));
        assertThat(answered.getValue().getAsBoolean()).isTrue();
    }


    @Test
    @DisplayName("저장한 아이디의 화면에만 넣으라고 하면, 판단이 고른 계정 글이 같을 때만 서비스를 부르고 다르거나 고르지 않았으면 넣지 않는다")
    void fillsOnlyShownAccount() {
        String only = "{\"login\":true,\"stage\":\"credentials\",\"passwordField\":1,\"submit\":2%s}";
        String picked = String.format(only, ",\"signedOutAccount\":0");
        elements = credentials().subList(1, 3);

        texts = List.of(text("other@example.com", false));
        assertThat(fill.fill(shown(picked), password(), USER.getBytes(StandardCharsets.UTF_8)).orElseThrow().submitted()).isFalse();
        texts = List.of(text(USER, false));
        assertThat(fill.fill(shown(String.format(only, "")), password(), USER.getBytes(StandardCharsets.UTF_8)).orElseThrow().submitted()).isFalse();
        assertThat(service.requests(BrowserLoginLink.Action.FILL)).isEmpty();

        assertThat(fill.fill(shown(picked), password(), USER.getBytes(StandardCharsets.UTF_8)).orElseThrow().submitted()).isTrue();
        assertThat(service.requests(BrowserLoginLink.Action.FILL)).hasSize(1);
    }


    @Test
    @DisplayName("판단한 뒤 화면의 계정이 바뀌었으면 비밀번호 칸이 그대로여도 넣지 않는다")
    void refusesWhenAccountChangedAfterJudgment() {
        elements = credentials().subList(1, 3);
        texts = List.of(text(USER, false));
        LoginEntry entry = shown("{\"login\":true,\"stage\":\"credentials\",\"passwordField\":1,\"submit\":2,\"signedOutAccount\":0}");
        texts = List.of(text("other@example.com", false));

        assertThat(fill.fill(entry, password(), USER.getBytes(StandardCharsets.UTF_8)).orElseThrow().submitted()).isFalse();

        assertThat(service.requests(BrowserLoginLink.Action.FILL)).isEmpty();
    }


    @Test
    @DisplayName("판단이 고른 자리의 계정이 바뀌었으면 저장한 아이디가 화면의 다른 자리에 남아 있어도 넣지 않는다")
    void refusesWhenAccountRemainsElsewhere() {
        elements = credentials().subList(1, 3);
        texts = List.of(text(USER, false));
        LoginEntry entry = shown("{\"login\":true,\"stage\":\"credentials\",\"passwordField\":1,\"submit\":2,\"signedOutAccount\":0}");
        texts = List.of(text("other@example.com", false), text(USER, false));

        assertThat(fill.fill(entry, password(), USER.getBytes(StandardCharsets.UTF_8)).orElseThrow().submitted()).isFalse();

        assertThat(service.requests(BrowserLoginLink.Action.FILL)).isEmpty();
    }


    @ParameterizedTest(name = "바뀐 화면이 {0}")
    @DisplayName("비밀번호를 넣는 도중 화면이 바뀌어 칸을 다시 골랐을 때, 바뀐 화면이 결제 화면이거나 칸이 끼워진 화면에 있거나 결제인지 읽지 못했으면 다시 넣지 않는다")
    @CsvSource({"그대로인 로그인 화면, false, 0, 2", "결제 화면, true, 0, 1", "결제인지 읽지 못한 화면, , 0, 1", "칸이 끼워진 화면에 있음, false, 1, 1"})
    void checksChangedScreenBeforePasswordOnlyRetry(String where, Boolean payment, int frame, int fills) {
        String answer = "{\"login\":true,\"stage\":\"credentials\",\"passwordField\":%d,\"submit\":%d,\"signedOutAccount\":0}";
        elements = credentials().subList(1, 3);
        texts = List.of(text(USER, false));
        LoginEntry entry = shown(String.format(answer, 1, 2));
        AtomicInteger attempts = new AtomicInteger();
        service.handler = (action, request) -> {
            if (attempts.getAndIncrement() > 0) {
                return Map.of("submitted", true);
            }
            when(reads.paymentScreen(any(), anyString())).thenReturn(Optional.ofNullable(payment));
            if (frame > 0) {
                elements = List.of();
                inners = List.of(new Inner("INNER", "https://id.example.com/form", credentials().subList(1, 3)));
            }
            throw new BrowserLoginLink.Refused("page_changed");
        };
        int offset = frame * LoginScreenDigest.FRAME_STEP;
        when(judging.again(any(), any(), any(), any())).thenAnswer(call -> {
            LoginScreenDigest digest = call.getArgument(1);
            return Optional.of(new JudgeSlot.Result(LoginJudgmentReader.read(String.format(answer, offset + 1, offset + 2), digest).orElseThrow(), digest, Instant.now()));
        });

        boolean submitted = fill.fill(entry, password(), USER.getBytes(StandardCharsets.UTF_8)).orElseThrow().submitted();

        verify(judging).again(any(), any(), any(), any());
        assertThat(service.requests(BrowserLoginLink.Action.FILL)).as(where).hasSize(fills);
        assertThat(submitted).isEqualTo(fills == 2);
    }


    private static LoginValues password() {
        return new LoginValues(Map.of("password", SECRET.getBytes(StandardCharsets.UTF_8)));
    }
}
