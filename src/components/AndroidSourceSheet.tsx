import { useState } from 'react';
import { Check, Copy, X } from 'lucide-react';
import camera2Raw from '../../android/app/src/main/java/app/reframe/camera/engine/Camera2Engine.kt?raw';
import openGateRaw from '../../android/app/src/main/java/app/reframe/camera/engine/OpenGatePipeline.kt?raw';
import mainActivityRaw from '../../android/app/src/main/java/app/reframe/camera/MainActivity.kt?raw';
import settingsSheetRaw from '../../android/app/src/main/java/app/reframe/camera/ui/SettingsSheet.kt?raw';
import cameraIconsRaw from '../../android/app/src/main/java/app/reframe/camera/ui/CameraIcons.kt?raw';
import mediaStorageRaw from '../../android/app/src/main/java/app/reframe/camera/storage/MediaStorage.kt?raw';
import manifestRaw from '../../android/app/src/main/AndroidManifest.xml?raw';
import gradleRaw from '../../android/app/build.gradle.kts?raw';
import gradlePropsRaw from '../../android/gradle.properties?raw';
import workflowRaw from '../../.github/workflows/android-build.yml?raw';

interface SourceTab {
  id: string;
  label: string;
  path: string;
  content: string;
  note: string;
}

const SOURCE_TABS: SourceTab[] = [
  {
    id: 'activity',
    label: 'MainActivity.kt',
    path: 'android/app/src/main/java/app/reframe/camera/MainActivity.kt',
    content: mainActivityRaw,
    note: 'Native iOS-styled Camera2 Compose UI with safe cutout/status bar insets, upright TextureView transform, pinch/slider zoom, tap-to-focus EV drag, ruler dials, real capture, and gallery viewer.',
  },
  {
    id: 'camera2',
    label: 'Camera2Engine.kt',
    path: 'android/app/src/main/java/app/reframe/camera/engine/Camera2Engine.kt',
    content: camera2Raw,
    note: 'Full multi-lens detection, CONTROL_ZOOM_RATIO / SCALER_CROP_REGION zoom, real JPEG + 12-bit DNG RAW capture, and Open Gate MP4 MediaRecorder recording.',
  },
  {
    id: 'settings',
    label: 'SettingsSheet.kt',
    path: 'android/app/src/main/java/app/reframe/camera/ui/SettingsSheet.kt',
    content: settingsSheetRaw,
    note: 'Open Gate downscale ladder, framing guides, grid modes, ISP tuning, and per-lens Camera2 hardware capability report.',
  },
  {
    id: 'storage',
    label: 'MediaStorage.kt',
    path: 'android/app/src/main/java/app/reframe/camera/storage/MediaStorage.kt',
    content: mediaStorageRaw,
    note: 'Saves JPEG, DNG, and MP4 captures directly to DCIM/Reframe via MediaStore and decodes recent thumbnails.',
  },
  {
    id: 'icons',
    label: 'CameraIcons.kt',
    path: 'android/app/src/main/java/app/reframe/camera/ui/CameraIcons.kt',
    content: cameraIconsRaw,
    note: 'Custom crisp Compose Canvas vector icons with zero Material icon dependency.',
  },
  {
    id: 'opengate',
    label: 'OpenGatePipeline.kt',
    path: 'android/app/src/main/java/app/reframe/camera/engine/OpenGatePipeline.kt',
    content: openGateRaw,
    note: 'Open Gate 4:3 downscale presets (4K, 3.2K, 2.8K, 2K, 1440p, 1080p) and MediaCodec HEVC surface encoder.',
  },
  {
    id: 'manifest',
    label: 'AndroidManifest.xml',
    path: 'android/app/src/main/AndroidManifest.xml',
    content: manifestRaw,
    note: 'Requests Camera2, manual sensor, RAW capability, and audio permissions.',
  },
  {
    id: 'gradle',
    label: 'build.gradle.kts',
    path: 'android/app/build.gradle.kts',
    content: gradleRaw,
    note: 'Targets SDK 35 (minSdk 28) with compilerOptions JVM 17 and zero Material 3 dependency.',
  },
  {
    id: 'gradle-props',
    label: 'gradle.properties',
    path: 'android/gradle.properties',
    content: gradlePropsRaw,
    note: 'Enables android.useAndroidX=true to fix the :app:checkDebugAarMetadata GitHub Actions build error.',
  },
  {
    id: 'ci',
    label: 'android-build.yml',
    path: '.github/workflows/android-build.yml',
    content: workflowRaw,
    note: 'GitHub Actions workflow pinned to Gradle 8.11.1 for AGP 8.7.2 compatibility.',
  },
];

interface AndroidSourceSheetProps {
  onClose: () => void;
}

export function AndroidSourceSheet({ onClose }: AndroidSourceSheetProps) {
  const [activeTabId, setActiveTabId] = useState(SOURCE_TABS[0].id);
  const [copied, setCopied] = useState(false);

  const tab = SOURCE_TABS.find((t) => t.id === activeTabId) ?? SOURCE_TABS[0];

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(tab.content);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1600);
    } catch {
      setCopied(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 backdrop-blur-xs p-3 lg:p-8">
      <div
        role="dialog"
        aria-label="Android Camera2 Kotlin Project Source"
        className="flex h-full max-h-[88vh] w-full max-w-[1060px] flex-col border border-white/14 bg-[#0d0d10] text-[#f2f2f3]"
      >
        {/* Header */}
        <div className="flex items-center justify-between border-b border-white/10 px-5 py-3.5">
          <div>
            <h2 className="font-display text-xl font-semibold tracking-wide">
              Android Camera2 Project
            </h2>
            <p className="text-[11px] text-[#8a8a94]">
              Included in <span className="font-mono text-[#c4c4cc]">/android/</span> and wired for GitHub Actions APK builds.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close source viewer"
            className="flex h-9 w-9 items-center justify-center border border-white/12 text-[#a8a8b2] hover:border-white/30 hover:text-white transition-colors"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* File Tabs */}
        <div className="flex items-center gap-1 overflow-x-auto no-scrollbar border-b border-white/10 bg-[#09090b] px-4 py-2">
          {SOURCE_TABS.map((t) => {
            const active = t.id === tab.id;
            return (
              <button
                key={t.id}
                type="button"
                onClick={() => {
                  setActiveTabId(t.id);
                  setCopied(false);
                }}
                className={`shrink-0 whitespace-nowrap px-3 py-1.5 font-mono text-[11px] border transition-colors ${
                  active
                    ? 'border-[#e5a93c] bg-[#e5a93c]/12 text-[#f2f2f3]'
                    : 'border-transparent text-[#8a8a94] hover:text-white'
                }`}
              >
                {t.label}
              </button>
            );
          })}
        </div>

        {/* Meta strip */}
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-white/8 px-5 py-2.5 bg-[#101014]">
          <div className="min-w-0">
            <div className="font-mono text-[10px] text-[#e5a93c] truncate">{tab.path}</div>
            <div className="text-[11px] text-[#9a9aa4] mt-0.5">{tab.note}</div>
          </div>
          <button
            type="button"
            onClick={handleCopy}
            className="shrink-0 flex items-center gap-1.5 px-3 py-1.5 border border-white/16 text-xs text-[#f2f2f3] hover:border-[#e5a93c] hover:text-[#e5a93c] transition-colors"
          >
            {copied ? <Check className="h-3.5 w-3.5 text-[#3be87a]" /> : <Copy className="h-3.5 w-3.5" />}
            {copied ? 'Copied' : 'Copy file'}
          </button>
        </div>

        {/* Code Viewer */}
        <pre className="flex-1 overflow-auto reframe-scroll bg-[#070709] p-5 font-mono text-[11px] leading-[1.6] text-[#d4d4dc] select-text">
          <code>{tab.content}</code>
        </pre>
      </div>
    </div>
  );
}
