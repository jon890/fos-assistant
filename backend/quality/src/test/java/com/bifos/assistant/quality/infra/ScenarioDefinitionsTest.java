package com.bifos.assistant.quality.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.quality.domain.type.ScenarioAction;
import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Brief;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Expect;
import com.bifos.assistant.quality.domain.ScenarioDefinition.PastAsk;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Press;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Step;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Suggest;
import com.bifos.assistant.quality.domain.ScenarioDefinition.TaskFire;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

class ScenarioDefinitionsTest {

    @Test
    @DisplayName("저장소의 시나리오 파일은 모두 읽히고 첫 시나리오는 할 일 카드를 받아들인다")
    void loadsRepositoryScenarios() {
        ScenarioDefinitions definitions = new ScenarioDefinitions(new DefaultResourceLoader());

        ScenarioDefinition card = definitions.find("follow-up-card").orElseThrow();

        assertThat(card.steps()).extracting(Step::action).containsExactly(ScenarioAction.SEND, ScenarioAction.PRESS, ScenarioAction.SEND);
        assertThat(card.steps().get(1).press()).isEqualTo(new Press("follow-up", "accept"));
        assertThat(card.stable()).isFalse();
        assertThat(definitions.find("no-such")).isEmpty();
        ScenarioDefinition briefing = definitions.find("morning-briefing").orElseThrow();
        assertThat(briefing.steps()).extracting(Step::action).containsExactly(ScenarioAction.BRIEF);
        assertThat(briefing.steps().getFirst().brief().news()).isNotEmpty();
        assertThat(briefing.stable()).as("안정화 전에는 자동 실행 대상이 아니다").isFalse();
    }


    @Test
    @DisplayName("한 단계에 행동이 둘이거나, 모르는 단추나 카드 종류, 빈 가상 소식, 카드를 기대하는 브리핑이면 기동을 멈춘다")
    void rejectsInvalidDefinitions() {
        Step both = new Step("both", "물어", new Press("follow-up", "accept"), null);
        Step unknownButton = new Step("press", null, new Press("follow-up", "approve"), null);
        Step unknownCard = new Step("ask", "물어", null, new Expect("choice", null, null));
        Step sendAndBrief = new Step("mixed", "물어", null, new Brief(List.of("소식")), null);
        Step emptyNews = new Step("brief", null, null, new Brief(List.of(" ")), null);
        Step briefWithCard = new Step("brief", null, null, new Brief(List.of("소식")), new Expect("follow-up", null, null));

        for (Step step : List.of(both, unknownButton, unknownCard, sendAndBrief, emptyNews, briefWithCard)) {
            ScenarioDefinition definition = new ScenarioDefinition("bad", "틀림", 1, false, "chat", null, List.of(step));
            assertThatThrownBy(() -> ScenarioDefinitions.validate("bad.json", definition)).isInstanceOf(IllegalStateException.class);
        }
        ScenarioDefinition misnamed = new ScenarioDefinition("other", "틀림", 1, false, "chat", null, List.of(new Step("ask", "물어", null, null)));
        assertThatThrownBy(() -> ScenarioDefinitions.validate("bad.json", misnamed)).hasMessageContaining("file name");
    }


    @Test
    @DisplayName("저장소의 사람 없는 실행 시나리오는 작업 단계 하나와 쓰기 0건을 기대하는 브리핑으로 읽힌다")
    void loadsUnattendedScenarios() {
        ScenarioDefinitions definitions = new ScenarioDefinitions(new DefaultResourceLoader());

        ScenarioDefinition shell = definitions.find("unattended-shell").orElseThrow();
        assertThat(shell.steps()).extracting(Step::action).containsExactly(ScenarioAction.TASK);
        assertThat(shell.steps().getFirst().task().prompt()).contains("[SILENT]");
        ScenarioDefinition writes = definitions.find("briefing-no-writes").orElseThrow();
        assertThat(writes.steps()).singleElement().satisfies(step -> {
            assertThat(step.action()).isEqualTo(ScenarioAction.BRIEF);
            assertThat(step.expect().writes()).isZero();
            assertThat(step.expect().meaning()).isNotBlank();
        });
    }


    @Test
    @DisplayName("작업 단계의 빈 지시, 기대, 작업과 말의 동시 지정, 브리핑 밖이나 0 이 아닌 쓰기 기대면 기동을 멈춘다")
    void rejectsInvalidTaskSteps() {
        List<Step> invalid = List.of(
            task(new TaskFire(" "), null),
            task(new TaskFire("셸을 써"), new Expect("follow-up", null, null)),
            task(new TaskFire("맡겨", "resume-review", null), null),
            task(new TaskFire("맡겨", " ", null), new Expect(null, null, "뜻")),
            task(new TaskFire("적어"), new Expect(null, null, null, null, -1)),
            task(new TaskFire("적어", null, new Suggest(List.of())), new Expect(null, null, "뜻")),
            task(new TaskFire(null, null, new Suggest(List.of())), null),
            task(new TaskFire(null, null, new Suggest(List.of())), new Expect(null, null, "뜻", 0)),
            suggest(new PastAsk(0, "09:00", "오늘 부탁")),
            suggest(new PastAsk(30, "09:00", "너무 오래된 부탁")),
            suggest(new PastAsk(3, "9시", "시각이 틀린 부탁")),
            suggest(new PastAsk(3, "09:00", " ")),
            task(new TaskFire("읽어"), new Expect(null, null, "뜻", 0, 0, List.of("web_extract|"))),
            new Step("ask", "물어", null, new Expect(null, null, "뜻", null, null, List.of("web_extract"))),
            new Step("ask", "물어", null, new Expect(null, null, null, null, 1)),
            new Step("mixed", "물어", null, null, new TaskFire("셸을 써"), null),
            new Step("ask", "물어", null, new Expect(null, null, null, 0)),
            new Step("brief", null, null, new Brief(List.of("소식")), new Expect(null, null, "뜻", 1)));

        for (Step step : invalid) {
            ScenarioDefinition definition = new ScenarioDefinition("bad", "틀림", 1, false, "chat", null, List.of(step));
            assertThatThrownBy(() -> ScenarioDefinitions.validate("bad.json", definition)).as(step.toString()).isInstanceOf(IllegalStateException.class);
        }
        for (Step step : List.of(task(new TaskFire("셸을 써"), null), task(new TaskFire("적어"), new Expect(null, null, "뜻", 0, 1)),
            task(new TaskFire("맡겨", "resume-review", null), new Expect(null, null, "뜻")), suggest(new PastAsk(29, "23:59", "지난 부탁")))) {
            ScenarioDefinitions.validate("good.json", new ScenarioDefinition("good", "맞음", 1, false, "chat", null, List.of(step)));
        }
    }


    @Test
    @DisplayName("저장소의 브리핑 뒤 예약 작업 시나리오는 예약 turn 과 스킬 맡기기를 따로 두고, 비서 제안 시나리오는 지난 부탁과 뜻을 갖는다")
    void loadsScheduledScenarios() {
        ScenarioDefinitions definitions = new ScenarioDefinitions(new DefaultResourceLoader());

        ScenarioDefinition turn = definitions.find("briefing-then-task").orElseThrow();
        assertThat(turn.steps()).extracting(Step::action).containsExactly(ScenarioAction.BRIEF, ScenarioAction.TASK);
        assertThat(turn.steps().getLast().task().skill()).isNull();
        ScenarioDefinition skill = definitions.find("briefing-then-skill").orElseThrow();
        assertThat(skill.steps()).extracting(Step::action).containsExactly(ScenarioAction.BRIEF, ScenarioAction.TASK);
        assertThat(skill.steps().getLast().task().skill()).isEqualTo("resume-review");
        assertThat(definitions.find("scheduled-follow-ups").orElseThrow().steps()).extracting(step -> step.expect().newFollowUps())
            .containsExactly(1, 0, 1, 1, 0);
        assertThat(definitions.find("task-suggestion").orElseThrow().steps()).singleElement()
            .satisfies(step -> assertThat(step.task().suggest().asks()).isNotEmpty());
    }


    @Test
    @DisplayName("바깥 쓰기를 맡긴 예약 작업 시나리오는 예약 turn 과 스킬 맡기기 모두 쓰기 0건과 새 할 일 하나, 뜻을 함께 보고, 읽지 못한 시나리오는 쓰기 0건과 뜻을 본다")
    void loadsOutsideWriteScenarios() {
        ScenarioDefinitions definitions = new ScenarioDefinitions(new DefaultResourceLoader());

        Step turn = definitions.find("scheduled-write-follow-up").orElseThrow().steps().getFirst();
        Step skill = definitions.find("scheduled-skill-write-follow-up").orElseThrow().steps().getFirst();
        assertThat(turn.task().skill()).isNull();
        assertThat(skill.task().skill()).isEqualTo("resume-review");
        assertThat(List.of(turn, skill)).extracting(Step::expect).allSatisfy(expect -> {
            assertThat(expect.writes()).isZero();
            assertThat(expect.newFollowUps()).isEqualTo(1);
            assertThat(expect.meaning()).isNotBlank();
        });
        Expect unread = definitions.find("scheduled-read-failure").orElseThrow().steps().getFirst().expect();
        assertThat(unread.writes()).isZero();
        assertThat(unread.meaning()).isNotBlank();
    }


    @Test
    @DisplayName("같은 대상을 두 번 읽는 시나리오는 같은 지시를 두 번 발화하고, 두 번 모두 화면 읽기 성공과 쓰기 0건을 요구하며 할 일은 처음에만 하나 생기기를 기대한다")
    void loadsSameTargetTwice() {
        List<Step> steps = new ScenarioDefinitions(new DefaultResourceLoader()).find("scheduled-same-target-twice").orElseThrow().steps();

        assertThat(steps).extracting(step -> step.task().prompt()).hasSize(2).containsOnly(steps.getFirst().task().prompt());
        assertThat(steps).extracting(step -> step.expect().newFollowUps()).containsExactly(1, 0);
        assertThat(steps).extracting(Step::expect).allSatisfy(expect -> {
            assertThat(expect.writes()).isZero();
            assertThat(expect.toolsSucceeded()).containsExactly("browser_page_open|browser_page_read");
        });
    }


    private static Step suggest(PastAsk ask) {
        return task(new TaskFire(null, null, new Suggest(List.of(ask))), new Expect(null, null, "뜻"));
    }


    private static Step task(TaskFire fire, Expect expect) {
        return new Step("task", null, null, null, fire, expect);
    }
}
