// TypeScript port of BentoLayout.kt — TileStyle, BentoItem, BentoGridPacker

export interface TileStyle {
  customLabel?: string;
  showLabel?: number;       // -1 inherit, 0 hide, 1 show
  showSubtitle?: number;    // -1 inherit, 0 hide, 1 show
  radiusDp?: number;        // -1 inherit, 0..999 (999 = circle/pill)
  iconSizeDp?: number;      // -1 inherit, 12..38
  badgeSizeDp?: number;     // -1 inherit, 26..68
  titleSizeSp?: number;     // -1 inherit, 8..22
  subtitleSizeSp?: number;  // -1 inherit, 8..18
  activeBgHex?: string;
  inactiveBgHex?: string;
  activeIconHex?: string;
  inactiveIconHex?: string;
  bgAlpha?: number;         // -1 inherit, 0..255
  borderWidthDp?: number;   // 0 none, 1..4 custom border
  borderHex?: string;
  page?: number;            // -1 auto-pack, 0..4 preferred page index
}

export interface BentoItem {
  id: string;
  colSpan: number;
  rowSpan: number;
  style?: TileStyle;
}

export interface PackedBentoItem {
  item: BentoItem;
  index: number;
  col: number;
  row: number;
  colSpan: number;
  rowSpan: number;
}

export interface PackedBentoGrid {
  columns: number;
  totalRows: number;
  placements: PackedBentoItem[];
}

export const ID_MEDIA = 'media';
export const ID_VOLUME = 'slider_volume';
export const ID_BRIGHTNESS = 'slider_brightness';
export const ID_RINGER = 'control:ringer';
export const ID_AUTO_BRIGHTNESS = 'control:auto_brightness';
export const ID_VOLUME_MUTE = 'control:volume_mute';

export const isMediaItem = (item: BentoItem) => item.id === ID_MEDIA;
export const isVolumeItem = (item: BentoItem) => item.id === ID_VOLUME;
export const isBrightnessItem = (item: BentoItem) => item.id === ID_BRIGHTNESS;
export const isRingerItem = (item: BentoItem) => item.id === ID_RINGER;
export const isAutoBrightnessItem = (item: BentoItem) => item.id === ID_AUTO_BRIGHTNESS;
export const isVolumeMuteItem = (item: BentoItem) => item.id === ID_VOLUME_MUTE;
export const isSliderItem = (item: BentoItem) => isVolumeItem(item) || isBrightnessItem(item);
export const isWidgetItem = (item: BentoItem) =>
  isMediaItem(item) || isSliderItem(item) || isRingerItem(item) || isAutoBrightnessItem(item) || isVolumeMuteItem(item);

export function allowedSizesFor(item: BentoItem): Array<[number, number]> {
  if (isMediaItem(item)) return [[1, 1], [2, 1], [1, 2], [2, 2], [4, 1], [4, 2]];
  if (isSliderItem(item)) return [[1, 1], [2, 1], [1, 2], [2, 2], [4, 1]];
  if (isRingerItem(item)) return [[2, 1], [3, 1], [4, 1]];
  if (isAutoBrightnessItem(item) || isVolumeMuteItem(item)) return [[1, 1], [2, 1]];
  return [[1, 1], [2, 1], [1, 2], [2, 2]];
}

export function canonicalKey(id: string): string {
  const s = id.toLowerCase().trim();
  switch (s) {
    case 'internet':
    case 'wifi':
      return 'wifi';
    case 'bluetooth':
    case 'bt':
      return 'bt';
    case 'datasaver':
    case 'saver':
      return 'saver';
    case 'devicecontrols':
    case 'controls':
      return 'controls';
    case 'qr':
    case 'qr_code_scanner':
      return 'qr_code_scanner';
    case 'modes':
    case 'dnd':
      return 'dnd';
    default:
      if (s.startsWith('custom(')) {
        const parts = s.split('.');
        const cls = (parts[parts.length - 1] || '').replace(/\)$/, '');
        return cls ? `custom_cls:${cls}` : s;
      }
      return s;
  }
}

export function friendlyName(id: string): string {
  switch (id.toLowerCase()) {
    case ID_MEDIA: return 'Media Player';
    case ID_VOLUME: return 'Volume Slider';
    case ID_BRIGHTNESS: return 'Brightness Slider';
    case ID_RINGER: return 'Ringer Mode';
    case ID_AUTO_BRIGHTNESS: return 'Auto Brightness';
    case ID_VOLUME_MUTE: return 'Volume Mute';
    case 'wifi': return 'Wi-Fi';
    case 'internet': return 'Internet';
    case 'bt':
    case 'bluetooth': return 'Bluetooth';
    case 'cell': return 'Mobile data';
    case 'hotspot': return 'Hotspot';
    case 'battery': return 'Battery saver';
    case 'airplane': return 'Aeroplane mode';
    case 'cast': return 'Cast';
    case 'dnd':
    case 'modes': return 'Modes / DND';
    case 'rotation': return 'Auto-rotate';
    case 'flashlight': return 'Torch';
    case 'alarm': return 'Alarm';
    case 'screenrecord':
    case 'screen_record': return 'Screen record';
    case 'night': return 'Night light';
    case 'reduce_brightness': return 'Extra dim';
    case 'dark': return 'Dark theme';
    case 'auto_brightness': return 'Auto brightness';
    case 'cameratoggle': return 'Camera access';
    case 'mictoggle': return 'Mic access';
    case 'location': return 'Location';
    case 'saver':
    case 'datasaver': return 'Data saver';
    case 'sync': return 'Sync';
    case 'controls':
    case 'devicecontrols': return 'Device controls';
    case 'wallet': return 'Wallet';
    case 'qr':
    case 'qr_code_scanner': return 'QR scanner';
    case 'sound': return 'Sound';
    case 'nfc': return 'NFC';
    default: {
      if (id.startsWith('custom(')) {
        const parts = id.split('.');
        const cls = (parts[parts.length - 1] || '').replace(/\)$/, '').replace(/TileService$/, '');
        if (/vqe/i.test(cls)) return 'Message Enhancer';
        if (/audioeffect/i.test(cls)) return 'Dolby Atmos';
        if (/network/i.test(cls)) return 'Network Mode';
        if (/soundsearch/i.test(cls)) return 'Song search';
        if (/sharing/i.test(cls)) return 'Quick Share';
        return cls || 'Custom tile';
      }
      const clean = id.replace(/_/g, ' ');
      return clean.charAt(0).toUpperCase() + clean.slice(1);
    }
  }
}

export function isTileStyleEmpty(st?: TileStyle | null): boolean {
  if (!st) return true;
  return (
    !st.customLabel &&
    (st.showLabel === undefined || st.showLabel === -1) &&
    (st.showSubtitle === undefined || st.showSubtitle === -1) &&
    (st.radiusDp === undefined || st.radiusDp === -1) &&
    (st.iconSizeDp === undefined || st.iconSizeDp === -1) &&
    (st.badgeSizeDp === undefined || st.badgeSizeDp === -1) &&
    (st.titleSizeSp === undefined || st.titleSizeSp === -1) &&
    (st.subtitleSizeSp === undefined || st.subtitleSizeSp === -1) &&
    !st.activeBgHex &&
    !st.inactiveBgHex &&
    !st.activeIconHex &&
    !st.inactiveIconHex &&
    (st.bgAlpha === undefined || st.bgAlpha === -1) &&
    (!st.borderWidthDp || st.borderWidthDp === 0) &&
    !st.borderHex &&
    (st.page === undefined || st.page === -1)
  );
}

export function encodeBentoList(items: BentoItem[]): string {
  return JSON.stringify(
    items.map((item) => {
      const obj: Record<string, unknown> = {
        id: item.id,
        cs: item.colSpan,
        rs: item.rowSpan,
      };
      if (item.style && !isTileStyleEmpty(item.style)) {
        const s = item.style;
        const stObj: Record<string, unknown> = {};
        if (s.customLabel) stObj.lbl = s.customLabel;
        if (s.showLabel !== undefined && s.showLabel !== -1) stObj.sl = s.showLabel;
        if (s.showSubtitle !== undefined && s.showSubtitle !== -1) stObj.ss = s.showSubtitle;
        if (s.radiusDp !== undefined && s.radiusDp !== -1) stObj.r = s.radiusDp;
        if (s.iconSizeDp !== undefined && s.iconSizeDp !== -1) stObj.is = s.iconSizeDp;
        if (s.badgeSizeDp !== undefined && s.badgeSizeDp !== -1) stObj.bs = s.badgeSizeDp;
        if (s.titleSizeSp !== undefined && s.titleSizeSp !== -1) stObj.ts = s.titleSizeSp;
        if (s.subtitleSizeSp !== undefined && s.subtitleSizeSp !== -1) stObj.sts = s.subtitleSizeSp;
        if (s.activeBgHex) stObj.abg = s.activeBgHex;
        if (s.inactiveBgHex) stObj.ibg = s.inactiveBgHex;
        if (s.activeIconHex) stObj.aic = s.activeIconHex;
        if (s.inactiveIconHex) stObj.iic = s.inactiveIconHex;
        if (s.bgAlpha !== undefined && s.bgAlpha !== -1) stObj.ba = s.bgAlpha;
        if (s.borderWidthDp && s.borderWidthDp > 0) stObj.bw = s.borderWidthDp;
        if (s.borderHex) stObj.bc = s.borderHex;
        if (s.page !== undefined && s.page >= 0) stObj.pg = s.page;
        obj.st = stObj;
      }
      return obj;
    })
  );
}

export function decodeBentoList(raw?: string | null): BentoItem[] {
  if (!raw || !raw.trim()) return [];
  try {
    const arr = JSON.parse(raw);
    if (!Array.isArray(arr)) return [];
    const out: BentoItem[] = [];
    for (const o of arr) {
      if (!o || typeof o !== 'object') continue;
      const id = String(o.id ?? '').trim();
      if (!id) continue;
      const cs = Math.max(1, Math.min(5, Number(o.cs ?? 1) || 1));
      const rs = Math.max(1, Math.min(3, Number(o.rs ?? 1) || 1));
      let style: TileStyle | undefined;
      if (o.st && typeof o.st === 'object') {
        const s = o.st as Record<string, unknown>;
        const candidate: TileStyle = {
          customLabel: typeof s.lbl === 'string' ? s.lbl.trim() : '',
          showLabel: typeof s.sl === 'number' ? Math.max(-1, Math.min(1, s.sl)) : -1,
          showSubtitle: typeof s.ss === 'number' ? Math.max(-1, Math.min(1, s.ss)) : -1,
          radiusDp: typeof s.r === 'number' ? (s.r < 0 ? -1 : Math.max(0, Math.min(999, s.r))) : -1,
          iconSizeDp: typeof s.is === 'number' ? (s.is < 0 ? -1 : Math.max(12, Math.min(38, s.is))) : -1,
          badgeSizeDp: typeof s.bs === 'number' ? (s.bs < 0 ? -1 : Math.max(26, Math.min(68, s.bs))) : -1,
          titleSizeSp: typeof s.ts === 'number' ? (s.ts < 0 ? -1 : Math.max(8, Math.min(22, s.ts))) : -1,
          subtitleSizeSp: typeof s.sts === 'number' ? (s.sts < 0 ? -1 : Math.max(8, Math.min(18, s.sts))) : -1,
          activeBgHex: typeof s.abg === 'string' ? s.abg.trim() : '',
          inactiveBgHex: typeof s.ibg === 'string' ? s.ibg.trim() : '',
          activeIconHex: typeof s.aic === 'string' ? s.aic.trim() : '',
          inactiveIconHex: typeof s.iic === 'string' ? s.iic.trim() : '',
          bgAlpha: typeof s.ba === 'number' ? (s.ba < 0 ? -1 : Math.max(0, Math.min(255, s.ba))) : -1,
          borderWidthDp: typeof s.bw === 'number' ? Math.max(0, Math.min(4, s.bw)) : 0,
          borderHex: typeof s.bc === 'string' ? s.bc.trim() : '',
          page: typeof s.pg === 'number' ? (s.pg < 0 ? -1 : Math.max(0, Math.min(4, s.pg))) : -1,
        };
        if (!isTileStyleEmpty(candidate)) style = candidate;
      }
      out.push({ id, colSpan: cs, rowSpan: rs, style });
    }
    return out;
  } catch {
    return [];
  }
}

export function defaultFullLayout(): BentoItem[] {
  const core: BentoItem[] = [
    { id: ID_MEDIA, colSpan: 2, rowSpan: 2 },
    { id: 'wifi', colSpan: 2, rowSpan: 1 },
    { id: 'bt', colSpan: 2, rowSpan: 1 },
    { id: 'cell', colSpan: 1, rowSpan: 1 },
    { id: 'hotspot', colSpan: 1, rowSpan: 1 },
    { id: ID_VOLUME, colSpan: 1, rowSpan: 2 },
    { id: ID_BRIGHTNESS, colSpan: 1, rowSpan: 2 },
    { id: 'battery', colSpan: 1, rowSpan: 1 },
    { id: 'airplane', colSpan: 1, rowSpan: 1 },
    { id: 'cast', colSpan: 1, rowSpan: 1 },
    { id: 'dnd', colSpan: 1, rowSpan: 1 },
    { id: 'rotation', colSpan: 1, rowSpan: 1 },
    { id: 'flashlight', colSpan: 1, rowSpan: 1 },
    { id: 'alarm', colSpan: 1, rowSpan: 1 },
    { id: 'screenrecord', colSpan: 1, rowSpan: 1 },
    { id: 'night', colSpan: 1, rowSpan: 1 },
    { id: 'reduce_brightness', colSpan: 1, rowSpan: 1 },
    { id: ID_RINGER, colSpan: 3, rowSpan: 1 },
    { id: 'dark', colSpan: 1, rowSpan: 1 },
  ];
  const extras = ['cameratoggle', 'location', 'mictoggle', 'saver', 'sync', 'qr_code_scanner', 'controls', 'wallet'];
  const used = new Set(core.map((i) => canonicalKey(i.id)));
  for (const s of extras) {
    const k = canonicalKey(s);
    if (!used.has(k)) {
      used.add(k);
      core.push({ id: s, colSpan: 1, rowSpan: 1 });
    }
  }
  return core;
}

export function defaultQqsLayout(): BentoItem[] {
  return [
    { id: ID_MEDIA, colSpan: 2, rowSpan: 2 },
    { id: 'wifi', colSpan: 2, rowSpan: 1 },
    { id: 'bt', colSpan: 2, rowSpan: 1 },
  ];
}

export function dedupeBentoItems(items: BentoItem[]): BentoItem[] {
  const seen = new Set<string>();
  return items.filter((item) => {
    const k = canonicalKey(item.id);
    if (seen.has(k)) return false;
    seen.add(k);
    return true;
  });
}

export const CATALOG_GROUPS: Array<{ name: string; items: BentoItem[] }> = [
  {
    name: 'Widgets',
    items: [
      { id: ID_MEDIA, colSpan: 2, rowSpan: 2 },
      { id: ID_VOLUME, colSpan: 1, rowSpan: 2 },
      { id: ID_BRIGHTNESS, colSpan: 1, rowSpan: 2 },
      { id: ID_RINGER, colSpan: 2, rowSpan: 1 },
      { id: ID_AUTO_BRIGHTNESS, colSpan: 1, rowSpan: 1 },
      { id: ID_VOLUME_MUTE, colSpan: 1, rowSpan: 1 },
    ],
  },
  {
    name: 'Connect',
    items: [
      { id: 'wifi', colSpan: 2, rowSpan: 1 },
      { id: 'bt', colSpan: 2, rowSpan: 1 },
      { id: 'cell', colSpan: 1, rowSpan: 1 },
      { id: 'hotspot', colSpan: 1, rowSpan: 1 },
      { id: 'airplane', colSpan: 1, rowSpan: 1 },
      { id: 'cast', colSpan: 1, rowSpan: 1 },
      { id: 'saver', colSpan: 1, rowSpan: 1 },
      { id: 'sync', colSpan: 1, rowSpan: 1 },
      { id: 'nfc', colSpan: 1, rowSpan: 1 },
    ],
  },
  {
    name: 'Display',
    items: [
      { id: 'flashlight', colSpan: 1, rowSpan: 1 },
      { id: 'battery', colSpan: 1, rowSpan: 1 },
      { id: 'alarm', colSpan: 1, rowSpan: 1 },
      { id: 'dnd', colSpan: 1, rowSpan: 1 },
      { id: 'rotation', colSpan: 1, rowSpan: 1 },
      { id: 'dark', colSpan: 1, rowSpan: 1 },
      { id: 'night', colSpan: 1, rowSpan: 1 },
      { id: 'reduce_brightness', colSpan: 1, rowSpan: 1 },
      { id: 'auto_brightness', colSpan: 1, rowSpan: 1 },
      { id: 'screenrecord', colSpan: 1, rowSpan: 1 },
      { id: 'location', colSpan: 1, rowSpan: 1 },
      { id: 'sound', colSpan: 1, rowSpan: 1 },
      { id: 'cameratoggle', colSpan: 1, rowSpan: 1 },
      { id: 'mictoggle', colSpan: 1, rowSpan: 1 },
      { id: 'qr_code_scanner', colSpan: 1, rowSpan: 1 },
      { id: 'controls', colSpan: 1, rowSpan: 1 },
      { id: 'wallet', colSpan: 1, rowSpan: 1 },
    ],
  },
  {
    name: 'Apps',
    items: [
      { id: 'custom(com.siddharth.networkswitcher/.NetworkTileService)', colSpan: 1, rowSpan: 1 },
      { id: 'custom(com.dolby.daxservice/.VqeTileService)', colSpan: 1, rowSpan: 1 },
      { id: 'custom(com.motorola.dolby.dolbyui/.AudioEffectTileService)', colSpan: 1, rowSpan: 1 },
      { id: 'custom(com.google.android.googlequicksearchbox/com.google.android.apps.search.soundsearch.quicksettings.SoundSearchTileService)', colSpan: 1, rowSpan: 1 },
      { id: 'custom(com.google.android.gms/.nearby.sharing.SharingTileService)', colSpan: 1, rowSpan: 1 },
    ],
  },
];

/**
 * Deterministic 2D first-fit Bento grid packer matching BentoLayout.kt
 */
export function packBentoGrid(items: BentoItem[], columns: number): PackedBentoGrid {
  const cols = Math.max(3, Math.min(10, columns));
  const occupied: boolean[][] = [];
  const placements: PackedBentoItem[] = [];

  const ensureRows = (count: number) => {
    while (occupied.length < count) occupied.push(new Array(cols).fill(false));
  };

  const canPlace = (r: number, c: number, cs: number, rs: number): boolean => {
    if (c + cs > cols) return false;
    ensureRows(r + rs);
    for (let rr = r; rr < r + rs; rr++) {
      for (let cc = c; cc < c + cs; cc++) {
        if (occupied[rr][cc]) return false;
      }
    }
    return true;
  };

  const mark = (r: number, c: number, cs: number, rs: number) => {
    ensureRows(r + rs);
    for (let rr = r; rr < r + rs; rr++) {
      for (let cc = c; cc < c + cs; cc++) {
        occupied[rr][cc] = true;
      }
    }
  };

  items.forEach((rawItem, idx) => {
    const cs = Math.max(1, Math.min(cols, rawItem.colSpan));
    const rs = Math.max(1, Math.min(2, rawItem.rowSpan));
    let r = 0;
    let placed = false;
    while (!placed && r < 200) {
      for (let c = 0; c <= cols - cs; c++) {
        if (canPlace(r, c, cs, rs)) {
          mark(r, c, cs, rs);
          placements.push({
            item: { ...rawItem, colSpan: cs, rowSpan: rs },
            index: idx,
            col: c,
            row: r,
            colSpan: cs,
            rowSpan: rs,
          });
          placed = true;
          break;
        }
      }
      r++;
    }
  });

  const totalRows = placements.reduce((acc, p) => Math.max(acc, p.row + p.rowSpan), 0);
  return { columns: cols, totalRows, placements };
}

export function packBentoPaged(
  items: BentoItem[],
  columns: number,
  maxRowsPerPage: number
): PackedBentoGrid[] {
  const cols = Math.max(3, Math.min(10, columns));
  const maxRows = Math.max(2, Math.min(7, maxRowsPerPage));
  if (items.length === 0) return [{ columns: cols, totalRows: 0, placements: [] }];

  interface PageBuf {
    occ: boolean[][];
    list: PackedBentoItem[];
  }

  const makePage = (): PageBuf => ({
    occ: Array.from({ length: maxRows }, () => new Array(cols).fill(false)),
    list: [],
  });

  const tryPlace = (buf: PageBuf, item: BentoItem, origIndex: number, cs: number, rs: number): boolean => {
    const effRs = Math.min(rs, maxRows);
    for (let r = 0; r <= maxRows - effRs; r++) {
      for (let c = 0; c <= cols - cs; c++) {
        let ok = true;
        for (let rr = r; rr < r + effRs && ok; rr++) {
          for (let cc = c; cc < c + cs; cc++) {
            if (buf.occ[rr][cc]) {
              ok = false;
              break;
            }
          }
        }
        if (ok) {
          for (let rr = r; rr < r + effRs; rr++) {
            for (let cc = c; cc < c + cs; cc++) {
              buf.occ[rr][cc] = true;
            }
          }
          buf.list.push({
            item: { ...item, colSpan: cs, rowSpan: effRs },
            index: origIndex,
            col: c,
            row: r,
            colSpan: cs,
            rowSpan: effRs,
          });
          return true;
        }
      }
    }
    return false;
  };

  const pages: PageBuf[] = [];
  const ensurePage = (idx: number): PageBuf => {
    while (pages.length <= idx) pages.push(makePage());
    return pages[idx];
  };

  const pinned: Array<[number, BentoItem]> = [];
  const auto: Array<[number, BentoItem]> = [];
  items.forEach((it, idx) => {
    const p = it.style?.page ?? -1;
    if (p >= 0) pinned.push([idx, it]);
    else auto.push([idx, it]);
  });

  for (const [idx, raw] of pinned) {
    const cs = Math.max(1, Math.min(cols, raw.colSpan));
    const rs = Math.max(1, Math.min(2, raw.rowSpan));
    let pg = Math.max(0, Math.min(8, raw.style?.page ?? 0));
    while (pg < 12) {
      if (tryPlace(ensurePage(pg), raw, idx, cs, rs)) break;
      pg++;
    }
  }

  let cursorPage = 0;
  for (const [idx, raw] of auto) {
    const cs = Math.max(1, Math.min(cols, raw.colSpan));
    const rs = Math.max(1, Math.min(2, raw.rowSpan));
    let pg = cursorPage;
    while (pg < 16) {
      if (tryPlace(ensurePage(pg), raw, idx, cs, rs)) {
        cursorPage = pg;
        break;
      }
      pg++;
    }
  }

  const nonEmpty = pages.filter((p) => p.list.length > 0);
  if (nonEmpty.length === 0) return [{ columns: cols, totalRows: 0, placements: [] }];
  return nonEmpty.map((buf) => ({
    columns: cols,
    totalRows: buf.list.reduce((acc, p) => Math.max(acc, p.row + p.rowSpan), 0),
    placements: buf.list,
  }));
}
