# 브라우저 서비스 1번 PR 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ9 | 합성 열쇠와 대역 Chromium | `node --test browser-image/tests/service.test.ts` | 열쇠 없음, 다른 열쇠, 바꾼 본문, 60초 밖 시각, 뜨기 전 시각, 같은 한 번만 쓰는 값, 바꾼 마감 시간이 모두 거절되고 동작이 시작되지 않는다 | 로컬 node | worker | 없음 | PR 전 |
| REQ9 | 합성 망과 합성 열쇠 파일 | browser-image workflow 의 `probe.ts` | 켠 뒤 열쇠 파일이 없고, 허용 주소 밖 연결이 닫히며, 서명한 `ready` 만 통한다 | GitHub Actions 의 Docker | worker | push 뒤 브랜치에서 workflow 실행 | PR 전 |
| REQ10 | 대역 자식 | `node --test browser-image/tests/entrypoint.test.ts` | 서비스만 다시 뜨고, 답이 없으면 강제로 끝내며, 10분 안에 3번이면 76 으로 끝나고 Chromium 을 먼저 끈다 | 로컬 node | worker | 없음 | PR 전 |
| REQ10 | 합성 망 | browser-image workflow 의 `probe.ts` | 서비스 프로세스를 끝낸 뒤 탭 수와 주소, 합성 쿠키가 그대로이고 서비스가 다시 답한다 | GitHub Actions 의 Docker | worker | push 뒤 브랜치에서 workflow 실행 | PR 전 |
| REQ11 | 임시 폴더 | `node --test browser-image/tests/service.test.ts` | 정한 칸만 쓰고, 7일 지난 파일과 상한을 넘은 오래된 파일을 지우며, 링크 폴더에 쓰지 않는다 | 로컬 node | worker | 없음 | PR 전 |
| REQ11 | 합성 망 | browser-image workflow 의 `probe.ts` | 기록 줄에 정한 칸만 있고 컨테이너를 다시 띄운 뒤에도 앞 줄이 남는다 | GitHub Actions 의 Docker | worker | push 뒤 브랜치에서 workflow 실행 | PR 전 |
| REQ13 | 열쇠 파일 없이 띄운 컨테이너 | browser-image workflow 의 `probe.ts` | 지금 검사(CDP, 화면 사진, screencast, 접속 제한)가 통과하고 서비스는 `no_key` 로 답하며, 확인 창이 중계 쪽에 그대로 보인다 | GitHub Actions 의 Docker | worker | push 뒤 브랜치에서 workflow 실행 | PR 전 |
| REQ13 | 운영 배포 | 운영 저장소가 새 이미지로 배포한 뒤 기존 브라우저 동작과 `agent-browser` 묶음 확인 | 앞 Control Plane 으로 브라우저 동작이 그대로다 | 운영 | 코디네이터 | 머지 뒤 운영 배포 | PR 뒤 |
| REQ15 | 합성 망과 호스트 이름이 다른 작은 웹 서버 | browser-image workflow 의 `probe.ts` | 렌더러 상한만큼 탭을 연 뒤 프로세스와 스레드 수가 한도 인자보다 작고, 서비스 메모리 두 값이 출력된다 | GitHub Actions 의 Docker | worker | push 뒤 브랜치에서 workflow 실행 | PR 전 |
