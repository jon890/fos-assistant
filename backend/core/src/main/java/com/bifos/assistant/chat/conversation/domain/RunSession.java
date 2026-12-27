package com.bifos.assistant.chat.conversation.domain;

import java.util.UUID;

/**
 * 실행 하나가 쓰는 session 두 칸이다.
 *
 * <p>두 칸이 모두 문자열이라 순서가 바뀌어도 컴파일되는 문제를 없애려고 값 하나로 묶었다.
 *
 * <ul>
 * <li>{@code runtimeSessionId}: Hermes 에 보낼 session. 대화가 압축으로 교체되면 바뀐다
 * <li>{@code correlationSessionId}: 실행 줄의 {@code hermes_session_id} 에 적을 session. MCP 호출이 들고 오는
 * 서명한 루트 session 으로 부모 실행을 찾는 값이라 압축 교체와 무관하게 대화의 루트 session 을 가리킨다
 * (ADR-031, ADR-032)
 * </ul>
 */
public record RunSession(String runtimeSessionId, String correlationSessionId) {

    private static final String PREFIX = "fos-";
    private static final String QUALITY_PREFIX = "fos-quality-";
    private static final String DIRECTED_WRITE_JUDGE_PREFIX = "scheduled-write-judge-";
    private static final String MONEY_JUDGE_PREFIX = "money-judge-";
    private static final int UUID_LENGTH = 36;


    /** 흐름의 하위 실행처럼 부모의 session 을 잇지 않는 실행이 쓴다. 두 칸이 같은 새 session 이다. */
    public static RunSession fresh() {
        String sessionId = newSessionId();
        return new RunSession(sessionId, sessionId);
    }


    /**
     * 대화의 turn 이 쓰는 session 이다.
     *
     * <p>루트가 있으면 실행 줄에 루트를 적고, 루트가 없는 옛 대화는 보내는 session 을 그대로 적는다.
     */
    public static RunSession ofConversation(String hermesSessionId, String hermesRootSessionId) {
        return new RunSession(hermesSessionId, hermesRootSessionId != null ? hermesRootSessionId : hermesSessionId);
    }


    /** 일반 실행에서 Control Plane 이 정하는 session 이다. */
    public static String newSessionId() {
        return PREFIX + UUID.randomUUID();
    }


    /** 예약 작업의 지시가 시킨 쓰기를 읽는 판단 실행의 session 이다. 이 session 이 부르는 도구는 서버와 fos-ctx 가 모두 거절한다. */
    public static String newDirectedWriteJudgeSession() {
        return DIRECTED_WRITE_JUDGE_PREFIX + UUID.randomUUID();
    }


    /** 구매 단추를 다시 보는 판단 실행의 session 이다. 화면 글을 읽으므로 이 session 이 부르는 도구도 모두 거절한다. */
    public static String newMoneyJudgeSession() {
        return MONEY_JUDGE_PREFIX + UUID.randomUUID();
    }


    /** 도구를 하나도 쓰지 못하는 판단 실행의 session 인가. 지시 밖의 글을 읽고 판단하지 않게 한다. */
    public static boolean withoutTools(String session) {
        return session != null && (session.startsWith(DIRECTED_WRITE_JUDGE_PREFIX) || session.startsWith(MONEY_JUDGE_PREFIX));
    }


    /** 품질 실행에 속한 session을 찾을 때 쓰는 접두다. */
    public static String qualityPrefix(UUID qualityRun) {
        return QUALITY_PREFIX + qualityRun + "-";
    }


    public static String newQualitySessionId(UUID qualityRun) {
        return qualityPrefix(qualityRun) + UUID.randomUUID();
    }


    /** 품질 실행의 UUID 형식과 길이를 유지한다. 서버가 발급하는 문항 세션 중 격리 문항만 사용자 정의 UUID 버전 8을 쓴다. */
    public static String syntheticSession(String session) {
        UUID run = qualityRunOf(session);
        if (run == null) {
            throw new IllegalArgumentException("품질 실행 세션이 없습니다.");
        }
        UUID id = UUID.fromString(session.substring(qualityPrefix(run).length()));
        return qualityPrefix(run) + new UUID((id.getMostSignificantBits() & ~0xf000L) | 0x8000L, id.getLeastSignificantBits());
    }


    public static boolean synthetic(String session) {
        UUID run = qualityRunOf(session);
        return run != null && UUID.fromString(session.substring(qualityPrefix(run).length())).version() == 8;
    }


    /** Control Plane이 붙인 품질 실행 번호를 읽는다. 일반 session과 임의 입력은 null이다. */
    public static UUID qualityRunOf(String sessionId) {
        int end = QUALITY_PREFIX.length() + UUID_LENGTH;
        if (sessionId == null || !sessionId.startsWith(QUALITY_PREFIX) || sessionId.length() != end + 1 + UUID_LENGTH
            || sessionId.charAt(end) != '-') {
            return null;
        }
        try {
            UUID run = UUID.fromString(sessionId.substring(QUALITY_PREFIX.length(), end));
            UUID session = UUID.fromString(sessionId.substring(end + 1));
            return sessionId.equals(qualityPrefix(run) + session) ? run : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }


    /** 위임으로 새로 여는 session에 대화의 품질 실행 번호를 잇는다. 이어 쓰는 session은 유지한다. */
    public RunSession inQualityRunOf(String parentSessionId) {
        UUID run = qualityRunOf(parentSessionId);
        if (run == null || correlationSessionId == null || !correlationSessionId.startsWith(PREFIX)
            || correlationSessionId.length() != PREFIX.length() + UUID_LENGTH) {
            return this;
        }
        String marked = qualityPrefix(run) + correlationSessionId.substring(PREFIX.length());
        if (synthetic(parentSessionId)) {
            marked = syntheticSession(marked);
        }
        return new RunSession(correlationSessionId.equals(runtimeSessionId) ? marked : runtimeSessionId, marked);
    }
}
