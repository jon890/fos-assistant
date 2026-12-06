package com.bifos.assistant.connector.secret.application.dto;

/**
 * 연결 값 옮기기 한 주기의 수다(docs/features/platform/user-secret-store/design.md 의 「배포 때 옮기기」). 값과 플러그인 이름은 담지 않는다.
 *
 * @param moved 값을 감싸 쓰고 Hermes 쪽을 지운 연결
 * @param already 암호문이 이미 있었고 대조한 뒤 Hermes 쪽을 지운 연결
 * @param mismatch 옮기지 못해 다시 연결 필요로 둔 연결
 * @param remaining 이 주기 뒤에도 Hermes 쪽 값이 남은 대상
 * @param skipped 대시보드에 닿지 못하거나 방식을 몰라 건너뛴 대상
 * @param catalogMissing 카탈로그에서 빠진 플러그인이라 옮기지 못한 연결. Hermes 쪽 값이 남았을 수 있어 남음과 따로 센다
 * @param purged 지운 파일 수
 * @param redefined 정의를 바꿔 재시작이 필요한 profile 수
 */
public record SecretMigrationCounts(int moved, int already, int mismatch, int remaining, int skipped, int catalogMissing, int purged, int redefined) {
}
