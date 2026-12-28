---
site: kobus-co-kr
title: 고속버스통합예매
domains: [kobus.co.kr]
---

## 할 수 있는 일 {#summary}

고속버스 시간과 남은 좌석, 요금을 찾고 예매를 도와 드려요.

## 고속버스 시간과 좌석 찾기 {#browser-search}

"토요일 서울에서 부산 가는 버스 찾아 줘" 처럼 고속버스를 찾거나 예매할 때 쓴다. 서울, 부산, 대전처럼 고속버스터미널 사이의 노선은 여기서 먼저 찾는다. 도착지 목록에 없으면 시외버스일 수 있으니 버스타고(`bustago-or-kr`)에서 찾는다. 인천공항에서 출발하는 일부 노선은 고속버스가 아니라 티머니 시외버스라고 안내한다.

https://www.kobus.co.kr/mrs/rotinf.do 를 연다. 로그인하지 않아도 좌석 화면까지 볼 수 있다. 화면 순서는 `browser-times` 와 `browser-seats` 절, 막히면 `browser-blocks` 절, 결제는 `browser-checkout` 절을 읽는다.

2026-12-28에 부산에서 서울경부로 가는 다음 날 버스로 좌석 화면까지 확인했다. 좌석을 잡은 뒤의 화면은 확인하지 못했다. 다르면 현재 화면을 따른다.
시작 주소와 좌석을 잡는 단계는 [k-skill](https://github.com/NomaDamas/k-skill)(MIT)을 참고했다.
