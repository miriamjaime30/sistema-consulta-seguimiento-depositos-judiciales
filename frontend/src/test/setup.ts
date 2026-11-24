import '@testing-library/jest-dom'
import { afterEach } from 'vitest'
import { cleanup } from '@testing-library/react'

afterEach(() => {
  cleanup()
  if (typeof sessionStorage !== 'undefined') {
    sessionStorage.clear()
  }
})
