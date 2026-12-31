import React, { useMemo, useState } from 'react';
import { Bell, BellOff, ChevronRight, MoreVertical, Pencil, Settings, Sun, Vibrate, Volume2, VolumeX } from 'lucide-react';
import {
  friendlyName,
  isAutoBrightnessItem,
  isBrightnessItem,
  isMediaItem,
  isRingerItem,
  isSliderItem,
  isVolumeItem,
  isVolumeMuteItem,
  isWidgetItem,
  packBentoGrid,
  packBentoPaged,
  PackedBentoGrid,
  canonicalKey,
  BentoItem,
} from '../types/bentoLayout';
import { effectiveColumns, QsConfig, resolveFullLayout, resolveQqsLayout } from '../types/qsConfig';
import { resolveQsPalette, rgbaFromHex } from '../utils/color';
import { MediaCard } from './MediaCard';
import { TileIcon } from './TileIcon';

const DARK_WALLPAPER = '/src/assets/images/wallpaper_dark_abstract_1798731691534.jpg';
const LIGHT_WALLPAPER = '/src/assets/images/wallpaper_light_minimal_1798731693099.jpg';

const SAMPLE_SUBTITLES: Record<string, string> = {
  wifi: 'Studio 5G',
  bt: 'Pixel Buds Pro',
  cell: '5G · Full',
  hotspot: 'Off',
  flashlight: 'Off',
  dnd: 'Off',
  dark: 'On',
};

interface BentoPreviewProps {
  config: QsConfig;
  systemPrefersDark: boolean;
  previewQqs: boolean;
  previewLandscape: boolean;
  onEditTiles?: () => void;
  onOpenSettings?: () => void;
  onOpenMediaPopup?: () => void;
  compactScale?: number;
}

export const BentoPreview: React.FC<BentoPreviewProps> = ({
  config,
  systemPrefersDark,
  previewQqs,
  previewLandscape,
  onEditTiles,
  onOpenSettings,
  onOpenMediaPopup,
  compactScale = 1,
}) => {
  const palette = useMemo(
    () => resolveQsPalette(config, systemPrefersDark),
    [config, systemPrefersDark]
  );

  const [activeTiles, setActiveTiles] = useState<Record<string, boolean>>({
    wifi: true,
    bt: true,
    dark: true,
    rotation: false,
    flashlight: false,
    dnd: false,
    airplane: false,
    battery: false,
    location: true,
  });
  const [volume, setVolume] = useState(64);
  const [brightness, setBrightness] = useState(72);
  const [ringer, setRinger] = useState(2); // 0 silent, 1 vibrate, 2 ring
  const [autoBright, setAutoBright] = useState(true);
  const [muted, setMuted] = useState(false);
  const [pageIdx, setPageIdx] = useState(0);
  const [wallError, setWallError] = useState(false);

  const cols = effectiveColumns(config, previewLandscape);
  const isSplitLand = previewLandscape && config.landscapeSplitShade;

  const activeItems = useMemo<BentoItem[]>(() => {
    if (previewQqs) {
      const base = resolveQqsLayout(config);
      if (!config.qqsShowIconRow) return base;
      const used = new Set(base.map((i) => canonicalKey(i.id)));
      const extras = config.tileOrder
        .split(',')
        .map((s) => s.trim())
        .filter((s) => s && !used.has(canonicalKey(s)))
        .slice(0, cols)
        .map((id) => ({ id, colSpan: 1, rowSpan: 1 }));
      return [...base, ...extras];
    }
    const raw = resolveFullLayout(config).filter((item) => {
      if (isMediaItem(item)) return config.showMediaCard;
      if (isSliderItem(item)) return config.showVerticalSliders;
      return true;
    });
    return raw;
  }, [config, previewQqs, cols]);

  const usePaged = !previewQqs && !previewLandscape && config.qsHorizontalPaging;
  const pagedList = useMemo<PackedBentoGrid[]>(() => {
    if (usePaged) return packBentoPaged(activeItems, cols, config.qsRowsPerPage);
    return [packBentoGrid(activeItems, cols)];
  }, [activeItems, cols, config.qsRowsPerPage, usePaged]);

  const safePageIdx = Math.min(pageIdx, Math.max(0, pagedList.length - 1));
  const currentGrid = pagedList[safePageIdx];

  const scale = (previewLandscape ? 0.62 : 0.78) * compactScale;
  const padH = Math.max(10, Math.round((previewLandscape ? Math.min(16, config.outerPaddingH) : config.outerPaddingH) * scale));
  const gapH = Math.max(6, Math.round((previewLandscape ? Math.min(12, config.gapH) : config.gapH) * scale));
  const gapV = Math.max(6, Math.round((previewLandscape ? Math.min(12, config.gapV) : config.gapV) * scale));
  const baseRowH = Math.max(
    42,
    Math.round((previewQqs ? config.qqsTileHeight : config.tileSquareLock ? 66 : config.tileHeight) * scale)
  );

  const toggleTile = (id: string) => {
    if (isAutoBrightnessItem({ id, colSpan: 1, rowSpan: 1 })) {
      setAutoBright((v) => !v);
      return;
    }
    if (isVolumeMuteItem({ id, colSpan: 1, rowSpan: 1 })) {
      setMuted((v) => !v);
      return;
    }
    setActiveTiles((prev) => ({ ...prev, [id]: !prev[id] }));
  };

  const renderTileOrWidget = (item: BentoItem, colSpan: number, rowSpan: number) => {
    const st = item.style;
    const isActive = isAutoBrightnessItem(item)
      ? autoBright
      : isVolumeMuteItem(item)
        ? muted
        : !!activeTiles[item.id];

    const resolvedRadius =
      st?.radiusDp !== undefined && st.radiusDp >= 0
        ? st.radiusDp >= 999
          ? 999
          : Math.round(st.radiusDp * scale)
        : isMediaItem(item)
          ? Math.round(config.mediaRadius * scale)
          : isSliderItem(item)
            ? config.sliderRadius >= 999
              ? 999
              : Math.round(config.sliderRadius * scale)
            : colSpan >= 2 && rowSpan === 1
              ? config.pillRadius >= 999
                ? 999
                : Math.round(config.pillRadius * scale)
              : config.tileRadius >= 999
                ? 999
                : Math.round(config.tileRadius * scale);

    const rimBorder = config.glassRimBorder
      ? palette.isDark
        ? '1px solid rgba(255,255,255,0.12)'
        : '1px solid rgba(255,255,255,0.65)'
      : undefined;

    const customBorder =
      st?.borderWidthDp && st.borderWidthDp > 0
        ? `${Math.max(1, st.borderWidthDp * scale)}px solid ${st.borderHex || palette.accent}`
        : isActive && config.glassRimBorder
          ? '1px solid rgba(255,255,255,0.18)'
          : rimBorder;

    const bgColor = isActive
      ? st?.activeBgHex || palette.accent
      : st?.inactiveBgHex
        ? rgbaFromHex(st.inactiveBgHex, st.bgAlpha !== undefined && st.bgAlpha >= 0 ? st.bgAlpha : config.tileBgAlpha)
        : st?.bgAlpha !== undefined && st.bgAlpha >= 0
          ? rgbaFromHex(palette.isDark ? '#1A2328' : '#FFFFFF', st.bgAlpha)
          : palette.inactiveSurface;

    const iconColor = isActive
      ? st?.activeIconHex || palette.activeIcon
      : st?.inactiveIconHex || palette.primaryText;

    // Media Player
    if (isMediaItem(item)) {
      return (
        <MediaCard
          config={config}
          palette={palette}
          colSpan={colSpan}
          rowSpan={rowSpan}
          scale={scale}
          borderRadius={resolvedRadius}
          customBg={st?.inactiveBgHex ? bgColor : undefined}
          customBorder={customBorder}
          onExpandPopup={onOpenMediaPopup}
        />
      );
    }

    // Volume / Brightness Slider
    if (isSliderItem(item)) {
      const isVol = isVolumeItem(item);
      const val = isVol ? (muted ? 0 : volume) : brightness;
      const setVal = (next: number) => {
        if (isVol) {
          setMuted(false);
          setVolume(next);
        } else {
          setBrightness(next);
        }
      };
      const isVertical = rowSpan > colSpan;
      const isExpressive = config.sliderStyle === 1;
      const isOxygenGlass = config.sliderStyle === 2;
      const trackBg = st?.inactiveBgHex ? bgColor : palette.sliderTrack;
      const iconPx = Math.max(12, Math.round((st?.iconSizeDp && st.iconSizeDp > 0 ? st.iconSizeDp : config.sliderIconSize) * scale));
      const fillColor = isOxygenGlass
        ? palette.isDark
          ? 'rgba(255, 255, 255, 0.92)'
          : 'rgba(255, 255, 255, 0.96)'
        : palette.accent;
      const filledIconColor = isOxygenGlass ? '#1C1C1E' : palette.activeIcon;
      const emptyIconColor = isOxygenGlass
        ? palette.isDark
          ? 'rgba(255,255,255,0.88)'
          : '#1C1C1E'
        : palette.primaryText;

      const handlePointer = (e: React.MouseEvent<HTMLDivElement>) => {
        const rect = e.currentTarget.getBoundingClientRect();
        if (isVertical) {
          const pct = Math.round(((rect.bottom - e.clientY) / rect.height) * 100);
          setVal(Math.max(4, Math.min(100, pct)));
        } else {
          const pct = Math.round(((e.clientX - rect.left) / rect.width) * 100);
          setVal(Math.max(4, Math.min(100, pct)));
        }
      };

      return (
        <div
          onClick={handlePointer}
          className="relative flex h-full w-full items-center justify-center overflow-hidden select-none cursor-pointer transition-transform duration-150 active:scale-[0.97]"
          style={{
            borderRadius: resolvedRadius,
            backgroundColor: isExpressive ? 'transparent' : trackBg,
            border: customBorder || 'none',
            backdropFilter: !isExpressive && config.panelTranslucentMode ? 'blur(18px)' : undefined,
            WebkitBackdropFilter: !isExpressive && config.panelTranslucentMode ? 'blur(18px)' : undefined,
          }}
          title={`${isVol ? 'Volume' : 'Brightness'}: ${val}%`}
        >
          {isExpressive ? (
            isVertical ? (
              <div className="relative flex h-full w-[58%] flex-col items-center justify-end py-1.5">
                <div className="absolute inset-x-0 top-1.5 rounded-full" style={{ height: `calc(${100 - val}% - 6px)`, backgroundColor: trackBg }} />
                <div className="w-full rounded-full transition-all duration-100" style={{ height: `${val}%`, backgroundColor: palette.accent }} />
                <div
                  className="pointer-events-none absolute left-1/2 -translate-x-1/2 rounded-full"
                  style={{ bottom: `calc(${val}% - 2px)`, width: '115%', height: 4, backgroundColor: palette.accent }}
                />
                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    if (isVol) setMuted((m) => !m);
                    else setAutoBright((a) => !a);
                  }}
                  aria-label={isVol ? 'Toggle mute' : 'Toggle auto brightness'}
                  className="relative z-10 mt-1 flex items-center justify-center cursor-pointer"
                  style={{ color: val > 22 ? palette.activeIcon : palette.primaryText }}
                >
                  {isVol ? (muted ? <VolumeX size={iconPx} /> : <Volume2 size={iconPx} />) : <Sun size={iconPx} />}
                </button>
              </div>
            ) : (
              <div className="relative flex h-full w-full items-center px-2">
                <div
                  className="relative h-[68%] flex items-center rounded-full transition-all duration-100"
                  style={{ width: `${val}%`, backgroundColor: palette.accent }}
                >
                  <button
                    type="button"
                    onClick={(e) => {
                      e.stopPropagation();
                      if (isVol) setMuted((m) => !m);
                      else setAutoBright((a) => !a);
                    }}
                    aria-label={isVol ? 'Toggle mute' : 'Toggle auto brightness'}
                    className="ml-2.5 flex items-center justify-center cursor-pointer"
                    style={{ color: palette.activeIcon }}
                  >
                    {isVol ? (muted ? <VolumeX size={iconPx} /> : <Volume2 size={iconPx} />) : <Sun size={iconPx} />}
                  </button>
                </div>
                <div
                  className="pointer-events-none mx-1 h-[90%] w-1 rounded-full shrink-0"
                  style={{ backgroundColor: palette.accent }}
                />
                <div className="h-[34%] flex-1 rounded-full" style={{ backgroundColor: trackBg }} />
              </div>
            )
          ) : (
            <>
              <div
                className="absolute transition-all duration-100"
                style={
                  isVertical
                    ? { inset: 'auto 0 0 0', height: `${val}%`, backgroundColor: fillColor }
                    : { inset: '0 auto 0 0', width: `${val}%`, backgroundColor: fillColor }
                }
              />
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  if (isVol) setMuted((m) => !m);
                  else setAutoBright((a) => !a);
                }}
                aria-label={isVol ? 'Toggle mute' : 'Toggle auto brightness'}
                className={`relative z-10 flex items-center justify-center cursor-pointer ${
                  isVertical ? 'mt-auto mb-3' : 'mr-auto ml-3.5'
                }`}
                style={{
                  color: (isVertical ? val > 18 : val > 14) ? filledIconColor : emptyIconColor,
                }}
              >
                {isVol ? (muted ? <VolumeX size={iconPx} /> : <Volume2 size={iconPx} />) : <Sun size={iconPx} />}
              </button>
              {!isVertical && (
                <span
                  className="relative z-10 ml-auto mr-3.5 font-mono-num text-[11px] font-medium"
                  style={{ color: val > 85 ? filledIconColor : isOxygenGlass ? emptyIconColor : palette.secondaryText }}
                >
                  {val}%
                </span>
              )}
            </>
          )}
        </div>
      );
    }

    // 3-Way Ringer Mode Pill Slider
    if (isRingerItem(item)) {
      const modes = [
        { id: 0, label: 'Silent', Icon: BellOff },
        { id: 1, label: 'Vibrate', Icon: Vibrate },
        { id: 2, label: 'Ring', Icon: Bell },
      ];
      return (
        <div
          className="relative flex h-full w-full items-center p-1 select-none"
          style={{
            borderRadius: resolvedRadius,
            backgroundColor: palette.inactiveSurface,
            border: customBorder || 'none',
            backdropFilter: config.panelTranslucentMode ? 'blur(16px)' : undefined,
          }}
        >
          {modes.map((m) => {
            const sel = ringer === m.id;
            const Icon = m.Icon;
            return (
              <button
                key={m.id}
                type="button"
                onClick={() => setRinger(m.id)}
                className="flex h-full flex-1 items-center justify-center gap-1 rounded-full transition-all duration-150 cursor-pointer"
                style={{
                  backgroundColor: sel ? palette.accent : 'transparent',
                  color: sel ? palette.activeIcon : palette.primaryText,
                }}
              >
                <Icon size={Math.max(13, 15 * scale)} />
                {colSpan >= 3 && (
                  <span className="font-medium truncate" style={{ fontSize: 10.5 * scale }}>
                    {m.label}
                  </span>
                )}
              </button>
            );
          })}
        </div>
      );
    }

    // Regular Tile (2x1 pill or 1x1 circle/squircle)
    const label = st?.customLabel || friendlyName(item.id);
    const showLabel =
      st?.showLabel === 1 ? true : st?.showLabel === 0 ? false : config.tileShowLabel;
    const showSub =
      st?.showSubtitle === 1 ? true : st?.showSubtitle === 0 ? false : config.pillShowSubtitle;
    const subText = isActive ? SAMPLE_SUBTITLES[item.id] || 'On' : 'Off';
    const iconPx = Math.max(
      12,
      Math.round((st?.iconSizeDp && st.iconSizeDp > 0 ? st.iconSizeDp : colSpan >= 2 ? config.pillIconSize : config.tileIconSize) * scale)
    );
    const badgePx = Math.max(
      24,
      Math.round((st?.badgeSizeDp && st.badgeSizeDp > 0 ? st.badgeSizeDp : config.pillBadgeSize) * scale)
    );
    const isPill = colSpan >= 2 && rowSpan === 1;
    const hasChevron =
      config.pillShowChevron && ['wifi', 'bt', 'cell', 'controls'].includes(canonicalKey(item.id));
    const displayLabel = item.id === 'controls' && config.pillShowChevron ? 'Device controls' : label;

    if (isPill) {
      return (
        <div className="flex h-full w-full items-center">
          <button
            type="button"
            onClick={() => toggleTile(item.id)}
            className={`flex w-full items-center gap-2 px-2 text-left select-none cursor-pointer transition-all duration-150 ${
              config.areaPressScale ? 'active:scale-[0.95]' : ''
            }`}
            style={{
              height: config.tileLabelOutside && config.tileShowLabel ? `${Math.round(baseRowH * 0.96)}px` : '100%',
              borderRadius: resolvedRadius,
              backgroundColor: bgColor,
              border: customBorder || 'none',
              backdropFilter: config.panelTranslucentMode ? 'blur(18px)' : undefined,
              WebkitBackdropFilter: config.panelTranslucentMode ? 'blur(18px)' : undefined,
              paddingLeft: Math.max(8, Math.round(10 * scale)),
              paddingRight: Math.max(10, Math.round(12 * scale)),
            }}
          >
            <span
              className="flex shrink-0 items-center justify-center rounded-full"
              style={{
                width: Math.min(badgePx, Math.round(baseRowH * 0.68)),
                height: Math.min(badgePx, Math.round(baseRowH * 0.68)),
                backgroundColor: isActive
                  ? config.glassRimBorder
                    ? 'rgba(255,255,255,0.22)'
                    : 'rgba(0,0,0,0.12)'
                  : palette.inactiveBadge,
                color: iconColor,
              }}
            >
              <TileIcon id={item.id} size={iconPx} />
            </span>
            <div className="min-w-0 flex-1">
              <div
                className="truncate font-semibold leading-tight"
                style={{
                  fontSize: Math.max(10.5, (st?.titleSizeSp && st.titleSizeSp > 0 ? st.titleSizeSp : config.pillTitleSize) * scale),
                  color: isActive ? palette.activeIcon : palette.primaryText,
                }}
              >
                {displayLabel}
              </div>
              {showSub && (
                <div
                  className="truncate leading-tight mt-0.5"
                  style={{
                    fontSize: Math.max(8.5, (st?.subtitleSizeSp && st.subtitleSizeSp > 0 ? st.subtitleSizeSp : config.pillSubtitleSize) * scale),
                    color: isActive ? palette.activeIcon : palette.secondaryText,
                    opacity: isActive ? 0.85 : 0.78,
                  }}
                >
                  {item.id === 'controls' ? 'My Devices · 3 online' : subText}
                </div>
              )}
            </div>
            {hasChevron && (
              <ChevronRight
                size={Math.max(13, 15 * scale)}
                className="shrink-0 opacity-65"
                style={{ color: isActive ? palette.activeIcon : palette.secondaryText }}
              />
            )}
          </button>
        </div>
      );
    }

    // 1x1 Tile with optional label OUTSIDE below the circle (authentic OxygenOS 16)
    if (showLabel && config.tileLabelOutside) {
      return (
        <button
          type="button"
          onClick={() => toggleTile(item.id)}
          className={`flex h-full w-full flex-col items-center justify-center gap-1 select-none cursor-pointer transition-all duration-150 ${
            config.areaPressScale ? 'active:scale-[0.93]' : ''
          }`}
          title={label}
        >
          <span
            className="flex aspect-square items-center justify-center transition-colors duration-150"
            style={{
              height: `calc(100% - ${Math.max(14, Math.round(16 * scale))}px)`,
              maxWidth: '100%',
              borderRadius: resolvedRadius,
              backgroundColor: bgColor,
              border: customBorder || 'none',
              backdropFilter: config.panelTranslucentMode ? 'blur(18px)' : undefined,
              WebkitBackdropFilter: config.panelTranslucentMode ? 'blur(18px)' : undefined,
            }}
          >
            <TileIcon id={item.id} size={Math.max(14, Math.round(iconPx * 0.96))} style={{ color: iconColor }} />
          </span>
          <span
            className="max-w-full truncate font-medium leading-none"
            style={{
              fontSize: Math.max(8.5, 9.8 * scale),
              color: palette.primaryText,
              opacity: 0.9,
            }}
          >
            {label}
          </span>
        </button>
      );
    }

    return (
      <button
        type="button"
        onClick={() => toggleTile(item.id)}
        className={`flex h-full w-full flex-col items-center justify-center gap-1 select-none cursor-pointer transition-all duration-150 ${
          config.areaPressScale ? 'active:scale-[0.92]' : ''
        }`}
        style={{
          borderRadius: resolvedRadius,
          backgroundColor: bgColor,
          border: customBorder || 'none',
          backdropFilter: config.panelTranslucentMode ? 'blur(16px)' : undefined,
          padding: 4,
        }}
        title={label}
      >
        <TileIcon id={item.id} size={iconPx} style={{ color: iconColor }} />
        {showLabel && (
          <span
            className="max-w-full truncate px-1 font-medium leading-none"
            style={{
              fontSize: Math.max(8, 9.5 * scale),
              color: isActive ? palette.activeIcon : palette.primaryText,
            }}
          >
            {label}
          </span>
        )}
      </button>
    );
  };

  return (
    <div
      className="relative w-full overflow-hidden rounded-[20px]"
      style={{
        minHeight: previewLandscape ? 230 : 180,
      }}
    >
      {/* Underlying wallpaper for frosted glass blur */}
      {!wallError ? (
        <img
          src={palette.isDark ? DARK_WALLPAPER : LIGHT_WALLPAPER}
          alt="Device wallpaper backdrop"
          referrerPolicy="no-referrer"
          onError={() => setWallError(true)}
          className="absolute inset-0 h-full w-full object-cover"
        />
      ) : (
        <div
          className="absolute inset-0"
          style={{
            background: palette.isDark
              ? 'radial-gradient(circle at 20% 20%, #243b55 0%, #141e30 55%, #0c1015 100%)'
              : 'radial-gradient(circle at 80% 10%, #d4e8fb 0%, #eef3f8 55%, #d6e2ec 100%)',
          }}
        />
      )}

      {/* Panel scrim tint */}
      <div
        className="relative z-10 w-full h-full transition-colors duration-200"
        style={{
          backgroundColor: palette.panelBg,
          backdropFilter: config.panelTranslucentMode ? `blur(${Math.round(config.transparencyIntensity * 0.24)}px)` : 'none',
          WebkitBackdropFilter: config.panelTranslucentMode ? `blur(${Math.round(config.transparencyIntensity * 0.24)}px)` : 'none',
          paddingLeft: padH,
          paddingRight: padH,
          paddingTop: Math.max(12, Math.round(14 * scale)),
          paddingBottom: Math.max(12, Math.round(16 * scale)),
        }}
      >
        {/* Header Row */}
        {!previewQqs && config.showHeader && (
          <div
            className="flex items-center justify-between"
            style={{ marginBottom: Math.max(8, Math.round(config.headerBottomGap * scale)) }}
          >
            <div className="flex flex-col leading-tight">
              <span
                className="font-semibold tracking-tight font-mono-num"
                style={{
                  fontSize: Math.max(12, (config.headerDateSize + 1) * scale),
                  color: palette.primaryText,
                }}
              >
                {config.showHeaderDate ? '09:41' : 'Quick Settings'}
              </span>
              {config.showHeaderDate && (
                <span
                  className="text-[10px] opacity-75"
                  style={{ color: palette.secondaryText }}
                >
                  Thu, 31 Dec
                </span>
              )}
            </div>
            <div className="flex items-center gap-1.5">
              {[
                { Icon: Pencil, label: 'Edit tiles', action: onEditTiles },
                { Icon: Settings, label: 'Settings', action: onOpenSettings },
                { Icon: MoreVertical, label: 'More', action: undefined },
              ].map(({ Icon, label, action }) => (
                <button
                  key={label}
                  type="button"
                  onClick={action}
                  aria-label={label}
                  className="flex items-center justify-center transition-colors duration-150 cursor-pointer hover:opacity-90"
                  style={{
                    width: Math.max(24, Math.round(config.headerBtnSize * scale)),
                    height: Math.max(24, Math.round(config.headerBtnSize * scale)),
                    borderRadius: config.headerBtnRadius >= 999 ? 999 : Math.round(config.headerBtnRadius * scale),
                    backgroundColor: palette.inactiveSurface,
                    color: palette.primaryText,
                  }}
                >
                  <Icon size={Math.max(12, Math.round(15 * scale))} />
                </button>
              ))}
            </div>
          </div>
        )}

        {/* Main Bento Grid + Optional Split-Shade Notifications */}
        <div className={isSplitLand ? 'grid grid-cols-2 gap-4 items-start' : 'w-full'}>
          <div>
            <div
              className="grid"
              style={{
                gridTemplateColumns: `repeat(${cols}, minmax(0, 1fr))`,
                gridAutoRows: `${config.tileLabelOutside && config.tileShowLabel ? Math.round(baseRowH * 1.18) : baseRowH}px`,
                columnGap: `${gapH}px`,
                rowGap: `${gapV}px`,
              }}
            >
              {currentGrid.placements.map((p) => (
                <div
                  key={`${p.item.id}-${p.index}`}
                  style={{
                    gridColumn: `${p.col + 1} / span ${p.colSpan}`,
                    gridRow: `${p.row + 1} / span ${p.rowSpan}`,
                  }}
                >
                  {renderTileOrWidget(p.item, p.colSpan, p.rowSpan)}
                </div>
              ))}
            </div>

            {/* Pagination dots */}
            {usePaged && pagedList.length > 1 && (
              <div className="mt-3 flex items-center justify-center gap-1.5">
                {pagedList.map((_, idx) => (
                  <button
                    key={idx}
                    type="button"
                    onClick={() => setPageIdx(idx)}
                    aria-label={`Page ${idx + 1}`}
                    className="h-1.5 rounded-full transition-all duration-200 cursor-pointer"
                    style={{
                      width: idx === safePageIdx ? 18 : 6,
                      backgroundColor: idx === safePageIdx ? palette.accent : palette.secondaryText,
                      opacity: idx === safePageIdx ? 1 : 0.45,
                    }}
                  />
                ))}
              </div>
            )}
          </div>

          {isSplitLand && (
            <div className="flex flex-col gap-2.5 pt-1">
              {[
                { app: 'Messages', title: 'Alex Rivera', body: 'Sending over the updated preset JSON in a minute.' },
                { app: 'Calendar', title: 'Design review', body: 'Starts at 10:30 · Room 4B' },
                { app: 'System', title: 'QS Studio', body: 'Split-shade preview active' },
              ].map((n) => (
                <div
                  key={n.title}
                  className="rounded-2xl px-3.5 py-2.5"
                  style={{
                    backgroundColor: palette.inactiveSurface,
                    backdropFilter: config.panelTranslucentMode ? 'blur(16px)' : undefined,
                  }}
                >
                  <div className="flex items-center justify-between text-[10px]" style={{ color: palette.secondaryText }}>
                    <span className="font-medium">{n.app}</span>
                    <span>Now</span>
                  </div>
                  <div className="mt-0.5 text-[11.5px] font-semibold" style={{ color: palette.primaryText }}>
                    {n.title}
                  </div>
                  <div className="truncate text-[10.5px]" style={{ color: palette.secondaryText }}>
                    {n.body}
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
