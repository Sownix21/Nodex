import { formatRate } from './formatRate';
import {
  Area,
  AreaChart,
  CartesianGrid,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';

export interface HistoryPoint {
  time: number;
  cpu: number | null;
  ram: number | null;
  rx: number | null;
  tx: number | null;
}

function formatSampleTime(timestamp: number) {
  return new Date(timestamp).toLocaleTimeString([], {hour12: false});
}

interface Labels {
  download: string;
  liveChart: string;
  networkTraffic: string;
  upload: string;
}

export default function LiveCharts({ currentHistory, isPro, t }: {currentHistory: HistoryPoint[]; isPro: boolean; t: Labels}) {
  return (
    <div className={`grid grid-cols-1 gap-4 ${isPro ? 'xl:grid-cols-2' : ''}`}>
      <div className="rounded-2xl border border-white/10 bg-slate-900/60 p-4 backdrop-blur-xl">
        <div className="mb-3 flex items-center justify-between">
          <h3 className="text-sm font-semibold text-white">
            {t.liveChart} — CPU & RAM (%)
          </h3>
          <div className="flex items-center gap-3 text-[11px]">
            <span className="flex items-center gap-1.5 text-cyan-300">
              <span className="h-2 w-2 rounded-full bg-cyan-400" /> CPU
            </span>
            <span className="flex items-center gap-1.5 text-indigo-300">
              <span className="h-2 w-2 rounded-full bg-indigo-400" /> RAM
            </span>
          </div>
        </div>
        <div className="h-56 w-full">
          <ResponsiveContainer width="100%" height="100%">
            <AreaChart data={currentHistory}>
              <defs>
                <linearGradient id="cpuGrad" x1="0" y1="0" x2="0" y2="1">
                  <stop offset="5%" stopColor="var(--nodex-cpu)" stopOpacity={0.35} />
                  <stop offset="95%" stopColor="var(--nodex-cpu)" stopOpacity={0} />
                </linearGradient>
                <linearGradient id="ramGrad" x1="0" y1="0" x2="0" y2="1">
                  <stop offset="5%" stopColor="var(--nodex-ram)" stopOpacity={0.35} />
                  <stop offset="95%" stopColor="var(--nodex-ram)" stopOpacity={0} />
                </linearGradient>
              </defs>
              <CartesianGrid strokeDasharray="3 3" stroke="rgba(148,163,184,0.1)" />
              <XAxis type="number" domain={['dataMin', 'dataMax']} tickFormatter={formatSampleTime} dataKey="time" stroke="#64748b" fontSize={10} tickLine={false} />
              <YAxis domain={[0, 100]} stroke="#64748b" fontSize={10} tickLine={false} />
              <Tooltip labelFormatter={label => formatSampleTime(Number(label))}
                contentStyle={{
                  backgroundColor: '#0f172a',
                  border: '1px solid rgba(255,255,255,0.12)',
                  borderRadius: '12px',
                  fontSize: '12px',
                }}
                formatter={(val: unknown) => [`${Number(val ?? 0).toFixed(1)}%`]}
              />
              <Area
                type="linear"
                dataKey="cpu"
                name="CPU"
                stroke="var(--nodex-cpu)"
                strokeWidth={2}
                fill="url(#cpuGrad)"
                isAnimationActive={false}
              />
              <Area
                type="linear"
                dataKey="ram"
                name="RAM"
                stroke="var(--nodex-ram)"
                strokeWidth={2}
                fill="url(#ramGrad)"
                isAnimationActive={false}
              />
            </AreaChart>
          </ResponsiveContainer>
        </div>
      </div>

      {isPro && (
        <div className="rounded-2xl border border-white/10 bg-slate-900/60 p-4 backdrop-blur-xl">
          <div className="mb-3 flex items-center justify-between">
            <h3 className="text-sm font-semibold text-white">
              {t.networkTraffic} (KiB/s)
            </h3>
            <div className="flex items-center gap-3 text-[11px]">
              <span className="flex items-center gap-1.5 text-emerald-300">
                <span className="h-2 w-2 rounded-full bg-emerald-400" /> {t.download}
              </span>
              <span className="flex items-center gap-1.5 text-sky-300">
                <span className="h-2 w-2 rounded-full bg-sky-400" /> {t.upload}
              </span>
            </div>
          </div>
          <div className="h-56 w-full">
            <ResponsiveContainer width="100%" height="100%">
              <AreaChart data={currentHistory}>
                <defs>
                  <linearGradient id="rxGrad" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="5%" stopColor="var(--nodex-rx)" stopOpacity={0.35} />
                    <stop offset="95%" stopColor="var(--nodex-rx)" stopOpacity={0} />
                  </linearGradient>
                  <linearGradient id="txGrad" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="5%" stopColor="var(--nodex-tx)" stopOpacity={0.35} />
                    <stop offset="95%" stopColor="var(--nodex-tx)" stopOpacity={0} />
                  </linearGradient>
                </defs>
                <CartesianGrid strokeDasharray="3 3" stroke="rgba(148,163,184,0.1)" />
                <XAxis type="number" domain={['dataMin', 'dataMax']} tickFormatter={formatSampleTime} dataKey="time" stroke="#64748b" fontSize={10} tickLine={false} />
                <YAxis stroke="#64748b" fontSize={10} tickLine={false} />
                <Tooltip labelFormatter={label => formatSampleTime(Number(label))}
                  contentStyle={{
                    backgroundColor: '#0f172a',
                    border: '1px solid rgba(255,255,255,0.12)',
                    borderRadius: '12px',
                    fontSize: '12px',
                  }}
                  formatter={(val: unknown) => [formatRate(Number(val ?? 0))]}
                />
                <Area
                  type="linear"
                  dataKey="rx"
                  name={t.download}
                  stroke="var(--nodex-rx)"
                  strokeWidth={2}
                  fill="url(#rxGrad)"
                  isAnimationActive={false}
                />
                <Area
                  type="linear"
                  dataKey="tx"
                  name={t.upload}
                  stroke="var(--nodex-tx)"
                  strokeWidth={2}
                  fill="url(#txGrad)"
                  isAnimationActive={false}
                />
              </AreaChart>
            </ResponsiveContainer>
          </div>
        </div>
      )}
    </div>
  );
}
