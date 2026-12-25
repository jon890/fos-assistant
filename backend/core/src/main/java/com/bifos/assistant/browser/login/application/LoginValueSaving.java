package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.application.dto.ValueSavingState;
import com.bifos.assistant.browser.login.application.port.LoginValueRules;
import com.bifos.assistant.browser.login.domain.LoginJudgment.ValueSaving;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.shared.error.FailureCause;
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


    /** 작업 지식의 표시를 진행 기록에 옮긴다. 유지 선택처럼 저장소를 보지 않는 자리도 표시를 따르게 하려는 것이다. 던지지 않는다. */
    void mark(LoginEntry entry, String site) {
        try {
            if (rules.never(site)) {
                entry.neverSave(site);
            }
        } catch (RuntimeException ex) {
            log.warn("login value rule unreadable site={} cause={}", site, FailureCause.trace(ex));
            entry.unreadableRule(site);
        }
    }


    /** 그 사이트의 값을 저장하거나 저장한 값을 넣어도 되는가. 작업 지식의 표시를 지금 다시 읽는다. */
    boolean allowed(LoginEntry entry, String site) {
        mark(entry, site);
        return entry.savingAllowed(site);
    }


    /** 검사를 지난 값만 저장한다. 저장하지 않으면 넘겨받은 바이트를 지우고 까닭을 값 없이 로그에 남긴다. */
    SaveOutcome save(LoginEntry entry, String site, String loginHost, LoginCredentials credentials, SavedLoginStatus status) {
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
        SaveOutcome outcome = savedLogins.save(entry.userId, site, loginHost, credentials, status);
        entry.valuesStored |= outcome == SaveOutcome.SAVED || outcome == SaveOutcome.REPLACED;
        return outcome;
    }


    /** 이 로그인의 값을 저장하지 않기로 했다. 카드에 알릴 까닭을 진행 기록에 둔다. */
    void withhold(LoginEntry entry, String site) {
        boolean financial = entry.valueSaving(site) == ValueSaving.NEVER;
        if (financial || entry.withheldReason == null) {
            entry.withheldReason = financial ? ValueSavingState.Reason.FINANCIAL : ValueSavingState.Reason.UNJUDGED;
        }
        log.info("login values not saved site={} reason={}", site, financial ? ValueSavingState.Reason.FINANCIAL : ValueSavingState.Reason.UNJUDGED);
    }


    /**
     * 카드에 알릴 저장 상태다. 끝난 로그인은 실제로 저장했는지를, 끝나지 않은 로그인은 지금까지의 판단을 따른다.
     *
     * @param entry 그 카드의 진행 기록. 아직 화면을 판단하지 않은 기본 칸 카드면 null 이다
     */
    ValueSavingState state(Long userId, LoginEntry entry, LoginCardState card) {
        String site = card.provider() != null && card.provider().site() != null ? card.provider().site() : card.site();
        ValueSaving verdict = verdict(entry, site);
        boolean judged = entry != null && entry.shown != null && entry.shown.judgment() != null;
        boolean unused = verdict != ValueSaving.ALLOWED && (verdict == ValueSaving.NEVER || judged)
            && savedLogins.target(userId, site).filter(SavedLoginTarget::hasValues).isPresent();
        String financial = verdict == ValueSaving.NEVER ? ValueSavingState.Reason.FINANCIAL : null;
        if (entry != null && (entry.finished || entry.unsaved || card.step() == LoginStep.DONE && !card.asksAgain())) {
            if (entry.withheldReason != null) {
                return new ValueSavingState(ValueSavingState.NOT_SAVED, entry.withheldReason, unused);
            }
            return entry.valuesStored ? new ValueSavingState(ValueSavingState.SAVED, null, unused)
                : new ValueSavingState(ValueSavingState.NOT_SAVED, financial, unused);
        }
        if (verdict == ValueSaving.NEVER || !savedLogins.savesFor(userId, site)) {
            return new ValueSavingState(ValueSavingState.NOT_SAVED, financial, unused);
        }
        return new ValueSavingState(verdict == ValueSaving.ALLOWED ? ValueSavingState.SAVED : ValueSavingState.UNKNOWN, null, unused);
    }


    /** 카드에 보일 답이다. 카드는 되풀이해 읽으므로 진행 기록에 옮긴 표시가 있으면 작업 지식을 다시 읽지 않는다. */
    private ValueSaving verdict(LoginEntry entry, String site) {
        if (entry != null && (entry.valueSaving(site) != null || entry.judgedSaving(site))) {
            return entry.valueSaving(site);
        }
        try {
            return rules.never(site) ? ValueSaving.NEVER : null;
        } catch (RuntimeException ex) {
            log.warn("login value rule unreadable site={} cause={}", site, FailureCause.trace(ex));
            return null;
        }
    }
}
