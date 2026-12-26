package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 로그인 판단 코드, 화면 요약 식, 판단 지시문, 간편 로그인을 고르고 따라가는 코드에 서비스 이름 목록이 없는지 본다(스펙 DECISION55, REQ28, 설계 DECISION26).
 * 서버는 사이트 이름을 모르는 공통 장치라 화면은 모델 판단으로 읽는다. 주석까지 본다. 카드 제목의 사이트 이름표({@code LoginSites})는 간편 로그인 판정이
 * 아니라 빼고, 승인 화면을 낱말로 알아보던 목록도 다시 생기지 않게 본다. 지어낸 이름(모모, Zeta)을 찾는 길은 {@code web/test/browser/login-screen-script.spec.ts} 가 실제 Chromium 에서 본다.
 */
@DisplayName("로그인 판단 코드의 사이트 규칙")
class LoginJudgeNoSiteRulesTest {

    /** 로그인 화면을 판단하고, 간편 로그인 단추를 고르고 따라가는 코드다. */
    private static final List<String> FILES = List.of(
        "../browser-image/service/login-screen.ts",
        "../browser-image/service/login-form.ts",
        "core/src/main/resources/browser/login-judge.txt",
        "core/src/main/resources/browser/login-ways.txt",
        "core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudge.java",
        "core/src/main/java/com/bifos/assistant/browser/login/domain/JudgeHandover.java",
        "core/src/main/java/com/bifos/assistant/browser/login/domain/LoginWaysAnswer.java",
        "core/src/main/java/com/bifos/assistant/browser/login/domain/JudgeSlot.java",
        "core/src/main/java/com/bifos/assistant/browser/login/domain/AccountItems.java",
        "core/src/main/java/com/bifos/assistant/browser/login/domain/LoginJudgmentReader.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/LoginScreens.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/LoginFill.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/LoginApprovals.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/ProviderRelogin.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/LoginCards.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/ProviderLogins.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/ProviderSteps.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/ProviderStage.java",
        "core/src/main/java/com/bifos/assistant/browser/login/domain/ProviderWatch.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/LoginPages.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntrance.java",
        "core/src/main/java/com/bifos/assistant/browser/login/domain/OAuthRequests.java",
        "core/src/main/java/com/bifos/assistant/mcp/browser/application/LoginScreenGuard.java",
        "core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserLoginNeededTool.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java",
        "core/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java",
        "core/src/main/java/com/bifos/assistant/connector/action/application/BrowserLoginRequester.java");
    /**
     * 간편 로그인을 내주는 흔한 서비스 이름과, 로그인 주소를 작업 지식에 적은 사이트 이름이다. 로그인 주소와 접근 제한 화면은 작업 지식과 모델 판단이 맡는다(설계
     * 「PR10 저장한 로그인 먼저」). 이 테스트만 이 목록을 갖는다.
     */
    private static final List<String> SERVICES = List.of("카카오", "kakao", "네이버", "naver", "구글", "google", "애플", "apple", "페이스북", "facebook",
        "페이코", "payco", "토스", "toss", "깃허브", "github", "라인", "line.me", "microsoft", "x.com", "twitter",
        "쿠팡", "coupang");


    @Test
    @DisplayName("판단 코드와 지시문, 주석에 서비스 이름이 없다")
    void noServiceNames() throws IOException {
        for (String file : FILES) {
            String text = Files.readString(Path.of(file)).toLowerCase(Locale.ROOT);
            assertThat(SERVICES).as(file).noneMatch(text::contains);
        }
    }


    @Test
    @DisplayName("화면 요약 식에 승인 낱말 목록과 단추 글 모양 규칙이 없다")
    void noApprovalWordLists() throws IOException {
        String script = Files.readString(Path.of("../browser-image/service/login-screen.ts"));

        assertThat(script).doesNotContain("APPROVE", "SHAPES", "GENERAL", "RegExp(", "/i.test(");
    }


    @Test
    @DisplayName("제공자 복귀 질문은 원래 사이트의 남은 로그인 단계를 같은 지침으로 판단한다")
    void providerReturnUsesSharedInstructions() throws IOException {
        String prompt = Files.readString(Path.of("core/src/main/resources/browser/login-judge.txt"));
        String providerReturn = prompt.substring(prompt.indexOf("`provider_return` 물음"), prompt.indexOf("`providerReturned` 가 true"));

        assertThat(providerReturn).contains("아래 `providerReturned` 지침과 같은 규칙을 적용한다");
        assertThat(providerReturn).doesNotContain("`stage` 를 `human` 으로 두고");
    }
}
