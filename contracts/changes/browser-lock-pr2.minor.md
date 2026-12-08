브라우저 상태 응답과 원격 화면 사건에 지금 주인과 띠에 보일 일(owner)을 더한다. 사람만 원격 화면으로 입력하므로 아무도 쓰지 않을 때도 입력이 가지 않는다.
띠의 "다 했어요" 를 위한 POST /api/v1/handoffs/{handoffId}/finish 를 더한다. 진행 중 도구 줄에 기다리는 까닭(detailKind)과 남긴 탭 번호(tabId), 작업 과정 용례에 남긴 탭 번호, 하위 작업 줄에 browserWait, 승인 줄 목록에 browserQueue 를 더한다.
