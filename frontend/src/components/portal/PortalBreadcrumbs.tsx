import React from 'react'
import { Link } from 'react-router-dom'

export interface BreadcrumbItem {
  label: string
  to: string
}

export interface PortalBreadcrumbsProps {
  items: BreadcrumbItem[]
}

export const PortalBreadcrumbs: React.FC<PortalBreadcrumbsProps> = ({ items }) => {
  if (items.length === 0) return null

  return (
    <nav aria-label="Ruta de navegación" className="pj-portal-breadcrumbs">
      <ol>
        {items.map((item, idx) => {
          const isCurrent = idx === items.length - 1
          return (
            <li key={`${item.to}-${idx}`}>
              <Link to={item.to} aria-current={isCurrent ? 'page' : undefined}>
                {item.label}
              </Link>
            </li>
          )
        })}
      </ol>
    </nav>
  )
}
