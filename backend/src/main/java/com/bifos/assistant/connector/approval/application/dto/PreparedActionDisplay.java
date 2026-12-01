package com.bifos.assistant.connector.approval.application.dto;

import java.util.List;

/** 승인 카드에 보여 주는 플러그인 표시 블록과 실행 범위다. */
public record PreparedActionDisplay(boolean available, List<Row> scope, String title, List<Row> rows, List<Notice> notices) {
    public record Row(String label, String value) {
    }

    public record Notice(String tone, String text) {
    }


    public static PreparedActionDisplay unavailable() {
        return new PreparedActionDisplay(false, List.of(), null, List.of(), List.of());
    }
}
