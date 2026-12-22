import {
  CameraSettings,
  LutProfile,
  OpenGatePreset,
} from '../types/camera';
import { LUT_PROFILES, OPEN_GATE_PRESETS, VIDEO_PROFILES } from '../data/presets';

/**
 * Formats shutter readout cleanly in either shutter angle (cinema) or shutter speed (photo).
 */
export function formatShutter(settings: CameraSettings): string {
  if (settings.shutterAuto) return 'AUTO';
  if (settings.shutterDisplay === 'angle' && settings.mode === 'VIDEO') {
    return `${settings.shutterAngle}°`;
  }
  return `1/${settings.shutterSpeedDenom}`;
}

export function shutterSpeedFromAngle(angle: number, fps: number): number {
  const denom = Math.round((fps * 360) / Math.max(1, angle));
  return Math.max(12, Math.min(8000, denom));
}

export function estimateBitrateMbps(
  _preset: OpenGatePreset,
  settings: CameraSettings,
): number {
  return Math.max(10, Math.min(200, Math.round(settings.videoBitrateMbps || 50)));
}

export function formatRecordTimeRemaining(bitrateMbps: number, storageGb = 128): string {
  const mbPerSec = bitrateMbps / 8;
  const totalSec = Math.floor((storageGb * 1024) / Math.max(0.5, mbPerSec));
  const hrs = Math.floor(totalSec / 3600);
  const mins = Math.floor((totalSec % 3600) / 60);
  if (hrs >= 1) return `${hrs}h ${String(mins).padStart(2, '0')}m`;
  return `${mins}m`;
}

export function formatTimecode(seconds: number, fps: number): string {
  const whole = Math.floor(seconds);
  const hrs = Math.floor(whole / 3600);
  const mins = Math.floor((whole % 3600) / 60);
  const secs = whole % 60;
  const frameBase = Math.round(fps);
  const frames = Math.floor((seconds - whole) * frameBase) % frameBase;
  return `${String(hrs).padStart(2, '0')}:${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}:${String(frames).padStart(2, '0')}`;
}

/**
 * Computes combined CSS optical filter representing LUT + exposure bias + WB Kelvin/Tint.
 */
export function buildOpticalFilter(settings: CameraSettings): string {
  const lut: LutProfile =
    LUT_PROFILES.find((l) => l.id === settings.lutId) ?? LUT_PROFILES[0];

  // Manual ISO / EV brightness offset (subtle, natural range)
  let exposureBias = 1 + settings.ev * 0.14;
  if (!settings.isoAuto) {
    const isoDelta = Math.log2(settings.iso / 400);
    exposureBias *= Math.pow(2, isoDelta * 0.14);
  }
  if (!settings.shutterAuto && settings.mode !== 'VIDEO') {
    const shutterDelta = Math.log2(48 / settings.shutterSpeedDenom);
    exposureBias *= Math.pow(2, shutterDelta * 0.08);
  }
  const clampedBrightness = Math.max(0.45, Math.min(1.65, exposureBias));

  const profileFilter =
    settings.mode === 'VIDEO'
      ? (VIDEO_PROFILES.find((p) => p.id === settings.videoProfile)?.cssFilter ?? '')
      : '';

  // White balance shift relative to 5200K daylight neutral
  const wbParts: string[] = [];
  if (!settings.wbAuto) {
    const kDelta = (settings.kelvin - 5200) / 3800; // -0.71..+1.0
    if (kDelta > 0.04) {
      wbParts.push(`sepia(${(kDelta * 0.28).toFixed(2)})`);
      wbParts.push(`hue-rotate(${(-kDelta * 6).toFixed(1)}deg)`);
    } else if (kDelta < -0.04) {
      wbParts.push(`hue-rotate(${(kDelta * 18).toFixed(1)}deg)`);
    }
    if (Math.abs(settings.tint) > 0) {
      wbParts.push(`hue-rotate(${(settings.tint * 0.65).toFixed(1)}deg)`);
    }
  }

  const wysiwygParts: string[] = [];
  if (settings.wysiwygEnabled) {
    const cFactor = Math.max(0.65, Math.min(1.5, 1 + (settings.contrast ?? 0) * 0.9));
    const liftBrightness = Math.max(0.9, Math.min(1.25, 1 + (settings.shadowLift ?? 0) * 0.65));
    wysiwygParts.push(`contrast(${cFactor.toFixed(3)})`);
    if (Math.abs(liftBrightness - 1) > 0.005) {
      wysiwygParts.push(`brightness(${liftBrightness.toFixed(3)})`);
    }
  }

  return `${profileFilter} ${lut.cssFilter} ${wysiwygParts.join(' ')} brightness(${clampedBrightness.toFixed(3)}) ${wbParts.join(' ')}`.trim();
}

export function getWbColorCast(settings: CameraSettings): string {
  if (settings.wbAuto) return 'transparent';
  const kDelta = (settings.kelvin - 5200) / 3800;
  const r = kDelta > 0 ? 255 : 110;
  const g = settings.tint < 0 ? 225 : settings.tint > 0 ? 150 : 200;
  const b = kDelta < 0 ? 255 : 120;
  const alpha = Math.min(0.14, Math.abs(kDelta) * 0.11 + Math.abs(settings.tint) * 0.003);
  return `rgba(${r}, ${g}, ${b}, ${alpha.toFixed(3)})`;
}

export function getOpenGatePreset(id: string): OpenGatePreset {
  return OPEN_GATE_PRESETS.find((p) => p.id === id) ?? OPEN_GATE_PRESETS[2];
}

export function getFocusLabel(distance: number): string {
  if (distance <= 0.08) return '0.12m';
  if (distance >= 0.96) return '∞';
  const meters = 0.12 * Math.pow(35, distance);
  if (meters < 1) return `${meters.toFixed(2)}m`;
  return `${meters.toFixed(1)}m`;
}

/**
 * Generates real luminance/RGB histogram + waveform bins from ImageData.
 */
export function computeScopes(imgData: ImageData): {
  luma: Uint32Array;
  r: Uint32Array;
  g: Uint32Array;
  b: Uint32Array;
  maxCount: number;
} {
  const bins = 64;
  const luma = new Uint32Array(bins);
  const r = new Uint32Array(bins);
  const g = new Uint32Array(bins);
  const b = new Uint32Array(bins);
  const data = imgData.data;
  const step = 4 * 2; // stride 2 for smooth performance

  for (let i = 0; i < data.length; i += step) {
    const rv = data[i];
    const gv = data[i + 1];
    const bv = data[i + 2];
    const lv = Math.min(255, Math.round(0.2126 * rv + 0.7152 * gv + 0.0722 * bv));

    r[Math.min(bins - 1, rv >> 2)]++;
    g[Math.min(bins - 1, gv >> 2)]++;
    b[Math.min(bins - 1, bv >> 2)]++;
    luma[Math.min(bins - 1, lv >> 2)]++;
  }

  let maxCount = 1;
  for (let i = 2; i < bins - 2; i++) {
    if (luma[i] > maxCount) maxCount = luma[i];
    if (r[i] > maxCount) maxCount = r[i];
    if (g[i] > maxCount) maxCount = g[i];
    if (b[i] > maxCount) maxCount = b[i];
  }
  return { luma, r, g, b, maxCount };
}

/**
 * Draws False Color IRE assist, Zebra Stripes, and/or Sobel Focus Peaking onto an overlay canvas.
 */
export function renderAssistOverlay(
  sourceCanvas: HTMLCanvasElement,
  overlayCanvas: HTMLCanvasElement,
  options: {
    falseColor: boolean;
    zebras: boolean;
    zebraLevel: number;
    peaking: boolean;
  },
) {
  const w = sourceCanvas.width;
  const h = sourceCanvas.height;
  if (w === 0 || h === 0) return;

  if (overlayCanvas.width !== w || overlayCanvas.height !== h) {
    overlayCanvas.width = w;
    overlayCanvas.height = h;
  }

  const sCtx = sourceCanvas.getContext('2d', { willReadFrequently: true });
  const oCtx = overlayCanvas.getContext('2d');
  if (!sCtx || !oCtx) return;

  if (!options.falseColor && !options.zebras && !options.peaking) {
    oCtx.clearRect(0, 0, w, h);
    return;
  }

  const src = sCtx.getImageData(0, 0, w, h);
  const sData = src.data;
  const out = oCtx.createImageData(w, h);
  const oData = out.data;

  // Precompute luma buffer for Sobel focus peaking if needed
  const lumaBuf = options.peaking ? new Float32Array(w * h) : null;
  if (lumaBuf) {
    for (let p = 0, i = 0; p < w * h; p++, i += 4) {
      lumaBuf[p] = 0.2126 * sData[i] + 0.7152 * sData[i + 1] + 0.0722 * sData[i + 2];
    }
  }

  const zebraThresh = (options.zebraLevel / 100) * 255;

  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const idx = (y * w + x) * 4;
      const rv = sData[idx];
      const gv = sData[idx + 1];
      const bv = sData[idx + 2];
      const l = 0.2126 * rv + 0.7152 * gv + 0.0722 * bv;
      const ire = (l / 255) * 100;

      if (options.falseColor) {
        let cr = l;
        let cg = l;
        let cb = l;
        if (ire < 8) {
          // Crushed shadow — violet/magenta
          cr = 120; cg = 20; cb = 175;
        } else if (ire < 20) {
          // Deep shadow — indigo blue
          cr = 32; cg = 74; cb = 220;
        } else if (ire < 38) {
          // Clean shadow — cyan-grey
          const t = (ire - 20) / 18;
          cr = 48 + t * 50; cg = 115 + t * 25; cb = 155 - t * 20;
        } else if (ire >= 38 && ire <= 46) {
          // Middle grey (~42 IRE) — neutral green
          cr = 52; cg = 190; cb = 78;
        } else if (ire >= 52 && ire <= 62) {
          // Skin tone target — soft rose pink
          cr = 235; cg = 138; cb = 165;
        } else if (ire >= 82 && ire < 94) {
          // Hot highlight — warm amber yellow
          cr = 242; cg = 202; cb = 48;
        } else if (ire >= 94) {
          // Clipped highlight — pure red
          cr = 235; cg = 36; cb = 36;
        }
        oData[idx] = cr;
        oData[idx + 1] = cg;
        oData[idx + 2] = cb;
        oData[idx + 3] = 225;
      }

      if (options.zebras && l >= zebraThresh) {
        const stripe = ((x + y) % 6) < 2;
        if (stripe) {
          oData[idx] = 255;
          oData[idx + 1] = 255;
          oData[idx + 2] = 255;
          oData[idx + 3] = 195;
        }
      }

      if (lumaBuf && x > 0 && x < w - 1 && y > 0 && y < h - 1) {
        const p = y * w + x;
        const gx =
          -lumaBuf[p - w - 1] +
          lumaBuf[p - w + 1] -
          2 * lumaBuf[p - 1] +
          2 * lumaBuf[p + 1] -
          lumaBuf[p + w - 1] +
          lumaBuf[p + w + 1];
        const gy =
          -lumaBuf[p - w - 1] -
          2 * lumaBuf[p - w] -
          lumaBuf[p - w + 1] +
          lumaBuf[p + w - 1] +
          2 * lumaBuf[p + w] +
          lumaBuf[p + w + 1];
        const mag = Math.abs(gx) + Math.abs(gy);
        if (mag > 118) {
          oData[idx] = 59;
          oData[idx + 1] = 232;
          oData[idx + 2] = 122;
          oData[idx + 3] = Math.min(240, Math.round((mag - 105) * 2.2));
        }
      }
    }
  }

  oCtx.putImageData(out, 0, 0);
}
