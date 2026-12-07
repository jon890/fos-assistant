package com.bifos.assistant.chat.nextturn.application.dto;

import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 답 중 글 판단 결과를 코드가 확인한 값이다(docs/features/chat/mid-turn-message/design.md 의 「판단 결과」).
 *
 * <p>코드는 값이 정한 모양인지와 고른 일이 보낸 목록에 있는지만 본다. 판단이 애매하거나 실패하면 멈추지 않고 도는 답에 넣는다(스펙 DECISION2, DECISION7).
 *
 * @param intent 모델이 고른 의도. 모양이 틀렸으면 null 이다
 * @param ambiguous 모델이 애매하다고 했다
 * @param target 중지 대상. {@code answer} 나 {@code work}, 아니면 null 이다
 * @param card 맡긴 일을 멈추라는 판단이면 그 카드 열쇠
 * @param followUp 멈춘 뒤 할 요청이 글에 있다
 * @param failure 판단 실패 사유. 실패하지 않았으면 null 이다
 */
public record MidTurnVerdict(Intent intent, boolean ambiguous, String target, String card, boolean followUp, String failure) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 모델이 고르는 세 의도다. */
    public enum Intent {
        STEER,
        NEW,
        STOP
    }

    /** 코드가 실제로 할 일이다. */
    public enum Action {
        /** 도는 답에 넣는다. 방향 바꾸기, 애매, 판단 실패가 모두 여기다 */
        STEER,
        /** 새 요청이다. 다음 차례로 둔다 */
        LATER,
        /** 지금 답을 멈춘다 */
        STOP_ANSWER,
        /** 맡긴 일 하나를 그만둔다 */
        STOP_WORK
    }


    public static MidTurnVerdict failed(String failure) {
        return new MidTurnVerdict(null, false, null, null, false, failure);
    }


    /**
     * 판단 실행의 답을 읽는다. JSON 하나가 아니거나 세 값 밖이면 {@code INVALID_OUTPUT} 실패다. 고른 카드가 보낸 목록에 없으면 {@code CARD_NOT_LISTED}
     * 로 적고 애매로 본다.
     *
     * @param listedCards 판단 입력에 보낸 카드 열쇠
     */
    public static MidTurnVerdict parse(String output, Set<String> listedCards) {
        JsonNode root = readObject(output);
        if (root == null) {
            return failed("INVALID_OUTPUT");
        }
        Intent intent = intentOf(text(root.path("intent")));
        if (intent == null) {
            return failed("INVALID_OUTPUT");
        }
        if (intent == Intent.STOP && !(root.path("ambiguous").isBoolean() && root.path("followUp").isBoolean())) {
            // 중지는 되돌리기 어렵다. 애매 여부와 이어서 할 요청이 실제 참거짓 값으로 오지 않으면 멈추지 않고 판단 실패로 본다(설계 REQ5)
            return failed("INVALID_OUTPUT");
        }
        boolean ambiguous = root.path("ambiguous").asBoolean(false);
        boolean followUp = intent == Intent.STOP && root.path("followUp").asBoolean(false);
        if (intent != Intent.STOP) {
            return new MidTurnVerdict(intent, ambiguous, null, null, false, null);
        }
        JsonNode stop = root.path("stop");
        String target = stop.isObject() ? text(stop.path("target")) : null;
        String card = stop.isObject() ? text(stop.path("card")) : null;
        if ("work".equals(target) && (card == null || !listedCards.contains(card))) {
            return new MidTurnVerdict(intent, true, target, card, followUp, "CARD_NOT_LISTED");
        }
        if (!"answer".equals(target) && !"work".equals(target)) {
            // 멈출 대상을 고르지 못했다. 애매로 본다
            return new MidTurnVerdict(intent, true, target, null, followUp, null);
        }
        return new MidTurnVerdict(intent, ambiguous, target, "work".equals(target) ? card : null, followUp, null);
    }


    /** 코드가 할 일이다. 애매하거나 실패했으면 도는 답에 넣는다. */
    public Action action() {
        if (intent == null || ambiguous) {
            return Action.STEER;
        }
        return switch (intent) {
            case STEER -> Action.STEER;
            case NEW -> Action.LATER;
            case STOP -> "work".equals(target) ? Action.STOP_WORK : Action.STOP_ANSWER;
        };
    }


    /** 모델 답에 앞뒤 글이나 코드 울타리가 붙어도 가장 바깥 중괄호 하나만 읽는다. */
    private static JsonNode readObject(String output) {
        if (output == null) {
            return null;
        }
        int start = output.indexOf('{');
        int end = output.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(output.substring(start, end + 1));
            return node != null && node.isObject() ? node : null;
        } catch (JacksonException ex) {
            return null;
        }
    }


    private static String text(JsonNode node) {
        return node != null && node.isString() ? node.asString() : null;
    }


    private static Intent intentOf(String value) {
        if (value == null) {
            return null;
        }
        return switch (value) {
            case "steer" -> Intent.STEER;
            case "new" -> Intent.NEW;
            case "stop" -> Intent.STOP;
            default -> null;
        };
    }
}
