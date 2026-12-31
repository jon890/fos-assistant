package com.bifos.assistant.hermes.infra.client;

import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.testsupport.HermesInterimWire;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hermes v0.21.0 이 실행 스트림으로 보내는 사건 하나를 우리 형태로 옮기는 것을 검사한다.
 *
 * <p>실행 상태 응답의 형태는 {@link RealHermesResponseShapeTest} 가 갖는다. 여기는 스트림 사건만 본다.
 */
class HermesRunEventStreamTest {
    @Test
    @DisplayName("단일 위임의 완료 아닌 미지 도구 사건은 성공 표시가 있어도 변환에서 안내 원문을 가린다")
    void unknownDelegateEventCannotExposeGuidance() {
        var mapper = JsonMapper.builder().build();
        var event = HermesRunEventStream.toRunEvent(mapper.readTree("""
            {"event":"tool.progress","tool":"agent_delegate","error":false,"preview":"합성 비공개 안내","text":"합성 비공개 안내"}
            """));
        assertThat(event.detail()).isNull();
        assertThat(event.text()).isNull();
    }


    @Test
    @DisplayName("검색어와 민감 제목은 일반 이름과 MCP 이름의 시작 완료 실패 사건에 남지 않는다")
    void hidesMemorySearchDetailInEveryEvent() {
        for (String tool : List.of("memory_search", "mcp__fos_assistant__memory_search")) {
            for (String type : List.of("tool.started", "tool.completed", "tool.failed")) {
                HermesRunEvent event = parse("{\"data\":{\"event\":\"" + type + "\",\"tool\":\"" + tool
                    + "\",\"preview\":\"합성검색어\",\"detail\":\"합성민감제목\",\"result\":{\"items\":[\"합성본문\"]}}}");
                assertThat(event.detail()).isNull();
                assertThat(event.toolName()).isEqualTo(tool);
                assertThat(event.toString()).doesNotContain("합성검색어", "합성민감제목", "합성본문");
            }
        }
        for (String field : List.of("preview", "detail", "result", "delta", "text", "output")) {
            HermesRunEvent event = parse("{\"event\":\"tool.failed\",\"tool\":\"memory_search\",\"" + field + "\":\"합성민감표식\"}");
            assertThat(event.toString()).doesNotContain("합성민감표식");
        }
    }


    @Test
    @DisplayName("지난 대화 도구는 검색어와 발췌, 본문을 시작 완료 실패 사건의 어느 칸에도 남기지 않고 도구 이름만 남긴다")
    void hidesPastConversationContentInEveryEvent() {
        for (String tool : List.of("conversation_search", "conversation_read", "mcp__fos_assistant__conversation_search", "mcp__fos_assistant__conversation_read")) {
            for (String type : List.of("tool.started", "tool.completed", "tool.failed")) {
                for (String field : List.of("preview", "detail", "result", "delta", "text", "output", "error")) {
                    HermesRunEvent event = parse("{\"event\":\"" + type + "\",\"tool\":\"" + tool + "\",\"" + field + "\":\"합성지난대화\"}");
                    assertThat(event.toolName()).isEqualTo(tool);
                    assertThat(event.toString()).as(tool + " " + type + " " + field).doesNotContain("합성지난대화");
                }
            }
        }
    }


    @Test
    @DisplayName("예약 작업 읽기는 작업 이름과 지시문, 시작 글을 시작 완료 실패 사건의 어느 칸에도 남기지 않고 도구 이름만 남긴다")
    void hidesTaskInstructionInEveryEvent() {
        for (String tool : List.of("task_list", "mcp__fos_assistant__task_list", "task_read", "mcp__fos_assistant__task_read")) {
            for (String type : List.of("tool.started", "tool.completed", "tool.failed")) {
                for (String field : List.of("preview", "detail", "result", "delta", "text", "output", "error")) {
                    for (String wire : List.of(
                        "{\"event\":\"" + type + "\",\"tool\":\"" + tool + "\",\"" + field + "\":\"합성지시문\"}",
                        "{\"data\":{\"event\":\"" + type + "\",\"tool\":\"" + tool + "\",\"" + field + "\":{\"instruction\":\"합성지시문\"}}}")) {
                        HermesRunEvent event = parse(wire);
                        assertThat(event.toolName()).isEqualTo(tool);
                        assertThat(event.toString()).as(wire).doesNotContain("합성지시문");
                    }
                }
            }
        }
    }


    @Test
    @DisplayName("기억 지우기와 종류 붙이기 도구는 일반 이름과 MCP 이름의 시작 완료 실패 사건에 인자와 결과를 남기지 않고 오류 글도 남기지 않는다")
    void hidesMemoryForgetContentInEveryEvent() {
        var mapper = JsonMapper.builder().build();
        String marker = "SYNTHETIC_REMAINING_CONTENT_4471";
        for (String tool : List.of("memory_forget", "mcp__fos_assistant__memory_forget", "memory_set_kinds", "mcp__fos_assistant__memory_set_kinds")) {
            for (String event : List.of("tool.started", "tool.completed", "tool.failed")) {
                for (String field : List.of("preview", "detail", "result")) {
                    var root = mapper.createObjectNode().put("event", event).put("tool", tool).put(field, marker);
                    HermesRunEvent parsed = HermesRunEventStream.toRunEvent(root);
                    assertThat(parsed.toolName()).isEqualTo(tool);
                    assertThat(parsed.toString()).doesNotContain(marker);
                    assertThat(mapper.writeValueAsString(parsed)).doesNotContain(marker);
                }
            }
        }
        assertThat(WithheldToolContent.remembers("mcp__fos_assistant__memory_forget")).isTrue();
        assertThat(WithheldToolContent.withholdsErrorText("memory_forget")).isTrue();
        assertThat(WithheldToolContent.withholdsErrorText("mcp__fos_assistant__memory_set_kinds")).isTrue();
    }


    @Test
    @DisplayName("관찰 도구의 모든 사건 본문 칸은 root와 data에서 수집 전에 두 필드를 비운다")
    void suppressesBothObservationFieldsBeforeCreatingRunEvent() {
        var mapper = JsonMapper.builder().build();
        String marker = "SYNTHETIC_OCR_PRIVATE_6318";
        for (String tool : List.of(
            "list_media_observations",
            "record_media_observation",
            "mcp__fos_assistant__list_media_observations",
            "mcp__fos_assistant__record_media_observation")) {
            for (String event : List.of("tool.started", "tool.completed", "tool.failed")) {
                for (boolean nested : new boolean[] {false, true}) {
                    for (String field : List.of("preview", "detail", "result", "delta", "text", "output")) {
                        var root = mapper.createObjectNode();
                        var payload = nested ? root.putObject("data") : root;
                        payload.put("event", event).put("tool", tool).put(field, marker);
                        HermesRunEvent parsed = HermesRunEventStream.toRunEvent(root, ToolDetailScope.NONE);
                        assertThat(parsed.detail()).isNull();
                        assertThat(parsed.text()).isNull();
                        assertThat(parsed.toString()).doesNotContain(marker);
                        assertThat(mapper.writeValueAsString(parsed)).doesNotContain(marker);
                    }
                }
            }
        }
    }


    @Test
    @DisplayName("「내 브라우저」 탭 도구와 그 MCP 별칭은 시작과 끝 사건 모두 탭 제목과 주소를 남기지 않는다")
    void suppressesBrowserTabToolContent() {
        var mapper = JsonMapper.builder().build();
        String marker = "https://bank.example.com/account?id=SYNTH";
        for (String tool : List.of("browser_tabs", "browser_page_read", "browser_tab_close", "browser_tab_open", "browser_page_act", "browser_page_screenshot",
            "mcp__fos_assistant__browser_page_screenshot",
            "mcp__fos_assistant__browser_page_act", "mcp__fos_assistant__browser_tabs", "mcp__fos_assistant__browser_page_read", "mcp__fos_assistant__browser_tab_close", "mcp__fos_assistant__browser_tab_open")) {
            for (String event : List.of("tool.started", "tool.completed", "tool.failed")) {
                for (String field : List.of("preview", "detail", "result", "text")) {
                    var root = mapper.createObjectNode().put("event", event).put("tool", tool).put(field, marker);
                    HermesRunEvent parsed = HermesRunEventStream.toRunEvent(root, ToolDetailScope.NONE);
                    assertThat(parsed.detail()).as(tool + " " + event + " " + field).isNull();
                    assertThat(parsed.text()).isNull();
                    assertThat(mapper.writeValueAsString(parsed)).doesNotContain(marker);
                }
            }
        }
        assertThat(WithheldToolContent.withholdsErrorText("mcp__fos_assistant__browser_tabs")).isTrue();
        assertThat(WithheldToolContent.withholdsErrorText("browser_tab_closer")).isFalse();
    }


    @Test
    @DisplayName("맡은 에이전트의 보고 도구와 질문 카드 도구, 저장한 계좌 도구, 그 MCP 별칭은 시작과 끝 사건 모두 칸 값을 남기지 않는다")
    void suppressesReportToolContent() {
        var mapper = JsonMapper.builder().build();
        String marker = "dad.kim@example.com";
        for (String tool : List.of("agent_report", "mcp__fos_assistant__agent_report", "ask_user", "mcp__fos_assistant__ask_user",
            "account_list", "mcp__fos_assistant__account_list", "account_save", "mcp__fos_assistant__account_save", "account_card",
            "mcp__fos_assistant__account_card")) {
            for (String event : List.of("tool.started", "tool.completed", "tool.failed")) {
                for (String field : List.of("preview", "detail", "result")) {
                    var root = mapper.createObjectNode().put("event", event).put("tool", tool).put(field, marker);
                    HermesRunEvent parsed = HermesRunEventStream.toRunEvent(root, ToolDetailScope.NONE);
                    assertThat(parsed.detail()).as(tool + " " + event + " " + field).isNull();
                    assertThat(mapper.writeValueAsString(parsed)).doesNotContain(marker);
                }
            }
        }
        assertThat(WithheldToolContent.withholdsErrorText("mcp__fos_assistant__agent_report")).isTrue();
        assertThat(WithheldToolContent.withholdsErrorText("agent_reporter")).isFalse();
        assertThat(WithheldToolContent.withholdsErrorText("mcp__fos_assistant__ask_user")).isTrue();
        assertThat(WithheldToolContent.withholdsErrorText("mcp__fos_assistant__account_save")).isTrue();
    }


    @Test
    @DisplayName("원고 도구의 별칭 전체와 비표준 사건은 본문을 버리고 대화 사건은 보존한다")
    void suppressesDraftAliasesWithoutReclassifyingMessages() {
        var json = JsonMapper.builder().build();
        for (String name : List.of("content_draft_write", "content_draft_read", "content_draft_preview", "content_draft_save",
            "mcp__fos_assistant__content_draft_write", "mcp__fos_assistant__content_draft_read",
            "mcp__fos_assistant__content_draft_preview", "mcp__fos_assistant__content_draft_save")) {
            for (String type : List.of("tool.started", "tool.completed", "tool.failed", "tool.progress", "custom.event", "")) {
                for (String alias : List.of("tool", "tool_name", "toolName", "name")) {
                    for (boolean nested : new boolean[] {false, true}) {
                        var root = json.createObjectNode().put("event", type).put("tool", "different_tool");
                        var node = nested ? root.putObject("data") : root;
                        node.put(alias, name).put("preview", "합성원고표식").put("delta", "합성원고표식").put("error", true);
                        var event = HermesRunEventStream.toRunEvent(root);
                        assertThat(event.detail()).isNull();
                        assertThat(event.text()).isNull();
                        assertThat(event.toString()).doesNotContain("합성원고표식");
                    }
                }
            }
        }
        for (String type : List.of("USER", "message.delta", "message.interim")) {
            var root = json.createObjectNode().put("event", type).put("tool_name", "content_draft_write").put("text", "대화본문");
            assertThat(HermesRunEventStream.toRunEvent(root).text()).isEqualTo("대화본문");
        }
        assertThat(parse("{\"event\":\"tool.completed\",\"tool\":\"not_content_draft_write\",\"text\":\"다른본문\"}").text()).isEqualTo("다른본문");
    }


    private final JsonMapper mapper = JsonMapper.builder().build();


    @Test
    @DisplayName("v0.23.2 처럼 완료 사건의 걸린 시간이 0 이면 같은 호출 번호의 시작과 완료 시각 차이로 채운다")
    void fillsToolElapsedFromTimestampsOfSameCall() throws IOException {
        List<HermesRunEvent> events = new ArrayList<>();
        HermesInterimWire.read("""
                data: {"event":"tool.started","tool":"web_search","tool_call_id":"call_a","timestamp":100.000}

                data: {"event":"tool.started","tool":"web_search","tool_call_id":"call_b","timestamp":100.100}

                data: {"event":"tool.completed","tool":"web_search","tool_call_id":"call_b","duration":0,"timestamp":100.400}

                data: {"event":"tool.completed","tool":"web_search","tool_call_id":"call_a","duration":0,"timestamp":101.200}

                data: {"event":"tool.completed","tool":"terminal","tool_call_id":"call_c","duration":0,"timestamp":102.000}

                """, ToolDetailScope.NONE, events::add);

        assertThat(events).extracting(HermesRunEvent::toolCallId)
            .containsExactly("call_a", "call_b", "call_b", "call_a", "call_c");
        assertThat(events).extracting(HermesRunEvent::durationMs).containsExactly(null, null, 300L, 1200L, null);
    }


    @Test
    @DisplayName("끝나기 전에 같은 호출 번호가 다시 시작되면 어느 짝인지 몰라 시간을 비운다")
    void leavesElapsedEmptyWhenCallIdIsReusedWhileRunning() throws IOException {
        List<HermesRunEvent> events = new ArrayList<>();
        HermesInterimWire.read("""
                data: {"event":"tool.started","tool":"web_search","tool_call_id":"call_0","timestamp":1.0}

                data: {"event":"tool.started","tool":"web_search","tool_call_id":"call_0","timestamp":1.5}

                data: {"event":"tool.completed","tool":"web_search","tool_call_id":"call_0","duration":0,"timestamp":2.0}

                data: {"event":"tool.completed","tool":"web_search","tool_call_id":"call_0","duration":0,"timestamp":3.0}

                """, ToolDetailScope.NONE, events::add);

        assertThat(events).extracting(HermesRunEvent::durationMs).containsOnlyNulls();
    }


    @Test
    @DisplayName("Hermes 가 걸린 시간을 보내면 시각 차이보다 그 값을 쓴다")
    void keepsReportedElapsedOverTimestamps() throws IOException {
        List<HermesRunEvent> events = new ArrayList<>();
        HermesInterimWire.read("""
                data: {"event":"tool.started","tool":"grep","tool_call_id":"call_a","timestamp":10.0}

                data: {"event":"tool.completed","tool":"grep","tool_call_id":"call_a","duration":0.25,"timestamp":19.0}

                """, ToolDetailScope.NONE, events::add);

        assertThat(events.getLast().durationMs()).isEqualTo(250L);
    }


    private HermesRunEvent parse(String raw) {
        return HermesRunEventStream.toRunEvent(mapper.readTree(raw));
    }


    @Test
    @DisplayName("도구 결과 객체와 문자열을 중계 전에 같은 규칙으로 가린다")
    void redactsStructuredAndStringToolDetailsBeforeForwarding() {
        HermesRunEvent object = parse("""
                {"event":"tool.completed","tool":"web_search","result":
                  {"token":"small-secret","id":"12345678-1234-5678-9012-123456789abc","price":12000}}
                """);
        HermesRunEvent text = parse("""
                {"data":{"event":"tool.started","tool":"terminal","preview":"Bearer small-secret"}}
                """);

        assertThat(object.detail()).isEqualTo("{\"token\":\"[가림]\",\"id\":\"[항목 1]\",\"price\":12000}");
        assertThat(text.detail()).isEqualTo("[가림]");
    }


    @Test
    @DisplayName("연결용 도구의 결과는 가리되 이름과 성공 여부와 걸린 시간은 남긴다")
    void hidesConnectorDetailAndPreservesToolMetadata() {
        HermesRunEvent event = HermesRunEventStream.toRunEvent(mapper.readTree("""
                {"event":"tool.completed","tool":"lookup","detail":"tiny secret","duration":0.5,"error":false}
                """), ToolDetailScope.ALL);

        assertThat(event.detail()).isEqualTo("[연결 도구 내용 가림]");
        assertThat(event.toolName()).isEqualTo("lookup");
        assertThat(event.durationMs()).isEqualTo(500L);
        assertThat(event.failed()).isFalse();
    }


    @Test
    @DisplayName("32자를 넘는 스킬 이름은 설명에서 가리고 가리기 전에 꺼낸 이름을 따로 싣는다")
    void hidesLongSkillNameInDetailAndCarriesNameTakenBeforeRedaction() {
        String name = "weekly-grocery-shopping-list-builder-2026-v2";

        HermesRunEvent nameOnly = parse("{\"event\":\"tool.started\",\"tool\":\"skill_view\",\"preview\":\"" + name + "\"}");
        HermesRunEvent withPath = parse("{\"data\":{\"event\":\"tool.started\",\"tool\":\"skill_view\",\"preview\":\"" + name
            + " → references/list.md\"}}");

        assertThat(nameOnly.detail()).isEqualTo("[가림]");
        assertThat(nameOnly.skillName()).isEqualTo(name);
        assertThat(withPath.detail()).contains("[가림]").doesNotContain(name);
        assertThat(withPath.skillName()).isEqualTo(name);
    }


    @Test
    @DisplayName("이름 규칙에 맞지 않는 skill view 미리보기에서는 이름을 싣지 않는다")
    void carriesNoSkillNameWhenSkillViewPreviewBreaksNameRule() {
        for (String preview : new String[] {"Shopping", "weekly shopping", "a".repeat(65), "", "../shopping"}) {
            HermesRunEvent event = parse("{\"event\":\"tool.started\",\"tool\":\"skill_view\",\"preview\":\"" + preview + "\"}");

            assertThat(event.skillName()).as("미리보기 「%s」", preview).isNull();
        }
        assertThat(parse("{\"event\":\"tool.started\",\"tool\":\"skill_view\"}").skillName())
            .isNull();
    }


    @Test
    @DisplayName("skill view 가 아닌 도구와 도구 완료 사건과 연결용 실행에서는 스킬 이름을 싣지 않는다")
    void carriesNoSkillNameForOtherToolCompletedEventAndConnectorRun() {
        HermesRunEvent otherTool = parse("{\"event\":\"tool.started\",\"tool\":\"web_search\",\"preview\":\"shopping\"}");
        HermesRunEvent completed = parse("{\"event\":\"tool.completed\",\"tool\":\"skill_view\",\"detail\":\"shopping\"}");
        HermesRunEvent subagent = parse("{\"event\":\"subagent.start\",\"tool\":\"skill_view\",\"preview\":\"shopping\"}");
        HermesRunEvent connector = HermesRunEventStream.toRunEvent(
            mapper.readTree("{\"event\":\"tool.started\",\"tool\":\"skill_view\",\"preview\":\"shopping\"}"),
            ToolDetailScope.ALL);

        assertThat(otherTool.skillName()).isNull();
        assertThat(completed.skillName()).isNull();
        assertThat(subagent.skillName()).isNull();
        assertThat(connector.skillName()).isNull();
        assertThat(connector.detail()).isEqualTo("[연결 도구 내용 가림]");
    }


    @Test
    @DisplayName("초 단위 실수로 오는 걸린 시간을 밀리초 정수로 옮긴다")
    void convertsFractionalSecondsElapsedToIntegerMillis() {
        HermesRunEvent event = parse("{\"event\": \"tool.completed\", \"tool\": \"web_search\", \"duration\": 1.25}");

        assertThat(event.type()).isEqualTo("tool.completed");
        assertThat(event.toolName()).isEqualTo("web_search");
        assertThat(event.durationMs()).isEqualTo(1250L);
    }


    @Test
    @DisplayName("걸린 시간이 0이면 모르는 것으로 비운다. v0.23.2 는 늘 0 을 보낸다")
    void zeroElapsedBecomesUnknown() {
        assertThat(parse("{\"event\": \"tool.completed\", \"duration\": 0}").durationMs())
            .isNull();
    }


    @Test
    @DisplayName("걸린 시간을 보내지 않으면 비운다")
    void leavesElapsedEmptyWhenNotSent() {
        HermesRunEvent event = parse("{\"event\": \"tool.started\", \"tool\": \"web_search\"}");

        assertThat(event.durationMs()).isNull();
        assertThat(event.failed()).isNull();
    }


    @Test
    @DisplayName("도구가 실패로 끝났는지를 읽는다")
    void readsWhetherToolEndedInFailure() {
        assertThat(parse("{\"event\": \"tool.completed\", \"error\": true}").failed())
            .isTrue();
        assertThat(parse("{\"event\": \"tool.completed\", \"error\": false}").failed())
            .isFalse();
        HermesRunEvent inspection = parse("{\"event\":\"tool.completed\",\"tool\":\"attachment_inspect\",\"error\":true,\"duration\":0.5}");
        assertThat(inspection.toolName()).isEqualTo("attachment_inspect");
        assertThat(inspection.failed()).isTrue();
    }


    @Test
    @DisplayName("글자 조각은 delta로 온다")
    void textChunksComeAsDelta() {
        HermesRunEvent event = parse("{\"event\": \"message.delta\", \"delta\": \"안녕하\"}");

        assertThat(event.type()).isEqualTo("message.delta");
        assertThat(event.text()).isEqualTo("안녕하");
    }


    @Test
    @DisplayName("사건이 data 안에 실려 와도 같은 칸을 읽는다")
    void readsSameFieldWhenEventIsNestedInData() {
        HermesRunEvent event = parse("{\"data\": {\"event\": \"tool.completed\", \"tool\": \"grep\", \"duration\": 2.5,"
            + " \"error\": true, \"preview\": \"찾지 못했다\"}}");

        assertThat(event.type()).isEqualTo("tool.completed");
        assertThat(event.toolName()).isEqualTo("grep");
        assertThat(event.durationMs()).isEqualTo(2500L);
        assertThat(event.failed()).isTrue();
        assertThat(event.detail()).isEqualTo("찾지 못했다");
    }


    @Test
    @DisplayName("하위 에이전트의 목표와 모델과 토큰을 읽는다")
    void readsSubagentGoalModelAndTokens() {
        HermesRunEvent event = parse("{\"event\":\"subagent.complete\",\"subagent_id\":\"sa-1\","
            + "\"goal\":\"숙소 조사\",\"model\":\"model-a\",\"child_session_id\":\"child-1\","
            + "\"input_tokens\":12300,\"output_tokens\":410,\"status\":\"completed\",\"duration_seconds\":1.5}");

        assertThat(event.subagentId()).isEqualTo("sa-1");
        assertThat(event.goal()).isEqualTo("숙소 조사");
        assertThat(event.model()).isEqualTo("model-a");
        assertThat(event.childSessionId()).isEqualTo("child-1");
        assertThat(event.inputTokens()).isEqualTo(12300L);
        assertThat(event.outputTokens()).isEqualTo(410L);
        assertThat(event.status()).isEqualTo("completed");
        assertThat(event.durationMs()).isEqualTo(1500L);
        assertThat(event.failed()).isFalse();
    }


    @Test
    @DisplayName("data 안의 상태가 실패면 error 없이도 실패로 읽는다")
    void readsFailureFromStatusInDataEvenWithoutError() {
        HermesRunEvent event = parse("{\"data\":{\"event\":\"subagent.complete\",\"subagent_id\":\"sa-2\","
            + "\"goal\":\"조사\",\"model\":\"model-b\",\"child_session_id\":\"child-2\","
            + "\"input_tokens\":5,\"output_tokens\":2,\"status\":\"failed\",\"duration_seconds\":0.25}}");

        assertThat(event.subagentId()).isEqualTo("sa-2");
        assertThat(event.goal()).isEqualTo("조사");
        assertThat(event.model()).isEqualTo("model-b");
        assertThat(event.childSessionId()).isEqualTo("child-2");
        assertThat(event.inputTokens()).isEqualTo(5L);
        assertThat(event.outputTokens()).isEqualTo(2L);
        assertThat(event.status()).isEqualTo("failed");
        assertThat(event.durationMs()).isEqualTo(250L);
        assertThat(event.failed()).isTrue();
    }


    @Test
    @DisplayName("하위 에이전트의 목표와 preview 는 도구 내용과 같은 규칙으로 비밀값과 UUID 를 가린다")
    void redactsSubagentGoalAndPreviewLikeToolDetail() {
        String id = "12345678-1234-5678-9012-123456789abc";
        HermesRunEvent withGoal = parse("{\"event\":\"subagent.start\",\"subagent_id\":\"sa-1\","
            + "\"goal\":\"메일 정리 token=short-secret 대상 " + id + "\"}");
        HermesRunEvent withPreview = parse(
            "{\"event\":\"subagent.complete\",\"preview\":\"Bearer small-secret 로 조회\",\"status\":\"completed\"}");

        assertThat(withGoal.goal()).isEqualTo("메일 정리 token=[가림] 대상 [항목 1]");
        assertThat(withPreview.goal()).isNull();
        assertThat(withPreview.detail()).isEqualTo("[가림] 로 조회");
    }


    @Test
    @DisplayName("옛 커넥터 에이전트의 하위 에이전트 목표는 통째로 가리고 연결을 붙인 에이전트는 비밀값만 가린다")
    void hidesSubagentGoalOfConnectorAgentAndRedactsForBoundAgent() {
        String json = "{\"event\":\"subagent.start\",\"goal\":\"받은 메일 요약 password=abc\"}";

        assertThat(HermesRunEventStream.toRunEvent(mapper.readTree(json), ToolDetailScope.ALL)
            .goal())
                .isEqualTo("[연결 도구 내용 가림]");
        assertThat(HermesRunEventStream.toRunEvent(
            mapper.readTree(json), ToolDetailScope.prefixes(Set.of("mcp__mail__")))
            .goal())
                .isEqualTo("받은 메일 요약 password=[가림]");
    }


    @Test
    @DisplayName("목표와 preview가 없으면 상태를 목표 대신 쓰지 않는다")
    void doesNotUseStatusInPlaceOfGoalWhenGoalAndPreviewAreMissing() {
        HermesRunEvent event = parse("{\"event\":\"subagent.complete\",\"status\":\"completed\"}");

        assertThat(event.goal()).isNull();
        assertThat(event.detail()).isNull();
        assertThat(event.status()).isEqualTo("completed");
    }
}
