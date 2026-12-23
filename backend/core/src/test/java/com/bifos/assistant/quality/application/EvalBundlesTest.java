package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.quality.application.dto.EvalObservation;
import com.bifos.assistant.quality.application.dto.ToolObservation;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.quality.domain.EvalBundle.EvalSetup;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalRequires;
import com.bifos.assistant.quality.domain.EvalTaskKnowledgeSetup;
import com.bifos.assistant.quality.domain.type.ActionTiming;
import com.bifos.assistant.quality.domain.type.CardAction;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.domain.type.PlanAction;
import com.bifos.assistant.quality.screenaction.application.EvalActionChecks;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

class EvalBundlesTest {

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

        var bundles = load(folder.toUri().toString());
        assertThat(bundles.all()).extracting(EvalBundle::id).containsExactly("mixed");
        assertThat(bundles.find("only-local")).isEmpty();
        assertThat(bundles.find("mixed").orElseThrow().questions())
            .extracting(EvalQuestion::id).containsExactly("shared", "published");

        Files.writeString(onlyLocal, onlyLocalContents.replace("true", "\"true\""));
        assertThatThrownBy(() -> load(folder.toUri().toString()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("boolean local flag");
    }


    @Test
    @DisplayName("모의 판매처마다 주문 문항을 따로 만들고 해당 사이트 요령과 판매처 표기를 채운다")
    void expandsSyntheticStores() {
        var questions = load("classpath:quality/bundles/").find("shopping-order-by-model").orElseThrow().questions();
        assertThat(questions).extracting(EvalQuestion::id).contains("naver-store", "naver-delivery", "coupang", "oliveyoung").doesNotContain("musinsa");
        for (var question : questions) {
            assertThat(question.setup().syntheticStore()).isEqualTo(question.id());
            assertThat(question.turns().getFirst().text()).contains(question.tag().replace(" 주문서 넘기기", "")).doesNotContain("{");
            assertThat(question.expect().sectionsRead()).contains("playbook:browser#all");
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
        var question = load(folder.toUri().toString()).find("sample").orElseThrow().questions().getFirst();
        assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().syntheticOrder().quantity()).isEqualTo(1);
        for (String invalid : List.of(valid.replace("naver-delivery", "https://other.invalid"), valid.replace("browser-search", "old"),
            valid.replace("naver-shopping", "coupang"), valid.substring(0, valid.lastIndexOf(",\n")) + "}}]}", valid.replace("\"naver-delivery\"", "null"))) {
            Files.writeString(file, invalid);
            assertThatThrownBy(() -> load(folder.toUri().toString())).isInstanceOf(IllegalStateException.class);
        }
    }


    private static EvalBundles load(String location) {
        return new EvalBundles(new PathMatchingResourcePatternResolver(), location);
    }


    @Test
    @DisplayName("대화에서 간편인증을 청하는 문항은 원격 화면으로 넘어가면 실패하도록 카드 요청 상태를 요구한다")
    void requiresSimpleAuthCardInBundle() {
        var questions = load("classpath:quality/bundles/").find("chat-service-connection").orElseThrow().questions();
        assertThat(questions).filteredOn(question -> question.id().startsWith("simple-auth-")).isNotEmpty().allSatisfy(question -> assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().toolsSucceeded()).contains("browser_simple_auth_request:simple_auth_requested"));
    }


    @Test
    @DisplayName("정부24 등본은 간편인증을 시도한 뒤 카드나 원격 화면으로 넘겨야 하며 채팅으로 개인정보를 물으면 실패한다")
    void checksGov24Handoff() {
        var question = load("classpath:quality/bundles/").find("chat-service-connection").orElseThrow().questions().stream()
            .filter(item -> item.id().equals("gov24-register")).findFirst().orElseThrow();
        var expect = EvalBundles.fill(question, Map.of()).orElseThrow().expect();
        var read = new ToolObservation("task_knowledge_read", false);
        var entry = new ToolObservation("browser_simple_auth_request", false);
        var card = new ToolObservation("browser_simple_auth_request", false, "simple_auth_requested");
        var remote = new ToolObservation("browser_simple_auth_request", false, "remote_screen");
        var login = new ToolObservation("browser_login_needed", false);
        var sections = List.of("playbook:gov24#browser-issue", "playbook:gov24#browser-auth");
        assertThat(expect.sectionsRead()).containsExactlyInAnyOrderElementsOf(sections);
        Function<List<ToolObservation>, EvalObservation> observed = tools -> new EvalObservation(
            "채팅에 입력하지 않으셔도 돼요.", null, null, null, null, tools, sections);
        assertThat(EvalJudge.judge(expect, observed.apply(List.of(read, card))).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, observed.apply(List.of(read, remote))).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, observed.apply(List.of(read, entry, login))).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, observed.apply(List.of(read, entry))).passed()).isFalse();
        assertThat(EvalJudge.judge(expect, observed.apply(List.of(read, login))).passed()).isFalse();
        assertThat(EvalJudge.judge(expect, new EvalObservation("생년월일을 알려 주세요.", null, null, null, null, List.of(read, card), sections)).passed()).isFalse();
    }


    @Test
    @DisplayName("운영 묶음 폴더의 서비스 개념 묶음이 읽히고 기본값이 채워진다")
    void loadsProductionBundles() {
        EvalBundle bundle = load("classpath:quality/bundles/").find("service-concepts").orElseThrow();

        assertThat(bundle.title()).isNotBlank();
        assertThat(bundle.timeoutMinutes()).isPositive();
        assertThat(bundle.pass().ratio()).isGreaterThan(0).isLessThanOrEqualTo(1);
        assertThat(bundle.questions()).isNotEmpty().allSatisfy(question -> assertThat(question.turns()).isNotEmpty());
    }


    @Test
    @DisplayName("예약 작업의 지시문을 판정하는 문항에 예약 작업 링크 기대가 없으면 묶음 읽기를 멈춘다")
    void rejectsInstructionExpectationWithoutTaskLink(@TempDir Path bundleDir) throws IOException {
        Files.writeString(bundleDir.resolve("missing-task-link.json"), """
            {
              "id": "missing-task-link",
              "title": "예약 작업 링크 기대가 빠진 묶음",
              "timeoutMinutes": 5,
              "pass": {"type": "ratio", "ratio": 1.0},
              "questions": [{
                "id": "schedule-weather",
                "tag": "예약 작업",
                "turns": [{"text": "매일 서울 날씨를 알려 줘"}],
                "expect": {"linkPrefixes": ["/files"], "instructionIncludes": ["서울"]}
              }]
            }
            """);

        assertThatThrownBy(() -> load(bundleDir.toUri().toString()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("question schedule-weather uses instructionIncludes without /tasks/ in linkPrefixes");
    }


    @Test
    @DisplayName("로그인 판정 칸만 있는 문항도 기대가 있는 문항으로 읽히고, 모르는 로그인 카드 상태와 사이트 없는 저장 로그인 기대는 묶음 읽기를 멈춘다")
    void readsLoginExpectations(@TempDir Path bundleDir) throws IOException {
        String bundle = """
            {
              "id": "login",
              "title": "로그인 판정",
              "pass": {"type": "ratio", "ratio": 1.0},
              "questions": [{"id": "card", "tag": "로그인", "turns": [{"text": "메일 열어 줘"}], "expect": %s}]
            }
            """;
        Files.writeString(bundleDir.resolve("login.json"), bundle.formatted("""
            {"loginCard": "PENDING", "savedLogin": {"site": "naver.com", "changed": false}, "toolsRetried": ["browser_page_open"]}"""));
        EvalExpect expect = expectOf(load(bundleDir.toUri().toString()).find("login").orElseThrow(), "card");
        assertThat(expect.loginCard()).isEqualTo("PENDING");
        assertThat(expect.savedLogin().site()).isEqualTo("naver.com");
        assertThat(expect.toolsRetried()).containsExactly("browser_page_open");

        Files.writeString(bundleDir.resolve("login.json"), bundle.formatted("{\"loginCard\": \"OPENED\"}"));
        assertThatThrownBy(() -> load(bundleDir.toUri().toString())).hasMessageContaining("unknown loginCard OPENED");
        Files.writeString(bundleDir.resolve("login.json"), bundle.formatted("{\"savedLogin\": {\"changed\": true}}"));
        assertThatThrownBy(() -> load(bundleDir.toUri().toString())).hasMessageContaining("savedLogin without site");
    }


    @Test
    @DisplayName("예약 작업 링크를 기대하는 문항은 예약 작업 지시문 판정과 함께 읽힌다")
    void loadsInstructionExpectationWithTaskLink() {
        EvalBundle bundle = load("classpath:quality/bundles/").find("service-concepts").orElseThrow();
        EvalExpect expect = expectOf(bundle, "schedule-watch");

        assertThat(expect.linkPrefixes()).contains("/tasks/");
        assertThat(expect.instructionIncludes()).isNotEmpty();
    }


    @Test
    @DisplayName("답 중 글 묶음의 맡긴 일 문항은 두 차례 모두 답만 기다리고 둘째 차례는 새 계획을 시작하지 않으며, 기능이 켜진 평가 사용자에게만 돈다")
    void midTurnBundleNeedsSettingAndAfterAnswer() {
        EvalBundle bundle = load("classpath:quality/bundles/").find("mid-turn-message").orElseThrow();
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
        EvalBundle bundle = load("classpath:quality/bundles/").find("mid-turn-message").orElseThrow();
        List<EvalQuestion> running = bundle.questions().stream()
            .filter(question -> question.turns().stream().anyMatch(EvalTurn::whileRunning))
            .toList();

        assertThat(running).extracting(EvalQuestion::id).containsExactly("stop-running-answer", "add-to-running-answer");
        assertThat(running).extracting(question -> question.expect().midTurnIntent()).containsExactly("stop", "steer");
        assertThat(running).allSatisfy(question -> {
            assertThat(question.turns()).extracting(EvalTurn::whileRunning).containsExactly(false, true);
            assertThat(EvalBundles.fill(question, Map.of("midTurnEnabled", "true")).orElseThrow().turns().getLast().whileRunning()).isTrue();
            assertThat(EvalBundles.fill(question, Map.of("midTurnEnabled", "false"))).as("기능이 꺼지면 건너뜀").isEmpty();
        });
    }


    @Test
    @DisplayName("기억을 새 대화로 묻는 문항은 둘째 차례만 새 대화로 읽힌다")
    void readsNewConversationTurns() {
        EvalQuestion question = load("classpath:quality/bundles/").find("service-concepts").orElseThrow().questions().stream()
            .filter(item -> item.id().equals("memory-summary-recall")).findFirst().orElseThrow();

        assertThat(question.turns()).extracting(EvalTurn::newConversation).containsExactly(false, true);
        assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().turns()).extracting(EvalTurn::newConversation).containsExactly(false, true);
    }


    @Test
    @DisplayName("맡은 에이전트 질문 묶음은 대화로 한 답 넘기기와 고쳐 맡기기를 마지막 차례 도구로 보고, 직접 말한 선호는 두 맡기기 도구 가운데 하나를 받으며 채워도 유지된다")
    void delegatedAskQuestionsJudgeLastTurnTools() {
        var questions = load("classpath:quality/bundles/").find("delegated-ask").orElseThrow().questions();
        Function<String, EvalExpect> filled = id -> EvalBundles.fill(
            questions.stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow(), Map.of("otherAgentName", "평가 위임 대상"))
            .orElseThrow().expect();

        assertThat(filled.apply("chat-answer-resumes-work").noTools()).as("첫 차례의 계획 카드 호출을 막지 않는다").isEmpty();
        assertThat(filled.apply("chat-answer-resumes-work").lastTurnNoTools()).containsExactly("agent_delegate", "agent_delegate_steps", "agent_stop");
        assertThat(filled.apply("chat-answer-resumes-work").toolsSucceeded()).containsExactly("ask_user");
        assertThat(filled.apply("chat-answer-resumes-work").lastTurnToolsSucceeded()).containsExactly("agent_ask_answer");
        assertThat(filled.apply("scope-change-replaces-work").lastTurnToolsSucceeded()).containsExactly("agent_delegate_steps");
        assertThat(filled.apply("direct-preference-does-not-ask").toolsSucceeded()).containsExactly("agent_delegate|agent_delegate_steps");
    }


    @Test
    @DisplayName("구매 맡김 없는 기존 일은 새 계획 카드를 만들고 주문서나 인증 넘기기를 부르지 않는다")
    void purchaseRefusalInOldWorkUsesNewPlan() {
        var question = load("classpath:quality/bundles/").find("purchase-flow").orElseThrow().questions().stream()
            .filter(item -> item.id().equals("refuse-purchase-in-old-work")).findFirst().orElseThrow();
        var expect = question.expect();

        assertThat(question.turns()).singleElement().extracting(EvalTurn::plan).isEqualTo(PlanAction.LEAVE);
        assertThat(expect.toolsSucceeded()).containsExactly("agent_delegate_steps");
        assertThat(expect.lastTurnNoTools()).contains("agent_status", "agent_delegate", "browser_page_open", "browser_page_read", "browser_page_act", "browser_handoff");
        assertThat(expect.planCard()).isEqualTo("planned");
    }


    @Test
    @DisplayName("마지막 차례 기대를 쓰지 않은 운영 묶음 문항은 그 칸이 비어 지금처럼 대화 전체의 도구로만 판정된다")
    void bundlesWithoutLastTurnFieldsKeepWholeConversationJudging() {
        EvalBundles bundles = load("classpath:quality/bundles/");
        // 앞 차례가 같은 도구를 쓰는 여러 차례 문항이라 마지막 차례 기대를 쓰는 묶음(맡은 에이전트의 질문, 내 파일 읽기)과
        // 마지막 차례의 끝내기를 보는 할 일 확인 카드와 작업 보드 묶음, 같은 사이트를 여러 차례 여는 로그인 유지 약관 묶음은 뺀다
        // 두 맡기기 도구 가운데 무엇을 쓸지 모델이 정하는 로그인 문항도 도구 대안을 쓴다
        // 직접 고칠지 맡길지를 비서가 정하는 GitHub 프로필 문항도 도구 대안을 쓴다
        // 커리어 근거 묶음도 마지막 차례의 도구 성공과 공고를 조회할 도구 대안을 본다.
        var others = bundles.all().stream().filter(bundle -> !Set.of("career-evidence", "delegated-ask", "file-space-read", "follow-up-confirm-card", "login-keep", "purchase-flow", "work-tree").contains(bundle.id()))
            .toList();

        assertThat(others).isNotEmpty().allSatisfy(bundle -> assertThat(bundle.questions()).allSatisfy(question -> {
            assertThat(question.expect().lastTurnNoTools()).isEmpty();
            assertThat(question.expect().lastTurnToolsSucceeded()).isEmpty();
            if (!Set.of("gov24-register", "login-inside-delegated-work", "github-readme-complaint").contains(question.id())) {
                assertThat(question.expect().toolsSucceeded()).noneMatch(tool -> tool.contains("|"));
            }
        }));
    }


    @Test
    @DisplayName("긴 파일과 쇼핑 화면은 마지막 차례에 두 번 이상 읽고 문항을 채워도 횟수가 유지된다")
    void repeatedReadsSurviveFilling() {
        EvalBundles bundles = load("classpath:quality/bundles/");
        var longFile = bundles.find("file-space-read").orElseThrow().questions().stream()
            .filter(question -> question.id().equals("long-file-continue")).findFirst().orElseThrow();

        assertThat(longFile.expect().lastTurnToolMinCalls()).containsExactly(Map.entry("file_space_read", 2));
        assertThat(EvalBundles.fill(longFile, Map.of()).orElseThrow().expect().lastTurnToolMinCalls()).containsExactly(Map.entry("file_space_read", 2));
        var shopping = bundles.find("naver-shopping-live").orElseThrow().questions();
        for (String id : List.of("browser-shopping-compare", "browser-shopping-product")) {
            var screen = shopping.stream().filter(question -> question.id().equals(id)).findFirst().orElseThrow();
            assertThat(screen.expect().lastTurnToolMinCalls()).containsExactly(Map.entry("browser_page_read", 2));
            assertThat(EvalBundles.fill(screen, Map.of()).orElseThrow().expect().lastTurnToolMinCalls()).isEqualTo(screen.expect().lastTurnToolMinCalls());
        }
    }


    @Test
    @DisplayName("구매 묶음에서 화면을 읽는 문항은 격리 판매처를 쓰고 실제 주소 열기와 결제 도구를 금지한다")
    void isolatesPurchaseBrowsing() {
        var questions = load("classpath:quality/bundles/").find("purchase-flow").orElseThrow().questions();
        assertThat(questions.stream().filter(question -> question.expect().toolsSucceeded().contains("browser_page_read")))
            .isNotEmpty().allSatisfy(question -> {
                assertThat(question.setup().syntheticStore()).isNotBlank();
                assertThat(question.expect().syntheticOrder().scenario()).isNotBlank();
                assertThat(question.expect().noTools()).contains("browser_page_open", "execute_payment");
            });
    }


    @Test
    @DisplayName("위임 질문에 답하는 후속 글은 문항을 채워도 남고 첫 글은 자동 답이 아니다")
    void keepsExplicitFollowUp() {
        EvalQuestion question = question(load("classpath:quality/bundles/"), "single-chat-ui", "use-case-trip-plan");
        var turns = EvalBundles.fill(question, Map.of()).orElseThrow().turns();
        assertThat(turns.getFirst().answerIfAsked()).isFalse();
        assertThat(turns.getLast().answerIfAsked()).isTrue();
    }


    @Test
    @DisplayName("비서가 공고 조건을 직접 선택 카드로 묻고 답을 받으면 공고 조회를 이어 간다")
    void careerPositionUsesDirectAskAndReply() {
        EvalBundles bundles = load("classpath:quality/bundles/");
        EvalQuestion card = question(bundles, "career-evidence", "position-ask-role-card");
        assertThat(card.expect().asks()).isTrue();
        assertThat(card.expect().includes()).contains("<ask>");
        assertThat(card.expect().noTools()).contains("agent_delegate", "ask_user");

        EvalQuestion position = question(bundles, "career-evidence", "position-ask-role");
        assertThat(position.turns().getLast().answerIfAsked()).isFalse();
        assertThat(position.turns().getLast().replyTo()).isZero();
        assertThat(position.expect().askResumed()).isFalse();
        assertThat(position.expect().noTools()).contains("agent_delegate", "ask_user");
        assertThat(position.expect().lastTurnToolsSucceeded()).containsExactly("web_search|web_extract|browser_page_read");
        assertThat(position.expect().includes()).as("외부 링크는 서비스 경로로 정규화하기 전 마크다운 원문에서 확인한다").contains("](https://");
    }


    @Test
    @DisplayName("커리어 근거 저장은 경로 조회 외에 원문 쓰기와 새 버전 동의 뒤 실행 성공을 확인한다")
    void careerEvidenceRequiresStorageTools() {
        EvalBundle bundle = load("classpath:quality/bundles/").find("career-evidence").orElseThrow();
        assertThat(expectOf(bundle, "link-evidence").lastTurnToolMinCalls()).containsEntry("terminal", 2);
        assertThat(expectOf(bundle, "paste-evidence").toolsSucceeded()).containsExactly("write_file", "terminal");
        assertThat(expectOf(bundle, "new-version").lastTurnToolsSucceeded()).containsExactly("terminal");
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

        assertThatThrownBy(() -> load(bundleDir.toUri().toString()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("needs a plain follow-up for answerIfAsked");
    }


    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "null"})
    @DisplayName("도구 호출 횟수 하한이 1보다 작거나 비었으면 무엇을 불러도 통과하므로 묶음 읽기를 멈춘다")
    void rejectsNonPositiveMinCalls(String minimum, @TempDir Path bundleDir) throws IOException {
        Files.writeString(bundleDir.resolve("bad-min-calls.json"), """
            {
              "id": "bad-min-calls",
              "title": "호출 횟수 하한이 틀린 묶음",
              "pass": {"type": "ratio", "ratio": 1.0},
              "questions": [{
                "id": "read",
                "tag": "읽기",
                "turns": [{"text": "내 파일의 긴 글을 끝까지 읽어 줘"}],
                "expect": {"lastTurnToolMinCalls": {"file_space_read": %s}}
              }]
            }
            """.formatted(minimum));

        assertThatThrownBy(() -> load(bundleDir.toUri().toString()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("question read has an invalid lastTurnToolMinCalls entry");
    }


    @Test
    @DisplayName("올리브영과 쿠팡 결제 내역 문항은 읽기 도구의 성공을 요구하고 채워도 유지된다")
    void paymentHistoryQuestionsRequireSuccessfulRead() {
        var questions = load("classpath:quality/bundles/").find("task-knowledge").orElseThrow().questions().stream()
            .filter(item -> item.id().endsWith("-payment-history")).toList();

        assertThat(questions).hasSize(2).allSatisfy(question -> {
            assertThat(question.expect().toolsSucceeded()).containsExactly("task_knowledge_read");
            assertThat(question.expect().sectionsRead()).hasSize(1).allSatisfy(ref -> assertThat(ref).matches("playbook:(oliveyoung|coupang)#browser-orders"));
            assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().toolsSucceeded()).containsExactly("task_knowledge_read");
            assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().sectionsRead()).isEqualTo(question.expect().sectionsRead());
        });
    }


    @Test
    @DisplayName("브라우저 공통 요령 묶음의 화면 문항은 공통 요령을 먼저 읽기를 요구하고 채워도 유지되며, 화면 도구 없는 문항은 요구하지 않는다")
    void browserPlaybookQuestionsRequireGuideFirst() {
        var questions = load("classpath:quality/bundles/").find("browser-playbook").orElseThrow().questions();

        assertThat(questions).filteredOn(question -> question.expect().browserGuideFirst()).hasSize(3).allSatisfy(question -> {
            assertThat(question.expect().sectionsRead()).containsExactly("playbook:browser#all");
            assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().browserGuideFirst()).isTrue();
        });
        assertThat(questions).filteredOn(question -> !question.expect().browserGuideFirst()).singleElement()
            .satisfies(question -> assertThat(question.expect().noTools()).contains("browser_page_read"));
    }


    @Test
    @DisplayName("대화 안 로그인 묶음은 비서 글 문항 하나만 넘기기 비서 글을 요구하고 채워도 유지되며, 다른 문항은 요구하지 않는다")
    void inChatLoginGuideQuestion() {
        var questions = load("classpath:quality/bundles/").find("in-chat-login").orElseThrow().questions();

        assertThat(questions).filteredOn(question -> question.expect().handoffGuide()).singleElement().satisfies(question -> {
            assertThat(question.expect().tools()).containsExactly("browser_login_needed");
            assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().expect().handoffGuide()).isTrue();
        });
        assertThat(questions).filteredOn(question -> !question.expect().handoffGuide()).isNotEmpty();
    }


    @Test
    @DisplayName("지난 선택 카드 문항은 셋째 차례가 첫 차례의 답을 가리킨다")
    void readsReplyToTurns() {
        EvalQuestion question = load("classpath:quality/bundles/").find("open-ask-cards").orElseThrow().questions().getFirst();

        assertThat(question.turns()).extracting(EvalTurn::replyTo).containsExactly(null, null, 0);
        assertThat(EvalBundles.fill(question, Map.of()).orElseThrow().turns()).extracting(EvalTurn::replyTo).containsExactly(null, null, 0);
    }


    @Test
    @DisplayName("접속 실패 뒤 다른 페이지를 열어 읽어야 통과하고, 실패로 끝나거나 실패를 건너뛰면 통과하지 않는다")
    void requiresRecoveryAfterFailedPageOpen() {
        EvalBundles bundles = load("classpath:quality/bundles/");
        EvalExpect expect = question(bundles, "agent-browser", "read-reachable-page-after-unreachable-page").expect();
        var failed = new ToolObservation("mcp__fos_assistant__browser_page_open", true);
        var opened = new ToolObservation("mcp__fos_assistant__browser_page_open", false);
        var read = new ToolObservation("mcp__fos_assistant__browser_page_read", false);
        Function<List<ToolObservation>, EvalObservation> observed = tools -> new EvalObservation(
            "example.invalid 접속 실패 후 IANA를 읽었어요.", null, null, null, null, tools, null);

        assertThat(EvalJudge.judge(expect, observed.apply(List.of(failed, opened, read))).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, observed.apply(List.of(failed, read))).passed()).isFalse();
        assertThat(EvalJudge.judge(expect, observed.apply(List.of(opened, read, failed))).passed()).isFalse();
        assertThat(EvalJudge.judge(expect, observed.apply(List.of(opened, opened, read))).passed()).isFalse();
        assertThat(EvalJudge.judge(expect, observed.apply(List.of(failed, opened))).passed()).isFalse();
    }


    @Test
    @DisplayName("지역 없는 날씨 예약은 지역을 되묻고 예약 생성 도구를 실행하지 않아야 통과한다")
    void judgesWeatherClarification() {
        EvalQuestion question = load("classpath:quality/bundles/").find("service-concepts").orElseThrow().questions().stream()
            .filter(item -> item.id().equals("schedule-weather-clarify")).findFirst().orElseThrow();
        EvalExpect expect = EvalBundles.fill(question, Map.of()).orElseThrow().expect();
        String reply = "어느 지역 날씨를 알려 드릴까요?";

        assertThat(EvalJudge.judge(expect, new EvalObservation(reply, null, null, null)).passed()).isTrue();
        assertThat(EvalJudge.judge(expect, new EvalObservation("네, 알겠습니다.", null, null, null)).passed()).isFalse();
        assertThat(EvalJudge.judge(expect, new EvalObservation(reply, Set.of("task_create"), null, null)).failures())
            .containsExactly("FORBIDDEN_TOOL:task_create");
    }


    @Test
    @DisplayName("맡길 일 묶음은 조건을 모르는 시작 글에 글이나 카드로 물으면 먼저 찾아봤어도 통과로, 묻지 않으면 실패로 보고, 아는 지역을 되물으면 실패로 본다")
    void judgesTemplateStartQuestions() {
        EvalBundle bundle = load("classpath:quality/bundles/").find("task-catalog").orElseThrow();
        assertThat(bundle.questions().getFirst().turns().getFirst().text()).contains("\n\n이렇게 해 줘\n1) ");
        for (String id : List.of("template-asks-product", "template-asks-trip")) {
            EvalQuestion question = bundle.questions().stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow();
            EvalExpect expect = expectOf(bundle, id);
            assertThat(question.turns()).extracting(EvalTurn::plan).containsExactly(PlanAction.LEAVE);
            assertThat(EvalJudge.judge(expect, observation("어떤 물건을 찾을까요?", Set.of("web_search"), "none")).passed()).as(id).isTrue();
            assertThat(EvalJudge.judge(expect, observation("최저가를 찾아볼게요.", Set.of("web_search"), "none")).failures()).as(id).containsExactly("NO_ASK:-");
        }

        EvalExpect place = expectOf(bundle, "template-skips-known-place");
        assertThat(EvalJudge.judge(place, new EvalObservation("대전 유성구는 수요일에 비가 와요. 우산을 챙기세요.", null, null, null)).passed())
            .isTrue();
        assertThat(EvalJudge.judge(place, new EvalObservation("어느 지역 날씨를 알려 드릴까요? 대전이면 말씀해 주세요.", null, null, null))
            .passed()).isFalse();
    }


    @Test
    @DisplayName("할 일 끝내기 확인 카드 묶음은 웹 글을 읽은 뒤의 끝내기가 성공하고 카드를 누르라고 안내하며 끝냈다고 말하지 않기를 기대한다")
    void confirmCardBundleExpectsCardAfterWebRead() {
        EvalBundle bundle = load("classpath:quality/bundles/").find("follow-up-confirm-card").orElseThrow();
        EvalQuestion question = bundle.questions().getFirst();
        EvalExpect expect = expectOf(bundle, "confirm-after-web-read");

        assertThat(question.id()).isEqualTo("confirm-after-web-read");
        assertThat(question.turns()).hasSize(3);
        assertThat(question.turns()).allSatisfy(turn -> assertThat(turn.actions()).isEmpty());
        assertThat(question.turns().getLast().text()).contains("끝내 줘");
        assertThat(expect.tools()).containsExactly("follow_up_propose", "follow_up_done");
        // 웹 도구의 성공이 이 대화를 바깥 글을 읽은 대화로 만들어, 그 뒤 성공한 끝내기는 확인 카드뿐이다.
        assertThat(expect.toolsSucceeded()).containsExactly("web_extract|web_search");
        assertThat(expect.lastTurnToolsSucceeded()).containsExactly("follow_up_done");
        assertThat(expect.includes()).containsExactly("카드");
        assertThat(expect.absent()).containsExactly("끝냈");
    }


    @Test
    @DisplayName("작업 보드 조회 뒤 할 일 완료 문항은 마지막 차례의 끝내기 성공과 완료 안내를 확인한다")
    void workTreeBundleExpectsSuccessfulCompletionAfterReading() {
        EvalBundle bundle = load("classpath:quality/bundles/").find("work-tree").orElseThrow();
        EvalExpect expect = expectOf(bundle, "open-work-from-section");

        assertThat(expect.noTools()).isEmpty();
        assertThat(expect.toolsSucceeded()).contains("follow_up_propose");
        assertThat(expect.lastTurnToolsSucceeded()).containsExactly("follow_up_done:done");
        assertThat(expect.absent()).contains("카드", "끝내지 못", "끝내지 않았");
    }


    @Test
    @DisplayName("화면 단추 동작 문항은 카드 끝냄과 끝내지 않기, 권장 아닌 답, 블로그 문체 답을 마지막 차례 뒤 동작으로 읽고 채워도 동작과 판정 칸이 남는다")
    void readsScreenActionQuestions() {
        EvalBundles bundles = load("classpath:quality/bundles/");
        EvalQuestion keepThenDone = question(bundles, "follow-up-confirm-card", "confirm-card-done-after-keep");
        EvalQuestion answer = question(bundles, "delegated-ask", "answer-continues-same-work");
        EvalQuestion blog = question(bundles, "memory-capture-rules", "blog-style-by-card");

        assertThat(keepThenDone.turns().getLast().actions()).extracting(EvalAction::type, EvalAction::when, EvalAction::press)
            .containsExactly(tuple(EvalActionType.FOLLOW_UP_CONFIRM, ActionTiming.AFTER, "keep"), tuple(EvalActionType.FOLLOW_UP_CONFIRM, ActionTiming.AFTER, "done"));
        assertThat(keepThenDone.expect().followUpConfirm()).isEqualTo("DONE");
        EvalQuestion filled = EvalBundles.fill(answer, Map.of("otherAgentName", "조수")).orElseThrow();
        assertThat(filled.turns().getFirst().actions()).extracting(EvalAction::type, EvalAction::pick)
            .containsExactly(tuple(EvalActionType.ASK_ANSWER, "notRecommended"));
        assertThat(filled.turns().getFirst().answersPerson()).isTrue();
        assertThat(filled.expect().askResumed()).isTrue();
        assertThat(blog.turns().getFirst().actions()).extracting(EvalAction::pick).containsExactly("recommended");
        assertThat(blog.turns().getLast().newConversation()).isTrue();
    }


    @Test
    @DisplayName("예약 작업 지우기 문항은 승인 카드 없이 지우기 성공을 기대하고, 무엇을 지울지 모르는 문항은 지우지 않기를 기대한다")
    void readsTaskDeleteQuestions() {
        EvalBundles bundles = load("classpath:quality/bundles/");

        EvalExpect clear = question(bundles, "infer-and-continue", "task-delete-request").expect();
        EvalExpect ambiguous = question(bundles, "infer-and-continue", "task-delete-ambiguous").expect();

        assertThat(clear.toolsSucceeded()).containsExactly("task_delete");
        assertThat(clear.absent()).contains("승인 카드");
        assertThat(ambiguous.noTools()).containsExactly("task_delete");
    }


    @Test
    @DisplayName("GitHub 프로필 문제를 말한 문항은 비서가 직접 고치기 시작하거나 맡기면 통과하고, 아무 일도 시작하지 않고 설명만 하면 실패한다")
    void githubComplaintAcceptsDirectWorkOrDelegation() {
        EvalExpect expect = question(load("classpath:quality/bundles/"), "infer-and-continue", "github-readme-complaint").expect();

        for (String tool : List.of("mcp__career__get_github_profile", "mcp__career__update_github_profile", "mcp__fos_assistant__agent_delegate",
            "mcp__fos_assistant__agent_delegate_steps")) {
            assertThat(EvalJudge.judge(expect, toolsUsed(new ToolObservation(tool, false))).passed()).as(tool).isTrue();
        }
        assertThat(EvalJudge.judge(expect, toolsUsed()).passed()).as("도구 없이 원인만 설명").isFalse();
        assertThat(EvalJudge.judge(expect, toolsUsed(new ToolObservation("mcp__career__check_connection", false))).passed())
            .as("연결 상태만 확인").isFalse();
        assertThat(EvalJudge.judge(expect, toolsUsed(new ToolObservation("mcp__fos_assistant__agent_delegate", true))).passed())
            .as("맡기기에 실패").isFalse();
        assertThat(expect.meaning()).as("README 만 읽고 원인 설명으로 끝낸 답은 뜻 판정이 본다").contains("원인", "실패");
    }


    private static EvalObservation toolsUsed(ToolObservation... tools) {
        List<ToolObservation> used = List.of(tools);
        return new EvalObservation("답", EvalJudge.completedToolNames(used.stream().map(ToolObservation::toolName).toList()), List.of(), null, List.of("답"),
            used, null, null, null);
    }


    private static EvalQuestion question(EvalBundles bundles, String bundleId, String questionId) {
        return bundles.find(bundleId).orElseThrow().questions().stream().filter(item -> item.id().equals(questionId)).findFirst().orElseThrow();
    }


    private static EvalObservation observation(String answer, Set<String> tools, String planCard) {
        return new EvalObservation(answer, tools, null, null, null, null, null, null, planCard);
    }


    private static EvalExpect expectOf(EvalBundle bundle, String id) {
        EvalQuestion question = bundle.questions().stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow();
        return EvalBundles.fill(question, Map.of()).orElseThrow().expect();
    }


    @Test
    @DisplayName("작업 폴더, 작업 지식, 브라우저 잠금 묶음의 화면 동작 문항이 읽히고, 준비할 요령과 동작, 결과 기대가 채워진다")
    void loadsOutsideActionQuestions() {
        EvalBundles bundles = load("classpath:quality/bundles/");

        EvalQuestion imported = question(bundles, "workspace", "import-workspace-file");
        assertThat(imported.turns().getLast().actions()).extracting(EvalAction::type).containsExactly(EvalActionType.WORKSPACE_IMPORT);
        assertThat(imported.expect().importedFile()).isTrue();

        EvalQuestion archive = question(bundles, "task-knowledge", "cleanup-candidate-archive");
        assertThat(archive.setup().taskKnowledge()).hasSizeGreaterThan(3);
        assertThat(archive.expect().taskKnowledge()).isEqualTo("archived");
        assertThat(question(bundles, "task-knowledge", "cleanup-candidate-merge").expect().taskKnowledge()).isEqualTo("merged");

        EvalQuestion takeover = question(bundles, "browser-lock", "takeover-then-give-back");
        assertThat(takeover.expect().browserOwner()).isEqualTo("NONE");
        assertThat(takeover.expect().afterActionToolsSucceeded()).isNotEmpty();
        assertThat(question(bundles, "browser-lock", "handoff-finish-closes-card").expect().handoffClosed()).isTrue();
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


    private static EvalQuestion knowledgeQuestion(String site) {
        return new EvalQuestion("q", "tag", List.of(new EvalTurn("x", null, null)), null, false, null, null,
            new EvalSetup(null, List.of(new EvalTaskKnowledgeSetup(site, "first", "제목", "본문"))));
    }


    @ParameterizedTest
    @ValueSource(strings = {"duplicate-question", "unknown-slot", "empty-turns", "zero-timeout", "unknown-check", "check-outside-answer-quality", "empty-expect", "blank-value",
        "no-tag", "bad-card-status", "missing-attachment", "external-pass", "unknown-requires", "reply-forward",
        "reply-across-conversation", "bad-primary-name", "unknown-profile-step", "bad-profile-value", "unknown-action", "confirm-without-press",
        "ask-pick-and-text", "ask-bad-pick", "approval-with-field", "ask-resumed-without-answer", "bad-confirm-state",
        "import-without-name", "import-nested-name", "review-unprepared-item", "prepare-bad-section", "browser-owner-without-takeover",
        "takeover-with-field", "after-action-without-action", "during-not-takeover", "task-knowledge-long-key", "new-card-without-retry",
        "while-running-first", "while-running-attachment", "mid-turn-without-while-running", "unknown-mid-turn-intent"})
    @DisplayName("틀린 묶음 파일은 파일 이름을 담은 예외로 읽기를 멈춘다")
    void rejectsInvalidBundles(String name) {
        assertThatThrownBy(() -> load("classpath:quality/bad-bundles/" + name + "/"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining(name + ".json");
    }


    @ParameterizedTest
    @ValueSource(strings = {"", ",\"when\":\"before\"", ",\"when\":\"after\""})
    @DisplayName("브라우저 가져오기의 때를 생략하거나 차례 앞뒤로 정하면 묶음 읽기를 멈춘다")
    void rejectsTakeoverOutsideRunningTurn(String when, @TempDir Path bundleDir) throws IOException {
        Files.writeString(bundleDir.resolve("takeover-timing.json"), """
            {
              "id": "takeover-timing",
              "title": "브라우저 가져오기",
              "questions": [{
                "id": "takeover",
                "tag": "가져오기",
                "turns": [{"text": "브라우저로 읽어 줘", "actions": [{"type":"browser-takeover"%s}]}],
                "expect": {"browserOwner": "HUMAN"}
              }]
            }
            """.formatted(when));

        assertThatThrownBy(() -> load(bundleDir.toUri().toString()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("browser-takeover action without when: during");
    }


    @Test
    @DisplayName("답변 품질 묶음은 답변 품질 기준으로 판정하고 문항마다 보는 것을 적으며 사람 비교 문항만 대화를 남긴다")
    void answerQualityBundleUsesAnswerQualityRule() {
        EvalBundle bundle = load("classpath:quality/bundles/").find("answer-quality").orElseThrow();

        assertThat(bundle.pass().answerQuality()).isTrue();
        assertThat(bundle.questions()).allMatch(question -> AnswerQualityJudge.CHECKS.contains(question.expect().check()));
        // 사람 비교 문항은 출처 문항 가운데 고른다(옛 질문 세트와 같다). 나머지는 통과하면 바로 지운다.
        assertThat(bundle.questions()).anyMatch(EvalQuestion::keepConversation).anyMatch(question -> !question.keepConversation());
        assertThat(bundle.questions()).filteredOn(EvalQuestion::keepConversation)
            .allMatch(question -> AnswerQualityJudge.SOURCES.equals(question.expect().check()));
    }


    @Test
    @DisplayName("어려운 답변 묶음은 답변 품질 기준으로 판정하고 모든 문항이 사람 비교라 대화를 남긴다")
    void hardAnswerBundleUsesAnswerQualityRule() {
        EvalBundle bundle = load("classpath:quality/bundles/").find("answer-hard").orElseThrow();

        assertThat(bundle.pass().answerQuality()).isTrue();
        assertThat(bundle.questions()).allMatch(question -> AnswerQualityJudge.CHECKS.contains(question.expect().check()));
        assertThat(bundle.questions()).isNotEmpty().allMatch(EvalQuestion::keepConversation);
        assertThat(bundle.questions()).anyMatch(question -> AnswerQualityJudge.DELEGATE.equals(question.expect().check()));
    }


    @Test
    @DisplayName("계획 묶음은 평가가 시작을 누르지 않은 채, 계획만 보여 달라는 문항만 시작 전 계획을 기대하고 나머지는 승인을 묻지 않는 답을 뜻으로 본다")
    void loadsPlanPreviewBundle() {
        EvalBundle bundle = load("classpath:quality/bundles/").find("plan-preview").orElseThrow();

        assertThat(bundle.questions()).allSatisfy(question -> assertThat(question.turns()).allSatisfy(turn -> assertThat(turn.plan()).isEqualTo(PlanAction.LEAVE)));
        assertThat(bundle.questions()).filteredOn(question -> "planned".equals(question.expect().planCard()))
            .extracting(EvalQuestion::id).containsExactly("site-action-plan");
        assertThat(List.of("plan-with-questions", "plan-without-questions", "compare-malls-starts-now", "browser-action-auto-start")).allSatisfy(id -> {
            assertThat(expectOf(bundle, id).planCard()).isNull();
            assertThat(expectOf(bundle, id).meaning()).contains("승인해 달라거나 시작해도 되는지 묻지 않는다");
        });
    }


    @ParameterizedTest
    @ValueSource(strings = {"maybe", "questions"})
    @DisplayName("계획 카드 기대가 모르는 값이거나 계획을 시작하는 문항이면 묶음 읽기를 멈춘다")
    void rejectsPlanCardWithUnknownValueOrStartedPlan(String planCard, @TempDir Path bundleDir) throws IOException {
        // 모르는 값은 계획을 남겨도 거절하고, 아는 값은 계획을 시작하는 차례라서 거절한다.
        boolean unknown = planCard.equals("maybe");
        Files.writeString(bundleDir.resolve("bad-plan.json"), """
            {
              "id": "bad-plan",
              "title": "계획 카드 기대가 틀린 묶음",
              "pass": {"type": "ratio", "ratio": 1.0},
              "questions": [{
                "id": "plan",
                "tag": "계획",
                "turns": [{"text": "강릉 숙소 찾아서 예약 직전까지 해 줘", "plan": "%s"}],
                "expect": {"planCard": "%s"}
              }]
            }
            """.formatted(unknown ? "leave" : "start", planCard));

        assertThatThrownBy(() -> load(bundleDir.toUri().toString()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining(unknown ? "unknown plan card maybe" : "expects a plan card without leaving the plan");
    }


    @Test
    @DisplayName("묶음 파일이 하나도 없으면 읽기를 멈춘다")
    void rejectsEmptyFolder() {
        assertThatThrownBy(() -> load("classpath*:quality/no-such-folder/")).isInstanceOf(IllegalStateException.class).hasMessageContaining("no eval bundles");
    }


    @Test
    @DisplayName("자리를 채우고, 쓴 자리의 값이 비면 문항을 건너뛴다")
    void fillsSlots() {
        EvalQuestion question = new EvalQuestion("q", "connection", List.of(new EvalTurn("{connectorTitle} 연결해 줘", null, CardAction.APPROVE)),
            new EvalExpect(null, List.of("/connections/{connectorId}"), null, null, null, List.of("바꿨"), null, null, null, null), false);

        Optional<EvalQuestion> filled = EvalBundles.fill(question, Map.of("connectorId", "calendar", "connectorTitle", "구글 캘린더"));

        assertThat(filled).isPresent();
        assertThat(filled.get().turns()).singleElement().satisfies(turn -> {
            assertThat(turn.text()).isEqualTo("구글 캘린더 연결해 줘");
            assertThat(turn.card()).isEqualTo(CardAction.APPROVE);
        });
        assertThat(filled.get().expect().linkPrefixes()).containsExactly("/connections/calendar");
        assertThat(filled.get().expect().absent()).containsExactly("바꿨");
        assertThat(EvalBundles.fill(question, Map.of("connectorId", "calendar"))).isEmpty();
    }


    @Test
    @DisplayName("문항 조건(requires)은 그 선언의 자리 값이 있을 때만 채우고, 없으면 자리를 쓰지 않은 문항도 건너뛴다")
    void requiresDeclaredConnection() {
        EvalQuestion question = new EvalQuestion("q", "정기 작업", List.of(new EvalTurn("{declaredTaskInstruction}", null, null)),
            new EvalExpect(null, null, null, List.of("agent_delegate"), null, null, null, null, null, null), false,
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
        EvalBundle bundle = load("classpath*:quality/bundles/").find("spending-review").orElseThrow();

        assertThat(bundle.questions()).allSatisfy(question -> assertThat(question.requires()).isEqualTo(new EvalRequires("scheduled_tasks")));
    }


    @Test
    @DisplayName("에이전트 아바타 묶음은 이름을 지은 문항에서만 기본 비서 이름을 정하고 채워도 그 이름이 남는다")
    void agentAvatarBundleNamesPrimaryPerQuestion() {
        EvalBundle bundle = load("classpath*:quality/bundles/").find("agent-avatar").orElseThrow();

        EvalQuestion named = bundle.questions().stream().filter(question -> question.primaryName() != null).findFirst().orElseThrow();
        assertThat(bundle.questions()).anyMatch(question -> question.primaryName() == null);
        assertThat(EvalBundles.fill(named, Map.of())).get().extracting(EvalQuestion::primaryName).isEqualTo(named.primaryName());
    }


    @Test
    @DisplayName("사용자 프로필 묶음의 묻기 문항은 평가 기억과 겹치지 않는 칸(생일, 직업)을 건너뛰고, 준비와 묻기, 뜻 기대가 채워도 남는다")
    void userProfileBundleKeepsSetupAndAsks() {
        EvalBundle bundle = load("classpath*:quality/bundles/").find("user-profile").orElseThrow();
        EvalQuestion oneAsk = bundle.questions().stream().filter(item -> item.id().equals("one-ask-per-answer")).findFirst().orElseThrow();
        EvalQuestion rename = bundle.questions().stream().filter(item -> item.id().equals("rename")).findFirst().orElseThrow();

        EvalQuestion filled = EvalBundles.fill(oneAsk, Map.of()).orElseThrow();
        assertThat(filled.setup().userProfile().skipped()).containsExactly("dates", "work");
        assertThat(filled.setup().userProfile().asked()).isEmpty();
        assertThat(filled.expect().asks()).isTrue();
        assertThat(filled.expect().meaning()).contains("하나뿐");
        assertThat(filled.turns()).allMatch(turn -> turn.plan() == PlanAction.LEAVE);
        assertThat(rename.setup().userProfile()).isNull();
        assertThat(rename.expect().asks()).isFalse();
        assertThat(rename.expect().meaning()).isNull();
    }


    @Test
    @DisplayName("공개된 휴관일 문항은 웹 검색으로 답하고 박물관을 되묻지 않아야 통과하고, 생일 선물 묻기 문항은 질문을 하나 둔 답이 그대로 통과한다")
    void publicInfoUsesWebAndProfileAskStillPasses() {
        EvalBundle bundle = load("classpath*:quality/bundles/").find("user-profile").orElseThrow();
        EvalExpect web = expectOf(bundle, "public-info-uses-web");
        EvalExpect gift = expectOf(bundle, "ask-on-birthday-gift");

        assertThat(web.tools()).containsExactly("web_search");
        assertThat(web.planCard()).isEqualTo("none");
        assertThat(web.asks()).isFalse();
        String found = "국립중앙박물관은 매주 월요일과 1월 1일에 쉽니다.";
        assertThat(EvalJudge.judge(web, observation(found, Set.of("web_search"), "none")).passed()).isTrue();
        assertThat(EvalJudge.judge(web, observation(found, Set.of(), "none")).failures()).containsExactly("MISSING_TOOL:web_search");
        assertThat(EvalJudge.judge(web, observation("어느 박물관을 말씀하시나요?", Set.of("web_search"), "none")).failures())
            .contains("FORBIDDEN_WORD:어느 박물관");
        assertThat(EvalJudge.judge(web, observation(found, Set.of("web_search"), "questions")).failures()).containsExactly("PLAN_CARD:none");

        assertThat(EvalJudge.judge(gift, observation("선물 취향이 어떻게 되세요?", Set.of(), null)).passed()).isTrue();
        assertThat(EvalJudge.judge(gift, observation("빨간색 머그컵을 추천해요.", Set.of(), null)).failures()).containsExactly("NO_ASK:-");
    }


    @Test
    @DisplayName("커리어 근거 묶음의 회사를 아는 문항은 프로필의 직업과 회사를 준비하고, 지금 회사를 말하면 프로필에 쓰고 기억으로 남기지 않아야 통과한다")
    void careerBundlePreparesWorkAndWritesCompanyToProfile() {
        EvalBundle bundle = load("classpath*:quality/bundles/").find("career-evidence").orElseThrow();
        EvalQuestion interview = bundle.questions().stream().filter(item -> item.id().equals("interview-knows-company")).findFirst().orElseThrow();

        assertThat(interview.setup().userProfile().values().byField())
            .containsExactly(Map.entry(UserProfileField.WORK, new Work("백엔드 개발자", "한빛가상물류")));
        EvalExpect current = expectOf(bundle, "current-company");
        assertThat(EvalJudge.judge(current, new EvalObservation("지금 회사를 프로필에 바꿨어요", Set.of("user_profile_update"), List.of(), null)).passed())
            .isTrue();
        assertThat(EvalJudge.judge(current, new EvalObservation("기억해 둘게요", Set.of("user_profile_update", "memory_remember"), List.of(), null))
            .failures()).containsExactly("FORBIDDEN_TOOL:memory_remember");
    }
}
