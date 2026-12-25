package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.ReceivedLogin;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.application.dto.ValueSavingState;
import com.bifos.assistant.browser.login.application.port.LoginValueRules;
import com.bifos.assistant.browser.login.domain.LoginJudgment.ValueSaving;
import com.bifos.assistant.browser.login.domain.LoginValueAnswers;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.shared.error.FailureCause;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 로그인 값을 저장하거나 저장한 값을 넣어도 되는지 정하는 검사 하나다. 저장하는 모든 자리가 {@link #save} 를 지나고, 저장한 값을 꺼내는 모든 자리가
 * {@link #allowed} 를 먼저 본다(docs/features/connectors/card-statement/design.md 의 「누가 정하는가」). 작업 지식의 표시가 판단의 답보다
 * 앞서고, 표시를 읽지 못하거나 판단의 답이 없으면 저장하지 않는다. 사이트별 스위치는 {@link SavedLogins} 가 이어서 본다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginValueSaving {

    private final SavedLogins savedLogins;
    private final LoginValueRules rules;


    /** 작업 지식의 표시를 답에 옮긴다. 유지 선택처럼 저장소를 보지 않는 자리도 표시를 따르게 하려는 것이다. 던지지 않는다. */
    void mark(LoginValueAnswers answers, String site) {
        try {
            if (rules.never(site)) {
                answers.never(site);
            }
            answers.ruleSeen(site, true);
        } catch (RuntimeException ex) {
            log.warn("login value rule unreadable site={} cause={}", site, FailureCause.trace(ex));
            answers.ruleSeen(site, false);
        }
    }


    /** 그 사이트의 값을 저장하거나 저장한 값을 넣어도 되는가. 작업 지식의 표시를 지금 다시 읽는다. */
    boolean allowed(LoginEntry entry, String site) {
        mark(entry.saving, site);
        return entry.saving.allowed(site);
    }


    /** 지금까지의 답과 사용자의 스위치로 그 사이트의 값을 저장할 수 있는가. 저장하지 않을 사이트면 까닭을 남긴다. */
    boolean savable(LoginEntry entry, String site) {
        if (!allowed(entry, site)) {
            withhold(entry, site);
            return false;
        }
        return savedLogins.savesFor(entry.userId, site);
    }


    /** 로그인을 끝낸 값을 확인된 값으로 저장한다. 검사를 지난 값만 저장한다. 저장하지 않으면 넘겨받은 바이트를 지우고 까닭을 값 없이 로그에 남긴다. */
    SaveOutcome save(LoginEntry entry, ReceivedLogin login) {
        LoginCredentials credentials = login.credentials();
        return save(entry, login.site(), credentials,
            () -> savedLogins.save(entry.userId, login.site(), login.host(), credentials, SavedLoginStatus.READY));
    }


    /** 로그인하지 못한 값을 확인 안 됨으로 저장한다. 검사는 {@link #save} 와 같고, 값을 받은 뒤 그 사이트의 저장값이 바뀌었으면 덮지 않는다. */
    SaveOutcome saveUnfinished(LoginEntry entry, ReceivedLogin kept) {
        LoginCredentials credentials = kept.credentials();
        return save(entry, kept.site(), credentials,
            () -> savedLogins.saveUnfinished(entry.userId, kept.site(), kept.host(), credentials, kept.at()));
    }


    private SaveOutcome save(LoginEntry entry, String site, LoginCredentials credentials, Supplier<SaveOutcome> store) {
        boolean allowed;
        try {
            allowed = allowed(entry, site);
        } catch (RuntimeException ex) {
            credentials.wipe();
            throw ex;
        }
        if (!allowed) {
            credentials.wipe();
            withhold(entry, site);
            return SaveOutcome.WITHHELD;
        }
        SaveOutcome outcome = store.get();
        if (outcome.stored()) {
            entry.valuesStored = true;
            // 이 로그인이 방금 저장한 줄을 앞서 로그인하지 못한 값으로 덮지 않는다
            entry.dropUnfinished(site);
        }
        return outcome;
    }


    /** 이 로그인의 값을 저장하지 않기로 했다. 카드에 알릴 까닭은 그 사이트의 답에서 나온다. */
    void withhold(LoginEntry entry, String site) {
        entry.withheldSites.add(site);
        log.info("login values not saved site={} reason={}", site, reason(entry.saving, site));
    }


    private static String reason(LoginValueAnswers answers, String site) {
        return answers.answer(site) == ValueSaving.NEVER ? ValueSavingState.Reason.FINANCIAL : ValueSavingState.Reason.UNJUDGED;
    }


    /**
     * 카드에 알릴 저장 상태다. 끝난 로그인은 실제로 저장했는지를, 끝나지 않은 로그인은 지금까지의 답을 따른다. 카드는 되풀이해 읽으므로 작업 지식의 표시는 처음 한 번만
     * 읽어 답에 남긴다. 저장할 때는 {@link #allowed} 가 다시 읽는다.
     *
     * @param answers 이 로그인의 답
     * @param entry 그 카드의 진행 기록. 아직 화면을 판단하지 않은 기본 칸 카드면 null 이다
     */
    ValueSavingState state(Long userId, LoginValueAnswers answers, LoginEntry entry, LoginCardState card) {
        String site = card.provider() != null && card.provider().site() != null ? card.provider().site() : card.site();
        if (!answers.ruleSeen(site)) {
            mark(answers, site);
        }
        ValueSaving verdict = answers.answer(site);
        boolean judged = entry != null && entry.shown != null && entry.shown.judgment() != null;
        boolean unused = verdict != ValueSaving.ALLOWED && (verdict == ValueSaving.NEVER || judged)
            && savedLogins.target(userId, site).filter(SavedLoginTarget::hasValues).isPresent();
        String financial = verdict == ValueSaving.NEVER ? ValueSavingState.Reason.FINANCIAL : null;
        if (entry != null && (entry.finished || entry.unsaved || card.step() == LoginStep.DONE && !card.asksAgain())) {
            // 받은 값을 저장하지 않은 사이트가 여럿이면 금융 사이트를 먼저 알린다
            String withheld = entry.withheldSites.stream().map(each -> reason(answers, each)).reduce((one, other) -> ValueSavingState.Reason.FINANCIAL.equals(one) ? one : other).orElse(null);
            if (entry.valuesStored) {
                // 한 사이트의 값은 저장하고 다른 금융 사이트의 값은 저장하지 않았으면 둘 다 알린다
                return new ValueSavingState(ValueSavingState.SAVED, ValueSavingState.Reason.FINANCIAL.equals(withheld) ? withheld : null, unused);
            }
            return new ValueSavingState(ValueSavingState.NOT_SAVED, financial != null ? financial : withheld, unused);
        }
        if (verdict == ValueSaving.NEVER || !savedLogins.savesFor(userId, site)) {
            return new ValueSavingState(ValueSavingState.NOT_SAVED, financial, unused);
        }
        return new ValueSavingState(verdict == ValueSaving.ALLOWED ? ValueSavingState.SAVED : ValueSavingState.UNKNOWN, null, unused);
    }
}
