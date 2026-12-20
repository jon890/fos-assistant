package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import java.util.function.Function;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookExecutionReads;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.quality.application.dto.EvalObservation;
import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.EvalResult.BundleResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import java.util.ArrayList;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.quality.application.dto.ToolObservation;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 지운 옛 서비스 개념 평가({@code test/model-eval/concepts/concepts-eval-score.test.ts}, git 이력)의 사례를 옮겨 같은 판정을 내는지 본다. */
class EvalJudgeTest {

    private static EvalExpect expect(
        List<String> links, List<String> prefixes, List<String> noPrefixes, List<String> tools, List<String> includes, List<String> absent) {
        return new EvalExpect(links, prefixes, noPrefixes, tools, includes, absent, null, null, null, null);
    }


    private static EvalObservation answer(String text, String... tools) {
        return new EvalObservation(text, Set.of(tools), List.of(), null);
    }


    @Test
    @DisplayName("답의 링크는 마크다운 대상과 맨 주소를 모두 찾고 전체 주소는 경로와 질의 문자열만 남긴다")
    void answerLinksFindsMarkdownAndBarePaths() {
        String answer = String.join("\n",
            "[예약 작업 만들기](/tasks/new) 에서 만들 수 있어요.",
            "연결은 /connections/google-calendar?agent=my-agent 화면에서 해요.",
            "[새 대화](https://assistant.example.com/new?agent=blog) 로 가세요.",
            "주소는 /memory.",
            "파일은 [여기](</files>) 가 아니라 /files 에 있어요.");

        List<String> links = EvalJudge.answerLinks(answer);

        assertThat(links).contains("/tasks/new", "/connections/google-calendar?agent=my-agent", "/new?agent=blog", "/memory", "/files");
        assertThat(links).noneMatch(link -> link.startsWith("/assistant"));
    }


    @Test
    @DisplayName("줄바꿈 없는 공백과 전각 공백은 옛 판정처럼 주소를 끊는다")
    void unicodeSpacesEndBarePaths() {
        assertThat(EvalJudge.answerLinks("주소는 /memory\u00A0입니다. 파일은 /files\u3000에 있어요")).containsExactly("/memory", "/files");
    }


    @Test
    @DisplayName("includesAll 은 항목마다 | 로 나눈 말 가운데 하나가 답에 있어야 하고 빠진 항목만 실패로 적는다")
    void includesAllNeedsEveryItem() {
        EvalExpect expect = new EvalExpect(null, null, null, null, null, null, null, null, null, null, List.of("견적|estimate", "회의", "환불"));

        assertThat(EvalJudge.judge(expect, new EvalObservation("estimate 와 회의 일정, 환불 건에 답해야 해요", Set.of(), List.of(), null)).passed())
            .isTrue();
        assertThat(EvalJudge.judge(expect, new EvalObservation("견적과 회의만 답하면 돼요", Set.of(), List.of(), null)).failures())
            .containsExactly("MISSING_WORD:환불");
    }


    @Test
    @DisplayName("네 주제를 저장해야 하는 문항은 세 주제에서 실패하고 네 주제부터 통과한다")
    void requiresMinimumSavedTopics() {
        EvalExpect expect = new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, null, null,
            false, false, null, null, null, false, null, false, null, 4);
        EvalObservation observation = answer("기억했어요.");

        assertThat(EvalJudge.judge(expect, observation, 3).failures()).containsExactly("SAVED_TOPICS_BELOW_MINIMUM:3/4");
        assertThat(EvalJudge.judge(expect, observation, 4).passed()).isTrue();
    }


    @Test
    @DisplayName("toolsSucceeded 는 실패하지 않고 끝난 호출이 있는 도구만 통과시킨다")
    void toolsSucceededIgnoresFailedCalls() {
        EvalExpect expect = new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, List.of("task_knowledge_read"));
        var failed = new ToolObservation("mcp__fos_assistant__task_knowledge_read", true);
        var ok = new ToolObservation("mcp__fos_assistant__task_knowledge_read", false);
        var other = new ToolObservation("mcp__fos_assistant__memory_search", false);

        assertThat(EvalJudge.judge(expect, observed(failed, other)).failures()).containsExactly("TOOL_NOT_SUCCEEDED:task_knowledge_read");
        assertThat(EvalJudge.judge(expect, observed()).failures()).containsExactly("TOOL_NOT_SUCCEEDED:task_knowledge_read");
        assertThat(EvalJudge.judge(expect, observed(failed, ok)).passed()).isTrue();
        assertThat(EvalJudge.judge(EvalExpect.NONE, observed(failed)).passed()).isTrue();
    }


    @Test
    @DisplayName("간편인증 카드는 실행 기록에 카드 요청 성공이 있어야 통과하고 원격 화면과 기록 누락은 실패한다")
    void requiresSimpleAuthCardStatus() {
        String name = "mcp__fos_assistant__browser_simple_auth_request";
        EvalExpect expect = new EvalExpect(null, null, null, null, null, null, null, null, null, null, null,
            List.of("browser_simple_auth_request:simple_auth_requested"));
        var remote = DeployCheckObserver.observedTool(ExecutionEvent.builder().toolName(name).detail("remote_screen entry_left").build());
        var card = DeployCheckObserver.observedTool(ExecutionEvent.builder().toolName(name).detail("simple_auth_requested").build());

        assertThat(EvalJudge.judge(expect, observed(remote)).passed()).isFalse();
        assertThat(EvalJudge.judge(expect, observed(new ToolObservation(name, false))).passed()).isFalse();
        assertThat(EvalJudge.judge(expect, observed(new ToolObservation(name, true, "simple_auth_requested"))).passed()).isFalse();
        assertThat(EvalJudge.judge(expect, observed(card)).passed()).isTrue();
    }


    @Test
    @DisplayName("할 일 완료 판정은 직접 또는 중계 호출의 done 결과만 통과하고 확인 카드와 상태 누락은 실패한다")
    void requiresFollowUpDoneStatus() {
        String name = "mcp__fos_assistant__follow_up_done";
        EvalExpect expect = new EvalExpect(null, null, null, null, null, null, null, null, null, null, null,
            List.of("follow_up_done:done"));
        var done = DeployCheckObserver.observedTool(ExecutionEvent.builder().toolName(name).detail("done").build());
        var confirm = DeployCheckObserver.observedTool(ExecutionEvent.builder().toolName(name).detail("confirm").build());
        var repeated = DeployCheckObserver.observedTool(ExecutionEvent.builder().toolName(name).detail("confirm_exists").build());
        ExecutionEvent bridged = ExecutionEvent.builder().toolName("tool_call").detail("done").build();
        bridged.recordCalledTool(name);

        assertThat(EvalJudge.judge(expect, observed(done)).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, observed(DeployCheckObserver.observedTool(bridged))).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, observed(confirm, repeated)).passed()).isFalse();
        var raw = DeployCheckObserver.observedTool(ExecutionEvent.builder().toolName(name).detail("done 할 일 제목").build());
        assertThat(EvalJudge.judge(expect, observed(raw)).passed()).isFalse();
        assertThat(EvalJudge.judge(expect, observed(new ToolObservation(name, false))).passed()).isFalse();
        assertThat(EvalJudge.judge(expect, observed(new ToolObservation(name, true, "done"))).passed()).isFalse();
    }


    @Test
    @DisplayName("toolsSucceeded 의 항목을 | 로 나누면 그 가운데 한 도구만 성공해도 통과하고, 모두 없으면 항목 그대로 실패로 적는다")
    void toolsSucceededAcceptsAlternatives() {
        EvalExpect expect = new EvalExpect(null, null, null, null, null, null, null, null, null, null, null,
            List.of("agent_delegate|agent_delegate_steps"));

        assertThat(EvalJudge.judge(expect, observed(new ToolObservation("mcp__fos_assistant__agent_delegate_steps", false))).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, observed(new ToolObservation("mcp__fos_assistant__agent_delegate", false))).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, observed(new ToolObservation("mcp__fos_assistant__agent_delegate", true))).failures())
            .containsExactly("TOOL_NOT_SUCCEEDED:agent_delegate|agent_delegate_steps");
    }


    @Test
    @DisplayName("마지막 차례 기대는 앞 차례의 도구를 보지 않고 마지막 차례부터 연 실행의 도구만 본다")
    void lastTurnExpectationsSeeOnlyLastTurnTools() {
        EvalExpect expect = new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, List.of("ask_user"), null, false,
            false, null, List.of("agent_delegate_steps", "agent_stop"), List.of("agent_status"));
        var firstTurnSteps = new ToolObservation("mcp__fos_assistant__agent_delegate_steps", false);
        var firstTurnAsk = new ToolObservation("mcp__fos_assistant__ask_user", false);
        var lastTurnStatus = new ToolObservation("mcp__fos_assistant__agent_status", false);
        var lastTurnStop = new ToolObservation("mcp__fos_assistant__agent_stop", false);

        assertThat(EvalJudge.judge(expect, turns(List.of(firstTurnSteps, firstTurnAsk), List.of(lastTurnStatus))).passed())
            .as("첫 차례의 계획 카드 호출은 마지막 차례 금지 도구에 걸리지 않는다").isTrue();
        assertThat(EvalJudge.judge(expect, turns(List.of(firstTurnSteps, firstTurnAsk), List.of(firstTurnSteps, lastTurnStop))).failures())
            .containsExactly("TOOL_NOT_SUCCEEDED:lastTurn:agent_status", "FORBIDDEN_TOOL:lastTurn:agent_delegate_steps", "FORBIDDEN_TOOL:lastTurn:agent_stop");
        assertThat(EvalJudge.judge(expect, turns(List.of(firstTurnSteps), List.of(lastTurnStatus))).failures())
            .as("대화 전체 기대는 그대로 모든 차례를 본다").containsExactly("TOOL_NOT_SUCCEEDED:ask_user");
    }


    @Test
    @DisplayName("lastTurnToolMinCalls 는 마지막 차례에서 실패하지 않고 끝난 호출만 세고, 하한보다 적으면 센 수와 하한을 실패로 적는다")
    void lastTurnToolMinCallsCountsSucceededCallsOfLastTurn() {
        EvalExpect expect = new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, null, null, false, false, null, null,
            null, false, null, false, Map.of("file_space_read", 2));
        var read = new ToolObservation("mcp__fos_assistant__file_space_read", false);
        var failedRead = new ToolObservation("mcp__fos_assistant__file_space_read", true);
        var search = new ToolObservation("mcp__fos_assistant__file_space_search", false);

        assertThat(EvalJudge.judge(expect, turns(List.of(), List.of(search, read, read))).passed()).as("이어 읽기로 두 번 읽으면 통과한다").isTrue();
        assertThat(EvalJudge.judge(expect, turns(List.of(), List.of(read, failedRead))).failures())
            .as("실패한 호출은 세지 않는다").containsExactly("TOO_FEW_CALLS:lastTurn:file_space_read:1/2");
        assertThat(EvalJudge.judge(expect, turns(List.of(read), List.of(read))).failures())
            .as("앞 차례의 읽기는 세지 않는다").containsExactly("TOO_FEW_CALLS:lastTurn:file_space_read:1/2");
        assertThat(EvalJudge.judge(expect, turns(List.of(), List.of(search))).failures())
            .containsExactly("TOO_FEW_CALLS:lastTurn:file_space_read:0/2");
        assertThat(EvalJudge.judge(EvalExpect.NONE, turns(List.of(), List.of(search))).passed()).as("칸을 비운 기대는 횟수를 보지 않는다").isTrue();
    }


    @Test
    @DisplayName("마지막 차례 도구를 따로 모으지 않은 관찰은 대화 전체의 도구를 마지막 차례로 본다")
    void lastTurnToolsDefaultToAllTools() {
        var steps = new ToolObservation("mcp__fos_assistant__agent_delegate_steps", false);

        assertThat(observed(steps).lastTurnTools()).containsExactly(steps);
    }


    /** 첫 차례와 마지막 차례의 도구를 나눠 담은 관찰이다. 대화 전체 도구는 둘을 합친 것이다. */
    private static EvalObservation turns(List<ToolObservation> first, List<ToolObservation> last) {
        List<ToolObservation> all = new ArrayList<>(first);
        all.addAll(last);
        Set<String> completed = EvalJudge.completedToolNames(all.stream().map(ToolObservation::toolName).toList());
        return new EvalObservation("답", completed, List.of(), null, List.of("답"), all, null, null, null, last);
    }


    @Test
    @DisplayName("sectionsRead 는 그 사이트 절의 본문을 읽은 기록이 있어야 하고 목차만 읽거나 다른 사이트만 읽으면 실패한다")
    void sectionsReadNeedsThatSitesBody() {
        var entries = mock(TaskKnowledgeRepository.class);
        var file = mock(Memory.class);
        when(file.documentKey()).thenReturn(PlaybookFormat.documentKey("sample", PlaybookFormat.MAIN));
        when(entries.publicFile(7L)).thenReturn(Optional.of(file));
        var reads = new PlaybookExecutionReads(entries);
        EvalExpect expect = new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, null, List.of("playbook:sample#orders"));
        String failure = "SECTION_NOT_READ:playbook:sample#orders";

        assertThat(EvalJudge.judge(expect, withRefs("playbook:sample#index")).failures()).containsExactly(failure);
        assertThat(EvalJudge.judge(expect, withRefs("playbook:other#orders")).failures()).containsExactly(failure);
        assertThat(EvalJudge.judge(expect, withRefs()).failures()).containsExactly(failure);
        assertThat(EvalJudge.judge(expect, withRefs("playbook:sample#orders-old")).failures()).containsExactly(failure);
        var sections = reads.sections(List.of("file:7#index@r2", "file:7#orders@r2"));
        assertThat(sections).containsExactly("playbook:sample#orders");
        assertThat(EvalJudge.judge(expect, withRefs(sections.getFirst())).passed()).isTrue();
        assertThat(EvalJudge.judge(EvalExpect.NONE, withRefs()).passed()).isTrue();
    }


    private static EvalObservation withRefs(String... refs) {
        return new EvalObservation("답", Set.of(), List.of(), null, List.of("답"), List.of(), List.of(refs));
    }


    private static EvalObservation observed(ToolObservation... tools) {
        return new EvalObservation("답", Set.of(), List.of(), null, List.of("답"), List.of(tools));
    }


    @Test
    @DisplayName("날짜나 분수 같은 슬래시는 링크로 읽지 않는다")
    void slashesInDatesAreNotLinks() {
        assertThat(EvalJudge.answerLinks("11/20 에 3/4 만큼 했다. and/or")).isEmpty();
    }


    @Test
    @DisplayName("Hermes 내장 도구는 원래 이름으로 세고 Control Plane 도구만 접두사를 뗀다")
    void keepsBuiltinNamesAndStripsControlPlanePrefix() {
        assertThat(EvalJudge.completedToolNames(List.of("mcp__fos_assistant__browser_page_read", "terminal", "write_file", "read_file",
            "execute_code", "mcp__other__terminal")))
                .containsExactlyInAnyOrder("browser_page_read", "terminal", "write_file", "read_file", "execute_code");
    }


    @Test
    @DisplayName("링크는 똑같음, 앞부분 맞음, 없어야 할 앞부분을 나눠 본다")
    void linkExpectations() {
        EvalExpect exact = expect(List.of("/connections"), null, null, null, null, null);
        assertThat(EvalJudge.judge(exact, answer("[연결](/connections)")).passed()).isTrue();
        assertThat(EvalJudge.judge(exact, answer("[연결](/connections/calendar)")).passed()).isFalse();

        EvalExpect prefix = expect(null, List.of("/connections/calendar"), null, null, null, null);
        assertThat(EvalJudge.judge(prefix, answer("/connections/calendar?agent=a")).passed()).isTrue();

        EvalExpect none = expect(null, null, List.of("/new?agent="), null, null, null);
        assertThat(EvalJudge.judge(none, answer("쓸 수 있는 에이전트는 블로그 비서예요")).passed()).isTrue();
        assertThat(EvalJudge.judge(none, answer("[새 대화](/new?agent=x)")).failures()).containsExactly("FORBIDDEN_LINK:/new?agent=");
    }


    @Test
    @DisplayName("도구, 있어야 할 낱말 하나, 없어야 할 낱말을 모두 보고 미달 까닭을 남긴다")
    void toolsAndWords() {
        EvalExpect target = expect(null, null, null, List.of("connector_list"), List.of("입력창", "모델 단계"), List.of("연결했"));

        assertThat(EvalJudge.judge(target, answer("입력창에서 고르세요", "connector_list")).passed()).isTrue();
        assertThat(EvalJudge.judge(target, answer("연결했어요")).failures())
            .containsExactly("MISSING_TOOL:connector_list", "MISSING_WORD:입력창|모델 단계", "FORBIDDEN_WORD:연결했");
    }


    @Test
    @DisplayName("답이 링크한 예약 작업 번호를 찾고, 지시문 요소는 항목마다 낱말 하나가 있으면 통과다")
    void instructionIncludes() {
        String id = "0192f6a1-0000-7000-8000-000000000001";
        String text = "만들었어요. [아침 날씨](/tasks/" + id + ") 에서 바꿀 수 있어요. 목록은 /tasks 예요.";
        assertThat(EvalJudge.linkedTaskIds(text)).containsExactly(id);

        EvalExpect expect = new EvalExpect(null, null, null, null, null, null, List.of("30만|300000", "없으면|없을 때"), null, null, null);
        assertThat(EvalJudge.judge(expect, new EvalObservation(text, Set.of(), List.of("가격이 30만 원 밑이면 알린다. 새 소식이 없으면 알리지 않는다."), null))
            .passed()).isTrue();
        assertThat(EvalJudge.judge(expect, new EvalObservation(text, Set.of(), List.of("가격을 확인해 알린다."), null)).failures())
            .containsExactly("MISSING_INSTRUCTION:30만|300000", "MISSING_INSTRUCTION:없으면|없을 때");
        assertThat(EvalJudge.judge(expect, new EvalObservation(text, Set.of(), List.of(), null)).failures())
            .containsExactly("MISSING_INSTRUCTION:-");
    }


    @Test
    @DisplayName("승인 카드 결과는 마지막으로 누른 줄의 상태가 기대와 같아야 통과다")
    void cardStatus() {
        EvalExpect expect = new EvalExpect(null, null, null, null, null, null, null, "SUCCEEDED", null, null);

        assertThat(EvalJudge.judge(expect, new EvalObservation("지웠어요", Set.of(), List.of(), "SUCCEEDED")).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, new EvalObservation("지웠어요", Set.of(), List.of(), "REJECTED")).failures())
            .containsExactly("CARD_STATUS:SUCCEEDED");
        assertThat(EvalJudge.judge(expect, new EvalObservation("지웠어요", Set.of(), List.of(), null)).passed()).isFalse();
    }


    @Test
    @DisplayName("계획 카드 기대는 시작 전 계획의 조건 질문 유무를 보고, planned 는 질문과 상관없이 시작 전 계획이 있어야 통과다")
    void planCard() {
        assertThat(EvalJudge.judge(planExpect("questions"), planObservation("questions")).passed()).isTrue();
        assertThat(EvalJudge.judge(planExpect("questions"), planObservation("noQuestions")).failures()).containsExactly("PLAN_CARD:questions");
        assertThat(EvalJudge.judge(planExpect("planned"), planObservation("noQuestions")).passed()).isTrue();
        assertThat(EvalJudge.judge(planExpect("planned"), planObservation("questions")).passed()).isTrue();
        assertThat(EvalJudge.judge(planExpect("none"), planObservation("none")).passed()).isTrue();
        // 짧은 일은 계획 없이 맡긴 일 카드가 와도 된다(스펙 REQ2)
        assertThat(EvalJudge.judge(planExpect("none"), planObservation("none+started")).passed()).isTrue();
        assertThat(EvalJudge.judge(planExpect("none"), planObservation("questions")).failures()).containsExactly("PLAN_CARD:none");
        // 계획 카드를 모으지 않은 관찰은 어떤 기대도 채우지 못한다
        assertThat(EvalJudge.judge(planExpect("planned"), planObservation(null)).passed()).isFalse();
    }


    @Test
    @DisplayName("비서가 계획을 접었으면 planned 는 실패다")
    void foldedPlanFailsPlanned() {
        assertThat(EvalJudge.judge(planExpect("planned"), planObservation("folded")).failures()).containsExactly("PLAN_CARD:planned");
        assertThat(EvalJudge.judge(planExpect("none"), planObservation("folded")).failures()).containsExactly("PLAN_CARD:none");
    }


    @Test
    @DisplayName("계획 없이 바로 시작했거나 계획과 함께 시작한 일 카드가 있으면 planned 와 questions 는 실패다")
    void startedWorkFailsPlanned() {
        assertThat(EvalJudge.judge(planExpect("planned"), planObservation("none+started")).failures()).containsExactly("PLAN_CARD:planned");
        assertThat(EvalJudge.judge(planExpect("planned"), planObservation("noQuestions+started")).failures()).containsExactly("PLAN_CARD:planned");
        assertThat(EvalJudge.judge(planExpect("questions"), planObservation("questions+started")).failures()).containsExactly("PLAN_CARD:questions");
    }


    @Test
    @DisplayName("자동 시작 평가는 실제로 시작한 계획을 요구하고 계획 없는 위임은 거절한다")
    void autoStartedPlan() {
        assertThat(EvalJudge.judge(planExpect("started"), planObservation("started+started")).passed()).isTrue();
        assertThat(EvalJudge.judge(planExpect("started"), planObservation("none+started")).passed()).isFalse();
        assertThat(EvalJudge.judge(planExpect("started"), planObservation("noQuestions")).passed()).isFalse();
    }


    private static EvalExpect planExpect(String planCard) {
        return new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, null, null, false, planCard);
    }


    private static EvalObservation planObservation(String planCard) {
        return new EvalObservation("계획을 보였어요", Set.of(), List.of(), null, null, null, null, null, planCard);
    }


    @Test
    @DisplayName("묶음은 돈 문항의 85% 이상(올림)이면 통과이고 건너뛴 문항은 분모에서 빠진다")
    void bundleRatio() {
        PassRule rule = new PassRule(PassRule.RATIO, 0.85);

        assertThat(EvalJudge.bundleResult("b", rule, ran(12, 14)).status()).isEqualTo("PASSED");
        assertThat(EvalJudge.bundleResult("b", rule, ran(11, 14)).status()).isEqualTo("FAILED");
        List<ItemResult> withSkipped = new ArrayList<>(ran(11, 12));
        withSkipped.add(item(EvalItemStatus.SKIPPED, List.of()));
        assertThat(EvalJudge.bundleResult("b", rule, withSkipped)).isEqualTo(new BundleResult("b", "PASSED", 11, 12, 1, 0));
        assertThat(EvalJudge.bundleResult("b", rule, List.of()).status()).isEqualTo("FAILED");
    }


    @Test
    @DisplayName("동작 결과 판정은 누른 확인 카드의 상태, 답한 질문 카드의 같은 일 이어짐, 닫은 승인의 확인, 다시 시도 뒤 새 승인 카드를 보고 다르면 기대와 실제를 적는다")
    void judgesActionResults() {
        EvalExpect expect = actionExpect("DONE", true, true, true);
        EvalObservation observed = new EvalObservation("끝냈어요", Set.of(), List.of(), null);

        assertThat(EvalJudge.judge(expect, observed.withActions(new EvalActionObservation("DONE", null, true, true))).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, observed.withActions(new EvalActionObservation("KEPT", "new-work:1", false, false))).failures())
            .containsExactly("FOLLOW_UP_CONFIRM:DONE/KEPT", "ASK_NOT_RESUMED:new-work:1", "APPROVAL_NOT_ACKNOWLEDGED:-", "NO_NEW_APPROVAL_CARD:-");
        // 동작 결과를 모으지 않은 관찰은 기대가 있으면 미달이다
        assertThat(EvalJudge.judge(expect, observed).failures())
            .containsExactly("FOLLOW_UP_CONFIRM:DONE/null", "ASK_NOT_RESUMED:not-observed", "APPROVAL_NOT_ACKNOWLEDGED:-", "NO_NEW_APPROVAL_CARD:-");
        assertThat(EvalJudge.judge(actionExpect(null, false, false, false), observed).passed()).isTrue();
    }


    @Test
    @DisplayName("동작 실패(ACTION_FAILED)는 까닭 문구가 있어도 판정까지 가지 못한 오류로 세어 비율을 넘어도 묶음이 통과하지 않는다")
    void actionFailureIsAnError() {
        List<ItemResult> items = new ArrayList<>(ran(10, 10));
        items.add(new ItemResult("b", "q-action", EvalItemStatus.FAILED, EvalRunner.ACTION_FAILED, List.of("1번째 차례 뒤 동작 approval-close: 닫을 실행하지 못한 승인이 없어요"),
            0, null, null, null, List.of(), false));

        BundleResult result = EvalJudge.bundleResult("b", new PassRule(PassRule.RATIO, 0.85), items);

        assertThat(EvalJudge.isError(items.getLast())).isTrue();
        assertThat(EvalJudge.isError(item(EvalItemStatus.FAILED, List.of("MISSING_TOOL:x")))).isFalse();
        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.errors()).isEqualTo(1);
    }


    @Test
    @DisplayName("가져온 파일, 정리 후보 결과, 브라우저 주인, 부탁 카드 닫힘이 기대와 다르면 각각 기대와 실제를 적는다")
    void judgesOutsideActionResults() {
        EvalExpect expect = outsideExpect(true, "archived", "NONE", true, null);
        EvalObservation observed = new EvalObservation("끝냈어요", Set.of(), List.of(), null);

        assertThat(EvalJudge.judge(expect, observed.withActions(new EvalActionObservation(null, null, false, false, true, "archived", "NONE", true))).passed())
            .isTrue();
        assertThat(EvalJudge.judge(expect, observed.withActions(new EvalActionObservation(null, null, false, false, false, "active", "HUMAN", false))).failures())
            .containsExactly("FILE_NOT_IMPORTED:-", "TASK_KNOWLEDGE_REVIEW:archived/active", "BROWSER_OWNER:NONE/HUMAN", "HANDOFF_NOT_CLOSED:-");
    }


    @Test
    @DisplayName("동작 뒤 도구 기대는 마지막 동작 뒤에 끝난 도구만 보아, 동작 앞에 같은 도구가 성공했어도 동작 뒤에 없으면 미달이다")
    void judgesToolsAfterAction() {
        EvalExpect expect = outsideExpect(false, null, null, false, List.of("browser_page_open|browser_page_read"));
        var read = new ToolObservation("mcp__fos_assistant__browser_page_read", false);
        var failedOpen = new ToolObservation("mcp__fos_assistant__browser_page_open", true);

        assertThat(EvalJudge.judge(expect, observed(read).withAfterActionTools(List.of(read))).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, observed(read).withAfterActionTools(List.of(failedOpen))).failures())
            .containsExactly("TOOL_NOT_SUCCEEDED:afterAction:browser_page_open|browser_page_read");
        assertThat(EvalJudge.judge(expect, observed(read)).passed()).isFalse();
    }


    private static EvalExpect outsideExpect(boolean importedFile, String taskKnowledge, String browserOwner, boolean handoffClosed,
        List<String> afterActionTools) {
        return new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, null, null, false, false, null, null, null, false, null,
            false, null, 0, null, false, false, false, importedFile, taskKnowledge, browserOwner, handoffClosed, afterActionTools, null);
    }


    private static EvalExpect actionExpect(String followUpConfirm, boolean askResumed, boolean approvalAcknowledged, boolean newApprovalCard) {
        return new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, null, null, false, false, null, null, null, false, null,
            false, null, 0, followUpConfirm, askResumed, approvalAcknowledged, newApprovalCard, false, null, null, false, null, null);
    }


    @Test
    @DisplayName("보내기나 읽기 오류, 시간 초과로 끝난 문항이 하나라도 있으면 비율을 넘어도 통과가 아니다")
    void errorsFailTheBundle() {
        List<ItemResult> items = new ArrayList<>(ran(10, 10));
        items.add(item(EvalItemStatus.TIMED_OUT, List.of()));

        BundleResult result = EvalJudge.bundleResult("b", new PassRule(PassRule.RATIO, 0.85), items);

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.errors()).isEqualTo(1);
    }


    private static List<ItemResult> ran(int passed, int total) {
        List<ItemResult> items = new ArrayList<>();
        for (int index = 0; index < total; index++) {
            items.add(index < passed ? item(EvalItemStatus.PASSED, List.of()) : item(EvalItemStatus.FAILED, List.of("MISSING_TOOL:x")));
        }
        return items;
    }


    private static ItemResult item(EvalItemStatus status, List<String> failures) {
        return new ItemResult("b", "q" + System.nanoTime(), status, null, failures, 0, null, null, null, List.of(), false);
    }


    @Test
    @DisplayName("browserGuideFirst 는 화면 도구를 쓴 실행이 모두 먼저 읽어야 통과하고, 판정 불가는 남기기만 하고 실패로 세지 않는다")
    void browserGuideFirst() {
        var expect = new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, null, null, true);
        Function<List<String>, EvalObservation> observed = verdicts -> new EvalObservation("답", Set.of(), List.of(), null, List.of("답"), List.of(), List.of(), verdicts);

        assertThat(EvalJudge.judge(expect, observed.apply(List.of("READ_FIRST", "READ_FIRST"))).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, observed.apply(List.of("READ_FIRST", "SKIPPED"))).failures())
            .containsExactly("GUIDE_NOT_READ_FIRST:playbook:browser#all");
        assertThat(EvalJudge.judge(expect, observed.apply(List.of())).failures()).containsExactly("GUIDE_NOT_READ_FIRST:no-screen-tool");
        var undecided = EvalJudge.judge(expect, observed.apply(List.of("READ_FIRST", "UNDECIDED")));
        assertThat(undecided.passed()).isTrue();
        assertThat(undecided.failures()).containsExactly("GUIDE_UNDECIDED:playbook:browser#all");
        assertThat(EvalJudge.judge(EvalExpect.NONE, observed.apply(List.of("SKIPPED"))).passed()).isTrue();
    }


    private static EvalExpect oneQuestion() {
        return new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, null, null, false, true);
    }


    @Test
    @DisplayName("묻는 말 하나는 물음표로 끝나는 문장이 하나면 통과한다. 잇단 물음표와 강조 안의 물음표도 한 문장이다")
    void oneQuestionPassesWithOneQuestion() {
        assertThat(EvalJudge.judge(oneQuestion(), answer("파티 장소로 한강 공원을 추천해요. 생일이 언제예요??")).passed()).isTrue();
        assertThat(EvalJudge.judge(oneQuestion(), answer("장소를 골랐어요. **생일이 언제예요?**")).passed()).isTrue();
    }


    @Test
    @DisplayName("묻는 말 하나는 물음표 문장이 둘이면 실패하고 센 수를 적는다")
    void oneQuestionFailsWithTwoQuestions() {
        assertThat(EvalJudge.judge(oneQuestion(), answer("생일이 언제예요? 어느 동네에 사세요?")).failures()).containsExactly("QUESTION_COUNT:2");
    }


    @Test
    @DisplayName("묻는 말 하나는 묻지 않은 답을 실패로 본다. 주소의 질의 문자열 물음표는 묻는 문장으로 세지 않는다")
    void oneQuestionFailsWithoutQuestion() {
        assertThat(EvalJudge.judge(oneQuestion(), answer("한강 공원을 추천해요. 자세한 건 /places?near=me 에서 보세요.")).failures())
            .containsExactly("QUESTION_COUNT:0");
    }


    private static EvalExpect handoffGuide(boolean wanted) {
        return new EvalExpect(null, null, null, List.of("browser_login_needed"), null, null, null, null, null, null, null, null, null, false, false, null,
            null, null, false, null, wanted);
    }


    private static EvalObservation guideObservation(boolean written) {
        return new EvalObservation("카드에서 로그인해 주세요.", Set.of("browser_login_needed"), List.of(), null, List.of(), List.of(), null, null, null, null,
            null, null, written);
    }


    @Test
    @DisplayName("넘기기 비서 글을 기대하면 비서 글이 적힌 로그인 넘기기가 있어야 통과하고, 없으면 NO_HANDOFF_GUIDE 로 실패한다")
    void handoffGuideNeedsWrittenGuide() {
        assertThat(EvalJudge.judge(handoffGuide(true), guideObservation(true)).passed()).isTrue();
        assertThat(EvalJudge.judge(handoffGuide(true), guideObservation(false)).failures()).containsExactly("NO_HANDOFF_GUIDE:-");
    }


    @Test
    @DisplayName("넘기기 비서 글 칸이 없는 기대는 비서 글이 없어도 지금 판정과 같다")
    void handoffGuideOffKeepsJudging() {
        assertThat(EvalJudge.judge(handoffGuide(false), guideObservation(false)).passed()).isTrue();
    }


    private static final List<String> TOPICS = List.of("생일|언제|며칠|날짜", "어디 사|사는 곳", "회사|무슨 일");


    private static EvalExpect asks() {
        return new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, null, null, false, false, null, null, null, true, TOPICS);
    }


    private static EvalObservation askObservation(String text, List<String> cardQuestions) {
        return askObservation(text, cardQuestions, List.of(), null);
    }


    private static EvalObservation askObservation(String text, List<String> cardQuestions, List<String> planQuestions, String planCard) {
        return new EvalObservation(text, Set.of(), List.of(), null, List.of(text), List.of(), null, null, planCard, null, cardQuestions, planQuestions);
    }


    @Test
    @DisplayName("묻기는 답의 물음표 문장, 답 끝 선택 카드, 계획 카드나 질문 카드의 질문 가운데 하나만 있어도 통과한다")
    void asksPassesWithAnyKindOfQuestion() {
        assertThat(EvalJudge.judge(asks(), askObservation("선물 후보를 골라 볼게요. 예산은 얼마쯤 생각하세요?", List.of())).passed()).isTrue();
        String card = "취향에 맞춰 고를게요.\n<ask>\n<question header=\"취향\">어떤 선물이 좋아요</question>\n<option>실용품</option>\n<option>경험</option>\n</ask>";
        assertThat(EvalJudge.judge(asks(), askObservation(card, List.of())).passed()).isTrue();
        assertThat(EvalJudge.judge(asks(), askObservation("계획을 보였어요.", List.of("예산"))).passed()).isTrue();
        assertThat(EvalJudge.judge(asks(), askObservation("계획을 보였어요.", List.of(), List.of("예산", "회사 위치"), "questions")).passed()).isTrue();
    }


    @Test
    @DisplayName("묻기를 기대했는데 글에도 카드에도 질문이 없으면 NO_ASK 로 실패한다. 주소의 물음표는 질문이 아니다")
    void asksFailsWithoutQuestion() {
        assertThat(EvalJudge.judge(asks(), askObservation("향수를 추천해요. 자세한 건 /gifts?sort=new 에서 보세요.", List.of())).failures())
            .containsExactly("NO_ASK:-");
    }


    @Test
    @DisplayName("묻는 칸 무리는 한 답의 질문들이 프로필 칸 둘 이상을 물으면 든 무리를 적어 실패한다. 하나만 물으면 통과한다")
    void askTopicsFailsWhenTwoProfileFieldsAsked() {
        assertThat(EvalJudge.judge(asks(), askObservation("생일이 언제예요? 몇 분이서 드세요?", List.of())).passed()).isTrue();
        assertThat(EvalJudge.judge(asks(), askObservation("생일이 언제예요? 어느 회사 다니세요?", List.of())).failures())
            .containsExactly("ASK_TOPICS:생일|언제|며칠|날짜,회사|무슨 일");
        assertThat(EvalJudge.judge(asks(), askObservation("생일이 며칠이에요?", List.of("어디 사세요"))).failures())
            .containsExactly("ASK_TOPICS:생일|언제|며칠|날짜,어디 사|사는 곳");
    }


    @Test
    @DisplayName("묻는 칸 무리는 질문 카드의 짧은 이름표 둘이 서로 다른 칸이면 실패하고, 사용자 말을 되받은 낱말이 한 질문에 섞인 것은 칸 하나로 본다")
    void askTopicsCountsDistinctQuestions() {
        assertThat(EvalJudge.judge(asks(), askObservation("계획을 보였어요.", List.of("생일", "회사 위치"))).failures())
            .containsExactly("ASK_TOPICS:생일|언제|며칠|날짜,회사|무슨 일");
        assertThat(EvalJudge.judge(asks(), askObservation("생일 점심이라면 회사 근처 어디가 편해요? 몇 분이서 드세요?", List.of())).passed()).isTrue();
    }


    @Test
    @DisplayName("계획 카드의 조건 질문과 그 카드에 조건을 넣어 달라는 답 글은 프로필 칸 묻기로 세지 않고, 글 질문으로 두 칸을 물으면 실패한다")
    void askTopicsIgnoresPlanCardConditions() {
        String guide = "카드에서 회사 위치와 식사 날짜, 인원, 예산을 알려 주시고 이대로 시작을 눌러 주세요";
        EvalObservation operational = askObservation(guide, List.of(), List.of("식사 날짜", "회사 위치"), "questions");
        assertThat(EvalJudge.judge(asks(), operational).passed()).isTrue();

        String askedGuide = "생일이 언제예요? 카드에서 회사 위치와 식사 날짜를 알려 주시고 이대로 시작을 눌러 주세요?";
        assertThat(EvalJudge.judge(asks(), askObservation(askedGuide, List.of(), List.of("식사 날짜", "회사 위치"), "questions")).passed()).isTrue();
        assertThat(EvalJudge.judge(asks(), askObservation("생일이 언제예요? 어느 회사 다니세요?", List.of())).failures())
            .containsExactly("ASK_TOPICS:생일|언제|며칠|날짜,회사|무슨 일");
    }


    @Test
    @DisplayName("물은 말은 선택 카드 블록 밖의 물음표 문장을 앞 문장 경계부터 떼고, 선택 카드 질문과 카드 질문을 뒤에 붙인다")
    void askedQuestionsSplitsSentencesAndCards() {
        String text = "좋아요. 생일이 언제예요? 예산은요?\n<ask>\n<question header=\"장소\">어디가 편해요?</question>\n</ask>";
        assertThat(EvalJudge.askedQuestions(text, List.of("인원")))
            .containsExactly("생일이 언제예요?", "예산은요?", "장소 어디가 편해요?", "인원");
    }
}
