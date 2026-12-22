import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { CameraSettings, DetectedWebLens, LensOption, OpenGatePreset, SampleScene } from '../types/camera';
import { GUIDE_RATIOS } from '../data/presets';
import {
  buildOpticalFilter,
  getWbColorCast,
  renderAssistOverlay,
} from '../utils/imagePipeline';
import { ScopesOverlay } from './ScopesOverlay';

interface ViewfinderProps {
  settings: CameraSettings;
  activePreset: OpenGatePreset;
  activeScene: SampleScene;
  videoRef: React.RefObject<HTMLVideoElement | null>;
  liveReady: boolean;
  liveError: string | null;
  mirrorFront: boolean;
  detectedLenses: DetectedWebLens[];
  selectedDeviceId: string | null;
  presetLenses: LensOption[];
  onSelectDetectedLens: (lens: DetectedWebLens) => void;
  onSelectPresetLens: (lensId: string) => void;
  recording: boolean;
  recordElapsed: number;
  shutterPulse: number;
  compact?: boolean;
  sampleCanvasRef: React.MutableRefObject<HTMLCanvasElement | null>;
  onCycleScope: () => void;
  onEnableLive: () => void;
  onFocusTap: (normX: number, normY: number) => void;
  onFocusLock?: (normX: number, normY: number) => void;
  onUnlockFocus?: () => void;
  audioLevels: number[];
  tiltDeg: number;
}

export function Viewfinder({
  settings,
  activePreset,
  activeScene,
  videoRef,
  liveReady,
  liveError,
  mirrorFront,
  detectedLenses,
  selectedDeviceId,
  presetLenses,
  onSelectDetectedLens,
  onSelectPresetLens,
  recording,
  recordElapsed,
  shutterPulse,
  compact = false,
  sampleCanvasRef,
  onCycleScope,
  onEnableLive,
  onFocusTap,
  onFocusLock,
  onUnlockFocus,
  audioLevels,
  tiltDeg,
}: ViewfinderProps) {
  const frameRef = useRef<HTMLDivElement | null>(null);
  const imgRef = useRef<HTMLImageElement | null>(null);
  const assistCanvasRef = useRef<HTMLCanvasElement | null>(null);
  const [scopeRev, setScopeRev] = useState(0);
  const [reticle, setReticle] = useState<{ x: number; y: number; active: boolean; locked: boolean } | null>(null);
  const [imageBroken, setImageBroken] = useState(false);
  const [customZoom, setCustomZoom] = useState<number>(1.0);
  const [showZoomSlider, setShowZoomSlider] = useState(false);
  const zoomDragRef = useRef<{ startX: number; startZoom: number; moved: boolean } | null>(null);
  const longPressTimerRef = useRef<number | null>(null);
  const longPressOriginRef = useRef<{ x: number; y: number; fired: boolean } | null>(null);

  const MIN_ZOOM = 0.5;
  const MAX_ZOOM = 5.0;
  const clampZoom = (z: number) => Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, Math.round(z * 100) / 100));

  const filterCss = useMemo(() => buildOpticalFilter(settings), [settings]);
  const wbCast = useMemo(() => getWbColorCast(settings), [settings]);

  // Sensor crop factor zoom representation
  const zoomScale = useMemo(() => {
    const lensZoom =
      settings.lensId === 'uw'
        ? 0.92
        : settings.lensId === 'prime35'
          ? 1.45
          : settings.lensId === 'tele'
            ? 2.2
            : 1.0;
    return Math.max(0.92, lensZoom * customZoom);
  }, [settings.lensId, customZoom]);

  const isWideUw = settings.lensId === 'uw';

  // Sample current viewfinder media into offscreen canvas for scopes & overlays
  const refreshAnalysis = useCallback(() => {
    const sampleCanvas = sampleCanvasRef.current;
    const assistCanvas = assistCanvasRef.current;
    if (!sampleCanvas) return;

    const sw = 180;
    const sh = 135;
    if (sampleCanvas.width !== sw || sampleCanvas.height !== sh) {
      sampleCanvas.width = sw;
      sampleCanvas.height = sh;
    }

    const sCtx = sampleCanvas.getContext('2d', { willReadFrequently: true });
    if (!sCtx) return;

    sCtx.save();
    sCtx.filter = filterCss;

    const sourceEl =
      settings.useLiveCamera && liveReady && videoRef.current
        ? videoRef.current
        : imgRef.current;

    if (sourceEl) {
      const natW =
        sourceEl instanceof HTMLVideoElement
          ? sourceEl.videoWidth
          : sourceEl.naturalWidth;
      const natH =
        sourceEl instanceof HTMLVideoElement
          ? sourceEl.videoHeight
          : sourceEl.naturalHeight;

      if (natW > 0 && natH > 0) {
        const targetAspect = activePreset.isOpenGate ? 4 / 3 : 16 / 9;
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

        // Apply digital crop zoom
        const zW = sWidth / zoomScale;
        const zH = sHeight / zoomScale;
        sx += (sWidth - zW) / 2;
        sy += (sHeight - zH) / 2;

        sCtx.drawImage(sourceEl, sx, sy, zW, zH, 0, 0, sw, sh);
        sCtx.restore();

        if (assistCanvas) {
          renderAssistOverlay(sampleCanvas, assistCanvas, {
            falseColor: settings.falseColor,
            zebras: settings.zebras,
            zebraLevel: settings.zebraLevel,
            peaking: settings.peaking,
          });
        }
        setScopeRev((r) => (r + 1) % 100000);
        return;
      }
    }
    sCtx.restore();
  }, [
    activePreset.isOpenGate,
    filterCss,
    liveReady,
    sampleCanvasRef,
    settings.falseColor,
    settings.peaking,
    settings.useLiveCamera,
    settings.zebraLevel,
    settings.zebras,
    videoRef,
    zoomScale,
  ]);

  // Run analysis on static scene changes / exposure tweaks
  useEffect(() => {
    const id = requestAnimationFrame(() => refreshAnalysis());
    return () => cancelAnimationFrame(id);
  }, [refreshAnalysis, activeScene.src, settings.lutId, settings.iso, settings.ev, settings.kelvin, settings.tint]);

  // Continuous loop while live camera stream is active
  useEffect(() => {
    if (!settings.useLiveCamera || !liveReady) return;
    let rafId = 0;
    let last = 0;
    const tick = (now: number) => {
      if (now - last > 120) {
        last = now;
        refreshAnalysis();
      }
      rafId = requestAnimationFrame(tick);
    };
    rafId = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(rafId);
  }, [settings.useLiveCamera, liveReady, refreshAnalysis]);

  const cancelLongPress = () => {
    if (longPressTimerRef.current !== null) {
      window.clearTimeout(longPressTimerRef.current);
      longPressTimerRef.current = null;
    }
  };

  useEffect(() => () => cancelLongPress(), []);

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!frameRef.current || e.button !== 0) return;
    const rect = frameRef.current.getBoundingClientRect();
    const nx = Math.max(0.06, Math.min(0.94, (e.clientX - rect.left) / rect.width));
    const ny = Math.max(0.06, Math.min(0.94, (e.clientY - rect.top) / rect.height));
    longPressOriginRef.current = { x: e.clientX, y: e.clientY, fired: false };
    cancelLongPress();
    longPressTimerRef.current = window.setTimeout(() => {
      if (longPressOriginRef.current) longPressOriginRef.current.fired = true;
      setReticle({ x: nx, y: ny, active: true, locked: true });
      onFocusLock?.(nx, ny);
    }, 480);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const origin = longPressOriginRef.current;
    if (!origin) return;
    if (Math.hypot(e.clientX - origin.x, e.clientY - origin.y) > 12) {
      cancelLongPress();
    }
  };

  const handleTap = (e: React.MouseEvent<HTMLDivElement>) => {
    cancelLongPress();
    if (longPressOriginRef.current?.fired) {
      longPressOriginRef.current.fired = false;
      return;
    }
    if (!frameRef.current) return;
    const rect = frameRef.current.getBoundingClientRect();
    const nx = Math.max(0.06, Math.min(0.94, (e.clientX - rect.left) / rect.width));
    const ny = Math.max(0.06, Math.min(0.94, (e.clientY - rect.top) / rect.height));
    setReticle({ x: nx, y: ny, active: true, locked: false });
    onFocusTap(nx, ny);
    window.setTimeout(() => {
      setReticle((curr) => (curr && !curr.locked ? { ...curr, active: false } : curr));
    }, 1100);
  };

  // Compute framing guide rectangle inset percentages relative to sensor gate
  const sensorAspect = activePreset.isOpenGate ? 4 / 3 : 16 / 9;
  const effectiveSensorAspect = sensorAspect * settings.desqueeze;
  const guideMeta = GUIDE_RATIOS.find((g) => g.id === settings.guideRatio);
  const guideBox = useMemo(() => {
    if (!guideMeta?.ratio) return null;
    const target = guideMeta.ratio;
    if (target > effectiveSensorAspect) {
      const hPct = (effectiveSensorAspect / target) * 100;
      const vPad = (100 - hPct) / 2;
      return { top: vPad, bottom: vPad, left: 0, right: 0 };
    }
    const wPct = (target / effectiveSensorAspect) * 100;
    const hPad = (100 - wPct) / 2;
    return { top: 0, bottom: 0, left: hPad, right: hPad };
  }, [guideMeta, effectiveSensorAspect]);

  // 16:9 crop comparison mask (shows exact 25% vertical sensor height gained by Open Gate!)
  const crop169InsetPct = useMemo(() => {
    if (!activePreset.isOpenGate) return 0;
    const hPct = ((4 / 3) / (16 / 9)) * 100; // 75%
    return (100 - hPct) / 2; // 12.5% top and bottom
  }, [activePreset.isOpenGate]);

  const anamorphicScaleX = settings.desqueeze > 1 ? Math.min(1.36, 1 + (settings.desqueeze - 1) * 0.36) : 1;

  return (
    <div className="relative flex h-full w-full items-center justify-center overflow-hidden bg-[#050507] select-none">
      {/* Main sensor gate container */}
      <div
        ref={frameRef}
        onClick={handleTap}
        onPointerDown={handlePointerDown}
        onPointerMove={handlePointerMove}
        onPointerUp={cancelLongPress}
        onPointerLeave={cancelLongPress}
        onContextMenu={(e) => e.preventDefault()}
        style={{
          aspectRatio: activePreset.isOpenGate ? '4 / 3' : '16 / 9',
          maxHeight: '100%',
          maxWidth: '100%',
        }}
        className={`relative w-full h-auto max-h-full overflow-hidden bg-black transition-[box-shadow] duration-150 ${
          recording ? 'ring-1 ring-[#ff3b30]/80' : ''
        } cursor-crosshair`}
      >
        {/* Optical Sensor Image or Live Video Stream */}
        <div
          style={{
            transform: `scale(${zoomScale}) scaleX(${mirrorFront ? -anamorphicScaleX : anamorphicScaleX})`,
            filter: filterCss,
          }}
          className="absolute inset-0 transition-transform duration-250 reframe-ease"
        >
          {settings.useLiveCamera ? (
            <video
              ref={videoRef}
              autoPlay
              playsInline
              muted
              className={`h-full w-full object-cover ${isWideUw ? 'scale-95' : ''}`}
            />
          ) : imageBroken ? (
            <div className="flex h-full w-full flex-col items-center justify-center bg-[#101015] text-[#9a9aa4]">
              <span className="font-mono text-xs tracking-wider">SENSOR PREVIEW</span>
              <span className="mt-1 text-[11px] text-[#64646e]">{activeScene.name}</span>
            </div>
          ) : (
            <img
              ref={imgRef}
              src={activeScene.src}
              alt={`${activeScene.name} open gate sensor preview`}
              referrerPolicy="no-referrer"
              onLoad={() => {
                setImageBroken(false);
                refreshAnalysis();
              }}
              onError={() => setImageBroken(true)}
              className={`h-full w-full object-cover ${isWideUw ? 'brightness-[0.98]' : ''}`}
            />
          )}
        </div>

        {/* White balance optical tint overlay */}
        {wbCast !== 'transparent' && (
          <div
            style={{ backgroundColor: wbCast }}
            className="pointer-events-none absolute inset-0 mix-blend-color"
          />
        )}

        {/* Real pixel-computed False Color / Zebra / Sobel Focus Peaking layer */}
        <canvas
          ref={assistCanvasRef}
          className={`pointer-events-none absolute inset-0 h-full w-full object-cover transition-opacity duration-150 ${
            settings.falseColor || settings.zebras || settings.peaking ? 'opacity-100' : 'opacity-0'
          }`}
        />

        {/* Open Gate vs 16:9 Crop Height Comparison Overlay */}
        {settings.showCropCompare && activePreset.isOpenGate && (
          <div className="pointer-events-none absolute inset-0 z-10">
            <div
              style={{ height: `${crop169InsetPct}%` }}
              className="absolute inset-x-0 top-0 border-b border-dashed border-[#e5a93c]/85 bg-[#e5a93c]/14 flex items-center justify-between px-3"
            >
              <span className="font-mono text-[9px] tracking-[0.06em] text-[#e5a93c]">
                +12.5% TOP HEADROOM
              </span>
              <span className="font-mono text-[9px] tracking-[0.06em] text-[#e5a93c]">
                4:3 OPEN GATE
              </span>
            </div>
            <div
              style={{ height: `${crop169InsetPct}%` }}
              className="absolute inset-x-0 bottom-0 border-t border-dashed border-[#e5a93c]/85 bg-[#e5a93c]/14 flex items-center justify-between px-3"
            >
              <span className="font-mono text-[9px] tracking-[0.06em] text-[#e5a93c]">
                +12.5% LOWER FOREGROUND
              </span>
              <span className="font-mono text-[9px] tracking-[0.06em] text-[#e5a93c]">
                16:9 LOSES 25% HEIGHT
              </span>
            </div>
          </div>
        )}

        {/* Framing Guide Mask Overlay */}
        {guideBox && !settings.showCropCompare && (
          <div className="pointer-events-none absolute inset-0 z-10">
            {guideBox.top > 0 && (
              <>
                <div
                  style={{
                    height: `${guideBox.top}%`,
                    backgroundColor: `rgba(6, 6, 8, ${settings.guideOpacity})`,
                  }}
                  className="absolute inset-x-0 top-0 border-b border-white/45"
                />
                <div
                  style={{
                    height: `${guideBox.bottom}%`,
                    backgroundColor: `rgba(6, 6, 8, ${settings.guideOpacity})`,
                  }}
                  className="absolute inset-x-0 bottom-0 border-t border-white/45"
                />
              </>
            )}
            {guideBox.left > 0 && (
              <>
                <div
                  style={{
                    width: `${guideBox.left}%`,
                    backgroundColor: `rgba(6, 6, 8, ${settings.guideOpacity})`,
                  }}
                  className="absolute inset-y-0 left-0 border-r border-white/45"
                />
                <div
                  style={{
                    width: `${guideBox.right}%`,
                    backgroundColor: `rgba(6, 6, 8, ${settings.guideOpacity})`,
                  }}
                  className="absolute inset-y-0 right-0 border-l border-white/45"
                />
              </>
            )}
            {/* Subtle corner tick readout for active guide */}
            <div
              style={{
                top: `${Math.max(1.5, guideBox.top + 1.5)}%`,
                left: `${Math.max(1.5, guideBox.left + 1.5)}%`,
              }}
              className="absolute font-mono text-[9px] tracking-[0.08em] text-white/65"
            >
              {settings.guideRatio}
              {settings.desqueeze > 1 ? ` · ${settings.desqueeze}×` : ''}
            </div>
          </div>
        )}

        {/* Composition Grid Overlay */}
        {settings.gridOverlay !== 'NONE' && (
          <svg
            viewBox="0 0 100 100"
            preserveAspectRatio="none"
            className="pointer-events-none absolute inset-0 z-10 h-full w-full"
          >
            {settings.gridOverlay === 'THIRDS' && (
              <g stroke="rgba(255,255,255,0.2)" strokeWidth="0.28">
                <line x1="33.33" y1="0" x2="33.33" y2="100" />
                <line x1="66.66" y1="0" x2="66.66" y2="100" />
                <line x1="0" y1="33.33" x2="100" y2="33.33" />
                <line x1="0" y1="66.66" x2="100" y2="66.66" />
              </g>
            )}
            {settings.gridOverlay === 'GOLDEN' && (
              <g stroke="rgba(229,169,60,0.28)" strokeWidth="0.26">
                <line x1="38.2" y1="0" x2="38.2" y2="100" />
                <line x1="61.8" y1="0" x2="61.8" y2="100" />
                <line x1="0" y1="38.2" x2="100" y2="38.2" />
                <line x1="0" y1="61.8" x2="100" y2="61.8" />
              </g>
            )}
            {settings.gridOverlay === 'DIAGONAL' && (
              <g stroke="rgba(255,255,255,0.18)" strokeWidth="0.24">
                <line x1="0" y1="0" x2="100" y2="100" />
                <line x1="100" y1="0" x2="0" y2="100" />
              </g>
            )}
            {settings.gridOverlay === 'CROSSHAIR' && (
              <g stroke="rgba(255,255,255,0.45)" strokeWidth="0.32">
                <line x1="47.5" y1="50" x2="52.5" y2="50" />
                <line x1="50" y1="46.5" x2="50" y2="53.5" />
              </g>
            )}
          </svg>
        )}

        {/* Electronic Horizon Level */}
        {settings.horizonLevel && (
          <div className="pointer-events-none absolute left-1/2 top-1/2 z-10 -translate-x-1/2 -translate-y-1/2 flex items-center gap-1.5">
            <div className="h-px w-7 bg-white/35" />
            <div
              style={{ transform: `rotate(${tiltDeg}deg)` }}
              className={`h-[1.5px] w-16 transition-transform duration-100 ${
                Math.abs(tiltDeg) < 0.8 ? 'bg-[#3be87a]/85' : 'bg-white/60'
              }`}
            />
            <div className="h-px w-7 bg-white/35" />
          </div>
        )}

        {/* Persistent iOS-style AE/AF Lock Top Banner */}
        {settings.aeLocked && (
          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              setReticle((curr) => (curr ? { ...curr, locked: false, active: false } : null));
              onUnlockFocus?.();
            }}
            className="absolute top-2.5 left-1/2 -translate-x-1/2 z-30 rounded-[7px] bg-[#ffd60a] px-2.5 py-0.5 font-mono text-[10px] font-bold tracking-[0.06em] text-black shadow-sm"
          >
            AE/AF LOCK · TAP TO UNLOCK
          </button>
        )}

        {/* Tap-to-Focus / Long-Press AE/AF Lock Apple-inspired Reticle */}
        {reticle && (
          <div
            style={{
              left: `${reticle.x * 100}%`,
              top: `${reticle.y * 100}%`,
            }}
            className={`pointer-events-none absolute z-20 animate-focus-lock transition-opacity duration-200 ${
              reticle.active || settings.aeLocked ? 'opacity-100' : 'opacity-45'
            }`}
          >
            <div
              className={`relative h-14 w-14 border ${
                settings.aeLocked || reticle.locked
                  ? 'border-2 border-[#ffd60a] ring-1 ring-inset ring-[#ffd60a]/50'
                  : 'border-[#ffd60a]'
              }`}
            >
              <span className="absolute left-1/2 top-0 h-1.5 w-px -translate-x-1/2 bg-[#ffd60a]" />
              <span className="absolute left-1/2 bottom-0 h-1.5 w-px -translate-x-1/2 bg-[#ffd60a]" />
              <span className="absolute top-1/2 left-0 w-1.5 h-px -translate-y-1/2 bg-[#ffd60a]" />
              <span className="absolute top-1/2 right-0 w-1.5 h-px -translate-y-1/2 bg-[#ffd60a]" />
              <span className="absolute -top-4 left-0 font-mono text-[9px] tracking-[0.06em] text-[#ffd60a] bg-black/65 px-1 whitespace-nowrap">
                {settings.aeLocked || reticle.locked ? 'AE/AF LOCK' : settings.afManual ? 'MF' : 'AF'}
              </span>
            </div>
          </div>
        )}

        {/* Top-left subtle viewfinder readout (active false color/peaking legend + gate) */}
        <div className="pointer-events-none absolute left-2.5 top-2.5 z-20 flex items-center gap-2 font-mono text-[10px] tracking-[0.04em] text-white/90 drop-shadow-[0_1px_2px_rgba(0,0,0,0.9)]">
          <span>{activePreset.shortLabel}</span>
          <span className="text-white/40">·</span>
          <span>
            {activePreset.width}×{activePreset.height}
          </span>
          {activePreset.downscaledFrom4K && (
            <>
              <span className="text-white/40">·</span>
              <span className="text-[#e5a93c]">DOWNSCALED</span>
            </>
          )}
          {settings.falseColor && (
            <>
              <span className="text-white/40">·</span>
              <span className="text-[#e5a93c]">FC</span>
            </>
          )}
          {settings.zebras && (
            <>
              <span className="text-white/40">·</span>
              <span>Z{settings.zebraLevel}</span>
            </>
          )}
          {settings.peaking && (
            <>
              <span className="text-white/40">·</span>
              <span className="text-[#3be87a]">PK</span>
            </>
          )}
        </div>

        {/* Top-right live recording indicator or Live Audio VU Bars */}
        <div className="pointer-events-none absolute right-2.5 top-2.5 z-20 flex items-center gap-3">
          {recording && (
            <div className="flex items-center gap-1.5 bg-[#08080a]/80 px-2 py-0.5 border border-[#dc3b3b]/60 font-mono text-[10px] tabular-nums text-[#f2f2f3]">
              <span className="h-1.5 w-1.5 rounded-full bg-[#dc3b3b]" />
              <span>
                REC {Math.floor(recordElapsed / 60)}:
                {String(Math.floor(recordElapsed % 60)).padStart(2, '0')}
              </span>
            </div>
          )}

          {settings.audioMeter && settings.mode === 'VIDEO' && (
            <div className="flex flex-col gap-[2px] bg-[#08080a]/65 px-1.5 py-1 border border-white/10">
              {audioLevels.slice(0, 2).map((lvl, ch) => (
                <div key={ch} className="flex items-center gap-1">
                  <span className="font-mono text-[7px] text-white/50">{ch === 0 ? 'L' : 'R'}</span>
                  <div className="h-[3px] w-12 bg-white/12 overflow-hidden">
                    <div
                      style={{ width: `${Math.min(100, lvl)}%` }}
                      className={`h-full transition-all duration-100 ${
                        lvl > 86 ? 'bg-[#dc3b3b]' : lvl > 68 ? 'bg-[#e5a93c]' : 'bg-[#3be87a]'
                      }`}
                    />
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>

        {/* Live Camera fallback notice if camera permission denied */}
        {settings.useLiveCamera && liveError && (
          <div className="absolute inset-0 z-30 flex items-center justify-center bg-[#08080a]/90 p-6 text-center">
            <div className="max-w-xs border border-white/15 bg-[#111114] p-5">
              <p className="text-sm font-medium text-[#f2f2f3]">Live camera unavailable</p>
              <p className="mt-1.5 text-xs text-[#9a9aa4] leading-relaxed">{liveError}</p>
              <button
                type="button"
                onClick={onEnableLive}
                className="mt-4 w-full bg-[#e5a93c] py-2 text-xs font-semibold text-[#08080a] hover:bg-[#f0b94f] transition-colors"
              >
                Retry camera access
              </button>
            </div>
          </div>
        )}

        {/* Floating Apple-style Multi-Lens Zoom Switcher + Drag/Tap Curved Arc Zoom Dial */}
        <div
          onClick={(e) => e.stopPropagation()}
          className="absolute bottom-2.5 left-1/2 z-20 -translate-x-1/2 flex flex-col items-center gap-1.5"
        >
          {showZoomSlider && (
            <div
              onPointerDown={(e) => {
                e.currentTarget.setPointerCapture(e.pointerId);
                zoomDragRef.current = { startX: e.clientX, startZoom: customZoom, moved: false };
              }}
              onPointerMove={(e) => {
                if (!zoomDragRef.current) return;
                const dx = e.clientX - zoomDragRef.current.startX;
                const logCurr = Math.log(Math.max(MIN_ZOOM, zoomDragRef.current.startZoom));
                const logMin = Math.log(MIN_ZOOM);
                const logMax = Math.log(MAX_ZOOM);
                const nextLog = Math.max(logMin, Math.min(logMax, logCurr - (dx / 240) * (logMax - logMin)));
                setCustomZoom(clampZoom(Math.exp(nextLog)));
                zoomDragRef.current.moved = true;
              }}
              onPointerUp={() => {
                zoomDragRef.current = null;
              }}
              className="animate-dial-reveal relative h-[106px] w-[264px] cursor-ew-resize touch-none select-none overflow-hidden"
            >
              <svg viewBox="0 0 264 106" className="h-full w-full">
                <defs>
                  <linearGradient id="arcDomeFill" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0%" stopColor="rgba(16,16,18,0.68)" />
                    <stop offset="100%" stopColor="rgba(6,6,8,0.88)" />
                  </linearGradient>
                </defs>
                {/* Smoked glass semicircle dome */}
                <circle
                  cx="132"
                  cy="158"
                  r="146"
                  fill="url(#arcDomeFill)"
                  stroke="rgba(255,255,255,0.22)"
                  strokeWidth="1"
                />
                {/* Logarithmic rotating ticks */}
                {Array.from({ length: 45 }).map((_, i) => {
                  const tNorm = i / 44;
                  const logMin = Math.log(MIN_ZOOM);
                  const logMax = Math.log(MAX_ZOOM);
                  const currNorm = (Math.log(Math.max(MIN_ZOOM, customZoom)) - logMin) / (logMax - logMin);
                  const angleDeg = -90 + (tNorm - currNorm) * 124;
                  if (angleDeg < -160 || angleDeg > -20) return null;
                  const rad = (angleDeg * Math.PI) / 180;
                  const major = i % 4 === 0;
                  const innerR = 146 - (major ? 22 : 12);
                  const outerR = 143;
                  const alpha = Math.max(0.16, 1 - Math.abs(angleDeg + 90) / 72);
                  return (
                    <line
                      key={i}
                      x1={132 + Math.cos(rad) * innerR}
                      y1={158 + Math.sin(rad) * innerR}
                      x2={132 + Math.cos(rad) * outerR}
                      y2={158 + Math.sin(rad) * outerR}
                      stroke={major ? `rgba(255,255,255,${(0.9 * alpha).toFixed(2)})` : `rgba(255,255,255,${(0.42 * alpha).toFixed(2)})`}
                      strokeWidth={major ? 1.8 : 1.0}
                      strokeLinecap="round"
                    />
                  );
                })}
                {/* Fixed yellow top needle */}
                <line
                  x1="132"
                  y1="10"
                  x2="132"
                  y2="38"
                  stroke="#ffd60a"
                  strokeWidth="2.6"
                  strokeLinecap="round"
                />
              </svg>
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  setShowZoomSlider(false);
                }}
                className="absolute bottom-2 left-1/2 -translate-x-1/2 font-mono text-[15px] font-semibold tabular-nums text-white hover:text-[#ffd60a] transition-colors"
              >
                {customZoom.toFixed(1)}×
              </button>
            </div>
          )}

          <div
            onPointerDown={(e) => {
              zoomDragRef.current = { startX: e.clientX, startZoom: customZoom, moved: false };
            }}
            onPointerMove={(e) => {
              if (!zoomDragRef.current || e.buttons !== 1) return;
              const dx = e.clientX - zoomDragRef.current.startX;
              if (Math.abs(dx) > 6) {
                zoomDragRef.current.moved = true;
                setShowZoomSlider(true);
                const next = clampZoom(zoomDragRef.current.startZoom + (dx / 150) * 2.2);
                setCustomZoom(next);
              }
            }}
            onPointerUp={() => {
              zoomDragRef.current = null;
            }}
            className="flex items-center gap-0.5 rounded-full bg-black/58 backdrop-blur-md px-1.5 py-1 border border-white/12 touch-none"
          >
            {settings.useLiveCamera && detectedLenses.length > 0
              ? detectedLenses.map((lens) => {
                  const active = selectedDeviceId === lens.deviceId;
                  return (
                    <button
                      key={lens.deviceId}
                      type="button"
                      title={lens.label}
                      onClick={() => {
                        if (active) setShowZoomSlider((v) => !v);
                        else {
                          setCustomZoom(1.0);
                          onSelectDetectedLens(lens);
                        }
                      }}
                      className={`flex h-7 min-w-[30px] px-1.5 items-center justify-center rounded-full font-mono text-[10px] transition-all duration-150 reframe-ease ${
                        active
                          ? 'bg-white/22 text-[#ffd60a] font-semibold scale-105'
                          : 'text-white/80 hover:text-white scale-95'
                      }`}
                    >
                      {active && Math.abs(customZoom - 1.0) > 0.08 ? `${customZoom.toFixed(1)}×` : lens.shortLabel}
                    </button>
                  );
                })
              : presetLenses.map((lens) => {
                  const active = settings.lensId === lens.id;
                  return (
                    <button
                      key={lens.id}
                      type="button"
                      title={`${lens.focalMm} · ${lens.sensorName}`}
                      onClick={() => {
                        if (active) setShowZoomSlider((v) => !v);
                        else {
                          setCustomZoom(1.0);
                          onSelectPresetLens(lens.id);
                        }
                      }}
                      className={`flex h-7 min-w-[30px] px-1.5 items-center justify-center rounded-full font-mono text-[10px] transition-all duration-150 reframe-ease ${
                        active
                          ? 'bg-white/22 text-[#ffd60a] font-semibold scale-105'
                          : 'text-white/80 hover:text-white scale-95'
                      }`}
                    >
                      {active
                        ? Math.abs(customZoom - 1.0) > 0.08
                          ? `${customZoom.toFixed(1)}×`
                          : lens.label
                        : lens.label.replace('×', '')}
                    </button>
                  );
                })}
          </div>
        </div>

        {/* Bottom-left live Histogram / Waveform monitor */}
        <div
          className="absolute left-2.5 bottom-2.5 z-20"
          onClick={(e) => e.stopPropagation()}
        >
          <ScopesOverlay
            scopeMode={settings.scopeMode}
            sampleCanvas={sampleCanvasRef.current}
            revision={scopeRev}
            compact={compact}
            onCycle={onCycleScope}
          />
        </div>

        {/* Bottom-right live false color IRE scale key when active */}
        {settings.falseColor && (
          <div className="pointer-events-none absolute right-2.5 bottom-2.5 z-20 flex flex-col items-end gap-0.5 bg-[#08080a]/78 px-2 py-1 border border-white/12">
            <div className="flex h-1.5 w-24 overflow-hidden">
              <div className="w-[10%] bg-[#7814af]" />
              <div className="w-[14%] bg-[#204adc]" />
              <div className="w-[16%] bg-[#507f8f]" />
              <div className="w-[12%] bg-[#34be4e]" />
              <div className="w-[14%] bg-[#eb8aa5]" />
              <div className="w-[18%] bg-[#8f8f96]" />
              <div className="w-[10%] bg-[#f2ca30]" />
              <div className="w-[6%] bg-[#eb2424]" />
            </div>
            <div className="flex w-24 justify-between font-mono text-[7px] text-white/65">
              <span>0</span>
              <span>42</span>
              <span>58</span>
              <span>95+</span>
            </div>
          </div>
        )}

        {/* Shutter capture blink */}
        {shutterPulse > 0 && (
          <div
            key={shutterPulse}
            className="pointer-events-none absolute inset-0 z-30 bg-black animate-shutter"
          />
        )}
      </div>
    </div>
  );
}
