package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.shared.error.FailureCause;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;

/** 로그인 탭과 팝업이 모두 닫힌 뒤 잠금을 놓는다. 확인하지 못한 탭은 다음 점검에 다시 닫는다. */
@Slf4j
final class LoginTabCleanup {

    private static final Set<String> ALL_FIELDS = Set.of("username", "password", "code");
    private final Set<LoginEntry> unclosed = ConcurrentHashMap.newKeySet();


    /** 로그인 탭을 닫고 잠금을 놓는다. 닫힌 것을 확인하지 못하면 칸에 값이 남았을 수 있어 잠금을 쥔 채 다음 점검에서 다시 닫는다(설계 「실패와 일관성」). */
    void close(LoginEntry entry, Set<String> clear, BrowserLoginDriver driver, ProviderSteps steps) {
        // 가리기용으로 쥔 저장 아이디는 로그인 탭이 닫힐 때까지만 둔다
        entry.forgetSaved();
        if (entry.tabClosed) {
            return;
        }
        if (entry.watch != null) {
            entry.watch.run();
            entry.watch = null;
            entry.watchKey = null;
        }
        entry.stopDialogs();
        steps.close(entry, clear);
        if (entry.tab == null) {
            return;
        }
        boolean gone = false;
        try {
            gone = driver.close(entry.browserKey, entry.tab.tab(), clear);
        } catch (RuntimeException ex) {
            log.warn("card login tab close failed cause={}", FailureCause.trace(ex));
        }
        // 닫지 못했거나 찾지 못한 간편 로그인 팝업이 남았으면 다음 점검에서 함께 다시 닫는다
        if (gone && (entry.provider == null || (entry.provider.popups.isEmpty() && !entry.provider.lateUnchecked))) {
            entry.tabClosed = true;
            unclosed.remove(entry);
            if (entry.provider != null && entry.provider.account != null) {
                entry.provider.account.release().close();
            }
            entry.tab.release().close();
        } else {
            unclosed.add(entry);
        }
    }


    void retry(BrowserLoginDriver driver, ProviderSteps steps) {
        for (LoginEntry entry : unclosed) {
            if (entry.lock.tryLock()) {
                try {
                    close(entry, ALL_FIELDS, driver, steps);
                } finally {
                    entry.lock.unlock();
                }
            }
        }
    }
}
