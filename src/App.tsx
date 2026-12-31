import React, { useEffect, useMemo, useState } from 'react';
import {
  Check,
  Copy,
  Download,
  Flashlight,
  Home,
  LayoutGrid,
  Maximize2,
  Palette,
  RefreshCw,
  Share2,
  SlidersHorizontal,
  Trash2,
  Upload,
} from 'lucide-react';
import {
  DEFAULT_QS_CONFIG,
  isDarkResolved,
  MEDIA_PLAY_BTN_POS_NAMES,
  MEDIA_STYLE_NAMES,
  parseConfigJsonOrNull,
  QsConfig,
  SLIDER_STYLE_NAMES,
  SURFACE_STYLES,
  SurfaceStyle,
  THEME_MODE_NAMES,
} from './types/qsConfig';
import { BUILT_IN_PRESETS, isReservedPresetName } from './data/presets';
import {
  addImportedPreset,
  CustomPreset,
  deleteCustomPreset,
  loadActivePresetName,
  loadCustomPresets,
  loadStoredConfig,
  loadSurfaceStyle,
  parsePresetImport,
  presetToShareJson,
  renameCustomPreset,
  saveActivePresetName,
  saveCustomPreset,
  saveStoredConfig,
  saveSurfaceStyle,
} from './store/presetStore';
import { BentoPreview } from './components/BentoPreview';
import { TileEditorView } from './components/TileEditorView';
import {
  M3ActionRow,
  M3ChoiceRow,
  M3Group,
  M3HexColorRow,
  M3Modal,
  M3SectionHeader,
  M3SegmentedRow,
  M3SliderRow,
  M3Switch,
  M3SwitchRow,
} from './components/M3Primitives';

type TabId = 'home' | 'style' | 'system';

const APP_VERSION = '0.9.12';
const APP_BUILD = 73;

export function App() {
  const [systemPrefersDark, setSystemPrefersDark] = useState<boolean>(() =>
    typeof window !== 'undefined' && window.matchMedia
      ? window.matchMedia('(prefers-color-scheme: dark)').matches
      : true
  );

  useEffect(() => {
    const mq = window.matchMedia('(prefers-color-scheme: dark)');
    const handler = (e: MediaQueryListEvent) => setSystemPrefersDark(e.matches);
    mq.addEventListener('change', handler);
    return () => mq.removeEventListener('change', handler);
  }, []);

  const [config, setConfig] = useState<QsConfig>(() => loadStoredConfig() ?? DEFAULT_QS_CONFIG);
  const [surfaceStyle, setSurfaceStyle] = useState<SurfaceStyle>(() => loadSurfaceStyle());
  const [activePresetName, setActivePresetName] = useState<string>(() => loadActivePresetName());
  const [customPresets, setCustomPresets] = useState<CustomPreset[]>(() => loadCustomPresets());

  const [activeTab, setActiveTab] = useState<TabId>('home');
  const [editingTiles, setEditingTiles] = useState(false);

  const [previewExpanded, setPreviewExpanded] = useState(true);
  const [previewQqs, setPreviewQqs] = useState(false);
  const [previewLandscape, setPreviewLandscape] = useState(false);
  const [expandedPreviewOpen, setExpandedPreviewOpen] = useState(false);

  // Modals
  const [savePresetOpen, setSavePresetOpen] = useState(false);
  const [presetNameDraft, setPresetNameDraft] = useState('');
  const [presetAuthorDraft, setPresetAuthorDraft] = useState('');
  const [presetDescDraft, setPresetDescDraft] = useState('');

  const [presetsManagerOpen, setPresetsManagerOpen] = useState(false);
  const [importPresetOpen, setImportPresetOpen] = useState(false);
  const [importPresetRaw, setImportPresetRaw] = useState('');
  const [renamingPreset, setRenamingPreset] = useState<CustomPreset | null>(null);
  const [renameDraft, setRenameDraft] = useState('');

  const [colorsModalOpen, setColorsModalOpen] = useState(false);
  const [playBtnModalOpen, setPlayBtnModalOpen] = useState(false);
  const [spacingModalOpen, setSpacingModalOpen] = useState(false);
  const [torchModalOpen, setTorchModalOpen] = useState(false);
  const [torchPreviewOn, setTorchPreviewOn] = useState(true);
  const [mediaPopupOpen, setMediaPopupOpen] = useState(false);

  const [importConfigOpen, setImportConfigOpen] = useState(false);
  const [importConfigRaw, setImportConfigRaw] = useState('');
  const [diagnosticsOpen, setDiagnosticsOpen] = useState(false);

  const [toastMsg, setToastMsg] = useState<string | null>(null);
  const showToast = (msg: string) => {
    setToastMsg(msg);
  };

  useEffect(() => {
    if (!toastMsg) return;
    const t = window.setTimeout(() => setToastMsg(null), 2400);
    return () => window.clearTimeout(t);
  }, [toastMsg]);

  const resolvedDark = useMemo(
    () => isDarkResolved(config, systemPrefersDark),
    [config, systemPrefersDark]
  );

  useEffect(() => {
    document.documentElement.classList.toggle('dark', resolvedDark);
  }, [resolvedDark]);

  useEffect(() => {
    saveStoredConfig(config);
  }, [config]);

  useEffect(() => {
    saveSurfaceStyle(surfaceStyle);
  }, [surfaceStyle]);

  useEffect(() => {
    saveActivePresetName(activePresetName);
  }, [activePresetName]);

  const updateConfig = (patch: Partial<QsConfig>, fromPreset = false) => {
    setConfig((prev) => ({ ...prev, ...patch }));
    if (!fromPreset && activePresetName !== 'Custom') {
      setActivePresetName('Custom');
    }
  };

  const applyPresetConfig = (name: string, presetCfg: QsConfig) => {
    setActivePresetName(name);
    setConfig((prev) => ({
      ...presetCfg,
      enabled: prev.enabled,
      crashGuardEnabled: prev.crashGuardEnabled,
      microLogEnabled: prev.microLogEnabled,
      forceBypass: prev.forceBypass,
    }));
    showToast(`Applied ${name}`);
  };

  const copyText = async (text: string, successLabel: string) => {
    try {
      await navigator.clipboard.writeText(text);
      showToast(successLabel);
    } catch {
      showToast('Copy failed — select text manually');
    }
  };

  const handleSaveCustomPreset = () => {
    const clean = presetNameDraft.trim();
    if (!clean) {
      showToast('Enter a preset name');
      return;
    }
    if (isReservedPresetName(clean)) {
      showToast(`"${clean}" is a built-in preset name`);
      return;
    }
    saveCustomPreset(clean, presetAuthorDraft, presetDescDraft, config);
    setCustomPresets(loadCustomPresets());
    setActivePresetName(clean);
    setPresetNameDraft('');
    setPresetAuthorDraft('');
    setPresetDescDraft('');
    setSavePresetOpen(false);
    showToast(`Saved "${clean}"`);
  };

  const handleImportPreset = () => {
    const parsed = parsePresetImport(importPresetRaw);
    if (!parsed) {
      showToast('Invalid preset JSON');
      return;
    }
    const safe = isReservedPresetName(parsed.name)
      ? { ...parsed, name: `${parsed.name} Custom` }
      : parsed;
    addImportedPreset(safe);
    setCustomPresets(loadCustomPresets());
    setImportPresetRaw('');
    setImportPresetOpen(false);
    showToast(`Imported "${safe.name}"`);
  };

  const handleRenamePreset = () => {
    if (!renamingPreset) return;
    const clean = renameDraft.trim();
    if (!clean) {
      showToast('Enter a preset name');
      return;
    }
    if (isReservedPresetName(clean)) {
      showToast(`"${clean}" is a built-in preset name`);
      return;
    }
    if (renameCustomPreset(renamingPreset.id, clean)) {
      setCustomPresets(loadCustomPresets());
      if (activePresetName === renamingPreset.name) setActivePresetName(clean);
      setRenamingPreset(null);
      showToast(`Renamed to "${clean}"`);
    }
  };

  const handleExportConfigFile = () => {
    const blob = new Blob([JSON.stringify(config, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `qs-studio-config-${activePresetName.toLowerCase().replace(/\s+/g, '-')}.json`;
    a.click();
    URL.revokeObjectURL(url);
    showToast('Downloaded config JSON');
  };

  const handleImportConfig = () => {
    const parsed = parseConfigJsonOrNull(importConfigRaw);
    if (!parsed) {
      showToast('Invalid JSON config');
      return;
    }
    setConfig(parsed);
    setActivePresetName('Custom');
    setImportConfigRaw('');
    setImportConfigOpen(false);
    showToast('Imported config');
  };

  const statusText = useMemo(() => {
    if (!config.enabled) return `Disabled · v${APP_VERSION}`;
    if (config.forceBypass) return `Stock QS bypass active · v${APP_VERSION}`;
    return `Active · v${APP_VERSION}`;
  }, [config.enabled, config.forceBypass]);

  if (editingTiles) {
    return (
      <>
        <TileEditorView
          config={config}
          surfaceStyle={surfaceStyle}
          systemPrefersDark={systemPrefersDark}
          onSave={(next) => {
            setConfig(next);
            setActivePresetName('Custom');
          }}
          onClose={() => setEditingTiles(false)}
          onToast={showToast}
        />
        {toastMsg && (
          <div
            className="fixed bottom-6 left-1/2 -translate-x-1/2 z-[60] rounded-full px-5 py-2.5 text-[13px] font-medium shadow-lg"
            style={{ backgroundColor: 'var(--text-primary)', color: 'var(--bg-root)' }}
          >
            {toastMsg}
          </div>
        )}
      </>
    );
  }

  const renderPreviewPanel = (stickyDesktop = false) => (
    <div
      className={`rounded-[24px] p-3.5 ${stickyDesktop ? 'sticky top-[76px]' : ''}`}
      style={{
        backgroundColor: surfaceStyle === 'flat' ? 'transparent' : 'var(--bg-card)',
        border: surfaceStyle === 'outline' ? '1px solid var(--stroke)' : 'none',
      }}
    >
      <div className={`flex items-center justify-between gap-2 px-1 ${previewExpanded || stickyDesktop ? 'mb-3' : ''}`}>
        <button
          type="button"
          onClick={() => !stickyDesktop && setPreviewExpanded((v) => !v)}
          className="text-[15px] font-semibold tracking-tight cursor-pointer"
          style={{ color: 'var(--text-primary)' }}
        >
          Preview
        </button>

        {previewExpanded || stickyDesktop ? (
          <div className="flex items-center gap-1.5">
            <div className="flex gap-0.5 rounded-full p-0.5" style={{ backgroundColor: 'var(--bg-high)' }}>
              {['Full', 'Short'].map((label, idx) => {
                const sel = (idx === 1) === previewQqs;
                return (
                  <button
                    key={label}
                    type="button"
                    onClick={() => setPreviewQqs(idx === 1)}
                    className="rounded-full px-2.5 py-1 text-[11.5px] font-medium cursor-pointer transition-colors whitespace-nowrap"
                    style={{
                      backgroundColor: sel ? 'var(--bg-card)' : 'transparent',
                      color: sel ? 'var(--text-primary)' : 'var(--text-secondary)',
                    }}
                  >
                    {label}
                  </button>
                );
              })}
            </div>
            <div className="flex gap-0.5 rounded-full p-0.5" style={{ backgroundColor: 'var(--bg-high)' }}>
              {['Port', 'Land'].map((label, idx) => {
                const sel = (idx === 1) === previewLandscape;
                return (
                  <button
                    key={label}
                    type="button"
                    onClick={() => setPreviewLandscape(idx === 1)}
                    className="rounded-full px-2.5 py-1 text-[11.5px] font-medium cursor-pointer transition-colors whitespace-nowrap"
                    style={{
                      backgroundColor: sel ? 'var(--bg-card)' : 'transparent',
                      color: sel ? 'var(--text-primary)' : 'var(--text-secondary)',
                    }}
                  >
                    {label}
                  </button>
                );
              })}
            </div>
            <button
              type="button"
              onClick={() => setExpandedPreviewOpen(true)}
              aria-label="Expand preview"
              className="flex h-7 w-7 items-center justify-center rounded-full cursor-pointer"
              style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
            >
              <Maximize2 size={13} />
            </button>
          </div>
        ) : (
          <button
            type="button"
            onClick={() => setPreviewExpanded(true)}
            className="text-[13px] font-medium cursor-pointer"
            style={{ color: 'var(--accent)' }}
          >
            Show
          </button>
        )}
      </div>

      {(previewExpanded || stickyDesktop) && (
        <div
          className="rounded-[18px] p-2 overflow-hidden"
          style={{ backgroundColor: 'var(--preview-frame)' }}
        >
          <BentoPreview
            config={config}
            systemPrefersDark={systemPrefersDark}
            previewQqs={previewQqs}
            previewLandscape={previewLandscape}
            onEditTiles={() => setEditingTiles(true)}
            onOpenSettings={() => setActiveTab('style')}
            onOpenMediaPopup={() => setMediaPopupOpen(true)}
          />
        </div>
      )}
    </div>
  );

  const renderHomeTab = () => (
    <div>
      {/* Master Switch Banner */}
      <div
        onClick={() => updateConfig({ enabled: !config.enabled })}
        className="mb-5 flex items-center justify-between gap-4 rounded-[26px] px-5 py-4 cursor-pointer transition-colors duration-200"
        style={{
          backgroundColor: config.enabled ? 'var(--accent-container)' : 'var(--bg-card)',
          color: config.enabled ? 'var(--on-accent-container)' : 'var(--text-primary)',
          border: !config.enabled && surfaceStyle === 'outline' ? '1px solid var(--stroke)' : 'none',
        }}
      >
        <div className="min-w-0">
          <div className="text-[16.5px] font-semibold tracking-tight leading-snug">
            Use Bento Quick Settings
          </div>
          <div className="font-mono-num mt-0.5 text-[12.5px] opacity-80">
            {config.columns} × {config.qsRowsPerPage} grid · {config.transparencyIntensity}% glass ·{' '}
            {THEME_MODE_NAMES[config.themeMode]}
          </div>
        </div>
        <M3Switch
          checked={config.enabled}
          onChange={(on) => updateConfig({ enabled: on })}
          ariaLabel="Use Bento Quick Settings"
        />
      </div>

      {/* Primary Action */}
      <M3Group surfaceStyle={surfaceStyle}>
        <M3ActionRow
          title="Edit tiles & layout"
          subtitle="Open drag-and-resize grid editor, add widgets, or style individual tiles"
          onClick={() => setEditingTiles(true)}
        />
      </M3Group>

      {/* Mobile Preview */}
      <div className="lg:hidden mb-5">{renderPreviewPanel(false)}</div>

      {/* Presets Horizontal Strip */}
      <section className="mb-5">
        <M3SectionHeader title={`Presets · ${activePresetName}`} />
        <div className="no-scrollbar flex gap-2 overflow-x-auto pb-1">
          {BUILT_IN_PRESETS.map((preset) => {
            const sel = activePresetName === preset.name;
            return (
              <button
                key={preset.name}
                type="button"
                onClick={() => applyPresetConfig(preset.name, preset.config)}
                className="flex shrink-0 items-center gap-1.5 rounded-full px-4 py-2 text-[13px] font-medium transition-colors duration-150 cursor-pointer whitespace-nowrap"
                style={{
                  backgroundColor: sel ? 'var(--accent-container)' : 'var(--bg-card)',
                  color: sel ? 'var(--on-accent-container)' : 'var(--text-primary)',
                  border: !sel && surfaceStyle === 'outline' ? '1px solid var(--stroke)' : 'none',
                }}
              >
                {sel && <Check size={14} strokeWidth={2.5} />}
                <span>{preset.name}</span>
              </button>
            );
          })}
        </div>
      </section>

      {/* Preset Studio */}
      <M3Group title="Preset studio" surfaceStyle={surfaceStyle}>
        <M3ActionRow
          title="Save current as preset"
          subtitle="Snapshot your current panel style and layout to reuse or share"
          onClick={() => setSavePresetOpen(true)}
        />
        <M3ActionRow
          title="Manage & share presets"
          subtitle={
            customPresets.length === 0
              ? 'Import a preset JSON or browse saved custom ones'
              : `${customPresets.length} saved · Apply, export JSON, rename, or delete`
          }
          valueText={customPresets.length > 0 ? `${customPresets.length}` : undefined}
          onClick={() => setPresetsManagerOpen(true)}
        />
      </M3Group>
    </div>
  );

  const renderStyleTab = () => (
    <div>
      <M3Group title="App appearance" surfaceStyle={surfaceStyle}>
        <M3SegmentedRow
          title="Theme"
          options={THEME_MODE_NAMES}
          selectedIndex={config.themeMode}
          onChange={(idx) => updateConfig({ themeMode: idx })}
        />
        <M3SegmentedRow
          title="Surface & border"
          options={SURFACE_STYLES.map((s) => s.label)}
          selectedIndex={SURFACE_STYLES.findIndex((s) => s.id === surfaceStyle)}
          onChange={(idx) => setSurfaceStyle(SURFACE_STYLES[idx].id)}
        />
      </M3Group>

      <M3Group title="Panel glass" surfaceStyle={surfaceStyle}>
        <M3SliderRow
          title="Transparency"
          value={config.transparencyIntensity}
          min={0}
          max={100}
          unit="%"
          quickChips={[
            { label: 'Solid', value: 0 },
            { label: 'Frost', value: 45 },
            { label: 'Glass', value: 65 },
            { label: 'Clear', value: 85 },
          ]}
          onChange={(v) => updateConfig({ transparencyIntensity: v, panelTranslucentMode: v > 0 })}
        />
        <M3SliderRow
          title="Scrim tint depth"
          value={config.panelTintAlpha}
          min={0}
          max={255}
          onChange={(v) => updateConfig({ panelTintAlpha: v })}
        />
        <M3SwitchRow
          title="Dynamic Monet accent"
          subtitle="Follow wallpaper colors in light and dark mode"
          checked={config.useMonetAccent}
          onChange={(v) => updateConfig({ useMonetAccent: v })}
        />
        <M3SwitchRow
          title="Adaptive Axion frost"
          subtitle="Neutral glass tint when blur is active"
          checked={config.useAxionGlassTint}
          onChange={(v) => updateConfig({ useAxionGlassTint: v })}
        />
        <M3ActionRow
          title="Custom colors"
          subtitle={
            config.useMonetAccent
              ? 'Using wallpaper palette (Monet on)'
              : 'Override accent, icons, surfaces, and tracks'
          }
          onClick={() => setColorsModalOpen(true)}
        />
      </M3Group>

      <M3Group title="Media player" surfaceStyle={surfaceStyle}>
        <M3SwitchRow
          title="Show media card"
          subtitle="Album artwork and playback controls"
          checked={config.showMediaCard}
          onChange={(v) => updateConfig({ showMediaCard: v })}
        />
        {config.showMediaCard && (
          <>
            <M3ChoiceRow
              title="Card style"
              options={MEDIA_STYLE_NAMES}
              selectedIndex={config.mediaStyle}
              onChange={(idx) => updateConfig({ mediaStyle: idx })}
            />
            <M3SliderRow
              title="Artwork dim"
              value={config.mediaArtDim}
              min={0}
              max={90}
              unit="%"
              onChange={(v) => updateConfig({ mediaArtDim: v })}
            />
            <M3SwitchRow
              title="Show seek bar"
              subtitle="Progress bar and playback timestamps"
              checked={config.mediaShowSeekBar}
              onChange={(v) => updateConfig({ mediaShowSeekBar: v })}
            />
            <M3SwitchRow
              title="Auto-crop black bars"
              subtitle="Trim letterbox bars on videos and thumbnails"
              checked={config.mediaTrimLetterbox}
              onChange={(v) => updateConfig({ mediaTrimLetterbox: v })}
            />
            <M3SwitchRow
              title="Long-press for popup"
              subtitle="Tap opens app, long-press expands media"
              checked={config.mediaPopupOnLongPress}
              onChange={(v) => updateConfig({ mediaPopupOnLongPress: v })}
            />
            <M3ActionRow
              title="Play/pause button"
              subtitle="Size, corner radius, border, and position"
              onClick={() => setPlayBtnModalOpen(true)}
            />
          </>
        )}
      </M3Group>

      <M3Group title="Tiles & sliders" surfaceStyle={surfaceStyle}>
        <M3SwitchRow
          title="Volume & brightness sliders"
          subtitle="Vertical capsule sliders in the grid"
          checked={config.showVerticalSliders}
          onChange={(v) => updateConfig({ showVerticalSliders: v })}
        />
        <M3SegmentedRow
          title="Slider style"
          options={SLIDER_STYLE_NAMES}
          selectedIndex={config.sliderStyle}
          onChange={(idx) => updateConfig({ sliderStyle: idx })}
        />
        <M3SliderRow
          title="Tile corner shape"
          value={Math.min(60, config.tileRadius)}
          min={0}
          max={60}
          unit="dp"
          circleAt={56}
          onChange={(v) => updateConfig({ tileRadius: v >= 56 ? 999 : v })}
        />
        <M3SwitchRow
          title="Labels on 1×1 tiles"
          subtitle="Show text for circular or squircle icons"
          checked={config.tileShowLabel}
          onChange={(v) => updateConfig({ tileShowLabel: v })}
        />
        {config.tileShowLabel && (
          <M3SwitchRow
            title="Labels below tile circle"
            subtitle="Place 1×1 text underneath the icon (OxygenOS 16 style)"
            checked={config.tileLabelOutside}
            onChange={(v) => updateConfig({ tileLabelOutside: v })}
          />
        )}
        <M3SwitchRow
          title="Subtitles on 2×1 pills"
          subtitle="Wi-Fi network name and Bluetooth status"
          checked={config.pillShowSubtitle}
          onChange={(v) => updateConfig({ pillShowSubtitle: v })}
        />
        <M3SwitchRow
          title="Chevrons on 2×1 pills"
          subtitle="Show expansion arrow on Wi-Fi, Bluetooth, and Mobile data"
          checked={config.pillShowChevron}
          onChange={(v) => updateConfig({ pillShowChevron: v })}
        />
        <M3SwitchRow
          title="Liquid Glass rim border"
          subtitle="Subtle 1px specular edge highlight on frosted tiles"
          checked={config.glassRimBorder}
          onChange={(v) => updateConfig({ glassRimBorder: v })}
        />
        <M3SwitchRow
          title="Haptic feedback"
          subtitle="Subtle ticks on taps and sliders"
          checked={config.sliderHaptics}
          onChange={(v) => updateConfig({ sliderHaptics: v })}
        />
        <M3SwitchRow
          title="Press scale physics"
          subtitle="Tactile squeeze matching tile size"
          checked={config.areaPressScale}
          onChange={(v) => updateConfig({ areaPressScale: v })}
        />
      </M3Group>
    </div>
  );

  const renderSystemTab = () => (
    <div>
      <M3Group title="Short QS (single swipe)" surfaceStyle={surfaceStyle}>
        <M3SwitchRow
          title="Customize Short QS"
          subtitle="Show Bento widgets on single shade pull"
          checked={config.showBentoQqs}
          onChange={(v) => updateConfig({ showBentoQqs: v })}
        />
        {config.showBentoQqs && (
          <>
            <M3SwitchRow
              title="Pull notifications up"
              subtitle="Fit notification shade snugly below Short QS"
              checked={config.qqsCollapseEmptySpace}
              onChange={(v) => updateConfig({ qqsCollapseEmptySpace: v })}
            />
            <M3SwitchRow
              title="Extra icon row"
              subtitle="Add a quick circular row below widgets"
              checked={config.qqsShowIconRow}
              onChange={(v) => updateConfig({ qqsShowIconRow: v })}
            />
            <M3SliderRow
              title="Notification gap"
              value={config.qqsBottomGap}
              min={0}
              max={48}
              unit="dp"
              onChange={(v) => updateConfig({ qqsBottomGap: v })}
            />
          </>
        )}
      </M3Group>

      <M3Group title="Grid & landscape" surfaceStyle={surfaceStyle}>
        <M3SwitchRow
          title="Horizontal paged Full QS"
          subtitle="Swipe pages left/right instead of vertical scroll"
          checked={config.qsHorizontalPaging}
          onChange={(v) => updateConfig({ qsHorizontalPaging: v })}
        />
        <M3SliderRow
          title="Rows per page"
          value={config.qsRowsPerPage}
          min={3}
          max={7}
          onChange={(v) => updateConfig({ qsRowsPerPage: v })}
        />
        <M3SegmentedRow
          title="Columns"
          options={['4 columns', '5 columns']}
          selectedIndex={config.columns === 5 ? 1 : 0}
          onChange={(idx) => updateConfig({ columns: idx === 1 ? 5 : 4 })}
        />
        <M3SwitchRow
          title="Landscape split-shade"
          subtitle="QS on left, notifications on right"
          checked={config.landscapeSplitShade}
          onChange={(v) => updateConfig({ landscapeSplitShade: v })}
        />
        <M3ActionRow
          title="Header & spacing"
          subtitle="Header row, gaps, padding, and widget heights"
          onClick={() => setSpacingModalOpen(true)}
        />
      </M3Group>

      <M3Group title="Torch popup" surfaceStyle={surfaceStyle}>
        <M3SwitchRow
          title="Themed torch slider"
          subtitle="System-matched brightness intensity popup"
          checked={config.customTorchDialog}
          onChange={(v) => updateConfig({ customTorchDialog: v })}
        />
        <M3SliderRow
          title="Default brightness"
          value={config.torchIntensityPercent}
          min={10}
          max={100}
          unit="%"
          onChange={(v) => updateConfig({ torchIntensityPercent: v })}
        />
        <M3ActionRow
          title="Preview torch popup"
          subtitle="Test the flashlight brightness slider live"
          onClick={() => setTorchModalOpen(true)}
        />
      </M3Group>

      <M3Group title="Backup" surfaceStyle={surfaceStyle}>
        <div className="flex flex-wrap gap-2 px-[18px] py-3.5">
          <button
            type="button"
            onClick={() => copyText(JSON.stringify(config, null, 2), 'Config copied to clipboard')}
            className="flex flex-1 items-center justify-center gap-1.5 rounded-full py-2.5 px-4 text-[13px] font-medium cursor-pointer whitespace-nowrap"
            style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
          >
            <Copy size={14} />
            <span>Copy JSON</span>
          </button>
          <button
            type="button"
            onClick={handleExportConfigFile}
            className="flex flex-1 items-center justify-center gap-1.5 rounded-full py-2.5 px-4 text-[13px] font-medium cursor-pointer whitespace-nowrap"
            style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
          >
            <Download size={14} />
            <span>Download</span>
          </button>
          <button
            type="button"
            onClick={() => setImportConfigOpen(true)}
            className="flex flex-1 items-center justify-center gap-1.5 rounded-full py-2.5 px-4 text-[13px] font-medium cursor-pointer whitespace-nowrap"
            style={{ backgroundColor: 'var(--accent-container)', color: 'var(--on-accent-container)' }}
          >
            <Upload size={14} />
            <span>Import JSON</span>
          </button>
        </div>
      </M3Group>

      <M3Group title="Safety & diagnostics" surfaceStyle={surfaceStyle}>
        <M3SwitchRow
          title="Accidental touch guard"
          subtitle="Lock slider axis and ignore stray taps"
          checked={config.accidentalTouchGuard}
          onChange={(v) => updateConfig({ accidentalTouchGuard: v })}
        />
        <M3SwitchRow
          title="Crash-loop watchdog"
          subtitle="Auto-pause after 3 crashes in 30s"
          checked={config.crashGuardEnabled}
          onChange={(v) => updateConfig({ crashGuardEnabled: v })}
        />
        <M3SwitchRow
          title="Force stock QS"
          subtitle={config.forceBypass ? 'Bypass active — Bento QS paused' : 'Temporarily bypass Bento QS'}
          checked={config.forceBypass}
          titleColor={config.forceBypass ? 'var(--warn)' : undefined}
          onChange={(v) => updateConfig({ forceBypass: v })}
        />
        <M3ActionRow
          title="Diagnostics"
          subtitle="Version, layout dimensions, and config snapshot"
          valueText={`v${APP_VERSION}`}
          onClick={() => setDiagnosticsOpen(true)}
        />
      </M3Group>
    </div>
  );

  const navItems: Array<{ id: TabId; label: string; Icon: React.ComponentType<{ size?: number }> }> = [
    { id: 'home', label: 'Home', Icon: Home },
    { id: 'style', label: 'Style', Icon: Palette },
    { id: 'system', label: 'System', Icon: SlidersHorizontal },
  ];

  return (
    <div className="min-h-screen flex flex-col" style={{ backgroundColor: 'var(--bg-root)', color: 'var(--text-primary)' }}>
      {/* Top Bar (3-zone contract: wordmark — clean nav links — 1 primary action) */}
      <header
        className="sticky top-0 z-30 flex items-center justify-between gap-8 px-5 sm:px-8 py-3.5"
        style={{ backgroundColor: 'var(--bg-root)', borderBottom: '1px solid var(--divider)' }}
      >
        <button
          type="button"
          onClick={() => setActiveTab('home')}
          className="text-[20px] font-semibold tracking-tight whitespace-nowrap shrink-0 cursor-pointer"
          style={{ color: 'var(--text-primary)' }}
        >
          QS Studio
        </button>

        <nav className="hidden md:flex items-center gap-7 text-[14px] font-medium">
          {navItems.map(({ id, label }) => {
            const active = activeTab === id;
            return (
              <button
                key={id}
                type="button"
                onClick={() => setActiveTab(id)}
                className="relative py-1 whitespace-nowrap shrink-0 cursor-pointer transition-colors"
                style={{ color: active ? 'var(--text-primary)' : 'var(--text-secondary)' }}
              >
                {label}
                {active && (
                  <span
                    className="absolute inset-x-0 -bottom-[15px] h-[2px] rounded-full"
                    style={{ backgroundColor: 'var(--accent)' }}
                  />
                )}
              </button>
            );
          })}
          <button
            type="button"
            onClick={() => setEditingTiles(true)}
            className="py-1 whitespace-nowrap shrink-0 cursor-pointer transition-colors hover:opacity-80"
            style={{ color: 'var(--text-secondary)' }}
          >
            Tile Editor
          </button>
        </nav>

        <button
          type="button"
          onClick={() => setEditingTiles(true)}
          className="flex items-center gap-2 rounded-full px-4 py-2 text-[13px] font-semibold whitespace-nowrap shrink-0 cursor-pointer transition-opacity hover:opacity-90"
          style={{ backgroundColor: 'var(--accent)', color: 'var(--accent-ink)' }}
        >
          <LayoutGrid size={15} />
          <span>Edit Tiles</span>
        </button>
      </header>

      {/* Main Content */}
      <main className="mx-auto w-full max-w-[1200px] flex-1 px-4 sm:px-6 pt-5 pb-24 md:pb-10">
        <div className="mb-4 flex items-center justify-between gap-3 px-1">
          <p className="font-mono-num text-[12.5px]" style={{ color: config.forceBypass ? 'var(--warn)' : 'var(--text-secondary)' }}>
            {statusText} · {activePresetName}
          </p>
          <button
            type="button"
            onClick={() => showToast('Preview refreshed')}
            className="hidden sm:inline-flex items-center gap-1.5 text-[12.5px] font-medium cursor-pointer hover:opacity-80"
            style={{ color: 'var(--text-secondary)' }}
          >
            <RefreshCw size={13} />
            <span>Reset Preview</span>
          </button>
        </div>

        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
          {/* Desktop Pinned Interactive Preview */}
          <div className="hidden lg:block lg:col-span-5">{renderPreviewPanel(true)}</div>

          {/* Controls Column */}
          <div className="lg:col-span-7">
            {activeTab === 'home' && renderHomeTab()}
            {activeTab === 'style' && renderStyleTab()}
            {activeTab === 'system' && renderSystemTab()}
          </div>
        </div>
      </main>

      {/* Mobile M3 Bottom Navigation Bar */}
      <nav
        className="md:hidden fixed inset-x-0 bottom-0 z-30 flex items-center justify-around px-3 py-2"
        style={{
          backgroundColor: 'var(--bg-nav)',
          borderTop: surfaceStyle === 'flat' ? '1px solid var(--divider)' : 'none',
        }}
      >
        {navItems.map(({ id, label, Icon }) => {
          const sel = activeTab === id;
          return (
            <button
              key={id}
              type="button"
              onClick={() => setActiveTab(id)}
              className="flex flex-1 flex-col items-center gap-1 py-1 cursor-pointer"
            >
              <span
                className="flex h-8 w-16 items-center justify-center rounded-full transition-colors duration-200"
                style={{
                  backgroundColor: sel ? 'var(--accent-container)' : 'transparent',
                  color: sel ? 'var(--on-accent-container)' : 'var(--text-secondary)',
                }}
              >
                <Icon size={20} />
              </span>
              <span
                className="text-[12px]"
                style={{
                  color: sel ? 'var(--text-primary)' : 'var(--text-secondary)',
                  fontWeight: sel ? 600 : 400,
                }}
              >
                {label}
              </span>
            </button>
          );
        })}
      </nav>

      {/* Expanded Preview Modal */}
      <M3Modal
        open={expandedPreviewOpen}
        title={`${previewQqs ? 'Short QS' : 'Full QS'} · ${previewLandscape ? 'Landscape' : 'Portrait'}`}
        subtitle="Interactive live preview"
        maxWidth={previewLandscape ? '860px' : '480px'}
        onClose={() => setExpandedPreviewOpen(false)}
        footer={
          <button
            type="button"
            onClick={() => {
              setExpandedPreviewOpen(false);
              setEditingTiles(true);
            }}
            className="rounded-full px-5 py-2 text-[13px] font-semibold cursor-pointer"
            style={{ backgroundColor: 'var(--accent)', color: 'var(--accent-ink)' }}
          >
            Edit tiles
          </button>
        }
      >
        <div className="rounded-[20px] p-2" style={{ backgroundColor: 'var(--preview-frame)' }}>
          <BentoPreview
            config={config}
            systemPrefersDark={systemPrefersDark}
            previewQqs={previewQqs}
            previewLandscape={previewLandscape}
            compactScale={previewLandscape ? 1.15 : 1.05}
            onEditTiles={() => {
              setExpandedPreviewOpen(false);
              setEditingTiles(true);
            }}
            onOpenSettings={() => {
              setExpandedPreviewOpen(false);
              setActiveTab('style');
            }}
            onOpenMediaPopup={() => setMediaPopupOpen(true)}
          />
        </div>
      </M3Modal>

      {/* Save Preset Modal */}
      <M3Modal
        open={savePresetOpen}
        title="Save current preset"
        onClose={() => setSavePresetOpen(false)}
        footer={
          <>
            <button
              type="button"
              onClick={() => setSavePresetOpen(false)}
              className="rounded-full px-4 py-2 text-[13px] font-medium cursor-pointer"
              style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={handleSaveCustomPreset}
              className="rounded-full px-5 py-2 text-[13px] font-semibold cursor-pointer"
              style={{ backgroundColor: 'var(--accent)', color: 'var(--accent-ink)' }}
            >
              Save
            </button>
          </>
        }
      >
        <div className="flex flex-col gap-3">
          <input
            type="text"
            value={presetNameDraft}
            onChange={(e) => setPresetNameDraft(e.target.value)}
            placeholder="Preset name (e.g. Clean Glass)"
            className="w-full rounded-2xl px-4 py-3 text-[14px] outline-none"
            style={{ backgroundColor: 'var(--bg-card)', color: 'var(--text-primary)' }}
          />
          <input
            type="text"
            value={presetAuthorDraft}
            onChange={(e) => setPresetAuthorDraft(e.target.value)}
            placeholder="Author (optional)"
            className="w-full rounded-2xl px-4 py-3 text-[14px] outline-none"
            style={{ backgroundColor: 'var(--bg-card)', color: 'var(--text-primary)' }}
          />
          <input
            type="text"
            value={presetDescDraft}
            onChange={(e) => setPresetDescDraft(e.target.value)}
            placeholder="Short note (optional)"
            className="w-full rounded-2xl px-4 py-3 text-[14px] outline-none"
            style={{ backgroundColor: 'var(--bg-card)', color: 'var(--text-primary)' }}
          />
        </div>
      </M3Modal>

      {/* Manage Presets Modal */}
      <M3Modal
        open={presetsManagerOpen}
        title="Your presets"
        onClose={() => setPresetsManagerOpen(false)}
      >
        <div className="flex flex-col gap-3">
          <button
            type="button"
            onClick={() => {
              setPresetsManagerOpen(false);
              setImportPresetOpen(true);
            }}
            className="flex items-center justify-center gap-2 rounded-full py-2.5 px-4 text-[13px] font-semibold cursor-pointer"
            style={{ backgroundColor: 'var(--accent-container)', color: 'var(--on-accent-container)' }}
          >
            <Upload size={15} />
            <span>Import preset JSON</span>
          </button>

          {customPresets.length === 0 ? (
            <p className="py-8 text-center text-[13.5px]" style={{ color: 'var(--text-secondary)' }}>
              No saved presets yet. Use &ldquo;Save current as preset&rdquo; on Home to create one.
            </p>
          ) : (
            customPresets.map((p) => (
              <div
                key={p.id}
                className="rounded-[20px] p-4 flex flex-col gap-3"
                style={{ backgroundColor: 'var(--bg-card)' }}
              >
                <div>
                  <div className="text-[15px] font-semibold">{p.name}</div>
                  <div className="text-[12.5px]" style={{ color: 'var(--text-secondary)' }}>
                    {[p.author && `by ${p.author}`, p.description].filter(Boolean).join(' · ') || 'Custom preset'}
                  </div>
                </div>
                <div className="flex flex-wrap gap-1.5">
                  <button
                    type="button"
                    onClick={() => {
                      const parsed = parseConfigJsonOrNull(p.configJson);
                      if (parsed) {
                        applyPresetConfig(p.name, parsed);
                        setPresetsManagerOpen(false);
                      }
                    }}
                    className="rounded-full px-3.5 py-1.5 text-[12px] font-semibold cursor-pointer"
                    style={{ backgroundColor: 'var(--accent)', color: 'var(--accent-ink)' }}
                  >
                    Apply
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setRenameDraft(p.name);
                      setRenamingPreset(p);
                    }}
                    className="rounded-full px-3 py-1.5 text-[12px] font-medium cursor-pointer"
                    style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
                  >
                    Rename
                  </button>
                  <button
                    type="button"
                    onClick={() => copyText(presetToShareJson(p), `Copied "${p.name}" JSON`)}
                    className="flex items-center gap-1 rounded-full px-3 py-1.5 text-[12px] font-medium cursor-pointer"
                    style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
                  >
                    <Share2 size={12} />
                    <span>Copy JSON</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      deleteCustomPreset(p.id);
                      setCustomPresets(loadCustomPresets());
                      if (activePresetName === p.name) setActivePresetName('Custom');
                      showToast(`Deleted "${p.name}"`);
                    }}
                    className="flex items-center gap-1 rounded-full px-3 py-1.5 text-[12px] font-medium cursor-pointer"
                    style={{ backgroundColor: 'var(--warn-bg)', color: 'var(--warn)' }}
                  >
                    <Trash2 size={12} />
                    <span>Delete</span>
                  </button>
                </div>
              </div>
            ))
          )}
        </div>
      </M3Modal>

      {/* Rename Preset Modal */}
      <M3Modal
        open={renamingPreset !== null}
        title="Rename preset"
        onClose={() => setRenamingPreset(null)}
        footer={
          <>
            <button
              type="button"
              onClick={() => setRenamingPreset(null)}
              className="rounded-full px-4 py-2 text-[13px] font-medium cursor-pointer"
              style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={handleRenamePreset}
              className="rounded-full px-5 py-2 text-[13px] font-semibold cursor-pointer"
              style={{ backgroundColor: 'var(--accent)', color: 'var(--accent-ink)' }}
            >
              Save
            </button>
          </>
        }
      >
        <input
          type="text"
          value={renameDraft}
          onChange={(e) => setRenameDraft(e.target.value)}
          className="w-full rounded-2xl px-4 py-3 text-[14px] outline-none"
          style={{ backgroundColor: 'var(--bg-card)', color: 'var(--text-primary)' }}
        />
      </M3Modal>

      {/* Import Preset Modal */}
      <M3Modal
        open={importPresetOpen}
        title="Import preset JSON"
        onClose={() => setImportPresetOpen(false)}
        footer={
          <>
            <button
              type="button"
              onClick={() => setImportPresetOpen(false)}
              className="rounded-full px-4 py-2 text-[13px] font-medium cursor-pointer"
              style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={handleImportPreset}
              className="rounded-full px-5 py-2 text-[13px] font-semibold cursor-pointer"
              style={{ backgroundColor: 'var(--accent)', color: 'var(--accent-ink)' }}
            >
              Import
            </button>
          </>
        }
      >
        <textarea
          rows={7}
          value={importPresetRaw}
          onChange={(e) => setImportPresetRaw(e.target.value)}
          placeholder="Paste QS Studio preset JSON..."
          className="font-mono-num w-full rounded-2xl p-4 text-[12.5px] outline-none resize-y"
          style={{ backgroundColor: 'var(--bg-card)', color: 'var(--text-primary)' }}
        />
      </M3Modal>

      {/* Custom Colors Modal */}
      <M3Modal open={colorsModalOpen} title="Custom colors" onClose={() => setColorsModalOpen(false)}>
        <div className="rounded-[22px] overflow-hidden flex flex-col gap-[2px]">
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3HexColorRow label="Accent" value={config.accentColor} onChange={(v) => updateConfig({ accentColor: v, useMonetAccent: false })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3HexColorRow label="Active icon" value={config.activeIconColor} onChange={(v) => updateConfig({ activeIconColor: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3HexColorRow label="Inactive surface" value={config.inactiveSurfaceColor} onChange={(v) => updateConfig({ inactiveSurfaceColor: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3HexColorRow label="Slider track" value={config.sliderTrackColor} onChange={(v) => updateConfig({ sliderTrackColor: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3HexColorRow label="Panel tint" value={config.panelTintColor} onChange={(v) => updateConfig({ panelTintColor: v })} />
          </div>
        </div>
      </M3Modal>

      {/* Play/Pause Button Tuning Modal */}
      <M3Modal open={playBtnModalOpen} title="Play/pause button" onClose={() => setPlayBtnModalOpen(false)}>
        <div className="rounded-[22px] overflow-hidden flex flex-col gap-[2px]">
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3ChoiceRow
              title="Position"
              options={MEDIA_PLAY_BTN_POS_NAMES}
              selectedIndex={config.mediaPlayBtnPos}
              onChange={(i) => updateConfig({ mediaPlayBtnPos: i })}
            />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Icon size" value={config.mediaPlayBtnIconSize} min={10} max={28} unit="dp" onChange={(v) => updateConfig({ mediaPlayBtnIconSize: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Width" value={config.mediaPlayBtnWidth} min={24} max={64} unit="dp" onChange={(v) => updateConfig({ mediaPlayBtnWidth: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Height" value={config.mediaPlayBtnHeight} min={22} max={56} unit="dp" onChange={(v) => updateConfig({ mediaPlayBtnHeight: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow
              title="Corner radius"
              value={Math.min(32, config.mediaPlayBtnRadius)}
              min={0}
              max={32}
              unit="dp"
              circleAt={28}
              onChange={(v) => updateConfig({ mediaPlayBtnRadius: v >= 28 ? 999 : v })}
            />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Border width" value={config.mediaPlayBtnBorderWidth} min={0} max={4} unit="dp" onChange={(v) => updateConfig({ mediaPlayBtnBorderWidth: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3HexColorRow label="Border color" value={config.mediaPlayBtnBorderColor} onChange={(v) => updateConfig({ mediaPlayBtnBorderColor: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Offset X" value={config.mediaPlayBtnOffsetX} min={-60} max={60} unit="dp" onChange={(v) => updateConfig({ mediaPlayBtnOffsetX: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Offset Y" value={config.mediaPlayBtnOffsetY} min={-60} max={60} unit="dp" onChange={(v) => updateConfig({ mediaPlayBtnOffsetY: v })} />
          </div>
        </div>
      </M3Modal>

      {/* Header & Spacing Modal */}
      <M3Modal
        open={spacingModalOpen}
        title="Header & spacing"
        onClose={() => setSpacingModalOpen(false)}
        footer={
          <button
            type="button"
            onClick={() => {
              const d = DEFAULT_QS_CONFIG;
              updateConfig({
                showHeader: d.showHeader,
                showHeaderDate: d.showHeaderDate,
                autoClearHeader: d.autoClearHeader,
                outerPaddingH: d.outerPaddingH,
                gapH: d.gapH,
                gapV: d.gapV,
                extraTopOffset: d.extraTopOffset,
                mediaHeight: d.mediaHeight,
                pillHeight: d.pillHeight,
                sliderHeight: d.sliderHeight,
                qqsTopPadding: d.qqsTopPadding,
                qqsTileHeight: d.qqsTileHeight,
              });
              showToast('Spacing defaults restored');
            }}
            className="rounded-full px-4 py-2 text-[13px] font-medium cursor-pointer"
            style={{ backgroundColor: 'var(--accent-container)', color: 'var(--on-accent-container)' }}
          >
            Reset defaults
          </button>
        }
      >
        <div className="rounded-[22px] overflow-hidden flex flex-col gap-[2px]">
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SwitchRow title="Show header buttons" subtitle="Edit, Settings and More row" checked={config.showHeader} onChange={(v) => updateConfig({ showHeader: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SwitchRow title="Show date label" subtitle="Compact date beside header buttons" checked={config.showHeaderDate} onChange={(v) => updateConfig({ showHeaderDate: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Outer padding (L/R)" value={config.outerPaddingH} min={6} max={32} unit="dp" onChange={(v) => updateConfig({ outerPaddingH: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Horizontal gap" value={config.gapH} min={4} max={24} unit="dp" onChange={(v) => updateConfig({ gapH: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Vertical gap" value={config.gapV} min={4} max={24} unit="dp" onChange={(v) => updateConfig({ gapV: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Media card height" value={config.mediaHeight} min={120} max={240} unit="dp" onChange={(v) => updateConfig({ mediaHeight: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Pill height" value={config.pillHeight} min={56} max={110} unit="dp" onChange={(v) => updateConfig({ pillHeight: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Slider height" value={config.sliderHeight} min={120} max={260} unit="dp" onChange={(v) => updateConfig({ sliderHeight: v })} />
          </div>
          <div style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow title="Short QS row height" value={config.qqsTileHeight} min={48} max={84} unit="dp" onChange={(v) => updateConfig({ qqsTileHeight: v })} />
          </div>
        </div>
      </M3Modal>

      {/* Torch Intensity Popup Preview */}
      <M3Modal
        open={torchModalOpen}
        title="Flashlight"
        subtitle="System-matched torch intensity popup preview"
        maxWidth="360px"
        onClose={() => setTorchModalOpen(false)}
      >
        <div className="flex flex-col items-center gap-5 py-4">
          <button
            type="button"
            onClick={() => setTorchPreviewOn((o) => !o)}
            className="flex h-20 w-20 items-center justify-center rounded-full cursor-pointer transition-all duration-200"
            style={{
              backgroundColor: torchPreviewOn ? 'var(--accent)' : 'var(--bg-high)',
              color: torchPreviewOn ? 'var(--accent-ink)' : 'var(--text-primary)',
              boxShadow: torchPreviewOn ? `0 0 ${Math.round(config.torchIntensityPercent * 0.4)}px var(--accent)` : 'none',
            }}
          >
            <Flashlight size={32} />
          </button>
          <div className="w-full rounded-[20px]" style={{ backgroundColor: 'var(--bg-card)' }}>
            <M3SliderRow
              title="Intensity"
              value={config.torchIntensityPercent}
              min={10}
              max={100}
              unit="%"
              onChange={(v) => updateConfig({ torchIntensityPercent: v })}
            />
          </div>
        </div>
      </M3Modal>

      {/* Expanded Media Output Modal */}
      <M3Modal
        open={mediaPopupOpen}
        title="Media output"
        subtitle="Preview of the expanded player sheet"
        maxWidth="420px"
        onClose={() => setMediaPopupOpen(false)}
      >
        <div className="flex flex-col gap-2">
          {[
            { name: 'This phone', sub: 'Active speaker' },
            { name: 'Pixel Buds Pro', sub: 'Bluetooth · 86% battery' },
            { name: 'Living Room Display', sub: 'Cast available' },
          ].map((dev, i) => (
            <div
              key={dev.name}
              className="flex items-center justify-between rounded-[20px] px-4 py-3.5"
              style={{
                backgroundColor: i === 0 ? 'var(--accent-container)' : 'var(--bg-card)',
                color: i === 0 ? 'var(--on-accent-container)' : 'var(--text-primary)',
              }}
            >
              <div>
                <div className="text-[14.5px] font-medium">{dev.name}</div>
                <div className="text-[12px] opacity-75">{dev.sub}</div>
              </div>
              {i === 0 && <Check size={18} />}
            </div>
          ))}
        </div>
      </M3Modal>

      {/* Import Config JSON Modal */}
      <M3Modal
        open={importConfigOpen}
        title="Import JSON config"
        onClose={() => setImportConfigOpen(false)}
        footer={
          <>
            <button
              type="button"
              onClick={() => setImportConfigOpen(false)}
              className="rounded-full px-4 py-2 text-[13px] font-medium cursor-pointer"
              style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={handleImportConfig}
              className="rounded-full px-5 py-2 text-[13px] font-semibold cursor-pointer"
              style={{ backgroundColor: 'var(--accent)', color: 'var(--accent-ink)' }}
            >
              Import
            </button>
          </>
        }
      >
        <textarea
          rows={7}
          value={importConfigRaw}
          onChange={(e) => setImportConfigRaw(e.target.value)}
          placeholder='{"columns":4,"transparencyIntensity":65,...}'
          className="font-mono-num w-full rounded-2xl p-4 text-[12.5px] outline-none resize-y"
          style={{ backgroundColor: 'var(--bg-card)', color: 'var(--text-primary)' }}
        />
      </M3Modal>

      {/* Diagnostics Modal */}
      <M3Modal
        open={diagnosticsOpen}
        title="Diagnostics"
        onClose={() => setDiagnosticsOpen(false)}
        footer={
          <button
            type="button"
            onClick={() =>
              copyText(
                JSON.stringify({ version: APP_VERSION, build: APP_BUILD, preset: activePresetName, config }, null, 2),
                'Diagnostics copied'
              )
            }
            className="rounded-full px-5 py-2 text-[13px] font-semibold cursor-pointer"
            style={{ backgroundColor: 'var(--accent)', color: 'var(--accent-ink)' }}
          >
            Copy snapshot
          </button>
        }
      >
        <pre
          className="font-mono-num rounded-2xl p-4 text-[11.5px] overflow-x-auto max-h-[360px]"
          style={{ backgroundColor: 'var(--bg-card)', color: 'var(--text-primary)' }}
        >
          {JSON.stringify(
            {
              app: 'QS Studio (Web)',
              version: APP_VERSION,
              build: APP_BUILD,
              activePreset: activePresetName,
              surfaceStyle,
              resolvedTheme: resolvedDark ? 'dark' : 'light',
              grid: `${config.columns}x${config.qsRowsPerPage}`,
              paging: config.qsHorizontalPaging,
              mediaStyle: MEDIA_STYLE_NAMES[config.mediaStyle],
              sliderStyle: SLIDER_STYLE_NAMES[config.sliderStyle],
              transparency: `${config.transparencyIntensity}%`,
            },
            null,
            2
          )}
        </pre>
      </M3Modal>

      {/* Toast */}
      {toastMsg && (
        <div
          className="fixed bottom-20 md:bottom-6 left-1/2 -translate-x-1/2 z-[60] rounded-full px-5 py-2.5 text-[13px] font-medium shadow-lg transition-opacity"
          style={{ backgroundColor: 'var(--text-primary)', color: 'var(--bg-root)' }}
        >
          {toastMsg}
        </div>
      )}
    </div>
  );
}

export default App;
