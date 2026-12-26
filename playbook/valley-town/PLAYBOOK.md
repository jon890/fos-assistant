---
site: valley-town
title: Valley
domains: [valley.ai, valley.town]
---

## 할 수 있는 일 {#summary}

- 기업과 산업의 해설, 실적 전망, 거장의 매매, 섹터 흐름, 경제지표를 찾아 짧은 요약과 링크로 알려 줘요
- 조건에 맞는 종목을 찾고, 그 조건이 과거에 어땠는지 백테스트해요
- 원문과 표, 그림은 옮기지 않고, 주문은 하지 않아요

## 질문에 맞는 화면 고르기 {#browser-search}

먼저 연결된 금융 워크벤치에서 이미 아는 것을 읽는다. 거기에 없는 것만 이 사이트에서 찾는다. 사용자가 이 사이트를 말했거나 공시, 뉴스, 시세로 답이 모자랄 때만 연다.

아래에서 질문에 맞는 줄 하나를 골라 `https://www.valley.ai` 뒤에 주소를 붙여 바로 연다. 메뉴를 찾아다니지 않는다. 표에 없는 주소는 짐작해 만들지 않고 위쪽 메뉴에서 이름을 찾는다.

플랜은 Free, Basic, Expert 순으로 높고, 2026-12-26 에 공개 화면에서 읽었다. 조작 칸에 절 이름이 있는 화면은 2026-12-27 에 로그인해서 직접 써 봤고, 주소가 도구를 바로 연다. 열기 전에 그 절을 읽는다.

`/features/` 로 시작하는 주소는 소개 화면이다. "지금 사용해 보기" 를 누르거나 왼쪽 메뉴에서 같은 이름을 한 번 누른다. 그래도 소개만 나오면 지금 플랜에서 쓰지 못하는 기능으로 보고, 필요한 플랜을 알린다.

투자 가설을 세우거나 확인하거나 되돌아보는 부탁이면 `browser-hypothesis` 절을 먼저 읽는다.

### 기업 하나를 볼 때

| 질문 | 화면 | 주소 | 플랜 | 조작 |
| --- | --- | --- | --- | --- |
| 무엇으로 돈을 버는지, 재무, 실적 전망, 배수, 공시 | 종목 조회 | `/financials/quote` | Free | `browser-stock-tabs` |
| 가격 흐름과 차트 | 종목 가격차트 | `/markets/chart` | Free | |
| 적정 가치와 그 가정(상대가치, DCF, RIM, DDM, 역산 DCF) | 종목 가치평가 | `/valuation` | Expert | `browser-valuation` |
| 여러 기업의 지표를 한 그림에서 비교 | 커스텀 차트 | `/metric-chart` | Basic | `browser-metric-chart` |

재무 숫자를 물었으면 표가 있는 화면을 바로 연다. 2026-12-26 에 로그인한 화면에서 미국 종목 하나로 확인했다.

- 재무제표의 주소는 `/financials/quote/{티커}:US/analysis/detail/` 뒤에 손익계산서 `income-statement`, 재무상태표 `balance-sheet`, 현금흐름표 `cash-flow` 를 붙인다.
- 로그인하지 않으면 재무 분석 화면에 가입 안내창이 떠서 재무 상세를 누를 수 없다. 로그인을 먼저 부탁한다.
- 표는 늦게 뜬다. "차트 불러오는 중" 이면 한 번 더 읽는다.
- 회계연도별 표는 왼쪽이 오래된 해이고, 마지막에 최근 12개월이나 최신 분기 열이 있다.
- 총부채는 재무상태표의 "부채총계" 다. 빌린 돈만인 "총 차입금" 은 다른 줄이다.

### 산업과 경제를 볼 때

| 질문 | 화면 | 주소 | 플랜 |
| --- | --- | --- | --- |
| 산업의 관전 포인트와 밸류체인, 병목 | 산업 분석 | `/features/industry` | Expert |
| 한 주제를 깊게 다룬 글 | 스페셜 레포트 | `/premium/special-reports` | Expert |
| 나라별 경제 상태 | 국가경제 분석 | `/features/economy#country-analysis` | Expert |
| 성장, 물가 같은 하위요인 | 하위요인 분석 | `/features/economy#factor-analysis` | Expert |
| 지금이 경기의 어느 국면인지 | 경기 사이클 분석 | `/features/economy#cycle-analysis` | Expert |
| 주식, 채권 같은 자산군이 비싼지 | 자산군 밸류에이션 | `/features/economy#asset-valuation` | Expert |
| 경제지표 하나의 값과 흐름 | 경제지표 열람 | `/features/economic-indicators` | Basic |

### 지금 시장을 볼 때

| 질문 | 화면 | 주소 | 플랜 | 조작 |
| --- | --- | --- | --- | --- |
| 많이 오른 섹터와 빠진 섹터(미국, 한국) | 섹터 히트맵 | `/markets/sector-heatmap` | Free | |
| 지수, 원자재, 국채 금리의 전체 흐름 | 금융시장 동향 | `/features/market-overview` | Basic | |
| 시장과 섹터가 왜 움직였는지 | 월가아재 시황칼럼 | `/premium/wsaj-column` | Basic | |
| 지금 시장이 무슨 이야기로 움직이는지 | 실시간 내러티브 | `/features/live-narratives` | Expert | |
| 방금 나온 소식 | 실시간 속보 | `/features/live-news` | Basic | |
| 골라 정리한 뉴스 | 프리미엄 뉴스룸 | `/features/premium-news` | Basic | |
| 다가오는 경제지표 발표 | 경제지표 캘린더 | `/economy/economic-calendar` | Basic | `browser-calendar` |
| 다가오는 실적발표 | 실적발표 캘린더 | `/financials/earnings-calendar` | Basic | `browser-calendar` |

### 새 후보를 찾을 때

| 질문 | 화면 | 주소 | 플랜 | 조작 |
| --- | --- | --- | --- | --- |
| 유명 투자자가 최근 사고판 종목 | 거장 매매 | `/guru/transactions` | Basic | `browser-guru` |
| 유명 투자자 한 사람의 보유 종목 | 거장 포트폴리오 | `/guru/portfolios` | Basic | `browser-guru` |
| 여러 유명 투자자가 함께 가진 종목 | 공통 보유종목 | `/guru/common-holdings` | Basic | `browser-guru` |
| 미리 만든 전략으로 고른 종목 | 전략 리스트 | `/screener/strategies` | Basic | `browser-screener` |
| 조건을 정해 거른 종목 | 기본 스크리너 | `/screener/basic/screening` | Basic | `browser-screener` |
| 기술 지표(RSI, 이동평균 등)에 가까운 종목 | 기술 탐색 | `/markets/technical-analysis` | Basic | `browser-screener` |
| 다른 회원의 투자 생각 | 투자 인사이트 탐색 | `/competitions/valley-insights` | Free | `browser-insights` |
| 고르는 조건이 과거에 어땠는지 | 퀀트 백테스팅 | `/screener/basic/backtesting` | Expert | `browser-backtest` |

### 배우거나 의견을 볼 때

| 질문 | 화면 | 주소 | 플랜 |
| --- | --- | --- | --- |
| 다른 투자자의 생각과 반대 의견, 질문답변 | 커뮤니티 | `/space` | Free |
| 이어지는 연재 글 | 시리즈 | `/space/series` | Free |
| 모르는 투자 용어와 강의 | 아카데미 | `/features/training` | Basic, 일부 Expert |
| 어떤 콘텐츠가 언제 올라오는지 | 콘텐츠 시간표 | `/premium/timetable` | Free |
| 사용자가 이 사이트에 적어 둔 포트폴리오 | 포트폴리오 대시보드 | `/portfolio-dashboard` | Basic |
| 그 포트폴리오의 위험과 쏠림 | 포트폴리오 분석 | `/portfolio/analysis` | Expert |

포트폴리오 화면은 사용자가 직접 보라고 했을 때만 연다. 포트폴리오를 만들거나 고치지 않는다.

연 화면의 내용이 질문과 다르면 다른 메뉴를 차례로 뒤지지 말고 찾지 못했다고 알린다.

## 여러 화면이 필요한 질문의 순서 {#browser-recipes}

한 질문에 여는 화면은 아래 순서대로 하나씩이다. 앞 화면에서 답이 나오면 멈춘다.

- 투자 가설을 세우거나 확인하기: `browser-hypothesis` 절의 단계 가운데 지금 물은 단계 하나만 한다.
- 새 후보를 변화와 병목에서 찾기(기본): 워크벤치에서 고른 병목의 산업 분석이나 스페셜 레포트를 본다. 그다음 후보의 종목 조회를 연다.
- 새 후보를 많이 빠진 섹터에서 찾기(사용자가 섹터나 히트맵을 말했을 때): 섹터는 연결된 시세 도구로 먼저 고르고, 읽지 못할 때만 섹터 히트맵을 연다. 빠진 까닭은 시황칼럼에서 보고, 후보의 종목 조회를 연다.
- 새 후보를 유명 투자자에게서 찾기: 공통 보유종목이나 거장 매매를 본 뒤 후보의 종목 조회를 연다. 보유 공시는 늦게 나오므로 기준 날짜를 함께 적고, 지금도 가졌다고 쓰지 않는다.
- 새 후보를 조건으로 찾기: 기본 스크리너로 찾고 후보의 종목 조회를 연다. 그 조건이 과거에 통했는지 물었을 때만 백테스팅을 돌린다.
- 기업 하나를 살펴보기: 종목 조회의 "실적 및 전망" 과 "밸류에이션" 탭을 본다. 살 값을 물었으면 `browser-valuation` 절을 따른다. 반대 의견을 물었을 때만 커뮤니티를 본다.
- 이번 주 일정 보기: 실적발표 캘린더나 경제지표 캘린더 가운데 물은 것 하나를 연다.

## 지킬 것 {#browser-rules}

- 사용자가 대화에서 시킨 일에 필요한 화면만 하나씩 차례로 연다. 여러 화면을 한꺼번에 열지 않는다.
- 목록을 끝까지 넘기며 모으지 않는다. 브라우저 공통 요령의 "더 보기" 와 다음 쪽 읽기보다 이 줄을 따른다. 보이는 목록에서 고르고, 없으면 검색어를 좁힌다.
- 정해진 시각에 저절로 도는 일에서는 이 사이트를 열지 않는다. 예약해 달라고 하면 약관 때문에 하지 않는다고 알린다.
- 답과 메모에는 자기 말로 쓴 짧은 요약과 그 화면의 링크만 남긴다. 원문 문단, 표, 그림을 옮기거나 파일로 저장하지 않는다. 사용자가 전문을 달라고 해도 요약과 링크를 준다.
- 조건을 바꾸고 결과를 보는 단추는 누른다. 저장, 등록, 발행을 부탁받으면 화면을 열기 전에 `browser-handoff` 절을 읽는다.

## 약관 {#terms}

Valley 이용약관은 자동 프로그램의 접속과 수집, 자료의 복제와 공유를 금지해요.
첫 줄은 `site_terms` 지시에 따라 안내한다. 비서는 사용자가 대화에서 부탁한 질문 하나에 필요한 화면만 본다. 2026-11-16 에 시행된 약관을 2026-12-26 에 읽었다.
