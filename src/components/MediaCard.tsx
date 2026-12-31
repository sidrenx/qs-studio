import React, { useEffect, useState } from 'react';
import { Disc3, Pause, Play, SkipBack, SkipForward, Smartphone } from 'lucide-react';
import { QsConfig } from '../types/qsConfig';
import { QsPalette, rgbaFromHex } from '../utils/color';

const DEMO_ART = '/src/assets/images/album_art_demo_1798731693155.jpg';

const DEMO_TRACKS = [
  { title: 'Coastline Echoes', artist: 'Kiasmos · Blurred', durationSec: 214 },
  { title: 'Amber Horizon', artist: 'Tycho · Weather', durationSec: 248 },
  { title: 'Night Ferry', artist: 'Nils Frahm · Tripping', durationSec: 192 },
];

interface MediaCardProps {
  config: QsConfig;
  palette: QsPalette;
  colSpan: number;
  rowSpan: number;
  scale: number;
  borderRadius: number;
  customBg?: string;
  customBorder?: string;
  onExpandPopup?: () => void;
}

function formatSec(sec: number): string {
  const s = Math.max(0, Math.floor(sec));
  const m = Math.floor(s / 60);
  const r = s % 60;
  return `${m}:${r < 10 ? '0' : ''}${r}`;
}

export const MediaCard: React.FC<MediaCardProps> = ({
  config,
  palette,
  colSpan,
  rowSpan,
  scale,
  borderRadius,
  customBg,
  customBorder,
  onExpandPopup,
}) => {
  const [trackIdx, setTrackIdx] = useState(0);
  const [isPlaying, setIsPlaying] = useState(true);
  const [progress, setProgress] = useState(0.42);
  const [artFailed, setArtFailed] = useState(false);

  const track = DEMO_TRACKS[trackIdx];

  useEffect(() => {
    if (!isPlaying) return;
    const t = window.setInterval(() => {
      setProgress((p) => (p >= 0.99 ? 0.05 : p + 0.004));
    }, 500);
    return () => window.clearInterval(t);
  }, [isPlaying]);

  const cycleTrack = (dir: number, e: React.MouseEvent) => {
    e.stopPropagation();
    setTrackIdx((i) => (i + dir + DEMO_TRACKS.length) % DEMO_TRACKS.length);
    setProgress(0.08);
    setIsPlaying(true);
  };

  const togglePlay = (e: React.MouseEvent) => {
    e.stopPropagation();
    setIsPlaying((p) => !p);
  };

  const pad = Math.max(8, Math.round(config.mediaPadding * scale));
  const dim = Math.max(0, Math.min(90, config.mediaArtDim)) / 100;
  const playW = Math.max(20, Math.round(config.mediaPlayBtnWidth * scale));
  const playH = Math.max(18, Math.round(config.mediaPlayBtnHeight * scale));
  const playIconSize = Math.max(10, Math.round(config.mediaPlayBtnIconSize * scale));
  const playR = config.mediaPlayBtnRadius >= 28 ? 999 : Math.round(config.mediaPlayBtnRadius * scale);
  const playBorder =
    config.mediaPlayBtnBorderWidth > 0
      ? `${Math.max(1, config.mediaPlayBtnBorderWidth * scale)}px solid ${rgbaFromHex(
          config.mediaPlayBtnBorderColor,
          config.mediaPlayBtnBorderAlpha
        )}`
      : 'none';

  const isCompact = rowSpan === 1 || (colSpan === 1 && rowSpan === 2);
  const styleId = config.mediaStyle;

  const baseStyle: React.CSSProperties = {
    borderRadius,
    backgroundColor: customBg || palette.mediaSurface,
    border: customBorder || 'none',
    backdropFilter: config.panelTranslucentMode ? 'blur(18px)' : undefined,
    WebkitBackdropFilter: config.panelTranslucentMode ? 'blur(18px)' : undefined,
  };

  const playPosStyle = (): React.CSSProperties => {
    const ox = Math.round(config.mediaPlayBtnOffsetX * scale * 0.65);
    const oy = Math.round(config.mediaPlayBtnOffsetY * scale * 0.65);
    const pos: React.CSSProperties = { transform: `translate(${ox}px, ${oy}px)` };
    switch (config.mediaPlayBtnPos) {
      case 1: return { ...pos, position: 'absolute', left: '50%', top: '50%', marginLeft: -playW / 2, marginTop: -playH / 2 };
      case 2: return { ...pos, position: 'absolute', left: pad, top: '50%', marginTop: -playH / 2 };
      case 3: return { ...pos, position: 'absolute', right: pad, bottom: pad + (config.mediaShowSeekBar ? 20 * scale : 0) };
      case 4: return { ...pos, position: 'absolute', left: '50%', bottom: pad + (config.mediaShowSeekBar ? 20 * scale : 0), marginLeft: -playW / 2 };
      case 5: return { ...pos, position: 'absolute', right: pad, top: pad + 18 * scale };
      default: return { ...pos, position: 'absolute', right: pad, top: '50%', marginTop: -playH / 2 };
    }
  };

  const artBgNode = !artFailed ? (
    <img
      src={DEMO_ART}
      alt={track.title}
      referrerPolicy="no-referrer"
      onError={() => setArtFailed(true)}
      className="absolute inset-0 h-full w-full object-cover"
      style={{
        filter:
          styleId === 3
            ? 'blur(18px) saturate(1.25)'
            : styleId === 5
              ? 'blur(22px) saturate(1.5)'
              : 'none',
        transform: styleId === 3 || styleId === 5 ? 'scale(1.2)' : config.mediaTrimLetterbox ? 'scale(1.06)' : 'none',
      }}
    />
  ) : (
    <div
      className="absolute inset-0"
      style={{
        background: 'linear-gradient(135deg, #1e3a5f 0%, #374759 55%, #b8824c 100%)',
      }}
    />
  );

  // Compact layout for 1x1, 2x1, 1x2, 4x1
  if (isCompact) {
    return (
      <div
        onClick={() => !config.mediaPopupOnLongPress && onExpandPopup?.()}
        onContextMenu={(e) => {
          if (onExpandPopup) {
            e.preventDefault();
            onExpandPopup();
          }
        }}
        className="relative flex h-full w-full items-center overflow-hidden select-none cursor-pointer transition-transform duration-150 active:scale-[0.97]"
        style={baseStyle}
      >
        {artBgNode}
        <div
          className="absolute inset-0"
          style={{
            background: `rgba(10,16,22,${Math.max(0.45, dim).toFixed(2)})`,
          }}
        />
        {colSpan === 1 ? (
          <div className="relative z-10 flex h-full w-full flex-col items-center justify-center gap-2 p-2">
            <button
              type="button"
              onClick={togglePlay}
              aria-label={isPlaying ? 'Pause' : 'Play'}
              className="flex items-center justify-center shadow-sm cursor-pointer"
              style={{
                width: Math.min(playW, 38 * scale),
                height: Math.min(playH, 34 * scale),
                borderRadius: playR,
                backgroundColor: palette.accent,
                color: palette.activeIcon,
                border: playBorder,
              }}
            >
              {isPlaying ? <Pause size={playIconSize} fill="currentColor" /> : <Play size={playIconSize} fill="currentColor" />}
            </button>
            {rowSpan === 2 && (
              <span className="max-w-full truncate text-[9.5px] font-medium text-white/90 px-1">
                {track.title}
              </span>
            )}
          </div>
        ) : (
          <div className="relative z-10 flex h-full w-full items-center gap-2.5 px-3">
            {!artFailed ? (
              <img
                src={DEMO_ART}
                alt={track.title}
                referrerPolicy="no-referrer"
                className="shrink-0 rounded-lg object-cover"
                style={{ width: 38 * scale, height: 38 * scale }}
              />
            ) : (
              <div
                className="flex shrink-0 items-center justify-center rounded-lg bg-white/15"
                style={{ width: 38 * scale, height: 38 * scale }}
              >
                <Disc3 size={16} className="text-white" />
              </div>
            )}
            <div className="min-w-0 flex-1">
              <div className="truncate font-semibold text-white" style={{ fontSize: 12 * scale }}>
                {track.title}
              </div>
              <div className="truncate text-white/75" style={{ fontSize: 10 * scale }}>
                {track.artist}
              </div>
            </div>
            {colSpan >= 4 && (
              <button
                type="button"
                onClick={(e) => cycleTrack(-1, e)}
                aria-label="Previous track"
                className="p-1 text-white/85 hover:text-white cursor-pointer"
              >
                <SkipBack size={14 * scale} />
              </button>
            )}
            <button
              type="button"
              onClick={togglePlay}
              aria-label={isPlaying ? 'Pause' : 'Play'}
              className="flex shrink-0 items-center justify-center cursor-pointer"
              style={{
                width: Math.max(28, playW * 0.92),
                height: Math.max(26, playH * 0.98),
                borderRadius: playR,
                backgroundColor: palette.accent,
                color: palette.activeIcon,
                border: playBorder,
              }}
            >
              {isPlaying ? <Pause size={playIconSize} fill="currentColor" /> : <Play size={playIconSize} fill="currentColor" />}
            </button>
            <button
              type="button"
              onClick={(e) => cycleTrack(1, e)}
              aria-label="Next track"
              className="p-1 text-white/85 hover:text-white cursor-pointer"
            >
              <SkipForward size={14 * scale} />
            </button>
          </div>
        )}
      </div>
    );
  }

  // Seek bar component (Pixel Squiggly vs clean bar)
  const renderSeekBar = (lightText: boolean) => {
    if (!config.mediaShowSeekBar) return null;
    const isSquiggly = styleId === 0;
    const trackColor = lightText ? 'rgba(255,255,255,0.28)' : 'rgba(0,0,0,0.2)';
    const fillColor = styleId === 0 || styleId === 5 ? palette.accent : lightText ? '#FFFFFF' : palette.accent;
    const elapsed = formatSec(track.durationSec * progress);
    const total = formatSec(track.durationSec);

    return (
      <div className="flex w-full items-center gap-1.5" onClick={(e) => e.stopPropagation()}>
        {colSpan >= 4 && (
          <span className="font-mono-num text-[9.5px] text-white/80 shrink-0">{elapsed}</span>
        )}
        <div
          className="relative flex-1 h-4 flex items-center cursor-pointer"
          onClick={(e) => {
            const rect = e.currentTarget.getBoundingClientRect();
            const next = Math.max(0.02, Math.min(0.98, (e.clientX - rect.left) / rect.width));
            setProgress(next);
          }}
        >
          {/* Inactive straight track */}
          <div className="w-full h-[3px] rounded-full" style={{ backgroundColor: trackColor }} />
          {/* Active filled track */}
          {isSquiggly ? (
            <div
              className="absolute left-0 top-0 bottom-0 overflow-hidden flex items-center"
              style={{ width: `${progress * 100}%` }}
            >
              <svg
                viewBox="0 0 112 14"
                preserveAspectRatio="none"
                className={`h-[10px] w-[180%] shrink-0 ${isPlaying ? 'squiggly-wave-anim' : ''}`}
              >
                <path
                  d="M0 7 Q 7 1, 14 7 T 28 7 T 42 7 T 56 7 T 70 7 T 84 7 T 98 7 T 112 7"
                  fill="none"
                  stroke={fillColor}
                  strokeWidth="2.6"
                  strokeLinecap="round"
                />
              </svg>
            </div>
          ) : (
            <div
              className="absolute left-0 h-[3px] rounded-full"
              style={{ width: `${progress * 100}%`, backgroundColor: fillColor }}
            />
          )}
          {/* Thumb */}
          <div
            className="absolute h-2.5 w-1 rounded-full"
            style={{
              left: `calc(${progress * 100}% - 2px)`,
              backgroundColor: fillColor,
            }}
          />
        </div>
        {colSpan >= 4 && (
          <span className="font-mono-num text-[9.5px] text-white/80 shrink-0">{total}</span>
        )}
      </div>
    );
  };

  // Style 2: Split Banner (top clean art window + bottom solid deck)
  if (styleId === 2) {
    return (
      <div
        onClick={() => !config.mediaPopupOnLongPress && onExpandPopup?.()}
        className="relative flex h-full w-full flex-col overflow-hidden cursor-pointer select-none"
        style={baseStyle}
      >
        <div className="relative h-[46%] w-full overflow-hidden">
          {artBgNode}
          <div className="absolute right-2.5 top-2 flex items-center gap-1 rounded-full bg-black/45 px-2 py-0.5 text-[9.5px] text-white backdrop-blur-sm">
            <Smartphone size={10} />
            <span>Phone</span>
          </div>
        </div>
        <div
          className="relative flex flex-1 flex-col justify-between p-2.5"
          style={{ backgroundColor: palette.isDark ? '#151B20' : '#FFFFFF' }}
        >
          <div className="flex items-center justify-between gap-2">
            <div className="min-w-0 flex-1">
              <div
                className="truncate font-semibold"
                style={{ fontSize: 12 * scale, color: palette.primaryText }}
              >
                {track.title}
              </div>
              <div
                className="truncate"
                style={{ fontSize: 10 * scale, color: palette.secondaryText }}
              >
                {track.artist}
              </div>
            </div>
            <button
              type="button"
              onClick={togglePlay}
              aria-label={isPlaying ? 'Pause' : 'Play'}
              className="flex shrink-0 items-center justify-center cursor-pointer"
              style={{
                width: playW,
                height: playH,
                borderRadius: playR,
                backgroundColor: palette.accent,
                color: palette.activeIcon,
                border: playBorder,
              }}
            >
              {isPlaying ? <Pause size={playIconSize} fill="currentColor" /> : <Play size={playIconSize} fill="currentColor" />}
            </button>
          </div>
          {renderSeekBar(palette.isDark)}
        </div>
      </div>
    );
  }

  // Style 4: Vinyl Disc
  if (styleId === 4) {
    return (
      <div
        onClick={() => !config.mediaPopupOnLongPress && onExpandPopup?.()}
        className="relative flex h-full w-full flex-col justify-between overflow-hidden cursor-pointer select-none"
        style={{
          ...baseStyle,
          padding: pad,
          backgroundColor: palette.isDark ? '#14191E' : '#242E36',
        }}
      >
        <div className="flex items-center gap-2.5">
          <div
            className={`relative shrink-0 rounded-full overflow-hidden border-2 border-white/15 shadow-lg ${
              isPlaying ? 'vinyl-spinning' : ''
            }`}
            style={{ width: Math.max(44, 52 * scale), height: Math.max(44, 52 * scale) }}
          >
            {!artFailed ? (
              <img src={DEMO_ART} alt={track.title} referrerPolicy="no-referrer" className="h-full w-full object-cover" />
            ) : (
              <div className="h-full w-full bg-slate-700" />
            )}
            <div className="absolute inset-0 m-auto h-3 w-3 rounded-full bg-black/80 border border-white/30" />
          </div>
          <div className="min-w-0 flex-1">
            <div className="truncate font-semibold text-white" style={{ fontSize: 12 * scale }}>
              {track.title}
            </div>
            <div className="truncate text-white/70" style={{ fontSize: 10 * scale }}>
              {track.artist}
            </div>
          </div>
        </div>
        <div className="flex items-center justify-between gap-2">
          <button type="button" onClick={(e) => cycleTrack(-1, e)} aria-label="Previous" className="text-white/80 hover:text-white cursor-pointer">
            <SkipBack size={14 * scale} />
          </button>
          <button
            type="button"
            onClick={togglePlay}
            aria-label={isPlaying ? 'Pause' : 'Play'}
            className="flex items-center justify-center cursor-pointer"
            style={{
              width: playW,
              height: playH,
              borderRadius: playR,
              backgroundColor: palette.accent,
              color: palette.activeIcon,
              border: playBorder,
            }}
          >
            {isPlaying ? <Pause size={playIconSize} fill="currentColor" /> : <Play size={playIconSize} fill="currentColor" />}
          </button>
          <button type="button" onClick={(e) => cycleTrack(1, e)} aria-label="Next" className="text-white/80 hover:text-white cursor-pointer">
            <SkipForward size={14 * scale} />
          </button>
        </div>
        {renderSeekBar(true)}
      </div>
    );
  }

  // Style 6: OxygenOS Glass (authentic OxygenOS 16 2x2 media player)
  if (styleId === 6) {
    const rimBorder = config.glassRimBorder
      ? palette.isDark
        ? '1px solid rgba(255,255,255,0.14)'
        : '1px solid rgba(255,255,255,0.55)'
      : 'none';
    return (
      <div
        onClick={() => !config.mediaPopupOnLongPress && onExpandPopup?.()}
        className="relative flex h-full w-full flex-col justify-between overflow-hidden cursor-pointer select-none transition-transform duration-150 active:scale-[0.97]"
        style={{
          ...baseStyle,
          padding: Math.max(10, Math.round(13 * scale)),
          border: customBorder || rimBorder,
        }}
      >
        {/* Blurred album art backdrop */}
        {!artFailed ? (
          <img
            src={DEMO_ART}
            alt={track.title}
            referrerPolicy="no-referrer"
            onError={() => setArtFailed(true)}
            className="absolute inset-0 h-full w-full object-cover"
            style={{ filter: 'blur(20px) saturate(1.35)', transform: 'scale(1.25)' }}
          />
        ) : (
          <div
            className="absolute inset-0"
            style={{ background: 'linear-gradient(135deg, #1d3557 0%, #2a3d4f 55%, #8a5a36 100%)' }}
          />
        )}
        {/* 45% dark glass scrim */}
        <div
          className="absolute inset-0"
          style={{
            background: palette.isDark
              ? `rgba(14,16,22,${Math.max(0.45, dim).toFixed(2)})`
              : `rgba(20,24,32,${Math.max(0.36, dim * 0.85).toFixed(2)})`,
          }}
        />

        {/* Top Row: 44dp rounded-10dp album art + audio output icon */}
        <div className="relative z-10 flex items-start justify-between gap-2">
          <div
            className="shrink-0 overflow-hidden shadow-md"
            style={{
              width: Math.max(32, Math.round(42 * scale)),
              height: Math.max(32, Math.round(42 * scale)),
              borderRadius: Math.max(7, Math.round(10 * scale)),
              border: '1px solid rgba(255,255,255,0.16)',
            }}
          >
            {!artFailed ? (
              <img src={DEMO_ART} alt={track.title} referrerPolicy="no-referrer" className="h-full w-full object-cover" />
            ) : (
              <div className="flex h-full w-full items-center justify-center bg-white/15 text-white">
                <Disc3 size={16} />
              </div>
            )}
          </div>
          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              onExpandPopup?.();
            }}
            aria-label="Audio output"
            className="flex items-center justify-center rounded-full bg-white/15 text-white/90 hover:bg-white/25 cursor-pointer backdrop-blur-sm"
            style={{
              width: Math.max(22, Math.round(26 * scale)),
              height: Math.max(22, Math.round(26 * scale)),
            }}
          >
            <Smartphone size={Math.max(10, Math.round(12 * scale))} />
          </button>
        </div>

        {/* Middle: Track title & artist */}
        <div className="relative z-10 min-w-0 my-auto pt-1">
          <div
            className="truncate font-semibold leading-tight text-white"
            style={{ fontSize: Math.max(11, 13.5 * scale) }}
          >
            {track.title}
          </div>
          <div
            className="truncate leading-tight text-white/70 mt-0.5"
            style={{ fontSize: Math.max(9, 11 * scale) }}
          >
            {track.artist}
          </div>
        </div>

        {/* Bottom: Thin seekbar + Centered Prev / Play / Next */}
        <div className="relative z-10 flex flex-col gap-1.5">
          {config.mediaShowSeekBar && (
            <div
              className="relative w-full h-2 flex items-center cursor-pointer"
              onClick={(e) => {
                e.stopPropagation();
                const rect = e.currentTarget.getBoundingClientRect();
                const next = Math.max(0.02, Math.min(0.98, (e.clientX - rect.left) / rect.width));
                setProgress(next);
              }}
            >
              <div className="w-full h-[2.5px] rounded-full bg-white/25" />
              <div
                className="absolute left-0 h-[2.5px] rounded-full bg-white/95"
                style={{ width: `${progress * 100}%` }}
              />
            </div>
          )}
          <div className="flex items-center justify-around pt-0.5">
            <button
              type="button"
              onClick={(e) => cycleTrack(-1, e)}
              aria-label="Previous track"
              className="p-1 text-white/85 hover:text-white cursor-pointer transition-transform active:scale-90"
            >
              <SkipBack size={Math.max(13, 16 * scale)} fill="currentColor" />
            </button>
            <button
              type="button"
              onClick={togglePlay}
              aria-label={isPlaying ? 'Pause' : 'Play'}
              className="flex items-center justify-center rounded-full text-white hover:bg-white/15 cursor-pointer transition-transform active:scale-90"
              style={{
                width: Math.max(28, 32 * scale),
                height: Math.max(28, 32 * scale),
              }}
            >
              {isPlaying ? (
                <Pause size={Math.max(16, 20 * scale)} fill="currentColor" />
              ) : (
                <Play size={Math.max(16, 20 * scale)} fill="currentColor" style={{ marginLeft: 1.5 }} />
              )}
            </button>
            <button
              type="button"
              onClick={(e) => cycleTrack(1, e)}
              aria-label="Next track"
              className="p-1 text-white/85 hover:text-white cursor-pointer transition-transform active:scale-90"
            >
              <SkipForward size={Math.max(13, 16 * scale)} fill="currentColor" />
            </button>
          </div>
        </div>
      </div>
    );
  }

  // Styles 0 (Pixel Squiggly), 1 (Showcase), 3 (Minimal Glass), 5 (Ambient Glow)
  return (
    <div
      onClick={() => !config.mediaPopupOnLongPress && onExpandPopup?.()}
      className="relative flex h-full w-full flex-col justify-between overflow-hidden cursor-pointer select-none"
      style={{ ...baseStyle, padding: pad }}
    >
      {artBgNode}
      <div
        className="absolute inset-0"
        style={{
          background:
            styleId === 1
              ? `linear-gradient(180deg, rgba(8,12,16,${(dim * 0.35).toFixed(2)}) 0%, rgba(8,12,16,${Math.min(0.92, dim + 0.32).toFixed(2)}) 100%)`
              : styleId === 3 || styleId === 5
                ? `rgba(10,16,22,${Math.max(0.35, dim).toFixed(2)})`
                : `linear-gradient(180deg, rgba(8,12,16,${(dim * 0.72).toFixed(2)}) 0%, rgba(8,12,16,${Math.min(0.9, dim + 0.25).toFixed(2)}) 100%)`,
        }}
      />

      {/* Top row: art/app badge + title + output icon */}
      <div className="relative z-10 flex items-start justify-between gap-2">
        <div className="flex items-center gap-2 min-w-0">
          {(styleId === 3 || styleId === 5) && !artFailed ? (
            <img
              src={DEMO_ART}
              alt={track.title}
              referrerPolicy="no-referrer"
              className="shrink-0 rounded-xl object-cover shadow-md"
              style={{ width: Math.max(30, 38 * scale), height: Math.max(30, 38 * scale) }}
            />
          ) : (
            <div
              className="flex shrink-0 items-center justify-center rounded-full bg-white/18 text-white backdrop-blur-sm"
              style={{ width: Math.max(20, 22 * scale), height: Math.max(20, 22 * scale) }}
            >
              <Disc3 size={12 * scale} />
            </div>
          )}
          <div className="min-w-0">
            <div
              className="truncate font-semibold leading-tight text-white"
              style={{ fontSize: 12.2 * scale }}
            >
              {track.title}
            </div>
            <div
              className="truncate leading-tight text-white/75"
              style={{ fontSize: 10 * scale }}
            >
              {track.artist}
            </div>
          </div>
        </div>
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation();
            onExpandPopup?.();
          }}
          aria-label="Audio output"
          className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-white/14 text-white/90 hover:bg-white/25 cursor-pointer"
        >
          <Smartphone size={11 * scale} />
        </button>
      </div>

      {/* Customizable positioned Play/Pause button */}
      <button
        type="button"
        onClick={togglePlay}
        aria-label={isPlaying ? 'Pause' : 'Play'}
        className="z-20 flex items-center justify-center shadow-md cursor-pointer transition-transform duration-150 active:scale-90"
        style={{
          ...playPosStyle(),
          width: playW,
          height: playH,
          borderRadius: playR,
          backgroundColor: palette.accent,
          color: palette.activeIcon,
          border: playBorder,
        }}
      >
        {isPlaying ? (
          <Pause size={playIconSize} fill="currentColor" />
        ) : (
          <Play size={playIconSize} fill="currentColor" style={{ marginLeft: 1 }} />
        )}
      </button>

      {/* Bottom controls & seekbar */}
      <div className="relative z-10 flex flex-col gap-1">
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={(e) => cycleTrack(-1, e)}
            aria-label="Previous track"
            className="p-0.5 text-white/80 hover:text-white cursor-pointer"
          >
            <SkipBack size={13 * scale} />
          </button>
          <button
            type="button"
            onClick={(e) => cycleTrack(1, e)}
            aria-label="Next track"
            className="p-0.5 text-white/80 hover:text-white cursor-pointer"
          >
            <SkipForward size={13 * scale} />
          </button>
        </div>
        {renderSeekBar(true)}
      </div>
    </div>
  );
};
