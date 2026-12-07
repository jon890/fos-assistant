package com.bifos.assistant.memory.taskknowledge.application.dto;

import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import java.util.Map;

/** 한 사이트의 절과 해당 절을 읽은 파일 버전을 함께 낸다. */
public record PlaybookSite(Playbook playbook, Map<String, PlaybookFile> files) {
}
