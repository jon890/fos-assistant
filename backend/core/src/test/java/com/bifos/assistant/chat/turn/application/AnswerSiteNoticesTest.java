package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.infra.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.taskknowledge.application.dto.SiteTerms;
import com.bifos.assistant.usage.execution.application.ModelTraceWriter;
import com.bifos.assistant.user.application.SiteNotices;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 답 끝 안내 줄에서 약관 줄 계산이 유지 줄과 따로 실패하고, 필요할 때만 공용 playbook 을 읽는지 본다. 저장과 트랜잭션은 통합 테스트가 본다. */
class AnswerSiteNoticesTest {

    private static final long USER = 1L;
    private static final long EXECUTION = 10L;
    private static final String COUPANG_TERMS = "쿠팡은 약관으로 AI 접속을 금지해 계정 이용이 제한될 수 있어요";

    private final ModelTraceWriter keptRecords = mock(ModelTraceWriter.class);
    private final SiteNotices notices = mock(SiteNotices.class);
    private final TaskKnowledgeTrail visits = mock(TaskKnowledgeTrail.class);
    private final ServicePlaybooks playbooks = mock(ServicePlaybooks.class);
    private final PurchaseRequests purchases = mock(PurchaseRequests.class);
    private final AnswerSiteNotices answerNotices = new AnswerSiteNotices(keptRecords, notices, visits, playbooks, new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class)), purchases);


    @Test
    @DisplayName("공용 playbook 을 읽다 예외가 나도 이미 기록한 유지 사이트의 줄은 답 끝에 붙는다")
    void keepsKeepLineWhenTermsReadFails() {
        when(keptRecords.keptSites(anyCollection())).thenReturn(List.of("coupang.com"));
        when(notices.addKeep(USER, List.of("coupang.com"))).thenReturn(List.of("coupang.com"));
        when(visits.visitedSites(EXECUTION)).thenReturn(Set.of("coupang"));
        when(playbooks.allTerms(false)).thenThrow(new IllegalStateException("broken playbook"));

        String answer = answerNotices.append(USER, new TurnIntent.Scheduled("예약 작업", null), EXECUTION, "주문을 확인했어요");

        assertThat(answer).isEqualTo("주문을 확인했어요\n\n쿠팡 로그인 상태 유지를 켜 두었어요");
        verify(notices, never()).addTerms(any(), anyCollection());
    }


    @Test
    @DisplayName("답 끝 안내에 붙이는 사이트 이름은 링크 문법이 들어 있어도 글자로만 표시한다")
    void escapesSiteNameInAnswer() {
        var displays = mock(LoginSiteDisplays.class);
        var withExternalName = new AnswerSiteNotices(keptRecords, notices, visits, playbooks, displays, purchases);
        when(keptRecords.keptSites(anyCollection())).thenReturn(List.of("example.com"));
        when(notices.addKeep(USER, List.of("example.com"))).thenReturn(List.of("example.com"));
        when(displays.name(USER, "example.com")).thenReturn("[계정 확인](https://example.org)");

        String answer = withExternalName.append(USER, new TurnIntent.LoginContinuation(null), EXECUTION, "확인했어요");

        assertThat(answer).isEqualTo("확인했어요\n\n\\[계정 확인\\]\\(https://example.org\\) 로그인 상태 유지를 켜 두었어요");
    }


    @Test
    @DisplayName("답 글이 비었고 사람이 없는 실행의 방문도 없으면 공용 playbook 을 읽지 않는다")
    void skipsPlaybookReadWithoutAnswerTextOrVisits() {
        when(keptRecords.keptSites(anyCollection())).thenReturn(List.of());

        String answer = answerNotices.append(USER, new TurnIntent.LoginContinuation(null), EXECUTION, " ");

        assertThat(answer).isEqualTo(" ");
        verify(playbooks, never()).allTerms(false);
        verify(visits, never()).visitedSites(any());
    }


    @Test
    @DisplayName("사람이 없는 실행은 신규 접수 방식으로 저장돼도 공통 약관을 한 번만 읽어 붙인다")
    void readsPlaybooksOnceForShownAndVisitedTerms() {
        when(keptRecords.keptSites(anyCollection())).thenReturn(List.of());
        when(visits.visitedSites(EXECUTION)).thenReturn(Set.of("coupang", "naver"));
        when(purchases.usesChoiceOf(EXECUTION)).thenReturn(true);
        when(playbooks.allTerms(false)).thenReturn(List.of(new SiteTerms("coupang", "coupang.com", COUPANG_TERMS)));
        when(notices.addTerms(eq(USER), eq(List.of("coupang.com")))).thenReturn(List.of("coupang.com"));

        String answer = answerNotices.append(USER, new TurnIntent.Scheduled("예약 작업", null), EXECUTION, "쿠팡 특가예요");

        assertThat(answer).isEqualTo("쿠팡 특가예요\n\n" + COUPANG_TERMS);
        verify(playbooks).allTerms(false);
        verify(playbooks, never()).allTerms(true);
    }
}
