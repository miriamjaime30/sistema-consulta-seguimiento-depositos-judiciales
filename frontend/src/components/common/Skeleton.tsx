import React from 'react'

export interface SkeletonProps {
  height?: string | number
  width?: string | number
  borderRadius?: string
  className?: string
  style?: React.CSSProperties
}

export const Skeleton: React.FC<SkeletonProps> = ({
  height = '1.25rem',
  width = '100%',
  borderRadius = 'var(--radius-sm)',
  className = '',
  style,
}) => {
  return (
    <div
      className={className}
      style={{
        height,
        width,
        borderRadius,
        backgroundColor: 'var(--pj-sand)',
        animation: 'skeleton-pulse 1.5s ease-in-out infinite',
        ...style,
      }}
      aria-hidden="true"
    >
      <style>{`
        @keyframes skeleton-pulse {
          0%, 100% { opacity: 0.6; }
          50% { opacity: 1; }
        }
      `}</style>
    </div>
  )
}
