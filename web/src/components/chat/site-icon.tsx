"use client";

import { useState } from "react";
import { cn } from "cn";
import type { ServiceMark } from "@/lib/service-marks";
import { ServiceIcon } from "./service-icon";

/**
 * 로그인 카드의 사이트 아이콘이다. 서버가 공개로 확인해 다시 만든 파비콘이 있으면 흰 칸 위에 그리고, 없거나 그리지 못하면 글자 아이콘이다
 * (스펙 REQ33, DECISION96). `favicon` 은 카드 상태를 읽을 때 PNG data URI 만 남긴 값이라 브라우저가 외부 그림을 요청하지 않는다. 이름은
 * 옆 글이 읽으므로 그림은 화면 읽기에서 감춘다.
 */
export function SiteIcon({
  mark,
  favicon,
  className = "size-10",
}: {
  mark: ServiceMark;
  favicon?: string | null;
  className?: string;
}) {
  // 그리지 못한 그림을 기억한다. 사이트가 바뀌어 다른 그림이 오면 다시 그려 본다
  const [broken, setBroken] = useState<string | null>(null);
  if (!favicon || favicon === broken)
    return <ServiceIcon mark={mark} className={className} />;
  return (
    <span
      className={cn(
        // oxlint-disable-next-line fos/theme-colors -- 파비콘은 흰 바탕을 전제로 그려 어두운 테마의 바탕에서는 묻힌다
        "grid shrink-0 place-items-center overflow-hidden rounded-lg bg-white p-1",
        className,
      )}
    >
      <img
        data-testid="site-favicon"
        src={favicon}
        alt=""
        className="size-full object-contain"
        onError={() => setBroken(favicon)}
      />
    </span>
  );
}
