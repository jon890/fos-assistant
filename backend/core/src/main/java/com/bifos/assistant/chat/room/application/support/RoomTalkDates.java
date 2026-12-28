package com.bifos.assistant.chat.room.application.support;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 대화방 요약 요청에 붙이는 날짜 단락이다. 요약할 글은 Hermes session 안에 있어 글마다 날짜를 끼울 수 없으므로, 날마다 그날 앞쪽 글의 머리를 적어
 * 어느 글부터 그날인지 알게 한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RoomTalkDates {

    static final String TITLE = "[글을 나눈 날짜]";

    /** 하루에 머리를 적는 글의 수다. 예약 작업의 지시는 날마다 같을 수 있어 첫 글 하나로는 그날의 시작을 가리지 못한다. */
    static final int HEADS_PER_DAY = 3;

    /** 글 하나에서 적는 머리의 글자 수다. */
    static final int HEAD_CHARS = 60;

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd(EEEE)", Locale.KOREAN);


    /**
     * 날짜 단락이다. 적을 글이 없으면 오늘과 날짜를 적는 법만 준다.
     *
     * @param messages 요약할 session 의 글. 번호 순이고, 다음 차례로 넘겼지만 실행이 가져가지 않은 글(대기 중이거나 취소한 글)은 부르는 쪽이 뺀다. 알림 줄과 모델에 들어가지 못한 글은 여기서 뺀다
     */
    public static String section(List<ChatMessage> messages, Instant now, ZoneId zone) {
        String guide = TITLE + "\n"
            + "오늘은 " + DATE.format(now.atZone(zone)) + "이다(한국 시간). 오늘 요약한다는 까닭만으로 오늘을 그 일을 했거나 부탁받은 날로 적지 않는다. "
            + "글에 그 일을 했거나 부탁받은 날이 적혀 있으면 그 날짜를, 없으면 그 글을 나눈 날짜를 적는다. "
            + "앞서 요약한 이야기에서 온 일은 거기 적힌 날짜를 그대로 옮기고, 날짜를 알 수 없으면 모른다고 적는다.";
        TreeMap<LocalDate, List<ChatMessage>> days = messages.stream()
            .filter(RoomTalkDates::talked)
            .collect(Collectors.groupingBy(message -> message.createdAt().atZone(zone).toLocalDate(), TreeMap::new, Collectors.toList()));
        if (days.isEmpty()) {
            return guide;
        }
        String list = days.entrySet().stream()
            .map(day -> DATE.format(day.getKey()) + ", 글 " + day.getValue().size() + "개\n" + heads(day.getValue()))
            .collect(Collectors.joining("\n"));
        return guide + "\n아래는 날마다 그날 앞쪽 글의 머리다. 그날 첫 글부터 다음 날 첫 글 앞까지가 그날 나눈 글이다.\n" + ExternalData.wrap(list);
    }


    /** 모델이 읽은 글인가. 끼워 넣은 글은 받았거나 다음 차례로 보낸 것만 센다. 다음 차례로 보내도 새 메시지를 남기지 않고 그 줄의 상태만 바뀐다. */
    private static boolean talked(ChatMessage message) {
        if (message.role() == MessageRole.SYSTEM) {
            return false;
        }
        return switch (message.steerState()) {
            case null -> true;
            case DELIVERED, CARRIED_OVER, RESENT -> true;
            case UNCONFIRMED, NOT_DELIVERED, STOPPED, ALREADY_DONE -> false;
        };
    }


    private static String heads(List<ChatMessage> messages) {
        return messages.stream()
            .limit(HEADS_PER_DAY)
            .map(message -> "- " + (message.role() == MessageRole.USER ? "사용자: " : "비서: ") + head(message.content()))
            .collect(Collectors.joining("\n"));
    }


    /** 줄바꿈을 빈칸으로 바꾼 글의 앞부분이다. 두 글자로 된 문자의 가운데서 자르지 않는다. */
    private static String head(String content) {
        String line = content.strip().replaceAll("\\s+", " ");
        if (line.length() <= HEAD_CHARS) {
            return line;
        }
        int end = Character.isHighSurrogate(line.charAt(HEAD_CHARS - 1)) ? HEAD_CHARS - 1 : HEAD_CHARS;
        return line.substring(0, end) + "…";
    }
}
