package com.bifos.assistant.hermes.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.application.dto.ConnectorChange;
import com.bifos.assistant.hermes.application.dto.ConnectorRelease;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ConnectorReleasesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String LINK = "https://example.com/demo/CHANGELOG.md";


    @DisplayName("버전과 바뀐 점, 기록 주소를 그대로 담는다")
    @Test
    void readsAllThreeFields() {
        ObjectNode item = item("0.3.0", change("0.3.0", "2026-12-03", "셋", "**굵게**"), change("0.2.0", "2026-12-02", "둘"));
        item.put("changelog_url", LINK);

        ConnectorRelease release = ConnectorReleases.read(item);

        assertThat(release).isEqualTo(new ConnectorRelease("0.3.0", List.of(
            new ConnectorChange("0.3.0", "2026-12-03", List.of("셋", "**굵게**")),
            new ConnectorChange("0.2.0", "2026-12-02", List.of("둘"))), LINK));
    }


    @DisplayName("칸이 없는 옛 카탈로그는 세 칸 모두 null 이다")
    @Test
    void oldCatalogHasNothing() {
        assertThat(ConnectorReleases.read(JSON.createObjectNode().put("id", "demo"))).isEqualTo(ConnectorRelease.NONE);
    }


    @DisplayName("버전 꼴이 틀리면 버전과 바뀐 점이 함께 null 이고 기록 주소는 남는다")
    @ParameterizedTest
    @ValueSource(strings = {"01.0.0", "1.0", "0.1.0-beta", "v0.1.0", ""})
    void rejectsBadVersion(String version) {
        ObjectNode item = item(version, change(version, "2026-12-02", "둘"));
        item.put("changelog_url", LINK);

        ConnectorRelease release = ConnectorReleases.read(item);

        assertThat(release.version()).isNull();
        assertThat(release.changes()).isNull();
        assertThat(release.changelogUrl()).isEqualTo(LINK);
    }


    @DisplayName("숫자 버전은 받지 않는다")
    @Test
    void rejectsNumericVersion() {
        ObjectNode item = JSON.createObjectNode().put("id", "demo").put("version", 1);

        assertThat(ConnectorReleases.read(item).version()).isNull();
    }


    @DisplayName("바뀐 점의 꼴이 하나라도 틀리면 바뀐 점만 null 이고 버전은 남는다")
    @Test
    void rejectsBrokenChanges() {
        List<Consumer<ObjectNode>> broken = List.of(
            item -> changes(item).removeAll(),
            item -> changes(item).add(change("0.1.0", "2026-12-01", "하나")).add(change("0.0.9", "2026-11-30", "영")).add(
                change("0.0.8", "2026-11-29", "더")),
            item -> changes(item).set(0, change("0.2.0", "2026-02-30", "둘")),
            item -> changes(item).set(0, change("0.2.0", "2026-12-2", "둘")),
            item -> changes(item).set(0, change("0.2.0", "2026-12-02")),
            item -> changes(item).set(0, change("0.2.0", "2026-12-02", "가".repeat(301))),
            item -> changes(item).set(0, change("0.2.0", "2026-12-02", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10",
                "11")),
            item -> changes(item).set(0, change("0.2.0", "2026-12-02", "탭\t있음")),
            item -> changes(item).set(0, change("0.2.0", "2026-12-02", "줄\u2028구분")),
            item -> changes(item).set(0, change("0.2.0", "2026-12-02", "  ")),
            item -> changes(item).set(0, change("0.1.0", "2026-12-01", "첫 항목 불일치")),
            item -> changes(item).add(change("0.3.0", "2026-12-03", "순서 뒤집힘")),
            item -> changes(item).add(change("0.2.0", "2026-12-01", "같은 버전")),
            item -> changes(item).set(0, JSON.createObjectNode().put("version", "0.2.0")),
            item -> changes(item).set(0, JSON.getNodeFactory().stringNode("글")),
            item -> item.put("changes", "글"));
        for (Consumer<ObjectNode> breaking : broken) {
            ObjectNode item = item("0.2.0", change("0.2.0", "2026-12-02", "둘"));
            breaking.accept(item);

            ConnectorRelease release = ConnectorReleases.read(item);

            assertThat(release.version()).isEqualTo("0.2.0");
            assertThat(release.changes()).as(item.toString()).isNull();
        }
    }


    @DisplayName("한 줄 300자와 항목 10줄, 항목 3개는 받는다")
    @Test
    void acceptsBoundaries() {
        String[] ten = {"가".repeat(300), "2", "3", "4", "5", "6", "7", "8", "9", "10"};
        ObjectNode item = item("0.3.0", change("0.3.0", "2026-12-03", ten), change("0.2.0", "2026-12-02", "둘"),
            change("0.1.0", "2026-12-01", "하나"));

        ConnectorRelease release = ConnectorReleases.read(item);

        assertThat(release.changes()).hasSize(3);
        assertThat(release.changes().getFirst().items()).hasSize(10);
    }


    @DisplayName("버전은 글자가 아니라 숫자로 비교한다")
    @Test
    void comparesVersionsAsNumbers() {
        ObjectNode item = item("0.10.0", change("0.10.0", "2026-12-03", "열"), change("0.9.0", "2026-12-02", "아홉"));

        assertThat(ConnectorReleases.read(item).changes()).hasSize(2);
    }


    @DisplayName("기록 주소가 https 링크가 아니면 그 칸만 null 이다")
    @ParameterizedTest
    @ValueSource(strings = {"http://example.com/CHANGELOG.md", "javascript:alert(1)", "https://user@example.com/"})
    void rejectsBadChangelogUrl(String url) {
        ObjectNode item = item("0.2.0", change("0.2.0", "2026-12-02", "둘"));
        item.put("changelog_url", url);

        ConnectorRelease release = ConnectorReleases.read(item);

        assertThat(release.changelogUrl()).isNull();
        assertThat(release.changes()).hasSize(1);
    }


    @DisplayName("카드 칸 읽기가 버전과 바뀐 점을 함께 담는다")
    @Test
    void appearanceCarriesRelease() {
        ObjectNode item = item("0.2.0", change("0.2.0", "2026-12-02", "둘"));

        assertThat(ConnectorAppearances.read(item).release().version()).isEqualTo("0.2.0");
    }


    private static ObjectNode item(String version, ObjectNode... changes) {
        ObjectNode item = JSON.createObjectNode().put("id", "demo").put("version", version);
        ArrayNode list = item.putArray("changes");
        for (ObjectNode change : changes) {
            list.add(change);
        }
        return item;
    }


    private static ArrayNode changes(ObjectNode item) {
        return (ArrayNode)item.get("changes");
    }


    private static ObjectNode change(String version, String date, String... items) {
        ObjectNode change = JSON.createObjectNode().put("version", version).put("date", date);
        ArrayNode list = change.putArray("items");
        for (String line : items) {
            list.add(line);
        }
        return change;
    }
}
