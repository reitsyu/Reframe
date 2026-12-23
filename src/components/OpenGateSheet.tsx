import { useRef, useState } from 'react';
import {
  CameraSettings,
  CodecFormat,
  DesqueezeRatio,
  GridOverlay,
  GuideRatio,
  PhotoAspect,
  PhotoFormat,
} from '../types/camera';
import {
  ACCENT_THEMES,
  BITRATE_QUICK_STOPS,
  CODEC_META,
  DEFAULT_SETTINGS,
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
import { ArrowLeft, ChevronRight, Info } from 'lucide-react';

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
  const [backupNotice, setBackupNotice] = useState<string | null>(null);
  const [openSections, setOpenSections] = useState<Record<string, boolean>>({
    photo_aspect: true,
    photo_lut: false,
    photo_isp: false,
    photo_front: false,
    video_profile: true,
    video_bitrate: false,
    video_size: false,
    gen_theme: true,
    gen_gallery: false,
    gen_guides: false,
    gen_assists: false,
    gen_backup: false,
    gen_changelog: false,
    gen_thanks: false,
  });
  const toggleSection = (key: string) =>
    setOpenSections((prev) => ({ ...prev, [key]: !prev[key] }));
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const isDng = settings.photoFormat === 'DNG_12BIT';
  const isPng = settings.photoFormat === 'PNG_LOSSLESS';
  const isHeic = settings.photoFormat === 'HEIF_10BIT';

  const activePreset = getOpenGatePreset(settings.openGateId);
  const bitrate = estimateBitrateMbps(activePreset, settings);
  const recordTime = formatRecordTimeRemaining(bitrate, 128);
  const mbPerMin = Math.round((bitrate * 60) / 8);

  const handleExportPreset = () => {
    const payload = JSON.stringify(
      { app: 'Reframe', schemaVersion: 3, appVersion: '0.4.72', settings },
      null,
      2,
    );
    const blob = new Blob([payload], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `reframe_preset_${new Date().toISOString().slice(0, 10).replace(/-/g, '')}.json`;
    a.click();
    URL.revokeObjectURL(url);
    setBackupNotice('Preset exported');
  };

  const handleImportPreset = (file: File | undefined) => {
    if (!file) return;
    file
      .text()
      .then((raw) => {
        const parsed = JSON.parse(raw) as Record<string, unknown>;
        const exp = (parsed.exposure ?? parsed.settings ?? parsed) as Record<string, unknown>;
        const str = (...keys: string[]) => {
          for (const obj of [exp, parsed]) {
            for (const k of keys) {
              const v = obj[k];
              if (typeof v === 'string' && v.trim()) return v.trim();
            }
          }
          return undefined;
        };
        const num = (...keys: string[]) => {
          for (const obj of [exp, parsed]) {
            for (const k of keys) {
              const v = obj[k];
              if (typeof v === 'number' && Number.isFinite(v)) return v;
              if (typeof v === 'string' && Number.isFinite(Number(v))) return Number(v);
            }
          }
          return undefined;
        };
        const bool = (...keys: string[]) => {
          for (const obj of [exp, parsed]) {
            for (const k of keys) {
              const v = obj[k];
              if (typeof v === 'boolean') return v;
            }
          }
          return undefined;
        };

        const patch: Partial<CameraSettings> = {
          ...(typeof parsed.settings === 'object' && parsed.settings ? (parsed.settings as Partial<CameraSettings>) : {}),
        };

        const profileRaw = str('videoProfile', 'video_profile')?.toUpperCase().replace(/-/g, '_');
        if (profileRaw) {
          const map: Record<string, CameraSettings['videoProfile']> = {
            STANDARD: 'standard',
            REC709: 'standard',
            FLAT: 'flat',
            DIRECT_LOG: 'direct_log',
            LOG: 'direct_log',
            S_LOG_STYLE: 's_log',
            S_LOG: 's_log',
            CLOG: 's_log',
            SAMSUNG_LOG: 'samsung_log',
            SLOG: 'samsung_log',
            SLOG3_10BIT: 's_log',
            SLOG3: 's_log',
            HLG10: 'hlg10',
          };
          if (map[profileRaw]) patch.videoProfile = map[profileRaw];
        }

        const codecRaw = str('codec', 'videoCodec', 'video_codec')?.toUpperCase().replace(/-/g, '_');
        if (codecRaw) {
          const map: Record<string, CodecFormat> = {
            AUTO: 'AUTO',
            HEVC: 'HEVC_10_420',
            H265: 'HEVC_10_420',
            HEVC_10_422: 'HEVC_10_422',
            HEVC_10_420: 'HEVC_10_420',
            H264: 'H264_8_420',
            AVC: 'H264_8_420',
            H264_8_420: 'H264_8_420',
            AV1: 'AV1',
            MPEG4: 'MPEG4',
            PRORES_422_LT: 'PRORES_422_LT',
          };
          if (map[codecRaw]) patch.codec = map[codecRaw];
        }

        const formatRaw = str('photoFormat', 'photo_format')?.toUpperCase();
        if (formatRaw) {
          const map: Record<string, PhotoFormat> = {
            JPEG: 'JPEG_SDR',
            JPG: 'JPEG_SDR',
            JPEG_SDR: 'JPEG_SDR',
            HEIC: 'HEIF_10BIT',
            HEIF: 'HEIF_10BIT',
            HEIF_10BIT: 'HEIF_10BIT',
            PNG: 'PNG_LOSSLESS',
            PNG_LOSSLESS: 'PNG_LOSSLESS',
            DNG: 'DNG_12BIT',
            RAW: 'DNG_12BIT',
            DNG_12BIT: 'DNG_12BIT',
          };
          if (map[formatRaw]) patch.photoFormat = map[formatRaw];
        }

        const accentRaw = str('accentTheme', 'accent_theme')?.toUpperCase();
        if (accentRaw) {
          const map: Record<string, CameraSettings['accentTheme']> = {
            SNOW: 'mono',
            MONO: 'mono',
            AMBER: 'amber',
            GLACIER: 'glacier',
            EMERALD: 'emerald',
            CORAL: 'coral',
            IRIS: 'iris',
          };
          if (map[accentRaw]) patch.accentTheme = map[accentRaw];
        }

        const fpsVal = num('fps');
        if (fpsVal !== undefined) patch.fps = Math.max(24, Math.min(60, Math.round(fpsVal)));
        const brVal = num('videoBitrateMbps', 'video_bitrate_mbps');
        if (brVal !== undefined) patch.videoBitrateMbps = Math.max(10, Math.min(200, Math.round(brVal)));
        const autoWideVal = bool('autoWideSelfie', 'auto_wide_selfie');
        if (autoWideVal !== undefined) patch.autoWideSelfie = autoWideVal;
        const horizonVal = bool('horizonLevel', 'show_level', 'showLevel');
        if (horizonVal !== undefined) patch.horizonLevel = horizonVal;
        const animVal = bool('animationsEnabled', 'animations_enabled');
        if (animVal !== undefined) patch.animationsEnabled = animVal;

        onUpdate(patch);
        setBackupNotice('Preset imported');
      })
      .catch(() => {
        setBackupNotice('Invalid preset JSON');
      });
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-[#0c0c0f] text-white">
      <div
        className="flex h-full w-full max-w-[520px] flex-col bg-[#0c0c0f]"
        role="dialog"
        aria-label="Camera settings"
      >
        {/* Expressive tonal header */}
        <header className="flex items-center justify-between px-4 py-3">
          <button
            type="button"
            onClick={onClose}
            aria-label="Close camera settings"
            className="flex h-10 w-10 items-center justify-center rounded-full bg-[#18181d] border border-white/10 text-white hover:bg-[#222229] transition-colors"
          >
            <ArrowLeft className="h-5 w-5" />
          </button>
          <div className="flex flex-col items-center">
            <h2 className="text-[18px] font-semibold tracking-[-0.01em] text-white">
              {showInfo ? 'Camera diagnostics' : 'Settings'}
            </h2>
            <span className="font-mono text-[10px] text-white/45">Reframe v0.4.72</span>
          </div>
          <button
            type="button"
            onClick={() => setShowInfo((v) => !v)}
            aria-label="Hardware info"
            className={`flex h-10 w-10 items-center justify-center rounded-full border transition-colors ${
              showInfo
                ? 'bg-[var(--accent-soft)] border-[var(--accent)] text-[var(--accent)]'
                : 'bg-[#18181d] border-white/10 text-white hover:bg-[#222229]'
            }`}
          >
            <Info className="h-5 w-5" />
          </button>
        </header>

        {/* Segmented 3-tab switcher */}
        <div className="mx-4 my-1 grid grid-cols-3 gap-1 rounded-[12px] bg-[#15151a] border border-white/10 p-1">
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
                className={`h-9 rounded-[9px] text-[13px] transition-colors ${
                  active
                    ? 'bg-[#2b2b33] text-[var(--accent)] font-semibold'
                    : 'text-white/60 hover:text-white font-medium'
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
            <div className="rounded-[14px] bg-[#17171a] border border-white/10 p-4 space-y-2.5">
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
              <AccordionSection
                title="Video profile"
                subtitle="Natural lifted Flat, Log, C-Log, Samsung Log & HLG10 curves"
                value={VIDEO_PROFILES.find((p) => p.id === settings.videoProfile)?.shortLabel ?? '709'}
                open={Boolean(openSections.video_profile)}
                onToggle={() => toggleSection('video_profile')}
              >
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
              </AccordionSection>

              {/* Video Bitrate Card (10–200 Mbps) */}
              <AccordionSection
                title={`Video bitrate (${CODEC_META[settings.codec]?.short ?? 'HEVC'})`}
                subtitle={`${mbPerMin} MB/min · ~${recordTime} on 128GB`}
                value={`${bitrate} Mbps`}
                open={Boolean(openSections.video_bitrate)}
                onToggle={() => toggleSection('video_bitrate')}
              >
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
              </AccordionSection>

              {/* Frame rate, Codec & Open Gate Video Size Card */}
              <AccordionSection
                title="Frame rate & size"
                subtitle={`${activePreset.width}×${activePreset.height} · ${settings.fps} fps`}
                value={activePreset.shortLabel}
                open={Boolean(openSections.video_size)}
                onToggle={() => toggleSection('video_size')}
              >
                <div className="space-y-4">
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
                    <h3 className="text-[15px] font-medium text-white">Video resolution</h3>
                    <span className="font-mono text-[11px] text-white/55">
                      {activePreset.shortLabel}
                    </span>
                  </div>
                  <div className="space-y-3">
                    <div>
                      <div className="mb-1.5 font-mono text-[10px] tracking-[0.06em] text-white/45">
                        OPEN GATE (4:3)
                      </div>
                      <div className="space-y-1.5">
                        {OPEN_GATE_PRESETS.filter((p) => p.isOpenGate).map((preset) => {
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
                    <div>
                      <div className="mb-1.5 font-mono text-[10px] tracking-[0.06em] text-white/45">
                        STANDARD (16:9)
                      </div>
                      <div className="space-y-1.5">
                        {OPEN_GATE_PRESETS.filter((p) => !p.isOpenGate).map((preset) => {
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
                                </div>
                              </div>
                              <span className="font-mono text-[10px] text-white/60">
                                16:9
                              </span>
                            </button>
                          );
                        })}
                      </div>
                    </div>
                  </div>
                </div>
                </div>
              </AccordionSection>
            </>
          ) : activeTab === 'photo' ? (
            <>
              {/* Photo Aspect & Resolution Card */}
              <AccordionSection
                title="Photo aspect & format"
                subtitle={isDng ? 'Full sensor RAW (DNG ignores aspect crop)' : `${settings.photoAspect} · ${PHOTO_FORMAT_META[settings.photoFormat].short}`}
                value={isDng ? 'RAW' : settings.photoAspect}
                open={Boolean(openSections.photo_aspect)}
                onToggle={() => toggleSection('photo_aspect')}
              >
                <div className="space-y-3">
                  <div className={`grid grid-cols-4 gap-1.5 ${isDng ? 'opacity-40 pointer-events-none' : ''}`}>
                  {(['4:3', '16:9', '1:1', 'Full'] as PhotoAspect[]).map((aspect) => {
                    const active = settings.photoAspect === aspect;
                    return (
                      <button
                        key={aspect}
                        type="button"
                        onClick={() => onUpdate({ photoAspect: aspect })}
                        className={`h-9 rounded-[9px] font-mono text-[11px] transition-colors ${
                          active
                            ? 'bg-[#ffd60a] text-black font-semibold'
                            : 'bg-white/10 text-white/85 hover:bg-white/16'
                        }`}
                      >
                        {aspect}
                      </button>
                    );
                  })}
                </div>
                <div className="flex items-center justify-between rounded-[10px] bg-white/[0.04] px-3 py-2">
                  <span className="text-[12px] text-white/80">Compare 16:9 crop in frame</span>
                  <button
                    type="button"
                    onClick={() => onUpdate({ showCropCompare: !settings.showCropCompare })}
                    className={`rounded-[7px] px-2.5 py-1 font-mono text-[10px] transition-colors ${
                      settings.showCropCompare
                        ? 'bg-[#ffd60a]/20 text-[#ffd60a]'
                        : 'bg-white/10 text-white/70'
                    }`}
                  >
                    {settings.showCropCompare ? 'ON' : 'OFF'}
                  </button>
                </div>
                <div className="h-px bg-white/8" />
                <div>
                  <h3 className="text-[14px] font-medium text-white mb-2">Still format</h3>
                  <div className="grid grid-cols-4 gap-1.5">
                    {(Object.keys(PHOTO_FORMAT_META) as PhotoFormat[]).map((pf) => (
                      <button
                        key={pf}
                        type="button"
                        onClick={() => onUpdate({ photoFormat: pf })}
                        className={`h-9 rounded-[9px] font-mono text-[11px] transition-colors ${
                          settings.photoFormat === pf
                            ? 'bg-[var(--accent)] text-[var(--accent-on)] font-semibold'
                            : 'bg-white/10 text-white/80'
                        }`}
                      >
                        {PHOTO_FORMAT_META[pf].short}
                      </button>
                    ))}
                  </div>
                  {isDng && (
                    <p className="mt-1.5 text-[11px] text-white/45">
                      DNG always captures full uncropped sensor RAW.
                    </p>
                  )}
                </div>
                </div>
              </AccordionSection>

              {/* Color LUT Card */}
              <AccordionSection
                title="Color science & LUT"
                subtitle="Preview film emulation look"
                value={LUT_PROFILES.find((l) => l.id === settings.lutId)?.name ?? 'None'}
                open={Boolean(openSections.photo_lut)}
                onToggle={() => toggleSection('photo_lut')}
              >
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
              </AccordionSection>

              {/* Native Camera2 Processing Card */}
              <AccordionSection
                title="Processing (Camera2 ISP)"
                subtitle={isDng ? 'RAW DNG bypasses Camera2 ISP processing' : 'Only supported modes are applied'}
                value={isDng ? 'BYPASS' : (PROCESSING_PRESETS.find((p) => p.id === settings.processingPreset)?.label ?? 'Natural')}
                open={Boolean(openSections.photo_isp)}
                disabled={isDng}
                onToggle={() => toggleSection('photo_isp')}
              >
                <div className={`space-y-3.5 ${isDng ? 'opacity-40 pointer-events-none' : ''}`}>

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

                <p className="text-[11px] text-white/55 leading-snug">
                  {PROCESSING_PRESETS.find((p) => p.id === settings.processingPreset)?.description}
                </p>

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

                <div className={`space-y-1.5 ${isPng || isDng ? 'opacity-40 pointer-events-none' : ''}`}>
                  <div className="flex items-center justify-between">
                    <span className="text-[13px] text-white/80">
                      {isHeic ? 'HEIC capture quality' : 'JPEG capture quality'}
                    </span>
                    <div className="flex gap-1">
                      {([92, 95, 98, 100] as const).map((q) => (
                        <button
                          key={q}
                          type="button"
                          disabled={isPng || isDng}
                          onClick={() => onUpdate({ jpegQuality: q })}
                          className={`rounded-[7px] px-2.5 py-1 font-mono text-[10px] tabular-nums ${
                            settings.jpegQuality === q && !isPng && !isDng
                              ? 'bg-[#ffd60a] text-black font-semibold'
                              : 'bg-white/10 text-white/75'
                          }`}
                        >
                          {q}
                        </button>
                      ))}
                    </div>
                  </div>
                  {(isPng || isDng) && (
                    <p className="text-[11px] text-white/50">
                      {isPng ? 'Lossless PNG ignores JPEG quality.' : 'RAW DNG is uncompressed sensor data.'}
                    </p>
                  )}
                </div>
                </div>
              </AccordionSection>

              {/* Group Selfie Auto-Wide Card (moved into Photo tab) */}
              <AccordionSection
                title="Face detection"
                subtitle="Automatic wide selfie framing for group shots"
                value={settings.autoWideSelfie ? 'ON' : 'OFF'}
                open={Boolean(openSections.photo_front)}
                onToggle={() => toggleSection('photo_front')}
              >
                <ToggleRow
                  title="Group selfie auto-wide"
                  subtitle="Auto-switch to wide (0.8× / 0.6×) when 2+ faces appear. Manual zoom overrides it."
                  checked={settings.autoWideSelfie}
                  onToggle={() => onUpdate({ autoWideSelfie: !settings.autoWideSelfie })}
                />
              </AccordionSection>
            </>
          ) : (
            <>
              {/* Accent Theme Picker Card */}
              <AccordionSection
                title="Accent theme"
                subtitle="AF/AE lock stays yellow regardless of theme"
                value={ACCENT_THEMES.find((t) => t.id === settings.accentTheme)?.label ?? 'Mono'}
                open={Boolean(openSections.gen_theme)}
                onToggle={() => toggleSection('gen_theme')}
              >
                <div className="grid grid-cols-6 gap-2">
                  {ACCENT_THEMES.map((theme) => {
                    const selected = settings.accentTheme === theme.id;
                    return (
                      <button
                        key={theme.id}
                        type="button"
                        onClick={() => onUpdate({ accentTheme: theme.id })}
                        className={`flex flex-col items-center gap-1.5 rounded-[10px] py-2.5 transition-colors border ${
                          selected
                            ? 'bg-white/10 border-[var(--accent)]'
                            : 'bg-[#222229] border-transparent hover:bg-white/12'
                        }`}
                      >
                        <span
                          className={`h-5 w-5 rounded-full ${selected ? 'ring-2 ring-white' : ''}`}
                          style={{ backgroundColor: theme.primary }}
                        />
                        <span
                          className={`text-[10px] ${
                            selected ? 'text-[var(--accent)] font-semibold' : 'text-white/60'
                          }`}
                        >
                          {theme.label}
                        </span>
                      </button>
                    );
                  })}
                </div>
              </AccordionSection>

              {/* Default Gallery App (Android APK) */}
              <AccordionSection
                title="Default gallery app"
                subtitle="Choose external viewer for last-shot thumbnail"
                value="Android"
                open={Boolean(openSections.gen_gallery)}
                onToggle={() => toggleSection('gen_gallery')}
              >
                <p className="text-[12px] text-white/60 leading-snug">
                  On the Android APK, choose your preferred gallery viewer (System default, Google
                  Photos, or any installed gallery app) to open directly from the last-shot
                  thumbnail.
                </p>
              </AccordionSection>

              {/* Framing Guides & Grid Card */}
              <AccordionSection
                title="Composition & guides"
                subtitle="Framing guides, gridlines & desqueeze"
                value={settings.gridOverlay}
                open={Boolean(openSections.gen_guides)}
                onToggle={() => toggleSection('gen_guides')}
              >
                <div className="space-y-4">
                <div>
                  <h3 className="text-[15px] font-semibold text-white mb-2">Framing guide</h3>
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
                            ? 'bg-[var(--accent)] text-[var(--accent-on)] font-semibold'
                            : 'bg-[#222229] text-white/80'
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
                      className="flex-1 accent-[var(--accent)] h-1 bg-white/15 appearance-none rounded-full"
                    />
                    <span className="font-mono text-[10px] tabular-nums text-white w-8 text-right">
                      {Math.round(settings.guideOpacity * 100)}%
                    </span>
                  </div>
                </div>

                <div className="h-px bg-white/8" />

                <div>
                  <h3 className="text-[15px] font-semibold text-white mb-2">Gridlines</h3>
                  <div className="grid grid-cols-5 gap-1.5">
                    {(['NONE', 'THIRDS', 'GOLDEN', 'CROSSHAIR', 'DIAGONAL'] as GridOverlay[]).map(
                      (grid) => (
                        <button
                          key={grid}
                          type="button"
                          onClick={() => onUpdate({ gridOverlay: grid })}
                          className={`h-8 rounded-[8px] font-mono text-[9px] transition-colors ${
                            settings.gridOverlay === grid
                              ? 'bg-[var(--accent)] text-[var(--accent-on)] font-semibold'
                              : 'bg-[#222229] text-white/80'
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
                  <h3 className="text-[15px] font-semibold text-white mb-2">Anamorphic desqueeze</h3>
                  <div className="grid grid-cols-6 gap-1.5">
                    {DESQUEEZE_OPTIONS.map((d) => (
                      <button
                        key={d}
                        type="button"
                        onClick={() => onUpdate({ desqueeze: d as DesqueezeRatio })}
                        className={`h-8 rounded-[8px] font-mono text-[10px] tabular-nums transition-colors ${
                          settings.desqueeze === d
                            ? 'bg-[var(--accent)] text-[var(--accent-on)] font-semibold'
                            : 'bg-[#222229] text-white/80'
                        }`}
                      >
                        {d.toFixed(d % 1 === 0 ? 0 : 2)}×
                      </button>
                    ))}
                  </div>
                </div>
                </div>
              </AccordionSection>

              {/* Assists & Motion Card */}
              <AccordionSection
                title="Behavior & assists"
                subtitle="Horizon level, motion & zebra threshold"
                value={settings.animationsEnabled ? 'SMOOTH' : 'FAST'}
                open={Boolean(openSections.gen_assists)}
                onToggle={() => toggleSection('gen_assists')}
              >
                <div className="space-y-3">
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
                        className={`rounded-[6px] px-2.5 py-1 font-mono text-[10px] tabular-nums ${
                          settings.zebraLevel === z
                            ? 'bg-[var(--accent)] text-[var(--accent-on)] font-semibold'
                            : 'bg-[#222229] text-white/75'
                        }`}
                      >
                        {z}%
                      </button>
                    ))}
                  </div>
                </div>
                </div>
              </AccordionSection>

              {/* Presets & JSON Backup */}
              <AccordionSection
                title="Presets & backup"
                subtitle="Export or restore all camera settings as JSON"
                value="JSON"
                open={Boolean(openSections.gen_backup)}
                onToggle={() => toggleSection('gen_backup')}
              >
                <div className="space-y-3">
                <input
                  ref={fileInputRef}
                  type="file"
                  accept="application/json,.json"
                  className="hidden"
                  onChange={(e) => {
                    handleImportPreset(e.target.files?.[0]);
                    e.target.value = '';
                  }}
                />
                <div className="grid grid-cols-2 gap-2">
                  <button
                    type="button"
                    onClick={handleExportPreset}
                    className="h-9 rounded-[8px] bg-[var(--accent)] text-[12px] font-semibold text-[var(--accent-on)]"
                  >
                    Export JSON
                  </button>
                  <button
                    type="button"
                    onClick={() => fileInputRef.current?.click()}
                    className="h-9 rounded-[8px] bg-[#222229] border border-white/10 text-[12px] font-medium text-white"
                  >
                    Import JSON
                  </button>
                </div>
                <button
                  type="button"
                  onClick={() => {
                    onUpdate(DEFAULT_SETTINGS);
                    setBackupNotice('Defaults restored');
                  }}
                  className="h-8 w-full rounded-[8px] bg-[#ff453a]/10 text-[11px] font-medium text-[#ff6961]"
                >
                  Reset defaults
                </button>
                {backupNotice && (
                  <p className="font-mono text-[10px] text-[var(--accent)]">{backupNotice}</p>
                )}
                </div>
              </AccordionSection>

              {/* What's new v0.4.72 */}
              <AccordionSection
                title="What's new"
                subtitle="Highlights in this release"
                value="v0.4.72"
                open={Boolean(openSections.gen_changelog)}
                onToggle={() => toggleSection('gen_changelog')}
              >
                <ul className="space-y-1.5 text-[12px] text-white/65 leading-snug">
                  <li>Fixed autofocus showing FF on Redmi Note 12 4G by preventing fixed-focus macro lenses from replacing the main AF sensor across 1×, 2×, and 5× stops.</li>
                  <li>Added hardware capability checks for Camera2 AF modes and metering regions so focus stays reliable across devices.</li>
                  <li>Lifted Flat, DirectLog, and Canon Log curves to match Sony S-Log3 and Samsung Log brightness on POCO F7.</li>
                  <li>Upgraded Focus Peaking (240px adaptive Sobel + Laplacian) and replaced low-res clipping blocks with crisp native-resolution diagonal zebra stripes.</li>
                  <li>Fixed landscape recording pill clipping by floating the rotated REC badge cleanly along the viewfinder edge and rotating Quick Tools tiles.</li>
                  <li>Optimized battery and UI smoothness by eliminating disk writes during zoom animations and reusing overlay bitmap buffers.</li>
                </ul>
              </AccordionSection>

              {/* Special thanks */}
              <AccordionSection
                title="Special thanks"
                subtitle="People helping shape Reframe"
                value="CREDITS"
                open={Boolean(openSections.gen_thanks)}
                onToggle={() => toggleSection('gen_thanks')}
              >
                <div className="space-y-2">
                  <div className="rounded-[10px] bg-[#222229] px-3.5 py-2.5">
                    <div className="font-mono text-[13px] font-semibold text-[var(--accent)]">
                      @rdnmgh
                    </div>
                    <div className="text-[11px] text-white/60">
                      Developer · Core app &amp; Camera2 engine
                    </div>
                  </div>
                  <div className="rounded-[10px] bg-[#222229] px-3.5 py-2.5">
                    <div className="font-mono text-[13px] font-semibold text-[var(--accent)]">
                      @lezexlied
                    </div>
                    <div className="text-[11px] text-white/60">
                      Testing, photo comparisons &amp; feedback
                    </div>
                  </div>
                  <div className="rounded-[10px] bg-[#222229] px-3.5 py-2.5">
                    <div className="font-mono text-[13px] font-semibold text-[var(--accent)]">
                      @aarrcz
                    </div>
                    <div className="text-[11px] text-white/60">
                      Storage &amp; file size feedback
                    </div>
                  </div>
                  <div className="rounded-[10px] bg-[#222229] px-3.5 py-2.5">
                    <div className="font-mono text-[13px] font-semibold text-[var(--accent)]">
                      @brohauzan
                    </div>
                    <div className="text-[11px] text-white/60">
                      Hardware tester · Redmi Note 12 4G lens/AF debugging, Focus Peaking &amp; Clipping ideas
                    </div>
                  </div>
                </div>
              </AccordionSection>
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
        className={`flex h-[30px] w-[52px] shrink-0 items-center rounded-full p-[4px] transition-colors ${
          checked
            ? 'bg-[var(--accent)] justify-end'
            : 'bg-[#2e2e37] border border-white/20 justify-start'
        }`}
      >
        <span
          className={`rounded-full transition-all ${
            checked ? 'h-[22px] w-[22px] bg-[var(--accent-on)]' : 'h-4 w-4 bg-white/85'
          }`}
        />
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

function AccordionSection({
  title,
  subtitle,
  value,
  open,
  disabled = false,
  onToggle,
  children,
}: {
  title: string;
  subtitle: string;
  value: string;
  open: boolean;
  disabled?: boolean;
  onToggle: () => void;
  children: React.ReactNode;
}) {
  return (
    <section className="rounded-[14px] bg-[#18181d] border border-white/10 overflow-hidden">
      <button
        type="button"
        onClick={onToggle}
        className={`flex w-full items-center justify-between px-4 py-3.5 text-left transition-opacity ${
          disabled ? 'opacity-55' : ''
        }`}
      >
        <div className="min-w-0 pr-3">
          <h3 className="text-[15px] font-semibold text-white">{title}</h3>
          <p className="text-[11px] text-white/50 truncate">{subtitle}</p>
        </div>
        <div className="flex shrink-0 items-center gap-2">
          <span className="rounded-[6px] bg-[var(--accent-soft)] px-2.5 py-0.5 font-mono text-[10px] font-semibold text-[var(--accent)]">
            {value}
          </span>
          <ChevronRight
            className={`h-4 w-4 text-white/55 transition-transform duration-150 ${
              open ? 'rotate-90' : ''
            }`}
          />
        </div>
      </button>
      {open && <div className="px-4 pb-4">{children}</div>}
    </section>
  );
}

