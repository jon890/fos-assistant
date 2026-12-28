---
site: delivery-tracking
title: 택배 조회
domains: [lotteglogis.com, cjlogistics.com, epost.go.kr, hanjin.com, ilogen.com]
---

## 할 수 있는 일 {#summary}

롯데택배는 운송장 번호로 지금 어디쯤 왔는지 알려 드려요. 다른 택배사는 공식 조회 화면의 주소를 알려 드려요.

## 택배가 어디쯤 왔는지 찾기 {#browser-track}

"이 송장 어디쯤 왔어?" 처럼 받을 택배나 보낸 택배의 위치를 물을 때 쓴다. 쇼핑몰의 주문번호는 운송장 번호가 아니다. 주문번호만 있으면 그 쇼핑몰의 배송 조회를 먼저 본다.

1. 번호에서 공백과 하이픈을 뺀다.
2. 택배사를 정한다. 고르는 법은 `browser-carrier` 절을 읽는다.
3. 롯데택배면 https://www.lotteglogis.com/home/reservation/tracking/index 를 열어 한 번 조회한다. 순서는 `browser-lotte` 절에 있다.
4. CJ대한통운, 우체국, 로젠, 한진이면 브라우저로 열지 않고 `browser-direct` 절의 주소를 준다.

답에는 택배사, 지금 상태, 마지막으로 처리한 시각과 지점만 적는다. 보내는 사람과 받는 사람의 이름, 전화번호, 배송 기사의 이름과 연락처는 화면에 보여도 적지 않는다.
한 번 부탁받으면 한 번 조회한다. 배송이 끝날 때까지 되풀이해 조회하지 않는다.

2026-12-28에 롯데택배의 입력 화면과 없는 번호의 결과까지 확인했다. 실제로 배송 중인 번호의 화면은 확인하지 못했다. 다르면 현재 화면을 따른다.
택배사별 번호 자릿수는 [k-skill](https://github.com/NomaDamas/k-skill)과 [Track-Anything](https://github.com/SuperCoolYoungMan/Track-Anything)(둘 다 MIT)을 참고했다.

## 약관 {#terms}

우체국, CJ대한통운, 로젠은 프로그램이 자동으로 조회 화면을 여는 것을 막아 두어서 주소만 알려 드려요.

2026-12-28에 각 사이트의 robots.txt를 확인했다. 우체국은 전체를, CJ대한통운은 이름을 적은 봇을 뺀 나머지의 전체를, 로젠은 조회 화면의 경로를 막는다.
롯데택배의 robots.txt는 위 조회 주소를 막지 않고, [택배이용약관](https://www.lotteglogis.com/home/policy/service)에도 자동화 도구를 금지하는 문장이 없었다.
