package com.bifos.assistant.mcp.tool.task.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 예약 작업 도구의 결과가 비서에게 어떤 칸으로 나가는지 본다. */
class TaskToolResultJsonTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TaskToolItem PLAIN = TaskToolItem.builder()
        .id("a").title("날씨").state("ACTIVE").schedule("once 07:00").notifyPolicy("always").link("/tasks/a").build();


    @Test
    @DisplayName("보통 작업은 다음 시각이 없어도 그 칸을 null 로 남기고, 하루 횟수와 지켜보기, 시작 글, 부탁의 칸은 넣지 않는다")
    void keepsNextRunAndOmitsOthers() {
        assertThat(JSON.writeValueAsString(new TaskListReply(0, 48, List.of(PLAIN)))).isEqualTo("""
            {"status":"ok","daily_used":0,"daily_limit":48,"tasks":[{"id":"a","title":"날씨","state":"ACTIVE","schedule":"once 07:00",\
            "next_run":null,"notify":"always","link":"/tasks/a"}]}""");
    }


    @Test
    @DisplayName("지켜보기는 아직 확인하지 않았어도 마지막 확인의 칸을 null 로 남기고, 지워진 부탁은 글 대신 지워졌다고 적는다")
    void keepsWatchFields() {
        TaskToolItem watch = PLAIN.toBuilder().dailyRuns(24).watch(new TaskWatchState("어제", null, null, false)).startText("시작")
            .request(List.of(TaskRequestText.of(1L, "알려 줘"), TaskRequestText.of(2L, null))).build();

        assertThat(JSON.writeValueAsString(new TaskReadReply(new TaskReadItem(watch, "본다", "h")))).isEqualTo("""
            {"status":"ok","task":{"id":"a","title":"날씨","state":"ACTIVE","schedule":"once 07:00","next_run":null,"notify":"always",\
            "daily_runs":24,"watch":true,"created":"어제","last_checked":null,"last_state":null,"site_blocked":false,"link":"/tasks/a",\
            "start_text":"시작","request":[{"id":1,"text":"알려 줘"},{"id":2,"deleted":true}],"instruction":"본다","base_hash":"h"}}""");
    }


    @Test
    @DisplayName("하지 못한 까닭은 상태와 글만 주고, 후보와 하루 합계는 있을 때만 같은 층에 더한다")
    void writesFailures() {
        assertThat(JSON.writeValueAsString(new TaskToolFailure(TaskToolStatus.NOT_FOUND, "없다")))
            .isEqualTo("{\"status\":\"not_found\",\"message\":\"없다\"}");
        assertThat(JSON.writeValueAsString(new TaskToolFailure(TaskToolStatus.AMBIGUOUS, "여럿", List.of(new TaskNameMatch("a", "날씨", null)), null)))
            .isEqualTo("{\"status\":\"ambiguous\",\"message\":\"여럿\",\"candidates\":[{\"id\":\"a\",\"title\":\"날씨\",\"next_run\":null}]}");
        assertThat(JSON.writeValueAsString(new TaskToolFailure(TaskToolStatus.DAILY_LIMIT, "넘는다", null, new TaskDailyRoom(48, 40, 8, List.of()))))
            .isEqualTo("{\"status\":\"daily_limit\",\"message\":\"넘는다\",\"daily_limit\":48,\"daily_used\":40,\"daily_remaining\":8,\"watches\":[]}");
    }


    @Test
    @DisplayName("바꾼 결과는 바깥 쓰기를 열었을 때만 쓸 수 있는 도구의 이름을 준다")
    void writesOutsideAccess() {
        TaskChangeReply reply = TaskChangeReply.builder().status(TaskToolStatus.UPDATED).task(PLAIN).outsideAccess(TaskOutsideAccess.READ_ONLY).build();
        assertThat(JSON.writeValueAsString(reply)).endsWith("\"link\":\"/tasks/a\"},\"outside_access\":\"read_only\"}");
        assertThat(JSON.writeValueAsString(reply.toBuilder().outsideAccess(TaskOutsideAccess.DIRECTED_WRITES).scheduledWrites(List.of("옮기기")).message("알린다").build()))
            .endsWith("\"outside_access\":\"directed_writes\",\"scheduled_writes\":[\"옮기기\"],\"message\":\"알린다\"}");
    }
}
