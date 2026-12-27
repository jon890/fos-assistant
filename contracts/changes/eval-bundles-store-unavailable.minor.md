평가 문항을 평가 DB 에서 읽으므로, 그 DB 에 닿지 못하면 `/api/v1/admin/quality/eval-bundles` 도 503 `QUALITY_STORE_UNAVAILABLE` 로 거절된다. 응답의 모양은 그대로다.
