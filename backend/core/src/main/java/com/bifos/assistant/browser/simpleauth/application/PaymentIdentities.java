package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.simpleauth.application.dto.PaymentDocument;
import com.bifos.assistant.browser.simpleauth.application.dto.PaymentIdentityReady;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.login.application.dto.PaymentIdentityOutcome;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityOpened;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 승인한 구매가 연 결제 창에 저장한 휴대폰 번호와 생년월일을 넣는다(사용자 결정 2026-12-24). 값은 주문한 사이트에 저장한 본인 정보에서 꺼낸다. 어느 창에 넣어도 되는지는
 * 부르는 쪽이 그 구매의 제출 기록으로 정한다. 값과 화면 글을 결과와 로그에 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentIdentities {

    /** 화면이 묻는 칸의 종류다. 생년월일은 화면이 묻는 자릿수로 나눈다. */
    public static final String PHONE = "phone";
    public static final String BIRTH_SIX = "birth6";
    public static final String BIRTH_EIGHT = "birth8";
    public static final List<String> KINDS = List.of(PHONE, BIRTH_SIX, BIRTH_EIGHT);

    private final SavedIdentities identities;
    private final SimpleAuthScreens screens;
    private final SavedLoginWorkLogs workLogs;


    /** 제출하기 전에 휴대폰 번호와 생년월일이 모두 저장돼 있는지 본다. */
    public PaymentIdentityReady check(Long userId, Long executionId, String site) {
        if (!identities.storable(userId, site) || limited(userId, site)) {
            return PaymentIdentityReady.UNAVAILABLE;
        }
        Optional<SavedIdentityOpened> opened = identities.open(userId, executionId, site);
        if (opened.isEmpty()) {
            return PaymentIdentityReady.MISSING;
        }
        Optional<SimpleAuthValues> values = PaymentIdentityValues.of(opened.get().values(), false, true, true);
        values.ifPresent(SimpleAuthValues::wipe);
        opened.get().values().wipe();
        workLogs.finished(opened.get().workLogId(), WorkLogResult.DONE);
        return values.isPresent() ? PaymentIdentityReady.READY : PaymentIdentityReady.MISSING;
    }


    private boolean limited(Long userId, String site) {
        return identities.target(userId, site).filter(target -> target.recentAttempts() >= BrowserRelogin.MAX_ATTEMPTS).isPresent();
    }


    /**
     * 결제 창의 필수 약관을 켜고 칸을 채운 뒤 요청 단추를 한 번 누른다.
     *
     * @param browserKey 그 구매를 맡은 일의 브라우저. 본인 정보도 이 브라우저 주인의 것만 꺼낸다
     * @param site 본인 정보를 저장한, 주문한 사이트
     * @param window 승인한 제출로 새로 생긴 결제 문서
     * @param fields 칸마다 요소 번호와 {@link #KINDS} 의 종류
     * @param agree 비서가 필수라고 본 약관의 체크 칸 요소 번호
     */
    public PaymentIdentityOutcome request(BrowserKey browserKey, Long executionId, String site, PaymentDocument window, List<SimpleAuthRequest.Field> fields, List<String> agree,
        String submit) {
        List<SimpleAuthRequest.Field> asked = new ArrayList<>();
        fields.forEach(field -> asked.add(new SimpleAuthRequest.Field(field.ref(), PHONE.equals(field.kind()) ? PHONE : "birth")));
        Set<String> kinds = Set.copyOf(fields.stream().map(SimpleAuthRequest.Field::kind).toList());
        if (!KINDS.containsAll(kinds) || asked.stream().map(SimpleAuthRequest.Field::kind).distinct().count() != asked.size()) {
            return PaymentIdentityOutcome.INVALID;
        }
        Long userId = browserKey.userId();
        AtomicReference<Long> workLog = new AtomicReference<>();
        List<Long> terms = new ArrayList<>();
        PaymentIdentityOutcome outcome = PaymentIdentityOutcome.UNSURE;
        try {
            outcome = screens.requestPayment(browserKey, window.tab(), window.document(), window.since(), new SimpleAuthRequest(List.of(), asked, submit, null), agree,
                names -> terms.addAll(workLogs.agreeing(userId, executionId, site, names)), () -> opened(userId, executionId, site, kinds, workLog));
            return outcome;
        } finally {
            WorkLogResult agreed = outcome == PaymentIdentityOutcome.REQUESTED ? WorkLogResult.DONE
                : outcome == PaymentIdentityOutcome.UNSURE ? WorkLogResult.UNKNOWN : WorkLogResult.FAILED;
            terms.forEach(line -> agreedTo(line, agreed));
            if (workLog.get() != null) {
                finished(userId, site, workLog.get(), outcome == PaymentIdentityOutcome.REQUESTED);
            }
        }
    }


    /** 칸 확인을 지난 뒤 값을 꺼내고 시도 한 번을 잡는다. */
    private Optional<SimpleAuthValues> opened(Long userId, Long executionId, String site, Set<String> kinds, AtomicReference<Long> workLog) {
        Optional<SavedIdentityOpened> opened = identities.open(userId, executionId, site);
        if (opened.isEmpty()) {
            return Optional.empty();
        }
        workLog.set(opened.get().workLogId());
        Optional<SimpleAuthValues> values = PaymentIdentityValues.of(opened.get().values(), kinds.contains(BIRTH_SIX), kinds.contains(PHONE),
            kinds.contains(BIRTH_SIX) || kinds.contains(BIRTH_EIGHT));
        opened.get().values().wipe();
        if (values.isPresent() && !identities.reserveAttempt(userId, site, BrowserRelogin.MAX_ATTEMPTS)) {
            values.get().wipe();
            return Optional.empty();
        }
        return values;
    }


    /** 기록이 실패해도 결제 요청의 결과를 바꾸지 않는다. */
    private void agreedTo(Long workLogId, WorkLogResult result) {
        try {
            workLogs.finished(workLogId, result);
        } catch (RuntimeException ex) {
            log.warn("payment terms record failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 기록이 실패해도 결제 요청의 결과를 바꾸지 않는다. */
    private void finished(Long userId, String site, Long workLogId, boolean done) {
        try {
            identities.record(userId, site, done ? SavedLoginEvent.USED : SavedLoginEvent.FAILED, done ? null : SavedLoginReason.NEEDS_HUMAN);
            workLogs.finished(workLogId, done ? WorkLogResult.DONE : WorkLogResult.FAILED);
        } catch (RuntimeException ex) {
            log.warn("payment identity record failed kind={}", ex.getClass().getSimpleName());
        }
    }
}
