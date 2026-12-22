import { useEffect, useRef } from 'react';
import { ScopeMode } from '../types/camera';
import { computeScopes } from '../utils/imagePipeline';

interface ScopesOverlayProps {
  scopeMode: ScopeMode;
  sampleCanvas: HTMLCanvasElement | null;
  revision: number;
  compact?: boolean;
  onCycle: () => void;
}

export function ScopesOverlay({
  scopeMode,
  sampleCanvas,
  revision,
  compact = false,
  onCycle,
}: ScopesOverlayProps) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);

  useEffect(() => {
    if (scopeMode === 'OFF' || !sampleCanvas || !canvasRef.current) return;
    const outCanvas = canvasRef.current;
    const oCtx = outCanvas.getContext('2d');
    const sCtx = sampleCanvas.getContext('2d', { willReadFrequently: true });
    if (!oCtx || !sCtx) return;

    const sw = sampleCanvas.width;
    const sh = sampleCanvas.height;
    if (sw === 0 || sh === 0) return;

    const w = outCanvas.width;
    const h = outCanvas.height;
    oCtx.clearRect(0, 0, w, h);

    // Subtle IRE graticule lines
    oCtx.strokeStyle = 'rgba(255,255,255,0.12)';
    oCtx.lineWidth = 1;
    [0.25, 0.5, 0.75].forEach((frac) => {
      const y = Math.round(h * frac) + 0.5;
      oCtx.beginPath();
      oCtx.moveTo(0, y);
      oCtx.lineTo(w, y);
      oCtx.stroke();
    });

    const imgData = sCtx.getImageData(0, 0, sw, sh);

    if (scopeMode === 'HISTO') {
      const { luma, r, g, b, maxCount } = computeScopes(imgData);
      const bins = luma.length;

      const drawChannel = (arr: Uint32Array, stroke: string, fill?: string) => {
        oCtx.beginPath();
        oCtx.moveTo(0, h);
        for (let i = 0; i < bins; i++) {
          const x = (i / (bins - 1)) * w;
          const norm = Math.min(1, arr[i] / maxCount);
          const y = h - norm * (h - 5);
          oCtx.lineTo(x, y);
        }
        oCtx.lineTo(w, h);
        oCtx.closePath();
        if (fill) {
          oCtx.fillStyle = fill;
          oCtx.fill();
        }
        oCtx.strokeStyle = stroke;
        oCtx.lineWidth = 1.1;
        oCtx.stroke();
      };

      drawChannel(r, 'rgba(235, 92, 92, 0.7)');
      drawChannel(g, 'rgba(92, 214, 132, 0.7)');
      drawChannel(b, 'rgba(96, 158, 245, 0.7)');
      drawChannel(luma, 'rgba(245, 245, 247, 0.9)', 'rgba(245, 245, 247, 0.14)');
    } else if (scopeMode === 'WAVEFORM') {
      // Real luminance waveform projection
      const data = imgData.data;
      oCtx.fillStyle = 'rgba(130, 238, 172, 0.34)';
      const colStep = Math.max(1, Math.floor(sw / w));
      const rowStep = 2;
      for (let x = 0; x < sw; x += colStep) {
        const dx = (x / sw) * w;
        for (let y = 0; y < sh; y += rowStep) {
          const idx = (y * sw + x) * 4;
          const l = 0.2126 * data[idx] + 0.7152 * data[idx + 1] + 0.0722 * data[idx + 2];
          const dy = h - (l / 255) * (h - 4) - 2;
          oCtx.fillRect(dx, dy, 1.35, 1.35);
        }
      }
      // Subtle 100 / 0 reference markers
      oCtx.fillStyle = 'rgba(255,255,255,0.45)';
      oCtx.font = '500 8px "IBM Plex Mono", monospace';
      oCtx.fillText('100', 3, 9);
      oCtx.fillText('50', 3, h / 2 - 2);
      oCtx.fillText('0', 3, h - 3);
    }
  }, [scopeMode, sampleCanvas, revision]);

  if (scopeMode === 'OFF') return null;

  return (
    <button
      type="button"
      onClick={onCycle}
      title="Cycle scope (Histogram / Waveform / Off)"
      className={`group flex flex-col bg-[#08080a]/78 backdrop-blur-sm border border-white/14 transition-colors hover:border-white/30 focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-[#e5a93c] ${
        compact ? 'w-[108px] p-1' : 'w-[144px] p-1.5'
      }`}
    >
      <div className="flex w-full items-center justify-between pb-0.5 text-[9px] font-mono tracking-[0.06em] text-[#a8a8b2]">
        <span>{scopeMode === 'HISTO' ? 'RGB HISTO' : 'LUMA WFM'}</span>
        <span className="text-[#64646e] group-hover:text-[#e5a93c]">
          {scopeMode === 'HISTO' ? 'WFM' : 'OFF'}
        </span>
      </div>
      <canvas
        ref={canvasRef}
        width={compact ? 100 : 132}
        height={compact ? 40 : 52}
        className="block w-full"
      />
    </button>
  );
}
