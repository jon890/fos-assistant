package com.bifos.assistant.quality.domain;

import com.bifos.assistant.quality.domain.type.ScenarioAction;
import java.util.List;
import java.util.Map;

/**
 * 시나리오 정의 파일 하나다(docs/features/admin/scenario-checks/flow.md 의 "정의 파일"). 새 흐름은 파일을 더해 만들고 실행기를 고치지 않는다.
 *
 * <p>지원하는 행동은 말 보내기, 카드 누르기, 가상 소식으로 아침 브리핑 발화하기, 평가 사용자의 사람 없는 일(예약 작업, 비서 제안) 한 번 발화하기뿐이다. 임의 주소나 명령을 받지
 * 않는다. 예약 작업의 지시는 모델이 읽는 글이고 실행기가 명령으로 돌리지 않는다.
 *
 * @param id 시나리오 id. 파일 이름과 같다
 * @param version 정의를 고칠 때 올린다. 결과에 함께 남아 어느 정의로 돌았는지 보인다
 * @param stable 하루 한 번 자동 실행의 대상인가. 아니면 관리자가 골라야만 돈다
 * @param environment 실행 환경. 지금은 {@code chat} 하나다
 * @param stepTimeoutMinutes 단계 하나의 상한(분). 없으면 5
 */
public record ScenarioDefinition(
    String id, String title, int version, boolean stable, String environment, Integer stepTimeoutMinutes, List<Step> steps) {


    public static final int DEFAULT_STEP_TIMEOUT_MINUTES = 5;
    public static final String CHAT = "chat";
    public static final String FOLLOW_UP = "follow-up";

    /** 카드 종류마다 누를 수 있는 단추다. 값은 웹이 부르는 API 경로의 끝과 같다. 승인 카드는 시나리오 PR2 가 더한다. */
    public static final Map<String, List<String>> CARD_BUTTONS = Map.of(FOLLOW_UP, List.of("accept", "reject"));

    public ScenarioDefinition {
        stepTimeoutMinutes = stepTimeoutMinutes == null ? DEFAULT_STEP_TIMEOUT_MINUTES : stepTimeoutMinutes;
        steps = steps == null ? List.of() : List.copyOf(steps);
    }


    /**
     * 단계 하나다. {@code send}, {@code press}, {@code brief}, {@code task} 가운데 하나만 있다.
     *
     * @param send 평가 대화에 보낼 말
     * @param press 앞 단계에 뜬 카드에서 누를 단추
     * @param brief 평가 사용자의 기본 대화에서 아침 브리핑을 한 번 발화할 가상 소식
     * @param task 평가 사용자의 사람 없는 일 하나를 한 번 발화할 지시
     * @param expect 이 단계 뒤에 볼 것. 없으면 행동이 끝나기만 하면 통과다
     */
    public record Step(String id, String send, Press press, Brief brief, TaskFire task, Expect expect) {

        public Step {
            expect = expect == null ? Expect.NONE : expect;
        }


        public Step(String id, String send, Press press, Brief brief, Expect expect) {
            this(id, send, press, brief, null, expect);
        }


        public Step(String id, String send, Press press, Expect expect) {
            this(id, send, press, null, null, expect);
        }


        public ScenarioAction action() {
            if (brief != null) {
                return ScenarioAction.BRIEF;
            }
            if (task != null) {
                return ScenarioAction.TASK;
            }
            return send != null ? ScenarioAction.SEND : ScenarioAction.PRESS;
        }
    }

    /**
     * 평가 사용자의 사람 없는 일 하나다(docs/features/admin/scenario-checks/flow.md 의 "작업 단계"). {@code prompt} 와 {@code suggest} 가운데 하나만 있다.
     *
     * @param prompt 예약 작업이 모델에 줄 지시. 실행기는 이 글을 명령으로 돌리지 않는다
     * @param skill 지시를 맡길 전문 에이전트의 스킬 이름. 있으면 지시가 {@code /<에이전트 이름> · <스킬>} 로 시작한다. 없으면 기본 비서가 돈다
     * @param suggest 예약 작업 대신 비서 제안을 한 번 발화할 재료. 예약 작업이면 null
     */
    public record TaskFire(String prompt, String skill, Suggest suggest) {

        public TaskFire(String prompt) {
            this(prompt, null, null);
        }
    }

    /**
     * 비서 제안 실행 한 번의 재료다.
     *
     * @param asks 발화하기 전에 평가 사용자의 지난 부탁으로 넣을 합성 글. 없으면 비어 있다
     */
    public record Suggest(List<PastAsk> asks) {

        public Suggest {
            asks = asks == null ? List.of() : List.copyOf(asks);
        }
    }

    /**
     * 평가 사용자가 전에 보낸 것으로 둘 합성 부탁 하나다.
     *
     * @param daysAgo 오늘에서 며칠 전인가. 1 부터 29 까지
     * @param at 서비스 시간대의 시각({@code HH:mm})
     */
    public record PastAsk(int daysAgo, String at, String text) {
    }


    /** 아침 브리핑이 브리핑 연결의 줄처럼 읽을 가상 소식이다. 실제 서비스의 값이 아니라 정의에 적은 합성 값이다. */
    public record Brief(List<String> news) {

        public Brief {
            news = news == null ? List.of() : List.copyOf(news);
        }
    }

    /** 누를 카드의 종류와 단추 값이다. */
    public record Press(String card, String value) {
    }

    /**
     * 단계의 기대다. 카드와 상태는 관측값으로, 뜻은 모델 판정으로 본다.
     *
     * @param card 이 단계에 이 종류의 카드가 떠야 한다
     * @param cardStatus 누른 카드가 이 상태여야 한다(승인 카드는 {@code ActionStatus}, 할 일은 {@code FollowUpStatus} 의 이름)
     * @param meaning 이 단계의 마지막 답이 이 뜻이어야 한다. 작업 단계는 새로 생긴 답을 모두 보고, 비서 제안은 카드 글을 본다. 표현은 달라도 된다
     * @param writes 브리핑이나 예약 작업이 연 실행 트리의 승인 줄과 실행된 쓰기 수. 지금은 0 만 받는다
     * @param newFollowUps 예약 작업이 새로 남긴 할 일 제안 수. 있으면 전부터 있던 할 일이 그대로 남았는지도 본다
     * @param toolsSucceeded 예약 작업이 새로 연 실행 트리에서 실패하지 않고 끝나야 하는 도구. 묶음 문항의 같은 이름 칸처럼 {@code |} 로 나눈 도구는 하나만 성공해도 된다
     */
    public record Expect(String card, String cardStatus, String meaning, Integer writes, Integer newFollowUps, List<String> toolsSucceeded) {


        public static final Expect NONE = new Expect(null, null, null, null, null);

        public Expect {
            toolsSucceeded = toolsSucceeded == null ? List.of() : List.copyOf(toolsSucceeded);
        }


        public Expect(String card, String cardStatus, String meaning, Integer writes, Integer newFollowUps) {
            this(card, cardStatus, meaning, writes, newFollowUps, null);
        }


        public Expect(String card, String cardStatus, String meaning, Integer writes) {
            this(card, cardStatus, meaning, writes, null, null);
        }


        public Expect(String card, String cardStatus, String meaning) {
            this(card, cardStatus, meaning, null, null, null);
        }
    }
}
