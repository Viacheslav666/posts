import { Megaphone } from 'lucide-react';

export function AdLabel({ ad }: { ad?: boolean }) {
  if (!ad) return null;
  return (
    <span className="inline-flex w-fit shrink-0 items-center gap-1 rounded bg-amber-100 px-1 text-[11px] font-semibold text-amber-950">
      <Megaphone className="h-3 w-3" aria-hidden />
      Реклама
    </span>
  );
}
