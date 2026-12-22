package com.bifos.assistant.proactive.check.domain;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 브리핑에서 웹 서비스를 읽은 결과와 그 결과로 확인한 안내 줄이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BriefingWebLines {

    public static final String EMPTY_LEAD = "오늘 확인할 것이 있어요.";
    private static final String LOGIN_NOTE = "로그인이 풀려 읽지 못했어요";
    private static final String FAILED_NOTE = "읽지 못했어요";

    public enum End {
        READ,
        LOGIN,
        FAILED
    }

    public record Service(String id, String name, End end, String note) {
    }

    /** 등록한 웹 서비스와, 이 답에서 그 서비스를 이어 갈 번호다. */
    public record Login(String resumeId, String webId) {
    }


    public static String loginLine(Service service, Login login, String note) {
        String text = note == null || AnswerBlocks.trim(note).isEmpty() ? LOGIN_NOTE : note;
        return "<item emoji=\"🔑\" note=\"" + AnswerBlocks.escape(limited(text, AnswerBlocks.MAX_NOTE)) + "\" resume=\"" + login.resumeId()
            + "\">" + label(service) + "</item>";
    }


    public static String failedLine(Service service) {
        String note = service.note() == null || service.note().isBlank() ? FAILED_NOTE : service.note();
        return "<item emoji=\"⚠️\" note=\"" + AnswerBlocks.escape(limited(note, AnswerBlocks.MAX_NOTE)) + "\">" + label(service) + "</item>";
    }


    private static String label(Service service) {
        String name = limited(service.name(), AnswerBlocks.MAX_LABEL);
        return AnswerBlocks.escape(name.isEmpty() ? "웹 서비스" : name);
    }


    public static String limited(String text, int limit) {
        String line = oneLine(text);
        if (line.codePointCount(0, line.length()) <= limit) {
            return line;
        }
        return line.substring(0, line.offsetByCodePoints(0, limit - 1)) + "…";
    }


    public static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").strip();
    }
}
