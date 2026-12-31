import React, { useMemo, useState } from 'react';
import {
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  ArrowUp,
  Columns2,
  Palette,
  Plus,
  RotateCcw,
  Search,
  Trash2,
  Undo2,
} from 'lucide-react';
import {
  allowedSizesFor,
  BentoItem,
  canonicalKey,
  CATALOG_GROUPS,
  dedupeBentoItems,
  defaultFullLayout,
  defaultQqsLayout,
  encodeBentoList,
  friendlyName,
  isMediaItem,
  isRingerItem,
  isSliderItem,
  isTileStyleEmpty,
  packBentoGrid,
  packBentoPaged,
  TileStyle,
} from '../types/bentoLayout';
import { QsConfig, resolveFullLayout, resolveQqsLayout, SurfaceStyle } from '../types/qsConfig';
import { resolveQsPalette } from '../utils/color';
import { M3HexColorRow, M3Modal, M3SegmentedRow, M3SliderRow } from './M3Primitives';
import { TileIcon } from './TileIcon';

interface TileEditorViewProps {
  config: QsConfig;
  surfaceStyle: SurfaceStyle;
  systemPrefersDark: boolean;
  onSave: (nextConfig: QsConfig) => void;
  onClose: () => void;
  onToast: (msg: string) => void;
}

interface Snapshot {
  full: BentoItem[];
  qqs: BentoItem[];
  columns: number;
  rowsPerPage: number;
  horizontalPaging: boolean;
}

export const TileEditorView: React.FC<TileEditorViewProps> = ({
  config,
  surfaceStyle,
  systemPrefersDark,
  onSave,
  onClose,
  onToast,
}) => {
  const palette = useMemo(
    () => resolveQsPalette(config, systemPrefersDark),
    [config, systemPrefersDark]
  );

  const [editingQqs, setEditingQqs] = useState(false);
  const [fullItems, setFullItems] = useState<BentoItem[]>(() => dedupeBentoItems(resolveFullLayout(config)));
  const [qqsItems, setQqsItems] = useState<BentoItem[]>(() => dedupeBentoItems(resolveQqsLayout(config)));
  const [columns, setColumns] = useState(config.columns);
  const [rowsPerPage, setRowsPerPage] = useState(config.qsRowsPerPage);
  const [horizontalPaging, setHorizontalPaging] = useState(config.qsHorizontalPaging);
  const [undoStack, setUndoStack] = useState<Snapshot[]>([]);
  const [selectedIdx, setSelectedIdx] = useState<number>(-1);
  const [isDirty, setIsDirty] = useState(false);

  const [category, setCategory] = useState<string>('All');
  const [query, setQuery] = useState('');
  const [styleModalIdx, setStyleModalIdx] = useState<number | null>(null);
  const [draftStyle, setDraftStyle] = useState<TileStyle>({});

  const activeList = editingQqs ? qqsItems : fullItems;
  const setActiveList = (next: BentoItem[]) => {
    if (editingQqs) setQqsItems(next);
    else setFullItems(next);
  };

  const pushUndo = () => {
    setUndoStack((prev) => [
      ...prev.slice(-24),
      { full: fullItems, qqs: qqsItems, columns, rowsPerPage, horizontalPaging },
    ]);
    setIsDirty(true);
  };

  const handleUndo = () => {
    if (undoStack.length === 0) return;
    const last = undoStack[undoStack.length - 1];
    setFullItems(last.full);
    setQqsItems(last.qqs);
    setColumns(last.columns);
    setRowsPerPage(last.rowsPerPage);
    setHorizontalPaging(last.horizontalPaging);
    setUndoStack((prev) => prev.slice(0, -1));
    setSelectedIdx(-1);
    onToast('Undid last change');
  };

  const handleReset = () => {
    pushUndo();
    if (editingQqs) {
      setQqsItems(defaultQqsLayout());
      onToast('Short QS reset to default');
    } else {
      setFullItems(defaultFullLayout());
      onToast('Full QS reset to default');
    }
    setSelectedIdx(-1);
  };

  const handleSave = () => {
    onSave({
      ...config,
      columns,
      qsRowsPerPage: rowsPerPage,
      qsHorizontalPaging: horizontalPaging,
      qsLayoutJson: encodeBentoList(fullItems),
      qqsLayoutJson: encodeBentoList(qqsItems),
    });
    setIsDirty(false);
    onToast('Layout saved');
    onClose();
  };

  const pages = useMemo(() => {
    if (!editingQqs && horizontalPaging) {
      return packBentoPaged(activeList, columns, rowsPerPage);
    }
    return [packBentoGrid(activeList, columns)];
  }, [activeList, columns, rowsPerPage, horizontalPaging, editingQqs]);

  const moveItem = (idx: number, delta: number) => {
    const target = idx + delta;
    if (idx < 0 || target < 0 || target >= activeList.length) return;
    pushUndo();
    const copy = [...activeList];
    const [moved] = copy.splice(idx, 1);
    copy.splice(target, 0, moved);
    setActiveList(copy);
    setSelectedIdx(target);
  };

  const moveSpatial = (idx: number, dir: 'left' | 'right' | 'up' | 'down') => {
    if (dir === 'left') return moveItem(idx, -1);
    if (dir === 'right') return moveItem(idx, 1);
    return moveItem(idx, dir === 'up' ? -columns : columns);
  };

  const resizeItem = (idx: number, colSpan: number, rowSpan: number) => {
    const cur = activeList[idx];
    if (!cur) return;
    pushUndo();
    const next = activeList.map((it, i) =>
      i === idx ? { ...it, colSpan: Math.min(columns, Math.max(1, colSpan)), rowSpan: Math.max(1, Math.min(2, rowSpan)) } : it
    );
    setActiveList(next);
  };

  const splitTwoByTwo = (idx: number) => {
    const cur = activeList[idx];
    if (!cur || cur.colSpan !== 2 || cur.rowSpan !== 2) return;
    pushUndo();
    const copy = [...activeList];
    copy.splice(
      idx,
      1,
      { ...cur, colSpan: 2, rowSpan: 1 },
      { id: 'wifi', colSpan: 1, rowSpan: 1 },
      { id: 'bt', colSpan: 1, rowSpan: 1 }
    );
    setActiveList(dedupeBentoItems(copy));
    setSelectedIdx(idx);
    onToast('Split 2×2 into compact row');
  };

  const removeItem = (idx: number) => {
    pushUndo();
    setActiveList(activeList.filter((_, i) => i !== idx));
    setSelectedIdx(-1);
  };

  const addItem = (item: BentoItem) => {
    const key = canonicalKey(item.id);
    if (activeList.some((x) => canonicalKey(x.id) === key)) {
      onToast(`${friendlyName(item.id)} is already in the grid`);
      return;
    }
    pushUndo();
    const next = [...activeList, { ...item, colSpan: Math.min(columns, item.colSpan) }];
    setActiveList(next);
    setSelectedIdx(next.length - 1);
    onToast(`Added ${friendlyName(item.id)}`);
  };

  const openStyleDialog = (idx: number) => {
    const item = activeList[idx];
    if (!item) return;
    setDraftStyle({ ...(item.style || {}) });
    setStyleModalIdx(idx);
  };

  const applyDraftStyle = () => {
    if (styleModalIdx === null) return;
    pushUndo();
    const cleaned = isTileStyleEmpty(draftStyle) ? undefined : draftStyle;
    setActiveList(
      activeList.map((it, i) => (i === styleModalIdx ? { ...it, style: cleaned } : it))
    );
    setStyleModalIdx(null);
    onToast('Tile style applied');
  };

  const selectedItem = selectedIdx >= 0 ? activeList[selectedIdx] : null;
  const activeKeys = useMemo(() => new Set(activeList.map((i) => canonicalKey(i.id))), [activeList]);

  const filteredCatalog = useMemo(() => {
    const q = query.trim().toLowerCase();
    return CATALOG_GROUPS.filter((g) => category === 'All' || g.name === category)
      .map((g) => ({
        name: g.name,
        items: g.items.filter((it) => {
          if (!q) return true;
          return friendlyName(it.id).toLowerCase().includes(q) || it.id.toLowerCase().includes(q);
        }),
      }))
      .filter((g) => g.items.length > 0);
  }, [category, query]);

  return (
    <div className="min-h-screen flex flex-col" style={{ backgroundColor: 'var(--bg-root)', color: 'var(--text-primary)' }}>
      {/* Top Bar */}
      <header
        className="sticky top-0 z-30 flex items-center justify-between gap-3 px-4 sm:px-6 py-3"
        style={{ backgroundColor: 'var(--bg-root)', borderBottom: '1px solid var(--divider)' }}
      >
        <div className="flex items-center gap-3 min-w-0">
          <button
            type="button"
            onClick={onClose}
            aria-label="Back"
            className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full cursor-pointer transition-colors"
            style={{ backgroundColor: 'var(--bg-card)', color: 'var(--text-primary)' }}
          >
            <ArrowLeft size={19} />
          </button>
          <div className="min-w-0">
            <h1 className="text-[20px] font-semibold tracking-tight leading-tight truncate">Edit tiles</h1>
            <p className="font-mono-num text-[12px] truncate" style={{ color: 'var(--text-secondary)' }}>
              {activeList.length} items · {columns} × {editingQqs ? 'auto' : rowsPerPage}
              {!editingQqs && horizontalPaging ? ` · ${pages.length} ${pages.length === 1 ? 'page' : 'pages'}` : ''}
            </p>
          </div>
        </div>
        <div className="flex items-center gap-2 shrink-0">
          <button
            type="button"
            onClick={handleUndo}
            disabled={undoStack.length === 0}
            aria-label="Undo"
            className="flex h-9 w-9 items-center justify-center rounded-full cursor-pointer disabled:opacity-35 transition-opacity"
            style={{ backgroundColor: 'var(--bg-card)', color: 'var(--text-primary)' }}
          >
            <Undo2 size={17} />
          </button>
          <button
            type="button"
            onClick={handleReset}
            aria-label="Reset layout"
            className="flex h-9 w-9 items-center justify-center rounded-full cursor-pointer"
            style={{ backgroundColor: 'var(--bg-card)', color: 'var(--text-primary)' }}
          >
            <RotateCcw size={16} />
          </button>
          <button
            type="button"
            onClick={handleSave}
            className="rounded-full px-4 py-2 text-[13px] font-semibold cursor-pointer whitespace-nowrap shrink-0 transition-opacity hover:opacity-90"
            style={{
              backgroundColor: isDirty ? 'var(--accent)' : 'var(--accent-container)',
              color: isDirty ? 'var(--accent-ink)' : 'var(--on-accent-container)',
            }}
          >
            Save
          </button>
        </div>
      </header>

      {/* Main Content */}
      <div className="mx-auto w-full max-w-[1200px] flex-1 px-4 sm:px-6 py-5 grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        {/* Left / Center: Grid Canvas & Inspector */}
        <div className="lg:col-span-7 flex flex-col gap-4">
          {/* Full QS / Short QS switcher + Cols/Rows/Paging strip */}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex gap-1 p-1 rounded-full" style={{ backgroundColor: 'var(--bg-card)' }}>
              {[
                { id: false, label: 'Full QS' },
                { id: true, label: 'Short QS' },
              ].map((tab) => {
                const active = editingQqs === tab.id;
                return (
                  <button
                    key={tab.label}
                    type="button"
                    onClick={() => {
                      setEditingQqs(tab.id);
                      setSelectedIdx(-1);
                    }}
                    className="rounded-full px-4 py-1.5 text-[13px] font-medium cursor-pointer transition-colors whitespace-nowrap"
                    style={{
                      backgroundColor: active ? 'var(--accent-container)' : 'transparent',
                      color: active ? 'var(--on-accent-container)' : 'var(--text-secondary)',
                    }}
                  >
                    {tab.label}
                  </button>
                );
              })}
            </div>

            <div className="flex flex-wrap items-center gap-2 text-[12px]">
              <label className="flex items-center gap-1.5 rounded-full px-3 py-1.5" style={{ backgroundColor: 'var(--bg-card)' }}>
                <span style={{ color: 'var(--text-secondary)' }}>Cols</span>
                <select
                  value={columns}
                  onChange={(e) => {
                    pushUndo();
                    setColumns(Number(e.target.value));
                  }}
                  className="font-mono-num bg-transparent font-medium cursor-pointer outline-none"
                  style={{ color: 'var(--text-primary)' }}
                >
                  {[3, 4, 5].map((c) => (
                    <option key={c} value={c} style={{ color: '#000' }}>{c}</option>
                  ))}
                </select>
              </label>
              {!editingQqs && (
                <>
                  <label className="flex items-center gap-1.5 rounded-full px-3 py-1.5" style={{ backgroundColor: 'var(--bg-card)' }}>
                    <span style={{ color: 'var(--text-secondary)' }}>Rows</span>
                    <select
                      value={rowsPerPage}
                      onChange={(e) => {
                        pushUndo();
                        setRowsPerPage(Number(e.target.value));
                      }}
                      className="font-mono-num bg-transparent font-medium cursor-pointer outline-none"
                      style={{ color: 'var(--text-primary)' }}
                    >
                      {[3, 4, 5, 6, 7].map((r) => (
                        <option key={r} value={r} style={{ color: '#000' }}>{r}</option>
                      ))}
                    </select>
                  </label>
                  <button
                    type="button"
                    onClick={() => {
                      pushUndo();
                      setHorizontalPaging((p) => !p);
                    }}
                    className="rounded-full px-3 py-1.5 font-medium cursor-pointer whitespace-nowrap"
                    style={{
                      backgroundColor: horizontalPaging ? 'var(--accent-container)' : 'var(--bg-card)',
                      color: horizontalPaging ? 'var(--on-accent-container)' : 'var(--text-secondary)',
                    }}
                  >
                    {horizontalPaging ? 'Paged' : 'Scroll'}
                  </button>
                </>
              )}
            </div>
          </div>

          {/* Grid Pages */}
          <div className="flex flex-col gap-4">
            {pages.map((pg, pIdx) => (
              <div
                key={pIdx}
                className="rounded-[26px] p-4"
                style={{
                  backgroundColor: surfaceStyle === 'flat' ? 'transparent' : 'var(--bg-card)',
                  border: surfaceStyle === 'outline' ? '1px solid var(--stroke)' : '1px solid transparent',
                }}
              >
                {pages.length > 1 && (
                  <div className="mb-2.5 flex items-center justify-between text-[12px]" style={{ color: 'var(--text-secondary)' }}>
                    <span className="font-medium">Page {pIdx + 1}</span>
                    <span className="font-mono-num">{pg.placements.length} tiles</span>
                  </div>
                )}
                {pg.placements.length === 0 ? (
                  <div className="py-12 text-center text-[13.5px]" style={{ color: 'var(--text-secondary)' }}>
                    No tiles yet. Add tiles from the catalog on the right.
                  </div>
                ) : (
                  <div
                    className="grid gap-2.5"
                    style={{
                      gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))`,
                      gridAutoRows: '62px',
                    }}
                  >
                    {pg.placements.map((p) => {
                      const sel = p.index === selectedIdx;
                      const label = p.item.style?.customLabel || friendlyName(p.item.id);
                      const isMedia = isMediaItem(p.item);
                      const isSlider = isSliderItem(p.item);
                      const isRinger = isRingerItem(p.item);
                      const bg =
                        p.item.style?.activeBgHex ||
                        (isMedia
                          ? palette.isDark
                            ? '#243542'
                            : '#D8E8F4'
                          : isSlider || isRinger
                            ? palette.isDark
                              ? '#1E2C36'
                              : '#E0EAF2'
                            : 'var(--bg-high)');
                      return (
                        <button
                          key={`${p.item.id}-${p.index}`}
                          type="button"
                          onClick={() => setSelectedIdx(sel ? -1 : p.index)}
                          className="relative flex items-center justify-center gap-2 rounded-[20px] px-2.5 text-left transition-all duration-150 cursor-pointer overflow-hidden"
                          style={{
                            gridColumn: `${p.col + 1} / span ${p.colSpan}`,
                            gridRow: `${p.row + 1} / span ${p.rowSpan}`,
                            backgroundColor: bg,
                            border: sel ? '2.5px solid var(--accent)' : '1px solid transparent',
                            transform: sel ? 'scale(0.97)' : 'scale(1)',
                          }}
                        >
                          <TileIcon
                            id={p.item.id}
                            size={18}
                            style={{ color: sel ? 'var(--accent)' : 'var(--text-primary)' }}
                          />
                          {(p.colSpan >= 2 || p.rowSpan >= 2) && (
                            <div className="min-w-0">
                              <div className="truncate text-[12.5px] font-medium" style={{ color: 'var(--text-primary)' }}>
                                {label}
                              </div>
                              <div className="font-mono-num text-[10.5px]" style={{ color: 'var(--text-secondary)' }}>
                                {p.colSpan}×{p.rowSpan}
                                {p.item.style && !isTileStyleEmpty(p.item.style) ? ' · styled' : ''}
                              </div>
                            </div>
                          )}
                        </button>
                      );
                    })}
                  </div>
                )}
              </div>
            ))}
          </div>

          {/* Selected Tile Inspector */}
          {selectedItem && (
            <div
              className="rounded-[24px] p-4 flex flex-col gap-4"
              style={{
                backgroundColor: 'var(--bg-card)',
                border: '1px solid var(--accent)',
              }}
            >
              <div className="flex items-center justify-between gap-3">
                <div className="flex items-center gap-2.5 min-w-0">
                  <div
                    className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl"
                    style={{ backgroundColor: 'var(--accent-container)', color: 'var(--on-accent-container)' }}
                  >
                    <TileIcon id={selectedItem.id} size={19} />
                  </div>
                  <div className="min-w-0">
                    <div className="text-[15px] font-semibold truncate">
                      {selectedItem.style?.customLabel || friendlyName(selectedItem.id)}
                    </div>
                    <div className="font-mono-num text-[12px]" style={{ color: 'var(--text-secondary)' }}>
                      {selectedItem.colSpan} × {selectedItem.rowSpan} · Slot #{selectedIdx + 1}
                    </div>
                  </div>
                </div>
                <div className="flex items-center gap-1.5 shrink-0">
                  <button
                    type="button"
                    onClick={() => openStyleDialog(selectedIdx)}
                    className="flex items-center gap-1.5 rounded-full px-3 py-1.5 text-[12.5px] font-medium cursor-pointer"
                    style={{ backgroundColor: 'var(--accent-container)', color: 'var(--on-accent-container)' }}
                  >
                    <Palette size={14} />
                    <span>Style</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => removeItem(selectedIdx)}
                    aria-label="Remove tile"
                    className="flex h-8 w-8 items-center justify-center rounded-full cursor-pointer"
                    style={{ backgroundColor: 'var(--warn-bg)', color: 'var(--warn)' }}
                  >
                    <Trash2 size={15} />
                  </button>
                </div>
              </div>

              {/* 4-way Move + Size Presets */}
              <div className="flex flex-wrap items-center justify-between gap-4">
                <div className="flex items-center gap-1.5">
                  <span className="text-[12px] mr-1" style={{ color: 'var(--text-secondary)' }}>Move</span>
                  {[
                    { dir: 'left' as const, Icon: ArrowLeft, label: 'Move left' },
                    { dir: 'up' as const, Icon: ArrowUp, label: 'Move up' },
                    { dir: 'down' as const, Icon: ArrowDown, label: 'Move down' },
                    { dir: 'right' as const, Icon: ArrowRight, label: 'Move right' },
                  ].map(({ dir, Icon, label }) => (
                    <button
                      key={dir}
                      type="button"
                      onClick={() => moveSpatial(selectedIdx, dir)}
                      aria-label={label}
                      className="flex h-9 w-9 items-center justify-center rounded-full cursor-pointer transition-colors"
                      style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
                    >
                      <Icon size={16} />
                    </button>
                  ))}
                </div>

                <div className="flex flex-wrap items-center gap-1.5">
                  <span className="text-[12px] mr-1" style={{ color: 'var(--text-secondary)' }}>Size</span>
                  {allowedSizesFor(selectedItem)
                    .filter(([cs]) => cs <= columns)
                    .map(([cs, rs]) => {
                      const active = selectedItem.colSpan === cs && selectedItem.rowSpan === rs;
                      return (
                        <button
                          key={`${cs}x${rs}`}
                          type="button"
                          onClick={() => resizeItem(selectedIdx, cs, rs)}
                          className="font-mono-num rounded-full px-3 py-1.5 text-[12px] font-medium cursor-pointer"
                          style={{
                            backgroundColor: active ? 'var(--accent)' : 'var(--bg-high)',
                            color: active ? 'var(--accent-ink)' : 'var(--text-secondary)',
                          }}
                        >
                          {cs}×{rs}
                        </button>
                      );
                    })}
                  {selectedItem.colSpan === 2 && selectedItem.rowSpan === 2 && !isMediaItem(selectedItem) && (
                    <button
                      type="button"
                      onClick={() => splitTwoByTwo(selectedIdx)}
                      className="flex items-center gap-1 rounded-full px-3 py-1.5 text-[12px] font-medium cursor-pointer"
                      style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
                    >
                      <Columns2 size={13} />
                      <span>Split</span>
                    </button>
                  )}
                </div>
              </div>
            </div>
          )}
        </div>

        {/* Right: Searchable Tile Catalog */}
        <aside className="lg:col-span-5 flex flex-col gap-3">
          <div
            className="rounded-[24px] p-4"
            style={{
              backgroundColor: 'var(--bg-card)',
              border: surfaceStyle === 'outline' ? '1px solid var(--stroke)' : 'none',
            }}
          >
            <div className="flex items-center justify-between mb-3">
              <h2 className="text-[15.5px] font-semibold">Add tiles</h2>
              <span className="text-[12px]" style={{ color: 'var(--text-secondary)' }}>Tap to place</span>
            </div>
            <div
              className="flex items-center gap-2 rounded-full px-3.5 py-2 mb-3"
              style={{ backgroundColor: 'var(--bg-high)' }}
            >
              <Search size={15} style={{ color: 'var(--text-secondary)' }} />
              <input
                type="text"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Search tiles and widgets..."
                className="w-full bg-transparent text-[13.5px] outline-none"
                style={{ color: 'var(--text-primary)' }}
              />
            </div>

            <div className="no-scrollbar flex gap-1.5 overflow-x-auto pb-2">
              {['All', ...CATALOG_GROUPS.map((g) => g.name)].map((cat) => {
                const active = category === cat;
                return (
                  <button
                    key={cat}
                    type="button"
                    onClick={() => setCategory(cat)}
                    className="rounded-full px-3 py-1 text-[12px] font-medium cursor-pointer shrink-0 whitespace-nowrap"
                    style={{
                      backgroundColor: active ? 'var(--accent-container)' : 'var(--bg-high)',
                      color: active ? 'var(--on-accent-container)' : 'var(--text-secondary)',
                    }}
                  >
                    {cat}
                  </button>
                );
              })}
            </div>

            <div className="flex flex-col gap-4 mt-2 max-h-[540px] overflow-y-auto pr-1">
              {filteredCatalog.length === 0 ? (
                <p className="py-6 text-center text-[13px]" style={{ color: 'var(--text-secondary)' }}>
                  No matching tiles found.
                </p>
              ) : (
                filteredCatalog.map((group) => (
                  <div key={group.name}>
                    <div className="mb-2 text-[12px] font-medium" style={{ color: 'var(--accent)' }}>
                      {group.name}
                    </div>
                    <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-1 gap-1.5">
                      {group.items.map((item) => {
                        const already = activeKeys.has(canonicalKey(item.id));
                        return (
                          <button
                            key={item.id}
                            type="button"
                            onClick={() => addItem(item)}
                            className={`flex items-center justify-between gap-2 rounded-2xl px-3 py-2.5 text-left transition-colors cursor-pointer ${
                              already ? 'opacity-50' : 'hover:bg-black/[0.03] dark:hover:bg-white/[0.04]'
                            }`}
                            style={{ backgroundColor: 'var(--bg-root)' }}
                          >
                            <div className="flex items-center gap-2.5 min-w-0">
                              <span
                                className="flex h-8 w-8 shrink-0 items-center justify-center rounded-xl"
                                style={{ backgroundColor: 'var(--bg-card)', color: 'var(--text-primary)' }}
                              >
                                <TileIcon id={item.id} size={16} />
                              </span>
                              <div className="min-w-0">
                                <div className="truncate text-[13px] font-medium">{friendlyName(item.id)}</div>
                                <div className="font-mono-num text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                                  {item.colSpan}×{item.rowSpan}
                                  {already ? ' · in grid' : ''}
                                </div>
                              </div>
                            </div>
                            <Plus size={16} style={{ color: already ? 'var(--text-tertiary)' : 'var(--accent)' }} />
                          </button>
                        );
                      })}
                    </div>
                  </div>
                ))
              )}
            </div>
          </div>
        </aside>
      </div>

      {/* Per-Tile Style Sheet */}
      <M3Modal
        open={styleModalIdx !== null}
        title={
          styleModalIdx !== null && activeList[styleModalIdx]
            ? `Style · ${friendlyName(activeList[styleModalIdx].id)}`
            : 'Tile style'
        }
        subtitle="Override global appearance for this tile only"
        onClose={() => setStyleModalIdx(null)}
        footer={
          <>
            <button
              type="button"
              onClick={() => setDraftStyle({})}
              className="rounded-full px-4 py-2 text-[13px] font-medium cursor-pointer"
              style={{ color: 'var(--text-secondary)' }}
            >
              Reset
            </button>
            <button
              type="button"
              onClick={() => setStyleModalIdx(null)}
              className="rounded-full px-4 py-2 text-[13px] font-medium cursor-pointer"
              style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={applyDraftStyle}
              className="rounded-full px-5 py-2 text-[13px] font-semibold cursor-pointer"
              style={{ backgroundColor: 'var(--accent)', color: 'var(--accent-ink)' }}
            >
              Apply
            </button>
          </>
        }
      >
        <div className="flex flex-col gap-3">
          <div className="rounded-[20px] p-4" style={{ backgroundColor: 'var(--bg-card)' }}>
            <label className="block text-[13px] font-medium mb-1.5" style={{ color: 'var(--text-primary)' }}>
              Custom label
            </label>
            <input
              type="text"
              value={draftStyle.customLabel || ''}
              onChange={(e) => setDraftStyle((s) => ({ ...s, customLabel: e.target.value }))}
              placeholder={styleModalIdx !== null && activeList[styleModalIdx] ? friendlyName(activeList[styleModalIdx].id) : ''}
              className="w-full rounded-xl px-3.5 py-2 text-[14px] outline-none"
              style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
            />
          </div>

          <div className="rounded-[20px] overflow-hidden divide-y" style={{ backgroundColor: 'var(--bg-card)', borderColor: 'var(--divider)' }}>
            <M3SegmentedRow
              title="Show label"
              options={['Auto', 'Hide', 'Show']}
              selectedIndex={(draftStyle.showLabel ?? -1) + 1}
              onChange={(i) => setDraftStyle((s) => ({ ...s, showLabel: i - 1 }))}
            />
            <M3SegmentedRow
              title="Show subtitle"
              options={['Auto', 'Hide', 'Show']}
              selectedIndex={(draftStyle.showSubtitle ?? -1) + 1}
              onChange={(i) => setDraftStyle((s) => ({ ...s, showSubtitle: i - 1 }))}
            />
            <M3SliderRow
              title="Corner radius"
              value={draftStyle.radiusDp !== undefined && draftStyle.radiusDp >= 0 ? Math.min(60, draftStyle.radiusDp) : 28}
              min={0}
              max={60}
              unit="dp"
              circleAt={56}
              onChange={(v) => setDraftStyle((s) => ({ ...s, radiusDp: v >= 56 ? 999 : v }))}
            />
            <M3SliderRow
              title="Icon size"
              value={draftStyle.iconSizeDp && draftStyle.iconSizeDp > 0 ? draftStyle.iconSizeDp : 22}
              min={12}
              max={38}
              unit="dp"
              onChange={(v) => setDraftStyle((s) => ({ ...s, iconSizeDp: v }))}
            />
            <M3SliderRow
              title="Border width"
              value={draftStyle.borderWidthDp ?? 0}
              min={0}
              max={4}
              unit="dp"
              onChange={(v) => setDraftStyle((s) => ({ ...s, borderWidthDp: v }))}
            />
            <M3SegmentedRow
              title="Pinned page"
              options={['Auto', 'P1', 'P2', 'P3', 'P4', 'P5']}
              selectedIndex={draftStyle.page !== undefined && draftStyle.page >= 0 ? draftStyle.page + 1 : 0}
              onChange={(i) => setDraftStyle((s) => ({ ...s, page: i === 0 ? -1 : i - 1 }))}
            />
          </div>

          <div className="rounded-[20px] overflow-hidden divide-y" style={{ backgroundColor: 'var(--bg-card)', borderColor: 'var(--divider)' }}>
            <M3HexColorRow
              label="Active background"
              value={draftStyle.activeBgHex || palette.accent}
              onChange={(v) => setDraftStyle((s) => ({ ...s, activeBgHex: v }))}
            />
            <M3HexColorRow
              label="Inactive background"
              value={draftStyle.inactiveBgHex || palette.panelBase}
              onChange={(v) => setDraftStyle((s) => ({ ...s, inactiveBgHex: v }))}
            />
            <M3HexColorRow
              label="Border color"
              value={draftStyle.borderHex || palette.accent}
              onChange={(v) => setDraftStyle((s) => ({ ...s, borderHex: v }))}
            />
          </div>
        </div>
      </M3Modal>
    </div>
  );
};
