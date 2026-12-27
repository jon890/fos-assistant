"use client";

import { Check } from "lucide-react";
import { vaultContentUrl, type VaultItem } from "@/lib/artifact-vault-api";
import { displayName } from "@/lib/my-files";

/** 사진과 파일을 함께 보이는 화면이 위에 두는 사진 수다. 휴대폰은 세 장씩, 넓은 화면은 여섯 장씩 두 줄이다(스펙 ui-redesign REQ13). */
export const RECENT_PHOTOS = 12;
const RECENT_PHOTOS_NARROW = 6;

/**
 * 사진 격자다(스펙 workspace REQ23, REQ25). 휴대폰 폭은 한 줄에 세 장, 넓으면 칸 폭을 지키며 더 놓는다.
 * `recent` 면 두 줄만 보인다. 좁은 폭에서 넘치는 사진은 그리지 않아 누르거나 초점을 둘 수 없고 그림도 받지 않는다.
 *
 * <p>칸은 정사각이고 사진은 잘라 채운다. 제목과 크기 글자는 두지 않는다. 원본을 화면에 들어오는 칸만 읽는다(설계 DECISION14).
 * 고르는 동안 누르면 열지 않고 고르거나 푼다.
 */
export function PhotoGrid({
  items,
  selecting,
  selected,
  recent = false,
  onOpen,
  onToggle,
}: {
  items: VaultItem[];
  selecting: boolean;
  selected: readonly number[];
  /** 최근 두 줄만 보인다 */
  recent?: boolean;
  onOpen(item: VaultItem): void;
  onToggle(id: number): void;
}) {
  return (
    <ul
      data-testid="my-files-photo-grid"
      className={`grid grid-cols-3 gap-1 ${recent ? "sm:grid-cols-6" : "sm:grid-cols-[repeat(auto-fill,minmax(10rem,1fr))]"}`}
    >
      {(recent ? items.slice(0, RECENT_PHOTOS) : items).map((item, index) => {
        const name = displayName(item.path, item.title);
        const picked = selected.includes(item.id);
        return (
          <li
            key={item.id}
            data-testid="my-files-photo"
            className={`min-w-0 ${recent && index >= RECENT_PHOTOS_NARROW ? "max-sm:hidden" : ""}`}
          >
            <button
              type="button"
              aria-label={selecting ? `${name} 고르기` : `${name} 크게 보기`}
              aria-pressed={selecting ? picked : undefined}
              onClick={() => (selecting ? onToggle(item.id) : onOpen(item))}
              className={`relative block aspect-square w-full overflow-hidden rounded-sm bg-muted ${picked ? "ring-2 ring-primary" : ""}`}
            >
              {/* eslint-disable-next-line @next/next/no-img-element -- 보관본 주소는 next/image 최적화를 거치지 않는다 */}
              <img
                src={vaultContentUrl(item.id)}
                alt={name}
                loading="lazy"
                decoding="async"
                className="size-full object-cover"
              />
              {selecting ? (
                <span
                  aria-hidden
                  data-testid="my-files-check"
                  className={`absolute top-1 right-1 flex size-5 items-center justify-center rounded-full border border-background ${picked ? "bg-primary text-primary-foreground" : "bg-background/70"}`}
                >
                  {picked ? <Check className="size-3.5" /> : null}
                </span>
              ) : null}
            </button>
          </li>
        );
      })}
    </ul>
  );
}
