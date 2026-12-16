package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.type.KeepPress;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.FailureCause;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 카드가 보인 판단이 고른 칸에 사람이 넣은 값을 넣고 제출한다(docs/features/browser/in-chat-login/design.md 의 「PR8 값 넣기와 제출의 경계」).
 *
 * <p>값은 로그인 잠금 아래 Control Plane 이 연 로그인 탭(간편 로그인이면 계정 로그인 탭)에만 넣는다. 판단한 문서와 같은 문서면 판단의 요소를 그대로,
 * 멈춘 탭처럼 다른 문서에서 판단했으면 주소가 같고 고른 요소마다 서명이 하나만 맞을 때만 옮겨 쓰고(설계 DECISION37), 옮기지 못하면 지금 화면을 판단한다.
 * 넣기 직전에 모델 판단과 상관없이 {@code https} 최상위, 그 줄의 등록 도메인 아래 호스트(설계 「PR9 값을 넣는 범위」), 공개 웹 주소, 비밀번호 칸 수, 새 비밀번호
 * 표시, 칸 종류를 다시 본다. 칸이 같은 등록 도메인의 끼워진 화면 안이면 고른 칸이 모두 그 한 화면에 있고, 그 화면이 {@code https} 이며 줄의 등록
 * 도메인 아래이고 공개 웹 주소일 때만 그 화면의 실행 공간에서 초점을 주고 넣는다(설계 「PR9 같은 등록 도메인의 끼워진 화면」). 판단의 제출 단추가 넣은 칸과 같은 양식의 단추 모양 요소이고 맨 위 요소면 누르고, 아니면 Enter 를 보낸다. 끝은 지금처럼
 * 판정 식이 기다리고, 넣은 문서의 호스트를 로그인 호스트로 본다. 값, 주소, 화면 글을 로그와 예외 메시지에 넣지 않는다. 진행 기록의 잠금을 쥔 쪽이 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginFill {

    static final Set<String> CODE_TYPES = Set.of("", "text", "number", "tel");
    /** 값을 넣기 전에 유지 선택(인증번호 단계면 기기 기억)을 켜는 단계다. */
    private static final Set<JudgeStage> KEEP_STAGES = Set.of(JudgeStage.CREDENTIALS, JudgeStage.WRONG, JudgeStage.REJECTED, JudgeStage.CODE);

    private final BrowserLoginDriver driver;
    private final LoginJudging judging;

    /** 값을 넣지 못했을 때 판단을 다시 불러 칸을 다시 고르는 횟수의 상한이다. 처음 고르기를 포함한다. */
    static final int ROUNDS = 3;


    /**
     * 값을 넣지 못한 까닭이다. {@code reason} 은 까닭 종류, {@code field} 는 막힌 칸 종류, {@code picked} 는 고른 요소 번호이고 값과 화면 글은 없다.
     * {@code again} 이 거짓이면 화면 자체가 경계 밖이라 다시 고르지 않는다.
     */
    private record Blocked(String reason, String field, Integer picked, boolean again) {

        String line(int round) {
            return reason + (field == null ? "" : " field=" + field) + " round=" + round;
        }


        /** 판단에 맥락으로 주는 짧은 칸이다. 고르기를 돕도록 보이는 비밀번호 칸 수를 함께 준다. */
        Map<String, Object> context(LoginScreenDigest digest) {
            Map<String, Object> context = new LinkedHashMap<>();
            context.put("reason", reason.split(" ")[0]);
            if (field != null) {
                context.put("field", field);
            }
            if (picked != null) {
                context.put("picked", picked);
            }
            context.put("passwordFields", digest.passwords());
            return context;
        }
    }

    /** 한 번 넣어 본 결과다. 넣고 제출했으면 {@code judged}, 막혔으면 {@code blocked} 다. */
    private record Attempt(Judged judged, Blocked blocked) {
    }

    /** 판단이 고른 칸과 제출 단추다. 칸은 넣는 차례로 둔다. */
    private record Picks(Map<String, LoginScreenDigest.Element> fields, LoginScreenDigest.Element submit) {
    }


    /**
     * 카드가 보인 판단으로 넣는다.
     *
     * @return 넣은 뒤의 판정. 넣지 않았으면 제출하지 않은 판정이다. 판단 없이 판정 식 카드를 보인 기록(판단을 부를 실행이 없거나,
     * 화면 요약을 읽지 못함)이면 빈 값이고 부르는 쪽이 판정 식으로 넣는다. 판단이 실패해 칸 없는 카드를 보였으면 넣지 않는다
     */
    Optional<Judged> fill(LoginEntry entry, LoginValues values) {
        if (entry.shown == null) {
            return Optional.empty();
        }
        if (entry.shown.judgment() == null) {
            skipped(entry, "no_judgment");
            return Optional.of(new Judged(LoginStep.UNKNOWN, null, entry.progress));
        }
        LoginTab tab = entry.working();
        try (BrowserUsageHandle ignored = driver.agentHold(entry.userId, tab.tab())) {
            return Optional.of(driver.onTab(entry.userId, tab.tab(), connection -> fill(connection, entry, tab, values))
                .orElseGet(() -> {
                    skipped(entry, "tab_unreachable");
                    return new Judged(LoginStep.UNKNOWN, null, entry.progress);
                }));
        }
    }


    /**
     * 판단이 고른 칸에 넣고 제출한다. 고른 칸을 찾지 못했거나, 칸 경계가 거절했거나, 초점을 주지 못하면 바로 끝내지 않고 그 까닭과 지금 화면 요약으로 판단을
     * 다시 불러 칸을 다시 고른 뒤 다시 넣는다(처음 포함 {@link #ROUNDS} 번). 다시 고른 칸도 같은 경계를 거치고, 값은 판단에 가지 않는다. 화면 자체가
     * 경계 밖이면(https 아님, 다른 등록 도메인, 새 비밀번호 화면) 다시 고르지 않는다.
     */
    private Judged fill(CdpConnection connection, LoginEntry entry, LoginTab tab, LoginValues values) {
        long context = BrowserLoginDriver.isolatedContext(connection);
        LoginScreenDigest digest = LoginScreenScript.read(connection, LoginScreenScript.DIGEST, BrowserTabControl::nonPublicAddress);
        LoginForm form = LoginFormScript.parse(BrowserLoginDriver.evaluate(connection, context, LoginFormScript.EXPRESSION));
        LoginForm.Progress before = entry.progress;
        LoginForm.Progress progress = driver.progress(entry.userId, tab.loginHost(), before.submitted(), before.submittedOrigin(), before.filled());
        Judged current = new Judged(form.step(progress), form, progress);
        JudgeSlot.Result source = entry.shown;
        Optional<Picks> picks = picks(source, digest, values.fields());
        String missed = null;
        if (picks.isEmpty()) {
            String shownMiss = miss(source, digest, values.fields());
            LoginScreenDigest read = digest;
            Optional<JudgeSlot.Result> now = judging.now(entry, digest);
            picks = now.flatMap(result -> picks(result, read, values.fields()));
            if (picks.isPresent()) {
                source = now.get();
            } else {
                // 보인 판단으로 찾지 못한 까닭과 지금 화면을 다시 판단해도 찾지 못한 까닭을 함께 남긴다
                missed = shownMiss + "+" + now.map(result -> miss(result, read, values.fields())).orElse("judge_failed");
                source = now.orElse(source);
            }
        }
        for (int round = 1;; round++) {
            Blocked blocked = picks.isEmpty() ? new Blocked(missed, null, null, true) : check(entry, digest, picks.get(), values.fields());
            if (blocked == null) {
                Attempt attempt = put(connection, context, entry, values, digest, form, source, picks.get());
                if (attempt.blocked() == null) {
                    return attempt.judged();
                }
                blocked = attempt.blocked();
            }
            skipped(entry, blocked.line(round));
            if (!blocked.again() || round >= ROUNDS) {
                return current;
            }
            Optional<LoginScreenDigest> reread = reread(connection);
            if (reread.isEmpty()) {
                return current;
            }
            digest = reread.get();
            if (digest.timeOrigin() != form.timeOrigin()) {
                // 다시 고르는 사이 문서가 바뀌었다. 제출 결과 기다림과 제출 뒤 비우기가 새 문서를 보도록 판정 식도 다시 읽는다
                context = BrowserLoginDriver.isolatedContext(connection);
                form = LoginFormScript.parse(BrowserLoginDriver.evaluate(connection, context, LoginFormScript.EXPRESSION));
                current = new Judged(form.step(progress), form, progress);
            }
            Optional<JudgeSlot.Result> again = judging.again(entry, digest, blocked.context(digest), typedValues(values));
            if (again.isEmpty()) {
                skipped(entry, "judge_failed round=" + (round + 1));
                return current;
            }
            source = again.get();
            picks = picks(source, digest, values.fields());
            missed = picks.isEmpty() ? miss(source, digest, values.fields()) : null;
        }
    }


    /** 고른 칸이 보낸 칸과 같고 넣기 전 경계를 지나는가. 지나면 null 이고, 아니면 막힌 까닭이다. */
    private Blocked check(LoginEntry entry, LoginScreenDigest digest, Picks picks, Set<String> sent) {
        if (!picks.fields().keySet().equals(sent)) {
            return new Blocked("fields_mismatch", null, null, true);
        }
        return refusal(entry, digest, picks).orElse(null);
    }


    /** 고른 칸에 값을 넣고 제출한 뒤 판정을 기다린다. 초점을 주지 못하면 넣은 칸을 비우고 막힌 까닭을 돌려준다. */
    private Attempt put(CdpConnection connection, long context, LoginEntry entry, LoginValues values, LoginScreenDigest digest, LoginForm form,
        JudgeSlot.Result source, Picks picks) {
        KeepPress keep = keepBefore(connection, entry, source, digest);
        List<LoginScreenDigest.Element> chosen = List.copyOf(picks.fields().values());
        // 실제로 초점을 주고 글자를 넣은 요소와 그 요소를 찾은 요약이다. 넣다 멈추면 이 요소만 비운다. 번호가 밀린 뒤 넣기 전 번호로 비우면 다른 칸을 비운다
        List<LoginScreenDigest.Element> filled = new ArrayList<>();
        LoginScreenDigest latest = digest;
        // 경계가 고른 칸이 모두 한 문서에 있는 것을 봤다. 끼워진 화면이면 그 화면의 실행 공간에서 초점을 준다
        LoginScreenDigest.Doc doc = digest.docOf(chosen.getFirst()).orElseThrow();
        try {
            // 끼워진 화면 칸이면 먼저 최상위에도 넣은 표시를 남긴다. 다시 뜬 Control Plane 이 남은 로그인 탭을 최상위 표시로 찾아 닫는다
            if (!doc.top() && !LoginScreenScript.ok(BrowserLoginDriver.evaluate(connection, context, LoginScreenScript.MARK))) {
                return new Attempt(null, new Blocked("mark_failed", null, null, false));
            }
            long fieldContext = doc.top() ? context : LoginScreenScript.context(connection, doc);
            boolean first = true;
            for (Map.Entry<String, LoginScreenDigest.Element> field : picks.fields().entrySet()) {
                // 앞 칸에 글자를 넣으면 사이트가 지우기 단추 같은 요소를 앞에 끼워 번호가 밀릴 수 있다. 두 번째 칸부터는 지금 화면에서 다시 찾는다
                LoginScreenDigest.Element target = field.getValue();
                if (!first) {
                    Optional<LoginScreenDigest> now = reread(connection);
                    Optional<LoginScreenDigest.Element> moved = now.flatMap(read -> find(digest, read, field.getValue().n()));
                    if (moved.isPresent()) {
                        target = moved.get();
                        // 앞서 넣은 칸도 새 요약의 번호로 옮겨 둔다. 그 칸은 직전 요약(latest)의 번호라 그 요약을 기준으로 옮긴다.
                        // 처음 요약을 기준으로 옮기면 세 번째 칸부터 다른 요소를 비워 넣은 값이 칸에 남을 수 있다
                        LoginScreenDigest read = now.get();
                        LoginScreenDigest base = latest;
                        filled.replaceAll(element -> find(base, read, element.n()).orElse(element));
                        latest = read;
                    }
                }
                first = false;
                Optional<String> miss = LoginScreenScript.focusMiss(connection, fieldContext, doc, target);
                if (miss.isPresent()) {
                    clearTyped(connection, latest, filled);
                    return new Attempt(null, new Blocked("focus_failed_" + miss.get() + " keep=" + keep, field.getKey(), target.n(), true));
                }
                filled.add(target);
                byte[] value = values.get(field.getKey()).orElseThrow();
                connection.send("Input.insertText", Map.of("text", new String(value, StandardCharsets.UTF_8))).join();
            }
            keepAtSubmit(connection, entry, source, digest, keep);
            // 넣은 뒤 밀렸을 수 있는 칸과 제출 단추도 지금 화면에서 다시 찾아 누른다
            LoginScreenDigest now = reread(connection).orElse(digest);
            submit(connection, now, now == digest ? picks : remap(digest, now, picks));
        } catch (RuntimeException ex) {
            // 넣는 도중 실패하면 이미 넣은 칸을 비운다
            clearTyped(connection, latest, filled);
            throw ex;
        }
        // 아이디나 비밀번호를 넣었으면 계정 제출이고, 한 번 쓰는 값만 넣었으면 2단계 인증 제출이다
        boolean account = picks.fields().containsKey("username") || picks.fields().containsKey("password");
        LoginStep submitted = account ? LoginStep.CREDENTIALS : LoginStep.CODE;
        // 제출 뒤 판정은 값을 넣은 문서의 호스트를 로그인 호스트로 본다. 같은 등록 도메인의 다른 호스트에서 넣었으면 그 호스트에 남은 화면을 끝으로 읽지 않는다
        LoginForm.Progress after = driver.progress(entry.userId, digest.host(), Optional.of(submitted), form.timeOrigin(), picks.fields().keySet());
        Judged judged = driver.await(connection, after, form.timeOrigin());
        if (judged.step() != LoginStep.LEFT && judged.form() != null && judged.form().timeOrigin() == form.timeOrigin()) {
            clearAfterSubmit(connection, entry.userId, digest, picks);
        }
        return new Attempt(new Judged(judged.step(), judged.form(), judged.progress(), true), null);
    }


    /**
     * 값을 넣기 전에 판단의 유지 선택을 켠다(login-keep 설계 「길마다 켜는 자리」 의 {@code LoginFill}, DECISION15). 로그인 칸과 인증번호 단계에서만 하고,
     * 실패하면 켜지 않은 것으로 보고 넣기와 제출을 그대로 한다.
     */
    private KeepPress keepBefore(CdpConnection connection, LoginEntry entry, JudgeSlot.Result source, LoginScreenDigest digest) {
        if (source == null || source.judgment() == null || !KEEP_STAGES.contains(source.judgment().stage())) {
            return KeepPress.NONE;
        }
        try {
            return driver.keep(connection, entry, source, digest, false);
        } catch (RuntimeException ex) {
            log.info("login keep failed cause={}", FailureCause.trace(ex));
            return KeepPress.NONE;
        }
    }


    /**
     * 제출 직전에 서버가 눌러 켠 유지 선택을 다시 읽어, 켜져 있으면 진행 기록의 켠 사이트에 넣은 화면의 등록 도메인을 더한다. 간편 로그인 계정 탭이면 제공자
     * 사이트다(설계 DECISION9). 꺼졌거나 읽기가 실패하면 더하지 않고 제출한다. 이미 켜져 있던 선택은 더하지 않는다(스펙 REQ3 의 "실제로 켰을 때만").
     */
    private void keepAtSubmit(CdpConnection connection, LoginEntry entry, JudgeSlot.Result source, LoginScreenDigest digest, KeepPress keep) {
        if (keep != KeepPress.PRESSED) {
            return;
        }
        try {
            if (driver.keptNow(connection, entry, source, digest)) {
                entry.keptSites.add(entry.workingSite());
            }
        } catch (RuntimeException ex) {
            log.info("login keep reread failed cause={}", FailureCause.trace(ex));
        }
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


    /**
     * {@link #picks} 가 빈 값인 까닭의 종류다. 로그에만 쓰고 값, 주소, 화면 글은 담지 않는다.
     */
    static String miss(JudgeSlot.Result result, LoginScreenDigest digest, Set<String> sent) {
        LoginJudgment judgment = result == null ? null : result.judgment();
        if (judgment == null) {
            return "no_judgment";
        }
        if (!judgment.login()) {
            return "not_login";
        }
        if (result.digest() == null || !result.digest().url().equals(digest.url())) {
            return "url_changed";
        }
        if (picks(result, digest, sent).isPresent()) {
            return "none";
        }
        return judgment.username() == null && judgment.password() == null && judgment.code() == null && judgment.answer() == null
            && judgment.captcha() == null ? "no_fields_" + judgment.stage().name().toLowerCase(Locale.ROOT) : "element_missing";
    }


    /** 값을 넣지 않고 돌아가는 까닭을 값 없이 종류만 남긴다. */
    private static void skipped(LoginEntry entry, String reason) {
        log.warn("login fill skipped reason={} site={}", reason, entry.workingSite());
    }


    /** 이번 누르기에서 받은 값이다. 다시 판단할 때 화면 요약에서 가린다(스펙 REQ7). 사이트가 넣은 아이디를 칸 밖 글로 다시 보일 수 있기 때문이다. */
    private static List<String> typedValues(LoginValues values) {
        return values.fields().stream().map(values::get).flatMap(Optional::stream).map(bytes -> new String(bytes, StandardCharsets.UTF_8)).toList();
    }


    /**
     * 넣다 멈춘 뒤 이미 넣은 칸을 비운다. 비우기 직전에 화면을 다시 읽어 넣은 칸을 그 요약의 번호로 옮긴다. 마지막으로 찾은 뒤에도 사이트가 요소를 끼웠을 수
     * 있기 때문이다. 비밀번호를 넣었으면 지금 보이는 비밀번호 칸도 함께 비운다. 다시 읽지 못하면 직전 요약의 번호로 비운다.
     *
     * @param latest 넣은 칸({@code filled})의 번호가 가리키는 요약
     */
    private static void clearTyped(CdpConnection connection, LoginScreenDigest latest, List<LoginScreenDigest.Element> filled) {
        if (filled.isEmpty()) {
            return;
        }
        Optional<LoginScreenDigest> reread = reread(connection);
        if (reread.isEmpty()) {
            LoginScreenScript.clear(connection, latest, filled);
            return;
        }
        LoginScreenDigest now = reread.get();
        Map<Integer, LoginScreenDigest.Element> targets = new LinkedHashMap<>();
        filled.forEach(element -> find(latest, now, element.n()).ifPresent(found -> targets.put(found.n(), found)));
        if (filled.stream().anyMatch(LoginScreenDigest.Element::password)) {
            now.elements().stream().filter(LoginScreenDigest.Element::password).forEach(element -> targets.put(element.n(), element));
        }
        LoginScreenScript.clear(connection, now, targets.values());
    }


    /** 지금 화면 요약을 다시 읽는다. 읽지 못하면 빈 값이다. */
    private static Optional<LoginScreenDigest> reread(CdpConnection connection) {
        try {
            return Optional.of(LoginScreenScript.read(connection, LoginScreenScript.DIGEST, BrowserTabControl::nonPublicAddress));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }


    /** 고른 칸과 제출 단추를 다시 읽은 요약의 요소로 바꾼다. 찾지 못한 칸은 앞 요소 그대로, 찾지 못한 단추는 없는 것으로 둔다. */
    private static Picks remap(LoginScreenDigest before, LoginScreenDigest now, Picks picks) {
        Map<String, LoginScreenDigest.Element> fields = new LinkedHashMap<>();
        picks.fields().forEach((kind, element) -> fields.put(kind, find(before, now, element.n()).orElse(element)));
        return new Picks(fields, picks.submit() == null ? null : find(before, now, picks.submit().n()).orElse(null));
    }


    /**
     * 판단한 요약의 요소를 지금 요약에서 찾는다. 같은 문서면 같은 번호와 서명의 요소, 아니면 서명이 하나만 맞는 요소다. 끼워진 화면 요소는 같은 화면(CDP 의
     * frame 번호)이고, 번호로 찾을 때는 그 화면의 문서도 같으며, 서명으로 옮길 때는 그 화면의 주소가 같을 때만 찾는다(서명에 화면 주소가 들어 있다).
     * 화면 차례가 밀려도 다른 화면의 요소로 넣지 않게 하려는 것이다.
     */
    static Optional<LoginScreenDigest.Element> find(LoginScreenDigest judged, LoginScreenDigest digest, int n) {
        String signature = judged.signatures().get(n);
        Optional<LoginScreenDigest.Element> was = judged.element(n);
        Optional<LoginScreenDigest.Doc> wasDoc = was.flatMap(judged::docOf);
        if (signature == null || wasDoc.isEmpty()) {
            return Optional.empty();
        }
        // 같은 문서여도 앞에 숨은 요소가 끼면 번호가 밀린다. 같은 번호의 서명이 다르면 서명이 하나만 맞는 요소로 옮긴다(설계 DECISION37)
        if (judged.timeOrigin() == digest.timeOrigin()) {
            Optional<LoginScreenDigest.Element> same = digest.element(n)
                .filter(element -> signature.equals(digest.signatures().get(n)) && digest.docOf(element).equals(wasDoc));
            if (same.isPresent()) {
                return same;
            }
        }
        return digest.bySignature(signature).flatMap(digest::element)
            .filter(element -> element.frame() == 0 ? wasDoc.get().top() : digest.docOf(element).map(LoginScreenDigest.Doc::frameId)
                .filter(frameId -> frameId.equals(wasDoc.get().frameId())).isPresent());
    }


    /**
     * 모델 판단과 상관없이 코드가 보는 넣기 전 경계다(설계 「PR8 값 넣기와 제출의 경계」 의 1 부터 3, 「PR9 값을 넣는 범위」). 비밀번호 칸 수와 새 비밀번호
     * 표시는 최상위와 끼워진 화면을 함께 센다.
     */
    private Optional<Blocked> refusal(LoginEntry entry, LoginScreenDigest digest, Picks picks) {
        if (!digest.https()) {
            return Optional.of(new Blocked("not_https", null, null, false));
        }
        if (!LoginSites.belongs(digest.host(), entry.workingSite())) {
            return Optional.of(new Blocked("other_site", null, null, false));
        }
        if (BrowserTabControl.nonPublicAddress(digest.url())) {
            return Optional.of(new Blocked("non_public", null, null, false));
        }
        if (digest.newPassword()) {
            return Optional.of(new Blocked("new_password", null, null, false));
        }
        if (!innerAllowed(entry, digest, picks)) {
            return Optional.of(new Blocked("inner_frame", null, null, true));
        }
        return picks.fields().entrySet().stream().filter(field -> !fieldAllowed(entry, digest, picks, field)).findFirst()
            .map(field -> new Blocked("field_refused_" + field.getKey() + (field.getKey().equals("password") ? "_count" + digest.passwords() : ""),
                field.getKey(), field.getValue().n(), pickable(entry, digest, picks.fields().containsKey("password") || picks.fields().containsKey("username"), field.getKey())));
    }


    /**
     * 그 칸의 거절이 고른 요소 탓이라 다시 고르면 풀릴 수 있는가. 비밀번호 칸 수나 제출 여부처럼 화면 전체가 원인이면 다시 골라도 또 막히므로 거짓이다.
     */
    static boolean pickable(LoginEntry entry, LoginScreenDigest digest, boolean withAccount, String field) {
        return switch (field) {
            case "password" -> digest.passwords() == 1;
            case "username" -> digest.passwords() <= 1;
            // 아이디, 비밀번호와 함께 넣는 그림 글자는 그 칸의 종류만 보므로 고른 요소 탓이다({@link #fieldAllowed} 와 같은 나눔)
            case "captcha" -> withAccount || oneTimeScreen(entry, digest);
            default -> oneTimeScreen(entry, digest);
        };
    }


    /** 한 번 쓰는 값을 넣을 수 있는 화면인가. 우리가 제출한 뒤이고 보이는 비밀번호 칸이 없다. 아니면 다시 골라도 막힌다. */
    private static boolean oneTimeScreen(LoginEntry entry, LoginScreenDigest digest) {
        return entry.progress.submitted().isPresent() && digest.passwords() == 0;
    }


    private static boolean fieldAllowed(LoginEntry entry, LoginScreenDigest digest, Picks picks, Map.Entry<String, LoginScreenDigest.Element> field) {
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
    }


    /**
     * 고른 칸이 모두 한 문서에 있고, 그 문서가 끼워진 화면이면 그 화면이 {@code https} 이고 줄의 등록 도메인 아래이며 공개 웹 주소인가. 화면
     * 요약이 이미 최상위와 같은 등록 도메인이고 부모도 모두 같은 등록 도메인인 보이는 화면만 담았고, 여기서 칸이 든 화면을 다시 본다.
     */
    private boolean innerAllowed(LoginEntry entry, LoginScreenDigest digest, Picks picks) {
        Set<Integer> frames = picks.fields().values().stream().map(LoginScreenDigest.Element::frame).collect(Collectors.toSet());
        if (frames.size() != 1) {
            return false;
        }
        int frame = frames.iterator().next();
        if (frame == 0) {
            return true;
        }
        return digest.inner(frame).filter(inner -> inner.https() && LoginSites.belongs(inner.host(), entry.workingSite())
            && !BrowserTabControl.nonPublicAddress(inner.url())).isPresent();
    }


    /** 인증번호, 보안 질문의 답, 그림 글자만 넣는 칸의 경계다. 그 흐름에서 우리가 제출한 뒤이고 보이는 비밀번호 칸이 없는 문서의 글자 칸이다. */
    private static boolean oneTime(LoginEntry entry, LoginScreenDigest digest, LoginScreenDigest.Element element) {
        return element.tag().equals("input") && CODE_TYPES.contains(element.type()) && entry.progress.submitted().isPresent() && digest.passwords() == 0;
    }


    /**
     * 판단의 제출 단추가 마지막 칸과 같은 문서, 같은 양식의 단추 모양 요소이고 맨 위 요소면 누르고, 아니면 Enter 를 보낸다. 끼워진 화면 단추는 그 화면
     * 위치를 더한 좌표를 누른다.
     */
    private static void submit(CdpConnection connection, LoginScreenDigest digest, Picks picks) {
        LoginScreenDigest.Element last = picks.fields().values().stream().reduce((first, second) -> second).orElseThrow();
        LoginScreenDigest.Element button = picks.submit();
        if (button != null && button.button() && !button.disabled() && button.form() >= 0 && button.form() == last.form()
            && button.frame() == last.frame()) {
            LoginScreenScript.Located located = digest.docOf(button).map(doc -> LoginScreenScript.locate(connection, doc, button))
                .orElse(new LoginScreenScript.Located(false, 0, 0));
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
    private void clearAfterSubmit(CdpConnection connection, Long userId, LoginScreenDigest before, Picks picks) {
        List<LoginScreenDigest.Element> filled = List.copyOf(picks.fields().values());
        Map<Integer, LoginScreenDigest.Element> targets = new LinkedHashMap<>();
        LoginScreenDigest now;
        try {
            now = LoginScreenScript.read(connection, LoginScreenScript.DIGEST, BrowserTabControl::nonPublicAddress);
            LoginScreenDigest read = now;
            filled.forEach(element -> find(before, read, element.n()).ifPresent(found -> targets.put(found.n(), found)));
            if (picks.fields().containsKey("password")) {
                now.elements().stream().filter(LoginScreenDigest.Element::password).forEach(element -> targets.put(element.n(), element));
            }
        } catch (RuntimeException ex) {
            now = before;
            filled.forEach(element -> targets.put(element.n(), element));
        }
        LoginScreenScript.clear(connection, now, targets.values());
    }
}
