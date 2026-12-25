package com.bifos.assistant.worktree.config

import jakarta.validation.constraints.Positive
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated

/**
 * 작업 보드 설정이다.
 *
 * @param sectionLimit 비서의 매 turn 지시에 넣는 대기와 진행 중 작업의 상한. 스펙의 임시 값이다(work-tree 스펙 DECISION7)
 */
@Validated
@ConfigurationProperties("assistant.work-tree")
@JvmRecord
data class WorkTreeProperties(@field:Positive val sectionLimit: Int)
