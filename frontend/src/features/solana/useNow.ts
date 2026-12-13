import { useEffect, useState } from 'react';

const MINUTE_MS = 60_000;

/** The current time, re-read every minute, so "in 8 days" does not go stale on a page left open. */
export function useNow(): number {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), MINUTE_MS);
    return () => window.clearInterval(timer);
  }, []);
  return now;
}
