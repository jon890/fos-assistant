/** 저장소가 고정한 토스증권 공식 OpenAPI 원문이다. 갱신은 파일 이름과 버전만 바꾼다. */
export const OFFICIAL_OPENAPI_VERSION = "1.2.32";
export const OFFICIAL_OPENAPI_FILE = `openapi-${OFFICIAL_OPENAPI_VERSION}.json`;
export const OFFICIAL_OPENAPI_URL = new URL(
  `../tests/fixtures/${OFFICIAL_OPENAPI_FILE}`,
  import.meta.url,
);
