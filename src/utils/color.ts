import { effectivePanelAlpha, effectiveSurfaceAlpha, isDarkResolved, isValidHex, QsConfig } from '../types/qsConfig';

export function hexToRgb(hex: string, fallback = { r: 26, g: 35, b: 40 }): { r: number; g: number; b: number } {
  const clean = hex.trim().replace('#', '');
  if (clean.length === 3) {
    return {
      r: parseInt(clean[0] + clean[0], 16),
      g: parseInt(clean[1] + clean[1], 16),
      b: parseInt(clean[2] + clean[2], 16),
    };
  }
  if (clean.length === 6) {
    return {
      r: parseInt(clean.slice(0, 2), 16),
      g: parseInt(clean.slice(2, 4), 16),
      b: parseInt(clean.slice(4, 6), 16),
    };
  }
  if (clean.length === 8) {
    return {
      r: parseInt(clean.slice(2, 4), 16),
      g: parseInt(clean.slice(4, 6), 16),
      b: parseInt(clean.slice(6, 8), 16),
    };
  }
  return fallback;
}

export function rgbaFromHex(hex: string, alpha0to255: number): string {
  const { r, g, b } = hexToRgb(hex);
  const a = Math.max(0, Math.min(255, alpha0to255)) / 255;
  return `rgba(${r}, ${g}, ${b}, ${a.toFixed(3)})`;
}

export function isLightColor(hex: string): boolean {
  const { r, g, b } = hexToRgb(hex);
  const lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
  return lum > 0.56;
}

export interface QsPalette {
  isDark: boolean;
  panelBg: string;
  panelBase: string;
  panelAlpha: number;
  accent: string;
  activeIcon: string;
  inactiveSurface: string;
  mediaSurface: string;
  sliderTrack: string;
  primaryText: string;
  secondaryText: string;
  inactiveBadge: string;
  cutoutInactive: string;
}

export function resolveQsPalette(config: QsConfig, systemPrefersDark: boolean): QsPalette {
  const dark = isDarkResolved(config, systemPrefersDark);

  let accent = config.accentColor;
  if (config.useMonetAccent) {
    accent = dark ? '#A9CEEE' : '#1C5E8E';
  } else if (!dark && config.accentColor.toUpperCase() === '#B7DEFA') {
    accent = '#1B6EA5';
  } else if (!isValidHex(accent)) {
    accent = dark ? '#B7DEFA' : '#1B6EA5';
  }

  const activeIcon =
    !config.useMonetAccent && isValidHex(config.activeIconColor) && config.activeIconColor !== '#0E1A22'
      ? config.activeIconColor
      : isLightColor(accent)
        ? '#0E1A22'
        : '#FFFFFF';

  const panelBase = dark
    ? isValidHex(config.panelTintColor)
      ? config.panelTintColor
      : '#0C181D'
    : config.panelTintColor.toUpperCase() === '#0C181D'
      ? '#EAF0F5'
      : config.panelTintColor;

  const panelAlpha = effectivePanelAlpha(config);
  const tileAlpha = effectiveSurfaceAlpha(config, config.tileBgAlpha);
  const mediaAlpha = effectiveSurfaceAlpha(config, config.mediaBgAlpha);
  const trackAlpha = effectiveSurfaceAlpha(config, config.sliderTrackAlpha);

  const isGlassWhite =
    config.inactiveSurfaceColor.toUpperCase() === '#FFFFFF' && !config.useAxionGlassTint;

  const glassBase = config.useAxionGlassTint
    ? dark
      ? '#0E1113'
      : '#F7F9FA'
    : dark
      ? isValidHex(config.inactiveSurfaceColor)
        ? config.inactiveSurfaceColor
        : '#1A2328'
      : '#FFFFFF';

  const inactiveSurface = isGlassWhite
    ? dark
      ? 'rgba(255, 255, 255, 0.13)'
      : 'rgba(255, 255, 255, 0.62)'
    : rgbaFromHex(glassBase, config.useAxionGlassTint ? Math.max(54, Math.min(210, tileAlpha)) : tileAlpha);

  const mediaSurface = isGlassWhite
    ? dark
      ? 'rgba(20, 24, 30, 0.68)'
      : 'rgba(255, 255, 255, 0.68)'
    : rgbaFromHex(glassBase, mediaAlpha);

  const isSliderGlassWhite =
    config.sliderTrackColor.toUpperCase() === '#FFFFFF' || config.sliderStyle === 2;

  const sliderBase = config.useAxionGlassTint && config.sliderStyle === 1
    ? glassBase
    : dark
      ? isValidHex(config.sliderTrackColor)
        ? config.sliderTrackColor
        : '#10171B'
      : '#D9E3EA';
  const sliderTrack = isSliderGlassWhite
    ? dark
      ? 'rgba(255, 255, 255, 0.15)'
      : 'rgba(20, 28, 38, 0.13)'
    : rgbaFromHex(sliderBase, trackAlpha);

  const primaryText = dark
    ? config.primaryTextColor.toUpperCase() === '#111C22'
      ? '#F2F7FA'
      : config.primaryTextColor
    : config.primaryTextColor.toUpperCase() === '#F2F7FA' || config.primaryTextColor.toUpperCase() === '#FFFFFF'
      ? '#181C20'
      : config.primaryTextColor;

  const secondaryText = dark
    ? config.secondaryTextColor
    : config.secondaryTextColor.toUpperCase() === '#A9BBC4' || config.secondaryTextColor.toUpperCase() === '#D0D6DE'
      ? '#4A5562'
      : config.secondaryTextColor;

  const inactiveBadge = dark ? 'rgba(255,255,255,0.12)' : 'rgba(17,28,34,0.08)';
  const cutoutInactive = dark ? '#2A353B' : '#DCE5EC';

  return {
    isDark: dark,
    panelBg: rgbaFromHex(panelBase, panelAlpha),
    panelBase,
    panelAlpha,
    accent,
    activeIcon,
    inactiveSurface,
    mediaSurface,
    sliderTrack,
    primaryText,
    secondaryText,
    inactiveBadge,
    cutoutInactive,
  };
}
