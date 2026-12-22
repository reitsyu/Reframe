import {
  CameraSettings,
  CodecFormat,
  DesqueezeRatio,
  GridOverlay,
  GuideRatio,
  PhotoFormat,
} from '../types/camera';
import {
  BITRATE_QUICK_STOPS,
  CODEC_META,
  DESQUEEZE_OPTIONS,
  FPS_OPTIONS,
  GUIDE_RATIOS,
  LUT_PROFILES,
  OPEN_GATE_PRESETS,
  PHOTO_FORMAT_META,
  VIDEO_PROFILES,
} from '../data/presets';
import {
  estimateBitrateMbps,
  formatRecordTimeRemaining,
  getOpenGatePreset,
} from '../utils/imagePipeline';
import { X } from 'lucide-react';

interface OpenGateSheetProps {
  settings: CameraSettings;
  onUpdate: (patch: Partial<CameraSettings>) => void;
  onClose: () => void;
}

export function OpenGateSheet({ settings, onUpdate, onClose }: OpenGateSheetProps) {
  const activePreset = getOpenGatePreset(settings.openGateId);
  const bitrate = estimateBitrateMbps(activePreset, settings);
  const recordTime = formatRecordTimeRemaining(bitrate, 128);
  const isPhoto = settings.mode === 'PHOTO' || settings.mode === 'RAW';

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-end bg-black/68 backdrop-blur-xs">
      <div
        className="flex h-full w-full max-w-[460px] flex-col border-l border-white/12 bg-[#0d0d10] text-[#f2f2f3]"
        role="dialog"
        aria-label="Open Gate and Format Settings"
      >
        {/* Header */}
        <div className="flex items-center justify-between border-b border-white/10 px-5 py-3.5">
          <div>
            <h2 className="font-display text-xl font-semibold tracking-wide text-[#f2f2f3]">
              Open Gate & Format
            </h2>
            <p className="font-mono text-[10px] text-[#8a8a94] tracking-[0.04em]">
              {activePreset.width}×{activePreset.height} · {activePreset.aspect} · {bitrate} Mb/s · ~{recordTime} on 128GB
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close format settings"
            className="flex h-9 w-9 items-center justify-center border border-white/12 text-[#a8a8b2] hover:border-white/30 hover:text-white transition-colors"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Scrollable Config Deck */}
        <div className="flex-1 overflow-y-auto reframe-scroll divide-y divide-white/8">
          {/* Open Gate Downscale Ladder */}
          <section className="px-5 py-4">
            <div className="flex items-center justify-between mb-3">
              <h3 className="text-xs font-medium tracking-[0.02em] text-[#d4d4dc]">
                Sensor gate & downscale
              </h3>
              <button
                type="button"
                onClick={() => onUpdate({ showCropCompare: !settings.showCropCompare })}
                className={`px-2 py-0.5 font-mono text-[10px] border transition-colors ${
                  settings.showCropCompare
                    ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/12'
                    : 'border-white/14 text-[#9a9aa4] hover:text-white'
                }`}
              >
                {settings.showCropCompare ? 'Compare on' : 'Compare 16:9'}
              </button>
            </div>

            <div className="grid grid-cols-1 gap-1.5">
              {OPEN_GATE_PRESETS.map((preset) => {
                const selected = preset.id === settings.openGateId;
                const estMbps = estimateBitrateMbps(preset, settings);
                return (
                  <button
                    key={preset.id}
                    type="button"
                    onClick={() => onUpdate({ openGateId: preset.id })}
                    className={`flex items-center justify-between px-3 py-2.5 text-left border transition-colors ${
                      selected
                        ? 'border-[#e5a93c] bg-[#e5a93c]/10'
                        : 'border-white/8 bg-[#121216] hover:border-white/22'
                    }`}
                  >
                    <div className="min-w-0 pr-3">
                      <div className="flex items-center gap-2">
                        <span className="font-mono text-xs font-medium text-[#f2f2f3]">
                          {preset.shortLabel}
                        </span>
                        <span className="font-mono text-[10px] text-[#8a8a94] tabular-nums">
                          {preset.width}×{preset.height}
                        </span>
                        {preset.downscaledFrom4K && (
                          <span className="font-mono text-[9px] text-[#e5a93c]">
                            4K→OG
                          </span>
                        )}
                      </div>
                      <p className="mt-0.5 text-[11px] text-[#8a8a94] truncate">
                        {preset.note}
                      </p>
                    </div>
                    <div className="shrink-0 text-right font-mono tabular-nums">
                      <div className="text-[11px] text-[#d4d4dc]">{estMbps} Mb/s</div>
                      <div className="text-[9px] text-[#787882]">
                        {preset.sensorHeightPct}% height
                      </div>
                    </div>
                  </button>
                );
              })}
            </div>
          </section>

          {/* Frame Rate & Codec (or Photo Format) */}
          <section className="px-5 py-4 space-y-4">
            {!isPhoto ? (
              <>
                <div>
                  <h3 className="mb-2 text-xs font-medium text-[#d4d4dc]">Frame rate</h3>
                  <div className="grid grid-cols-4 gap-1.5">
                    {FPS_OPTIONS.map((fps) => {
                      const active = settings.fps === fps;
                      return (
                        <button
                          key={fps}
                          type="button"
                          onClick={() => onUpdate({ fps })}
                          className={`h-9 font-mono text-[11px] tabular-nums border transition-colors ${
                            active
                              ? 'border-[#e5a93c] bg-[#e5a93c]/12 text-[#f2f2f3]'
                              : 'border-white/10 text-[#9a9aa4] hover:border-white/25 hover:text-white'
                          }`}
                        >
                          {fps}
                        </button>
                      );
                    })}
                  </div>
                </div>

                <div>
                  <h3 className="mb-2 text-xs font-medium text-[#d4d4dc]">Codec & pipeline</h3>
                  <div className="grid grid-cols-2 gap-1.5">
                    {(Object.keys(CODEC_META) as CodecFormat[]).map((c) => {
                      const active = settings.codec === c;
                      const meta = CODEC_META[c];
                      return (
                        <button
                          key={c}
                          type="button"
                          onClick={() => onUpdate({ codec: c })}
                          className={`px-2.5 py-2 text-left border transition-colors ${
                            active
                              ? 'border-[#e5a93c] bg-[#e5a93c]/12'
                              : 'border-white/10 hover:border-white/25'
                          }`}
                        >
                          <div className="font-mono text-[11px] text-[#f2f2f3]">{meta.short}</div>
                          <div className="text-[10px] text-[#8a8a94]">{meta.depth}</div>
                        </button>
                      );
                    })}
                  </div>
                </div>

                <div>
                  <div className="flex items-center justify-between mb-2">
                    <h3 className="text-xs font-medium text-[#d4d4dc]">Video profile (Log / Flat)</h3>
                    <span className="font-mono text-[10px] text-[#8a8a94]">All unlocked</span>
                  </div>
                  <div className="grid grid-cols-1 gap-1.5">
                    {VIDEO_PROFILES.map((profile) => {
                      const active = settings.videoProfile === profile.id;
                      return (
                        <button
                          key={profile.id}
                          type="button"
                          onClick={() => onUpdate({ videoProfile: profile.id })}
                          className={`flex items-center justify-between px-3 py-2 text-left border transition-colors ${
                            active
                              ? 'border-[#ffd60a] bg-[#ffd60a]/12'
                              : 'border-white/10 bg-[#121216] hover:border-white/25'
                          }`}
                        >
                          <div className="min-w-0 pr-3">
                            <div className="flex items-center gap-2">
                              <span
                                className={`text-[12px] font-medium ${
                                  active ? 'text-[#ffd60a]' : 'text-[#f2f2f3]'
                                }`}
                              >
                                {profile.label}
                              </span>
                              {profile.recommended && (
                                <span className="px-1.5 py-0.5 font-mono text-[9px] font-semibold bg-[#30d158]/20 text-[#30d158]">
                                  BEST
                                </span>
                              )}
                            </div>
                            <p className="mt-0.5 text-[10px] text-[#8a8a94] line-clamp-1">
                              {profile.description}
                            </p>
                          </div>
                          <span
                            className={`shrink-0 font-mono text-[10px] font-semibold ${
                              active ? 'text-[#ffd60a]' : 'text-white/60'
                            }`}
                          >
                            {profile.shortLabel}
                          </span>
                        </button>
                      );
                    })}
                  </div>
                </div>

                <div>
                  <div className="flex items-center justify-between mb-2">
                    <h3 className="text-xs font-medium text-[#d4d4dc]">Video bitrate</h3>
                    <span className="font-mono text-[10px] text-[#ffd60a] tabular-nums">
                      {bitrate} Mbps · {Math.round((bitrate * 60) / 8)} MB/min
                    </span>
                  </div>
                  <input
                    type="range"
                    min={10}
                    max={200}
                    step={5}
                    value={bitrate}
                    onChange={(e) => onUpdate({ videoBitrateMbps: Number(e.target.value) })}
                    className="w-full accent-[#ffd60a] h-1.5 bg-white/15 appearance-none cursor-pointer"
                  />
                  <div className="mt-2.5 flex items-center gap-1.5 overflow-x-auto no-scrollbar">
                    {BITRATE_QUICK_STOPS.map((stop) => {
                      const active = bitrate === stop;
                      return (
                        <button
                          key={stop}
                          type="button"
                          onClick={() => onUpdate({ videoBitrateMbps: stop })}
                          className={`shrink-0 h-7 px-2.5 font-mono text-[10px] tabular-nums border transition-colors ${
                            active
                              ? 'border-[#ffd60a] bg-[#ffd60a] text-black font-semibold'
                              : 'border-white/12 text-[#a8a8b2] hover:text-white'
                          }`}
                        >
                          {stop}
                        </button>
                      );
                    })}
                  </div>
                  <p className="mt-1.5 font-mono text-[10px] text-[#787882]">
                    ~{recordTime} continuous recording on 128GB storage
                  </p>
                </div>
              </>
            ) : (
              <div>
                <h3 className="mb-2 text-xs font-medium text-[#d4d4dc]">Still format</h3>
                <div className="grid grid-cols-3 gap-1.5">
                  {(Object.keys(PHOTO_FORMAT_META) as PhotoFormat[]).map((pf) => {
                    const active = settings.photoFormat === pf;
                    return (
                      <button
                        key={pf}
                        type="button"
                        onClick={() => onUpdate({ photoFormat: pf })}
                        className={`py-2.5 px-2 border font-mono text-[11px] transition-colors ${
                          active
                            ? 'border-[#e5a93c] bg-[#e5a93c]/12 text-[#f2f2f3]'
                            : 'border-white/10 text-[#9a9aa4] hover:border-white/25'
                        }`}
                      >
                        {PHOTO_FORMAT_META[pf].short}
                      </button>
                    );
                  })}
                </div>
              </div>
            )}
          </section>

          {/* Framing Guides & Anamorphic Desqueeze */}
          <section className="px-5 py-4 space-y-4">
            <div>
              <h3 className="mb-2 text-xs font-medium text-[#d4d4dc]">
                Framing guide overlay
              </h3>
              <div className="grid grid-cols-5 gap-1">
                {GUIDE_RATIOS.map((g) => {
                  const active = settings.guideRatio === g.id;
                  return (
                    <button
                      key={g.id}
                      type="button"
                      onClick={() =>
                        onUpdate({ guideRatio: g.id as GuideRatio, showCropCompare: false })
                      }
                      className={`h-8 font-mono text-[10px] border transition-colors ${
                        active
                          ? 'border-[#e5a93c] bg-[#e5a93c]/12 text-[#f2f2f3]'
                          : 'border-white/10 text-[#9a9aa4] hover:border-white/25'
                      }`}
                    >
                      {g.label}
                    </button>
                  );
                })}
              </div>
              <div className="mt-2.5 flex items-center gap-3">
                <span className="font-mono text-[10px] text-[#8a8a94]">Mask</span>
                <input
                  type="range"
                  min={0.15}
                  max={0.92}
                  step={0.05}
                  value={settings.guideOpacity}
                  onChange={(e) => onUpdate({ guideOpacity: Number(e.target.value) })}
                  className="flex-1 accent-[#e5a93c] h-1 bg-white/15 appearance-none"
                />
                <span className="font-mono text-[10px] tabular-nums text-[#d4d4dc] w-8 text-right">
                  {Math.round(settings.guideOpacity * 100)}%
                </span>
              </div>
            </div>

            <div>
              <h3 className="mb-2 text-xs font-medium text-[#d4d4dc]">Anamorphic desqueeze</h3>
              <div className="grid grid-cols-6 gap-1">
                {DESQUEEZE_OPTIONS.map((d) => {
                  const active = settings.desqueeze === d;
                  return (
                    <button
                      key={d}
                      type="button"
                      onClick={() => onUpdate({ desqueeze: d as DesqueezeRatio })}
                      className={`h-8 font-mono text-[10px] tabular-nums border transition-colors ${
                        active
                          ? 'border-[#e5a93c] bg-[#e5a93c]/12 text-[#f2f2f3]'
                          : 'border-white/10 text-[#9a9aa4] hover:border-white/25'
                      }`}
                    >
                      {d.toFixed(d % 1 === 0 ? 0 : 2)}×
                    </button>
                  );
                })}
              </div>
            </div>

            <div>
              <h3 className="mb-2 text-xs font-medium text-[#d4d4dc]">Grid</h3>
              <div className="grid grid-cols-5 gap-1">
                {(['NONE', 'THIRDS', 'GOLDEN', 'CROSSHAIR', 'DIAGONAL'] as GridOverlay[]).map(
                  (grid) => {
                    const active = settings.gridOverlay === grid;
                    return (
                      <button
                        key={grid}
                        type="button"
                        onClick={() => onUpdate({ gridOverlay: grid })}
                        className={`h-8 font-mono text-[9px] border transition-colors ${
                          active
                            ? 'border-[#e5a93c] bg-[#e5a93c]/12 text-[#f2f2f3]'
                            : 'border-white/10 text-[#9a9aa4] hover:border-white/25'
                        }`}
                      >
                        {grid === 'CROSSHAIR' ? 'CROSS' : grid === 'DIAGONAL' ? 'DIAG' : grid}
                      </button>
                    );
                  },
                )}
              </div>
            </div>
          </section>

          {/* Color Science / LUT Preview */}
          <section className="px-5 py-4">
            <h3 className="mb-2 text-xs font-medium text-[#d4d4dc]">Color science & LUT</h3>
            <div className="grid grid-cols-2 gap-1.5">
              {LUT_PROFILES.map((lut) => {
                const active = settings.lutId === lut.id;
                return (
                  <button
                    key={lut.id}
                    type="button"
                    onClick={() => onUpdate({ lutId: lut.id })}
                    className={`px-2.5 py-2 text-left border transition-colors ${
                      active
                        ? 'border-[#e5a93c] bg-[#e5a93c]/12'
                        : 'border-white/10 hover:border-white/25'
                    }`}
                  >
                    <div className="flex items-center justify-between">
                      <span className="text-[11px] font-medium text-[#f2f2f3]">{lut.name}</span>
                      <span className="font-mono text-[9px] text-[#8a8a94]">{lut.category}</span>
                    </div>
                    <p className="mt-0.5 text-[10px] text-[#8a8a94] line-clamp-1">
                      {lut.description}
                    </p>
                  </button>
                );
              })}
            </div>
          </section>

          {/* Camera2 ISP Controls */}
          <section className="px-5 py-4 space-y-3">
            <h3 className="text-xs font-medium text-[#d4d4dc]">ISP tuning (Camera2)</h3>

            <div className="flex items-center justify-between">
              <span className="text-[11px] text-[#9a9aa4]">Noise reduction</span>
              <div className="flex gap-1">
                {(['OFF', 'LOW', 'DAILY'] as const).map((nr) => (
                  <button
                    key={nr}
                    type="button"
                    onClick={() => onUpdate({ noiseReduction: nr })}
                    className={`px-2.5 py-1 font-mono text-[10px] border transition-colors ${
                      settings.noiseReduction === nr
                        ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/10'
                        : 'border-white/10 text-[#9a9aa4]'
                    }`}
                  >
                    {nr}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex items-center justify-between">
              <span className="text-[11px] text-[#9a9aa4]">Edge sharpening</span>
              <div className="flex gap-1">
                {(['OFF', 'LOW', 'NATURAL'] as const).map((sh) => (
                  <button
                    key={sh}
                    type="button"
                    onClick={() => onUpdate({ sharpening: sh })}
                    className={`px-2.5 py-1 font-mono text-[10px] border transition-colors ${
                      settings.sharpening === sh
                        ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/10'
                        : 'border-white/10 text-[#9a9aa4]'
                    }`}
                  >
                    {sh}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex items-center justify-between">
              <span className="text-[11px] text-[#9a9aa4]">Optical stabilization</span>
              <div className="flex gap-1">
                {(['OFF', 'OPTICAL', 'LOCKED'] as const).map((ois) => (
                  <button
                    key={ois}
                    type="button"
                    onClick={() => onUpdate({ oisMode: ois })}
                    className={`px-2.5 py-1 font-mono text-[10px] border transition-colors ${
                      settings.oisMode === ois
                        ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/10'
                        : 'border-white/10 text-[#9a9aa4]'
                    }`}
                  >
                    {ois}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex items-center justify-between">
              <span className="text-[11px] text-[#9a9aa4]">Zebra threshold</span>
              <div className="flex gap-1">
                {([70, 95, 100] as const).map((z) => (
                  <button
                    key={z}
                    type="button"
                    onClick={() => onUpdate({ zebraLevel: z, zebras: true })}
                    className={`px-2.5 py-1 font-mono text-[10px] tabular-nums border transition-colors ${
                      settings.zebraLevel === z
                        ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/10'
                        : 'border-white/10 text-[#9a9aa4]'
                    }`}
                  >
                    {z}%
                  </button>
                ))}
              </div>
            </div>
          </section>
        </div>
      </div>
    </div>
  );
}
