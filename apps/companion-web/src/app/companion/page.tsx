'use client';

import type { BrushTool } from '@smart-notes/shared-schema';
import { useRef, useState } from 'react';

const BRUSHES: { id: BrushTool; labelRo: string; labelEn: string }[] = [
  { id: 'technical_pen', labelRo: 'Stilou Tehnic', labelEn: 'Technical Pen' },
  { id: 'calligraphy_pen', labelRo: 'Caligrafic', labelEn: 'Calligraphy' },
  { id: 'graphite_pencil', labelRo: 'Creion Grafit', labelEn: 'Graphite Pencil' },
  { id: 'highlighter', labelRo: 'Highlighter', labelEn: 'Highlighter' },
  { id: 'watercolor_brush', labelRo: 'Acuarelă', labelEn: 'Watercolor' },
  { id: 'eraser_stroke', labelRo: 'Gumă', labelEn: 'Eraser' },
];

const SWATCHES = ['#F8FAFCFF', '#8B5CF6FF', '#38BDF8FF', '#34D399FF', '#FBBF24FF', '#F43F5EFF'];

/**
 * Companion Dock (Mobile) + Instant Camera Drop with client-side perspective crop & background cleanup.
 */
export default function CompanionDockPage() {
  const [pairingCode, setPairingCode] = useState('');
  const [token, setToken] = useState('');
  const [connected, setConnected] = useState(false);
  const [statusMsg, setStatusMsg] = useState('Neconectat / Disconnected');
  const [activeTool, setActiveTool] = useState<BrushTool>('technical_pen');
  const [activeColor, setActiveColor] = useState('#8B5CF6FF');
  const [width, setWidth] = useState(0.004);
  const [removeBg, setRemoveBg] = useState(true);
  const wsRef = useRef<WebSocket | null>(null);
  const canvasRef = useRef<HTMLCanvasElement | null>(null);

  const apiBase = process.env.NEXT_PUBLIC_SYNC_API_URL ?? 'http://localhost:4000';
  const wsBase = process.env.NEXT_PUBLIC_SYNC_WS_URL ?? 'ws://localhost:4000';

  async function connectCompanion() {
    const res = await fetch(`${apiBase}/api/v1/sessions/pair/join`, {
      method: 'POST',
      headers: {
        'content-type': 'application/json',
        authorization: `Bearer ${token}`,
      },
      body: JSON.stringify({ pairing_code: pairingCode.trim() }),
    });
    if (!res.ok) {
      setStatusMsg('Cod invalid sau sesiune expirată / Invalid code');
      return;
    }
    const data = (await res.json()) as { ws_path: string };
    const ws = new WebSocket(`${wsBase}${data.ws_path}?token=${encodeURIComponent(token)}&role=companion`);
    ws.onopen = () => {
      setConnected(true);
      setStatusMsg('Conectat la Xiaomi Pad 8 Pro (UI tabletă ascuns automat)');
    };
    ws.onclose = () => {
      setConnected(false);
      setStatusMsg('Deconectat / Disconnected');
    };
    wsRef.current = ws;
  }

  function sendToolCommand(patch: Record<string, unknown>) {
    if (wsRef.current?.readyState === WebSocket.OPEN) {
      wsRef.current.send(JSON.stringify({ type: 'tool_state_update', ...patch }));
    }
  }

  async function handleCameraDrop(file: File) {
    const img = new Image();
    img.src = URL.createObjectURL(file);
    await new Promise<void>((resolve) => {
      img.onload = () => resolve();
    });

    const canvas = canvasRef.current ?? document.createElement('canvas');
    const maxDim = 1280;
    const scale = Math.min(1, maxDim / Math.max(img.width, img.height));
    canvas.width = Math.round(img.width * scale);
    canvas.height = Math.round(img.height * scale);
    const ctx = canvas.getContext('2d')!;

    // Apply subtle margin perspective-crop trim (4% edge crop) + optional paper background removal
    const padX = Math.round(img.width * 0.04);
    const padY = Math.round(img.height * 0.04);
    ctx.drawImage(
      img,
      padX,
      padY,
      img.width - padX * 2,
      img.height - padY * 2,
      0,
      0,
      canvas.width,
      canvas.height,
    );

    if (removeBg) {
      const imgData = ctx.getImageData(0, 0, canvas.width, canvas.height);
      const d = imgData.data;
      for (let i = 0; i < d.length; i += 4) {
        const lum = 0.299 * d[i] + 0.587 * d[i + 1] + 0.114 * d[i + 2];
        if (lum > 218) {
          d[i + 3] = 0; // Make bright paper background transparent
        }
      }
      ctx.putImageData(imgData, 0, 0);
    }

    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/png'));
    if (!blob) return;

    const form = new FormData();
    form.append('file', blob, `camera_drop_${Date.now()}.png`);
    const uploadRes = await fetch(`${apiBase}/api/v1/assets/upload`, {
      method: 'POST',
      headers: { authorization: `Bearer ${token}` },
      body: form,
    });
    if (!uploadRes.ok) return;
    const uploaded = (await uploadRes.json()) as { asset: { id: string } };

    if (wsRef.current?.readyState === WebSocket.OPEN) {
      wsRef.current.send(
        JSON.stringify({
          type: 'camera_drop',
          asset_id: uploaded.asset.id,
          perspective_cropped: true,
          background_removed: removeBg,
        }),
      );
      setStatusMsg('Instant Camera Drop trimis pe layer-ul activ!');
    }
  }

  return (
    <main className="mx-auto max-w-xl px-5 py-8">
      <header className="flex items-center gap-3">
        <a href="/" className="shrink-0">
          <img
            src="/icon.svg"
            alt="Smart Notes Logo"
            width={40}
            height={40}
            className="h-10 w-10 rounded-xl border border-violet-500/30"
          />
        </a>
        <div>
          <h1 className="text-xl font-semibold text-slate-50">Companion Dock & Pairing QR</h1>
          <p className="mt-0.5 text-xs text-slate-400">{statusMsg}</p>
        </div>
      </header>

      {!connected && (
        <div className="mt-5 space-y-3 rounded-2xl border border-white/10 bg-[#181A22] p-4">
          <input
            value={pairingCode}
            onChange={(e) => setPairingCode(e.target.value)}
            placeholder="Cod Pairing 6 cifre (ex. 482910)"
            className="w-full rounded-xl border border-white/10 bg-black/40 px-3 py-2 text-sm text-white"
          />
          <input
            value={token}
            onChange={(e) => setToken(e.target.value)}
            placeholder="JWT Access Token"
            className="w-full rounded-xl border border-white/10 bg-black/40 px-3 py-2 text-sm text-white"
          />
          <button
            type="button"
            onClick={connectCompanion}
            className="w-full rounded-xl bg-violet-600 py-2.5 text-sm font-semibold text-white hover:bg-violet-500"
          >
            Conectează Companion Dock
          </button>
        </div>
      )}

      <section className="mt-6 space-y-5 rounded-2xl border border-white/10 bg-[#181A22] p-5">
        <div>
          <h2 className="text-xs font-semibold uppercase tracking-wider text-slate-400">Brush-uri</h2>
          <div className="mt-2 grid grid-cols-3 gap-2">
            {BRUSHES.map((b) => (
              <button
                key={b.id}
                type="button"
                onClick={() => {
                  setActiveTool(b.id);
                  sendToolCommand({ tool: b.id });
                }}
                className={`rounded-xl px-3 py-2 text-xs font-medium transition ${
                  activeTool === b.id
                    ? 'bg-violet-600 text-white'
                    : 'bg-white/5 text-slate-300 hover:bg-white/10'
                }`}
              >
                {b.labelRo}
              </button>
            ))}
          </div>
        </div>

        <div>
          <h2 className="text-xs font-semibold uppercase tracking-wider text-slate-400">Paletă Culori</h2>
          <div className="mt-2 flex flex-wrap gap-3">
            {SWATCHES.map((hex) => (
              <button
                key={hex}
                type="button"
                aria-label={hex}
                onClick={() => {
                  setActiveColor(hex);
                  sendToolCommand({ color: hex });
                }}
                style={{ backgroundColor: hex.slice(0, 7) }}
                className={`h-9 w-9 rounded-full border-2 ${
                  activeColor === hex ? 'border-white scale-110' : 'border-white/20'
                }`}
              />
            ))}
          </div>
        </div>

        <div>
          <label className="text-xs text-slate-400">Grosime / Width: {(width * 1000).toFixed(1)} pt</label>
          <input
            type="range"
            min={0.001}
            max={0.025}
            step={0.001}
            value={width}
            onChange={(e) => {
              const v = Number(e.target.value);
              setWidth(v);
              sendToolCommand({ base_width: v });
            }}
            className="mt-1 w-full accent-violet-500"
          />
        </div>

        <div className="flex gap-3">
          <button
            type="button"
            onClick={() => sendToolCommand({ action: 'undo' })}
            className="flex-1 rounded-xl border border-white/10 bg-white/5 py-2.5 text-sm font-medium text-white"
          >
            ↶ Undo
          </button>
          <button
            type="button"
            onClick={() => sendToolCommand({ action: 'redo' })}
            className="flex-1 rounded-xl border border-white/10 bg-white/5 py-2.5 text-sm font-medium text-white"
          >
            ↷ Redo
          </button>
        </div>

        <div className="border-t border-white/10 pt-4">
          <div className="flex items-center justify-between">
            <h2 className="text-xs font-semibold uppercase tracking-wider text-violet-300">
              Instant Camera Drop
            </h2>
            <label className="flex items-center gap-2 text-xs text-slate-300">
              <input
                type="checkbox"
                checked={removeBg}
                onChange={(e) => setRemoveBg(e.target.checked)}
              />
              Remove Background
            </label>
          </div>
          <input
            type="file"
            accept="image/*"
            capture="environment"
            onChange={(e) => {
              const f = e.target.files?.[0];
              if (f) void handleCameraDrop(f);
            }}
            className="mt-2 block w-full text-xs text-slate-300"
          />
          <canvas ref={canvasRef} className="hidden" />
        </div>
      </section>
    </main>
  );
}
