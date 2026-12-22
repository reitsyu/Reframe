import { useState } from 'react';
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
  PROCESSING_PRESETS,
  VIDEO_PROFILES,
} from '../data/presets';
import {
  estimateBitrateMbps,
  formatRecordTimeRemaining,
  getOpenGatePreset,
} from '../utils/imagePipeline';
import { ArrowLeft, Info } from 'lucide-react';

interface OpenGateSheetProps {
  settings: CameraSettings;
  onUpdate: (patch: Partial<CameraSettings>) => void;
  onClose: () => void;
}

type SettingsTab = 'photo' | 'video' | 'general';

export function OpenGateSheet({ settings, onUpdate, onClose }: OpenGateSheetProps) {
  const [activeTab, setActiveTab] = useState<SettingsTab>(
    settings.mode === 'VIDEO' ? 'video' : 'photo',
  );
  const [showInfo, setShowInfo] = useState(false);

  const activePreset = getOpenGatePreset(settings.openGateId);
  const bitrate = estimateBitrateMbps(activePreset, settings);
  const recordTime = formatRecordTimeRemaining(bitrate, 128);
  const mbPerMin = Math.round((bitrate * 60) / 8);

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black text-white">
      <div
        className="flex h-full w-full max-w-[520px] flex-col bg-black"
        role="dialog"
        aria-label="Camera settings"
      >
        {/* Native Header: Back arrow · Camera settings · Info */}
        <header className="flex items-center justify-between px-4 py-3">
          <button
            type="button"
            onClick={onClose}
            aria-label="Close camera settings"
            className="flex h-10 w-10 items-center justify-center rounded-full text-white hover:bg-white/10 transition-colors"
          >
            <ArrowLeft className="h-5 w-5" />
          </button>
          <h2 className="text-[19px] font-medium tracking-[-0.01em] text-white">
            Camera settings
          </h2>
          <button
            type="button"
            onClick={() => setShowInfo((v) => !v)}
            aria-label="Hardware info"
            className={`flex h-10 w-10 items-center justify-center rounded-full transition-colors ${
              showInfo ? 'text-[#ffd60a] bg-white/10' : 'text-white hover:bg-white/10'
            }`}
          >
            <Info className="h-5 w-5" />
          </button>
        </header>

        {/* Segmented 3-tab bar: Photo | Video | General */}
        <div className="grid grid-cols-3 gap-2 px-4 py-1.5">
          {(['photo', 'video', 'general'] as SettingsTab[]).map((tab) => {
            const active = activeTab === tab && !showInfo;
            const label = tab.charAt(0).toUpperCase() + tab.slice(1);
            return (
              <button
                key={tab}
                type="button"
                onClick={() => {
                  setShowInfo(false);
                  setActiveTab(tab);
                }}
                className={`h-10 rounded-[12px] text-[14px] transition-colors ${
                  active
                    ? 'bg-[#28282d] text-white font-semibold'
                    : 'border border-white/12 text-white/60 hover:text-white'
                }`}
              >
                {label}
              </button>
            );
          })}
        </div>

        {/* Grouped Dark Rounded Cards */}
        <div className="flex-1 overflow-y-auto reframe-scroll px-4 py-3 space-y-3.5">
          {showInfo ? (
            <div className="rounded-[18px] bg-[#17171a] p-4 space-y-2.5">
              <div className="flex items-center justify-between">
                <span className="text-[15px] font-medium text-white">Reframe Engine</span>
                <span className="font-mono text-[11px] text-[#ffd60a]">Camera2 · API 35</span>
              </div>
              <p className="text-[12px] text-white/60 leading-relaxed">
                This interactive preview mirrors the native Kotlin/Compose Android APK inside{' '}
                <span className="font-mono text-white/80">/android</span>. Full multi-lens
                discovery, DirectLog tone curves, HLG10 detection, and 10–200 Mbps HEVC recording
                run natively on Android hardware.
              </p>
              <div className="pt-2 border-t border-white/8 grid grid-cols-2 gap-2 font-mono text-[11px]">
                <div className="text-white/50">Active preset</div>
                <div className="text-right text-white">
                  {activePreset.width}×{activePreset.height}
                </div>
                <div className="text-white/50">Target bitrate</div>
                <div className="text-right text-white">{bitrate} Mbps</div>
                <div className="text-white/50">128GB record time</div>
                <div className="text-right text-white">~{recordTime}</div>
              </div>
            </div>
          ) : activeTab === 'video' ? (
            <>
              {/* Dedicated Video Profile Card */}
              <section className="rounded-[18px] bg-[#17171a] p-4">
                <div className="flex items-center justify-between">
                  <h3 className="text-[15px] font-medium text-white">Video profile</h3>
                  <span className="font-mono text-[11px] text-[#ffd60a]">
                    {VIDEO_PROFILES.find((p) => p.id === settings.videoProfile)?.shortLabel}
                  </span>
                </div>
                <p className="mt-0.5 mb-3 text-[11px] text-white/50">
                  Best profile for your sensor is marked BEST. All profiles stay unlocked.
                </p>
                <div className="space-y-1.5">
                  {VIDEO_PROFILES.map((profile) => {
                    const active = settings.videoProfile === profile.id;
                    return (
                      <button
                        key={profile.id}
                        type="button"
                        onClick={() => onUpdate({ videoProfile: profile.id })}
                        className={`flex w-full items-center justify-between rounded-[12px] px-3 py-2.5 text-left transition-colors ${
                          active
                            ? 'bg-[#ffd60a]/14 ring-1 ring-[#ffd60a]'
                            : 'bg-white/[0.05] hover:bg-white/[0.09]'
                        }`}
                      >
                        <div className="min-w-0 pr-3">
                          <div className="flex items-center gap-2">
                            <span
                              className={`text-[14px] font-medium ${
                                active ? 'text-[#ffd60a]' : 'text-white'
                              }`}
                            >
                              {profile.label}
                            </span>
                            {profile.recommended && (
                              <span className="rounded-[5px] bg-[#30d158]/20 px-1.5 py-0.5 font-mono text-[9px] font-semibold text-[#30d158]">
                                BEST
                              </span>
                            )}
                          </div>
                          <p className="mt-0.5 text-[11px] text-white/55 truncate">
                            {profile.description}
                          </p>
                        </div>
                        <span
                          className={`shrink-0 font-mono text-[11px] font-semibold ${
                            active ? 'text-[#ffd60a]' : 'text-white/55'
                          }`}
                        >
                          {profile.shortLabel}
                        </span>
                      </button>
                    );
                  })}
                </div>
              </section>

              {/* Video Bitrate Card (10–200 Mbps) */}
              <section className="rounded-[18px] bg-[#17171a] p-4">
                <div className="flex items-center justify-between">
                  <h3 className="text-[15px] font-medium text-white">Video bitrate (HEVC)</h3>
                  <span className="font-mono text-[12px] text-[#ffd60a] tabular-nums">
                    {bitrate} Mbps
                  </span>
                </div>
                <p className="mt-0.5 mb-3 font-mono text-[11px] text-white/50">
                  {mbPerMin} MB/min · ~{recordTime} continuous on 128GB
                </p>
                <input
                  type="range"
                  min={10}
                  max={200}
                  step={5}
                  value={bitrate}
                  onChange={(e) => onUpdate({ videoBitrateMbps: Number(e.target.value) })}
                  className="w-full accent-[#ffd60a] h-1.5 bg-white/15 appearance-none rounded-full cursor-pointer"
                />
                <div className="mt-3 flex items-center gap-1.5 overflow-x-auto no-scrollbar">
                  {BITRATE_QUICK_STOPS.map((stop) => {
                    const active = bitrate === stop;
                    return (
                      <button
                        key={stop}
                        type="button"
                        onClick={() => onUpdate({ videoBitrateMbps: stop })}
                        className={`shrink-0 h-8 min-w-[46px] rounded-[9px] font-mono text-[11px] tabular-nums transition-colors ${
                          active
                            ? 'bg-[#ffd60a] text-black font-semibold'
                            : 'bg-white/10 text-white/80 hover:bg-white/16'
                        }`}
                      >
                        {stop}
                      </button>
                    );
                  })}
                </div>
              </section>

              {/* Frame rate, Codec & Open Gate Video Size Card */}
              <section className="rounded-[18px] bg-[#17171a] p-4 space-y-4">
                <div>
                  <div className="flex items-center justify-between mb-2">
                    <h3 className="text-[15px] font-medium text-white">Frame rate</h3>
                    <span className="font-mono text-[11px] text-white/55">{settings.fps} fps</span>
                  </div>
                  <div className="grid grid-cols-4 gap-1.5">
                    {FPS_OPTIONS.map((fps) => (
                      <button
                        key={fps}
                        type="button"
                        onClick={() => onUpdate({ fps })}
                        className={`h-9 rounded-[9px] font-mono text-[11px] tabular-nums transition-colors ${
                          settings.fps === fps
                            ? 'bg-[#ffd60a] text-black font-semibold'
                            : 'bg-white/10 text-white/85 hover:bg-white/16'
                        }`}
                      >
                        {fps}
                      </button>
                    ))}
                  </div>
                </div>

                <div className="h-px bg-white/8" />

                <div>
                  <h3 className="text-[15px] font-medium text-white mb-2">Video encoder</h3>
                  <div className="grid grid-cols-2 gap-1.5">
                    {(Object.keys(CODEC_META) as CodecFormat[]).map((c) => {
                      const active = settings.codec === c;
                      const meta = CODEC_META[c];
                      return (
                        <button
                          key={c}
                          type="button"
                          onClick={() => onUpdate({ codec: c })}
                          className={`rounded-[10px] px-3 py-2 text-left transition-colors ${
                            active
                              ? 'bg-[#ffd60a]/14 ring-1 ring-[#ffd60a]'
                              : 'bg-white/[0.05] hover:bg-white/[0.09]'
                          }`}
                        >
                          <div className={`font-mono text-[11px] ${active ? 'text-[#ffd60a]' : 'text-white'}`}>
                            {meta.short}
                          </div>
                          <div className="text-[10px] text-white/50">{meta.depth}</div>
                        </button>
                      );
                    })}
                  </div>
                </div>

                <div className="h-px bg-white/8" />

                <div>
                  <div className="flex items-center justify-between mb-2">
                    <h3 className="text-[15px] font-medium text-white">Open Gate video size</h3>
                    <span className="font-mono text-[11px] text-white/55">
                      {activePreset.shortLabel}
                    </span>
                  </div>
                  <div className="space-y-1.5">
                    {OPEN_GATE_PRESETS.map((preset) => {
                      const selected = preset.id === settings.openGateId;
                      return (
                        <button
                          key={preset.id}
                          type="button"
                          onClick={() => onUpdate({ openGateId: preset.id })}
                          className={`flex w-full items-center justify-between rounded-[10px] px-3 py-2 text-left transition-colors ${
                            selected
                              ? 'bg-[#ffd60a]/14 text-[#ffd60a]'
                              : 'bg-white/[0.04] text-white hover:bg-white/[0.08]'
                          }`}
                        >
                          <div>
                            <div className="text-[13px] font-medium">{preset.shortLabel}</div>
                            <div className="font-mono text-[10px] text-white/50">
                              {preset.width}×{preset.height}
                              {preset.downscaledFrom4K ? ' · 4K downscaled OG' : ''}
                            </div>
                          </div>
                          <span className="font-mono text-[10px] text-white/60">
                            {preset.sensorHeightPct}%
                          </span>
                        </button>
                      );
                    })}
                  </div>
                </div>
              </section>
            </>
          ) : activeTab === 'photo' ? (
            <>
              {/* Photo Resolution & Format Card */}
              <section className="rounded-[18px] bg-[#17171a] p-4 space-y-3">
                <div className="flex items-center justify-between">
                  <h3 className="text-[15px] font-medium text-white">Open Gate resolution</h3>
                  <button
                    type="button"
                    onClick={() => onUpdate({ showCropCompare: !settings.showCropCompare })}
                    className={`rounded-[7px] px-2 py-0.5 font-mono text-[10px] transition-colors ${
                      settings.showCropCompare
                        ? 'bg-[#ffd60a]/20 text-[#ffd60a]'
                        : 'bg-white/10 text-white/70'
                    }`}
                  >
                    {settings.showCropCompare ? '16:9 compare on' : 'Compare 16:9'}
                  </button>
                </div>
                <div className="space-y-1.5">
                  {OPEN_GATE_PRESETS.map((preset) => {
                    const selected = preset.id === settings.openGateId;
                    return (
                      <button
                        key={preset.id}
                        type="button"
                        onClick={() => onUpdate({ openGateId: preset.id })}
                        className={`flex w-full items-center justify-between rounded-[10px] px-3 py-2 text-left transition-colors ${
                          selected
                            ? 'bg-[#ffd60a]/14 text-[#ffd60a]'
                            : 'bg-white/[0.04] text-white hover:bg-white/[0.08]'
                        }`}
                      >
                        <div>
                          <div className="text-[13px] font-medium">{preset.shortLabel}</div>
                          <div className="font-mono text-[10px] text-white/50">
                            {preset.width}×{preset.height} · {preset.note}
                          </div>
                        </div>
                        <span className="font-mono text-[10px] text-white/60">
                          {preset.megapixels}
                        </span>
                      </button>
                    );
                  })}
                </div>
                <div className="h-px bg-white/8" />
                <div>
                  <h3 className="text-[14px] font-medium text-white mb-2">Still format</h3>
                  <div className="grid grid-cols-3 gap-1.5">
                    {(Object.keys(PHOTO_FORMAT_META) as PhotoFormat[]).map((pf) => (
                      <button
                        key={pf}
                        type="button"
                        onClick={() => onUpdate({ photoFormat: pf })}
                        className={`h-9 rounded-[9px] font-mono text-[11px] transition-colors ${
                          settings.photoFormat === pf
                            ? 'bg-[#ffd60a] text-black font-semibold'
                            : 'bg-white/10 text-white/80'
                        }`}
                      >
                        {PHOTO_FORMAT_META[pf].short}
                      </button>
                    ))}
                  </div>
                </div>
              </section>

              {/* Color LUT Card */}
              <section className="rounded-[18px] bg-[#17171a] p-4">
                <h3 className="text-[15px] font-medium text-white mb-2.5">Color science & LUT</h3>
                <div className="grid grid-cols-2 gap-1.5">
                  {LUT_PROFILES.map((lut) => {
                    const active = settings.lutId === lut.id;
                    return (
                      <button
                        key={lut.id}
                        type="button"
                        onClick={() => onUpdate({ lutId: lut.id })}
                        className={`rounded-[10px] px-3 py-2 text-left transition-colors ${
                          active
                            ? 'bg-[#ffd60a]/14 ring-1 ring-[#ffd60a]'
                            : 'bg-white/[0.05] hover:bg-white/[0.09]'
                        }`}
                      >
                        <div className="flex items-center justify-between">
                          <span className={`text-[12px] font-medium ${active ? 'text-[#ffd60a]' : 'text-white'}`}>
                            {lut.name}
                          </span>
                          <span className="font-mono text-[9px] text-white/45">{lut.category}</span>
                        </div>
                        <p className="mt-0.5 text-[10px] text-white/50 truncate">{lut.description}</p>
                      </button>
                    );
                  })}
                </div>
              </section>

              {/* Full Camera2 Processing (WYSIWYG) Card */}
              <section className="rounded-[18px] bg-[#17171a] p-4 space-y-3.5">
                <div className="flex items-center justify-between">
                  <div>
                    <h3 className="text-[15px] font-medium text-white">Processing (Camera2 ISP)</h3>
                    <p className="text-[11px] text-white/50">
                      Same tone curve & ISP settings apply to preview, stills & video
                    </p>
                  </div>
                  <span className="font-mono text-[10px] text-[#ffd60a]">
                    {settings.wysiwygEnabled ? 'WYSIWYG' : 'RAW VIEW'}
                  </span>
                </div>

                {/* Preset Pills */}
                <div className="grid grid-cols-4 gap-1.5">
                  {PROCESSING_PRESETS.map((preset) => {
                    const active = settings.processingPreset === preset.id;
                    return (
                      <button
                        key={preset.id}
                        type="button"
                        onClick={() =>
                          onUpdate({
                            processingPreset: preset.id,
                            contrast: preset.contrast,
                            shadowLift: preset.shadowLift,
                            noiseReduction: preset.noiseReduction,
                            sharpening: preset.sharpening,
                            distortionMode: preset.distortionMode,
                            shadingMode: preset.shadingMode,
                            hotPixelMode: preset.hotPixelMode,
                            aberrationMode: preset.aberrationMode,
                          })
                        }
                        className={`h-8 rounded-[8px] font-mono text-[10px] transition-colors ${
                          active
                            ? 'bg-[#ffd60a] text-black font-semibold'
                            : 'bg-white/10 text-white/80 hover:bg-white/16'
                        }`}
                      >
                        {preset.label}
                      </button>
                    );
                  })}
                </div>

                {/* Live Tone Curve Preview */}
                <ToneCurvePreview
                  contrast={settings.contrast}
                  shadowLift={settings.shadowLift}
                />

                {/* Contrast & Shadow Lift sliders */}
                <div className="space-y-2.5">
                  <div>
                    <div className="flex items-center justify-between mb-1">
                      <span className="text-[12px] text-white/80">Contrast curve</span>
                      <span className="font-mono text-[11px] text-[#ffd60a] tabular-nums">
                        {settings.contrast >= 0 ? `+${Math.round(settings.contrast * 100)}` : Math.round(settings.contrast * 100)}
                      </span>
                    </div>
                    <input
                      type="range"
                      min={-0.35}
                      max={0.45}
                      step={0.01}
                      value={settings.contrast}
                      onChange={(e) => onUpdate({ contrast: Number(e.target.value) })}
                      className="w-full accent-[#ffd60a] h-1 bg-white/15 appearance-none rounded-full cursor-pointer"
                    />
                  </div>
                  <div>
                    <div className="flex items-center justify-between mb-1">
                      <span className="text-[12px] text-white/80">Shadow lift</span>
                      <span className="font-mono text-[11px] text-[#ffd60a] tabular-nums">
                        +{Math.round(settings.shadowLift * 100)}
                      </span>
                    </div>
                    <input
                      type="range"
                      min={0}
                      max={0.22}
                      step={0.01}
                      value={settings.shadowLift}
                      onChange={(e) => onUpdate({ shadowLift: Number(e.target.value) })}
                      className="w-full accent-[#ffd60a] h-1 bg-white/15 appearance-none rounded-full cursor-pointer"
                    />
                  </div>
                </div>

                <div className="h-px bg-white/8" />

                <ToggleRow
                  title="WYSIWYG tone preview"
                  subtitle="Preview exact contrast & shadow curve before capture"
                  checked={settings.wysiwygEnabled}
                  onToggle={() => onUpdate({ wysiwygEnabled: !settings.wysiwygEnabled })}
                />

                <div className="h-px bg-white/8" />

                <IspLevelRow
                  label="Noise reduction"
                  value={settings.noiseReduction}
                  options={['OFF', 'LOW', 'DAILY'] as const}
                  onSelect={(v) => onUpdate({ noiseReduction: v })}
                />
                <IspLevelRow
                  label="Edge sharpening"
                  value={settings.sharpening}
                  options={['OFF', 'LOW', 'NATURAL'] as const}
                  onSelect={(v) => onUpdate({ sharpening: v })}
                />
                <IspLevelRow
                  label="Lens distortion fix"
                  value={settings.distortionMode}
                  options={['OFF', 'FAST', 'HQ'] as const}
                  onSelect={(v) => onUpdate({ distortionMode: v })}
                />
                <IspLevelRow
                  label="Lens shading fix"
                  value={settings.shadingMode}
                  options={['OFF', 'FAST', 'HQ'] as const}
                  onSelect={(v) => onUpdate({ shadingMode: v })}
                />
                <IspLevelRow
                  label="Hot pixel removal"
                  value={settings.hotPixelMode}
                  options={['OFF', 'FAST', 'HQ'] as const}
                  onSelect={(v) => onUpdate({ hotPixelMode: v })}
                />
                <IspLevelRow
                  label="Color aberration"
                  value={settings.aberrationMode}
                  options={['OFF', 'FAST', 'HQ'] as const}
                  onSelect={(v) => onUpdate({ aberrationMode: v })}
                />
                <IspLevelRow
                  label="Stabilization"
                  value={settings.oisMode}
                  options={['OFF', 'OPTICAL', 'LOCKED'] as const}
                  onSelect={(v) => onUpdate({ oisMode: v })}
                />

                <div className="h-px bg-white/8" />

                <div className="flex items-center justify-between">
                  <span className="text-[13px] text-white/80">JPEG capture quality</span>
                  <div className="flex gap-1">
                    {([92, 95, 98, 100] as const).map((q) => (
                      <button
                        key={q}
                        type="button"
                        onClick={() => onUpdate({ jpegQuality: q })}
                        className={`rounded-[7px] px-2.5 py-1 font-mono text-[10px] tabular-nums ${
                          settings.jpegQuality === q
                            ? 'bg-[#ffd60a] text-black font-semibold'
                            : 'bg-white/10 text-white/75'
                        }`}
                      >
                        {q}
                      </button>
                    ))}
                  </div>
                </div>
              </section>
            </>
          ) : (
            <>
              {/* Framing Guides & Grid Card */}
              <section className="rounded-[18px] bg-[#17171a] p-4 space-y-4">
                <div>
                  <h3 className="text-[15px] font-medium text-white mb-2">Framing guide</h3>
                  <div className="grid grid-cols-5 gap-1.5">
                    {GUIDE_RATIOS.map((g) => (
                      <button
                        key={g.id}
                        type="button"
                        onClick={() =>
                          onUpdate({ guideRatio: g.id as GuideRatio, showCropCompare: false })
                        }
                        className={`h-8 rounded-[8px] font-mono text-[10px] transition-colors ${
                          settings.guideRatio === g.id
                            ? 'bg-[#ffd60a] text-black font-semibold'
                            : 'bg-white/10 text-white/80'
                        }`}
                      >
                        {g.label}
                      </button>
                    ))}
                  </div>
                  <div className="mt-2.5 flex items-center gap-3">
                    <span className="font-mono text-[10px] text-white/50">Mask</span>
                    <input
                      type="range"
                      min={0.15}
                      max={0.92}
                      step={0.05}
                      value={settings.guideOpacity}
                      onChange={(e) => onUpdate({ guideOpacity: Number(e.target.value) })}
                      className="flex-1 accent-[#ffd60a] h-1 bg-white/15 appearance-none rounded-full"
                    />
                    <span className="font-mono text-[10px] tabular-nums text-white w-8 text-right">
                      {Math.round(settings.guideOpacity * 100)}%
                    </span>
                  </div>
                </div>

                <div className="h-px bg-white/8" />

                <div>
                  <h3 className="text-[15px] font-medium text-white mb-2">Gridlines</h3>
                  <div className="grid grid-cols-5 gap-1.5">
                    {(['NONE', 'THIRDS', 'GOLDEN', 'CROSSHAIR', 'DIAGONAL'] as GridOverlay[]).map(
                      (grid) => (
                        <button
                          key={grid}
                          type="button"
                          onClick={() => onUpdate({ gridOverlay: grid })}
                          className={`h-8 rounded-[8px] font-mono text-[9px] transition-colors ${
                            settings.gridOverlay === grid
                              ? 'bg-[#ffd60a] text-black font-semibold'
                              : 'bg-white/10 text-white/80'
                          }`}
                        >
                          {grid === 'CROSSHAIR' ? 'CROSS' : grid === 'DIAGONAL' ? 'DIAG' : grid}
                        </button>
                      ),
                    )}
                  </div>
                </div>

                <div className="h-px bg-white/8" />

                <div>
                  <h3 className="text-[15px] font-medium text-white mb-2">Anamorphic desqueeze</h3>
                  <div className="grid grid-cols-6 gap-1.5">
                    {DESQUEEZE_OPTIONS.map((d) => (
                      <button
                        key={d}
                        type="button"
                        onClick={() => onUpdate({ desqueeze: d as DesqueezeRatio })}
                        className={`h-8 rounded-[8px] font-mono text-[10px] tabular-nums transition-colors ${
                          settings.desqueeze === d
                            ? 'bg-[#ffd60a] text-black font-semibold'
                            : 'bg-white/10 text-white/80'
                        }`}
                      >
                        {d.toFixed(d % 1 === 0 ? 0 : 2)}×
                      </button>
                    ))}
                  </div>
                </div>
              </section>

              {/* Assists & Motion Card */}
              <section className="rounded-[18px] bg-[#17171a] p-4 space-y-3">
                <ToggleRow
                  title="Horizon level"
                  subtitle="Electronic balance line in the viewfinder"
                  checked={settings.horizonLevel}
                  onToggle={() => onUpdate({ horizonLevel: !settings.horizonLevel })}
                />
                <div className="h-px bg-white/8" />
                <ToggleRow
                  title="Smooth animations"
                  subtitle="Lightweight GPU transitions (turn off for instant cuts)"
                  checked={settings.animationsEnabled}
                  onToggle={() => onUpdate({ animationsEnabled: !settings.animationsEnabled })}
                />
                <div className="h-px bg-white/8" />
                <div className="flex items-center justify-between pt-1">
                  <span className="text-[13px] text-white/80">Zebra threshold</span>
                  <div className="flex gap-1">
                    {([70, 95, 100] as const).map((z) => (
                      <button
                        key={z}
                        type="button"
                        onClick={() => onUpdate({ zebraLevel: z, zebras: true })}
                        className={`rounded-[7px] px-2.5 py-1 font-mono text-[10px] tabular-nums ${
                          settings.zebraLevel === z
                            ? 'bg-[#ffd60a] text-black font-semibold'
                            : 'bg-white/10 text-white/75'
                        }`}
                      >
                        {z}%
                      </button>
                    ))}
                  </div>
                </div>
              </section>
            </>
          )}
          <div className="h-6" />
        </div>
      </div>
    </div>
  );
}

function ToggleRow({
  title,
  subtitle,
  checked,
  onToggle,
}: {
  title: string;
  subtitle: string;
  checked: boolean;
  onToggle: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onToggle}
      className="flex w-full items-center justify-between text-left"
    >
      <div className="pr-4">
        <div className="text-[15px] text-white">{title}</div>
        <div className="text-[11px] text-white/50">{subtitle}</div>
      </div>
      <span
        className={`flex h-[26px] w-[46px] shrink-0 items-center rounded-full p-[3px] transition-colors ${
          checked ? 'bg-[#2e7dff] justify-end' : 'bg-white/22 justify-start'
        }`}
      >
        <span className="h-5 w-5 rounded-full bg-white" />
      </span>
    </button>
  );
}

function IspLevelRow<T extends string>({
  label,
  value,
  options,
  onSelect,
}: {
  label: string;
  value: T;
  options: readonly T[];
  onSelect: (val: T) => void;
}) {
  return (
    <div className="flex items-center justify-between gap-2">
      <span className="text-[13px] text-white/80">{label}</span>
      <div className="flex gap-1 shrink-0">
        {options.map((opt) => (
          <button
            key={opt}
            type="button"
            onClick={() => onSelect(opt)}
            className={`rounded-[7px] px-2.5 py-1 font-mono text-[10px] transition-colors ${
              value === opt
                ? 'bg-[#ffd60a] text-black font-semibold'
                : 'bg-white/10 text-white/75 hover:bg-white/16'
            }`}
          >
            {opt}
          </button>
        ))}
      </div>
    </div>
  );
}

function ToneCurvePreview({
  contrast,
  shadowLift,
}: {
  contrast: number;
  shadowLift: number;
}) {
  const pts: string[] = [];
  const samples = 24;
  for (let i = 0; i <= samples; i++) {
    const x = i / samples;
    const sCurve = x - contrast * Math.sin(x * Math.PI * 2) * 0.16;
    const lifted = sCurve + shadowLift * Math.pow(1 - x, 2.2);
    const y = Math.max(0, Math.min(1, lifted));
    pts.push(`${(x * 260).toFixed(1)},${((1 - y) * 62 + 4).toFixed(1)}`);
  }
  return (
    <div className="rounded-[12px] bg-[#0e0e11] p-2.5 border border-white/6">
      <svg viewBox="0 0 260 70" className="w-full h-[64px]">
        <line x1="0" y1="66" x2="260" y2="4" stroke="rgba(255,255,255,0.12)" strokeDasharray="3 3" strokeWidth="1" />
        <line x1="65" y1="0" x2="65" y2="70" stroke="rgba(255,255,255,0.06)" strokeWidth="1" />
        <line x1="130" y1="0" x2="130" y2="70" stroke="rgba(255,255,255,0.06)" strokeWidth="1" />
        <line x1="195" y1="0" x2="195" y2="70" stroke="rgba(255,255,255,0.06)" strokeWidth="1" />
        <polyline
          points={pts.join(' ')}
          fill="none"
          stroke="#ffd60a"
          strokeWidth="2"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
    </div>
  );
}
