package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.ReceivedLogin;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 모델과 브라우저 대신 카드가 거친 화면과 제출을 지정한다. 저장과 그 뒤 브리핑은 실제 서비스를 쓴다. */
public enum BriefingLoginCard {
    PASSWORD_ONLY,
    STORED,
    STORED_CODE,
    STORED_RESAVED,
    OTHER_TAB,
    APPROVAL,
    CODE,
    CAPTCHA,
    QUESTION,
    CONSENT,
    HUMAN,
    REMOTE,
    UNKNOWN,
    OTHER_ACCOUNT,
    OTHER_PASSWORD,
    OTHER_SITE,
    OLD_RESULT,
    RESAVED,
    CHANGED;


    public void finish(LoginCards cards, Long owner, Instant now, Runnable change) {
        LoginEntry entry = new LoginEntry(BrowserKeys.browser(owner), now);
        entry.card = UUID.randomUUID();
        entry.site = "example.com";
        entry.tab = new LoginTab("T1", "mail.example.com", () -> {
        });
        entry.step = LoginStep.CREDENTIALS;
        entry.screenInput = Optional::empty;
        cards.beginCard(entry);
        String name = this == OTHER_ACCOUNT ? "another-user" : "synthetic-user";
        String password = this == OTHER_PASSWORD ? "another-password" : "synthetic-password";
        if (this == STORED || this == STORED_CODE || this == STORED_RESAVED) {
            entry.savedUsername = name.getBytes(StandardCharsets.UTF_8);
            entry.savedFilledOn(entry.site);
            entry.savedPasswordSent = true;
        } else {
            entry.submittedByCard(ReceivedLogin.of(entry.site, entry.tab.loginHost(), name.getBytes(StandardCharsets.UTF_8),
                password.getBytes(StandardCharsets.UTF_8), now, ReceivedLogin.State.SUBMITTED), now);
        }
        entry.cardPasswordSubmitted();
        switch (this) {
            case APPROVAL, CODE, CAPTCHA, QUESTION, CONSENT, HUMAN -> entry.judgedForBriefing(judgment(JudgeStage.valueOf(name())), true);
            case STORED_CODE -> entry.judgedForBriefing(judgment(JudgeStage.CODE), true);
            case REMOTE -> entry.screenOpened();
            case UNKNOWN -> entry.judgedForBriefing(null, true);
            case RESAVED, STORED_RESAVED, CHANGED -> change.run();
            default -> {
            }
        }
        LoginJudgment done = judgment(JudgeStage.DONE);
        entry.judgedForBriefing(done, this != OLD_RESULT && entry.judgingSubmittedPassword());
        String url = this == OTHER_SITE ? "https://other.example.org/" : "https://mail.example.com/";
        entry.doneScreen = new LoginScreenDigest(url, "", 1, List.of(), List.of(), List.of());
        entry.shown = new JudgeSlot.Result(done, entry.doneScreen, now);
        entry.shownTab = this == OTHER_TAB ? "T2" : entry.tab.tab();
        entry.step = LoginStep.DONE;
        try {
            cards.save(entry);
        } finally {
            entry.wipe();
        }
    }


    private static LoginJudgment judgment(JudgeStage stage) {
        return new LoginJudgment(true, stage, null, null, null, List.of(), null, List.of(), List.of(), null, false,
            List.of(), null, null, null, List.of(), false, null, null, null, null);
    }
}
