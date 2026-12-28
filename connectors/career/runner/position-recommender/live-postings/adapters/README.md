# Live Posting Source Adapters

새 채용 source는 이 디렉터리에 `SourceAdapter` 구현으로 추가한다.

규칙:

- adapter는 source-specific fetch, parsing, active/open evidence만 담당한다.
- adapter는 추천 순위, fit/gap, 커리어 서사 판단을 하지 않는다. 그 판단은 `/position-recommender` LLM 리포트 책임이다.
- adapter는 제목, 본문, 고용 형태의 낱말로 공고를 빼지 않는다. 마감, 대상 회사, 근무지, 주소 형식처럼 사실로 정해지는 것만 본다.
  직무가 맞는지는 모델이 공고 목록에서 고른다. 고용 형태를 알면 `employmentType` 에 담아 모델이 보게 한다.
- adapter output은 공통 `validator.ts`를 다시 통과해야 한다.
- career article, company home, search page 같은 lead는 final snapshot에 넣지 않는다.
- 새 adapter를 daily 기본값에 넣기 전에는 shadow 또는 명시 옵션으로 관찰한다.
- adapter 안에 개별 공고 URL을 하드코딩하지 않는다.
  허용되는 URL 상수는 listing/API/sitemap root처럼 discovery entrypoint에 필요한 값뿐이다.
  특정 공고는 테스트 fixture나 문서 예시로만 둔다.
- Coupang처럼 공식 detail/listing HTML이 fetch에서 차단되는 회사도 공식 sitemap처럼 접근 가능한 direct job URL source를 별도 adapter로 사용한다.
- `coupang-careers`는 공식 sitemap direct job URL을 발견한 뒤 detail fetch로 JD를 보강한다. detail이 Cloudflare 등으로 실패하면 diagnostics에 남기고 sitemap 근거만 유지한다.
  공식 adapter는 안정적으로 active/open 개별 공고를 검증할 수 있을 때 추가한다.
