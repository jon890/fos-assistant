package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginElementPick;
import com.bifos.assistant.browser.login.application.dto.LoginServiceScreen;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.SignedOutAccount;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.FailureCause;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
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
import tools.jackson.databind.JsonNode;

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
    private final LoginReads reads;
    private final BrowserLoginLink service;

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
        return fill(entry, values, null);
    }


    /**
     * {@link #fill(LoginEntry, LoginValues)} 와 같고, 화면이 보인 계정이 {@code account} 와 같을 때만 넣는다. 아이디를 넣지 않고 비밀번호만 묻는 화면에 저장한
     * 비밀번호를 넣는 길이 쓴다(설계 DECISION4). 결제 화면과 끼워진 화면의 칸에는 넣지 않는다. 다시 판단해 칸을 다시 골라도 넣기 직전에 같은 조건을 본다.
     *
     * @param account 저장한 아이디. null 이면 계정을 보지 않는다. 지우는 것은 부르는 쪽이 한다
     */
    Optional<Judged> fill(LoginEntry entry, LoginValues values, byte[] account) {
        if (entry.shown == null) {
            return Optional.empty();
        }
        if (entry.shown.judgment() == null) {
            skipped(entry, "no_judgment");
            return Optional.of(new Judged(LoginStep.UNKNOWN, null, entry.progress));
        }
        LoginTab tab = entry.working();
        try (BrowserUsageHandle ignored = driver.agentHold(entry.browserKey, tab.tab())) {
            return Optional.of(driver.onService(entry.browserKey, target -> fill(target, entry, tab, values, account))
                .orElseGet(() -> {
                    skipped(entry, "tab_unreachable");
                    return new Judged(LoginStep.UNKNOWN, null, entry.progress);
                }));
        }
    }


    /**
     * 판단이 고른 칸에 넣고 제출한다. 고른 칸을 찾지 못했거나, 칸 경계가 거절했거나, 브라우저 서비스가 지금 화면이 바뀌었다고 거절하면 바로 끝내지 않고 그
     * 까닭과 지금 화면 요약으로 판단을 다시 불러 칸을 다시 고른 뒤 다시 넣는다(처음 포함 {@link #ROUNDS} 번). 다시 고른 칸도 같은 경계를 거치고, 값은 판단에
     * 가지 않는다. 화면 자체가 경계 밖이면(https 아님, 다른 등록 도메인, 새 비밀번호 화면, 서비스의 사이트 거절) 다시 고르지 않는다. 다시 판단하는 사이 값을 넣는
     * 줄이 바뀌면(계정 사이트에서 원래 사이트로 복귀) 앞 줄로 받은 값이므로 넣지 않는다.
     */
    private Judged fill(Target target, LoginEntry entry, LoginTab tab, LoginValues values, byte[] account) {
        LoginServiceScreen screen = read(target, entry, tab);
        LoginScreenDigest digest = screen.digest();
        // 값을 받은 줄이다. 아래에서 화면을 다시 판단하면 간편 로그인의 복귀로 값을 넣는 줄이 바뀔 수 있다
        String site = entry.workingSite();
        LoginForm form = screen.form();
        LoginForm.Progress before = entry.progress;
        LoginForm.Progress progress = driver.progress(entry.browserKey, tab.loginHost(), before.submitted(), before.submittedOrigin(), before.filled());
        Judged current = new Judged(form.step(progress), form, progress);
        JudgeSlot.Result source = entry.shown;
        LoginScreenDigest stagedScreen = entry.stagedFillHost == null ? null : source.digest();
        if (stagedScreen != null && !stagedScreen.equals(digest)) {
            skipped(entry, "staged_password_screen_changed");
            return current;
        }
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
            Blocked blocked;
            if (!site.equals(entry.workingSite())) {
                blocked = new Blocked(LoginCardState.RefusedReason.SITE_CHANGED, null, null, false);
                if (entry.submitting) {
                    // 저장한 값을 서버가 넣던 때가 아니라 사람이 낸 값일 때만 카드에 까닭을 알린다
                    entry.refuse(entry.workingSite());
                }
            } else if (stagedScreen != null && (!stagedScreen.equals(digest) || !entry.stagedFillHost.equals(digest.host())
                || source == null || source.judgment() == null || !source.judgment().login()
                || source.judgment().stage() != JudgeStage.CREDENTIALS || source.judgment().username() != null
                || source.judgment().password() == null || source.judgment().captcha() != null || source.judgment().flow().secondPassword()
                || !LoginCards.stagedAccountMatches(entry, source, digest))) {
                blocked = new Blocked("staged_password_scope_changed", null, null, false);
            } else if (picks.isEmpty()) {
                blocked = new Blocked(missed, null, null, true);
            } else if (account != null && !(SignedOutAccount.matches(source, account) && SignedOutAccount.matches(source, digest, account))) {
                // 저장한 아이디의 화면이 아니다. 다른 계정의 화면에 비밀번호를 넣지 않는다
                blocked = new Blocked("account_unmatched", null, null, false);
            } else {
                blocked = check(entry, source, digest, picks.get(), values.fields());
                if (blocked == null && (account != null || entry.stagedFillHost != null)) {
                    blocked = passwordOnlyRefusal(target, tab, picks.get());
                }
            }
            if (blocked == null) {
                Attempt attempt = put(target, entry, tab, values, screen, source, picks.get());
                if (attempt.blocked() == null) {
                    return attempt.judged();
                }
                blocked = attempt.blocked();
            }
            skipped(entry, blocked.line(round));
            if (!blocked.again() || round >= ROUNDS) {
                return current;
            }
            Optional<LoginServiceScreen> reread = reread(target, entry, tab);
            if (reread.isEmpty()) {
                return current;
            }
            screen = reread.get();
            digest = screen.digest();
            if (digest.timeOrigin() != form.timeOrigin()) {
                // 다시 고르는 사이 문서가 바뀌었다. 제출 결과 기다림이 새 문서를 보도록 판정도 바꾼다
                form = screen.form();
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


    /**
     * 비밀번호만 묻는 화면에 저장한 비밀번호를 넣기 직전마다 보는 경계다. 지나면 null 이다. 화면을 다시 판단해 칸을 다시 고른 뒤에도 고른 칸이 최상위 문서에 있고
     * 결제 화면이 아니어야 한다. 읽지 못했으면 결제 화면으로 보고, 어느 쪽이든 다시 고르지 않는다(설계 DECISION4).
     */
    private Blocked passwordOnlyRefusal(Target target, LoginTab tab, Picks picks) {
        if (picks.fields().values().stream().anyMatch(field -> field.frame() != 0)) {
            return new Blocked("password_only_inner_frame", null, null, false);
        }
        return reads.paymentScreen(target, tab.tab()).orElse(true) ? new Blocked("payment_screen", null, null, false) : null;
    }


    /** 고른 칸이 보낸 칸과 같고 넣기 전 경계를 지나는가. 지나면 null 이고, 아니면 막힌 까닭이다. */
    private Blocked check(LoginEntry entry, JudgeSlot.Result source, LoginScreenDigest digest, Picks picks, Set<String> sent) {
        if (ProviderSteps.unverified(entry, source)) {
            // 카드가 칸을 보이지 않는 화면이다. 화면의 호스트가 어디든 넣지 않는다
            return new Blocked("unverified", null, null, false);
        }
        if (!picks.fields().keySet().equals(sent)) {
            return new Blocked("fields_mismatch", null, null, true);
        }
        return refusal(entry, digest, picks).orElse(null);
    }


    /**
     * 고른 칸에 넣고 제출하는 요청 한 번({@code login.fill})을 보낸 뒤 판정을 기다린다. 서비스가 칸마다 같은 문서와 같은 요소인지 다시 보고 초점을 확인한 뒤
     * 넣으며, 실패하면 이미 넣은 칸을 비운다. 값은 문자 배열로만 보내고 보낸 뒤 지운다. 서비스가 화면이 바뀌었다고 거절하면 다시 고를 수 있는 까닭으로, 사이트
     * 거절이면 다시 고르지 않는 까닭으로 돌려준다. 응답을 잃으면 제출했는지 모르므로 다시 보내지 않고 결과 모름으로 끝낸다.
     */
    private Attempt put(Target target, LoginEntry entry, LoginTab tab, LoginValues values, LoginServiceScreen screen, JudgeSlot.Result source, Picks picks) {
        if (entry.taken.getAsBoolean() || !"login".equals(reads.purpose(entry.browserKey, tab.tab(), BrowserScreenLink.LOGIN))) {
            return new Attempt(null, new Blocked("login_tab_released", null, null, false));
        }
        LoginScreenDigest digest = screen.digest();
        List<LoginElementPick> fields = new ArrayList<>();
        for (LoginScreenDigest.Element element : picks.fields().values()) {
            Optional<LoginElementPick> pick = screen.pick(element.n());
            if (pick.isEmpty()) {
                return new Attempt(null, new Blocked("element_unpinned", null, element.n(), true));
            }
            fields.add(pick.get());
        }
        String frameId = fields.getFirst().frameId();
        Map<String, Object> request = new HashMap<>();
        request.put("tabId", tab.tab());
        request.put("purpose", "login");
        request.put("site", entry.workingSite());
        request.put("host", digest.host());
        request.put("documents", screen.documents());
        request.put("frameId", frameId);
        request.put("mode", "judged");
        request.put("submitted", entry.submittedInFlow());
        request.put("submit", submit(screen, picks, frameId).map(LoginElementPick::request).orElse(null));
        Optional<LoginElementPick> keep = keep(entry, source, screen, frameId);
        keep.ifPresent(pick -> request.put("keep", pick.request()));
        List<Map<String, Object>> picked = new ArrayList<>();
        Map<String, char[]> sent = new LinkedHashMap<>();
        int i = 0;
        for (String kind : picks.fields().keySet()) {
            Map<String, Object> field = new HashMap<>(fields.get(i++).request());
            field.put("kind", kind);
            picked.add(field);
            sent.put(kind, chars(values.get(kind).orElseThrow()));
        }
        request.put("fields", picked);
        request.put("values", sent);
        JsonNode answer;
        try {
            answer = service.call(target, BrowserLoginLink.Action.FILL, request);
        } catch (BrowserLoginLink.Refused refused) {
            boolean again = "page_changed".equals(refused.code());
            return new Attempt(null, new Blocked("service_" + refused.code(), null, null, again));
        } catch (RuntimeException ex) {
            // 제출했는지 모른다. 다시 보내지 않고 화면을 다시 읽어 판단에 넘긴다
            log.warn("login fill answer lost site={} cause={}", entry.workingSite(), FailureCause.trace(ex));
            return new Attempt(new Judged(LoginStep.UNKNOWN, null, entry.progress, true), null);
        } finally {
            sent.values().forEach(chars -> Arrays.fill(chars, '\0'));
        }
        if (!answer.path("submitted").asBoolean(false)) {
            return new Attempt(null, new Blocked("service_not_submitted", null, null, true));
        }
        JsonNode kept = answer.path("kept");
        if (keep.isPresent() && !kept.path("before").asBoolean(false) && kept.path("after").asBoolean(false)) {
            entry.keptSites.add(entry.workingSite());
        }
        // 아이디나 비밀번호를 넣었으면 계정 제출이고, 한 번 쓰는 값만 넣었으면 2단계 인증 제출이다
        boolean account = picks.fields().containsKey("username") || picks.fields().containsKey("password");
        LoginStep submitted = account ? LoginStep.CREDENTIALS : LoginStep.CODE;
        // 제출 뒤 판정은 값을 넣은 문서의 호스트를 로그인 호스트로 본다. 같은 등록 도메인의 다른 호스트에서 넣었으면 그 호스트에 남은 화면을 끝으로 읽지 않는다
        LoginForm.Progress after = driver.progress(entry.browserKey, digest.host(), Optional.of(submitted), screen.form().timeOrigin(), picks.fields().keySet());
        Judged judged = driver.awaitOn(entry.browserKey, target, tab.tab(), after, screen.form().timeOrigin(), () -> answered(target, entry, tab, digest));
        if (judged.step() != LoginStep.LEFT && judged.form() != null && judged.form().timeOrigin() == screen.form().timeOrigin()) {
            clearAfterSubmit(target, entry, tab, frameId);
        }
        return new Attempt(new Judged(judged.step(), judged.form(), judged.progress(), true, Judged.passwordField(answer)), null);
    }


    /**
     * 값을 넣기 전에 켤 판단의 유지 선택이다(login-keep 설계 「길마다 켜는 자리」 의 {@code LoginFill}, DECISION15). 로그인 칸과 인증번호 단계에서만, 칸과 같은
     * 문서의 쓸 수 있는 선택 칸이고 그 문서의 그 요소를 처음 누를 때만 붙인다. 서비스가 동의 문구를 다시 보고, 이미 켜져 있으면 누르지 않으며, 켜지 못해도 넣기와
     * 제출은 그대로 한다.
     */
    private static Optional<LoginElementPick> keep(LoginEntry entry, JudgeSlot.Result source, LoginServiceScreen screen, String frameId) {
        if (source == null || source.judgment() == null || source.judgment().keep() == null || !KEEP_STAGES.contains(source.judgment().stage())
            || !source.digest().url().equals(screen.digest().url())) {
            return Optional.empty();
        }
        return find(source.digest(), screen.digest(), source.judgment().keep())
            .filter(element -> element.checkbox() && !element.disabled())
            .flatMap(element -> screen.pick(element.n()).filter(pick -> pick.frameId().equals(frameId))
                .filter(pick -> entry.keepTried.add(screen.digest().timeOrigin() + ":" + element.n())));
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


    /** 값 바이트를 보낼 문자 배열로 바꾼다. 바꾸는 데 쓴 버퍼는 바로 지운다. 서비스 클라이언트가 문자 배열을 JSON 글로 보낸다. */
    public static char[] chars(byte[] value) {
        CharBuffer buffer = StandardCharsets.UTF_8.decode(ByteBuffer.wrap(value));
        try {
            return Arrays.copyOfRange(buffer.array(), buffer.position(), buffer.limit());
        } finally {
            Arrays.fill(buffer.array(), '\0');
        }
    }


    /** 넣을 로그인 창의 화면을 서비스로 읽는다. 실패하면 던진다. */
    private LoginServiceScreen read(Target target, LoginEntry entry, LoginTab tab) {
        return reads.read(target, tab.tab(), reads.purpose(entry.browserKey, tab.tab(), BrowserScreenLink.LOGIN), List.of(), BrowserScreenLink.LOGIN);
    }


    /** 지금 화면을 다시 읽는다. 읽지 못하면 빈 값이다. */
    private Optional<LoginServiceScreen> reread(Target target, LoginEntry entry, LoginTab tab) {
        try {
            return Optional.of(read(target, entry, tab));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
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
        boolean credentials = picks.fields().containsKey("username") || picks.fields().containsKey("password");
        if (credentials && entry.provider != null && entry.provider.notFresh()) {
            return Optional.of(new Blocked("account_not_fresh", null, null, false));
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
                field.getKey(), field.getValue().n(), pickable(entry, digest, credentials, field.getKey())));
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


    /**
     * 한 번 쓰는 값을 넣을 수 있는 화면인가. 이 흐름에서 우리가 제출한 뒤이고 보이는 비밀번호 칸이 없다. 아니면 다시 골라도 막힌다. 계정 로그인 탭이 다른 도메인으로
     * 옮겨 가면 진행 기록이 새로 잡히므로 지금 화면의 진행이 아니라 흐름 전체의 제출을 본다.
     */
    private static boolean oneTimeScreen(LoginEntry entry, LoginScreenDigest digest) {
        return entry.submittedInFlow() && digest.passwords() == 0;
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
        return element.tag().equals("input") && CODE_TYPES.contains(element.type()) && oneTimeScreen(entry, digest);
    }


    /**
     * 판단의 제출 단추가 마지막 칸과 같은 문서, 같은 양식의 단추 모양 요소이면 그 단추다. 아니면 빈 값이고 서비스가 마지막 칸의 초점을 확인한 뒤 Enter 를 보낸다.
     */
    private static Optional<LoginElementPick> submit(LoginServiceScreen screen, Picks picks, String frameId) {
        LoginScreenDigest.Element last = picks.fields().values().stream().reduce((first, second) -> second).orElseThrow();
        LoginScreenDigest.Element button = picks.submit();
        if (button == null || !button.button() || button.disabled() || button.form() < 0 || button.form() != last.form() || button.frame() != last.frame()) {
            return Optional.empty();
        }
        return screen.pick(button.n()).filter(pick -> pick.frameId().equals(frameId));
    }


    /**
     * 같은 문서에 칸이 그대로 남았어도 사이트가 제출에 답했는가. 제출 전에 없던 창 글이 떴거나 브라우저 확인 창의 글을 받았으면 참이다. 글의 뜻은 보지 않는다.
     */
    private boolean answered(Target target, LoginEntry entry, LoginTab tab, LoginScreenDigest before) {
        return entry.dialogReceived() || reread(target, entry, tab).map(LoginServiceScreen::digest)
            .filter(now -> now.textsMissingIn(before).stream().anyMatch(LoginScreenDigest.Text::dialog)).isPresent();
    }


    /**
     * 제출 뒤 같은 문서에 남은 비밀번호 칸을 비운다({@code login.clear}). 결과를 보이며 화면이 바뀌었을 수 있어 지금 화면을 다시 읽어 그 문서 목록으로 보낸다.
     * 실패해도 던지지 않는다.
     */
    private void clearAfterSubmit(Target target, LoginEntry entry, LoginTab tab, String frameId) {
        try {
            LoginServiceScreen now = read(target, entry, tab);
            service.call(target, BrowserLoginLink.Action.CLEAR, Map.of("tabId", tab.tab(), "purpose", "login", "site", entry.workingSite(), "host",
                now.digest().host(), "documents", now.documents(), "frameId", frameId));
            // 비우기를 입력으로 본 사이트가 거절 안내를 지우거나 바꾼다. 판단이 비우기 전 안내를 보게 사라진 글을 적어 둔다
            reread(target, entry, tab).ifPresent(cleared -> entry.cleared(now.digest(), cleared.digest()));
        } catch (RuntimeException ex) {
            log.debug("login fill clear failed cause={}", FailureCause.trace(ex));
        }
    }
}
