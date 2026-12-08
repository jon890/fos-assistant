package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 카드가 보인 판단이 고른 칸에 사람이 넣은 값을 넣고 제출한다(docs/features/browser/in-chat-login/design.md 의 「PR8 값 넣기와 제출의 경계」).
 *
 * <p>값은 로그인 잠금 아래 Control Plane 이 연 로그인 탭(간편 로그인이면 계정 로그인 탭)에만 넣는다. 판단한 문서와 같은 문서면 판단의 요소를 그대로,
 * 멈춘 탭처럼 다른 문서에서 판단했으면 주소가 같고 고른 요소마다 서명이 하나만 맞을 때만 옮겨 쓰고(설계 DECISION37), 옮기지 못하면 지금 화면을 판단한다.
 * 넣기 직전에 모델 판단과 상관없이 {@code https} 최상위, 그 줄의 등록 도메인 아래 호스트(설계 「PR9 값을 넣는 범위」), 막는 사이트, 비밀번호 칸 수, 새 비밀번호
 * 표시, 칸 종류를 다시 본다. 판단의 제출 단추가 넣은 칸과 같은 양식의 단추 모양 요소이고 맨 위 요소면 누르고, 아니면 Enter 를 보낸다. 끝은 지금처럼
 * 판정 식이 기다리고, 넣은 문서의 호스트를 로그인 호스트로 본다. 값, 주소, 화면 글을 로그와 예외 메시지에 넣지 않는다. 진행 기록의 잠금을 쥔 쪽이 트랜잭션 밖에서 부른다.
 */
@Service
@RequiredArgsConstructor
public class LoginFill {

    static final Set<String> CODE_TYPES = Set.of("", "text", "number", "tel");

    private final BrowserLoginDriver driver;
    private final BrowserSiteBlocks sites;
    private final BrowserHumanHold humans;
    private final LoginJudging judging;


    /** 판단이 고른 칸과 제출 단추다. 칸은 넣는 차례로 둔다. */
    private record Picks(Map<String, LoginScreenDigest.Element> fields, LoginScreenDigest.Element submit) {
    }


    /**
     * 카드가 보인 판단으로 넣는다.
     *
     * @return 넣은 뒤의 판정. 넣지 않았으면 제출하지 않은 판정이다. 판단 없이 판정 식 카드를 보인 기록(판단을 부를 실행이 없거나,
     * 화면 요약을 읽지 못함)이면 빈 값이고 부르는 쪽이 판정 식으로 넣는다. 판단이 실패해 칸 없는 카드를 보였으면 넣지 않는다
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    Optional<Judged> fill(LoginEntry entry, LoginValues values) {
        if (entry.shown == null) {
            return Optional.empty();
        }
        if (entry.shown.judgment() == null) {
            return Optional.of(new Judged(LoginStep.UNKNOWN, null, entry.progress));
        }
        if (humans.held(entry.userId)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
        LoginTab tab = entry.working();
        try (BrowserUsageHandle ignored = driver.agentHold(entry.userId, tab.tab())) {
            return Optional.of(driver.onTab(entry.userId, tab.tab(), connection -> fill(connection, entry, tab, values))
                .orElseGet(() -> new Judged(LoginStep.UNKNOWN, null, entry.progress)));
        }
    }


    private Judged fill(CdpConnection connection, LoginEntry entry, LoginTab tab, LoginValues values) {
        long context = BrowserLoginDriver.isolatedContext(connection);
        LoginScreenDigest digest = LoginScreenScript.digest(BrowserLoginDriver.evaluate(connection, context, LoginScreenScript.DIGEST));
        LoginForm form = LoginFormScript.parse(BrowserLoginDriver.evaluate(connection, context, LoginFormScript.EXPRESSION));
        LoginForm.Progress before = entry.progress;
        LoginForm.Progress progress = driver.progress(entry.userId, tab.loginHost(), before.submitted(), before.submittedOrigin(), before.filled());
        Judged current = new Judged(form.step(progress), form, progress);
        Optional<Picks> picks = picks(entry.shown, digest, values.fields()).or(() -> judging.now(entry, digest).flatMap(result -> picks(result, digest,
            values.fields())));
        if (picks.isEmpty() || !picks.get().fields().keySet().equals(values.fields()) || !allowed(entry, tab, digest, picks.get())) {
            return current;
        }
        List<Integer> filled = picks.get().fields().values().stream().map(LoginScreenDigest.Element::n).toList();
        try {
            for (Map.Entry<String, LoginScreenDigest.Element> field : picks.get().fields().entrySet()) {
                if (!LoginScreenScript.ok(BrowserLoginDriver.evaluate(connection, context, LoginScreenScript.focus(digest.timeOrigin(), field.getValue())))) {
                    clear(connection, filled);
                    return new Judged(LoginStep.UNKNOWN, form, progress);
                }
                byte[] value = values.get(field.getKey()).orElseThrow();
                connection.send("Input.insertText", Map.of("text", new String(value, StandardCharsets.UTF_8))).join();
            }
            submit(connection, context, digest, picks.get());
        } catch (RuntimeException ex) {
            // 넣는 도중 실패하면 이미 넣은 칸을 비운다
            clear(connection, filled);
            throw ex;
        }
        // 아이디나 비밀번호를 넣었으면 계정 제출이고, 한 번 쓰는 값만 넣었으면 2단계 인증 제출이다
        boolean account = picks.get().fields().containsKey("username") || picks.get().fields().containsKey("password");
        LoginStep submitted = account ? LoginStep.CREDENTIALS : LoginStep.CODE;
        // 제출 뒤 판정은 값을 넣은 문서의 호스트를 로그인 호스트로 본다. 같은 등록 도메인의 다른 호스트에서 넣었으면 그 호스트에 남은 화면을 끝으로 읽지 않는다
        LoginForm.Progress after = driver.progress(entry.userId, digest.host(), Optional.of(submitted), form.timeOrigin(), picks.get().fields().keySet());
        Judged judged = driver.await(connection, after, form.timeOrigin());
        if (judged.step() != LoginStep.DONE && judged.form() != null && judged.form().timeOrigin() == form.timeOrigin()) {
            clearAfterSubmit(connection, digest, picks.get());
        }
        return new Judged(judged.step(), judged.form(), judged.progress(), true);
    }


    /**
     * 판단이 고른 칸과 제출 단추를 지금 화면의 요소로 찾는다. 판단한 문서와 같은 문서면 같은 번호의 같은 서명 요소, 주소만 같으면 서명이 하나만 맞는 요소다.
     * 칸 하나라도 찾지 못하면 빈 값이고, 제출 단추는 찾지 못하면 없는 것으로 둔다.
     */
    private static Optional<Picks> picks(JudgeSlot.Result result, LoginScreenDigest digest, Set<String> sent) {
        LoginJudgment judgment = result.judgment();
        if (judgment == null || !judgment.login()) {
            return Optional.empty();
        }
        Map<String, Integer> chosen = new LinkedHashMap<>();
        if (judgment.stage() == JudgeStage.CREDENTIALS || judgment.stage() == JudgeStage.WRONG) {
            Optional.ofNullable(judgment.username()).ifPresent(n -> chosen.put("username", n));
            Optional.ofNullable(judgment.password()).ifPresent(n -> chosen.put("password", n));
            // 멈춘 탭에서 판단한 카드는 그림 글자 칸을 보이지 않는다. 카드가 그림 글자를 보냈을 때만 함께 넣는다
            if (judgment.captcha() != null && sent.contains("captcha") && !chosen.isEmpty()) {
                chosen.put("captcha", judgment.captcha().field());
            }
        } else if (judgment.stage() == JudgeStage.CODE && judgment.code() != null) {
            chosen.put("code", judgment.code());
        } else if (judgment.stage() == JudgeStage.QUESTION && judgment.answer() != null) {
            chosen.put("answer", judgment.answer());
        } else if (judgment.stage() == JudgeStage.CAPTCHA && judgment.captcha() != null) {
            chosen.put("captcha", judgment.captcha().field());
        }
        LoginScreenDigest judged = result.digest();
        if (chosen.isEmpty() || !judged.url().equals(digest.url())) {
            return Optional.empty();
        }
        Map<String, LoginScreenDigest.Element> fields = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> field : chosen.entrySet()) {
            Optional<LoginScreenDigest.Element> found = find(judged, digest, field.getValue());
            if (found.isEmpty()) {
                return Optional.empty();
            }
            fields.put(field.getKey(), found.get());
        }
        return Optional.of(new Picks(fields, judgment.submit() == null ? null : find(judged, digest, judgment.submit()).orElse(null)));
    }


    private static Optional<LoginScreenDigest.Element> find(LoginScreenDigest judged, LoginScreenDigest digest, int n) {
        String signature = judged.signatures().get(n);
        if (signature == null) {
            return Optional.empty();
        }
        // 같은 문서여도 앞에 숨은 요소가 끼면 번호가 밀린다. 같은 번호의 서명이 다르면 서명이 하나만 맞는 요소로 옮긴다(설계 DECISION37)
        if (judged.timeOrigin() == digest.timeOrigin()) {
            Optional<LoginScreenDigest.Element> same = digest.element(n).filter(element -> signature.equals(digest.signatures().get(n)));
            if (same.isPresent()) {
                return same;
            }
        }
        return digest.bySignature(signature).flatMap(digest::element);
    }


    /** 모델 판단과 상관없이 코드가 보는 넣기 전 경계다(설계 「PR8 값 넣기와 제출의 경계」 의 1 부터 3). */
    private boolean allowed(LoginEntry entry, LoginTab tab, LoginScreenDigest digest, Picks picks) {
        if (!digest.https() || !LoginSites.belongs(digest.host(), entry.workingSite()) || sites.loginForUser(entry.userId).test(digest.url())
            || digest.newPassword()) {
            return false;
        }
        return picks.fields().entrySet().stream().allMatch(field -> {
            LoginScreenDigest.Element element = field.getValue();
            return switch (field.getKey()) {
                case "password" -> element.password() && digest.passwords() == 1;
                case "username" -> element.textInput() && digest.passwords() <= 1;
                case "code", "answer" -> oneTime(entry, digest, element);
                // 아이디, 비밀번호와 함께 넣는 그림 글자는 그 칸들의 경계를 따르고, 그림 글자만이면 인증번호와 같은 경계다
                case "captcha" -> picks.fields().containsKey("password") || picks.fields().containsKey("username")
                    ? element.tag().equals("input") && CODE_TYPES.contains(element.type())
                    : oneTime(entry, digest, element);
                default -> false;
            };
        });
    }


    /** 인증번호, 보안 질문의 답, 그림 글자만 넣는 칸의 경계다. 그 흐름에서 우리가 제출한 뒤이고 보이는 비밀번호 칸이 없는 문서의 글자 칸이다. */
    private static boolean oneTime(LoginEntry entry, LoginScreenDigest digest, LoginScreenDigest.Element element) {
        return element.tag().equals("input") && CODE_TYPES.contains(element.type()) && entry.progress.submitted().isPresent() && digest.passwords() == 0;
    }


    /** 판단의 제출 단추가 마지막 칸과 같은 양식의 단추 모양 요소이고 맨 위 요소면 누르고, 아니면 Enter 를 보낸다. */
    private static void submit(CdpConnection connection, long context, LoginScreenDigest digest, Picks picks) {
        LoginScreenDigest.Element last = picks.fields().values().stream().reduce((first, second) -> second).orElseThrow();
        LoginScreenDigest.Element button = picks.submit();
        if (button != null && button.button() && !button.disabled() && button.form() >= 0 && button.form() == last.form()) {
            LoginScreenScript.Located located = LoginScreenScript.located(
                BrowserLoginDriver.evaluate(connection, context, LoginScreenScript.locate(digest.timeOrigin(), button)));
            if (located.ok()) {
                for (String type : List.of("mousePressed", "mouseReleased")) {
                    connection.send("Input.dispatchMouseEvent", Map.of("type", type, "x", located.x(), "y", located.y(), "button", "left", "clickCount", 1))
                        .join();
                }
                return;
            }
        }
        // 초점은 마지막으로 넣은 칸에 있다
        for (String type : List.of("keyDown", "keyUp")) {
            connection.send("Input.dispatchKeyEvent", Map.of("type", type, "key", "Enter", "code", "Enter", "windowsVirtualKeyCode", 13,
                "nativeVirtualKeyCode", 13, "text", "\r")).join();
        }
    }


    /**
     * 제출 뒤 같은 문서에 남은 넣은 칸을 비운다. 결과를 보이며 칸 앞에 요소가 끼면 번호가 밀리므로 지금 화면을 다시 읽어 넣은 칸을 서명으로 옮기고, 비밀번호를
     * 넣었으면 지금 보이는 비밀번호 칸도 함께 비운다. 다시 읽지 못하면 넣을 때의 번호로 비운다.
     */
    private static void clearAfterSubmit(CdpConnection connection, LoginScreenDigest before, Picks picks) {
        List<Integer> filled = picks.fields().values().stream().map(LoginScreenDigest.Element::n).toList();
        Set<Integer> targets = new LinkedHashSet<>();
        try {
            LoginScreenDigest now = LoginScreenScript.digest(
                BrowserLoginDriver.evaluate(connection, BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.DIGEST));
            filled.forEach(n -> find(before, now, n).ifPresent(element -> targets.add(element.n())));
            if (picks.fields().containsKey("password")) {
                now.elements().stream().filter(LoginScreenDigest.Element::password).forEach(element -> targets.add(element.n()));
            }
        } catch (RuntimeException ex) {
            targets.addAll(filled);
        }
        clear(connection, List.copyOf(targets));
    }


    private static void clear(CdpConnection connection, List<Integer> ns) {
        try {
            BrowserLoginDriver.evaluate(connection, BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.clear(ns));
        } catch (RuntimeException ex) {
            // 문서가 바뀌었으면 비울 칸도 없다
        }
    }
}
