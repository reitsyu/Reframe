export type CaptureMode = 'PHOTO' | 'RAW' | 'VIDEO';

export type VideoProfileId = 'standard' | 'flat' | 'direct_log' | 's_log' | 'samsung_log' | 'hlg10';

export interface VideoProfileOption {
  id: VideoProfileId;
  label: string;
  shortLabel: string;
  description: string;
  recommended?: boolean;
  cssFilter: string;
}

export type OrientationLayout = 'auto' | 'landscape' | 'portrait';

export type DialParameter = 'SHUTTER' | 'ISO' | 'EV' | 'WB' | 'FOCUS';

export type ShutterDisplayMode = 'speed' | 'angle';

export type GuideRatio =
  | 'NONE'
  | '2.39:1'
  | '2.00:1'
  | '16:9'
  | '17:9'
  | '3:2'
  | '1:1'
  | '4:5'
  | '9:16';

export type GridOverlay = 'NONE' | 'THIRDS' | 'GOLDEN' | 'CROSSHAIR' | 'DIAGONAL';

export type CodecFormat =
  | 'AUTO'
  | 'HEVC_10_422'
  | 'HEVC_10_420'
  | 'H264_8_420'
  | 'AV1'
  | 'MPEG4'
  | 'PRORES_422_LT';

export type PhotoFormat = 'JPEG_SDR' | 'HEIF_10BIT' | 'PNG_LOSSLESS' | 'DNG_12BIT';

export type PhotoAspect = '4:3' | '16:9' | '1:1' | 'Full';

export type DesqueezeRatio = 1.0 | 1.33 | 1.5 | 1.6 | 1.8 | 2.0;

export type MeteringMode = 'MATRIX' | 'SPOT' | 'HIGHLIGHT' | 'CENTER';

export type ScopeMode = 'OFF' | 'HISTO' | 'WAVEFORM';

export interface OpenGatePreset {
  id: string;
  label: string;
  shortLabel: string;
  width: number;
  height: number;
  megapixels: string;
  aspect: string;
  isOpenGate: boolean;
  downscaledFrom4K: boolean;
  sensorHeightPct: number;
  bitRateBaseMbps: number;
  note: string;
}

export interface LensOption {
  id: string;
  label: string;
  focalMm: string;
  cropFactor: number;
  aperture: string;
  sensorName: string;
  dualNativeIso: [number, number];
  maxOpenGateFps: number;
}

export interface LutProfile {
  id: string;
  name: string;
  shortName: string;
  category: 'LOG' | 'NATURAL' | 'FILM';
  description: string;
  cssFilter: string;
  contrastBias: number;
  satBias: number;
}

export interface SampleScene {
  id: string;
  name: string;
  shortName: string;
  src: string;
  exifHint: string;
  defaultKelvin: number;
}

export type AccentTheme = 'amber' | 'glacier' | 'emerald' | 'coral' | 'iris' | 'mono';

export interface CameraSettings {
  mode: CaptureMode;
  orientation: OrientationLayout;
  lensId: string;
  openGateId: string;
  fps: number;
  codec: CodecFormat;
  videoProfile: VideoProfileId;
  videoBitrateMbps: number;
  photoFormat: PhotoFormat;
  photoAspect: PhotoAspect;
  lutId: string;
  guideRatio: GuideRatio;
  guideOpacity: number;
  gridOverlay: GridOverlay;
  desqueeze: DesqueezeRatio;
  metering: MeteringMode;
  showCropCompare: boolean;
  // Exposure & manual controls
  aeLocked: boolean;
  afManual: boolean;
  iso: number;
  isoAuto: boolean;
  shutterSpeedDenom: number; // e.g., 48 for 1/48s
  shutterAngle: number; // e.g., 180°
  shutterDisplay: ShutterDisplayMode;
  shutterAuto: boolean;
  ev: number; // -3.0 to +3.0
  kelvin: number; // 2500 to 9000
  tint: number; // -20 to +20
  wbAuto: boolean;
  focusDistance: number; // 0.0 (macro) to 1.0 (infinity)
  // Assist & scopes
  scopeMode: ScopeMode;
  falseColor: boolean;
  zebras: boolean;
  zebraLevel: 70 | 95 | 100;
  peaking: boolean;
  horizonLevel: boolean;
  audioMeter: boolean;
  noiseReduction: 'OFF' | 'LOW' | 'DAILY';
  sharpening: 'OFF' | 'LOW' | 'NATURAL';
  processingPreset: 'NATURAL' | 'BALANCED' | 'RAW_LOOK' | 'CRISP';
  distortionMode: 'OFF' | 'FAST' | 'HQ';
  shadingMode: 'OFF' | 'FAST' | 'HQ';
  hotPixelMode: 'OFF' | 'FAST' | 'HQ';
  aberrationMode: 'OFF' | 'FAST' | 'HQ';
  jpegQuality: 92 | 95 | 98 | 100;
  oisMode: 'OFF' | 'OPTICAL' | 'LOCKED';
  // Appearance & Front Auto-Wide
  accentTheme: AccentTheme;
  autoWideSelfie: boolean;
  // Motion & Source
  animationsEnabled: boolean;
  useLiveCamera: boolean;
  sampleSceneId: string;
}

export interface DetectedWebLens {
  deviceId: string;
  label: string;
  shortLabel: string;
  isFront: boolean;
}

export interface DeviceCapabilities {
  torch: boolean;
  iso: boolean;
  shutter: boolean;
  ev: boolean;
  whiteBalance: boolean;
  manualFocus: boolean;
  zoom: boolean;
}

export interface CapturedItem {
  id: string;
  type: 'photo' | 'video';
  dataUrl: string;
  timestamp: number;
  mode: CaptureMode;
  width: number;
  height: number;
  resolutionLabel: string;
  codecOrFormat: string;
  iso: number;
  shutterLabel: string;
  focalMm: string;
  aperture: string;
  kelvin: number;
  lutName: string;
  guideRatio: GuideRatio;
  durationSec?: number;
  fileSizeLabel: string;
  isOpenGate: boolean;
}
