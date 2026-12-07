package com.bifos.assistant.chat.artifact.application.dto;

/**
 * 답 메시지 하나에 묶인 결과물 파일 하나다. 작업 보드와 완료한 일이 맡긴 일의 결과물로 보인다(docs/features/agent/work-tree/design.md 의 「결과물 파일」).
 *
 * @param id 결과물 행의 번호. HTML 과 그림은 그 답의 결과물 행, 넣은 파일은 「내 파일」 보관본의 번호다
 * @param title 제목. {@code artifact_write} 나 넣기 도구가 받은 제목이고, 없거나 풀지 못하면 경로의 파일 이름이다. 지운 넣은 파일은 경로가 비어 null 일 수 있다
 * @param path 대화 결과물 폴더 안의 경로나 보관본의 경로. 지운 넣은 파일은 빈 글이다
 * @param type {@code HTML}, {@code IMAGE}, {@code FILE}. 답 아래 결과물 줄의 {@code kind} 와 같다
 * @param deleted 정리나 사람이 지웠다. 화면은 링크 없이 지운 파일로 보인다
 */
public record MessageFile(Long id, String title, String path, String type, boolean deleted) {
}
