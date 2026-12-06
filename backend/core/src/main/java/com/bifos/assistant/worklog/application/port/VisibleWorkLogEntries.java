package com.bifos.assistant.worklog.application.port;

import com.bifos.assistant.worklog.application.dto.WorkLogPage.Entry;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

/** 요청자 본인의 작업 기록과 지금 열 수 있는 대화 및 실행 번호를 읽는 경계다. */
public interface VisibleWorkLogEntries {

    List<Entry> page(Long userId, Long agentId, WorkLogKind kind, UUID cursor, Pageable page);
}
