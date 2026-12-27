package com.bifos.assistant.browser.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserHumanStops;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeBrowserScreens;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.dto.DialogAnswerStatus;
import com.bifos.assistant.browser.application.dto.DialogAnswered;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Answered;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Done;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Refused;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Reply;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Rules;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Unreachable;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.entity.WorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 창의 답을 한 번만 보내고 서비스의 답을 까닭으로 옮기는지 본다. 구매 경계는 {@code McpBrowserDialogAnswersTest} 가 본다. */
class BrowserDialogAnswersTest {
    private static final BrowserKey KEY = new BrowserKey(7L, "work");
    private static final PageDialog CONFIRM = new PageDialog("confirm", "로그아웃 하시겠습니까?", 3L, "T2");
    private static final PageActLog LOG = new PageActLog(new WorkLogContext(7L, null, null, null, null), "browser:mcp:test");

    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final FakeBrowserScreens service = new FakeBrowserScreens(List::of, tab -> null, Map::of, url -> null);
    private final BrowserAgentTabs agentTabs = new BrowserAgentTabs();
    private final BrowserHumanStops stops = mock(BrowserHumanStops.class);
    private final BrowserOwnership owners = mock(BrowserOwnership.class);
    private final WorkLogWriter workLogs = mock(WorkLogWriter.class);
    private final WorkLogResults results = mock(WorkLogResults.class);
    private final BackgroundTasks background = mock(BackgroundTasks.class);
    private final List<WorkLogEntry> logged = new ArrayList<>();
    private final AtomicReference<Runnable> takeOver = new AtomicReference<>();
    private final BrowserDialogAnswers answers = new BrowserDialogAnswers(tabs, service, agentTabs, stops, owners, new BrowserUsage(),
        mock(UserBrowserService.class), workLogs, results, background);


    @BeforeEach
    void setUp() {
        UserBrowser row = mock(UserBrowser.class);
        when(row.id()).thenReturn(11L);
        RunningBrowser browser = new RunningBrowser(row, URI.create("http://browser-host:9000"));
        when(tabs.running(KEY)).thenReturn(Optional.of(browser));
        when(tabs.rules(KEY, browser, null, List.of())).thenReturn(Optional.of(new Rules(List.of(), Set.of("K1"), Set.of())));
        when(tabs.acting(KEY, browser.target())).thenReturn(new BrowserScreenLink.Target("c", browser.cdp(), 40L));
        when(stops.watch(anyLong(), any())).thenAnswer(call -> {
            takeOver.set(call.getArgument(1));
            return (BrowserUsageHandle)() -> {
            };
        });
        when(background.start(any(), any())).thenAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        });
        WorkLog line = mock(WorkLog.class);
        when(line.id()).thenReturn(100L);
        when(workLogs.record(any())).thenAnswer(call -> {
            assertThat(service.dialogAnswers).as("기록이 먼저다").isEmpty();
            logged.add(call.getArgument(0));
            return line;
        });
    }


    @Test
    @DisplayName("기록을 남긴 뒤 창이 뜬 탭을 쥐고 고른 답을 대화 번호와 함께 한 번 보내며, 기록에 창의 글과 넣은 글을 남기지 않는다")
    void sendsOnceWithConversation() {
        service.answering = answer -> {
            assertThat(agentTabs.held(11L, "T2")).isTrue();
            return new Done<>(new Answered("T1", new PageDialog("confirm", ""), null));
        };

        DialogAnswered answered = answers.answer(KEY, "T1", CONFIRM, true, "넣은 글", List.of(), LOG);

        assertThat(answered.status()).isEqualTo(DialogAnswerStatus.ANSWERED);
        assertThat(answered.answered()).isEqualTo(CONFIRM);
        assertThat(service.dialogAnswers).singleElement().satisfies(sent -> {
            assertThat(sent.tabId()).isEqualTo("T1");
            assertThat(sent.dialog()).isEqualTo(3);
            assertThat(sent.accept()).isTrue();
            assertThat(sent.text()).isEqualTo("넣은 글");
        });
        assertThat(service.actedBy).isEqualTo(40L);
        assertThat(service.actRules).singleElement().satisfies(rules -> assertThat(rules.closesAlerts()).isTrue());
        assertThat(agentTabs.held(11L, "T2")).isFalse();
        assertThat(logged.toString()).contains("confirm", "확인").doesNotContain("로그아웃", "넣은 글");
        verify(results).settle(100L, WorkLogResult.DONE);
    }


    @Test
    @DisplayName("보내지 않은 것이 확실한 거절만 까닭으로 옮기고, 답을 잃었거나 다른 실패면 결과를 모른다고 하며 다시 보내지 않는다")
    void mapsReplies() {
        Map<Reply<Answered>, DialogAnswerStatus> replies = new LinkedHashMap<>();
        replies.put(new Unreachable<>(), DialogAnswerStatus.UNKNOWN);
        replies.put(refused("timeout"), DialogAnswerStatus.UNKNOWN);
        replies.put(new Done<>(new Answered("T1", CONFIRM, BrowserScreenLink.UNKNOWN)), DialogAnswerStatus.UNKNOWN);
        replies.put(new Done<>(new Answered("T1", null, BrowserScreenLink.TAKEN)), DialogAnswerStatus.TAKEN);
        replies.put(refused("dialog_changed"), DialogAnswerStatus.CHANGED);
        replies.put(refused("page_changed"), DialogAnswerStatus.CHANGED);
        replies.put(refused("dialog_watched"), DialogAnswerStatus.WATCHED);
        replies.put(refused("blocked_site"), DialogAnswerStatus.NOT_ALLOWED);
        replies.put(refused("owned_site"), DialogAnswerStatus.NOT_ALLOWED);
        replies.put(refused("tab_in_use"), DialogAnswerStatus.NOT_ALLOWED);

        replies.forEach((reply, status) -> {
            service.reset();
            service.answering = answer -> reply;
            DialogAnswered answered = answers.answer(KEY, "T1", CONFIRM, false, null, List.of(), LOG);
            assertThat(answered.status()).as(reply.toString()).isEqualTo(status);
            assertThat(answered.answered()).as(reply.toString()).isEqualTo(status == DialogAnswerStatus.UNKNOWN ? CONFIRM : null);
            assertThat(service.dialogAnswers).hasSize(1);
        });
    }


    @Test
    @DisplayName("브라우저가 꺼졌거나 지킬 창을 모르거나 기록하지 못했거나 사람이 가져갔으면 보내지 않는다")
    void sendsNothingWhenNotReady() {
        when(owners.human(7L)).thenReturn(false, true);
        assertThat(status()).as("보내기 직전에 가져갔다").isEqualTo(DialogAnswerStatus.TAKEN);
        when(owners.human(7L)).thenReturn(true);
        assertThatThrownBy(this::status).isInstanceOf(ApiException.class);
        when(owners.human(7L)).thenReturn(false);
        when(workLogs.record(any())).thenThrow(new IllegalStateException());
        assertThat(status()).isEqualTo(DialogAnswerStatus.NOT_LOGGED);
        when(tabs.rules(any(), any(), any(), any())).thenReturn(Optional.empty());
        assertThat(status()).isEqualTo(DialogAnswerStatus.NOT_ALLOWED);
        when(tabs.running(KEY)).thenReturn(Optional.empty());
        assertThat(status()).isEqualTo(DialogAnswerStatus.BROWSER_STOPPED);
        assertThat(service.dialogAnswers).isEmpty();
    }


    @Test
    @DisplayName("취소에 붙인 글과 500자를 넘는 글, 글 없이 확인한 prompt 는 기록하거나 보내지 않고 거절한다")
    void refusesTextServiceWouldReject() {
        assertThat(answers.answer(KEY, "T1", CONFIRM, false, "글", List.of(), LOG).status()).isEqualTo(DialogAnswerStatus.INVALID_TEXT);
        assertThat(answers.answer(KEY, "T1", CONFIRM, true, "가".repeat(501), List.of(), LOG).status()).isEqualTo(DialogAnswerStatus.INVALID_TEXT);
        PageDialog prompt = new PageDialog("prompt", "이름을 적어 주세요", 3L, "T1");
        assertThat(answers.answer(KEY, "T1", prompt, true, null, List.of(), LOG).status()).as("사이트의 기본값을 보내지 않는다")
            .isEqualTo(DialogAnswerStatus.INVALID_TEXT);
        assertThat(logged).isEmpty();
        assertThat(service.dialogAnswers).isEmpty();
        assertThat(answers.answer(KEY, "T1", CONFIRM, true, "가".repeat(500), List.of(), LOG).status()).isNotEqualTo(DialogAnswerStatus.INVALID_TEXT);
        assertThat(service.dialogAnswers).hasSize(1);
        service.reset();
        service.answering = answer -> new Done<>(new Answered("T1", prompt, null));
        assertThat(answers.answer(KEY, "T1", prompt, false, null, List.of(), LOG).status()).as("취소는 글 없이 된다").isEqualTo(DialogAnswerStatus.ANSWERED);
    }


    @Test
    @DisplayName("보낸 뒤 사람이 가져가면 그 답의 번호로 멈춤을 보낸다")
    void stopsWhenTakenOver() {
        service.answering = answer -> {
            takeOver.get().run();
            return new Done<>(new Answered("T1", null, BrowserScreenLink.TAKEN));
        };

        assertThat(status()).isEqualTo(DialogAnswerStatus.TAKEN);
        assertThat(service.stops).containsExactly(service.dialogAnswers.getFirst().actId());
        verify(results).settle(100L, WorkLogResult.FAILED);
    }


    private DialogAnswerStatus status() {
        return answers.answer(KEY, "T1", CONFIRM, true, null, List.of(), LOG).status();
    }


    private static Reply<Answered> refused(String code) {
        return new Refused<>(code, "", "", "");
    }
}
