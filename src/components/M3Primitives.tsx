import React, { useEffect } from 'react';
import { Check, ChevronRight, X } from 'lucide-react';
import { SurfaceStyle } from '../types/qsConfig';

// ---- M3 Expressive 52x32 Animated Switch ----
interface M3SwitchProps {
  checked: boolean;
  onChange: (next: boolean) => void;
  ariaLabel?: string;
}

export const M3Switch: React.FC<M3SwitchProps> = ({ checked, onChange, ariaLabel }) => {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={ariaLabel}
      onClick={(e) => {
        e.stopPropagation();
        onChange(!checked);
      }}
      className="relative inline-flex shrink-0 items-center rounded-full transition-colors duration-200 cursor-pointer"
      style={{
        width: 52,
        height: 32,
        backgroundColor: checked ? 'var(--accent)' : 'var(--switch-off-track)',
        border: checked ? '2px solid transparent' : '2px solid var(--switch-off-outline)',
      }}
    >
      <span
        className="flex items-center justify-center rounded-full transition-all duration-200"
        style={{
          width: checked ? 24 : 16,
          height: checked ? 24 : 16,
          transform: checked ? 'translateX(22px)' : 'translateX(6px)',
          backgroundColor: checked ? 'var(--accent-ink)' : 'var(--switch-off-thumb)',
          transitionTimingFunction: 'cubic-bezier(0.16, 1, 0.3, 1)',
        }}
      >
        {checked && <Check size={14} strokeWidth={3} style={{ color: 'var(--accent)' }} />}
      </span>
    </button>
  );
};

// ---- Section Header ----
export const M3SectionHeader: React.FC<{ title: string; className?: string }> = ({ title, className = '' }) => (
  <h3
    className={`px-1 pb-2 text-[13px] font-medium tracking-tight ${className}`}
    style={{ color: 'var(--accent)' }}
  >
    {title}
  </h3>
);

// ---- Segmented Group Container (matches Android 17 M3 Expressive 22px outer / 4px inner corners) ----
interface M3GroupProps {
  title?: string;
  surfaceStyle: SurfaceStyle;
  children: React.ReactNode;
}

export const M3Group: React.FC<M3GroupProps> = ({ title, surfaceStyle, children }) => {
  const validChildren = React.Children.toArray(children).filter(Boolean);
  const count = validChildren.length;

  return (
    <section className="mb-5">
      {title && <M3SectionHeader title={title} />}
      <div className="flex flex-col" style={{ gap: surfaceStyle === 'flat' ? 0 : 2 }}>
        {validChildren.map((child, idx) => {
          const isFirst = idx === 0;
          const isLast = idx === count - 1;
          const topR = isFirst ? 22 : 4;
          const botR = isLast ? 22 : 4;
          const radius = surfaceStyle === 'flat' ? '0px' : `${topR}px ${topR}px ${botR}px ${botR}px`;
          const bg = surfaceStyle === 'flat' ? 'transparent' : 'var(--bg-card)';
          const border =
            surfaceStyle === 'outline'
              ? '1px solid var(--stroke)'
              : surfaceStyle === 'flat' && !isLast
                ? '1px solid transparent'
                : 'none';
          const borderBottom =
            surfaceStyle === 'flat' && !isLast ? '1px solid var(--divider)' : undefined;

          return (
            <div
              key={idx}
              style={{
                borderRadius: radius,
                backgroundColor: bg,
                border,
                borderBottom,
              }}
              className="overflow-hidden transition-colors duration-150"
            >
              {child}
            </div>
          );
        })}
      </div>
    </section>
  );
};

// ---- Action Row ----
interface M3ActionRowProps {
  title: string;
  subtitle?: string;
  valueText?: string;
  titleColor?: string;
  onClick: () => void;
}

export const M3ActionRow: React.FC<M3ActionRowProps> = ({
  title,
  subtitle,
  valueText,
  titleColor,
  onClick,
}) => (
  <button
    type="button"
    onClick={onClick}
    className="flex w-full items-center justify-between gap-3 px-[18px] py-[14px] text-left transition-colors duration-150 hover:bg-black/[0.03] dark:hover:bg-white/[0.04] cursor-pointer"
  >
    <div className="min-w-0 flex-1">
      <div className="text-[15px] font-medium leading-snug" style={{ color: titleColor || 'var(--text-primary)' }}>
        {title}
      </div>
      {subtitle && (
        <div className="mt-0.5 text-[12.5px] leading-snug" style={{ color: 'var(--text-secondary)' }}>
          {subtitle}
        </div>
      )}
    </div>
    <div className="flex shrink-0 items-center gap-2">
      {valueText && (
        <span className="font-mono-num text-[12.5px]" style={{ color: 'var(--text-secondary)' }}>
          {valueText}
        </span>
      )}
      <ChevronRight size={18} style={{ color: 'var(--text-tertiary)' }} />
    </div>
  </button>
);

// ---- Switch Row ----
interface M3SwitchRowProps {
  title: string;
  subtitle?: string;
  checked: boolean;
  onChange: (next: boolean) => void;
  titleColor?: string;
}

export const M3SwitchRow: React.FC<M3SwitchRowProps> = ({
  title,
  subtitle,
  checked,
  onChange,
  titleColor,
}) => (
  <div
    onClick={() => onChange(!checked)}
    className="flex w-full items-center justify-between gap-3 px-[18px] py-[13px] transition-colors duration-150 hover:bg-black/[0.025] dark:hover:bg-white/[0.03] cursor-pointer"
  >
    <div className="min-w-0 flex-1">
      <div className="text-[15px] font-medium leading-snug" style={{ color: titleColor || 'var(--text-primary)' }}>
        {title}
      </div>
      {subtitle && (
        <div className="mt-0.5 text-[12.5px] leading-snug" style={{ color: 'var(--text-secondary)' }}>
          {subtitle}
        </div>
      )}
    </div>
    <M3Switch checked={checked} onChange={onChange} ariaLabel={title} />
  </div>
);

// ---- Slider Row ----
interface M3SliderRowProps {
  title: string;
  value: number;
  min: number;
  max: number;
  unit?: string;
  circleAt?: number;
  quickChips?: Array<{ label: string; value: number }>;
  onChange: (value: number) => void;
}

export const M3SliderRow: React.FC<M3SliderRowProps> = ({
  title,
  value,
  min,
  max,
  unit = '',
  circleAt,
  quickChips,
  onChange,
}) => {
  const pct = max === min ? 0 : ((value - min) / (max - min)) * 100;
  const display = circleAt !== undefined && value >= circleAt ? 'Circle' : `${value}${unit}`;

  return (
    <div className="px-[18px] py-[13px]">
      <div className="mb-1.5 flex items-center justify-between gap-2">
        <span className="text-[14.5px] font-medium" style={{ color: 'var(--text-primary)' }}>
          {title}
        </span>
        <span className="font-mono-num text-[13px] font-medium" style={{ color: 'var(--accent)' }}>
          {display}
        </span>
      </div>
      <div className="relative flex items-center">
        <div
          className="pointer-events-none absolute inset-x-0 h-[6px] rounded-full overflow-hidden"
          style={{ backgroundColor: 'var(--bg-high)' }}
        >
          <div
            className="h-full rounded-full"
            style={{ width: `${pct}%`, backgroundColor: 'var(--accent)' }}
          />
        </div>
        <input
          type="range"
          min={min}
          max={max}
          value={value}
          onChange={(e) => onChange(Number(e.target.value))}
          className="m3-slider relative z-10"
          aria-label={title}
        />
      </div>
      {quickChips && quickChips.length > 0 && (
        <div className="mt-2 flex flex-wrap gap-1.5">
          {quickChips.map((chip) => {
            const active = value === chip.value;
            return (
              <button
                key={chip.label}
                type="button"
                onClick={() => onChange(chip.value)}
                className="rounded-full px-3 py-1 text-[12px] font-medium transition-colors duration-150 cursor-pointer whitespace-nowrap shrink-0"
                style={{
                  backgroundColor: active ? 'var(--accent-container)' : 'var(--bg-high)',
                  color: active ? 'var(--on-accent-container)' : 'var(--text-secondary)',
                }}
              >
                {chip.label}
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
};

// ---- Segmented Control Row ----
interface M3SegmentedRowProps {
  title: string;
  options: readonly string[];
  selectedIndex: number;
  onChange: (index: number) => void;
}

export const M3SegmentedRow: React.FC<M3SegmentedRowProps> = ({
  title,
  options,
  selectedIndex,
  onChange,
}) => (
  <div className="px-[18px] py-[13px]">
    <div className="mb-2.5 text-[14.5px] font-medium" style={{ color: 'var(--text-primary)' }}>
      {title}
    </div>
    <div className="flex w-full gap-1">
      {options.map((opt, idx) => {
        const active = idx === selectedIndex;
        const isFirst = idx === 0;
        const isLast = idx === options.length - 1;
        const rL = isFirst ? 999 : 6;
        const rR = isLast ? 999 : 6;
        return (
          <button
            key={opt}
            type="button"
            onClick={() => onChange(idx)}
            className="flex flex-1 items-center justify-center gap-1.5 py-2 px-2 text-[13px] font-medium transition-all duration-150 cursor-pointer whitespace-nowrap"
            style={{
              borderRadius: `${rL}px ${rR}px ${rR}px ${rL}px`,
              backgroundColor: active ? 'var(--accent-container)' : 'var(--bg-high)',
              color: active ? 'var(--on-accent-container)' : 'var(--text-secondary)',
            }}
          >
            {active && <Check size={14} strokeWidth={2.5} />}
            <span className="truncate">{opt}</span>
          </button>
        );
      })}
    </div>
  </div>
);

// ---- Scrollable Choice Row ----
interface M3ChoiceRowProps {
  title: string;
  options: readonly string[];
  selectedIndex: number;
  onChange: (index: number) => void;
}

export const M3ChoiceRow: React.FC<M3ChoiceRowProps> = ({
  title,
  options,
  selectedIndex,
  onChange,
}) => (
  <div className="px-[18px] py-[13px]">
    <div className="mb-2.5 text-[14.5px] font-medium" style={{ color: 'var(--text-primary)' }}>
      {title}
    </div>
    <div className="no-scrollbar flex gap-2 overflow-x-auto pb-0.5">
      {options.map((opt, idx) => {
        const active = idx === selectedIndex;
        return (
          <button
            key={opt}
            type="button"
            onClick={() => onChange(idx)}
            className="flex shrink-0 items-center gap-1.5 rounded-full px-3.5 py-1.5 text-[12.5px] font-medium transition-colors duration-150 cursor-pointer whitespace-nowrap"
            style={{
              backgroundColor: active ? 'var(--accent-container)' : 'var(--bg-high)',
              color: active ? 'var(--on-accent-container)' : 'var(--text-secondary)',
            }}
          >
            {active && <Check size={13} strokeWidth={2.5} />}
            <span>{opt}</span>
          </button>
        );
      })}
    </div>
  </div>
);

// ---- Hex Color Picker Row ----
interface M3HexColorRowProps {
  label: string;
  value: string;
  onChange: (hex: string) => void;
}

export const M3HexColorRow: React.FC<M3HexColorRowProps> = ({ label, value, onChange }) => {
  const safeHex = /^#[0-9a-fA-F]{6}$/.test(value) ? value : '#B7DEFA';
  return (
    <div className="flex items-center justify-between gap-3 px-[18px] py-3">
      <div className="flex items-center gap-3 min-w-0">
        <label
          className="relative h-8 w-8 shrink-0 rounded-xl overflow-hidden cursor-pointer"
          style={{ backgroundColor: safeHex, border: '1px solid var(--stroke)' }}
          title={`Pick ${label}`}
        >
          <input
            type="color"
            value={safeHex}
            onChange={(e) => onChange(e.target.value.toUpperCase())}
            className="absolute inset-0 opacity-0 cursor-pointer"
          />
        </label>
        <span className="text-[14.5px] font-medium truncate" style={{ color: 'var(--text-primary)' }}>
          {label}
        </span>
      </div>
      <input
        type="text"
        value={value}
        onChange={(e) => onChange(e.target.value)}
        className="font-mono-num w-28 rounded-xl px-2.5 py-1.5 text-[12.5px] text-center"
        style={{
          backgroundColor: 'var(--bg-high)',
          color: 'var(--text-primary)',
          border: '1px solid transparent',
        }}
        placeholder="#B7DEFA"
        aria-label={`${label} hex color`}
      />
    </div>
  );
};

// ---- Modal / Bottom Sheet Dialog ----
interface M3ModalProps {
  open: boolean;
  title: string;
  subtitle?: string;
  onClose: () => void;
  footer?: React.ReactNode;
  maxWidth?: string;
  children: React.ReactNode;
}

export const M3Modal: React.FC<M3ModalProps> = ({
  open,
  title,
  subtitle,
  onClose,
  footer,
  maxWidth = '540px',
  children,
}) => {
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);

  if (!open) return null;

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center p-0 sm:p-4 bg-black/55 backdrop-blur-[2px]"
      onClick={onClose}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label={title}
        onClick={(e) => e.stopPropagation()}
        className="flex w-full flex-col overflow-hidden rounded-t-[28px] sm:rounded-[28px] max-h-[88vh] shadow-2xl"
        style={{
          maxWidth,
          backgroundColor: 'var(--bg-root)',
          border: '1px solid var(--stroke)',
        }}
      >
        <div className="flex items-center justify-between gap-3 px-6 pt-5 pb-3.5 shrink-0">
          <div className="min-w-0">
            <h2 className="text-[19px] font-semibold tracking-tight truncate" style={{ color: 'var(--text-primary)' }}>
              {title}
            </h2>
            {subtitle && (
              <p className="mt-0.5 text-[12.5px] truncate" style={{ color: 'var(--text-secondary)' }}>
                {subtitle}
              </p>
            )}
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close"
            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full transition-colors cursor-pointer"
            style={{ backgroundColor: 'var(--bg-high)', color: 'var(--text-primary)' }}
          >
            <X size={18} />
          </button>
        </div>
        <div className="flex-1 overflow-y-auto px-5 pb-5">{children}</div>
        {footer && (
          <div
            className="flex items-center justify-end gap-2 px-5 py-3.5 shrink-0"
            style={{ borderTop: '1px solid var(--divider)', backgroundColor: 'var(--bg-nav)' }}
          >
            {footer}
          </div>
        )}
      </div>
    </div>
  );
};
