package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginValueAnswers;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import java.util.ArrayList;
import java.util.List;

/**
 * 다시 로그인 한 번의 결과다. 값은 담지 않는다.
 *
 * @param outcome 끝
 * @param reason 기록에 남긴 까닭. 없으면 null 이다
 * @param alert 막은 꺼내기를 주인에게 알려야 하는가(설계 DECISION13)
 * @param site 등록 도메인. 판정하지 못했으면 빈 글이다
 * @param step 끝난 단계. 카드가 이어받을 때 보인다
 * @param progress 카드가 이어받을 때 다음 판정에 넘길 진행
 * @param tab 카드가 이어받을 로그인 탭. 없으면 null 이고, 있으면 부르는 쪽이 카드에 넘기거나 닫아야 한다
 * @param siteBlocked 화면을 판단한 모델이 사이트가 로그인을 막았다고 보았는가. 카드가 이어받으면 그 카드에 남긴다
 * @param tries 해 본 방식들의 차례와 결과(설계 「PR9 저장한 방식으로 바로 로그인」). 부르는 쪽이 대화의 알림 줄을 남긴다
 * @param saving 이 시도에서 받은 사이트별 저장 답. 카드가 이어받는다
 */
public record Relogin(
    ReloginOutcome outcome, SavedLoginReason reason, boolean alert, String site, LoginStep step, LoginForm.Progress progress, LoginTab tab,
    boolean siteBlocked, List<ReloginTry> tries, LoginValueAnswers saving) {

    public Relogin {
        saving = saving == null ? new LoginValueAnswers() : saving;
        tries = tries == null ? List.of() : List.copyOf(tries);
    }


    /** 방식을 하나도 해 보지 않은 결과다. */
    public Relogin(ReloginOutcome outcome, SavedLoginReason reason, boolean alert, String site, LoginStep step, LoginForm.Progress progress,
        LoginTab tab) {
        this(outcome, reason, alert, site, step, progress, tab, false, List.of(), null);
    }


    /** 시도하지 않은 결과다. */
    public static Relogin skipped(String site) {
        return new Relogin(ReloginOutcome.SKIPPED, null, false, site, null, null, null);
    }


    /** 막은 결과다. */
    public static Relogin blocked(String site, SavedLoginReason reason, boolean alert) {
        return new Relogin(ReloginOutcome.BLOCKED, reason, alert, site, null, null, null);
    }


    public boolean done() {
        return outcome == ReloginOutcome.DONE;
    }


    /** 남은 로그인 탭을 뺀 결과다. 같은 시도를 기다린 다른 부르는 쪽에 준다. */
    public Relogin withoutTab() {
        return new Relogin(outcome, reason, false, site, step, progress, null, siteBlocked, tries, saving);
    }


    /** 이 시도 하나를 결과 목록에 단 결과다. */
    public Relogin tried(ReloginTry one) {
        List<ReloginTry> all = new ArrayList<>(tries);
        all.add(one);
        return withTries(all);
    }


    /** 해 본 방식들을 바꾼 결과다. */
    public Relogin withTries(List<ReloginTry> all) {
        return new Relogin(outcome, reason, alert, site, step, progress, tab, siteBlocked, all, saving);
    }


    /** 사이트가 로그인을 막았다고 표시한 결과다. */
    public Relogin withSiteBlocked() {
        return new Relogin(outcome, reason, alert, site, step, progress, tab, true, tries, saving);
    }


    /** 이 시도에서 받은 사이트별 저장 답을 단 결과다. */
    public Relogin withSaving(LoginValueAnswers answers) {
        return new Relogin(outcome, reason, alert, site, step, progress, tab, siteBlocked, tries, answers);
    }


    /** 마지막 시도가 다음 방식으로 넘어가는 실패인가. */
    public boolean next() {
        return !tries.isEmpty() && tries.getLast().result() == ReloginTry.Result.NEXT;
    }
}
