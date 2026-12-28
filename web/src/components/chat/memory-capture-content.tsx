"use client";

import { useEffect, useRef, useState } from "react";
import { cn } from "cn";
import { Button } from "@/components/ui/button";

/**
 * 새로 기억한 본문이다. 두 줄까지 보이고, 넘칠 때만 [펼치기] 를 둔다. 폭이 바뀌면 다시 잰다. 모델이 쓴 글이라 평문으로만 그린다(ADR-009).
 */
export function CaptureContent({ content }: { content: string }) {
  const text = useRef<HTMLParagraphElement>(null);
  const [open, setOpen] = useState(false);
  const [long, setLong] = useState(false);

  useEffect(() => {
    const element = text.current;
    // 펼친 동안은 넘치지 않으므로 접었을 때 잰 값을 그대로 둔다.
    if (!element || open) return;
    const measure = () =>
      setLong(element.scrollHeight > element.clientHeight + 1);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, [content, open]);

  return (
    <div className="mt-1">
      <p
        ref={text}
        data-testid="memory-capture-content"
        className={cn(
          "whitespace-pre-wrap break-words text-foreground",
          !open && "line-clamp-2",
        )}
      >
        {content}
      </p>
      {long ? (
        <Button
          size="xs"
          variant="link"
          data-testid="memory-capture-expand"
          aria-expanded={open}
          onClick={() => setOpen(!open)}
        >
          {open ? "접기" : "펼치기"}
        </Button>
      ) : null}
    </div>
  );
}
