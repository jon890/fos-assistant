package com.bifos.assistant.memory.userprofile.application.dto;

import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;

/**
 * 한 번 읽은 사용자 프로필과 진행 상태다.
 *
 * @param active 처음 나누기가 끝나 프로필이 켜졌는가
 */
public record UserProfileSnapshot(boolean active, UserProfile profile, UserProfileProgress progress) {
}
