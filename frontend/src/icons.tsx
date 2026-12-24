import type { SVGProps } from 'react';

type IconProps = SVGProps<SVGSVGElement>;

const iconBase = {
  viewBox: '0 0 24 24',
  fill: 'none',
  stroke: 'currentColor',
  strokeWidth: 1.8,
  strokeLinecap: 'round',
  strokeLinejoin: 'round',
  'aria-hidden': true,
} as const;

export function MapPinIcon(props: IconProps) {
  return (
    <svg {...iconBase} {...props}>
      <path d="M20 10.2c0 5.3-8 11.3-8 11.3S4 15.5 4 10.2a8 8 0 1 1 16 0Z" />
      <circle cx="12" cy="10" r="2.6" />
    </svg>
  );
}

export function NavigationIcon(props: IconProps) {
  return (
    <svg {...iconBase} {...props}>
      <path d="m3 10.8 18-7.3-6.8 18-2.8-7.4L3 10.8Z" />
    </svg>
  );
}

export function HomeIcon(props: IconProps) {
  return (
    <svg {...iconBase} {...props}>
      <path d="m3 11 9-7.5 9 7.5" />
      <path d="M5.5 10v10h13V10" />
      <path d="M9.5 20v-5.5h5V20" />
    </svg>
  );
}

export function ReceiptIcon(props: IconProps) {
  return (
    <svg {...iconBase} {...props}>
      <path d="M6 3h12v18l-2.5-1.6L13 21l-2-1.6L9 21l-3-1.6V3Z" />
      <path d="M9 8h6M9 12h6M9 16h3" />
    </svg>
  );
}

export function WalletIcon(props: IconProps) {
  return (
    <svg {...iconBase} {...props}>
      <rect x="3" y="6" width="18" height="14" rx="3" />
      <path d="M3 10h18" />
      <circle cx="16.5" cy="15" r="1" fill="currentColor" stroke="none" />
    </svg>
  );
}

export function UserIcon(props: IconProps) {
  return (
    <svg {...iconBase} {...props}>
      <circle cx="12" cy="8" r="4" />
      <path d="M4 21c1.5-4 4.5-6 8-6s6.5 2 8 6" />
    </svg>
  );
}

export function ClockIcon(props: IconProps) {
  return (
    <svg {...iconBase} {...props}>
      <circle cx="12" cy="12" r="9" />
      <path d="M12 7v5l3.2 2" />
    </svg>
  );
}

export function StoreIcon(props: IconProps) {
  return (
    <svg {...iconBase} {...props}>
      <path d="M4 10v10h16V10" />
      <path d="M3 10 5 4h14l2 6a3 3 0 0 1-6 0 3 3 0 0 1-6 0 3 3 0 0 1-6 0Z" />
      <path d="M9 20v-5h6v5" />
    </svg>
  );
}

export function CheckIcon(props: IconProps) {
  return (
    <svg {...iconBase} {...props}>
      <path d="m5 12.5 4.3 4.3L19 7" />
    </svg>
  );
}

export function ChevronRightIcon(props: IconProps) {
  return (
    <svg {...iconBase} {...props}>
      <path d="m9 5 7 7-7 7" />
    </svg>
  );
}

export function SignalIcon(props: IconProps) {
  return (
    <svg {...iconBase} strokeWidth={2.2} {...props}>
      <path d="M4 18v-2M9 18v-5M14 18V9M19 18V5" />
    </svg>
  );
}

export function WifiIcon(props: IconProps) {
  return (
    <svg {...iconBase} strokeWidth={2} {...props}>
      <path d="M3.5 9.5a13 13 0 0 1 17 0M7 13a8 8 0 0 1 10 0M10.2 16.3a3.2 3.2 0 0 1 3.6 0" />
      <circle cx="12" cy="19" r="0.9" fill="currentColor" stroke="none" />
    </svg>
  );
}

export function BatteryIcon(props: IconProps) {
  return (
    <svg {...iconBase} strokeWidth={1.6} {...props}>
      <rect x="3" y="8" width="16" height="9" rx="2.4" />
      <path d="M21 11v3" />
      <rect x="5" y="10" width="11" height="5" rx="1" fill="currentColor" stroke="none" />
    </svg>
  );
}
