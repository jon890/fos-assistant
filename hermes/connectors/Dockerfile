# build context 는 저장소 root 다. hermes/connectors 밖의 커리어 플러그인(connectors/career)도 함께 묶는다.
# 복사할 범위는 같은 자리의 Dockerfile.dockerignore 가 정한다.
FROM oven/bun:1.3.14-alpine@sha256:5acc90a93e91ff07bf72aa90a7c9f0fa189765aec90b47bdbf2152d2196383c0 AS build
ARG SOURCE_COMMIT
WORKDIR /src
# 소스보다 의존성 층을 먼저 두어 lockfile이 같으면 설치를 재사용한다.
COPY hermes/connectors/gmail/package.json hermes/connectors/gmail/bun.lock hermes/connectors/gmail/
COPY hermes/connectors/naver-blog/package.json hermes/connectors/naver-blog/bun.lock hermes/connectors/naver-blog/
COPY hermes/connectors/naver-shopping/package.json hermes/connectors/naver-shopping/bun.lock hermes/connectors/naver-shopping/
COPY hermes/connectors/tossinvest/package.json hermes/connectors/tossinvest/bun.lock hermes/connectors/tossinvest/
# 커리어 로컬 실행기 번들(career-local.js)은 scripts/ 패키지의 의존성으로 빌드하므로 그 패키지도 설치한다.
COPY connectors/career/plugin/package.json connectors/career/plugin/bun.lock connectors/career/plugin/
COPY connectors/career/scripts/package.json connectors/career/scripts/bun.lock connectors/career/scripts/
RUN set -e; for connector in hermes/connectors/*/ connectors/career/plugin/ connectors/career/scripts/; do bun install --cwd "$connector" --frozen-lockfile --network-concurrency=1; done
COPY hermes/connectors hermes/connectors
COPY connectors/career connectors/career
RUN bun run hermes/connectors/package.ts build /bundle "$SOURCE_COMMIT"

FROM scratch AS bundle
COPY --from=build /bundle /bundle
# 실행용 이미지가 아니다. docker create/cp만 쓰고 start/run하지 않는다.
CMD ["/none"]
