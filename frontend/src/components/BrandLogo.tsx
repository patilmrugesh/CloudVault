import React from 'react';

interface BrandLogoProps {
  size?: 'sm' | 'md' | 'lg';
  showWordmark?: boolean;
}

export const BrandLogo: React.FC<BrandLogoProps> = ({ size = 'md', showWordmark = true }) => {
  const dim = { sm: 28, md: 32, lg: 40 }[size];

  return (
    <span className="inline-flex items-center gap-2.5 select-none">
      <svg
        width={dim}
        height={dim}
        viewBox="0 0 32 32"
        fill="none"
        xmlns="http://www.w3.org/2000/svg"
        aria-hidden="true"
        className="shrink-0"
      >
        <rect width="32" height="32" rx="8" fill="var(--cv-accent)" />
        <path
          d="M10.5 19.5C8.567 19.5 7 17.933 7 16C7 14.236 8.306 12.778 10.004 12.536C10.671 9.93 13.035 8 15.85 8C19.191 8 21.9 10.709 21.9 14.05C21.9 14.178 21.896 14.305 21.888 14.431C23.64 14.812 24.95 16.371 24.95 18.235C24.95 20.386 23.206 22.13 21.055 22.13H11.2"
          stroke="white"
          strokeWidth="2"
          strokeLinecap="round"
        />
        <rect x="13" y="15.5" width="6" height="5" rx="1.2" fill="white" />
        <path
          d="M14.5 15.5V14.2C14.5 13.372 15.172 12.7 16 12.7C16.828 12.7 17.5 13.372 17.5 14.2V15.5"
          stroke="white"
          strokeWidth="1.6"
          strokeLinecap="round"
        />
      </svg>
      {showWordmark && (
        <span className="font-semibold tracking-tight text-[var(--cv-text)] text-base leading-none">
          CloudVault
        </span>
      )}
    </span>
  );
};
