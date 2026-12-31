import React from 'react';
import {
  AlarmClock,
  BatteryCharging,
  BellOff,
  Bluetooth,
  CameraOff,
  Cast,
  Contrast,
  Disc3,
  Flashlight,
  Home,
  MapPin,
  MicOff,
  Moon,
  Music,
  Nfc,
  Plane,
  QrCode,
  Radio,
  RefreshCw,
  RotateCw,
  Share2,
  Signal,
  SlidersHorizontal,
  Smartphone,
  Sparkles,
  Sun,
  Sunrise,
  Video,
  Volume2,
  VolumeX,
  Wallet,
  Wifi,
  WifiHigh,
  AudioLines,
  Gauge,
} from 'lucide-react';
import { canonicalKey, ID_AUTO_BRIGHTNESS, ID_BRIGHTNESS, ID_MEDIA, ID_RINGER, ID_VOLUME, ID_VOLUME_MUTE } from '../types/bentoLayout';

interface TileIconProps {
  id: string;
  size?: number;
  className?: string;
  style?: React.CSSProperties;
  strokeWidth?: number;
}

export const TileIcon: React.FC<TileIconProps> = ({
  id,
  size = 20,
  className,
  style,
  strokeWidth = 2,
}) => {
  const props = { size, className, style, strokeWidth };
  const lower = id.toLowerCase();

  if (lower === ID_MEDIA) return <Music {...props} />;
  if (lower === ID_VOLUME) return <Volume2 {...props} />;
  if (lower === ID_BRIGHTNESS) return <Sun {...props} />;
  if (lower === ID_RINGER) return <AudioLines {...props} />;
  if (lower === ID_AUTO_BRIGHTNESS || lower === 'auto_brightness') return <Sunrise {...props} />;
  if (lower === ID_VOLUME_MUTE) return <VolumeX {...props} />;

  const key = canonicalKey(lower);
  switch (key) {
    case 'wifi':
      return <Wifi {...props} />;
    case 'bt':
      return <Bluetooth {...props} />;
    case 'cell':
      return <Signal {...props} />;
    case 'hotspot':
      return <WifiHigh {...props} />;
    case 'battery':
      return <BatteryCharging {...props} />;
    case 'airplane':
      return <Plane {...props} />;
    case 'cast':
      return <Cast {...props} />;
    case 'dnd':
      return <BellOff {...props} />;
    case 'rotation':
      return <RotateCw {...props} />;
    case 'flashlight':
      return <Flashlight {...props} />;
    case 'alarm':
      return <AlarmClock {...props} />;
    case 'screenrecord':
    case 'screen_record':
      return <Video {...props} />;
    case 'night':
      return <Sunrise {...props} />;
    case 'reduce_brightness':
      return <Contrast {...props} />;
    case 'dark':
      return <Moon {...props} />;
    case 'cameratoggle':
      return <CameraOff {...props} />;
    case 'mictoggle':
      return <MicOff {...props} />;
    case 'location':
      return <MapPin {...props} />;
    case 'saver':
      return <Gauge {...props} />;
    case 'sync':
      return <RefreshCw {...props} />;
    case 'qr_code_scanner':
      return <QrCode {...props} />;
    case 'controls':
      return <Home {...props} />;
    case 'wallet':
      return <Wallet {...props} />;
    case 'nfc':
      return <Nfc {...props} />;
    case 'sound':
      return <Volume2 {...props} />;
    default:
      if (lower.includes('audioeffect') || lower.includes('dolby')) return <Disc3 {...props} />;
      if (lower.includes('network')) return <Radio {...props} />;
      if (lower.includes('soundsearch')) return <Music {...props} />;
      if (lower.includes('sharing')) return <Share2 {...props} />;
      if (lower.includes('vqe')) return <Sparkles {...props} />;
      if (lower.startsWith('custom(')) return <SlidersHorizontal {...props} />;
      return <Smartphone {...props} />;
  }
};
