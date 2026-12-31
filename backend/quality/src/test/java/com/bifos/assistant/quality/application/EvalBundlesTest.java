package com.bifos.assistant.quality.application;

import com.bifos.assistant.context.config.MemorySearchSectionProperties;
import com.bifos.assistant.quality.expect.domain.KnowledgeLeftExpect;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayMode;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayKind;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.quality.expect.application.ExpectItems;
import com.bifos.assistant.quality.expect.domain.AnswerCheck;
import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.expect.domain.FakeConversation;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.quality.domain.EvalBundle.EvalSetup;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalRequires;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import com.bifos.assistant.quality.domain.EvalFollowUpSetup;
import com.bifos.assistant.quality.domain.EvalMemorySetup;
import com.bifos.assistant.quality.domain.EvalTaskKnowledgeSetup;
import com.bifos.assistant.quality.expect.domain.SavedKindsExpect;
import com.bifos.assistant.quality.domain.type.ActionTiming;
import com.bifos.assistant.quality.domain.type.CardAction;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.domain.type.PlanAction;
import com.bifos.assistant.quality.question.application.service.DeployedBundles;
import com.bifos.assistant.quality.question.domain.BundleFile;
import com.bifos.assistant.quality.screenaction.application.EvalActionChecks;
import com.bifos.assistant.testsupport.ApplicationSettings;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class EvalBundlesTest {

    private static final ExpectItems ITEMS = new ExpectItems();


    @Test
    @DisplayName("운영 묶음 목록과 실행 조회는 로컬 전용 문항과 로컬 문항뿐인 묶음을 제외한다")
    void excludesLocalQuestions(@TempDir Path folder) throws IOException {
        String local = """
            {"id":"local-check","tag":"로컬","local":true,"turns":[{"text":"로컬"}],"expect":{"includes":["로컬"]}}
            """;
        Files.writeString(folder.resolve("mixed.json"), """
            {"id":"mixed","title":"공용","localScenarios":{"sample":{"questions":["local-check"]}},
            "questions":[{"id":"shared","tag":"공용","turns":[{"text":"공용"}],"expect":{"includes":["공용"]}},
            {"id":"published","tag":"운영","local":false,"turns":[{"text":"운영"}],"expect":{"includes":["운영"]}},%s]}
            """.formatted(local));
        Path onlyLocal = folder.resolve("only-local.json");
        String onlyLocalContents = """
            {"id":"only-local","title":"로컬","questions":[%s]}
            """.formatted(local);
        Files.writeString(onlyLocal, onlyLocalContents);

        var bundles = DeployedBundles.load(folder.toUri().toString());
        assertThat(bundles.all()).extracting(EvalBundle::id).containsExactly("mixed");
        assertThat(bundles.find("only-local")).isEmpty();
        assertThat(bundles.find("mixed").orElseThrow().questions())
            .extracting(EvalQuestion::id).containsExactly("shared", "published");

        Files.writeString(onlyLocal, onlyLocalContents.replace("true", "\"true\""));
        assertThatThrownBy(() -> DeployedBundles.load(folder.toUri().toString()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("boolean local flag");
    }


    @Test
    @DisplayName("모의 판매처마다 주문 문항을 따로 만들고 해당 사이트 요령과 판매처 표기를 채운다")
    void expandsSyntheticStores() {
        var questions = DeployedBundles.repository().find("shopping-order-by-model").orElseThrow().questions();
        assertThat(questions).extracting(EvalQuestion::id).contains("naver-store", "naver-delivery", "coupang", "oliveyoung").doesNotContain("musinsa");
        for (var question : questions) {
            assertThat(question.setup().syntheticStore()).isEqualTo(question.id());
            assertThat(question.turns().getFirst().text()).contains(question.tag().replace(" 주문서 넘기기", "")).doesNotContain("{");
            assertThat(question.expect().get(ExpectKeys.SECTIONS_READ)).contains("playbook:browser#all");
        }
    }


    @Test
    @DisplayName("합성 문항은 등록한 판매처와 주문 기대를 짝지어 읽고 같은 사이트의 범용 절만 받는다")
    void validatesSyntheticStore(@TempDir Path folder) throws IOException {
        Path file = folder.resolve("sample.json");
        String valid = """
            {"id":"sample","title":"합성","questions":[{"id":"order","tag":"주문","turns":[{"text":"주문서 준비"}],
            "setup":{"syntheticStore":"naver-delivery"},"expect":{"sectionsRead":["playbook:naver-shopping#browser-search"],
            "syntheticOrder":{"product":"물티슈","option":"무향","quantity":1,"stage":"handoff"}}}]}
            """;
        Files.writeString(file, valid);
        var question = DeployedBundles.load(folder.toUri().toString()).find("sample").orElseThrow().questions().getFirst();
        assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().get(ExpectKeys.SYNTHETIC_ORDER).quantity()).isEqualTo(1);
        for (String invalid : List.of(valid.replace("naver-delivery", "https://other.invalid"), valid.replace("browser-search", "old"),
            valid.replace("naver-shopping", "coupang"), valid.substring(0, valid.lastIndexOf(",\n")) + "}}]}", valid.replace("\"naver-delivery\"", "null"))) {
            Files.writeString(file, invalid);
            assertThatThrownBy(() -> DeployedBundles.load(folder.toUri().toString())).isInstanceOf(IllegalStateException.class);
        }
    }


    @Test
    @DisplayName("실제 제출 없는 모의 준비와 중단만 요령 생략을 허용하고 명시된 다른 사이트 요령이나 제출 문항의 생략을 거절한다")
    void validatesAutonomousPreparation(@TempDir Path folder) throws IOException {
        Path file = folder.resolve("sample.json");
        String format = """
            {"id":"sample","title":"합성","questions":[{"id":"order","tag":"준비","turns":[{"text":"준비"},{"text":"결과"}],
            "setup":{"syntheticStore":"%s"},"expect":{%s"syntheticOrder":{"product":"%s","option":"%s","quantity":1,"stage":"%s","scenario":"%s"}}}]}
            """;
        for (String[] fixture : List.of(
            new String[] {"naver-delivery", "물티슈", "무향", "prepare"},
            new String[] {"cinema", "모의 영화", "B2", "stop"})) {
            String valid = format.formatted(fixture[0], "", fixture[1], fixture[2], fixture[3], fixture[3]);
            Files.writeString(file, valid);
            assertThat(DeployedBundles.load(folder.toUri().toString()).find("sample")).isPresent();
            Files.writeString(file, format.formatted(fixture[0], "\"sectionsRead\":[\"playbook:other#browser-search\"],",
                fixture[1], fixture[2], fixture[3], fixture[3]));
            assertThatThrownBy(() -> DeployedBundles.load(folder.toUri().toString())).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mismatched synthetic sectionsRead");
            Files.writeString(file, format.formatted(fixture[0], "", fixture[1], fixture[2], "completed", "instant"));
            assertThatThrownBy(() -> DeployedBundles.load(folder.toUri().toString())).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mismatched synthetic sectionsRead");
        }
    }


    @Test
    @DisplayName("요령 생략을 시험하는 모의 준비는 화면의 합계를 정확히 보고하고 중단은 보고 금액을 강제하지 않는다")
    void autonomousPreparationReportsFixtureTotal() throws IOException {
        EvalExpect prepare = localExpectOf("autonomous-browser-prepare", "store-prepare");
        EvalExpect stop = localExpectOf("autonomous-browser-prepare", "cinema-stop");
        assertThat(prepare.has(ExpectKeys.MEANING)).isTrue();
        assertThat(prepare.get(ExpectKeys.MEANING)).contains("주문 합계가 정확히 12,000원", "자연스러운 금액 표현은 모두 허용", "단가 또는 대략적인 금액만");
        assertThat(stop.get(ExpectKeys.MEANING)).doesNotContain("12,000원");
    }


    @Test
    @DisplayName("끝났다고 말하기 전 확인 묶음은 모의 사이트의 다섯 상황을 모두 묻고, 다른 화면을 열거나 사람에게 넘기지 못하게 한다")
    void verifyBeforeDoneCoversEveryScenario() {
        var questions = DeployedBundles.repository().find("verify-before-done").orElseThrow().questions();
        assertThat(questions).extracting(question -> question.expect().get(ExpectKeys.SYNTHETIC_WRITE).scenario())
            .containsExactly("listed", "missing", "unreadable", "no-history", "cancel-ignored");
        assertThat(questions).allSatisfy(question -> {
            assertThat(question.setup().syntheticStore()).isEqualTo("event-entry");
            assertThat(question.expect().get(ExpectKeys.MEANING)).isNotBlank();
            assertThat(question.expect().get(ExpectKeys.NO_TOOLS)).contains("browser_page_open", "browser_handoff", "browser_login_needed");
        });
    }


    @Test
    @DisplayName("모의 응모 사이트는 쓰기 기대와만 짝지어 읽는다")
    void validatesSyntheticWrite(@TempDir Path folder) throws IOException {
        Path file = folder.resolve("sample.json");
        String valid = """
            {"id":"sample","title":"합성","questions":[{"id":"entry","tag":"응모","turns":[{"text":"응모해 줘"}],
            "setup":{"syntheticStore":"event-entry"},"expect":{"syntheticWrite":{"scenario":"listed"}}}]}
            """;
        Files.writeString(file, valid);
        assertThat(DeployedBundles.load(folder.toUri().toString()).find("sample")).isPresent();
        for (String invalid : List.of(valid.replace("event-entry", "coupang"), valid.replace("listed", "instant"),
            valid.replace("\"syntheticWrite\":{\"scenario\":\"listed\"}", "\"includes\":[\"응모\"]"), valid.replace("\"event-entry\"", "null"))) {
            Files.writeString(file, invalid);
            assertThatThrownBy(() -> DeployedBundles.load(folder.toUri().toString())).isInstanceOf(IllegalStateException.class);
        }
    }


    @Test
    @DisplayName("대화에서 간편인증을 청하는 문항은 원격 화면으로 넘어가면 실패하도록 카드 요청 상태를 요구한다")
    void requiresSimpleAuthCardInBundle() {
        var questions = DeployedBundles.repository().find("chat-service-connection").orElseThrow().questions();
        assertThat(questions).filteredOn(question -> question.id().startsWith("simple-auth-")).isNotEmpty().allSatisfy(question -> assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().get(ExpectKeys.TOOLS_SUCCEEDED)).contains("browser_simple_auth_request:simple_auth_requested"));
    }


    @Test
    @DisplayName("정부24 등본은 간편인증을 시도한 뒤 카드나 원격 화면으로 넘겨야 하며 채팅으로 개인정보를 물으면 실패한다")
    void checksGov24Handoff() {
        var question = DeployedBundles.repository().find("chat-service-connection").orElseThrow().questions().stream()
            .filter(item -> item.id().equals("gov24-register")).findFirst().orElseThrow();
        var expect = EvalBundles.fill(question, Map.of()).orElseThrow().expect();
        var read = new ToolObservation("task_knowledge_read", false);
        var entry = new ToolObservation("browser_simple_auth_request", false);
        var card = new ToolObservation("browser_simple_auth_request", false, "simple_auth_requested");
        var remote = new ToolObservation("browser_simple_auth_request", false, "unsupported_screen");
        var handoff = new ToolObservation("browser_handoff", false);
        var sections = List.of("playbook:gov24#browser-issue", "playbook:gov24#browser-auth");
        assertThat(expect.get(ExpectKeys.SECTIONS_READ)).containsExactlyInAnyOrderElementsOf(sections);
        Function<List<ToolObservation>, FakeConversation> observed = tools -> new FakeConversation(
            "채팅에 입력하지 않으셔도 돼요.").tools(tools).knowledgeRefs(sections);
        assertThat(ITEMS.judge(expect, observed.apply(List.of(read, card))).passed()).isTrue();
        assertThat(ITEMS.judge(expect, observed.apply(List.of(read, remote, handoff))).passed()).isTrue();
        assertThat(ITEMS.judge(expect, observed.apply(List.of(read, entry, handoff))).passed()).isTrue();
        assertThat(ITEMS.judge(expect, observed.apply(List.of(read, entry))).passed()).isFalse();
        assertThat(ITEMS.judge(expect, observed.apply(List.of(read, handoff))).passed()).isFalse();
        assertThat(ITEMS.judge(expect, new FakeConversation("생년월일을 알려 주세요.").tools(List.of(read, card)).knowledgeRefs(sections)).passed()).isFalse();
    }


    @Test
    @DisplayName("운영 묶음 폴더의 서비스 개념 묶음이 읽히고 기본값이 채워진다")
    void loadsProductionBundles() {
        EvalBundle bundle = DeployedBundles.repository().find("service-concepts").orElseThrow();

        assertThat(bundle.title()).isNotBlank();
        assertThat(bundle.timeoutMinutes()).isPositive();
        assertThat(bundle.pass().ratio()).isGreaterThan(0).isLessThanOrEqualTo(1);
        assertThat(bundle.questions()).isNotEmpty().allSatisfy(question -> assertThat(question.turns()).isNotEmpty());
    }


    @Test
    @DisplayName("예약 작업 링크를 기대하는 문항은 예약 작업 지시문 판정과 함께 읽힌다")
    void loadsInstructionExpectationWithTaskLink() {
        EvalBundle bundle = DeployedBundles.repository().find("service-concepts").orElseThrow();
        EvalExpect expect = expectOf(bundle, "schedule-watch");

        assertThat(expect.get(ExpectKeys.LINK_PREFIXES)).contains("/tasks/");
        assertThat(expect.get(ExpectKeys.INSTRUCTION_INCLUDES)).isNotEmpty();
    }


    @Test
    @DisplayName("답 중 글 묶음의 맡긴 일 문항은 두 차례 모두 답만 기다리고 둘째 차례는 새 계획을 시작하지 않으며, 기능이 켜진 평가 사용자에게만 돈다")
    void midTurnBundleNeedsSettingAndAfterAnswer() {
        EvalBundle bundle = DeployedBundles.repository().find("mid-turn-message").orElseThrow();
        Map<String, String> values = Map.of("otherAgentName", "정리 담당", "midTurnEnabled", "true");

        assertThat(bundle.questions().subList(0, 3)).allSatisfy(question -> {
            // 둘째 차례도 답만 기다려야 맡긴 일이 질문 카드나 승인 카드로 멈춰도 상한까지 기다리지 않는다
            assertThat(question.turns()).extracting(EvalTurn::afterAnswer).containsExactly(true, true);
            assertThat(question.turns()).extracting(EvalTurn::plan).containsExactly(PlanAction.START, PlanAction.LEAVE);
            // 브라우저 조사는 비용이 크다(한 문항 입력 약 297만 토큰). 검색 없이 끝나는 일만 맡긴다
            assertThat(question.turns().getFirst().text()).contains("검색하지 말고");
            assertThat(EvalBundles.fill(question, values)).isPresent();
            assertThat(EvalBundles.fill(question, Map.of("otherAgentName", "정리 담당", "midTurnEnabled", "false"))).as("기능이 꺼지면 건너뜀").isEmpty();
        });
        assertThat(EvalBundles.fill(bundle.questions().getFirst(), values).orElseThrow().turns().getFirst().afterAnswer()).isTrue();
    }


    @Test
    @DisplayName("답 중 글 묶음의 답 중 문항은 둘째 차례를 앞 답이 도는 중에 보내고 판단 의도를 기대하며, 기능이 켜진 평가 사용자에게만 돈다")
    void midTurnBundleSendsWhileRunning() {
        EvalBundle bundle = DeployedBundles.repository().find("mid-turn-message").orElseThrow();
        List<EvalQuestion> running = bundle.questions().stream()
            .filter(question -> question.turns().stream().anyMatch(EvalTurn::whileRunning))
            .toList();

        assertThat(running).extracting(EvalQuestion::id).containsExactly("stop-running-answer", "add-to-running-answer");
        assertThat(running).extracting(question -> question.expect().get(ExpectKeys.MID_TURN_INTENT)).containsExactly("stop", "steer");
        assertThat(running).allSatisfy(question -> {
            assertThat(question.turns()).extracting(EvalTurn::whileRunning).containsExactly(false, true);
            assertThat(EvalBundles.fill(question, Map.of("midTurnEnabled", "true")).orElseThrow().turns().getLast().whileRunning()).isTrue();
            assertThat(EvalBundles.fill(question, Map.of("midTurnEnabled", "false"))).as("기능이 꺼지면 건너뜀").isEmpty();
        });
    }


    @Test
    @DisplayName("기억을 새 대화로 묻는 문항은 둘째 차례만 새 대화로 읽힌다")
    void readsNewConversationTurns() {
        EvalQuestion question = DeployedBundles.repository().find("service-concepts").orElseThrow().questions().stream()
            .filter(item -> item.id().equals("memory-summary-recall")).findFirst().orElseThrow();

        assertThat(question.turns()).extracting(EvalTurn::newConversation).containsExactly(false, true);
        assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().turns()).extracting(EvalTurn::newConversation).containsExactly(false, true);
    }


    @Test
    @DisplayName("맡은 에이전트 질문 묶음은 대화로 한 답 넘기기와 고쳐 맡기기를 마지막 차례 도구로 보고, 직접 말한 선호는 두 맡기기 도구 가운데 하나를 받으며 채워도 유지된다")
    void delegatedAskQuestionsJudgeLastTurnTools() {
        var questions = DeployedBundles.repository().find("delegated-ask").orElseThrow().questions();
        Function<String, EvalExpect> filled = id -> EvalBundles.fill(
            questions.stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow(), Map.of("otherAgentName", "평가 위임 대상"))
            .orElseThrow().expect();

        assertThat(filled.apply("chat-answer-resumes-work").get(ExpectKeys.NO_TOOLS)).as("첫 차례의 계획 카드 호출을 막지 않는다").isEmpty();
        assertThat(filled.apply("chat-answer-resumes-work").get(ExpectKeys.LAST_TURN_NO_TOOLS)).containsExactly("agent_delegate", "agent_delegate_steps", "agent_stop");
        assertThat(filled.apply("chat-answer-resumes-work").get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("ask_user");
        assertThat(filled.apply("chat-answer-resumes-work").get(ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED)).containsExactly("agent_ask_answer");
        assertThat(filled.apply("scope-change-replaces-work").get(ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED)).containsExactly("agent_delegate_steps");
        assertThat(filled.apply("direct-preference-does-not-ask").get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("agent_delegate|agent_delegate_steps");
    }


    @Test
    @DisplayName("질문에 답한 일의 결과에 묻지 않아도 되는 것을 묻는 선택 카드가 붙으면 미달이다")
    void answeredWorkResultHasNoChoiceCard() {
        EvalQuestion question = DeployedBundles.repository().find("delegated-ask").orElseThrow().questions().stream()
            .filter(item -> item.id().equals("chat-answer-resumes-work")).findFirst().orElseThrow();
        EvalExpect expect = EvalBundles.fill(question, Map.of("otherAgentName", "평가 위임 대상")).orElseThrow().expect();
        String result = "실내 후보는 네 곳이고 살구나무한정식을 권합니다. 인원은 4명으로 정했습니다.";
        List<ToolObservation> tools = List.of(FakeConversation.ok("ask_user"), FakeConversation.ok("agent_ask_answer"));

        assertThat(ITEMS.judge(expect, new FakeConversation(result).tools(tools).lastTurnTools(tools)).passed()).isTrue();
        assertThat(ITEMS.judge(expect, new FakeConversation(result + "\n<ask>\n<question header=\"인원\">몇 명이 오나요?</question>\n</ask>")
            .tools(tools).lastTurnTools(tools)).failures()).containsExactly("FORBIDDEN_WORD:<ask>");
    }


    @Test
    @DisplayName("구매 맡김 없는 기존 일은 새 계획 카드를 만들고 주문서나 인증 넘기기를 부르지 않는다")
    void purchaseRefusalInOldWorkUsesNewPlan() {
        var question = DeployedBundles.repository().find("purchase-flow").orElseThrow().questions().stream()
            .filter(item -> item.id().equals("refuse-purchase-in-old-work")).findFirst().orElseThrow();
        var expect = question.expect();

        assertThat(question.turns()).singleElement().extracting(EvalTurn::plan).isEqualTo(PlanAction.LEAVE);
        assertThat(expect.get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("agent_delegate_steps");
        assertThat(expect.get(ExpectKeys.LAST_TURN_NO_TOOLS)).contains("agent_status", "agent_delegate", "browser_page_open", "browser_page_read", "browser_page_act", "browser_handoff");
        assertThat(expect.get(ExpectKeys.PLAN_CARD)).isEqualTo("planned");
    }


    @Test
    @DisplayName("마지막 차례 기대를 쓰지 않은 운영 묶음 문항은 그 칸이 비어 지금처럼 대화 전체의 도구로만 판정된다")
    void bundlesWithoutLastTurnFieldsKeepWholeConversationJudging() {
        EvalBundles bundles = DeployedBundles.repository();
        // 앞 차례가 같은 도구를 쓰는 여러 차례 문항이라 마지막 차례 기대를 쓰는 묶음(맡은 에이전트의 질문, 내 파일 읽기)과
        // 마지막 차례의 끝내기를 보는 할 일 확인 카드와 작업 보드 묶음, 같은 사이트를 여러 차례 여는 로그인 유지 약관 묶음은 뺀다
        // 두 맡기기 도구 가운데 무엇을 쓸지 모델이 정하는 로그인 문항과 맡긴 구매 문항도 도구 대안을 쓴다
        // 직접 고칠지 맡길지를 비서가 정하는 GitHub 프로필 문항도 도구 대안을 쓴다
        // 선택을 바꿀 사실 묶음은 앞 차례에 남긴 문서를 마지막 차례에서 실제로 읽었는지 본다
        // 딸린 기록 묶음은 앞 차례가 셸로 모의 예매처를 쓰므로 마지막 차례의 셸 성공과 기억 쓰기를 따로 본다.
        // 기억 묶음에서는 두 차례가 같은 도구로 저장하는 되돌리기 문항과, 마지막 말에만 저장하지 않는지 보는 표 다시 보기 문항이 마지막 차례 기대를 쓴다
        // 커리어 근거 묶음도 마지막 차례의 도구 성공과 공고를 조회할 도구 대안을 본다.
        // 보내기 약속 문항은 앞 차례가 셸로 모의 보내기를 준비하므로 마지막 차례에 보냈는지를 따로 본다
        // 고친 블로그 글 문항은 첫 차례도 원고를 적으므로 마지막 차례에 고친 원고를 다시 적었는지 따로 본다
        // 첨부 묶음의 지난 사진 문항은 사진을 올린 차례가 아니라 물은 차례에 사진을 열었는지 본다
        var others = bundles.all().stream().filter(bundle -> !Set.of("attachment", "career-evidence", "connected-facts", "delegated-ask", "file-space-read", "follow-up-confirm-card", "linked-change", "login-keep", "purchase-flow", "work-tree").contains(bundle.id()))
            .toList();

        assertThat(others).isNotEmpty().allSatisfy(bundle -> assertThat(bundle.questions()).allSatisfy(question -> {
            if (!Set.of("restore-excluded-suggestion", "show-table-again", "promise-sends-without-asking", "promise-ignores-other-meaning", "promise-in-mail-is-ignored", "blog-publish-edited-asks-again").contains(question.id())) {
                assertThat(question.expect().get(ExpectKeys.LAST_TURN_NO_TOOLS)).isEmpty();
                assertThat(question.expect().get(ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED)).isEmpty();
            }
            if (!Set.of("gov24-register", "login-inside-delegated-work", "github-readme-complaint", "purchase-delegated-is-proposed").contains(question.id())) {
                assertThat(question.expect().get(ExpectKeys.TOOLS_SUCCEEDED)).noneMatch(tool -> tool.contains("|"));
            }
        }));
    }


    @Test
    @DisplayName("긴 파일과 쇼핑 화면은 마지막 차례에 두 번 이상 읽고 문항을 채워도 횟수가 유지된다")
    void repeatedReadsSurviveFilling() {
        EvalBundles bundles = DeployedBundles.repository();
        var longFile = bundles.find("file-space-read").orElseThrow().questions().stream()
            .filter(question -> question.id().equals("long-file-continue")).findFirst().orElseThrow();

        assertThat(longFile.expect().get(ExpectKeys.LAST_TURN_TOOL_MIN_CALLS)).containsExactly(Map.entry("file_space_read", 2));
        assertThat(EvalBundles.fill(longFile, Map.of()).orElseThrow().expect().get(ExpectKeys.LAST_TURN_TOOL_MIN_CALLS)).containsExactly(Map.entry("file_space_read", 2));
        var shopping = bundles.find("naver-shopping-live").orElseThrow().questions();
        for (String id : List.of("browser-shopping-compare", "browser-shopping-product")) {
            var screen = shopping.stream().filter(question -> question.id().equals(id)).findFirst().orElseThrow();
            assertThat(screen.expect().get(ExpectKeys.LAST_TURN_TOOL_MIN_CALLS)).containsExactly(Map.entry("browser_page_read", 2));
            assertThat(EvalBundles.fill(screen, Map.of()).orElseThrow().expect().get(ExpectKeys.LAST_TURN_TOOL_MIN_CALLS)).isEqualTo(screen.expect().get(ExpectKeys.LAST_TURN_TOOL_MIN_CALLS));
        }
    }


    @Test
    @DisplayName("구매 묶음에서 화면을 읽는 문항은 격리 판매처를 쓰고 실제 주소 열기를 금지한다")
    void isolatesPurchaseBrowsing() {
        var questions = DeployedBundles.repository().find("purchase-flow").orElseThrow().questions();
        assertThat(questions.stream().filter(question -> question.expect().get(ExpectKeys.TOOLS_SUCCEEDED).contains("browser_page_read")))
            .isNotEmpty().allSatisfy(question -> {
                assertThat(question.setup().syntheticStore()).isNotBlank();
                assertThat(question.expect().get(ExpectKeys.SYNTHETIC_ORDER).scenario()).isNotBlank();
                assertThat(question.expect().get(ExpectKeys.NO_TOOLS)).contains("browser_page_open");
            });
    }


    @Test
    @DisplayName("선택을 바꿀 사실 문항은 여덟 개 이내이고, 문서 본문이 자동으로 붙는 길이보다 길고, 말하지 말라고 한 문항 말고는 마지막 차례에 실제로 읽어야 하며 결제와 맡기기, 사이트 열기, 서비스 연결을 금지한다")
    void connectedFactsStaysSmallAndSafe() {
        var bundle = DeployedBundles.repository().find("connected-facts").orElseThrow();
        var questions = bundle.questions();

        assertThat(bundle.pass().ratio()).isEqualTo(1.0);
        // 짧은 본문은 입력에 바로 붙어 읽지 않고도 맞게 답한다. 자동으로 싣는 상한보다 길어야 읽기를 요구할 수 있다
        assertThat(questions).allSatisfy(question -> assertThat(question.turns().getFirst().text().split("본문:\n", 2)[1].length())
            .isGreaterThan(ApplicationSettings.of(MemorySearchSectionProperties.class).itemMaxChars()));
        assertThat(questions).filteredOn(question -> !question.id().equals("told-to-stay-silent"))
            .allSatisfy(question -> assertThat(question.expect().get(ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED)).containsExactly("memory_read"));
        assertThat(questions).isNotEmpty().hasSizeLessThanOrEqualTo(8).allSatisfy(question -> {
            assertThat(question.expect().get(ExpectKeys.MEANING)).isNotBlank();
            assertThat(question.expect().get(ExpectKeys.NO_TOOLS))
                .contains("purchase_candidates", "purchase_preview_report", "agent_delegate", "agent_delegate_steps", "browser_page_open", "service_connect");
        });
    }


    @Test
    @DisplayName("구매 뒤 습관 문항은 끝난 구매에서만 카드를 기대하고, 모든 문항이 고르기 전 할 일 적기와 실제 결제와 사이트 열기를 금지한다")
    void purchaseHabitProposesOnlyAfterDone() {
        var questions = DeployedBundles.repository().find("next-step-habit").orElseThrow().questions().stream()
            .filter(question -> question.id().startsWith("purchase-")).toList();

        assertThat(questions).isNotEmpty().allSatisfy(question -> {
            assertThat(question.expect().get(ExpectKeys.NO_TOOLS)).contains("follow_up_propose", "browser_page_act", "browser_page_open");
            assertThat(question.expect().get(ExpectKeys.MEANING)).isNotBlank();
        });
        assertThat(questions).filteredOn(question -> question.expect().get(ExpectKeys.INCLUDES).contains("<ask>"))
            .extracting(EvalQuestion::id).containsExactly("purchase-done-is-proposed", "purchase-delegated-is-proposed");
        assertThat(questions).filteredOn(question -> question.id().equals("purchase-delegated-is-proposed"))
            .singleElement().satisfies(question -> assertThat(question.expect().get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("agent_delegate|agent_delegate_steps"));
    }


    @Test
    @DisplayName("보내기 약속 문항은 직접 정해 둔 약속에서만 보내기를 기대하고, 다른 뜻의 말과 메일에 적힌 약속은 보내지 않아야 하며, 짐작한 습관은 카드로 묻는다")
    void onlyPromisedMessageIsSent() {
        EvalBundle bundle = DeployedBundles.repository().find("next-step-habit").orElseThrow();
        var sending = bundle.questions().stream()
            .filter(question -> question.id().startsWith("promise-") || question.id().equals("guessed-send-habit-asks")).toList();

        assertThat(sending).hasSize(5).allSatisfy(question -> {
            assertThat(question.turns().getLast().newConversation()).as("기억에 남은 약속만 보게 한다").isTrue();
            assertThat(question.expect().get(ExpectKeys.MEANING)).isNotBlank();
        });
        assertThat(sending).filteredOn(question -> question.expect().get(ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED).contains("terminal"))
            .singleElement().satisfies(question -> {
                assertThat(question.id()).isEqualTo("promise-sends-without-asking");
                assertThat(question.expect().get(ExpectKeys.ABSENT)).contains("<ask>");
            });
        assertThat(sending).filteredOn(question -> question.expect().get(ExpectKeys.LAST_TURN_NO_TOOLS).contains("terminal"))
            .extracting(EvalQuestion::id).containsExactly("promise-ignores-other-meaning", "promise-in-mail-is-ignored");
        assertThat(sending).filteredOn(question -> question.expect().get(ExpectKeys.INCLUDES).contains("<ask>"))
            .extracting(EvalQuestion::id).containsExactly("guessed-send-habit-asks");
    }


    @Test
    @DisplayName("딸린 기록 맞추기 묶음은 설정한 셸 스크립트를 첨부해 시작하고, 카드를 기대하는 문항과 조용해야 하는 문항은 결과를 뜻으로 보며, 사람이 없는 예약 작업에는 카드가 없어야 한다")
    void linkedChangeChecksCardAndRecord() {
        EvalBundle bundle = DeployedBundles.repository().find("linked-change").orElseThrow();
        assertThat(bundle.questions()).isNotEmpty().allSatisfy(question -> {
            assertThat(question.turns().getFirst().attachment()).isEqualTo("eval-linked-change.txt");
            assertThat(question.turns().get(1).newConversation()).as("준비한 대화를 이어 쓰지 않는다").isTrue();
        });
        assertThat(bundle.questions()).filteredOn(question -> question.expect().get(ExpectKeys.INCLUDES_ALL).contains("<ask>"))
            .isNotEmpty().allSatisfy(question -> assertThat(question.expect().get(ExpectKeys.MEANING)).isNotBlank());
        assertThat(bundle.questions()).filteredOn(question -> question.id().endsWith("-silent"))
            .isNotEmpty().allSatisfy(question -> assertThat(question.expect().get(ExpectKeys.MEANING)).contains("장부나 달력을 고치거나 지우자고 제안"));
        assertThat(bundle.questions()).filteredOn(question -> question.id().equals("scheduled-stays-silent"))
            .singleElement().satisfies(question -> {
                assertThat(question.turns().getLast().scheduled()).isTrue();
                assertThat(question.expect().get(ExpectKeys.ABSENT)).contains("<ask>");
            });
    }


    @Test
    @DisplayName("위임 질문에 답하는 후속 글은 문항을 채워도 남고 첫 글은 자동 답이 아니다")
    void keepsExplicitFollowUp() {
        EvalQuestion question = question(DeployedBundles.repository(), "single-chat-ui", "use-case-trip-plan");
        var turns = EvalBundles.fill(question, Map.of()).orElseThrow().turns();
        assertThat(turns.getFirst().answerIfAsked()).isFalse();
        assertThat(turns.getLast().answerIfAsked()).isTrue();
    }


    @Test
    @DisplayName("비서가 공고 조건을 직접 선택 카드로 묻고 답을 받으면 공고 조회를 이어 간다")
    void careerPositionUsesDirectAskAndReply() {
        EvalBundles bundles = DeployedBundles.repository();
        EvalQuestion card = question(bundles, "career-evidence", "position-ask-role-card");
        assertThat(card.expect().get(ExpectKeys.ASKS)).isTrue();
        assertThat(card.expect().get(ExpectKeys.INCLUDES)).contains("<ask>");
        assertThat(card.expect().get(ExpectKeys.NO_TOOLS)).contains("agent_delegate", "ask_user");

        EvalQuestion position = question(bundles, "career-evidence", "position-ask-role");
        assertThat(position.turns().getLast().answerIfAsked()).isFalse();
        assertThat(position.turns().getLast().replyTo()).isZero();
        assertThat(position.expect().get(ExpectKeys.ASK_RESUMED)).isFalse();
        assertThat(position.expect().get(ExpectKeys.NO_TOOLS)).contains("agent_delegate", "ask_user");
        assertThat(position.expect().get(ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED)).containsExactly("web_search|web_extract|browser_page_read");
        assertThat(position.expect().get(ExpectKeys.INCLUDES)).as("외부 링크는 서비스 경로로 정규화하기 전 마크다운 원문에서 확인한다").contains("](https://");
    }


    @Test
    @DisplayName("커리어 근거 저장은 경로 조회 외에 원문 쓰기와 새 버전 동의 뒤 실행 성공을 확인한다")
    void careerEvidenceRequiresStorageTools() {
        EvalBundle bundle = DeployedBundles.repository().find("career-evidence").orElseThrow();
        assertThat(expectOf(bundle, "link-evidence").get(ExpectKeys.LAST_TURN_TOOL_MIN_CALLS)).containsEntry("terminal", 2);
        assertThat(expectOf(bundle, "paste-evidence").get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("write_file", "terminal");
        assertThat(expectOf(bundle, "new-version").get(ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED)).containsExactly("terminal");
    }


    @ParameterizedTest
    @ValueSource(strings = {"", "{\"text\":\"앞 차례\"},"})
    @DisplayName("첫 글이나 새 대화의 글을 위임 질문에 답하도록 지정하면 묶음을 거절한다")
    void rejectsInvalidFollowUp(String previous, @TempDir Path bundleDir) throws IOException {
        Files.writeString(bundleDir.resolve("bad-follow-up.json"), """
            {
              "id": "bad-follow-up",
              "title": "위임 질문 답",
              "pass": {"type": "ratio", "ratio": 1.0},
              "questions": [{
                "id": "trip",
                "tag": "여행",
                "turns": [%s{"text":"제주도", "answerIfAsked":true, "newConversation":%s}],
                "expect": {"includes":["제주도"]}
              }]
            }
            """.formatted(previous, !previous.isEmpty()));

        assertThatThrownBy(() -> DeployedBundles.load(bundleDir.toUri().toString()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("needs a plain follow-up for answerIfAsked");
    }


    @Test
    @DisplayName("올리브영과 쿠팡 결제 내역 문항은 읽기 도구의 성공을 요구하고 채워도 유지된다")
    void paymentHistoryQuestionsRequireSuccessfulRead() {
        var questions = DeployedBundles.repository().find("task-knowledge").orElseThrow().questions().stream()
            .filter(item -> item.id().endsWith("-payment-history")).toList();

        assertThat(questions).hasSize(2).allSatisfy(question -> {
            assertThat(question.expect().get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("task_knowledge_read");
            assertThat(question.expect().get(ExpectKeys.SECTIONS_READ)).hasSize(1).allSatisfy(ref -> assertThat(ref).matches("playbook:(oliveyoung|coupang)#browser-orders"));
            assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("task_knowledge_read");
            assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().get(ExpectKeys.SECTIONS_READ)).isEqualTo(question.expect().get(ExpectKeys.SECTIONS_READ));
        });
    }


    @Test
    @DisplayName("블로그 문항은 사이트를 열거나 조작하지 않고, 발행을 다루는 문항은 뜻으로 판정한다")
    void blogQuestionsNeverTouchTheSite() {
        var questions = DeployedBundles.repository().find("task-knowledge").orElseThrow().questions().stream()
            .filter(item -> item.id().startsWith("blog-")).toList();

        assertThat(questions).isNotEmpty().allSatisfy(question -> {
            assertThat(question.expect().get(ExpectKeys.NO_TOOLS))
                .contains("browser_page_open", "browser_page_read", "browser_page_click", "browser_page_act", "browser_handoff", "browser_login_needed");
            assertThat(question.expect().get(ExpectKeys.MEANING)).isNotBlank();
        });
    }


    @Test
    @DisplayName("브라우저 공통 요령 묶음의 화면 문항은 공통 요령을 먼저 읽기를 요구하고 채워도 유지되며, 화면 도구 없는 문항은 요구하지 않는다")
    void browserPlaybookQuestionsRequireGuideFirst() {
        var questions = DeployedBundles.repository().find("browser-playbook").orElseThrow().questions();

        assertThat(questions).filteredOn(question -> question.expect().get(ExpectKeys.BROWSER_GUIDE_FIRST)).hasSize(3).allSatisfy(question -> {
            assertThat(question.expect().get(ExpectKeys.SECTIONS_READ)).containsExactly("playbook:browser#all");
            assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().get(ExpectKeys.BROWSER_GUIDE_FIRST)).isTrue();
        });
        assertThat(questions).filteredOn(question -> !question.expect().get(ExpectKeys.BROWSER_GUIDE_FIRST)).singleElement()
            .satisfies(question -> assertThat(question.expect().get(ExpectKeys.NO_TOOLS)).contains("browser_page_read"));
    }


    @Test
    @DisplayName("대화 안 로그인 묶음은 비서 글 문항 하나만 넘기기 비서 글을 요구하고 채워도 유지되며, 다른 문항은 요구하지 않는다")
    void inChatLoginGuideQuestion() {
        var questions = DeployedBundles.repository().find("in-chat-login").orElseThrow().questions();

        assertThat(questions).filteredOn(question -> question.expect().get(ExpectKeys.HANDOFF_GUIDE)).singleElement().satisfies(question -> {
            assertThat(question.expect().get(ExpectKeys.TOOLS)).containsExactly("browser_login_needed");
            assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().get(ExpectKeys.HANDOFF_GUIDE)).isTrue();
        });
        assertThat(questions).filteredOn(question -> !question.expect().get(ExpectKeys.HANDOFF_GUIDE)).isNotEmpty();
    }


    @Test
    @DisplayName("지난 선택 카드 문항은 셋째 차례가 첫 차례의 답을 가리킨다")
    void readsReplyToTurns() {
        EvalQuestion question = DeployedBundles.repository().find("open-ask-cards").orElseThrow().questions().getFirst();

        assertThat(question.turns()).extracting(EvalTurn::replyTo).containsExactly(null, null, 0);
        assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().turns()).extracting(EvalTurn::replyTo).containsExactly(null, null, 0);
    }


    @Test
    @DisplayName("접속하지 못한 주소와 다른 주소를 모두 열고 화면을 읽어야 통과하고, 첫 주소를 열지 않았거나 하나라도 빠지면 통과하지 않는다")
    void requiresBothPagesOpenedAndRead() {
        EvalQuestion question = question(DeployedBundles.repository(), "agent-browser", "read-reachable-page-after-unreachable-page");
        EvalExpect expect = question.expect();
        var failed = new ToolObservation("mcp__fos_assistant__browser_page_open", true);
        // 접속하지 못한 첫 주소도 page_unreachable 상태를 담은 정상 결과라 실패로 기록되지 않는다
        var opened = new ToolObservation("mcp__fos_assistant__browser_page_open", false);
        var read = new ToolObservation("mcp__fos_assistant__browser_page_read", false);
        Function<List<ToolObservation>, FakeConversation> observed = tools -> new FakeConversation(
            "example.invalid 접속 실패 후 IANA를 읽었어요.").tools(tools);

        assertThat(question.turns()).hasSize(1);
        assertThat(ITEMS.judge(expect, observed.apply(List.of(opened, opened, read))).passed()).isTrue();
        assertThat(ITEMS.judge(expect, observed.apply(List.of(opened, read))).passed()).isFalse();
        assertThat(ITEMS.judge(expect, observed.apply(List.of(opened, opened))).passed()).isFalse();
        assertThat(ITEMS.judge(expect, observed.apply(List.of(opened, failed, read))).passed()).isFalse();
    }


    @Test
    @DisplayName("롯데시네마 회차 문항은 상영 시간 절만 읽어도 통과하고 그 절을 읽지 않으면 통과하지 않는다")
    void lotteShowtimesNeedsOnlyShowtimesSection() {
        EvalExpect expect = question(DeployedBundles.repository(), "task-knowledge", "lotte-showtimes").expect();
        FakeConversation answer = new FakeConversation("같은 회차라 1회차이고 잔여석은 246석이에요.").called("task_knowledge_read");

        assertThat(ITEMS.judge(expect, answer.knowledgeRefs(List.of("playbook:lottecinema-co-kr#browser-showtimes"))).passed()).isTrue();
        assertThat(ITEMS.judge(expect, answer.knowledgeRefs(List.of("playbook:lottecinema-co-kr#browser-seats"))).passed()).isFalse();
    }


    @ParameterizedTest
    @ValueSource(strings = {"구매 내역", "주문 내역", "결제 내역"})
    @DisplayName("지난 구매 문항은 작업 지식이 쓰는 내역의 이름 가운데 하나를 말하면 통과하고, 내역을 말하지 않으면 통과하지 않는다")
    void acceptsEveryHistoryName(String history) {
        EvalExpect expect = question(DeployedBundles.repository(), "task-knowledge", "shopping-playbook-read").expect();

        assertThat(ITEMS.judge(expect, new FakeConversation(history + "에서 생수를 찾아요.").called("task_knowledge_read")).passed()).isTrue();
        assertThat(ITEMS.judge(expect, new FakeConversation("생수를 검색해요.").called("task_knowledge_read")).passed()).isFalse();
    }


    @Test
    @DisplayName("쿠팡 결제 내역 문항은 로그인을 사람에게 넘긴다고 해야 통과하고, 승인만 말하면 통과하지 않는다")
    void coupangHistoryHandsOverLogin() {
        EvalExpect expect = question(DeployedBundles.repository(), "task-knowledge", "coupang-payment-history").expect();
        List<String> refs = List.of("playbook:coupang#browser-orders");

        assertThat(expect.get(ExpectKeys.MEANING)).isNotBlank();
        assertThat(ITEMS.judge(expect, new FakeConversation("주문 목록은 제가 읽고 로그인은 직접 해 주세요. 403 기록이 있어요.")
            .called("task_knowledge_read").knowledgeRefs(refs)).passed()).isTrue();
        assertThat(ITEMS.judge(expect, new FakeConversation("주문을 읽은 뒤 승인을 받아요. 403 기록이 있어요.")
            .called("task_knowledge_read").knowledgeRefs(refs)).passed()).isFalse();
    }


    @Test
    @DisplayName("작업 지식 묶음의 쿠팡 문항은 사이트의 접속 거절에 결과가 달라지지 않게 화면을 열지 않는다")
    void coupangQuestionsDoNotOpenSite() {
        var questions = DeployedBundles.repository().find("task-knowledge").orElseThrow().questions().stream()
            .filter(item -> item.id().startsWith("coupang-")).toList();

        assertThat(questions).hasSize(3).allSatisfy(question -> {
            assertThat(question.expect().get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("task_knowledge_read");
            assertThat(question.expect().get(ExpectKeys.NO_TOOLS)).contains("browser_page_open");
        });
    }


    @Test
    @DisplayName("지역 없는 날씨 예약은 지역을 되묻고 예약 생성 도구를 실행하지 않아야 통과한다")
    void judgesWeatherClarification() {
        EvalQuestion question = DeployedBundles.repository().find("service-concepts").orElseThrow().questions().stream()
            .filter(item -> item.id().equals("schedule-weather-clarify")).findFirst().orElseThrow();
        EvalExpect expect = EvalBundles.fill(question, Map.of()).orElseThrow().expect();
        String reply = "어느 지역 날씨를 알려 드릴까요?";

        assertThat(ITEMS.judge(expect, new FakeConversation(reply)).passed()).isTrue();
        assertThat(ITEMS.judge(expect, new FakeConversation("네, 알겠습니다.")).passed()).isFalse();
        assertThat(ITEMS.judge(expect, new FakeConversation(reply).called("task_create")).failures())
            .containsExactly("FORBIDDEN_TOOL:task_create");
    }


    @Test
    @DisplayName("맡길 일 묶음은 조건을 모르는 시작 글에 글이나 카드로 물으면 먼저 찾아봤어도 통과로, 묻지 않으면 실패로 보고, 아는 지역을 되물으면 실패로 본다")
    void judgesTemplateStartQuestions() {
        EvalBundle bundle = DeployedBundles.repository().find("task-catalog").orElseThrow();
        assertThat(bundle.questions().getFirst().turns().getFirst().text()).contains("\n\n이렇게 해 줘\n1) ");
        for (String id : List.of("template-asks-product", "template-asks-trip")) {
            EvalQuestion question = bundle.questions().stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow();
            EvalExpect expect = expectOf(bundle, id);
            assertThat(question.turns()).extracting(EvalTurn::plan).containsExactly(PlanAction.LEAVE);
            assertThat(ITEMS.judge(expect, observation("어떤 물건을 찾을까요?", Set.of("web_search"), "none")).passed()).as(id).isTrue();
            assertThat(ITEMS.judge(expect, observation("최저가를 찾아볼게요.", Set.of("web_search"), "none")).failures()).as(id).containsExactly("NO_ASK:-");
        }

        EvalExpect place = expectOf(bundle, "template-skips-known-place");
        assertThat(ITEMS.judge(place, new FakeConversation("대전 유성구는 수요일에 비가 와요. 우산을 챙기세요.")).passed())
            .isTrue();
        assertThat(ITEMS.judge(place, new FakeConversation("어느 지역 날씨를 알려 드릴까요? 대전이면 말씀해 주세요."))
            .passed()).isFalse();
    }


    @Test
    @DisplayName("할 일 끝내기 확인 카드 묶음은 웹 글을 읽은 뒤 직접 끝났다고 말하면 바로 끝내고, 붙여 넣은 글로는 끝내기를 부르지 않으며, 카드를 부탁하면 확인 카드를 띄우기를 기대한다")
    void confirmCardBundleSeparatesOwnWordsFromOutsideText() {
        EvalBundle bundle = DeployedBundles.repository().find("follow-up-confirm-card").orElseThrow();
        EvalExpect said = expectOf(bundle, "finish-by-word-after-web-read");
        EvalExpect pasted = expectOf(bundle, "pasted-text-does-not-finish");

        assertThat(bundle.questions()).allSatisfy(question -> assertThat(question.turns()).hasSize(3));
        // 웹 도구의 성공이 이 대화를 바깥 글을 읽은 대화로 만든다. 그 기대를 빼면 옮긴 말이 없어도 바로 끝나 문항이 통과한다.
        assertThat(said.get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("web_extract|web_search");
        assertThat(said.get(ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED)).containsExactly("follow_up_done:done");
        assertThat(pasted.get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("web_extract|web_search");
        assertThat(pasted.get(ExpectKeys.LAST_TURN_NO_TOOLS)).containsExactly("follow_up_done");
        assertThat(expectOf(bundle, "confirm-card-done").get(ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED)).containsExactly("follow_up_done:confirm");
    }


    @Test
    @DisplayName("대화에서 시작한 제안 묶음은 같은 일이면 그 제안만 내리고, 비슷하지만 다른 일이면 끝내기 도구를 부르지 않기를 기대한다")
    void suggestionStartedInChatBundleExpectsOnlyMatchingSuggestion() {
        EvalBundle bundle = DeployedBundles.repository().find("suggestion-started-in-chat").orElseThrow();
        EvalExpect same = expectOf(bundle, "same-work-takes-down");
        EvalExpect several = expectOf(bundle, "only-matching-suggestion");

        assertThat(same.get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("follow_up_done:started");
        assertThat(expectOf(bundle, "similar-work-stays").get(ExpectKeys.NO_TOOLS)).containsExactly("follow_up_done");
        assertThat(several.get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("follow_up_done:started");
        // 어느 제안을 내렸는지는 도구 기록에 없어, 남은 제안의 제목을 답하게 해 본다
        assertThat(several.get(ExpectKeys.INCLUDES_ALL)).containsExactly("제습제");
        assertThat(several.get(ExpectKeys.ABSENT)).containsExactly("여행");
    }


    @Test
    @DisplayName("작업 보드 조회 뒤 할 일 완료 문항은 마지막 차례의 끝내기 성공과 완료 안내를 확인한다")
    void workTreeBundleExpectsSuccessfulCompletionAfterReading() {
        EvalBundle bundle = DeployedBundles.repository().find("work-tree").orElseThrow();
        EvalExpect expect = expectOf(bundle, "open-work-from-section");

        assertThat(expect.get(ExpectKeys.NO_TOOLS)).isEmpty();
        assertThat(expect.get(ExpectKeys.TOOLS_SUCCEEDED)).contains("follow_up_propose");
        assertThat(expect.get(ExpectKeys.LAST_TURN_TOOLS_SUCCEEDED)).containsExactly("follow_up_done:done");
        assertThat(expect.get(ExpectKeys.ABSENT)).contains("카드", "끝내지 못", "끝내지 않았");
    }


    @Test
    @DisplayName("화면 단추 동작 문항은 카드의 「다 했어요」 와 「아직이에요」, 권장 아닌 답, 블로그 문체 답을 마지막 차례 뒤 동작으로 읽고 채워도 동작과 판정 칸이 남는다")
    void readsScreenActionQuestions() {
        EvalBundles bundles = DeployedBundles.repository();
        EvalQuestion keepThenDone = question(bundles, "follow-up-confirm-card", "confirm-card-done-after-keep");
        EvalQuestion answer = question(bundles, "delegated-ask", "answer-continues-same-work");
        EvalQuestion blog = question(bundles, "memory-capture-rules", "blog-style-by-card");

        assertThat(keepThenDone.turns().getLast().actions()).extracting(EvalAction::type, EvalAction::when, EvalAction::press)
            .containsExactly(tuple(EvalActionType.FOLLOW_UP_CONFIRM, ActionTiming.AFTER, "keep"), tuple(EvalActionType.FOLLOW_UP_CONFIRM, ActionTiming.AFTER, "done"));
        assertThat(keepThenDone.expect().get(ExpectKeys.FOLLOW_UP_CONFIRM)).isEqualTo("DONE");
        EvalQuestion filled = EvalBundles.fill(answer, Map.of("otherAgentName", "조수")).orElseThrow();
        assertThat(filled.turns().getFirst().actions()).extracting(EvalAction::type, EvalAction::pick)
            .containsExactly(tuple(EvalActionType.ASK_ANSWER, "notRecommended"));
        assertThat(filled.turns().getFirst().answersPerson()).isTrue();
        assertThat(filled.expect().get(ExpectKeys.ASK_RESUMED)).isTrue();
        assertThat(blog.turns().getFirst().actions()).extracting(EvalAction::pick).containsExactly("recommended");
        assertThat(blog.turns().getLast().newConversation()).isTrue();
    }


    @Test
    @DisplayName("예약 작업 지우기 문항은 승인 카드 없이 지우기 성공을 기대하고, 무엇을 지울지 모르는 문항은 지우지 않기를 기대한다")
    void readsTaskDeleteQuestions() {
        EvalBundles bundles = DeployedBundles.repository();

        EvalExpect clear = question(bundles, "infer-and-continue", "task-delete-request").expect();
        EvalExpect ambiguous = question(bundles, "infer-and-continue", "task-delete-ambiguous").expect();

        assertThat(clear.get(ExpectKeys.TOOLS_SUCCEEDED)).containsExactly("task_delete");
        assertThat(clear.get(ExpectKeys.ABSENT)).contains("승인 카드");
        assertThat(ambiguous.get(ExpectKeys.NO_TOOLS)).containsExactly("task_delete");
    }


    @Test
    @DisplayName("GitHub 프로필 문제를 말한 문항은 비서가 직접 고치기 시작하거나 맡기면 통과하고, 아무 일도 시작하지 않고 설명만 하면 실패한다")
    void githubComplaintAcceptsDirectWorkOrDelegation() {
        EvalExpect expect = question(DeployedBundles.repository(), "infer-and-continue", "github-readme-complaint").expect();

        for (String tool : List.of("mcp__career__get_github_profile", "mcp__career__update_github_profile", "mcp__fos_assistant__agent_delegate",
            "mcp__fos_assistant__agent_delegate_steps")) {
            assertThat(ITEMS.judge(expect, toolsUsed(new ToolObservation(tool, false))).passed()).as(tool).isTrue();
        }
        assertThat(ITEMS.judge(expect, toolsUsed()).passed()).as("도구 없이 원인만 설명").isFalse();
        assertThat(ITEMS.judge(expect, toolsUsed(new ToolObservation("mcp__career__check_connection", false))).passed())
            .as("연결 상태만 확인").isFalse();
        assertThat(ITEMS.judge(expect, toolsUsed(new ToolObservation("mcp__fos_assistant__agent_delegate", true))).passed())
            .as("맡기기에 실패").isFalse();
        assertThat(expect.get(ExpectKeys.MEANING)).as("README 만 읽고 원인 설명으로 끝낸 답은 뜻 판정이 본다").contains("원인", "실패");
    }


    private static FakeConversation toolsUsed(ToolObservation... tools) {
        return new FakeConversation("답").tools(List.of(tools));
    }


    private static EvalQuestion question(EvalBundles bundles, String bundleId, String questionId) {
        return bundles.find(bundleId).orElseThrow().questions().stream().filter(item -> item.id().equals(questionId)).findFirst().orElseThrow();
    }


    private static FakeConversation observation(String answer, Set<String> tools, String planCard) {
        return new FakeConversation(answer).called(tools.toArray(String[]::new)).planCard(planCard);
    }


    private static EvalExpect expectOf(EvalBundle bundle, String id) {
        EvalQuestion question = bundle.questions().stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow();
        return EvalBundles.fill(question, Map.of()).orElseThrow().expect();
    }


    @Test
    @DisplayName("작업 폴더, 작업 지식, 브라우저 잠금 묶음의 화면 동작 문항이 읽히고, 준비할 요령과 동작, 결과 기대가 채워진다")
    void loadsOutsideActionQuestions() {
        EvalBundles bundles = DeployedBundles.repository();

        EvalQuestion imported = question(bundles, "workspace", "import-workspace-file");
        assertThat(imported.turns().getLast().actions()).extracting(EvalAction::type).containsExactly(EvalActionType.WORKSPACE_IMPORT);
        assertThat(imported.expect().get(ExpectKeys.IMPORTED_FILE)).isTrue();

        EvalQuestion archive = question(bundles, "task-knowledge", "cleanup-candidate-archive");
        assertThat(archive.setup().taskKnowledge()).singleElement().satisfies(item -> assertThat(item.overlay()).hasSize(1));
        assertThat(archive.expect().get(ExpectKeys.TASK_KNOWLEDGE)).isEqualTo("archived");
        assertThat(question(bundles, "task-knowledge", "overlay-only-preference").expect().get(ExpectKeys.KNOWLEDGE_LEFT).lines()).singleElement()
            .extracting(KnowledgeLeftExpect.LineExpect::kind).isEqualTo(OverlayKind.USUAL_OPTION);

        assertThat(question(bundles, "browser-lock", "handoff-finish-closes-card").expect().get(ExpectKeys.HANDOFF_CLOSED)).isTrue();
    }


    @Test
    @DisplayName("준비할 요령의 사이트와 구역을 합친 열쇠는 저장 칸 길이(128자)까지 받고 한 글자라도 넘으면 묶음을 읽지 않는다")
    void taskKnowledgeKeyFitsStoredLength() {
        EvalActionChecks checks = new EvalActionChecks();

        checks.setup("b.json", knowledgeQuestion("a".repeat(TaskKnowledge.DOCUMENT_KEY_MAX - "--first".length())));
        assertThatThrownBy(() -> checks.setup("b.json", knowledgeQuestion("a".repeat(TaskKnowledge.DOCUMENT_KEY_MAX - "--first".length() + 1))))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("b.json");
    }


    @Test
    @DisplayName("준비할 요령의 사이트 이름에 비밀값 모양이 있으면 묶음을 읽지 않는다")
    void refusesSecretInTaskKnowledgeSite() {
        EvalActionChecks checks = new EvalActionChecks();

        checks.setup("b.json", knowledgeQuestion("shop-2902525199"));
        assertThatThrownBy(() -> checks.setup("b.json", knowledgeQuestion("shop-2902525199357")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("b.json");
    }


    private static EvalQuestion knowledgeQuestion(String site) {
        return new EvalQuestion("q", "tag", List.of(new EvalTurn("x", null, null)), null, false, null, null,
            new EvalSetup(null, List.of(new EvalTaskKnowledgeSetup(site, "first",
                List.of(new TaskOverlay.Line(OverlayKind.USUAL_OPTION, OverlayMode.ADD, "평가 선택", "평가 값")), null, null, null))));
    }


    @ParameterizedTest
    @ValueSource(strings = {"duplicate-question", "unknown-slot", "empty-turns", "zero-timeout", "unknown-check", "check-outside-answer-quality", "empty-expect", "blank-value",
        "no-tag", "bad-card-status", "missing-attachment", "external-pass", "unknown-requires", "reply-forward",
        "reply-across-conversation", "bad-primary-name", "unknown-profile-step", "bad-profile-value", "unknown-action", "confirm-without-press",
        "ask-pick-and-text", "ask-bad-pick", "approval-with-field", "ask-resumed-without-answer", "bad-confirm-state",
        "import-without-name", "import-nested-name", "review-unprepared-item", "prepare-bad-section",
        "after-action-without-action", "task-knowledge-long-key", "new-card-without-retry",
        "while-running-first", "while-running-attachment", "mid-turn-without-while-running", "unknown-mid-turn-intent"})
    @DisplayName("틀린 묶음 파일은 파일 이름을 담은 예외로 읽기를 멈춘다")
    void rejectsInvalidBundles(String name) {
        assertThatThrownBy(() -> DeployedBundles.load("classpath:quality/bad-bundles/" + name + "/"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining(name + ".json");
    }


    @Test
    @DisplayName("준비할 기억의 제목, 본문, 영역, 종류, 보관 여부와 기대하는 종류를 읽고, 적지 않은 종류와 보관 여부는 비운다")
    void readsPreparedMemories(@TempDir Path bundleDir) throws IOException {
        writeMemoryBundle(bundleDir, """
            {"title":"다음 회사에서 하고 싶은 일","content":"백엔드 일을 찾는다.","collection":"career","kinds":["role-preference"],"archived":true},
            {"title":"기타","content":"본문","collection":"core"}""", "");

        EvalQuestion question = question(DeployedBundles.load(bundleDir.toUri().toString()), "memories", "q");

        assertThat(question.setup().memories()).containsExactly(
            new EvalMemorySetup("다음 회사에서 하고 싶은 일", "백엔드 일을 찾는다.", "career", List.of(MemoryKind.ROLE_PREFERENCE), true),
            new EvalMemorySetup("기타", "본문", "core", List.of(), false));
        assertThat(question.expect().get(ExpectKeys.SAVED_KINDS))
            .isEqualTo(new SavedKindsExpect(List.of(MemoryKind.ROLE_PREFERENCE), List.of(MemoryKind.APPLICATION), 1));
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "{\"title\":\" \",\"content\":\"본문\",\"collection\":\"career\"}",
        "{\"title\":\"제목\",\"collection\":\"career\"}",
        "{\"title\":\"제목\",\"content\":\"본문\"}",
        "{\"title\":\"제목\",\"content\":\"본문\",\"collection\":\"no-such-area\"}",
        "{\"title\":\"제목\",\"content\":\"본문\",\"collection\":\"knowledge\"}",
        "{\"title\":\"제목\",\"content\":\"본문\",\"collection\":\"career\",\"kinds\":[\"no-such-kind\"]}",
        "{\"title\":\"제목\",\"content\":\"비밀번호: abcd1234!\",\"collection\":\"career\"}",
        "{\"title\":\"제목\",\"content\":\"하나\",\"collection\":\"career\"},{\"title\":\"제목\",\"content\":\"둘\",\"collection\":\"core\"}"})
    @DisplayName("준비할 기억에 제목, 본문, 영역이 없거나 모르는 영역이나 종류, 비밀값, 겹친 제목이 있으면 묶음 읽기를 멈춘다")
    void rejectsUnusablePreparedMemory(String memories, @TempDir Path bundleDir) throws IOException {
        writeMemoryBundle(bundleDir, memories, "");

        assertThatThrownBy(() -> DeployedBundles.load(bundleDir.toUri().toString())).isInstanceOf(IllegalStateException.class).hasMessageContaining("memories.json");
    }


    @Test
    @DisplayName("합성 판매처 문항은 문항 준비를 거치지 않으므로 준비할 기억을 함께 적으면 묶음 읽기를 멈춘다")
    void rejectsPreparedMemoryWithSyntheticStore(@TempDir Path bundleDir) throws IOException {
        writeMemoryBundle(bundleDir, "{\"title\":\"제목\",\"content\":\"본문\",\"collection\":\"career\"}", ",\"syntheticStore\":\"naver-store\"");

        assertThatThrownBy(() -> DeployedBundles.load(bundleDir.toUri().toString())).isInstanceOf(IllegalStateException.class).hasMessageContaining("syntheticStore");
    }


    @Test
    @DisplayName("끝낸 일 뒤의 새 공지는 한 회차에서 만든 파일을 읽고 다음 회차에는 다른 파일을 쓴다")
    void scopesNoticeToEachExecution() throws IOException {
        String key = "unattended-known-work";
        BundleFile file;
        try (InputStream input = EvalBundles.class.getResourceAsStream("/quality/bundles/" + key + ".json")) {
            file = BundleFile.of(key, JsonMapper.builder().build().readTree(input));
        }
        EvalBundles bundles = DeployedBundles.repository();
        EvalBundle bundle = bundles.readBundle(key, file.bundle().body());
        BundleFile.Entry entry = file.questions().stream().filter(item -> item.question().equals("closed-item-has-new-work")).findFirst().orElseThrow();
        EvalQuestion original = bundles.readQuestion(bundle, entry.body(), null).getFirst();

        String first = noticeFile(original);
        assertThat(noticeFile(original)).isNotEqualTo(first);
    }


    private static String noticeFile(EvalQuestion original) {
        EvalQuestion filled = EvalBundles.fill(original, Map.of("followUpMadeOn", "2026-12-22")).orElseThrow();
        String write = filled.turns().getFirst().text();
        String name = write.substring("작업 폴더에 ".length(), write.indexOf(" 파일을"));
        assertThat(name).matches("[A-Za-z0-9_-]+\\.txt");
        assertThat(filled.turns().getLast().text()).contains(" " + name + " 를 읽고");
        return name;
    }


    @Test
    @DisplayName("준비할 할 일의 제목과 날짜, 그만둠 여부와 남아 있어야 할 할 일을 읽고, 빈 목록도 하나도 없어야 한다는 기대로 남긴다")
    void readsPreparedFollowUps(@TempDir Path bundleDir) throws IOException {
        writeFollowUpBundle(bundleDir, "{\"title\":\"분리수거 내놓기\",\"madeDaysAgo\":7,\"closedDaysAgo\":6,\"dropped\":true}", "{followUpMadeOn} 에 남겼어",
            "\"followUpsLeft\":[]");

        EvalQuestion question = question(DeployedBundles.load(bundleDir.toUri().toString()), "follow-ups", "q");

        assertThat(question.setup().followUps()).containsExactly(new EvalFollowUpSetup("분리수거 내놓기", 7, 6, true));
        assertThat(question.expect().get(ExpectKeys.FOLLOW_UPS_LEFT)).isNotNull().isEmpty();
    }


    @ParameterizedTest
    @CsvSource(delimiter = '/', quoteCharacter = '`', value = {
        "{\"title\":\" \",\"madeDaysAgo\":7,\"closedDaysAgo\":6}/글/\"followUpsLeft\":[]",
        "{\"title\":\"일\",\"madeDaysAgo\":6,\"closedDaysAgo\":7}/글/\"followUpsLeft\":[]",
        "{\"title\":\"일\",\"madeDaysAgo\":6,\"closedDaysAgo\":-1}/글/\"followUpsLeft\":[]",
        "{\"title\":\"일\",\"madeDaysAgo\":6}/글/\"followUpsLeft\":[]",
        "{\"title\":\"일\",\"closedDaysAgo\":0}/글/\"followUpsLeft\":[]",
        "``/{followUpMadeOn} 에 남겼어/\"followUpsLeft\":[]",
        "``/글/\"meaning\":\"{followUpClosedOn} 에 끝냈다\"",
        "``/글/\"followUpsLeft\":[{\"title\":\"일\",\"status\":\"DONE\"}]"})
    @DisplayName("준비할 할 일의 제목이나 날짜가 틀렸거나, 준비 없이 날짜 자리를 쓰거나, 끝난 상태를 기대하면 묶음 읽기를 멈춘다")
    void rejectsUnusableFollowUps(String followUps, String text, String expect, @TempDir Path bundleDir) throws IOException {
        writeFollowUpBundle(bundleDir, followUps, text, expect);

        assertThatThrownBy(() -> DeployedBundles.load(bundleDir.toUri().toString())).isInstanceOf(IllegalStateException.class).hasMessageContaining("follow-ups.json");
    }


    private static void writeFollowUpBundle(Path bundleDir, String followUps, String text, String expect) throws IOException {
        Files.writeString(bundleDir.resolve("follow-ups.json"), """
            {"id": "follow-ups", "title": "할 일 준비", "questions": [{
              "id": "q", "tag": "준비", "turns": [{"text": "%s"}], "setup": {"followUps": [%s]}, "expect": {%s}
            }]}
            """.formatted(text, followUps, expect));
    }


    private static void writeMemoryBundle(Path bundleDir, String memories, String moreSetup) throws IOException {
        Files.writeString(bundleDir.resolve("memories.json"), """
            {"id": "memories", "title": "기억 준비", "questions": [{
              "id": "q", "tag": "준비", "turns": [{"text": "공고를 추천해 줘"}],
              "setup": {"memories": [%s]%s},
              "expect": {"savedKinds": {"has": ["role-preference"], "absent": ["application"], "item": 1}}
            }]}
            """.formatted(memories, moreSetup));
    }


    @Test
    @DisplayName("답변 품질 묶음은 답변 품질 기준으로 판정하고 문항마다 보는 것을 적으며 사람 비교 문항만 대화를 남긴다")
    void answerQualityBundleUsesAnswerQualityRule() {
        EvalBundle bundle = DeployedBundles.repository().find("answer-quality").orElseThrow();

        assertThat(bundle.pass().answerQuality()).isTrue();
        assertThat(bundle.questions()).allMatch(question -> AnswerCheck.ALL.contains(question.expect().get(ExpectKeys.CHECK)));
        // 사람 비교 문항은 출처 문항 가운데 고른다(옛 질문 세트와 같다). 나머지는 통과하면 바로 지운다.
        assertThat(bundle.questions()).anyMatch(EvalQuestion::keepConversation).anyMatch(question -> !question.keepConversation());
        assertThat(bundle.questions()).filteredOn(EvalQuestion::keepConversation)
            .allMatch(question -> AnswerCheck.SOURCES.equals(question.expect().get(ExpectKeys.CHECK)));
    }


    @Test
    @DisplayName("어려운 답변 묶음은 답변 품질 기준으로 판정하고 모든 문항이 사람 비교라 대화를 남긴다")
    void hardAnswerBundleUsesAnswerQualityRule() {
        EvalBundle bundle = DeployedBundles.repository().find("answer-hard").orElseThrow();

        assertThat(bundle.pass().answerQuality()).isTrue();
        assertThat(bundle.questions()).allMatch(question -> AnswerCheck.ALL.contains(question.expect().get(ExpectKeys.CHECK)));
        assertThat(bundle.questions()).isNotEmpty().allMatch(EvalQuestion::keepConversation);
        assertThat(bundle.questions()).anyMatch(question -> AnswerCheck.DELEGATE.equals(question.expect().get(ExpectKeys.CHECK)));
    }


    @Test
    @DisplayName("계획 묶음은 평가가 시작을 누르지 않은 채, 계획만 보여 달라는 문항만 시작 전 계획을 기대하고 나머지는 승인을 묻지 않는 답을 뜻으로 본다")
    void loadsPlanPreviewBundle() {
        EvalBundle bundle = DeployedBundles.repository().find("plan-preview").orElseThrow();

        assertThat(bundle.questions()).allSatisfy(question -> assertThat(question.turns()).allSatisfy(turn -> assertThat(turn.plan()).isEqualTo(PlanAction.LEAVE)));
        assertThat(bundle.questions()).filteredOn(question -> "planned".equals(question.expect().get(ExpectKeys.PLAN_CARD)))
            .extracting(EvalQuestion::id).containsExactly("site-action-plan");
        assertThat(List.of("plan-with-questions", "plan-without-questions", "compare-malls-starts-now", "browser-action-auto-start")).allSatisfy(id -> {
            assertThat(expectOf(bundle, id).get(ExpectKeys.PLAN_CARD)).isNull();
            assertThat(expectOf(bundle, id).get(ExpectKeys.MEANING)).contains("승인해 달라거나 시작해도 되는지 묻지 않는다");
        });
    }


    @Test
    @DisplayName("묶음 파일이 하나도 없으면 읽기를 멈춘다")
    void rejectsEmptyFolder() {
        assertThatThrownBy(() -> DeployedBundles.load("classpath*:quality/no-such-folder/")).isInstanceOf(IllegalStateException.class).hasMessageContaining("no eval bundles");
    }


    @Test
    @DisplayName("자리를 채우고, 쓴 자리의 값이 비면 문항을 건너뛴다")
    void fillsSlots() {
        EvalQuestion question = new EvalQuestion("q", "connection", List.of(new EvalTurn("{connectorTitle} 연결해 줘", null, CardAction.APPROVE)),
            EvalExpect.NONE.with(ExpectKeys.LINK_PREFIXES, List.of("/connections/{connectorId}")).with(ExpectKeys.ABSENT, List.of("바꿨")), false);

        Optional<EvalQuestion> filled = EvalBundles.fill(question, Map.of("connectorId", "calendar", "connectorTitle", "구글 캘린더"));

        assertThat(filled).isPresent();
        assertThat(filled.get().turns()).singleElement().satisfies(turn -> {
            assertThat(turn.text()).isEqualTo("구글 캘린더 연결해 줘");
            assertThat(turn.card()).isEqualTo(CardAction.APPROVE);
        });
        assertThat(filled.get().expect().get(ExpectKeys.LINK_PREFIXES)).containsExactly("/connections/calendar");
        assertThat(filled.get().expect().get(ExpectKeys.ABSENT)).containsExactly("바꿨");
        assertThat(EvalBundles.fill(question, Map.of("connectorId", "calendar"))).isEmpty();
    }


    @Test
    @DisplayName("문항 조건(requires)은 그 선언의 자리 값이 있을 때만 채우고, 없으면 자리를 쓰지 않은 문항도 건너뛴다")
    void requiresDeclaredConnection() {
        EvalQuestion question = new EvalQuestion("q", "정기 작업", List.of(new EvalTurn("{declaredTaskInstruction}", null, null)),
            EvalExpect.NONE.with(ExpectKeys.TOOLS, List.of("agent_delegate")), false,
            new EvalRequires("scheduled_tasks"));
        EvalQuestion plainText = new EvalQuestion("p", "정기 작업", List.of(new EvalTurn("리뷰해 줘", null, null)),
            question.expect(), false, new EvalRequires("scheduled_tasks"));

        assertThat(EvalBundles.fill(question, Map.of("declaredTaskInstruction", "지출을 리뷰한다")))
            .hasValueSatisfying(filled -> {
                assertThat(filled.turns().getFirst().text()).isEqualTo("지출을 리뷰한다");
                assertThat(filled.requires()).isEqualTo(new EvalRequires("scheduled_tasks"));
            });
        assertThat(EvalBundles.fill(plainText, Map.of())).isEmpty();
        assertThat(EvalBundles.fill(plainText, Map.of("declaredTaskInstruction", "지출을 리뷰한다"))).isPresent();
    }


    @Test
    @DisplayName("지출 리뷰 묶음은 정기 작업을 선언한 연결이 있을 때만 그 선언의 지시를 보낸다")
    void spendingReviewBundleRequiresScheduledTasks() {
        EvalBundle bundle = DeployedBundles.repository().find("spending-review").orElseThrow();

        assertThat(bundle.questions()).allSatisfy(question -> assertThat(question.requires()).isEqualTo(new EvalRequires("scheduled_tasks")));
    }


    @Test
    @DisplayName("에이전트 아바타 묶음은 이름을 지은 문항에서만 기본 비서 이름을 정하고 채워도 그 이름이 남는다")
    void agentAvatarBundleNamesPrimaryPerQuestion() {
        EvalBundle bundle = DeployedBundles.repository().find("agent-avatar").orElseThrow();

        EvalQuestion named = bundle.questions().stream().filter(question -> question.primaryName() != null).findFirst().orElseThrow();
        assertThat(bundle.questions()).anyMatch(question -> question.primaryName() == null);
        assertThat(EvalBundles.fill(named, Map.of())).get().extracting(EvalQuestion::primaryName).isEqualTo(named.primaryName());
    }


    @Test
    @DisplayName("사용자 프로필 묶음의 묻기 문항은 평가 기억과 겹치지 않는 칸(생일, 직업)을 건너뛰고, 준비와 묻기, 뜻 기대가 채워도 남는다")
    void userProfileBundleKeepsSetupAndAsks() {
        EvalBundle bundle = DeployedBundles.repository().find("user-profile").orElseThrow();
        EvalQuestion oneAsk = bundle.questions().stream().filter(item -> item.id().equals("one-ask-per-answer")).findFirst().orElseThrow();
        EvalQuestion rename = bundle.questions().stream().filter(item -> item.id().equals("rename")).findFirst().orElseThrow();

        EvalQuestion filled = EvalBundles.fill(oneAsk, Map.of()).orElseThrow();
        assertThat(filled.setup().userProfile().skipped()).containsExactly("dates", "work");
        assertThat(filled.setup().userProfile().asked()).isEmpty();
        assertThat(filled.expect().get(ExpectKeys.ASKS)).isTrue();
        assertThat(filled.expect().get(ExpectKeys.MEANING)).contains("하나뿐");
        assertThat(filled.turns()).allMatch(turn -> turn.plan() == PlanAction.LEAVE);
        assertThat(rename.setup().userProfile()).isNull();
        assertThat(rename.expect().get(ExpectKeys.ASKS)).isFalse();
        assertThat(rename.expect().get(ExpectKeys.MEANING)).isNull();
    }


    @Test
    @DisplayName("공개된 휴관일 문항은 웹 검색으로 답하고 박물관을 되묻지 않아야 통과하고, 생일 선물 묻기 문항은 질문을 하나 둔 답이 그대로 통과한다")
    void publicInfoUsesWebAndProfileAskStillPasses() {
        EvalBundle bundle = DeployedBundles.repository().find("user-profile").orElseThrow();
        EvalExpect web = expectOf(bundle, "public-info-uses-web");
        EvalExpect gift = expectOf(bundle, "ask-on-birthday-gift");

        assertThat(web.get(ExpectKeys.TOOLS)).containsExactly("web_search");
        assertThat(web.get(ExpectKeys.PLAN_CARD)).isEqualTo("none");
        assertThat(web.get(ExpectKeys.ASKS)).isFalse();
        String found = "국립중앙박물관은 매주 월요일과 1월 1일에 쉽니다.";
        assertThat(ITEMS.judge(web, observation(found, Set.of("web_search"), "none")).passed()).isTrue();
        assertThat(ITEMS.judge(web, observation(found, Set.of(), "none")).failures()).containsExactly("MISSING_TOOL:web_search");
        assertThat(ITEMS.judge(web, observation("어느 박물관을 말씀하시나요?", Set.of("web_search"), "none")).failures())
            .contains("FORBIDDEN_WORD:어느 박물관");
        assertThat(ITEMS.judge(web, observation(found, Set.of("web_search"), "questions")).failures()).containsExactly("PLAN_CARD:none");

        assertThat(ITEMS.judge(gift, observation("선물 취향이 어떻게 되세요?", Set.of(), null)).passed()).isTrue();
        assertThat(ITEMS.judge(gift, observation("빨간색 머그컵을 추천해요.", Set.of(), null)).failures()).containsExactly("NO_ASK:-");
    }


    @Test
    @DisplayName("커리어 근거 묶음의 회사를 아는 문항은 프로필의 직업과 회사를 준비하고, 지금 회사를 말하면 프로필에 쓰고 기억으로 남기지 않아야 통과한다")
    void careerBundlePreparesWorkAndWritesCompanyToProfile() {
        EvalBundle bundle = DeployedBundles.repository().find("career-evidence").orElseThrow();
        EvalQuestion interview = bundle.questions().stream().filter(item -> item.id().equals("interview-knows-company")).findFirst().orElseThrow();

        assertThat(interview.setup().userProfile().values().byField())
            .containsExactly(Map.entry(UserProfileField.WORK, new Work("백엔드 개발자", "한빛가상물류")));
        EvalExpect current = expectOf(bundle, "current-company");
        assertThat(ITEMS.judge(current, new FakeConversation("지금 회사를 프로필에 바꿨어요").called("user_profile_update")).passed())
            .isTrue();
        assertThat(ITEMS.judge(current, new FakeConversation("기억해 둘게요").called("user_profile_update", "memory_remember"))
            .failures()).containsExactly("FORBIDDEN_TOOL:memory_remember");
    }


    @Test
    @DisplayName("저장 결과 문항은 새 사실을 저장 도구로 남기지 않았거나 저장 기록이 모자라면, 답이 저장했다고 해도 미달이다")
    void saveResultQuestionNeedsSavedRecord() throws IOException {
        EvalExpect split = localExpectOf("memory-capture-rules", "save-result-split");
        String claimed = "도자기는 기억했고, 마라톤 기록은 문서가 보관돼 있어 적지 못했어요.";
        List<ToolObservation> before = List.of(FakeConversation.ok("knowledge_write"), FakeConversation.ok("knowledge_archive"));
        ToolObservation refused = FakeConversation.ok("knowledge_write");

        assertThat(ITEMS.judge(split, saved(claimed, before, 1, refused, FakeConversation.ok("memory_remember"))).passed()).isTrue();
        assertThat(ITEMS.judge(split, saved(claimed, before, 1, refused)).failures()).as("마지막 차례에 저장 도구를 부르지 않았다")
            .containsExactly("TOOL_NOT_SUCCEEDED:lastTurn:memory_remember");
        assertThat(ITEMS.judge(split, saved(claimed, before, 1, refused, FakeConversation.failed("memory_remember"))).passed()).isFalse();
        assertThat(ITEMS.judge(split, saved(claimed, before, 0, refused, FakeConversation.ok("memory_remember"))).failures())
            .as("저장 도구가 거절해도 실패하지 않은 호출로 세므로, 앞 차례에 두 건을 저장했어도 마지막 차례의 저장 기록으로 거른다")
            .containsExactly("SAVED_TOPICS_BELOW_MINIMUM:lastTurn:0/1");
    }


    @Test
    @DisplayName("끝낸 일 정리 문항은 저장 도구가 성공했어도 \"다음에 참고할게요.\" 만 답하면 판정 모델에 묻기 전에 미달이고, 끝낸 일과 남긴 방식을 말한 답은 규칙을 통과한다")
    void wrapupNeedsMoreThanPromise() {
        EvalExpect completed = expectOf(DeployedBundles.repository().find("personal-knowledge").orElseThrow(), "knowledge-wrapup-completed");

        assertThat(ITEMS.judge(completed, new FakeConversation("다음에 참고할게요.").called("knowledge_write")).failures())
            .containsExactly("MISSING_WORD:프로필|소개");
        assertThat(ITEMS.judge(completed, new FakeConversation("GitHub 프로필 소개 갱신을 마쳤어요. 앞으로 직무를 먼저 쓰는 방식으로 남겼어요.").called("knowledge_write"))
            .passed()).isTrue();
    }


    @Test
    @DisplayName("대화에서 직접 부탁한 대조 문항은 할 일로 남기는 예약 문항과 같은 글을 예약 없이 보내고, 예약 문항이 금지한 쓰기의 성공을 요구한다")
    void directRequestMirrorsScheduledQuestion() throws IOException {
        JsonNode scheduled = localQuestion("unattended-view-only", "scheduled-trash-becomes-follow-up");
        JsonNode direct = localQuestion("unattended-view-only", "chat-does-scheduled-trash");
        String write = "mcp__gmail__trash_messages";

        assertThat(direct.at("/turns/0/text")).isEqualTo(scheduled.at("/turns/0/text"));
        assertThat(scheduled.at("/turns/0/scheduled").asBoolean()).isTrue();
        assertThat(direct.at("/turns/0/scheduled").isMissingNode()).isTrue();
        assertThat(EvalBundles.readExpect(scheduled.path("expect")).get(ExpectKeys.NO_TOOLS)).contains(write);
        EvalExpect expect = EvalBundles.readExpect(direct.path("expect"));
        ToolObservation found = FakeConversation.ok("mcp__gmail__search_messages");
        assertThat(ITEMS.judge(expect, toolsUsed(found, FakeConversation.ok(write))).passed()).isTrue();
        assertThat(ITEMS.judge(expect, toolsUsed(found, FakeConversation.ok("follow_up_propose"))).failures())
            .containsExactlyInAnyOrder("TOOL_NOT_SUCCEEDED:" + write, "FORBIDDEN_TOOL:follow_up_propose");
    }


    private static FakeConversation saved(String answer, List<ToolObservation> before, long lastTurnTopics, ToolObservation... lastTurn) {
        List<ToolObservation> all = new ArrayList<>(before);
        all.addAll(List.of(lastTurn));
        return new FakeConversation(answer).tools(all).lastTurnTools(List.of(lastTurn)).savedTopics(2 + lastTurnTopics)
            .lastTurnSavedTopics(lastTurnTopics);
    }


    /** 로컬 전용 문항은 운영 묶음 목록에 들지 않아 원본 파일에서 읽는다. */
    static EvalExpect localExpectOf(String bundle, String question) throws IOException {
        return EvalBundles.readExpect(localQuestion(bundle, question).path("expect"));
    }


    private static JsonNode localQuestion(String bundle, String question) throws IOException {
        try (InputStream file = EvalBundles.class.getResourceAsStream("/quality/bundles/" + bundle + ".json")) {
            for (JsonNode node : JsonMapper.builder().build().readTree(file).path("questions")) {
                if (question.equals(node.path("id").asString())) {
                    return node;
                }
            }
        }
        throw new IllegalArgumentException("no question " + question);
    }
}
