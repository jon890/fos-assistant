package com.bifos.assistant.browser.login.application.service;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.browser.login.application.LoginFill;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.ValueFillRequest;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.domain.type.ValueFillStatus;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * 비서가 고른 칸에 저장한 아이디와 비밀번호를 넣는다(docs/features/browser/assistant-login/design.md 의 "값 넣기 도구"). 화면이 무엇인지와 어느 칸, 어느
 * 단추인지는 비서가 정했다. 여기서는 저장한 줄의 사이트인지와 한 일의 횟수만 보고, 칸과 문서의 경계는 브라우저 서비스가 본다.
 *
 * <p>로그인이 됐는지도 비서가 화면을 읽고 알린다({@link #signedIn}, {@link #rejected}). 알리지 않으면 넣은 기록만 남고 값의 상태는 바뀌지 않는다. 값, 화면
 * 글, 주소를 로그와 결과에 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SavedValueFills {

    private static final String USERNAME = "username";
    private static final String TIMEOUT = "timeout";
    private static final String PASSWORD = "password";
    /** 결과를 기다리는 넣기를 기억하는 상한이다. */
    private static final int MAX_WAITING = 512;


    /**
     * 넣었지만 비서가 아직 결과를 알리지 않은 로그인 하나다. 두 화면에 나눠 넣어도 하나다.
     *
     * @param usernameSent 이 로그인에서 아이디를 냈는가. 넣기만 했으면 거짓이고, 냈는지 모르면 참이다
     * @param passwordSent 이 로그인에서 비밀번호를 냈는가
     */
    private record Waiting(Long userId, String work, String site, Long workLogId, boolean password, Instant savedAt, boolean person,
        boolean unattended, boolean usernameSent, boolean passwordSent) {

        private Waiting withPerson() {
            return new Waiting(userId, work, site, workLogId, password, savedAt, true, unattended, usernameSent, passwordSent);
        }
    }


    private final SavedLogins saved;
    private final SavedLoginWorkLogs workLogs;
    private final BrowserLoginDriver driver;
    private final BrowserLoginLink service;
    private final LoginKeepRecords keepRecords;
    private final BrowserTabControl tabs;
    /** Control Plane 이 다시 뜨면 비고, 그 로그인은 결과를 모르는 채로 남는다. */
    private final Map<String, Waiting> waiting = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Waiting> eldest) {
            return size() > MAX_WAITING;
        }
    };


    /** 저장한 값을 넣는다. 넣지 않았으면 까닭이다. */
    public ValueFillStatus fill(ValueFillRequest request) {
        Long userId = request.browserKey().userId();
        String url = request.screen().documentUrl();
        Optional<String> arrived = BrowserLoginDriver.https(url) ? LoginSites.urlSite(url) : Optional.empty();
        if (arrived.isEmpty()) {
            return ValueFillStatus.NOT_ALLOWED_PAGE;
        }
        String site = arrived.get();
        Optional<SavedLoginStatus> status = saved.valueStatus(userId, site);
        if (status.isEmpty()) {
            return ValueFillStatus.NO_SAVED_VALUE;
        }
        if (!status.get().usable()) {
            return ValueFillStatus.ALREADY_REJECTED;
        }
        Optional<Map<String, Object>> picked = picked(request, site);
        if (picked.isEmpty()) {
            return ValueFillStatus.PAGE_CHANGED;
        }
        if (request.work() == null) {
            return ValueFillStatus.ATTEMPTS_USED;
        }
        // 화면을 판단하지 않는다. 결과를 듣지 못하고 끝나도 남도록 값을 내기 전에 적고, 비서가 로그인됐다고 알리면 지운다
        // 이 일이 남긴 표시면 아직 내지 않은 값만 이어 받는다. 내자마자 승인을 요청하는 사이트에 같은 요청을 되풀이하지 않는다
        boolean password = request.fields().stream().anyMatch(field -> PASSWORD.equals(field.kind()));
        boolean marking = request.unattended() && !(markedHere(userId, request.work(), site) && unsent(waitingOf(userId, request.work(), site), password));
        if (marking && !saved.markUnattended(userId, site)) {
            return ValueFillStatus.NEEDS_PERSON;
        }
        ValueFillStatus result = null;
        try {
            result = counted(request, site, password, picked.get());
            return result;
        } finally {
            // 예외로 끝났으면 냈는지 모르므로 표시를 남긴다
            if (marking && result != null && !result.entered()) {
                saved.clearUnattended(userId, site);
            }
        }
    }


    /** 비밀번호를 낸 뒤에는 무엇도, 아이디만 낸 뒤에는 아이디만 다시 내지 않는다. */
    private static boolean unsent(Waiting before, boolean password) {
        return before != null && !before.passwordSent() && (password || !before.usernameSent());
    }


    /** 그 사이트의 표시가 사용자가 없는 이 일이 스스로 남긴 것인가. 화면 읽기가 앞선 로그인의 사실로 알리지 않게 한다. 사람이 필요하다고 알린 뒤에는 아니다. */
    public boolean markedHere(Long userId, String work, String site) {
        Waiting before = waitingOf(userId, work, site);
        return before != null && before.unattended() && !before.person();
    }


    private ValueFillStatus counted(ValueFillRequest request, String site, boolean password, Map<String, Object> picked) {
        Long userId = request.browserKey().userId();
        // 아이디만 넣는 화면은 세지 않는다. 사이트가 계정을 잠그는 것은 틀린 비밀번호를 되풀이할 때다. 시도를 다 쓴 일은 아이디도 넣지 않는다
        Optional<Instant> attempt = password ? saved.attempt(userId, site, request.work()) : Optional.empty();
        if (password ? attempt.isEmpty() : !saved.allows(userId, site, request.work())) {
            return ValueFillStatus.ATTEMPTS_USED;
        }
        ValueFillStatus result = null;
        try {
            result = send(request, site, password, picked);
            return result;
        } finally {
            if (result == null || !result.counted()) {
                attempt.ifPresent(at -> saved.undoAttempt(userId, site, request.work(), at));
            }
        }
    }


    private ValueFillStatus send(ValueFillRequest request, String site, boolean password, Map<String, Object> body) {
        Long userId = request.browserKey().userId();
        Waiting before = waitingOf(userId, request.work(), site);
        // 아이디 화면 다음의 비밀번호 화면은 같은 로그인이라 작업 기록을 이어 쓴다
        boolean joined = before != null && !before.password();
        Long workLogId = joined ? before.workLogId() : workLogs.opening(userId, request.executionId(), site);
        ValueFillStatus result = ValueFillStatus.PAGE_CHANGED;
        Instant savedAt = null;
        try {
            // 꺼내기 전에 읽는다. 결과가 오기 전에 사용자가 값을 바꾸면 새 값에 그 결과를 적지 않는다
            savedAt = saved.valuesSavedAt(userId, site).orElse(null);
            Optional<LoginCredentials> opened = saved.open(userId, site, Set.of(USERNAME, PASSWORD));
            if (opened.isEmpty()) {
                result = ValueFillStatus.NO_SAVED_VALUE;
                return result;
            }
            result = send(request, site, opened.get(), body);
            return result;
        } finally {
            if (result.entered()) {
                boolean out = result != ValueFillStatus.FILLED;
                boolean username = request.fields().stream().anyMatch(field -> USERNAME.equals(field.kind()));
                remember(new Waiting(userId, request.work(), site, workLogId, password, savedAt, false, request.unattended(),
                    out && username || before != null && before.usernameSent(), out && password || before != null && before.passwordSent()));
                if (before != null && !joined) {
                    // 앞에 낸 비밀번호의 결과를 비서가 알리지 않은 채 다시 넣었다
                    workLogs.finished(before.workLogId(), WorkLogResult.UNKNOWN);
                }
            } else if (!joined) {
                workLogs.finished(workLogId, WorkLogResult.FAILED);
            }
        }
    }


    private ValueFillStatus send(ValueFillRequest request, String site, LoginCredentials credentials, Map<String, Object> body) {
        List<char[]> opened = new ArrayList<>();
        try {
            char[] username = LoginFill.chars(credentials.username());
            opened.add(username);
            Map<String, Object> values = new HashMap<>();
            for (ValueFillRequest.Field field : request.fields()) {
                if (USERNAME.equals(field.kind())) {
                    values.put(USERNAME, username);
                } else {
                    char[] password = LoginFill.chars(credentials.password());
                    opened.add(password);
                    values.put(PASSWORD, password);
                }
            }
            body.put("values", values);
            if (request.unattended()) {
                body.put("unattended", true);
            }
            body.put("account", username);
            if (Arrays.equals(credentials.username(), credentials.password())) {
                // 아이디만 넣는 화면에서도 브라우저 서비스가 비밀번호로 보고 가린다. 다른 아이디는 화면에 보여도 가리지 않는다
                body.put("accountIsPassword", true);
            }
            return ask(request, site, body);
        } finally {
            credentials.wipe();
            opened.forEach(value -> Arrays.fill(value, '\0'));
        }
    }


    private ValueFillStatus ask(ValueFillRequest request, String site, Map<String, Object> body) {
        BrowserKey browserKey = request.browserKey();
        String tab = request.screen().tabId();
        try (var ignored = driver.agentHold(browserKey, tab)) {
            return driver.onService(browserKey, target -> {
                JsonNode answer = answer(tabs.acting(browserKey, target), body);
                ValueFillStatus status = ValueFillStatus.of(answer.path("status").asString("")).orElse(ValueFillStatus.SUBMITTED_UNKNOWN);
                if (status.entered() && answer.path("kept").asBoolean(false)) {
                    kept(browserKey.userId(), request.executionId(), site);
                }
                return status;
            }).orElse(ValueFillStatus.PAGE_CHANGED);
        }
    }


    private JsonNode answer(Target target, Map<String, Object> body) {
        try {
            return service.fillPicked(target, body);
        } catch (BrowserLoginLink.Refused refused) {
            // 코드는 서비스가 정한 이름이라 화면 글이나 값이 없다
            log.info("saved value fill refused code={}", refused.code());
            if (TIMEOUT.equals(refused.code())) {
                // 시한은 단추를 누른 뒤에도 끝난다. 넣지 않았다고 답하면 비서가 같은 값을 다시 낸다
                return JsonNodeFactory.instance.objectNode();
            }
            // 그 밖의 거절은 값을 내기 전이다
            return JsonNodeFactory.instance.objectNode().put("status", ValueFillStatus.PAGE_CHANGED.code());
        } catch (RuntimeException ex) {
            log.warn("saved value fill answer lost cause={}", FailureCause.trace(ex));
            return JsonNodeFactory.instance.objectNode();
        }
    }


    /** 켠 유지 선택은 첫 안내에 쓴다. 적지 못해도 로그인은 그대로 둔다. */
    private void kept(Long userId, Long executionId, String site) {
        try {
            keepRecords.kept(userId, executionId, List.of(site));
        } catch (RuntimeException ex) {
            log.warn("login keep record failed cause={}", FailureCause.trace(ex));
        }
    }


    /** 고른 번호를 그 화면의 요소로 바꾼다. 하나라도 화면에 없으면 비어 있다. */
    private static Optional<Map<String, Object>> picked(ValueFillRequest request, String site) {
        PageRead read = request.screen().read();
        Map<String, Object> body = new HashMap<>(Map.of("tabId", request.screen().tabId(), "work", Objects.requireNonNullElse(request.work(), ""),
            "site", site, "document", request.screen().documentOpened()));
        List<Map<String, Object>> fields = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ValueFillRequest.Field field : request.fields()) {
            Optional<Map<String, Object>> found = element(read, field.ref(), seen);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            found.get().put("secret", field.kind());
            fields.add(found.get());
        }
        body.put("fields", fields);
        for (var button : new String[][] {{"submit", request.submitRef()}, {"keep", request.keepRef()}}) {
            if (button[1] == null) {
                continue;
            }
            Optional<Map<String, Object>> found = element(read, button[1], seen);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            body.put(button[0], found.get());
        }
        return Optional.of(body);
    }


    private static Optional<Map<String, Object>> element(PageRead read, String ref, Set<String> seen) {
        return !seen.add(ref) ? Optional.empty() : read.element(ref)
            .map(row -> new HashMap<>(Map.of("ref", ref, "kind", String.valueOf(row.get("kind")), "label", String.valueOf(row.get("label")))));
    }


    /**
     * 비서가 그 사이트의 로그인된 화면을 읽었다. 그 일이 그 사이트에 넣은 비밀번호가 있으면 확인됨으로 바꾼다. 같은 일이 다른 사이트에 넣은 값은 로그인됐는지 모르므로 그대로 둔다.
     *
     * <p>제공자 창에 넣고 원래 사이트로 돌아왔거나 로그인한 뒤 다른 도메인으로 옮겨 갔으면 화면의 사이트와 값을 넣은 사이트가 다르다. 거쳐 온 사이트를 아는 도구가 사이트마다 따로 부른다.
     *
     * @param site 로그인된 사이트, 또는 그 로그인을 이어 오며 값을 넣은 사이트의 등록 도메인
     * @return 이 일이 그 사이트에 값을 넣었는가. 거짓이면 아무것도 적지 않았으므로 부르는 쪽이 비서에게 알린다
     */
    public boolean signedIn(Long userId, String work, String site) {
        Optional<Waiting> done = settled(userId, work, site);
        done.ifPresent(each -> {
            if (each.password()) {
                saved.signedIn(userId, each.site(), work, each.savedAt(), each.person());
            } else if (each.unattended() && !each.person()) {
                saved.clearUnattended(userId, each.site());
            }
            workLogs.finished(each.workLogId(), WorkLogResult.DONE);
        });
        return done.isPresent();
    }


    /**
     * 그 사이트가 넣은 값을 받지 않았다고 비서가 읽었다. 저장한 비밀번호를 냈을 때만 사람이 다시 로그인할 때까지 그 값을 쓰지 않는다. 아이디만 냈으면 저장한 비밀번호가 틀렸는지 알 수 없다.
     *
     * @param site 거절한 사이트의 등록 도메인
     * @return 이 일이 그 사이트에 값을 넣었는가. 거짓이면 아무것도 적지 않았으므로 부르는 쪽이 비서에게 알린다
     */
    public boolean rejected(Long userId, String work, String site) {
        Optional<Waiting> done = settled(userId, work, site);
        done.ifPresent(each -> {
            if (each.password()) {
                // 비밀번호가 틀려 마치지 못한 것을 알았다. 사용자가 새 값을 저장하면 다음 실행이 다시 낸다. 넣기만 했거나 사람이 필요하다고 알렸으면 남긴다
                saved.rejected(userId, each.site(), each.savedAt(), each.unattended() && each.passwordSent() && !each.person());
            }
            workLogs.finished(each.workLogId(), WorkLogResult.FAILED);
        });
        return done.isPresent();
    }


    /**
     * 비서가 그 사이트에 저장한 비밀번호를 넣었지만 끝내지 못하고 사람에게 부탁한다. 다음에 그 사이트의 로그인 화면을 읽을 때 알린다.
     *
     * @param site 사람이 필요한 사이트의 등록 도메인
     * @return 이 일이 그 사이트에 값을 넣었는가. 거짓이면 아무것도 적지 않았으므로 부르는 쪽이 비서에게 알린다
     */
    public boolean needsPerson(Long userId, String work, String site) {
        Waiting asked;
        synchronized (waiting) {
            asked = waiting.computeIfPresent(key(userId, work, site), (key, each) -> each.password() || each.unattended() ? each.withPerson() : each);
        }
        if (asked != null && asked.person()) {
            saved.neededPerson(userId, asked.site());
        }
        return asked != null;
    }


    private void remember(Waiting fill) {
        synchronized (waiting) {
            String key = key(fill.userId(), fill.work(), fill.site());
            waiting.remove(key);
            waiting.put(key, fill);
        }
    }


    private Waiting waitingOf(Long userId, String work, String site) {
        synchronized (waiting) {
            return waiting.get(key(userId, work, site));
        }
    }


    /** 그 일이 그 사이트에 넣고 결과를 기다리던 것을 꺼낸다. */
    private Optional<Waiting> settled(Long userId, String work, String site) {
        synchronized (waiting) {
            return Optional.ofNullable(waiting.remove(key(userId, work, site)));
        }
    }


    private static String key(Long userId, String work, String site) {
        return userId + "|" + work + "|" + LoginSites.key(site);
    }
}
