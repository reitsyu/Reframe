import { CameraSettings, DialParameter } from '../types/camera';
import { ISO_STOPS, SHUTTER_ANGLES, SHUTTER_SPEEDS } from '../data/presets';
import { getFocusLabel, shutterSpeedFromAngle } from '../utils/imagePipeline';
import { X } from 'lucide-react';

interface DialStripProps {
  activeDial: DialParameter;
  settings: CameraSettings;
  onUpdate: (patch: Partial<CameraSettings>) => void;
  onClose: () => void;
}

export function DialStrip({ activeDial, settings, onUpdate, onClose }: DialStripProps) {
  const isCinemaMode = settings.mode === 'VIDEO' || settings.mode === 'MCRAW';

  return (
    <div className="animate-dial-reveal flex flex-col border-t border-white/10 bg-[#0b0b0e]/92 backdrop-blur-md">
      {/* Header row with Auto/Manual toggle and close */}
      <div className="flex items-center justify-between px-3 py-1.5 border-b border-white/8">
        <div className="flex items-center gap-3">
          <span className="font-mono text-[10px] tracking-[0.1em] text-[#e5a93c]">
            {activeDial === 'SHUTTER'
              ? settings.shutterDisplay === 'angle' && isCinemaMode
                ? 'SHUTTER ANGLE'
                : 'SHUTTER SPEED'
              : activeDial === 'WB'
                ? 'WHITE BALANCE'
                : activeDial === 'FOCUS'
                  ? 'MANUAL FOCUS'
                  : activeDial}
          </span>

          {activeDial === 'SHUTTER' && (
            <>
              <button
                type="button"
                onClick={() => onUpdate({ shutterAuto: !settings.shutterAuto })}
                className={`px-2 py-0.5 font-mono text-[10px] border transition-colors ${
                  settings.shutterAuto
                    ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/10'
                    : 'border-white/15 text-[#9a9aa4] hover:text-white'
                }`}
              >
                {settings.shutterAuto ? 'AUTO' : 'MANUAL'}
              </button>
              {isCinemaMode && (
                <button
                  type="button"
                  onClick={() =>
                    onUpdate({
                      shutterDisplay: settings.shutterDisplay === 'angle' ? 'speed' : 'angle',
                    })
                  }
                  className="px-2 py-0.5 font-mono text-[10px] border border-white/15 text-[#a8a8b2] hover:text-white transition-colors"
                >
                  {settings.shutterDisplay === 'angle' ? '180° → 1/S' : '1/S → DEG'}
                </button>
              )}
            </>
          )}

          {activeDial === 'ISO' && (
            <button
              type="button"
              onClick={() => onUpdate({ isoAuto: !settings.isoAuto })}
              className={`px-2 py-0.5 font-mono text-[10px] border transition-colors ${
                settings.isoAuto
                  ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/10'
                  : 'border-white/15 text-[#9a9aa4] hover:text-white'
              }`}
            >
              {settings.isoAuto ? 'AUTO' : 'MANUAL'}
            </button>
          )}

          {activeDial === 'WB' && (
            <button
              type="button"
              onClick={() => onUpdate({ wbAuto: !settings.wbAuto })}
              className={`px-2 py-0.5 font-mono text-[10px] border transition-colors ${
                settings.wbAuto
                  ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/10'
                  : 'border-white/15 text-[#9a9aa4] hover:text-white'
              }`}
            >
              {settings.wbAuto ? 'AWB' : 'LOCKED'}
            </button>
          )}

          {activeDial === 'FOCUS' && (
            <button
              type="button"
              onClick={() => onUpdate({ afManual: !settings.afManual })}
              className={`px-2 py-0.5 font-mono text-[10px] border transition-colors ${
                settings.afManual
                  ? 'border-[#e5a93c] text-[#e5a93c] bg-[#e5a93c]/10'
                  : 'border-white/15 text-[#9a9aa4] hover:text-white'
              }`}
            >
              {settings.afManual ? 'MF' : 'AF-C'}
            </button>
          )}
        </div>

        <button
          type="button"
          onClick={onClose}
          aria-label="Close dial"
          className="flex h-7 w-7 items-center justify-center text-[#8a8a94] hover:text-white transition-colors"
        >
          <X className="h-3.5 w-3.5" />
        </button>
      </div>

      {/* Control Ruler Body */}
      <div className="px-3 py-2.5 overflow-x-auto no-scrollbar">
        {activeDial === 'ISO' && (
          <div className="flex items-center gap-1 min-w-max">
            {ISO_STOPS.map((stop) => {
              const active = !settings.isoAuto && settings.iso === stop;
              const isDualNative = stop === 100 || stop === 1600;
              return (
                <button
                  key={stop}
                  type="button"
                  onClick={() => onUpdate({ iso: stop, isoAuto: false })}
                  className={`flex flex-col items-center justify-center min-w-[46px] h-10 px-1.5 border transition-colors font-mono tabular-nums text-[11px] ${
                    active
                      ? 'border-[#e5a93c] bg-[#e5a93c]/14 text-[#f2f2f3]'
                      : 'border-transparent text-[#9a9aa4] hover:text-white hover:bg-white/5'
                  }`}
                >
                  <span>{stop}</span>
                  <span
                    className={`mt-0.5 h-[2px] w-3 ${
                      isDualNative ? 'bg-[#e5a93c]' : 'bg-white/15'
                    }`}
                  />
                </button>
              );
            })}
          </div>
        )}

        {activeDial === 'SHUTTER' && settings.shutterDisplay === 'angle' && isCinemaMode && (
          <div className="flex items-center gap-1 min-w-max">
            {SHUTTER_ANGLES.map((angle) => {
              const active = !settings.shutterAuto && settings.shutterAngle === angle;
              return (
                <button
                  key={angle}
                  type="button"
                  onClick={() =>
                    onUpdate({
                      shutterAngle: angle,
                      shutterSpeedDenom: shutterSpeedFromAngle(angle, settings.fps),
                      shutterAuto: false,
                    })
                  }
                  className={`flex flex-col items-center justify-center min-w-[54px] h-10 px-2 border transition-colors font-mono tabular-nums text-[11px] ${
                    active
                      ? 'border-[#e5a93c] bg-[#e5a93c]/14 text-[#f2f2f3]'
                      : 'border-transparent text-[#9a9aa4] hover:text-white hover:bg-white/5'
                  }`}
                >
                  <span>{angle}°</span>
                  <span className="text-[8px] text-[#64646e]">
                    1/{shutterSpeedFromAngle(angle, settings.fps)}
                  </span>
                </button>
              );
            })}
          </div>
        )}

        {activeDial === 'SHUTTER' && (settings.shutterDisplay === 'speed' || !isCinemaMode) && (
          <div className="flex items-center gap-1 min-w-max">
            {SHUTTER_SPEEDS.map((denom) => {
              const active = !settings.shutterAuto && settings.shutterSpeedDenom === denom;
              return (
                <button
                  key={denom}
                  type="button"
                  onClick={() =>
                    onUpdate({
                      shutterSpeedDenom: denom,
                      shutterAngle: Math.round((settings.fps / denom) * 360),
                      shutterAuto: false,
                    })
                  }
                  className={`flex items-center justify-center min-w-[52px] h-10 px-2 border transition-colors font-mono tabular-nums text-[11px] ${
                    active
                      ? 'border-[#e5a93c] bg-[#e5a93c]/14 text-[#f2f2f3]'
                      : 'border-transparent text-[#9a9aa4] hover:text-white hover:bg-white/5'
                  }`}
                >
                  1/{denom}
                </button>
              );
            })}
          </div>
        )}

        {activeDial === 'EV' && (
          <div className="flex items-center gap-4">
            <span className="font-mono text-[11px] tabular-nums text-[#f2f2f3] w-12">
              {settings.ev > 0 ? `+${settings.ev.toFixed(1)}` : settings.ev.toFixed(1)}
            </span>
            <input
              type="range"
              min={-3}
              max={3}
              step={0.3}
              value={settings.ev}
              onChange={(e) => onUpdate({ ev: Number(e.target.value) })}
              className="w-full accent-[#e5a93c] h-1 bg-white/15 appearance-none cursor-pointer"
            />
            <button
              type="button"
              onClick={() => onUpdate({ ev: 0 })}
              className="font-mono text-[10px] text-[#9a9aa4] hover:text-white border border-white/12 px-2 py-1"
            >
              0.0
            </button>
          </div>
        )}

        {activeDial === 'WB' && (
          <div className="flex flex-col gap-2">
            <div className="flex items-center gap-3">
              <span className="font-mono text-[10px] text-[#9a9aa4] w-14">TEMP</span>
              <input
                type="range"
                min={2500}
                max={9000}
                step={100}
                value={settings.kelvin}
                onChange={(e) => onUpdate({ kelvin: Number(e.target.value), wbAuto: false })}
                className="flex-1 accent-[#e5a93c] h-1 bg-white/15 appearance-none cursor-pointer"
              />
              <span className="font-mono text-[11px] tabular-nums text-[#f2f2f3] w-12 text-right">
                {settings.kelvin}K
              </span>
            </div>
            <div className="flex items-center gap-3">
              <span className="font-mono text-[10px] text-[#9a9aa4] w-14">TINT</span>
              <input
                type="range"
                min={-20}
                max={20}
                step={1}
                value={settings.tint}
                onChange={(e) => onUpdate({ tint: Number(e.target.value), wbAuto: false })}
                className="flex-1 accent-[#e5a93c] h-1 bg-white/15 appearance-none cursor-pointer"
              />
              <span className="font-mono text-[11px] tabular-nums text-[#f2f2f3] w-12 text-right">
                {settings.tint > 0 ? `+${settings.tint}` : settings.tint}
              </span>
            </div>
          </div>
        )}

        {activeDial === 'FOCUS' && (
          <div className="flex items-center gap-3">
            <span className="font-mono text-[10px] text-[#9a9aa4]">NEAR</span>
            <input
              type="range"
              min={0}
              max={1}
              step={0.01}
              value={settings.focusDistance}
              onChange={(e) =>
                onUpdate({ focusDistance: Number(e.target.value), afManual: true })
              }
              className="flex-1 accent-[#e5a93c] h-1 bg-white/15 appearance-none cursor-pointer"
            />
            <span className="font-mono text-[10px] text-[#9a9aa4]">∞</span>
            <span className="font-mono text-[11px] tabular-nums text-[#e5a93c] w-12 text-right">
              {getFocusLabel(settings.focusDistance)}
            </span>
          </div>
        )}
      </div>
    </div>
  );
}
