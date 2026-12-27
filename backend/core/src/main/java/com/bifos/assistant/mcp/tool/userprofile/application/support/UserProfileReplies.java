package com.bifos.assistant.mcp.tool.userprofile.application.support;

import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Formality;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Length;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Place;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** 프로필을 읽는 도구와 바꾸는 도구가 함께 쓰는 답이다. 다시 확인하라는 안내의 횟수를 실행마다 함께 센다. */
@Component
public class UserProfileReplies {
    public static final String NOT_READY = "아직 이 사람의 프로필을 쓸 수 없다. 바꾸지 않았다. 바꿨다고 말하지 않는다.";

    private final RunRetryBudget retries = new RunRetryBudget();


    /** 읽지 못했거나 바꾼 결과를 모를 때 한 번만 다시 읽게 한다. */
    public McpToolResult reread(McpCaller caller, String message) {
        return RetryFailure.unavailable(retries, caller, "profile_read", message, "user_profile_read 로 한 번만 다시 확인한다. 모르는 값은 지어내지 않는다");
    }


    /** 결과 글에 넣는 칸 목록이다. 날짜까지 적는다. */
    public static String describe(UserProfile profile) {
        List<String> lines = new ArrayList<>();
        lines.add("부를 이름: " + profile.value(UserProfileField.NAME, String.class).orElse("없음"));
        lines.add("말투: " + profile.value(UserProfileField.TONE, Tone.class)
            .map(tone -> (tone.formality() == Formality.CASUAL ? "반말" : "존댓말") + (tone.length() == null ? "" : tone.length() == Length.SHORT ? ", 짧게" : ", 자세히"))
            .orElse("없음"));
        lines.add("사는 곳: " + profile.value(UserProfileField.PLACE, Place.class)
            .map(place -> join(place.region(), place.timezone() == null ? null : "시간대 " + place.timezone())).orElse("없음"));
        lines.add("직업과 회사: " + profile.value(UserProfileField.WORK, Work.class).map(work -> join(work.job(), work.company())).orElse("없음"));
        Optional<Dates> dates = profile.value(UserProfileField.DATES, Dates.class);
        lines.add("생일: " + dates.map(Dates::birthday).map(day -> day.month() + "월 " + day.day() + "일").orElse("없음"));
        List<String> anniversaries = dates.map(Dates::anniversaries).orElse(List.of()).stream()
            .map(day -> day.name() + " " + (day.year() == null ? "" : day.year() + "년 ") + day.month() + "월 " + day.day() + "일")
            .toList();
        lines.add("기념일: " + (anniversaries.isEmpty() ? "없음" : String.join(", ", anniversaries)));
        return String.join("\n", lines);
    }


    private static String join(String first, String second) {
        return first == null ? second : second == null ? first : first + ", " + second;
    }
}
