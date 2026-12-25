---
site: wanted-co-kr
title: 원티드
domains: [wanted.co.kr, wanted.jobs]
---

## 할 수 있는 일 {#summary}

원티드 이력서를 읽어 내 원고와 비교하고, 자기소개와 프로젝트 변경을 반영할 수 있어요.

## 이력서 목록 열기와 로그인 {#browser-resume-access}

목록은 https://www.wanted.co.kr/cv/list 에서 시작한다. 범용 브라우저로 먼저 열고 읽는다. 목록 대신 '새 이력서 작성'과 상단 '회원가입/로그인'이 보이는 공개 소개 화면이면 아직 익명 화면이다. 이때 브라우저 로그인 도구 `browser_login_needed` 의 `url` 에 실제 인증 시작 주소 https://id.wanted.co.kr/login?service=wanted 를 주고, `message` 에 이력서 목록을 보려면 로그인이 필요하다고 적는다. `account` 에 공개 소개 화면 주소를 주면 서버가 이미 로그인한 화면으로 오인할 수 있으므로 비운다. 도구가 카드를 띄웠다고 답하면 사용자가 완료할 때까지 기다린다. 카드에서 돌아오면 위 이력서 목록을 다시 열어 실제 목록을 읽는다. 더 자세한 접근 판정은 `browser-access` 절을 읽는다.

## 이력서 읽고 변경안 만들기 {#browser-resume-read}

편집할 수 있는 원티드 이력서 카드만 고른다. 하나면 열고, 여러 개면 제목과 화면에 보이는 최근 수정일을 보여 주고 사용자에게 고르게 한다. PDF처럼 화면에서 편집할 수 없는 항목은 대상에서 뺀다. 선택한 이력서 제목과 화면 주소를 확인한 뒤 자기소개, 회사별 프로젝트 제목과 설명, 시작월과 종료월을 읽는다. 자세한 대응 기준은 `browser-resume-flow` 절을 읽는다.

## 이력서에 반영하기 {#browser-resume-update}

원고와 다른 칸을 변경 전후 표로 보여 준다. 사용자가 값까지 정해 준 수정은 바로 반영한다. 비서가 지은 문장을 넣을 때만 비서 제안으로 표시하고 넣기 전에 한 번 묻는다. 이력서 제목과 기존 값을 다시 확인한 뒤 한 칸씩 바꾸고, 저장 응답만 믿지 말고 이력서를 다시 열어 값을 대조한다. 자세한 저장 순서는 `browser-resume-flow`, 멈출 조건과 넘기기는 `browser-resume-blocks`, `browser-resume-handoff` 절을 읽는다.
