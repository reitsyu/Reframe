import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Camera,
  ChevronDown,
  ChevronUp,
  Code2,
  Columns2,
  Grid3X3,
  Lock,
  Monitor,
  RefreshCw,
  Smartphone,
  Sparkles,
  Zap,
} from 'lucide-react';
import {
  CameraSettings,
  CaptureMode,
  CapturedItem,
  DetectedWebLens,
  DeviceCapabilities,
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
  VIDEO_PROFILES,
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

const ALL_MODES: CaptureMode[] = ['RAW', 'PHOTO', 'VIDEO'];

const FULL_CAPS: DeviceCapabilities = {
  torch: true,
  iso: true,
  shutter: true,
  ev: true,
  whiteBalance: true,
  manualFocus: true,
  zoom: true,
};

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
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [activeDial, setActiveDial] = useState<DialParameter | null>(null);
  const [sheetOpen, setSheetOpen] = useState<'none' | 'format' | 'gallery' | 'android'>('none');
  const [recording, setRecording] = useState(false);
  const [recordElapsed, setRecordElapsed] = useState(0);
  const [shutterPulse, setShutterPulse] = useState(0);
  const [liveReady, setLiveReady] = useState(false);
  const [liveError, setLiveError] = useState<string | null>(null);
  const [torchOn, setTorchOn] = useState(false);
  const [detectedLenses, setDetectedLenses] = useState<DetectedWebLens[]>([]);
  const [selectedDeviceId, setSelectedDeviceId] = useState<string | null>(null);
  const [liveCaps, setLiveCaps] = useState<DeviceCapabilities>(FULL_CAPS);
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

  // When using Live Camera, check real hardware capabilities; in Sample mode show all tools
  const caps: DeviceCapabilities = settings.useLiveCamera && liveReady ? liveCaps : FULL_CAPS;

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
  const activeVideoProfile = useMemo(
    () => VIDEO_PROFILES.find((p) => p.id === settings.videoProfile) ?? VIDEO_PROFILES[2],
    [settings.videoProfile],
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
    toastTimerRef.current = window.setTimeout(() => setToast(null), 1600);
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

  useEffect(() => {
    try {
      const toStore = { ...settings, useLiveCamera: false };
      localStorage.setItem(STORAGE_KEY_SETTINGS, JSON.stringify(toStore));
    } catch {
      // ignore
    }
  }, [settings]);

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY_GALLERY, JSON.stringify(gallery.slice(0, 18)));
    } catch {
      // ignore
    }
  }, [gallery]);

  useEffect(() => {
    const onResize = () => setViewportPortrait(window.innerHeight > window.innerWidth);
    window.addEventListener('resize', onResize);
    return () => window.removeEventListener('resize', onResize);
  }, []);

  useEffect(() => {
    const onOrientation = (e: DeviceOrientationEvent) => {
      if (typeof e.gamma === 'number') {
        setTiltDeg(Math.max(-18, Math.min(18, e.gamma)));
      }
    };
    window.addEventListener('deviceorientation', onOrientation);
    return () => window.removeEventListener('deviceorientation', onOrientation);
  }, []);

  const stopLiveStream = useCallback(() => {
    if (streamRef.current) {
      streamRef.current.getTracks().forEach((t) => t.stop());
      streamRef.current = null;
    }
    setLiveReady(false);
    setLiveError(null);
    setTorchOn(false);
  }, []);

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
          shortLabel = '0.5';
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
      // ignore
    }
  }, []);

  const startLiveStream = useCallback(
    async (explicitDeviceId?: string) => {
      stopLiveStream();
      if (!navigator.mediaDevices?.getUserMedia) {
        setLiveError('Camera capture is not supported in this browser.');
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
          audio: settings.mode === 'VIDEO',
        });
        streamRef.current = stream;
        if (videoRef.current) {
          videoRef.current.srcObject = stream;
          await videoRef.current.play().catch(() => undefined);
        }

        const track = stream.getVideoTracks()[0];
        if (track) {
          const trackDeviceId = track.getSettings?.().deviceId;
          if (trackDeviceId) setSelectedDeviceId(trackDeviceId);

          // Probe real hardware capabilities of this camera track
          const rawCaps = (
            typeof track.getCapabilities === 'function' ? track.getCapabilities() : {}
          ) as Record<string, unknown>;
          setLiveCaps({
            torch: Boolean(rawCaps.torch),
            iso: Boolean(rawCaps.iso),
            shutter: Boolean(rawCaps.exposureTime),
            ev: Boolean(rawCaps.exposureCompensation),
            whiteBalance:
              Boolean(rawCaps.colorTemperature) ||
              Array.isArray(rawCaps.whiteBalanceMode),
            manualFocus:
              Boolean(rawCaps.focusDistance) || Array.isArray(rawCaps.focusMode),
            zoom: Boolean(rawCaps.zoom),
          });
        }

        setLiveReady(true);
        setLiveError(null);
        await refreshDetectedLenses();
        showToast(explicitDeviceId ? 'Lens switched' : 'Live camera');
      } catch (err) {
        const msg =
          err instanceof Error ? err.message : 'Camera permission was denied.';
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

  const handleToggleTorch = async () => {
    if (!caps.torch || !streamRef.current) return;
    const track = streamRef.current.getVideoTracks()[0];
    if (!track) return;
    try {
      const next = !torchOn;
      await track.applyConstraints({
        advanced: [{ torch: next } as MediaTrackConstraintSet],
      });
      setTorchOn(next);
    } catch {
      showToast('Flash not supported');
    }
  };

  // Real audio meter when live mic is present
  useEffect(() => {
    if (!settings.audioMeter || settings.mode !== 'VIDEO') return;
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
        // ignore
      }
      return () => {
        cancelAnimationFrame(rafId);
        void ctx?.close();
      };
    }

    const id = window.setInterval(() => {
      const base = recording ? 44 : 14;
      setAudioLevels([
        base + Math.floor(Math.random() * (recording ? 28 : 8)),
        base - 2 + Math.floor(Math.random() * (recording ? 24 : 7)),
      ]);
    }, 240);
    return () => window.clearInterval(id);
  }, [settings.audioMeter, settings.mode, settings.useLiveCamera, liveReady, recording]);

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

    const img = document.querySelector<HTMLImageElement>(`img[src="${activeScene.src}"]`);
    if (img && img.naturalWidth > 0) {
      drawFrom(img, img.naturalWidth, img.naturalHeight);
      return out.toDataURL('image/jpeg', 0.9);
    }
    return null;
  }, [activePreset.isOpenGate, activePreset.width, activeScene.src, liveReady, settings]);

  const handleShutterAction = useCallback(() => {
    const isVideo = settings.mode === 'VIDEO';

    if (!isVideo) {
      setShutterPulse((p) => p + 1);
      const dataUrl = captureFrameCanvas();
      if (!dataUrl) return;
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
      showToast(`Saved ${activePreset.shortLabel}`);
      return;
    }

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
        showToast(`Saved clip · ${estMb} MB`);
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

  const cycleGuide = useCallback(() => {
    const idx = GUIDE_RATIOS.findIndex((g) => g.id === settings.guideRatio);
    const next = GUIDE_RATIOS[(idx + 1) % GUIDE_RATIOS.length];
    updateSettings({ guideRatio: next.id, showCropCompare: false });
    showToast(next.id === 'NONE' ? 'Guides off' : `Guide ${next.label}`);
  }, [settings.guideRatio, showToast, updateSettings]);

  const cycleLut = useCallback(() => {
    const idx = LUT_PROFILES.findIndex((l) => l.id === settings.lutId);
    const next = LUT_PROFILES[(idx + 1) % LUT_PROFILES.length];
    updateSettings({ lutId: next.id });
    showToast(next.name);
  }, [settings.lutId, showToast, updateSettings]);

  const cycleVideoProfile = useCallback(() => {
    const idx = VIDEO_PROFILES.findIndex((p) => p.id === settings.videoProfile);
    const next = VIDEO_PROFILES[(idx + 1) % VIDEO_PROFILES.length];
    updateSettings({ videoProfile: next.id });
    showToast(next.label);
  }, [settings.videoProfile, showToast, updateSettings]);

  const cycleScope = useCallback(() => {
    const order: ScopeMode[] = ['HISTO', 'WAVEFORM', 'OFF'];
    const next = order[(order.indexOf(settings.scopeMode) + 1) % order.length];
    updateSettings({ scopeMode: next });
  }, [settings.scopeMode, updateSettings]);

  const handleFlipOrCycleSource = () => {
    if (settings.useLiveCamera && detectedLenses.length > 1) {
      const idx = detectedLenses.findIndex((l) => l.deviceId === selectedDeviceId);
      const next = detectedLenses[(idx + 1) % detectedLenses.length];
      setSelectedDeviceId(next.deviceId);
      void startLiveStream(next.deviceId);
      return;
    }
    const idx = SAMPLE_SCENES.findIndex((s) => s.id === settings.sampleSceneId);
    const next = SAMPLE_SCENES[(idx + 1) % SAMPLE_SCENES.length];
    updateSettings({
      useLiveCamera: false,
      sampleSceneId: next.id,
      kelvin: next.defaultKelvin,
    });
    showToast(next.name);
  };

  const handleSelectDetectedLens = (lens: DetectedWebLens) => {
    setSelectedDeviceId(lens.deviceId);
    if (settings.useLiveCamera) {
      void startLiveStream(lens.deviceId);
    }
  };

  const toggleDial = (dial: DialParameter, supported: boolean) => {
    if (!supported) return;
    setActiveDial((prev) => (prev === dial ? null : dial));
  };

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (sheetOpen !== 'none') {
        if (e.key === 'Escape') setSheetOpen('none');
        return;
      }
      if (e.key === ' ') {
        e.preventDefault();
        handleShutterAction();
      } else if (e.key === 'g' || e.key === 'G') cycleGuide();
      else if (e.key === 'h' || e.key === 'H') cycleScope();
      else if (e.key === 'f' || e.key === 'F') updateSettings({ falseColor: !settings.falseColor });
      else if (e.key === 'z' || e.key === 'Z') updateSettings({ zebras: !settings.zebras });
      else if (e.key === 'p' || e.key === 'P') updateSettings({ peaking: !settings.peaking });
      else if (e.key === 'l' || e.key === 'L') updateSettings({ aeLocked: !settings.aeLocked });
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

  const isVideoMode = settings.mode === 'VIDEO';
  const latestThumb = gallery[0]?.dataUrl ?? null;
  const activeWebLens = detectedLenses.find((l) => l.deviceId === selectedDeviceId) ?? null;
  const mirrorFront = Boolean(settings.useLiveCamera && activeWebLens?.isFront);

  // Iconic iOS top bar control element (clean, borderless)
  const TopBar = (
    <header className="relative z-30 flex h-12 shrink-0 items-center justify-between bg-black px-4">
      {/* Left: Flash + Live/Sample toggle */}
      <div className="flex items-center gap-3">
        <button
          type="button"
          disabled={!caps.torch && settings.useLiveCamera}
          title={
            !caps.torch && settings.useLiveCamera
              ? 'Flash not supported on this lens'
              : 'Toggle flash'
          }
          onClick={() => void handleToggleTorch()}
          className={`flex h-8 w-8 items-center justify-center rounded-full transition-opacity ${
            !caps.torch && settings.useLiveCamera
              ? 'opacity-25 cursor-not-allowed text-white'
              : torchOn
                ? 'bg-[#ffd60a] text-black'
                : 'text-white/90 hover:bg-white/10'
          }`}
        >
          <Zap className="h-4 w-4" strokeWidth={2} />
        </button>

        <button
          type="button"
          onClick={() => updateSettings({ useLiveCamera: !settings.useLiveCamera })}
          className={`text-[11px] font-medium tracking-[0.02em] transition-colors ${
            settings.useLiveCamera ? 'text-[#ffd60a]' : 'text-white/75 hover:text-white'
          }`}
        >
          {settings.useLiveCamera ? 'LIVE' : 'DEMO'}
        </button>

        <button
          type="button"
          title={settings.animationsEnabled ? 'Animations on (tap for static)' : 'Animations off'}
          onClick={() => updateSettings({ animationsEnabled: !settings.animationsEnabled })}
          className={`flex h-7 w-7 items-center justify-center rounded-full transition-colors ${
            settings.animationsEnabled
              ? 'text-white/85 hover:bg-white/10'
              : 'text-white/30 hover:text-white/60'
          }`}
        >
          <Sparkles className="h-3.5 w-3.5" />
        </button>
      </div>

      {/* Center: Iconic iOS Camera Chevron Toggle */}
      <button
        type="button"
        aria-label={drawerOpen ? 'Hide camera controls' : 'Show camera controls'}
        onClick={() => {
          setDrawerOpen((o) => {
            if (o) setActiveDial(null);
            return !o;
          });
        }}
        className="flex h-7 w-7 items-center justify-center rounded-full bg-white/14 text-white transition-transform duration-150 reframe-ease hover:bg-white/22 active:scale-92"
      >
        {drawerOpen ? <ChevronDown className="h-4 w-4" /> : <ChevronUp className="h-4 w-4" />}
      </button>

      {/* Right: Plain iOS Open Gate resolution text + orientation + Camera2 code */}
      <div className="flex items-center gap-3">
        <button
          type="button"
          onClick={() => setSheetOpen('format')}
          className="text-[12px] font-medium tracking-[0.02em] text-white/95 hover:text-[#ffd60a] transition-colors whitespace-nowrap"
        >
          {recording ? (
            <span className="font-mono text-[#ff3b30] tabular-nums">
              {formatTimecode(recordElapsed, settings.fps).slice(3, 8)}
            </span>
          ) : (
            <span>
              {activePreset.shortLabel}
              {isVideoMode ? ` · ${settings.fps} · ${activeVideoProfile.shortLabel}` : ''}
            </span>
          )}
        </button>

        <button
          type="button"
          title="Toggle portrait / landscape layout"
          onClick={() =>
            updateSettings({
              orientation: effectivePortrait ? 'landscape' : 'portrait',
            })
          }
          className="hidden sm:flex h-7 w-7 items-center justify-center rounded-full text-white/65 hover:text-white hover:bg-white/10 transition-colors"
        >
          {effectivePortrait ? (
            <Monitor className="h-3.5 w-3.5" />
          ) : (
            <Smartphone className="h-3.5 w-3.5" />
          )}
        </button>

        <button
          type="button"
          title="Android Camera2 Kotlin source"
          onClick={() => setSheetOpen('android')}
          className="flex h-7 w-7 items-center justify-center rounded-full text-white/65 hover:text-[#ffd60a] hover:bg-white/10 transition-colors"
        >
          <Code2 className="h-3.5 w-3.5" />
        </button>
      </div>
    </header>
  );

  // Stacked 5-column Pro parameter bar (EV | S/ANG | ISO | WB | AF/MF)
  const ProBar = (
    <div className="grid grid-cols-5 bg-[#0a0a0c] border-t border-white/8 px-2 py-2">
      {[
        {
          dial: 'EV' as DialParameter,
          label: 'EV',
          value: settings.ev === 0 ? '0.0' : `${settings.ev > 0 ? '+' : ''}${settings.ev.toFixed(1)}`,
          supported: caps.ev,
          active: activeDial === 'EV' || settings.ev !== 0,
        },
        {
          dial: 'SHUTTER' as DialParameter,
          label: settings.mode === 'VIDEO' ? 'ANG' : 'S',
          value: formatShutter(settings),
          supported: caps.shutter,
          active: activeDial === 'SHUTTER' || !settings.shutterAuto,
        },
        {
          dial: 'ISO' as DialParameter,
          label: 'ISO',
          value: settings.isoAuto ? 'AUTO' : String(settings.iso),
          supported: caps.iso,
          active: activeDial === 'ISO' || !settings.isoAuto,
        },
        {
          dial: 'WB' as DialParameter,
          label: 'WB',
          value: settings.wbAuto ? 'AWB' : `${settings.kelvin}K`,
          supported: caps.whiteBalance,
          active: activeDial === 'WB' || !settings.wbAuto,
        },
        {
          dial: 'FOCUS' as DialParameter,
          label: settings.afManual ? 'MF' : 'AF',
          value: settings.afManual ? getFocusLabel(settings.focusDistance) : 'AF',
          supported: caps.manualFocus,
          active: activeDial === 'FOCUS' || settings.afManual,
        },
      ].map((slot) => {
        const selected = activeDial === slot.dial;
        return (
          <button
            key={slot.dial}
            type="button"
            disabled={!slot.supported}
            onClick={() => toggleDial(slot.dial, slot.supported)}
            className={`flex flex-col items-center justify-center rounded-[8px] py-1.5 transition-colors ${
              !slot.supported
                ? 'opacity-28 cursor-not-allowed'
                : selected
                  ? 'bg-[#ffd60a]/14'
                  : 'hover:bg-white/[0.06]'
            }`}
          >
            <span
              className={`font-mono text-[11px] tabular-nums ${
                slot.active && slot.supported ? 'text-[#ffd60a] font-semibold' : 'text-white font-medium'
              }`}
            >
              {slot.supported ? slot.value : '—'}
            </span>
            <span
              className={`mt-0.5 text-[9px] tracking-[0.06em] font-medium ${
                selected && slot.supported ? 'text-[#ffd60a]' : 'text-white/50'
              }`}
            >
              {slot.label}
            </span>
          </button>
        );
      })}
    </div>
  );

  // Secondary tools drawer (collapsed behind top chevron)
  const QuickDrawer = drawerOpen && (
    <div className="animate-dial-reveal flex items-center gap-4 overflow-x-auto no-scrollbar bg-black/92 px-4 py-3 border-t border-white/8">
      <DrawerIcon
        label="PRO"
        value={activeVideoProfile.shortLabel}
        supported
        active={settings.videoProfile !== 'standard'}
        onClick={cycleVideoProfile}
      >
        <span className="font-mono text-[8px] font-semibold">{activeVideoProfile.shortLabel}</span>
      </DrawerIcon>

      <DrawerIcon
        label="LUT"
        value={activeLut.shortName}
        supported
        active={settings.lutId !== 'natural-rec709'}
        onClick={cycleLut}
      >
        <span className="font-mono text-[9px] font-semibold">{activeLut.shortName}</span>
      </DrawerIcon>

      <DrawerIcon
        label="GUIDE"
        value={settings.guideRatio === 'NONE' ? 'OFF' : settings.guideRatio}
        supported
        active={settings.guideRatio !== 'NONE'}
        onClick={cycleGuide}
      >
        <Columns2 className="h-4 w-4" />
      </DrawerIcon>

      <DrawerIcon
        label="GRID"
        value={settings.gridOverlay === 'NONE' ? 'OFF' : settings.gridOverlay.slice(0, 3)}
        supported
        active={settings.gridOverlay !== 'NONE'}
        onClick={() => {
          const order = ['NONE', 'THIRDS', 'GOLDEN', 'CROSSHAIR', 'DIAGONAL'] as const;
          updateSettings({
            gridOverlay: order[(order.indexOf(settings.gridOverlay) + 1) % order.length],
          });
        }}
      >
        <Grid3X3 className="h-4 w-4" />
      </DrawerIcon>

      <DrawerIcon
        label="CMP"
        value={settings.showCropCompare ? '4:3' : 'OFF'}
        supported
        active={settings.showCropCompare}
        onClick={() => updateSettings({ showCropCompare: !settings.showCropCompare })}
      >
        <span className="font-mono text-[8px] font-semibold">OG</span>
      </DrawerIcon>

      <DrawerIcon
        label="FC"
        value={settings.falseColor ? 'ON' : 'OFF'}
        supported
        active={settings.falseColor}
        onClick={() => updateSettings({ falseColor: !settings.falseColor })}
      >
        <span className="font-mono text-[9px] font-semibold">FC</span>
      </DrawerIcon>

      <DrawerIcon
        label="ZEBRA"
        value={settings.zebras ? `${settings.zebraLevel}` : 'OFF'}
        supported
        active={settings.zebras}
        onClick={() => updateSettings({ zebras: !settings.zebras })}
      >
        <span className="font-mono text-[9px] font-semibold">Z</span>
      </DrawerIcon>

      <DrawerIcon
        label="PEAK"
        value={settings.peaking ? 'ON' : 'OFF'}
        supported
        active={settings.peaking}
        onClick={() => updateSettings({ peaking: !settings.peaking })}
      >
        <span className="font-mono text-[9px] font-semibold">PK</span>
      </DrawerIcon>

      <DrawerIcon
        label="SCOPE"
        value={settings.scopeMode}
        supported
        active={settings.scopeMode !== 'OFF'}
        onClick={cycleScope}
      >
        <span className="font-mono text-[8px] font-semibold">
          {settings.scopeMode === 'OFF' ? 'OFF' : settings.scopeMode.slice(0, 3)}
        </span>
      </DrawerIcon>

      <DrawerIcon
        label="LOCK"
        value={settings.aeLocked ? 'ON' : 'OFF'}
        supported
        active={settings.aeLocked}
        onClick={() => updateSettings({ aeLocked: !settings.aeLocked })}
      >
        <Lock className="h-3.5 w-3.5" />
      </DrawerIcon>
    </div>
  );

  // Mereframe / HyperOS pill Mode Carousel
  const ModeCarousel = (
    <div className="flex items-center justify-center gap-2 rounded-full bg-[#141418] p-1">
      {ALL_MODES.map((m) => {
        const active = settings.mode === m;
        return (
          <button
            key={m}
            type="button"
            onClick={() => {
              if (recording) return;
              updateSettings({ mode: m });
            }}
            className={`rounded-full px-3.5 py-1 text-[11px] tracking-[0.06em] whitespace-nowrap transition-colors duration-150 reframe-ease ${
              active
                ? 'bg-[var(--accent-soft)] font-semibold text-[var(--accent)]'
                : 'font-medium text-white/60 hover:text-white/90'
            }`}
          >
            {m}
          </button>
        );
      })}
    </div>
  );

  // Iconic iOS Shutter + Thumb + Flip button group
  const ShutterButton = (
    <button
      type="button"
      onClick={handleShutterAction}
      aria-label={isVideoMode ? (recording ? 'Stop recording' : 'Start recording') : 'Capture frame'}
      className="flex h-[74px] w-[74px] items-center justify-center rounded-full border-[3.5px] border-white p-[5px] transition-transform duration-150 reframe-ease active:scale-92"
    >
      <span
        className={`h-full w-full transition-all duration-180 reframe-ease ${
          isVideoMode
            ? recording
              ? 'bg-[#ff3b30] rounded-[8px] scale-[0.50]'
              : 'bg-[#ff3b30] rounded-full scale-100'
            : 'bg-white rounded-full scale-100'
        }`}
      />
    </button>
  );

  const ThumbButton = (
    <button
      type="button"
      onClick={() => setSheetOpen('gallery')}
      aria-label="Open Film Roll"
      className="relative h-12 w-12 rounded-[10px] overflow-hidden bg-[#1c1c1e] border border-white/15 flex items-center justify-center transition-transform active:scale-94"
    >
      {latestThumb ? (
        <img src={latestThumb} alt="Latest capture" className="h-full w-full object-cover" />
      ) : (
        <Camera className="h-5 w-5 text-white/45" />
      )}
    </button>
  );

  const FlipButton = (
    <button
      type="button"
      title={settings.useLiveCamera ? 'Switch detected camera lens' : 'Next sample scene'}
      onClick={handleFlipOrCycleSource}
      className="flex h-12 w-12 items-center justify-center rounded-full bg-white/14 text-white transition-transform duration-150 reframe-ease hover:bg-white/22 active:scale-92"
    >
      <RefreshCw className="h-5 w-5" />
    </button>
  );

  return (
    <div
      data-motion={settings.animationsEnabled ? 'on' : 'off'}
      data-accent={settings.accentTheme}
      className="flex h-full w-full flex-col overflow-hidden bg-black text-white"
    >
      {TopBar}

      {!effectivePortrait ? (
        /* ---------- LANDSCAPE iOS CAMERA LAYOUT ---------- */
        <div className="flex flex-1 min-h-0 flex-row">
          {/* Unobstructed Viewfinder */}
          <div className="flex flex-1 min-w-0 flex-col">
            <main className="relative flex flex-1 min-h-0 items-center justify-center bg-black px-2 py-1">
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
                  if (settings.aeLocked) {
                    updateSettings({ aeLocked: false });
                    showToast('AE/AF unlocked');
                  } else if (settings.afManual) {
                    showToast('MF focus set');
                  }
                }}
                onFocusLock={() => {
                  updateSettings({ aeLocked: true });
                  showToast('AE/AF locked');
                }}
                onUnlockFocus={() => {
                  updateSettings({ aeLocked: false });
                  showToast('AE/AF unlocked');
                }}
                audioLevels={audioLevels}
                tiltDeg={tiltDeg}
              />

              {toast && (
                <div className="pointer-events-none absolute top-3 left-1/2 -translate-x-1/2 z-40 rounded-full bg-black/70 backdrop-blur-md px-3.5 py-1 text-[11px] font-medium text-[#ffd60a]">
                  {toast}
                </div>
              )}
            </main>

            {activeDial && (
              <DialStrip
                activeDial={activeDial}
                settings={settings}
                onUpdate={updateSettings}
                onClose={() => setActiveDial(null)}
              />
            )}
            {ProBar}
            {QuickDrawer}
          </div>

          {/* Right Vertical iOS Landscape Deck: Mode + Flip / Shutter / Thumb */}
          <aside className="flex w-[124px] shrink-0 flex-col items-center justify-between bg-black py-6 px-3">
            {FlipButton}

            <div className="flex flex-col items-center gap-6">
              {ShutterButton}
              <div className="flex flex-col items-center gap-2.5">
                {ALL_MODES.map((m) => {
                  const active = settings.mode === m;
                  return (
                    <button
                      key={m}
                      type="button"
                      onClick={() => {
                        if (recording) return;
                        updateSettings({ mode: m });
                      }}
                      className={`text-[11px] tracking-[0.06em] transition-colors ${
                        active ? 'font-semibold text-[#ffd60a]' : 'text-white/55 hover:text-white'
                      }`}
                    >
                      {m}
                    </button>
                  );
                })}
              </div>
            </div>

            {ThumbButton}
          </aside>
        </div>
      ) : (
        /* ---------- PORTRAIT HANDHELD iOS CAMERA LAYOUT ---------- */
        <div className="flex flex-1 min-h-0 flex-col items-center bg-black">
          <div className="flex h-full w-full max-w-[460px] flex-col bg-black">
            <main className="relative flex flex-1 min-h-0 items-center justify-center bg-black">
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
                  if (settings.aeLocked) {
                    updateSettings({ aeLocked: false });
                    showToast('AE/AF unlocked');
                  } else if (settings.afManual) {
                    showToast('MF focus set');
                  }
                }}
                onFocusLock={() => {
                  updateSettings({ aeLocked: true });
                  showToast('AE/AF locked');
                }}
                onUnlockFocus={() => {
                  updateSettings({ aeLocked: false });
                  showToast('AE/AF unlocked');
                }}
                audioLevels={audioLevels}
                tiltDeg={tiltDeg}
              />

              {toast && (
                <div className="pointer-events-none absolute top-3 left-1/2 -translate-x-1/2 z-40 rounded-full bg-black/70 backdrop-blur-md px-3.5 py-1 text-[11px] font-medium text-[#ffd60a]">
                  {toast}
                </div>
              )}
            </main>

            {activeDial && (
              <DialStrip
                activeDial={activeDial}
                settings={settings}
                onUpdate={updateSettings}
                onClose={() => setActiveDial(null)}
              />
            )}
            {ProBar}
            {QuickDrawer}

            {/* Iconic Bottom iOS Camera Deck */}
            <footer className="flex flex-col items-center gap-5 bg-black px-7 pt-4 pb-7">
              {ModeCarousel}
              <div className="flex w-full items-center justify-between">
                {ThumbButton}
                {ShutterButton}
                {FlipButton}
              </div>
            </footer>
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

function DrawerIcon({
  label,
  value,
  supported,
  active,
  onClick,
  children,
}: {
  label: string;
  value: string;
  supported: boolean;
  active: boolean;
  onClick: () => void;
  children: React.ReactNode;
}) {
  return (
    <button
      type="button"
      disabled={!supported}
      title={!supported ? `${label} not supported on active lens` : `${label}: ${value}`}
      onClick={onClick}
      className={`flex shrink-0 flex-col items-center gap-1 transition-opacity ${
        !supported ? 'opacity-25 cursor-not-allowed' : ''
      }`}
    >
      <div
        className={`flex h-9 w-9 items-center justify-center rounded-full transition-colors duration-150 ${
          active && supported
            ? 'bg-[#ffd60a] text-black'
            : 'bg-white/14 text-white hover:bg-white/22'
        }`}
      >
        {children}
      </div>
      <span
        className={`text-[9px] font-medium tracking-[0.02em] whitespace-nowrap ${
          active && supported ? 'text-[#ffd60a]' : 'text-white/60'
        }`}
      >
        {supported ? value : 'N/A'}
      </span>
    </button>
  );
}
