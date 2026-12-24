오래 열어 둔 화면이 새 값을 덮지 않게, 예약 작업 고치기는 `baseHash`, 기억 고치기는 `expectedRevision` 을 필수로 받고, 대화의 기억 기록 응답에 돌려보낼 버전 번호 `revision` 을 싣고, 도구 하나만 켜고 끄는 `PUT …/tools/{name}/enabled` 두 경로를 더한다.
