package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpEvent;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 누르기 동안 로그인 탭의 브라우저 확인 창을 받아 alert 은 글을 두고 닫고, 답을 고르는 창은 닫지 않고 사람의 화면으로 보는지 본다(docs/features/browser/in-chat-login/design.md
 * 의 「오류 창의 글을 모은다」 2, 설계 DECISION86).
 */
@DisplayName("로그인 탭의 브라우저 확인 창")
class LoginDialogsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final CdpConnection connection = mock(CdpConnection.class);
    private final List<Boolean> opened = new ArrayList<>();


    private static CdpEvent event(String method, String type, String message) {
        return new CdpEvent(method, JSON.valueToTree(Map.of("type", type, "message", message)));
    }


    private static LoginEntry entry() {
        LoginEntry entry = new LoginEntry(7L, Instant.parse("2026-12-12T00:00:00Z"));
        entry.tab = new LoginTab("LOGIN1", "www.coupang.com", () -> {
        });
        return entry;
    }


    private static LoginScreenDigest screen(double origin) {
        return new LoginScreenDigest("https://www.coupang.com/login", "로그인", origin, List.of(new LoginScreenDigest.Text(0, "로그인")), List.of(), List.of());
    }


    @Test
    @DisplayName("alert 은 글을 지금 누르기 차례로 두고 확인으로 닫으며, 그 글은 문서가 바뀌기 전까지 화면 요약 맨 앞에 창 글로 들어간다")
    void alertIsAcceptedAndKept() {
        LoginEntry entry = entry();
        entry.pressed();

        LoginSubmitWatch.dialog(event("Page.javascriptDialogOpening", "alert", "  데이터 요청에 실패 하였습니다  "), entry, connection, opened::add);

        verify(connection).send("Page.handleJavaScriptDialog", Map.of("accept", true));
        assertThat(entry.dialogOpen).isFalse();
        assertThat(entry.dialogText).isEqualTo("데이터 요청에 실패 하였습니다");
        assertThat(entry.dialogPresses).isEqualTo(1);
        assertThat(entry.withDialog(screen(5)).texts().getFirst().dialog()).isTrue();
        assertThat(entry.withDialog(screen(5)).texts().getFirst().text()).isEqualTo("데이터 요청에 실패 하였습니다");
        assertThat(entry.withDialog(screen(9)).texts()).as("문서가 바뀌면 창 글을 버린다").noneMatch(LoginScreenDigest.Text::dialog);
        assertThat(opened).isEmpty();
    }


    @Test
    @DisplayName("alert 글은 500자에서 자르고, 다음 누르기를 받으면 앞 차례의 창 글을 요약에 넣지 않는다")
    void alertTextIsCutAndForgottenOnNextPress() {
        LoginEntry entry = entry();
        entry.pressed();
        LoginSubmitWatch.dialog(event("Page.javascriptDialogOpening", "alert", "가".repeat(600)), entry, connection, opened::add);

        assertThat(entry.dialogText).hasSize(LoginSubmitWatch.MAX_DIALOG);
        entry.pressed();
        assertThat(entry.withDialog(screen(5)).texts()).noneMatch(LoginScreenDigest.Text::dialog);
    }


    @Test
    @DisplayName("confirm 은 닫지 않고 떠 있다고만 적어 운전기 기다림에 알리며, 창이 닫히면 그 표시를 지운다")
    void confirmIsLeftOpen() {
        LoginEntry entry = entry();

        LoginSubmitWatch.dialog(event("Page.javascriptDialogOpening", "confirm", "정말 나갈까요?"), entry, connection, opened::add);

        verify(connection, never()).send(eq("Page.handleJavaScriptDialog"), any());
        assertThat(entry.dialogOpen).isTrue();
        assertThat(entry.dialogText).isNull();
        LoginSubmitWatch.dialog(new CdpEvent("Page.javascriptDialogClosed", JSON.valueToTree(Map.of("result", false))), entry, connection, opened::add);
        assertThat(entry.dialogOpen).isFalse();
        assertThat(opened).containsExactly(true, false);
    }


    @Test
    @DisplayName("서버가 유지 선택을 누르는 동안 뜬 창은 카드 흐름의 창 받기가 적지도 닫지도 않고, 누르기를 마치면 다시 받는다")
    void keepingSkipsCardDialogs() {
        LoginEntry entry = entry();
        entry.pressed();
        entry.keeping = true;

        LoginSubmitWatch.dialog(event("Page.javascriptDialogOpening", "alert", "유지 안내"), entry, connection, opened::add);
        LoginSubmitWatch.dialog(event("Page.javascriptDialogOpening", "confirm", "로그인 상태를 유지할까요?"), entry, connection, opened::add);

        verify(connection, never()).send(eq("Page.handleJavaScriptDialog"), any());
        assertThat(entry.dialogText).isNull();
        assertThat(entry.dialogOpen).isFalse();
        assertThat(opened).isEmpty();
        entry.keeping = false;
        LoginSubmitWatch.dialog(event("Page.javascriptDialogOpening", "confirm", "정말 나갈까요?"), entry, connection, opened::add);
        assertThat(entry.dialogOpen).isTrue();
    }


    @Test
    @DisplayName("닫지 않은 확인 창이 떠 있으면 카드 판단은 요약을 읽지 않고 큰 화면 단추의 UNKNOWN 이다")
    void openDialogMakesCardUnknown() {
        LoginElements elements = mock(LoginElements.class);
        LoginJudging judging = new JudgeDoubles().judging(elements, BrowserLoginsTest.cards(mock(BrowserLoginDriver.class), mock(SavedLogins.class)),
            Clock.systemUTC());
        LoginEntry entry = entry();
        entry.judgeOrigin = 41L;
        entry.dialogOpen = true;

        LoginCardState card = judging.card(entry, "LOGIN1", new LoginCardState("coupang.com", "쿠팡", LoginStep.CREDENTIALS, List.of(), null, "LOGIN1"),
            true);

        assertThat(card.step()).isEqualTo(LoginStep.UNKNOWN);
        assertThat(card.screen()).isEqualTo(LoginCardState.PRIMARY);
        verify(elements, never()).digest(anyLong(), anyString());
    }
}
