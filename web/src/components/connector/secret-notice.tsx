import Link from "next/link";
import { secretSentence } from "@/lib/connection-explain";

/**
 * 비밀값을 받는 자리의 한 줄이다. 어떻게 지키는지와 「데이터 보관 안내」 링크를 보인다
 * (docs/features/connectors/connection-explain/spec.md REQ3). 넣던 값이 사라지지 않게 안내는 새 창에서 연다.
 */
export function SecretNotice({
  secretCopied,
  provider = null,
}: {
  secretCopied: boolean;
  /** 단추로 연결하면 로그인하는 서비스의 이름이다 */
  provider?: string | null;
}) {
  return (
    <p
      data-testid="secret-notice"
      className="break-words text-xs text-muted-foreground"
    >
      {secretSentence({ secretCopied, provider })}{" "}
      <Link
        href="/privacy"
        prefetch={false}
        target="_blank"
        className="touch-area text-foreground underline underline-offset-4"
      >
        데이터 보관 안내
      </Link>
    </p>
  );
}
