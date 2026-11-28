export function formatRate(kbps: number): string {
  if (!Number.isFinite(kbps) || kbps < 0) return '0 KiB/s';
  if (kbps >= 1024) return `${(kbps / 1024).toFixed(2)} MiB/s`;
  return `${kbps.toFixed(1)} KiB/s`;
}
