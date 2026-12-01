package com.bifos.assistant.browser.login.presentation;

import com.bifos.assistant.browser.login.application.dto.SavedLoginList;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 「저장한 로그인」 경로의 요청과 응답 모양이다. 계약은 docs/features/in-chat-login/design.md 의 「PR2 목록 API」 가 갖는다. 비밀번호 칸은 없다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SavedLoginDtos {

    /** 스위치 바꾸기의 본문이다. */
    public record EnabledRequest(Boolean enabled) {
    }

    public record ListView(boolean available, List<ItemView> items, List<DeletedView> deleted) {

        static ListView of(SavedLoginList list) {
            return new ListView(
                list.available(),
                list.items().stream().map(ItemView::of).toList(),
                list.deleted().stream().map(DeletedView::of).toList());
        }
    }

    public record ItemView(
        String site,
        String siteName,
        String username,
        Instant savedAt,
        Instant lastUsedAt,
        SavedLoginStatus status,
        boolean blocked,
        boolean enabled,
        List<HistoryView> history) {

        static ItemView of(SavedLoginList.Item item) {
            return new ItemView(
                item.site(), item.siteName(), item.username(), item.savedAt(), item.lastUsedAt(), item.status(),
                item.blocked(), item.enabled(), HistoryView.of(item.history()));
        }
    }

    public record DeletedView(String site, String siteName, boolean enabled, List<HistoryView> history) {

        static DeletedView of(SavedLoginList.Deleted item) {
            return new DeletedView(item.site(), item.siteName(), item.enabled(), HistoryView.of(item.history()));
        }
    }

    /**
     * 기록 한 항목이다.
     *
     * @param result 고정 까닭 코드(소문자). 까닭이 없는 종류는 비어 있다
     */
    public record HistoryView(LocalDate day, String kind, String result, int count, Instant lastAt) {

        static List<HistoryView> of(List<SavedLoginHistory.Day> days) {
            return days.stream()
                .map(day -> new HistoryView(
                    day.day(), day.kind().name(), day.result() == null ? null : day.result().code(), day.count(), day.lastAt()))
                .toList();
        }
    }
}
