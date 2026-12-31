import { parseConfigJsonOrNull, QsConfig } from '../types/qsConfig';

export const PRESET_FORMAT_TAG = 'qs_studio_preset';
export const PRESET_FORMAT_VERSION = 1;

export interface CustomPreset {
  id: string;
  name: string;
  author: string;
  description: string;
  configJson: string;
  createdAtMs: number;
}

const STORAGE_KEY_PRESETS = 'qs_studio_presets_v1';
const STORAGE_KEY_CONFIG = 'qs_studio_config_v1';
const STORAGE_KEY_ACTIVE_PRESET = 'qs_studio_active_preset_v1';
const STORAGE_KEY_SURFACE = 'qs_studio_surface_style_v1';

function genId(): string {
  return typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
    ? crypto.randomUUID()
    : `preset_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
}

export function loadStoredConfig(): QsConfig | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY_CONFIG);
    if (!raw) return null;
    return parseConfigJsonOrNull(raw);
  } catch {
    return null;
  }
}

export function saveStoredConfig(config: QsConfig): void {
  try {
    localStorage.setItem(STORAGE_KEY_CONFIG, JSON.stringify(config));
  } catch {
    // ignore storage quota errors
  }
}

export function loadActivePresetName(): string {
  try {
    return localStorage.getItem(STORAGE_KEY_ACTIVE_PRESET) || 'Bento Classic';
  } catch {
    return 'Bento Classic';
  }
}

export function saveActivePresetName(name: string): void {
  try {
    localStorage.setItem(STORAGE_KEY_ACTIVE_PRESET, name);
  } catch {
    // ignore
  }
}

export function loadSurfaceStyle(): 'tonal' | 'outline' | 'flat' {
  try {
    const v = localStorage.getItem(STORAGE_KEY_SURFACE);
    if (v === 'outline' || v === 'flat' || v === 'tonal') return v;
    return 'tonal';
  } catch {
    return 'tonal';
  }
}

export function saveSurfaceStyle(style: 'tonal' | 'outline' | 'flat'): void {
  try {
    localStorage.setItem(STORAGE_KEY_SURFACE, style);
  } catch {
    // ignore
  }
}

export function loadCustomPresets(): CustomPreset[] {
  try {
    const raw = localStorage.getItem(STORAGE_KEY_PRESETS);
    if (!raw) return [];
    const arr = JSON.parse(raw);
    if (!Array.isArray(arr)) return [];
    return arr
      .filter(
        (p): p is CustomPreset =>
          p &&
          typeof p.id === 'string' &&
          typeof p.name === 'string' &&
          p.name.trim().length > 0 &&
          typeof p.configJson === 'string' &&
          parseConfigJsonOrNull(p.configJson) !== null
      )
      .sort((a, b) => b.createdAtMs - a.createdAtMs);
  } catch {
    return [];
  }
}

function persistCustomPresets(list: CustomPreset[]): void {
  try {
    localStorage.setItem(STORAGE_KEY_PRESETS, JSON.stringify(list));
  } catch {
    // ignore
  }
}

export function saveCustomPreset(
  name: string,
  author: string,
  description: string,
  config: QsConfig
): CustomPreset {
  const preset: CustomPreset = {
    id: genId(),
    name: name.trim(),
    author: author.trim(),
    description: description.trim(),
    configJson: JSON.stringify(config),
    createdAtMs: Date.now(),
  };
  const next = [preset, ...loadCustomPresets()];
  persistCustomPresets(next);
  return preset;
}

export function addImportedPreset(preset: CustomPreset): CustomPreset {
  const next = [preset, ...loadCustomPresets()];
  persistCustomPresets(next);
  return preset;
}

export function renameCustomPreset(id: string, newName: string): boolean {
  const clean = newName.trim();
  if (!clean) return false;
  const current = loadCustomPresets();
  if (!current.some((p) => p.id === id)) return false;
  const next = current.map((p) => (p.id === id ? { ...p, name: clean } : p));
  persistCustomPresets(next);
  return true;
}

export function deleteCustomPreset(id: string): void {
  persistCustomPresets(loadCustomPresets().filter((p) => p.id !== id));
}

export function presetToShareJson(preset: CustomPreset): string {
  return JSON.stringify(
    {
      format: PRESET_FORMAT_TAG,
      version: PRESET_FORMAT_VERSION,
      name: preset.name,
      ...(preset.author ? { author: preset.author } : {}),
      ...(preset.description ? { description: preset.description } : {}),
      createdAtMs: preset.createdAtMs,
      config: JSON.parse(preset.configJson),
    },
    null,
    2
  );
}

export function parsePresetImport(raw: string, fallbackName = 'Imported preset'): CustomPreset | null {
  try {
    const trimmed = raw.trim();
    if (!trimmed) return null;
    const obj = JSON.parse(trimmed);
    if (!obj || typeof obj !== 'object') return null;

    if (obj.format === PRESET_FORMAT_TAG && obj.config && typeof obj.config === 'object') {
      const cfgJson = JSON.stringify(obj.config);
      if (!parseConfigJsonOrNull(cfgJson)) return null;
      return {
        id: genId(),
        name: (typeof obj.name === 'string' && obj.name.trim()) || fallbackName,
        author: typeof obj.author === 'string' ? obj.author.trim() : '',
        description: typeof obj.description === 'string' ? obj.description.trim() : '',
        configJson: cfgJson,
        createdAtMs: Date.now(),
      };
    }

    if (!parseConfigJsonOrNull(trimmed)) return null;
    return {
      id: genId(),
      name: fallbackName,
      author: '',
      description: 'Imported from config JSON',
      configJson: trimmed,
      createdAtMs: Date.now(),
    };
  } catch {
    return null;
  }
}
