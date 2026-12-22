import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Camera,
  Code2,
  Columns2,
  Focus,
  Grid3X3,
  Lock,
  Monitor,
  SlidersHorizontal,
  Smartphone,
  Unlock,
} from 'lucide-react';
import {
  CameraSettings,
  CaptureMode,
  CapturedItem,
  DetectedWebLens,
  DialParameter,
  OrientationLayout,
  ScopeMode,
} from './types/camera';
import {
  CODEC_META,
  DEFAULT_SETTINGS,
  GUIDE_RATIOS,
  LENS_OPTIONS,
  LUT_PROFILES,
  PHOTO_FORMAT_META,
  SAMPLE_SCENES,
} from './data/presets';
import {
  buildOpticalFilter,
  estimateBitrateMbps,
  formatShutter,
  formatTimecode,
  getFocusLabel,
  getOpenGatePreset,
  shutterSpeedFromAngle,
} from './utils/imagePipeline';
import { Viewfinder } from './components/Viewfinder';
import { DialStrip } from './components/DialStrip';
import { OpenGateSheet } from './components/OpenGateSheet';
import { GalleryDrawer } from './components/GalleryDrawer';
import { AndroidSourceSheet } from './components/AndroidSourceSheet';

const STORAGE_KEY_SETTINGS = 'reframe_settings_v1';
const STORAGE_KEY_GALLERY = 'reframe_gallery_v1';

const MODES: CaptureMode[] = ['PHOTO', 'RAW', 'VIDEO', 'MCRAW'];

export default function App() {
  const [settings, setSettings] = useState<CameraSettings>(() => {
    try {
      const saved = localStorage.getItem(STORAGE_KEY_SETTINGS);
      if (saved) {
        return { ...DEFAULT_SETTINGS, ...JSON.parse(saved), useLiveCamera: false };
      }
    } catch {
      // ignore storage errors
    }
    return DEFAULT_SETTINGS;
  });

  const [gallery, setGallery] = useState<CapturedItem[]>(() => {
    try {
      const saved = localStorage.getItem(STORAGE_KEY_GALLERY);
      if (saved) return JSON.parse(saved) as CapturedItem[];
    } catch {
      // ignore storage errors
    }
    return [];
  });

  const [viewportPortrait, setViewportPortrait] = useState<boolean>(
    () => window.innerHeight > window.innerWidth,
  );
  const [activeDial, setActiveDial] = useState<DialParameter | null>(null);
  const [sheetOpen, setSheetOpen] = useState<'none' | 'format' | 'gallery' | 'android'>('none');
  const [recording, setRecording] = useState(false);
  const [recordElapsed, setRecordElapsed] = useState(0);
  const [shutterPulse, setShutterPulse] = useState(0);
  const [liveReady, setLiveReady] = useState(false);
  const [liveError, setLiveError] = useState<string | null>(null);
  const [detectedLenses, setDetectedLenses] = useState<DetectedWebLens[]>([]);
  const [selectedDeviceId, setSelectedDeviceId] = useState<string | null>(null);
  const [audioLevels, setAudioLevels] = useState<number[]>([22, 18]);
  const [tiltDeg, setTiltDeg] = useState(0);
  const [toast, setToast] = useState<string | null>(null);

  const videoRef = useRef<HTMLVideoElement | null>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const sampleCanvasRef = useRef<HTMLCanvasElement | null>(document.createElement('canvas'));
  const mediaRecorderRef = useRef<MediaRecorder | null>(null);
  const recordedChunksRef = useRef<Blob[]>([]);
  const toastTimerRef = useRef<number | null>(null);

  const effectivePortrait =
    settings.orientation === 'portrait'
      ? true
      : settings.orientation === 'landscape'
        ? false
        : viewportPortrait;

  const activePreset = useMemo(
    () => getOpenGatePreset(settings.openGateId),
    [settings.openGateId],
  );
  const activeLens = useMemo(
    () => LENS_OPTIONS.find((l) => l.id === settings.lensId) ?? LENS_OPTIONS[1],
    [settings.lensId],
  );
  const activeLut = useMemo(
    () => LUT_PROFILES.find((l) => l.id === settings.lutId) ?? LUT_PROFILES[0],
    [settings.lutId],
  );
  const activeScene = useMemo(
    () => SAMPLE_SCENES.find((s) => s.id === settings.sampleSceneId) ?? SAMPLE_SCENES[0],
    [settings.sampleSceneId],
  );

  const bitrateMbps = useMemo(
    () => estimateBitrateMbps(activePreset, settings),
    [activePreset, settings],
  );

  const showToast = useCallback((msg: string) => {
    setToast(msg);
    if (toastTimerRef.current) window.clearTimeout(toastTimerRef.current);
    toastTimerRef.current = window.setTimeout(() => setToast(null), 1800);
  }, []);

  const updateSettings = useCallback((patch: Partial<CameraSettings>) => {
    setSettings((prev) => {
      const next = { ...prev, ...patch };
      if (patch.fps && prev.shutterDisplay === 'angle') {
        next.shutterSpeedDenom = shutterSpeedFromAngle(next.shutterAngle, next.fps);
      }
      return next;
    });
  }, []);

  // Persist settings cleanly
  useEffect(() => {
    try {
      const toStore = { ...settings, useLiveCamera: false };
      localStorage.setItem(STORAGE_KEY_SETTINGS, JSON.stringify(toStore));
    } catch {
      // ignore quota errors
    }
  }, [settings]);

  // Persist gallery safely (keep latest 18 items to avoid quota bloat)
  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY_GALLERY, JSON.stringify(gallery.slice(0, 18)));
    } catch {
      // ignore quota errors
    }
  }, [gallery]);

  // Responsive orientation watcher
  useEffect(() => {
    const onResize = () => setViewportPortrait(window.innerHeight > window.innerWidth);
    window.addEventListener('resize', onResize);
    return () => window.removeEventListener('resize', onResize);
  }, []);

  // Electronic horizon level (DeviceOrientation when available on phones)
  useEffect(() => {
    const onOrientation = (e: DeviceOrientationEvent) => {
      if (typeof e.gamma === 'number') {
        const clamped = Math.max(-18, Math.min(18, e.gamma));
        setTiltDeg(clamped);
      }
    };
    window.addEventListener('deviceorientation', onOrientation);
    return () => window.removeEventListener('deviceorientation', onOrientation);
  }, []);

  // Stop live camera stream helper
  const stopLiveStream = useCallback(() => {
    if (streamRef.current) {
      streamRef.current.getTracks().forEach((t) => t.stop());
      streamRef.current = null;
    }
    setLiveReady(false);
    setLiveError(null);
  }, []);

  // Enumerate ALL video input lenses after camera permission is granted
  const refreshDetectedLenses = useCallback(async () => {
    if (!navigator.mediaDevices?.enumerateDevices) return;
    try {
      const all = await navigator.mediaDevices.enumerateDevices();
      const videoInputs = all.filter((d) => d.kind === 'videoinput');
      if (videoInputs.length === 0) return;

      let backCounter = 0;
      const mapped: DetectedWebLens[] = videoInputs.map((dev, idx) => {
        const rawLabel = dev.label || `Camera ${idx + 1}`;
        const lower = rawLabel.toLowerCase();
        const isFront =
          lower.includes('front') ||
          lower.includes('selfie') ||
          lower.includes('user') ||
          lower.includes('facing front');

        let shortLabel = isFront ? 'F' : `${backCounter === 0 ? '1' : backCounter + 1}×`;
        if (lower.includes('ultra') || lower.includes('0.5') || lower.includes('0.6')) {
          shortLabel = '0.5×';
        } else if (lower.includes('tele') || lower.includes('periscope')) {
          shortLabel = '3×';
        } else if (lower.includes('wide') && !isFront) {
          shortLabel = '1×';
        } else if (!isFront) {
          backCounter++;
        }

        return {
          deviceId: dev.deviceId,
          label: rawLabel,
          shortLabel,
          isFront,
        };
      });

      setDetectedLenses(mapped);
      setSelectedDeviceId((prev) =>
        prev && mapped.some((l) => l.deviceId === prev)
          ? prev
          : (mapped.find((l) => !l.isFront && l.shortLabel === '1×')?.deviceId ??
              mapped.find((l) => !l.isFront)?.deviceId ??
              mapped[0].deviceId),
      );
    } catch {
      // ignore enumeration errors
    }
  }, []);

  // Start real webcam / Android Chrome multi-lens camera stream
  const startLiveStream = useCallback(
    async (explicitDeviceId?: string) => {
      stopLiveStream();
      if (!navigator.mediaDevices?.getUserMedia) {
        setLiveError('This browser does not expose camera capture APIs.');
        return;
      }
      const targetId = explicitDeviceId ?? selectedDeviceId;
      try {
        const stream = await navigator.mediaDevices.getUserMedia({
          video: targetId
            ? {
                deviceId: { exact: targetId },
                width: { ideal: activePreset.width },
                height: { ideal: activePreset.height },
              }
            : {
                facingMode: { ideal: 'environment' },
                width: { ideal: activePreset.width },
                height: { ideal: activePreset.height },
              },
          audio: settings.mode === 'VIDEO' || settings.mode === 'MCRAW',
        });
        streamRef.current = stream;
        if (videoRef.current) {
          videoRef.current.srcObject = stream;
          await videoRef.current.play().catch(() => undefined);
        }
        const activeTrack = stream.getVideoTracks()[0];
        const trackDeviceId = activeTrack?.getSettings()?.deviceId;
        if (trackDeviceId) setSelectedDeviceId(trackDeviceId);
        setLiveReady(true);
        setLiveError(null);
        await refreshDetectedLenses();
        showToast(explicitDeviceId ? 'Switched lens' : 'Live camera active');
      } catch (err) {
        const msg =
          err instanceof Error ? err.message : 'Camera permission was denied or unavailable.';
        setLiveError(msg);
        setLiveReady(false);
      }
    },
    [
      activePreset.height,
      activePreset.width,
      refreshDetectedLenses,
      selectedDeviceId,
      settings.mode,
      showToast,
      stopLiveStream,
    ],
  );

  useEffect(() => {
    if (settings.useLiveCamera) {
      void startLiveStream();
    } else {
      stopLiveStream();
    }
    return () => stopLiveStream();
  }, [settings.useLiveCamera, stopLiveStream]); // eslint-disable-line react-hooks/exhaustive-deps

  // Real audio meter via Web Audio when live mic is present, subtle floor otherwise
  useEffect(() => {
    if (!settings.audioMeter || (settings.mode !== 'VIDEO' && settings.mode !== 'MCRAW')) return;
    let ctx: AudioContext | null = null;
    let rafId = 0;

    const stream = streamRef.current;
    const hasAudio = stream?.getAudioTracks().length;
    if (settings.useLiveCamera && liveReady && stream && hasAudio) {
      try {
        ctx = new AudioContext();
        const src = ctx.createMediaStreamSource(stream);
        const analyser = ctx.createAnalyser();
        analyser.fftSize = 64;
        src.connect(analyser);
        const buf = new Uint8Array(analyser.frequencyBinCount);
        const loop = () => {
          analyser.getByteFrequencyData(buf);
          let sum = 0;
          for (let i = 0; i < buf.length; i++) sum += buf[i];
          const avg = sum / buf.length;
          const level = Math.min(100, Math.round((avg / 140) * 100));
          setAudioLevels([level, Math.max(4, level - 4)]);
          rafId = requestAnimationFrame(loop);
        };
        rafId = requestAnimationFrame(loop);
      } catch {
        // ignore audio context errors
      }
      return () => {
        cancelAnimationFrame(rafId);
        void ctx?.close();
      };
    }

    // Quiet standby floor when monitoring sample scene
    const id = window.setInterval(() => {
      const base = recording ? 44 : 14;
      setAudioLevels([
        base + Math.floor(Math.random() * (recording ? 28 : 8)),
        base - 2 + Math.floor(Math.random() * (recording ? 24 : 7)),
      ]);
    }, 240);
    return () => window.clearInterval(id);
  }, [settings.audioMeter, settings.mode, settings.useLiveCamera, liveReady, recording]);

  // Recording elapsed timer
  useEffect(() => {
    if (!recording) {
      setRecordElapsed(0);
      return;
    }
    const started = performance.now();
    const id = window.setInterval(() => {
      setRecordElapsed((performance.now() - started) / 1000);
    }, 80);
    return () => window.clearInterval(id);
  }, [recording]);

  // Capture a rendered frame at the active Open Gate aspect ratio
  const captureFrameCanvas = useCallback((): string | null => {
    const out = document.createElement('canvas');
    const targetW = Math.min(1440, activePreset.width);
    const targetH = Math.round(targetW * (activePreset.isOpenGate ? 3 / 4 : 9 / 16));
    out.width = targetW;
    out.height = targetH;
    const oCtx = out.getContext('2d');
    if (!oCtx) return null;

    oCtx.filter = buildOpticalFilter(settings);

    const drawFrom = (
      el: HTMLImageElement | HTMLVideoElement,
      natW: number,
      natH: number,
    ) => {
      const targetAspect = targetW / targetH;
      const srcAspect = natW / natH;
      let sx = 0;
      let sy = 0;
      let sWidth = natW;
      let sHeight = natH;
      if (srcAspect > targetAspect) {
        sWidth = natH * targetAspect;
        sx = (natW - sWidth) / 2;
      } else {
        sHeight = natW / targetAspect;
        sy = (natH - sHeight) / 2;
      }
      oCtx.drawImage(el, sx, sy, sWidth, sHeight, 0, 0, targetW, targetH);
    };

    if (settings.useLiveCamera && liveReady && videoRef.current && videoRef.current.videoWidth > 0) {
      drawFrom(videoRef.current, videoRef.current.videoWidth, videoRef.current.videoHeight);
      return out.toDataURL('image/jpeg', 0.9);
    }

    if (sampleCanvasRef.current && sampleCanvasRef.current.width > 0) {
      // Load full-res scene image for crisp capture
      const img = document.querySelector<HTMLImageElement>(
        `img[src="${activeScene.src}"]`,
      );
      if (img && img.naturalWidth > 0) {
        drawFrom(img, img.naturalWidth, img.naturalHeight);
        return out.toDataURL('image/jpeg', 0.9);
      }
    }
    return null;
  }, [activePreset.isOpenGate, activePreset.width, activeScene.src, liveReady, settings]);

  // Primary Shutter / Record action
  const handleShutterAction = useCallback(() => {
    const isVideo = settings.mode === 'VIDEO' || settings.mode === 'MCRAW';

    if (!isVideo) {
      setShutterPulse((p) => p + 1);
      const dataUrl = captureFrameCanvas();
      if (!dataUrl) {
        showToast('Viewfinder not ready');
        return;
      }
      const item: CapturedItem = {
        id: `${Date.now()}`,
        type: 'photo',
        dataUrl,
        timestamp: Date.now(),
        mode: settings.mode,
        width: activePreset.width,
        height: activePreset.height,
        resolutionLabel: activePreset.shortLabel,
        codecOrFormat: PHOTO_FORMAT_META[settings.photoFormat].short,
        iso: settings.isoAuto ? 400 : settings.iso,
        shutterLabel: formatShutter(settings),
        focalMm: activeLens.focalMm,
        aperture: activeLens.aperture,
        kelvin: settings.kelvin,
        lutName: activeLut.name,
        guideRatio: settings.guideRatio,
        fileSizeLabel: settings.mode === 'RAW' ? '24.6 MB' : '4.2 MB',
        isOpenGate: activePreset.isOpenGate,
      };
      setGallery((prev) => [item, ...prev]);
      showToast(`Saved ${activePreset.shortLabel} ${settings.mode}`);
      return;
    }

    // Video / McRaw recording toggle
    if (!recording) {
      setRecording(true);
      recordedChunksRef.current = [];
      if (settings.useLiveCamera && streamRef.current && typeof MediaRecorder !== 'undefined') {
        try {
          const recorder = new MediaRecorder(streamRef.current);
          recorder.ondataavailable = (ev) => {
            if (ev.data.size > 0) recordedChunksRef.current.push(ev.data);
          };
          recorder.start(250);
          mediaRecorderRef.current = recorder;
        } catch {
          mediaRecorderRef.current = null;
        }
      }
      showToast(`Recording ${activePreset.shortLabel}`);
    } else {
      const duration = Math.max(0.5, recordElapsed);
      setRecording(false);
      if (mediaRecorderRef.current && mediaRecorderRef.current.state !== 'inactive') {
        mediaRecorderRef.current.stop();
        mediaRecorderRef.current = null;
      }
      const dataUrl = captureFrameCanvas();
      if (dataUrl) {
        const estMb = ((bitrateMbps / 8) * duration).toFixed(1);
        const item: CapturedItem = {
          id: `${Date.now()}`,
          type: 'video',
          dataUrl,
          timestamp: Date.now(),
          mode: settings.mode,
          width: activePreset.width,
          height: activePreset.height,
          resolutionLabel: activePreset.shortLabel,
          codecOrFormat: CODEC_META[settings.codec].short,
          iso: settings.isoAuto ? 400 : settings.iso,
          shutterLabel: formatShutter(settings),
          focalMm: activeLens.focalMm,
          aperture: activeLens.aperture,
          kelvin: settings.kelvin,
          lutName: activeLut.name,
          guideRatio: settings.guideRatio,
          durationSec: duration,
          fileSizeLabel: `${estMb} MB`,
          isOpenGate: activePreset.isOpenGate,
        };
        setGallery((prev) => [item, ...prev]);
        showToast(`Clip saved · ${estMb} MB`);
      }
    }
  }, [
    activeLens.aperture,
    activeLens.focalMm,
    activeLut.name,
    activePreset.height,
    activePreset.isOpenGate,
    activePreset.shortLabel,
    activePreset.width,
    bitrateMbps,
    captureFrameCanvas,
    recordElapsed,
    recording,
    settings,
    showToast,
  ]);

  // Cycle framing guides
  const cycleGuide = useCallback(() => {
    const idx = GUIDE_RATIOS.findIndex((g) => g.id === settings.guideRatio);
    const next = GUIDE_RATIOS[(idx + 1) % GUIDE_RATIOS.length];
    updateSettings({ guideRatio: next.id, showCropCompare: false });
    showToast(`Guide: ${next.label}`);
  }, [settings.guideRatio, showToast, updateSettings]);

  const cycleLut = useCallback(() => {
    const idx = LUT_PROFILES.findIndex((l) => l.id === settings.lutId);
    const next = LUT_PROFILES[(idx + 1) % LUT_PROFILES.length];
    updateSettings({ lutId: next.id });
    showToast(next.name);
  }, [settings.lutId, showToast, updateSettings]);

  const cycleScope = useCallback(() => {
    const order: ScopeMode[] = ['HISTO', 'WAVEFORM', 'OFF'];
    const next = order[(order.indexOf(settings.scopeMode) + 1) % order.length];
    updateSettings({ scopeMode: next });
  }, [settings.scopeMode, updateSettings]);

  const toggleDial = (dial: DialParameter) => {
    setActiveDial((prev) => (prev === dial ? null : dial));
  };

  // Keyboard shortcuts for desktop camera review & shooting
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (sheetOpen !== 'none') {
        if (e.key === 'Escape') setSheetOpen('none');
        return;
      }
      if (e.key === ' ') {
        e.preventDefault();
        handleShutterAction();
      } else if (e.key === 'g' || e.key === 'G') {
        cycleGuide();
      } else if (e.key === 'h' || e.key === 'H') {
        cycleScope();
      } else if (e.key === 'f' || e.key === 'F') {
        updateSettings({ falseColor: !settings.falseColor });
      } else if (e.key === 'z' || e.key === 'Z') {
        updateSettings({ zebras: !settings.zebras });
      } else if (e.key === 'p' || e.key === 'P') {
        updateSettings({ peaking: !settings.peaking });
      } else if (e.key === 'l' || e.key === 'L') {
        updateSettings({ aeLocked: !settings.aeLocked });
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [
    cycleGuide,
    cycleScope,
    handleShutterAction,
    settings.aeLocked,
    settings.falseColor,
    settings.peaking,
    settings.zebras,
    sheetOpen,
    updateSettings,
  ]);

  const isVideoMode = settings.mode === 'VIDEO' || settings.mode === 'MCRAW';
  const latestThumb = gallery[0]?.dataUrl ?? null;
  const activeWebLens = detectedLenses.find((l) => l.deviceId === selectedDeviceId) ?? null;
  const mirrorFront = Boolean(settings.useLiveCamera && activeWebLens?.isFront);

  const handleSelectDetectedLens = (lens: DetectedWebLens) => {
    setSelectedDeviceId(lens.deviceId);
    if (settings.useLiveCamera) {
      void startLiveStream(lens.deviceId);
    }
  };

  return (
    <div
      data-motion={settings.animationsEnabled ? 'on' : 'off'}
      className="flex h-full w-full flex-col overflow-hidden bg-[#000000] text-[#f5f5f7]"
    >
      {/* Top Instrument Bar (Apple Camera inspired frosted obsidian) */}
      <header className="flex h-11 shrink-0 items-center justify-between gap-2 border-b border-white/8 bg-[#0c0c0e]/88 backdrop-blur-md px-3 lg:px-4">
        {/* Left: Wordmark + Source toggle */}
        <div className="flex items-center gap-3 min-w-0">
          <span className="font-display text-lg font-semibold tracking-[0.06em] text-[#f2f2f3] whitespace-nowrap shrink-0">
            REFRAME
          </span>
          <div className="hidden sm:flex items-center border border-white/10">
            <button
              type="button"
              onClick={() => updateSettings({ useLiveCamera: true })}
              className={`px-2 py-1 text-[10px] font-mono whitespace-nowrap transition-colors ${
                settings.useLiveCamera
                  ? 'bg-[#e5a93c] text-[#08080a] font-semibold'
                  : 'text-[#9a9aa4] hover:text-white'
              }`}
            >
              LIVE
            </button>
            {SAMPLE_SCENES.map((scene) => {
              const active = !settings.useLiveCamera && settings.sampleSceneId === scene.id;
              return (
                <button
                  key={scene.id}
                  type="button"
                  onClick={() =>
                    updateSettings({
                      useLiveCamera: false,
                      sampleSceneId: scene.id,
                      kelvin: scene.defaultKelvin,
                    })
                  }
                  className={`px-2 py-1 text-[10px] font-mono whitespace-nowrap border-l border-white/10 transition-colors ${
                    active
                      ? 'bg-white/14 text-[#f2f2f3]'
                      : 'text-[#8a8a94] hover:text-white'
                  }`}
                >
                  {scene.shortName}
                </button>
              );
            })}
          </div>
        </div>

        {/* Center: Open Gate & Pipeline readout (opens format sheet) */}
        <button
          type="button"
          onClick={() => setSheetOpen('format')}
          className="flex items-center gap-2 border border-white/12 bg-[#131317] px-2.5 py-1 font-mono text-[10px] tabular-nums tracking-[0.03em] text-[#f2f2f3] hover:border-[#e5a93c]/70 transition-colors whitespace-nowrap shrink-0"
        >
          <span className="text-[#e5a93c] font-medium">{activePreset.shortLabel}</span>
          {!isVideoMode ? (
            <>
              <span className="text-white/30">·</span>
              <span>{PHOTO_FORMAT_META[settings.photoFormat].short}</span>
            </>
          ) : (
            <>
              <span className="text-white/30">·</span>
              <span>{settings.fps}</span>
              <span className="hidden md:inline text-white/30">·</span>
              <span className="hidden md:inline">{CODEC_META[settings.codec].short}</span>
            </>
          )}
          <SlidersHorizontal className="h-3 w-3 text-[#8a8a94]" />
        </button>

        {/* Right: Motion toggle + Orientation switcher + Android Camera2 source */}
        <div className="flex items-center gap-1.5 shrink-0">
          <button
            type="button"
            title="Toggle smooth UI animations"
            onClick={() => updateSettings({ animationsEnabled: !settings.animationsEnabled })}
            className={`flex h-7 items-center px-2 border text-[10px] font-mono transition-colors whitespace-nowrap ${
              settings.animationsEnabled
                ? 'border-white/14 text-[#f5f5f7] bg-white/8 hover:border-[#ffd60a]/60'
                : 'border-white/8 text-[#787882] hover:text-white'
            }`}
          >
            {settings.animationsEnabled ? 'Motion' : 'Static'}
          </button>

          <div className="flex items-center border border-white/10">
            {(
              [
                { id: 'landscape', icon: Monitor, label: 'Landscape rig' },
                { id: 'portrait', icon: Smartphone, label: 'Portrait handheld' },
              ] as { id: OrientationLayout; icon: typeof Monitor; label: string }[]
            ).map((opt) => {
              const Icon = opt.icon;
              const active =
                opt.id === 'portrait' ? effectivePortrait : !effectivePortrait;
              return (
                <button
                  key={opt.id}
                  type="button"
                  title={opt.label}
                  aria-label={opt.label}
                  onClick={() => updateSettings({ orientation: opt.id })}
                  className={`flex h-7 w-7 items-center justify-center transition-colors ${
                    active ? 'bg-white/14 text-[#e5a93c]' : 'text-[#8a8a94] hover:text-white'
                  }`}
                >
                  <Icon className="h-3.5 w-3.5" />
                </button>
              );
            })}
          </div>

          <button
            type="button"
            onClick={() => setSheetOpen('android')}
            className="flex h-7 items-center gap-1.5 border border-white/12 px-2 text-[10px] font-mono text-[#c4c4cc] hover:border-[#e5a93c]/70 hover:text-white transition-colors whitespace-nowrap"
          >
            <Code2 className="h-3.5 w-3.5 text-[#e5a93c]" />
            <span className="hidden sm:inline">Camera2</span>
          </button>
        </div>
      </header>

      {/* MAIN BODY — Landscape Rig vs Portrait Handheld */}
      {!effectivePortrait ? (
        /* ---------- LANDSCAPE RIG (ARRI / MotionCam Pro Balanced) ---------- */
        <div className="flex flex-1 min-h-0 flex-col">
          <div className="flex flex-1 min-h-0">
            {/* Left Optical Assist Rail */}
            <aside className="flex w-[54px] shrink-0 flex-col items-center justify-between border-r border-white/10 bg-[#0d0d10] py-2.5">
              <div className="flex flex-col items-center gap-1">
                <RailToggle
                  label="FC"
                  title="False Color IRE (F)"
                  active={settings.falseColor}
                  accent="amber"
                  onClick={() => updateSettings({ falseColor: !settings.falseColor })}
                />
                <RailToggle
                  label="Z"
                  title={`Zebras ${settings.zebraLevel}% (Z)`}
                  active={settings.zebras}
                  onClick={() => updateSettings({ zebras: !settings.zebras })}
                />
                <RailToggle
                  label="PK"
                  title="Focus Peaking (P)"
                  active={settings.peaking}
                  accent="green"
                  onClick={() => updateSettings({ peaking: !settings.peaking })}
                />
                <RailToggle
                  label="WFM"
                  title="Histogram / Waveform / Off (H)"
                  active={settings.scopeMode !== 'OFF'}
                  onClick={cycleScope}
                />
                <RailToggle
                  label="LVL"
                  title="Electronic Horizon Level"
                  active={settings.horizonLevel}
                  onClick={() => updateSettings({ horizonLevel: !settings.horizonLevel })}
                />
                <RailToggle
                  label="CMP"
                  title="Compare Open Gate 4:3 vs Cropped 16:9"
                  active={settings.showCropCompare}
                  accent="amber"
                  onClick={() =>
                    updateSettings({ showCropCompare: !settings.showCropCompare })
                  }
                />
              </div>

              <div className="flex flex-col items-center gap-1">
                <button
                  type="button"
                  title="Cycle aspect guide (G)"
                  onClick={cycleGuide}
                  className="flex h-10 w-10 flex-col items-center justify-center border border-white/10 text-[#9a9aa4] hover:border-white/26 hover:text-white transition-colors"
                >
                  <Columns2 className="h-3.5 w-3.5" />
                  <span className="mt-0.5 font-mono text-[8px]">
                    {settings.guideRatio === 'NONE' ? 'OFF' : settings.guideRatio}
                  </span>
                </button>
                <button
                  type="button"
                  title="Cycle composition grid"
                  onClick={() => {
                    const order = ['NONE', 'THIRDS', 'GOLDEN', 'CROSSHAIR', 'DIAGONAL'] as const;
                    const next =
                      order[(order.indexOf(settings.gridOverlay) + 1) % order.length];
                    updateSettings({ gridOverlay: next });
                  }}
                  className="flex h-9 w-10 items-center justify-center border border-white/10 text-[#9a9aa4] hover:border-white/26 hover:text-white transition-colors"
                >
                  <Grid3X3 className="h-3.5 w-3.5" />
                </button>
              </div>
            </aside>

            {/* Center Unobstructed Open Gate Viewfinder */}
            <main className="relative flex flex-1 min-w-0 min-h-0 items-center justify-center p-2 lg:p-3 bg-[#050507]">
              <Viewfinder
                settings={settings}
                activePreset={activePreset}
                activeScene={activeScene}
                videoRef={videoRef}
                liveReady={liveReady}
                liveError={liveError}
                mirrorFront={mirrorFront}
                detectedLenses={detectedLenses}
                selectedDeviceId={selectedDeviceId}
                presetLenses={LENS_OPTIONS}
                onSelectDetectedLens={handleSelectDetectedLens}
                onSelectPresetLens={(id) => updateSettings({ lensId: id })}
                recording={recording}
                recordElapsed={recordElapsed}
                shutterPulse={shutterPulse}
                sampleCanvasRef={sampleCanvasRef}
                onCycleScope={cycleScope}
                onEnableLive={() => void startLiveStream()}
                onFocusTap={() => {
                  if (settings.afManual) showToast('MF focus point updated');
                }}
                audioLevels={audioLevels}
                tiltDeg={tiltDeg}
              />

              {toast && (
                <div className="pointer-events-none absolute top-4 left-1/2 -translate-x-1/2 z-40 border border-white/16 bg-[#0d0d10]/92 px-3 py-1 font-mono text-[10px] tracking-[0.06em] text-[#f2f2f3]">
                  {toast}
                </div>
              )}
            </main>

            {/* Right Ergonomic Thumb Column */}
            <aside className="flex w-[96px] shrink-0 flex-col items-center justify-between border-l border-white/10 bg-[#0d0d10] py-3 px-2">
              {/* Lens Focal Selector */}
              <div className="flex flex-col w-full gap-1">
                {LENS_OPTIONS.map((lens) => {
                  const active = settings.lensId === lens.id;
                  return (
                    <button
                      key={lens.id}
                      type="button"
                      onClick={() => updateSettings({ lensId: lens.id })}
                      className={`flex items-center justify-between h-8 px-2 border font-mono text-[10px] tabular-nums transition-colors ${
                        active
                          ? 'border-[#e5a93c] bg-[#e5a93c]/12 text-[#f2f2f3]'
                          : 'border-white/8 text-[#8a8a94] hover:border-white/24 hover:text-white'
                      }`}
                    >
                      <span>{lens.label}</span>
                      <span className="text-[9px] text-[#64646e]">{lens.focalMm}</span>
                    </button>
                  );
                })}
              </div>

              {/* Shutter / Record Trigger + AE/AF Lock */}
              <div className="flex flex-col items-center gap-3">
                <button
                  type="button"
                  onClick={handleShutterAction}
                  aria-label={isVideoMode ? (recording ? 'Stop recording' : 'Start recording') : 'Capture frame'}
                  className="flex h-[68px] w-[68px] items-center justify-center rounded-full border-[3px] border-[#f5f5f7]/90 p-1.5 transition-transform duration-150 reframe-ease active:scale-92"
                >
                  <span
                    className={`h-full w-full transition-all duration-180 reframe-ease ${
                      isVideoMode
                        ? recording
                          ? 'bg-[#ff3b30] rounded-[7px] scale-[0.52]'
                          : 'bg-[#ff3b30] rounded-full scale-100'
                        : 'bg-[#f5f5f7] rounded-full scale-100'
                    }`}
                  />
                </button>

                <button
                  type="button"
                  onClick={() => updateSettings({ aeLocked: !settings.aeLocked })}
                  className={`flex items-center justify-center gap-1 w-full h-7 border font-mono text-[9px] transition-colors ${
                    settings.aeLocked
                      ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/12'
                      : 'border-white/10 text-[#8a8a94] hover:text-white'
                  }`}
                >
                  {settings.aeLocked ? (
                    <Lock className="h-2.5 w-2.5" />
                  ) : (
                    <Unlock className="h-2.5 w-2.5" />
                  )}
                  <span>AE/AF</span>
                </button>
              </div>

              {/* Mode Stack + Gallery Thumb */}
              <div className="flex w-full flex-col items-center gap-2">
                <div className="flex w-full flex-col gap-0.5">
                  {MODES.map((m) => {
                    const active = settings.mode === m;
                    return (
                      <button
                        key={m}
                        type="button"
                        onClick={() => {
                          if (recording) return;
                          updateSettings({
                            mode: m,
                            lutId:
                              m === 'MCRAW'
                                ? 'raw-linear'
                                : m === 'RAW'
                                  ? 'natural-rec709'
                                  : settings.lutId,
                          });
                        }}
                        className={`h-7 w-full font-mono text-[10px] tracking-[0.06em] border transition-colors ${
                          active
                            ? 'border-[#e5a93c]/70 bg-[#e5a93c]/12 text-[#f2f2f3]'
                            : 'border-transparent text-[#787882] hover:text-white'
                        }`}
                      >
                        {m}
                      </button>
                    );
                  })}
                </div>

                <button
                  type="button"
                  onClick={() => setSheetOpen('gallery')}
                  aria-label="Open Film Roll"
                  className="relative h-12 w-full border border-white/16 bg-[#141418] overflow-hidden hover:border-[#e5a93c] transition-colors flex items-center justify-center"
                >
                  {latestThumb ? (
                    <img
                      src={latestThumb}
                      alt="Latest capture"
                      className="h-full w-full object-cover"
                    />
                  ) : (
                    <Camera className="h-4 w-4 text-[#64646e]" />
                  )}
                  {gallery.length > 0 && (
                    <span className="absolute right-1 bottom-0.5 bg-black/75 px-1 font-mono text-[8px] tabular-nums text-white">
                      {gallery.length}
                    </span>
                  )}
                </button>
              </div>
            </aside>
          </div>

          {/* Expandable Precision Dial Strip */}
          {activeDial && (
            <DialStrip
              activeDial={activeDial}
              settings={settings}
              onUpdate={updateSettings}
              onClose={() => setActiveDial(null)}
            />
          )}

          {/* Bottom Exposure Readout Bar */}
          <footer className="flex h-12 shrink-0 items-center justify-between gap-2 border-t border-white/10 bg-[#0d0d10] px-3 overflow-x-auto no-scrollbar">
            <div className="flex items-center gap-1">
              <ReadoutButton
                label={isVideoMode && settings.shutterDisplay === 'angle' ? 'ANGLE' : 'SHUT'}
                value={formatShutter(settings)}
                active={activeDial === 'SHUTTER'}
                manual={!settings.shutterAuto}
                onClick={() => toggleDial('SHUTTER')}
              />
              <ReadoutButton
                label="ISO"
                value={settings.isoAuto ? 'AUTO' : String(settings.iso)}
                active={activeDial === 'ISO'}
                manual={!settings.isoAuto}
                onClick={() => toggleDial('ISO')}
              />
              <ReadoutButton
                label="EV"
                value={settings.ev > 0 ? `+${settings.ev.toFixed(1)}` : settings.ev.toFixed(1)}
                active={activeDial === 'EV'}
                manual={settings.ev !== 0}
                onClick={() => toggleDial('EV')}
              />
              <ReadoutButton
                label="WB"
                value={settings.wbAuto ? 'AWB' : `${settings.kelvin}K`}
                active={activeDial === 'WB'}
                manual={!settings.wbAuto}
                onClick={() => toggleDial('WB')}
              />
              <ReadoutButton
                label="FOCUS"
                value={settings.afManual ? getFocusLabel(settings.focusDistance) : 'AF-C'}
                active={activeDial === 'FOCUS'}
                manual={settings.afManual}
                onClick={() => toggleDial('FOCUS')}
              />
            </div>

            <div className="flex items-center gap-3 shrink-0">
              <button
                type="button"
                onClick={cycleLut}
                className="flex items-center gap-1.5 px-2.5 py-1.5 border border-white/12 font-mono text-[10px] text-[#d4d4dc] hover:border-[#e5a93c] transition-colors whitespace-nowrap"
              >
                <span className="text-[#787882]">LUT</span>
                <span className="text-[#e5a93c]">{activeLut.shortName}</span>
              </button>

              <div className="hidden lg:flex items-center gap-2 font-mono text-[10px] tabular-nums text-[#8a8a94] whitespace-nowrap">
                {recording ? (
                  <span className="text-[#dc3b3b]">{formatTimecode(recordElapsed, settings.fps)}</span>
                ) : (
                  <>
                    <span>{bitrateMbps} Mb/s</span>
                    <span className="text-white/25">·</span>
                    <span>{activeLens.sensorName}</span>
                  </>
                )}
              </div>
            </div>
          </footer>
        </div>
      ) : (
        /* ---------- PORTRAIT HANDHELD (Mereframe Thumb-Balanced Ergonomics) ---------- */
        <div className="flex flex-1 min-h-0 flex-col items-center bg-[#050507]">
          <div className="flex h-full w-full max-w-[480px] flex-col border-x border-white/8 bg-[#08080a]">
            {/* Compact Source Strip (for mobile users) */}
            <div className="flex sm:hidden items-center gap-1 px-2 py-1 border-b border-white/8 bg-[#0d0d10] overflow-x-auto no-scrollbar">
              <button
                type="button"
                onClick={() => updateSettings({ useLiveCamera: true })}
                className={`px-2 py-0.5 font-mono text-[9px] border ${
                  settings.useLiveCamera
                    ? 'border-[#e5a93c] text-[#e5a93c]'
                    : 'border-white/10 text-[#9a9aa4]'
                }`}
              >
                LIVE
              </button>
              {SAMPLE_SCENES.map((scene) => (
                <button
                  key={scene.id}
                  type="button"
                  onClick={() =>
                    updateSettings({
                      useLiveCamera: false,
                      sampleSceneId: scene.id,
                      kelvin: scene.defaultKelvin,
                    })
                  }
                  className={`px-2 py-0.5 font-mono text-[9px] border ${
                    !settings.useLiveCamera && settings.sampleSceneId === scene.id
                      ? 'border-white/35 text-white bg-white/10'
                      : 'border-white/8 text-[#8a8a94]'
                  }`}
                >
                  {scene.shortName}
                </button>
              ))}
            </div>

            {/* Unobstructed Viewfinder */}
            <main className="relative flex flex-1 min-h-0 items-center justify-center p-2 bg-[#050507]">
              <Viewfinder
                settings={settings}
                activePreset={activePreset}
                activeScene={activeScene}
                videoRef={videoRef}
                liveReady={liveReady}
                liveError={liveError}
                mirrorFront={mirrorFront}
                detectedLenses={detectedLenses}
                selectedDeviceId={selectedDeviceId}
                presetLenses={LENS_OPTIONS}
                onSelectDetectedLens={handleSelectDetectedLens}
                onSelectPresetLens={(id) => updateSettings({ lensId: id })}
                recording={recording}
                recordElapsed={recordElapsed}
                shutterPulse={shutterPulse}
                compact
                sampleCanvasRef={sampleCanvasRef}
                onCycleScope={cycleScope}
                onEnableLive={() => void startLiveStream()}
                onFocusTap={() => {
                  if (settings.afManual) showToast('MF focus point updated');
                }}
                audioLevels={audioLevels}
                tiltDeg={tiltDeg}
              />
              {toast && (
                <div className="pointer-events-none absolute top-3 left-1/2 -translate-x-1/2 z-40 border border-white/16 bg-[#0d0d10]/92 px-2.5 py-1 font-mono text-[10px] text-[#f2f2f3]">
                  {toast}
                </div>
              )}
            </main>

            {/* Quick Assist Rail */}
            <div className="grid grid-cols-6 border-t border-white/10 bg-[#0d0d10]">
              {(
                [
                  {
                    label: 'FC',
                    active: settings.falseColor,
                    onClick: () => updateSettings({ falseColor: !settings.falseColor }),
                  },
                  {
                    label: 'ZEB',
                    active: settings.zebras,
                    onClick: () => updateSettings({ zebras: !settings.zebras }),
                  },
                  {
                    label: 'PK',
                    active: settings.peaking,
                    onClick: () => updateSettings({ peaking: !settings.peaking }),
                  },
                  {
                    label: 'CMP',
                    active: settings.showCropCompare,
                    onClick: () =>
                      updateSettings({ showCropCompare: !settings.showCropCompare }),
                  },
                  {
                    label: activeLut.shortName,
                    active: settings.lutId !== 'natural-rec709',
                    onClick: cycleLut,
                  },
                  {
                    label: settings.guideRatio === 'NONE' ? 'OFF' : settings.guideRatio,
                    active: settings.guideRatio !== 'NONE',
                    onClick: cycleGuide,
                  },
                ] as const
              ).map((item) => (
                <button
                  key={item.label}
                  type="button"
                  onClick={item.onClick}
                  className={`h-9 font-mono text-[10px] border-r last:border-r-0 border-white/8 transition-colors ${
                    item.active ? 'text-[#e5a93c] bg-[#e5a93c]/10' : 'text-[#9a9aa4]'
                  }`}
                >
                  {item.label}
                </button>
              ))}
            </div>

            {/* Expandable Dial Strip */}
            {activeDial && (
              <DialStrip
                activeDial={activeDial}
                settings={settings}
                onUpdate={updateSettings}
                onClose={() => setActiveDial(null)}
              />
            )}

            {/* Manual Readout Ribbon (Thumb Zone) */}
            <div className="grid grid-cols-5 border-t border-white/10 bg-[#101014]">
              {(
                [
                  {
                    id: 'SHUTTER' as DialParameter,
                    label: 'SHUT',
                    val: formatShutter(settings),
                    manual: !settings.shutterAuto,
                  },
                  {
                    id: 'ISO' as DialParameter,
                    label: 'ISO',
                    val: settings.isoAuto ? 'AUTO' : String(settings.iso),
                    manual: !settings.isoAuto,
                  },
                  {
                    id: 'EV' as DialParameter,
                    label: 'EV',
                    val: settings.ev > 0 ? `+${settings.ev.toFixed(1)}` : settings.ev.toFixed(1),
                    manual: settings.ev !== 0,
                  },
                  {
                    id: 'WB' as DialParameter,
                    label: 'WB',
                    val: settings.wbAuto ? 'AWB' : `${settings.kelvin}K`,
                    manual: !settings.wbAuto,
                  },
                  {
                    id: 'FOCUS' as DialParameter,
                    label: 'MF',
                    val: settings.afManual ? getFocusLabel(settings.focusDistance) : 'AF',
                    manual: settings.afManual,
                  },
                ]
              ).map((cell) => (
                <button
                  key={cell.id}
                  type="button"
                  onClick={() => toggleDial(cell.id)}
                  className={`flex flex-col items-center justify-center py-2 border-r last:border-r-0 border-white/8 transition-colors ${
                    activeDial === cell.id ? 'bg-[#e5a93c]/16' : 'hover:bg-white/5'
                  }`}
                >
                  <span className="font-mono text-[8px] tracking-[0.06em] text-[#787882]">
                    {cell.label}
                  </span>
                  <span
                    className={`font-mono text-[11px] tabular-nums ${
                      cell.manual ? 'text-[#e5a93c]' : 'text-[#f2f2f3]'
                    }`}
                  >
                    {cell.val}
                  </span>
                </button>
              ))}
            </div>

            {/* Bottom Lens + Mode + Shutter Deck */}
            <div className="flex flex-col gap-2.5 border-t border-white/10 bg-[#0d0d10] px-4 py-3 pb-4">
              {/* Lens + Mode Row */}
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-1">
                  {LENS_OPTIONS.map((lens) => (
                    <button
                      key={lens.id}
                      type="button"
                      onClick={() => updateSettings({ lensId: lens.id })}
                      className={`h-7 min-w-[38px] px-1.5 font-mono text-[10px] border transition-colors ${
                        settings.lensId === lens.id
                          ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/10'
                          : 'border-white/10 text-[#8a8a94]'
                      }`}
                    >
                      {lens.label}
                    </button>
                  ))}
                </div>

                <div className="flex items-center gap-1">
                  {MODES.map((m) => (
                    <button
                      key={m}
                      type="button"
                      onClick={() => !recording && updateSettings({ mode: m })}
                      className={`px-1.5 py-1 font-mono text-[9px] tracking-[0.04em] transition-colors ${
                        settings.mode === m ? 'text-[#e5a93c] font-semibold' : 'text-[#787882]'
                      }`}
                    >
                      {m}
                    </button>
                  ))}
                </div>
              </div>

              {/* Primary Thumb Action Row */}
              <div className="flex items-center justify-between">
                <button
                  type="button"
                  onClick={() => setSheetOpen('gallery')}
                  aria-label="Open Film Roll"
                  className="relative h-12 w-12 border border-white/16 bg-[#141418] overflow-hidden flex items-center justify-center"
                >
                  {latestThumb ? (
                    <img
                      src={latestThumb}
                      alt="Latest capture"
                      className="h-full w-full object-cover"
                    />
                  ) : (
                    <Camera className="h-4 w-4 text-[#64646e]" />
                  )}
                </button>

                <button
                  type="button"
                  onClick={handleShutterAction}
                  aria-label={isVideoMode ? (recording ? 'Stop recording' : 'Start recording') : 'Capture frame'}
                  className="flex h-[68px] w-[68px] items-center justify-center rounded-full border-[3px] border-[#f5f5f7]/90 p-1.5 transition-transform duration-150 reframe-ease active:scale-92"
                >
                  <span
                    className={`h-full w-full transition-all duration-180 reframe-ease ${
                      isVideoMode
                        ? recording
                          ? 'bg-[#ff3b30] rounded-[7px] scale-[0.52]'
                          : 'bg-[#ff3b30] rounded-full scale-100'
                        : 'bg-[#f5f5f7] rounded-full scale-100'
                    }`}
                  />
                </button>

                <button
                  type="button"
                  onClick={() => updateSettings({ aeLocked: !settings.aeLocked })}
                  className={`flex h-12 w-12 flex-col items-center justify-center border transition-colors ${
                    settings.aeLocked
                      ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/12'
                      : 'border-white/14 text-[#9a9aa4]'
                  }`}
                >
                  {settings.aeLocked ? (
                    <Lock className="h-3.5 w-3.5" />
                  ) : (
                    <Focus className="h-3.5 w-3.5" />
                  )}
                  <span className="mt-0.5 font-mono text-[8px]">LOCK</span>
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Drawers / Sheets */}
      {sheetOpen === 'format' && (
        <OpenGateSheet
          settings={settings}
          onUpdate={updateSettings}
          onClose={() => setSheetOpen('none')}
        />
      )}

      {sheetOpen === 'gallery' && (
        <GalleryDrawer
          items={gallery}
          onDelete={(id) => setGallery((prev) => prev.filter((i) => i.id !== id))}
          onClearAll={() => setGallery([])}
          onClose={() => setSheetOpen('none')}
        />
      )}

      {sheetOpen === 'android' && (
        <AndroidSourceSheet onClose={() => setSheetOpen('none')} />
      )}
    </div>
  );
}

function RailToggle({
  label,
  title,
  active,
  accent = 'default',
  onClick,
}: {
  label: string;
  title: string;
  active: boolean;
  accent?: 'default' | 'amber' | 'green';
  onClick: () => void;
}) {
  const activeStyle =
    accent === 'amber'
      ? 'border-[#e5a93c] bg-[#e5a93c]/14 text-[#e5a93c]'
      : accent === 'green'
        ? 'border-[#3be87a] bg-[#3be87a]/12 text-[#3be87a]'
        : 'border-white/45 bg-white/12 text-[#f2f2f3]';

  return (
    <button
      type="button"
      title={title}
      onClick={onClick}
      className={`flex h-9 w-10 items-center justify-center border font-mono text-[10px] tracking-[0.04em] transition-colors ${
        active
          ? activeStyle
          : 'border-transparent text-[#8a8a94] hover:border-white/18 hover:text-white'
      }`}
    >
      {label}
    </button>
  );
}

function ReadoutButton({
  label,
  value,
  active,
  manual,
  onClick,
}: {
  label: string;
  value: string;
  active: boolean;
  manual: boolean;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className={`flex flex-col items-start justify-center min-w-[68px] h-9 px-2.5 border transition-colors whitespace-nowrap ${
        active
          ? 'border-[#e5a93c] bg-[#e5a93c]/14'
          : 'border-white/8 hover:border-white/24'
      }`}
    >
      <span className="font-mono text-[8px] tracking-[0.06em] text-[#787882] leading-none">
        {label}
      </span>
      <span
        className={`mt-0.5 font-mono text-[11px] tabular-nums leading-none ${
          manual ? 'text-[#e5a93c]' : 'text-[#f2f2f3]'
        }`}
      >
        {value}
      </span>
    </button>
  );
}
