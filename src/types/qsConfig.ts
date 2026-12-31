import { decodeBentoList, defaultFullLayout, defaultQqsLayout, BentoItem } from './bentoLayout';

export type SurfaceStyle = 'tonal' | 'outline' | 'flat';

export const SURFACE_STYLES: Array<{ id: SurfaceStyle; label: string }> = [
  { id: 'tonal', label: 'Tonal' },
  { id: 'outline', label: 'Outline' },
  { id: 'flat', label: 'Flat' },
];

export const THEME_MODE_NAMES = ['Auto', 'Dark', 'Light'] as const;

export const MEDIA_STYLE_NAMES = [
  'Pixel Squiggly',
  'Showcase',
  'Split Banner',
  'Minimal Glass',
  'Vinyl Disc',
  'Ambient Glow',
  'OxygenOS Glass',
] as const;

export const SLIDER_STYLE_NAMES = ['Capsule', 'M3 Expressive', 'OxygenOS Glass'] as const;

export const MEDIA_PLAY_BTN_POS_NAMES = [
  'Right',
  'Center',
  'Left',
  'Bot-Right',
  'Bot-Center',
  'Top-Right',
] as const;

export interface QsConfig {
  // Master / Safety
  enabled: boolean;
  crashGuardEnabled: boolean;
  microLogEnabled: boolean;
  forceBypass: boolean;
  tileOrder: string;

  // Single-swipe QQS
  showBentoQqs: boolean;
  qqsTileHeight: number;
  qqsTopPadding: number;
  qqsBottomGap: number;
  qqsShowIconRow: boolean;
  qqsCollapseEmptySpace: boolean;
  qqsRowCount: number;

  // Grid & Panel
  columns: number;
  qsRowsPerPage: number;
  qsHorizontalPaging: boolean;
  accidentalTouchGuard: boolean;
  landscapeSplitShade: boolean;
  landscapeColumns: number;
  outerPaddingH: number;
  outerPaddingTop: number;
  autoClearHeader: boolean;
  extraTopOffset: number;
  outerPaddingBottom: number;
  gapH: number;
  gapV: number;
  themeMode: number; // 0 Auto, 1 Dark, 2 Light
  panelTranslucentMode: boolean;
  transparencyIntensity: number; // 0..100
  panelTintAlpha: number; // 0..255
  panelTintColor: string;

  // Header
  showHeader: boolean;
  showHeaderDate: boolean;
  headerBottomGap: number;
  headerDateSize: number;
  headerBtnSize: number;
  headerBtnRadius: number;

  // Media Card
  showMediaCard: boolean;
  mediaStyle: number; // 0..5
  mediaArtDim: number; // 0..90
  mediaShowSeekBar: boolean;
  mediaTrimLetterbox: boolean;
  mediaPopupOnLongPress: boolean;
  mediaHeight: number;
  mediaRadius: number;
  mediaPadding: number;
  mediaBgAlpha: number;

  // Media Play/Pause Button
  mediaPlayBtnIconSize: number;
  mediaPlayBtnWidth: number;
  mediaPlayBtnHeight: number;
  mediaPlayBtnRadius: number;
  mediaPlayBtnBorderWidth: number;
  mediaPlayBtnBorderAlpha: number;
  mediaPlayBtnBorderColor: string;
  mediaPlayBtnPos: number; // 0..5
  mediaPlayBtnOffsetX: number;
  mediaPlayBtnOffsetY: number;

  // 2x1 Connectivity Pills
  pillHeight: number;
  pillRadius: number;
  pillBadgeSize: number;
  pillIconSize: number;
  pillTitleSize: number;
  pillSubtitleSize: number;
  pillShowSubtitle: boolean;

  // 1x2 Vertical Capsule Sliders
  showVerticalSliders: boolean;
  sliderStyle: number; // 0 Capsule, 1 M3 Expressive
  sliderWidthPercent: number;
  sliderHeight: number;
  sliderRadius: number;
  sliderIconSize: number;
  sliderHaptics: boolean;
  areaPressScale: boolean;
  sliderTrackAlpha: number;

  // 1x1 Icon Tiles
  tileSquareLock: boolean;
  tileHeight: number;
  tileWidthPercent: number;
  tileRadius: number;
  tileIconSize: number;
  tileShowLabel: boolean;
  tileLabelOutside: boolean;
  tileBgAlpha: number;

  // Liquid Glass / OxygenOS visual polish
  glassRimBorder: boolean;
  pillShowChevron: boolean;

  // Torch Intensity Dialog
  customTorchDialog: boolean;
  torchIntensityPercent: number;

  // Colors
  useMonetAccent: boolean;
  useAxionGlassTint: boolean;
  accentColor: string;
  activeIconColor: string;
  inactiveSurfaceColor: string;
  sliderTrackColor: string;
  primaryTextColor: string;
  secondaryTextColor: string;

  // Extra rows
  maxIconTileRows: number;

  // Custom 2D Bento layouts
  qsLayoutJson: string;
  qqsLayoutJson: string;
}

export const DEFAULT_QS_CONFIG: QsConfig = {
  enabled: true,
  crashGuardEnabled: true,
  microLogEnabled: true,
  forceBypass: false,
  tileOrder:
    'wifi,bt,cell,hotspot,battery,airplane,cast,dnd,rotation,flashlight,alarm,screenrecord,night,reduce_brightness,dark,cameratoggle,location,mictoggle',

  showBentoQqs: true,
  qqsTileHeight: 68,
  qqsTopPadding: 46,
  qqsBottomGap: 14,
  qqsShowIconRow: false,
  qqsCollapseEmptySpace: true,
  qqsRowCount: 2,

  columns: 4,
  qsRowsPerPage: 7,
  qsHorizontalPaging: true,
  accidentalTouchGuard: true,
  landscapeSplitShade: true,
  landscapeColumns: 0,
  outerPaddingH: 22,
  outerPaddingTop: 108,
  autoClearHeader: true,
  extraTopOffset: 6,
  outerPaddingBottom: 28,
  gapH: 16,
  gapV: 15,
  themeMode: 0,
  panelTranslucentMode: true,
  transparencyIntensity: 55,
  panelTintAlpha: 48,
  panelTintColor: '#0C181D',

  showHeader: true,
  showHeaderDate: false,
  headerBottomGap: 14,
  headerDateSize: 16,
  headerBtnSize: 38,
  headerBtnRadius: 999,

  showMediaCard: true,
  mediaStyle: 0,
  mediaArtDim: 42,
  mediaShowSeekBar: true,
  mediaTrimLetterbox: true,
  mediaPopupOnLongPress: true,
  mediaHeight: 167,
  mediaRadius: 28,
  mediaPadding: 16,
  mediaBgAlpha: 220,

  mediaPlayBtnIconSize: 16,
  mediaPlayBtnWidth: 34,
  mediaPlayBtnHeight: 28,
  mediaPlayBtnRadius: 9,
  mediaPlayBtnBorderWidth: 0,
  mediaPlayBtnBorderAlpha: 160,
  mediaPlayBtnBorderColor: '#FFFFFF',
  mediaPlayBtnPos: 0,
  mediaPlayBtnOffsetX: 0,
  mediaPlayBtnOffsetY: 4,

  pillHeight: 76,
  pillRadius: 999,
  pillBadgeSize: 44,
  pillIconSize: 20,
  pillTitleSize: 13,
  pillSubtitleSize: 11,
  pillShowSubtitle: true,

  showVerticalSliders: true,
  sliderStyle: 0,
  sliderWidthPercent: 78,
  sliderHeight: 175,
  sliderRadius: 999,
  sliderIconSize: 21,
  sliderHaptics: true,
  areaPressScale: true,
  sliderTrackAlpha: 225,

  tileSquareLock: true,
  tileHeight: 80,
  tileWidthPercent: 94,
  tileRadius: 999,
  tileIconSize: 22,
  tileShowLabel: false,
  tileLabelOutside: false,
  tileBgAlpha: 215,

  glassRimBorder: false,
  pillShowChevron: false,

  customTorchDialog: true,
  torchIntensityPercent: 65,

  useMonetAccent: false,
  useAxionGlassTint: false,
  accentColor: '#B7DEFA',
  activeIconColor: '#0E1A22',
  inactiveSurfaceColor: '#1A2328',
  sliderTrackColor: '#10171B',
  primaryTextColor: '#F2F7FA',
  secondaryTextColor: '#A9BBC4',

  maxIconTileRows: 4,

  qsLayoutJson: '',
  qqsLayoutJson: '',
};

export function resolveFullLayout(config: QsConfig): BentoItem[] {
  const decoded = decodeBentoList(config.qsLayoutJson);
  return decoded.length > 0 ? decoded : defaultFullLayout();
}

export function resolveQqsLayout(config: QsConfig): BentoItem[] {
  const decoded = decodeBentoList(config.qqsLayoutJson);
  return decoded.length > 0 ? decoded : defaultQqsLayout();
}

export function effectiveColumns(config: QsConfig, isLandscape: boolean): number {
  const base = Math.max(3, Math.min(5, config.columns));
  if (!isLandscape || config.landscapeSplitShade) return base;
  return config.landscapeColumns >= 6 && config.landscapeColumns <= 8
    ? config.landscapeColumns
    : Math.max(6, Math.min(8, base * 2));
}

export function isDarkResolved(config: QsConfig, systemPrefersDark: boolean): boolean {
  if (config.themeMode === 1) return true;
  if (config.themeMode === 2) return false;
  return systemPrefersDark;
}

export function effectivePanelAlpha(config: QsConfig): number {
  if (!config.panelTranslucentMode) return Math.max(0, Math.min(255, config.panelTintAlpha));
  const t = Math.max(0, Math.min(100, config.transparencyIntensity)) / 100;
  if (t >= 0.9 || config.panelTintAlpha <= 0) return 0;
  const cap = Math.max(0, Math.min(96, Math.round((1 - t) * 210)));
  return Math.min(Math.max(0, Math.min(255, config.panelTintAlpha)), cap);
}

export function effectiveSurfaceAlpha(config: QsConfig, baseAlpha: number): number {
  if (!config.panelTranslucentMode) return Math.max(40, Math.min(255, baseAlpha));
  const t = Math.max(0, Math.min(100, config.transparencyIntensity)) / 100;
  return Math.max(54, Math.min(255, Math.round(250 - t * 192)));
}

export function isValidHex(value: string): boolean {
  return /^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$/.test(value.trim());
}

export function normalizeHex(value: string, fallback: string): string {
  const clean = value.trim();
  if (!isValidHex(clean)) return fallback;
  return clean.toUpperCase();
}

export function parseConfigJsonOrNull(raw: string): QsConfig | null {
  try {
    const trimmed = raw.trim();
    if (!trimmed) return null;
    const j = JSON.parse(trimmed);
    if (!j || typeof j !== 'object' || Array.isArray(j)) return null;
    const d = DEFAULT_QS_CONFIG;
    const num = (key: string, fb: number, min: number, max: number) =>
      typeof j[key] === 'number' && Number.isFinite(j[key])
        ? Math.max(min, Math.min(max, Math.round(j[key])))
        : fb;
    const bool = (key: string, fb: boolean) => (typeof j[key] === 'boolean' ? j[key] : fb);
    const str = (key: string, fb: string) => (typeof j[key] === 'string' ? j[key] : fb);
    const hex = (key: string, fb: string) =>
      typeof j[key] === 'string' && isValidHex(j[key]) ? j[key].trim().toUpperCase() : fb;

    return {
      enabled: bool('enabled', d.enabled),
      crashGuardEnabled: bool('crashGuardEnabled', d.crashGuardEnabled),
      microLogEnabled: bool('microLogEnabled', d.microLogEnabled),
      forceBypass: bool('forceBypass', d.forceBypass),
      tileOrder: str('tileOrder', d.tileOrder),

      showBentoQqs: bool('showBentoQqs', d.showBentoQqs),
      qqsTileHeight: num('qqsTileHeight', d.qqsTileHeight, 48, 86),
      qqsTopPadding: num('qqsTopPadding', d.qqsTopPadding, 24, 96),
      qqsBottomGap: num('qqsBottomGap', d.qqsBottomGap, 0, 60),
      qqsShowIconRow: bool('qqsShowIconRow', d.qqsShowIconRow),
      qqsCollapseEmptySpace: bool('qqsCollapseEmptySpace', d.qqsCollapseEmptySpace),
      qqsRowCount: num('qqsRowCount', d.qqsRowCount, 1, 2),

      columns: num('columns', d.columns, 3, 5),
      qsRowsPerPage: num('qsRowsPerPage', d.qsRowsPerPage, 3, 7),
      qsHorizontalPaging: bool('qsHorizontalPaging', d.qsHorizontalPaging),
      accidentalTouchGuard: bool('accidentalTouchGuard', d.accidentalTouchGuard),
      landscapeSplitShade: bool('landscapeSplitShade', d.landscapeSplitShade),
      landscapeColumns:
        typeof j.landscapeColumns === 'number' && j.landscapeColumns !== 0
          ? Math.max(6, Math.min(8, Math.round(j.landscapeColumns)))
          : 0,
      outerPaddingH: num('outerPaddingH', d.outerPaddingH, 4, 36),
      outerPaddingTop: num('outerPaddingTop', d.outerPaddingTop, 0, 180),
      autoClearHeader: bool('autoClearHeader', d.autoClearHeader),
      extraTopOffset: num('extraTopOffset', d.extraTopOffset, 0, 60),
      outerPaddingBottom: num('outerPaddingBottom', d.outerPaddingBottom, 0, 80),
      gapH: num('gapH', d.gapH, 4, 28),
      gapV: num('gapV', d.gapV, 4, 28),
      themeMode: num('themeMode', d.themeMode, 0, 2),
      panelTranslucentMode: bool('panelTranslucentMode', d.panelTranslucentMode),
      transparencyIntensity: num('transparencyIntensity', d.transparencyIntensity, 0, 100),
      panelTintAlpha: num('panelTintAlpha', d.panelTintAlpha, 0, 255),
      panelTintColor: hex('panelTintColor', d.panelTintColor),

      showHeader: bool('showHeader', d.showHeader),
      showHeaderDate: bool('showHeaderDate', d.showHeaderDate),
      headerBottomGap: num('headerBottomGap', d.headerBottomGap, 4, 40),
      headerDateSize: num('headerDateSize', d.headerDateSize, 12, 26),
      headerBtnSize: num('headerBtnSize', d.headerBtnSize, 28, 56),
      headerBtnRadius: num('headerBtnRadius', d.headerBtnRadius, 0, 999),

      showMediaCard: bool('showMediaCard', d.showMediaCard),
      mediaStyle: num('mediaStyle', d.mediaStyle, 0, 6),
      mediaArtDim: num('mediaArtDim', d.mediaArtDim, 0, 90),
      mediaShowSeekBar: bool('mediaShowSeekBar', d.mediaShowSeekBar),
      mediaTrimLetterbox: bool('mediaTrimLetterbox', d.mediaTrimLetterbox),
      mediaPopupOnLongPress: bool('mediaPopupOnLongPress', d.mediaPopupOnLongPress),
      mediaHeight: num('mediaHeight', d.mediaHeight, 120, 260),
      mediaRadius: num('mediaRadius', d.mediaRadius, 0, 80),
      mediaPadding: num('mediaPadding', d.mediaPadding, 8, 30),
      mediaBgAlpha: num('mediaBgAlpha', d.mediaBgAlpha, 40, 255),

      mediaPlayBtnIconSize: num('mediaPlayBtnIconSize', d.mediaPlayBtnIconSize, 10, 28),
      mediaPlayBtnWidth: num('mediaPlayBtnWidth', d.mediaPlayBtnWidth, 24, 64),
      mediaPlayBtnHeight: num('mediaPlayBtnHeight', d.mediaPlayBtnHeight, 22, 56),
      mediaPlayBtnRadius: num('mediaPlayBtnRadius', d.mediaPlayBtnRadius, 0, 999),
      mediaPlayBtnBorderWidth: num('mediaPlayBtnBorderWidth', d.mediaPlayBtnBorderWidth, 0, 4),
      mediaPlayBtnBorderAlpha: num('mediaPlayBtnBorderAlpha', d.mediaPlayBtnBorderAlpha, 0, 255),
      mediaPlayBtnBorderColor: hex('mediaPlayBtnBorderColor', d.mediaPlayBtnBorderColor),
      mediaPlayBtnPos: num('mediaPlayBtnPos', d.mediaPlayBtnPos, 0, 5),
      mediaPlayBtnOffsetX: num('mediaPlayBtnOffsetX', d.mediaPlayBtnOffsetX, -60, 60),
      mediaPlayBtnOffsetY: num('mediaPlayBtnOffsetY', d.mediaPlayBtnOffsetY, -60, 60),

      pillHeight: num('pillHeight', d.pillHeight, 52, 120),
      pillRadius: num('pillRadius', d.pillRadius, 0, 999),
      pillBadgeSize: num('pillBadgeSize', d.pillBadgeSize, 30, 68),
      pillIconSize: num('pillIconSize', d.pillIconSize, 14, 34),
      pillTitleSize: num('pillTitleSize', d.pillTitleSize, 11, 20),
      pillSubtitleSize: num('pillSubtitleSize', d.pillSubtitleSize, 9, 16),
      pillShowSubtitle: bool('pillShowSubtitle', d.pillShowSubtitle),

      showVerticalSliders: bool('showVerticalSliders', d.showVerticalSliders),
      sliderStyle: num('sliderStyle', d.sliderStyle, 0, 2),
      sliderWidthPercent: num('sliderWidthPercent', d.sliderWidthPercent, 55, 100),
      sliderHeight: num('sliderHeight', d.sliderHeight, 120, 280),
      sliderRadius: num('sliderRadius', d.sliderRadius, 0, 999),
      sliderIconSize: num('sliderIconSize', d.sliderIconSize, 14, 34),
      sliderHaptics: bool('sliderHaptics', d.sliderHaptics),
      areaPressScale: bool('areaPressScale', d.areaPressScale),
      sliderTrackAlpha: num('sliderTrackAlpha', d.sliderTrackAlpha, 40, 255),

      tileSquareLock: bool('tileSquareLock', d.tileSquareLock),
      tileHeight: num('tileHeight', d.tileHeight, 52, 120),
      tileWidthPercent: num('tileWidthPercent', d.tileWidthPercent, 65, 100),
      tileRadius: num('tileRadius', d.tileRadius, 0, 999),
      tileIconSize: num('tileIconSize', d.tileIconSize, 14, 34),
      tileShowLabel: bool('tileShowLabel', d.tileShowLabel),
      tileLabelOutside: bool('tileLabelOutside', d.tileLabelOutside),
      tileBgAlpha: num('tileBgAlpha', d.tileBgAlpha, 40, 255),

      glassRimBorder: bool('glassRimBorder', d.glassRimBorder),
      pillShowChevron: bool('pillShowChevron', d.pillShowChevron),

      customTorchDialog: bool('customTorchDialog', d.customTorchDialog),
      torchIntensityPercent: num('torchIntensityPercent', d.torchIntensityPercent, 10, 100),

      useMonetAccent: bool('useMonetAccent', d.useMonetAccent),
      useAxionGlassTint: bool('useAxionGlassTint', d.useAxionGlassTint),
      accentColor: hex('accentColor', d.accentColor),
      activeIconColor: hex('activeIconColor', d.activeIconColor),
      inactiveSurfaceColor: hex('inactiveSurfaceColor', d.inactiveSurfaceColor),
      sliderTrackColor: hex('sliderTrackColor', d.sliderTrackColor),
      primaryTextColor: hex('primaryTextColor', d.primaryTextColor),
      secondaryTextColor: hex('secondaryTextColor', d.secondaryTextColor),

      maxIconTileRows: num('maxIconTileRows', d.maxIconTileRows, 1, 6),
      qsLayoutJson: str('qsLayoutJson', d.qsLayoutJson),
      qqsLayoutJson: str('qqsLayoutJson', d.qqsLayoutJson),
    };
  } catch {
    return null;
  }
}
