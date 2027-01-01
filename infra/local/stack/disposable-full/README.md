# 실제 제품 합성 슬롯 검증

호스팅된 공개 GitHub Actions Ubuntu 러너에서만 돈다. 코드 검증과 실제 모델 회귀는 다른 검사다.

- A: 검증할 커밋의 실제 Control Plane BootJar, 실제 Web standalone 이미지, MySQL 과 기존 E2E Hermes 대역. 새로운 독립 DB 두 개와 `.invalid` 관리자만 사용한다.
- A 의 가짜 browser 표식은 Web Dockerfile 의 기존 `deps` 층을 별도로 사용해 합성 Auth.js 쿠키만 만든다. 실제 standalone 이미지나 운영 인증 경로는 바꾸지 않으며 쿠키는 프로세스 메모리에서만 전달한다.
- B: 기존 합성 topology 의 독립 sentinel. A 의 준비·조회 응답 유실·정리 전후에 B 의 DB·파일·profile·자원 목록이 그대로인지 본다.
- A 의 평가 시작은 한 번만 보내며, 응답을 버린 뒤 같은 UUID 의 실제 관리자 receipt 조회만 한다. 환경 오류 없이 E2E 두 문항의 기대 결과가 나온 `cleaned=true` 및 평가 목록 한 건을 확인해야 A 정리를 시작한다. 실패나 확인 불능이면 그 세대를 남기고 검사는 실패한다. 러너 자체는 작업 뒤 사라진다.
- 일반 `local-stack up`, 실제 사용자 인증, 공용 Codex 로그인, 외부 provider, Docker socket 공유, 운영 API, 연결 계정의 비밀값, 게시를 사용하지 않는다. 내부망과 기본 경로 부재를 확인하지만 호스트 게이트웨이까지 격리된다는 증명은 아니다. 합성 코드는 정해진 내부 주소만 호출한다.
- A 4 GiB, B 3 GiB, 호스트 2 GiB 를 예약하고 실제 메모리·디스크를 대조한다. 부족하면 `ENV_CAPACITY` 로 실패한다. 다른 일반 슬롯으로 대신하지 않는다.

이 검사는 실제 제품 한 벌과 합성 sentinel 한 벌의 근거다. 실제 제품 두 벌, Chromium/실행 공간/커넥터 실행, 실제 모델·사이트, 일반 회귀 실행기의 여러 회차 복구·재사용을 통과했다는 뜻은 아니다.
