package com.bifos.assistant.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.UserBrowserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * 켜진 브라우저를 쓰려는 자리가 버전 맞추기 진입점을 지나는지 본다. 새 호출 자리가 브라우저를 직접 켜 두면 열쇠를 받지 못한 브라우저를 그대로
 * 쓰게 된다(docs/features/browser/browser-service/design.md 의 「버전 맞추기」).
 */
@Tag("architecture")
class BrowserEntryPointPlacementTest {

    @Test
    @DisplayName("브라우저를 켜 두는 ensureRunning 은 UserBrowserService 자신과 진입점 UserBrowserRevival 만 부른다")
    void onlyEntryPointKeepsBrowserRunning() {
        noClasses()
            .that().doNotHaveFullyQualifiedName(UserBrowserService.class.getName())
            .and().doNotHaveFullyQualifiedName(UserBrowserRevival.class.getName())
            .should().callMethod(UserBrowserService.class, "ensureRunning", Long.class)
            .because("켜진 브라우저를 쓰려는 자리는 UserBrowserRevival.ensureUsable 이나 ensureReachable 을 지나야 버전을 맞춘다")
            .check(ArchitectureRulesTest.MAIN);
    }
}
