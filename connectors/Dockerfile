# build context 는 저장소 root 다. connectors/ 바로 아래 플러그인과 커리어 모듈 안의 플러그인(connectors/career/plugin)을 함께 묶는다.
# 복사할 범위는 같은 자리의 Dockerfile.dockerignore 가 정한다.
FROM oven/bun:1.4.5-alpine@sha256:da816670775f4c2b4e990b6b1847cf5540dcdc721a42033dd331ce7a88ba6a3b AS build
ARG SOURCE_COMMIT
WORKDIR /src
# 소스보다 의존성 층을 먼저 두어 lockfile이 같으면 설치를 재사용한다.
COPY connectors/github/package.json connectors/github/bun.lock connectors/github/
COPY connectors/gmail/package.json connectors/gmail/bun.lock connectors/gmail/
COPY connectors/naver-blog/package.json connectors/naver-blog/bun.lock connectors/naver-blog/
COPY connectors/naver-shopping/package.json connectors/naver-shopping/bun.lock connectors/naver-shopping/
COPY connectors/tossinvest/package.json connectors/tossinvest/bun.lock connectors/tossinvest/
# 커리어 로컬 실행기 번들(career-local.js)은 scripts/ 패키지의 의존성으로 빌드하므로 그 패키지도 설치한다.
COPY connectors/career/plugin/package.json connectors/career/plugin/bun.lock connectors/career/plugin/
COPY connectors/career/scripts/package.json connectors/career/scripts/bun.lock connectors/career/scripts/
# 커리어 모듈(connectors/career/)은 패키지가 아니므로 lockfile 이 있는 디렉터리만 설치한다.
RUN set -e; for lock in connectors/*/bun.lock connectors/career/*/bun.lock; do bun install --cwd "$(dirname "$lock")" --frozen-lockfile --network-concurrency=1; done
COPY connectors connectors
RUN bun run connectors/package.ts build /bundle "$SOURCE_COMMIT"

FROM scratch AS bundle
COPY --from=build /bundle /bundle
# 실행용 이미지가 아니다. docker create/cp만 쓰고 start/run하지 않는다.
CMD ["/none"]
