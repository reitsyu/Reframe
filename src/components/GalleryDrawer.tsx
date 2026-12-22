import { useState } from 'react';
import { CapturedItem } from '../types/camera';
import { Download, Trash2, X } from 'lucide-react';

interface GalleryDrawerProps {
  items: CapturedItem[];
  onDelete: (id: string) => void;
  onClearAll: () => void;
  onClose: () => void;
}

export function GalleryDrawer({ items, onDelete, onClearAll, onClose }: GalleryDrawerProps) {
  const [selectedId, setSelectedId] = useState<string | null>(items[0]?.id ?? null);
  const selected = items.find((i) => i.id === selectedId) ?? items[0] ?? null;

  const handleDownload = (item: CapturedItem) => {
    const link = document.createElement('a');
    link.href = item.dataUrl;
    const ext = item.type === 'video' && item.dataUrl.startsWith('data:video') ? 'webm' : 'png';
    link.download = `reframe_${item.resolutionLabel.replace(/\s+/g, '_').toLowerCase()}_${item.id.slice(-5)}.${ext}`;
    link.click();
  };

  return (
    <div className="fixed inset-0 z-50 flex flex-col bg-[#08080a]/96 backdrop-blur-md text-[#f2f2f3]">
      {/* Top Bar */}
      <div className="flex items-center justify-between border-b border-white/10 px-5 py-3">
        <div className="flex items-baseline gap-3">
          <h2 className="font-display text-xl font-semibold tracking-wide">Film Roll</h2>
          <span className="font-mono text-[11px] text-[#8a8a94] tabular-nums">
            {items.length} {items.length === 1 ? 'capture' : 'captures'}
          </span>
        </div>
        <div className="flex items-center gap-2">
          {items.length > 0 && (
            <button
              type="button"
              onClick={onClearAll}
              className="px-3 py-1.5 font-mono text-[10px] border border-white/12 text-[#9a9aa4] hover:border-[#dc3b3b]/60 hover:text-[#dc3b3b] transition-colors"
            >
              Clear roll
            </button>
          )}
          <button
            type="button"
            onClick={onClose}
            aria-label="Close gallery"
            className="flex h-9 w-9 items-center justify-center border border-white/12 text-[#d4d4dc] hover:border-white/30 transition-colors"
          >
            <X className="h-4 w-4" />
          </button>
        </div>
      </div>

      {/* Main Viewer */}
      {items.length === 0 ? (
        <div className="flex flex-1 flex-col items-center justify-center p-8 text-center">
          <p className="font-display text-2xl font-medium text-[#d4d4dc]">No frames captured yet</p>
          <p className="mt-2 max-w-sm text-xs text-[#8a8a94] leading-relaxed">
            Shoot a daily still, a RAW DNG frame, or an Open Gate downscaled video take from the viewfinder to inspect EXIF metadata here.
          </p>
          <button
            type="button"
            onClick={onClose}
            className="mt-5 px-5 py-2 bg-[#e5a93c] text-xs font-semibold text-[#08080a] hover:bg-[#f0b94f] transition-colors"
          >
            Return to viewfinder
          </button>
        </div>
      ) : (
        <div className="flex flex-1 flex-col lg:flex-row min-h-0">
          {/* Selected Frame Preview */}
          <div className="flex flex-1 flex-col min-h-0 bg-[#050507] p-4 lg:p-6">
            {selected && (
              <>
                <div className="flex-1 min-h-0 flex items-center justify-center">
                  <img
                    src={selected.dataUrl}
                    alt={`${selected.mode} capture ${selected.resolutionLabel}`}
                    className="max-h-full max-w-full object-contain border border-white/12"
                  />
                </div>
                <div className="mt-4 flex flex-wrap items-center justify-between gap-4 border-t border-white/10 pt-3">
                  <div className="flex flex-wrap items-center gap-x-4 gap-y-1 font-mono text-[11px] tabular-nums text-[#c4c4cc]">
                    <span className="text-[#e5a93c]">{selected.mode}</span>
                    <span>
                      {selected.width}×{selected.height}
                    </span>
                    <span>{selected.codecOrFormat}</span>
                    <span>ISO {selected.iso}</span>
                    <span>{selected.shutterLabel}</span>
                    <span>{selected.focalMm}</span>
                    <span>{selected.aperture}</span>
                    <span>{selected.kelvin}K</span>
                    <span className="text-[#8a8a94]">{selected.lutName}</span>
                    <span className="text-[#8a8a94]">{selected.fileSizeLabel}</span>
                  </div>
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => handleDownload(selected)}
                      className="flex items-center gap-1.5 px-3 py-1.5 border border-white/18 text-xs text-[#f2f2f3] hover:border-[#e5a93c] hover:text-[#e5a93c] transition-colors"
                    >
                      <Download className="h-3.5 w-3.5" />
                      Export
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        onDelete(selected.id);
                        setSelectedId(items.find((i) => i.id !== selected.id)?.id ?? null);
                      }}
                      className="flex items-center gap-1.5 px-3 py-1.5 border border-white/12 text-xs text-[#9a9aa4] hover:border-[#dc3b3b]/60 hover:text-[#dc3b3b] transition-colors"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                      Delete
                    </button>
                  </div>
                </div>
              </>
            )}
          </div>

          {/* Thumbnail Strip */}
          <div className="h-[130px] lg:h-auto lg:w-[270px] border-t lg:border-t-0 lg:border-l border-white/10 bg-[#0d0d10] overflow-x-auto lg:overflow-y-auto reframe-scroll p-3 flex lg:flex-col gap-2">
            {items.map((item) => {
              const active = selected?.id === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setSelectedId(item.id)}
                  className={`flex lg:w-full shrink-0 gap-2.5 p-1.5 text-left border transition-colors ${
                    active
                      ? 'border-[#e5a93c] bg-[#e5a93c]/10'
                      : 'border-white/8 hover:border-white/24'
                  }`}
                >
                  <img
                    src={item.dataUrl}
                    alt={item.resolutionLabel}
                    className="h-16 w-20 lg:h-12 lg:w-16 object-cover bg-black shrink-0"
                  />
                  <div className="hidden lg:flex flex-col justify-center min-w-0">
                    <span className="font-mono text-[10px] text-[#f2f2f3] truncate">
                      {item.resolutionLabel}
                    </span>
                    <span className="font-mono text-[9px] text-[#8a8a94] truncate">
                      {item.mode} · ISO {item.iso} · {item.shutterLabel}
                    </span>
                    <span className="font-mono text-[9px] text-[#64646e]">
                      {new Date(item.timestamp).toLocaleTimeString([], {
                        hour: '2-digit',
                        minute: '2-digit',
                      })}
                    </span>
                  </div>
                </button>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
}
